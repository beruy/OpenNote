package com.opennote.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

internal const val PDF_COUNT = 1
internal const val PDF_PAGE = 2
internal const val PDF_CLOSE = 3
internal const val PDF_ERROR = 4
internal const val PDF_STARTED = 5

internal data class PdfImportCrashHook(val order: Int, val times: Int = 1, val stage: String = "metadata")

/** Only one PDF engine job is active per application, including source inspection and shared imports. */
internal object PdfImportClient {
    private val lock = ReentrantLock()

    fun pageCount(context: Context, uri: android.net.Uri): Int = withJob(context, uri) { _, connection ->
        connection.count()
    }

    fun read(context: Context, uri: android.net.Uri, pageIndices: List<Int>? = null,
        includeLinks: Boolean = true, crashHook: PdfImportCrashHook? = null,
        onHelper: (Int) -> Unit = {}, progress: (Int, Int) -> Unit = { _, _ -> }): PdfImportOutcome =
        withJob(context, uri, onHelper) { files, connection ->
            val count = connection.count()
            val selected = pageIndices ?: (0 until count).toList()
            require(selected.size in 1..NotebookCodec.MAX_PAGES && selected.distinct().size == selected.size &&
                selected.all { it in 0 until count }) { "Select 1–${NotebookCodec.MAX_PAGES} valid PDF pages" }
            files.writePlan(selected, includeLinks)
            if (crashHook != null) {
                check(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
                val plan = files.plan().put("crashOrder", crashHook.order).put("crashTimes", crashHook.times)
                    .put("crashStage", crashHook.stage)
                PdfImportFiles.writeJson(File(files.directory, "plan.json"), plan)
            }
            runPdfImport(files, selected, minOf(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 12),
                progress, connection::page)
        }

    private fun <T> withJob(context: Context, uri: android.net.Uri, onHelper: (Int) -> Unit = {},
        work: (PdfImportFiles, PdfImportConnection) -> T): T {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Read PDFs on a background thread" }
        val files = PdfImportFiles.job(context.applicationContext.cacheDir, UUID.randomUUID().toString())
        lock.lockInterruptibly()
        var connection: PdfImportConnection? = null
        var descriptor: ParcelFileDescriptor? = null
        try {
            check(files.directory.mkdirs()) { "Could not create the PDF import directory" }
            // A local file or seekable provider can be read through Binder by the isolated process.
            descriptor = seekablePdf(context, uri)
            if (descriptor == null) requireNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open PDF" }.use { input ->
                stagePdf(input, files.source)
            }
            connection = PdfImportConnection(context.applicationContext, files, descriptor, onHelper)
            return work(files, connection)
        } catch (cancelled: InterruptedException) {
            // BlockingQueue clears the interrupt flag. Release the worker without waiting on native PDF code.
            Thread.currentThread().interrupt()
            throw cancelled
        } finally {
            try { connection?.close() }
            finally {
                try {
                    runCatching { descriptor?.close() }
                    files.directory.deleteRecursively()
                }
                finally { lock.unlock() }
            }
        }
    }

    private fun seekablePdf(context: Context, uri: android.net.Uri): ParcelFileDescriptor? {
        val descriptor = try { context.contentResolver.openFileDescriptor(uri, "r") }
        catch (_: IOException) { null } ?: return null
        val seekable = runCatching {
            val fd = descriptor.fileDescriptor
            Os.lseek(fd, 0L, OsConstants.SEEK_CUR)
            descriptor.statSize > 0L
        }.getOrDefault(false)
        if (seekable) return descriptor
        descriptor.close()
        return null
    }

    fun cleanAbandoned(cache: File) {
        File(cache, "pdf-import").listFiles()?.filter { it.isDirectory &&
            runCatching { UUID.fromString(it.name).toString() == it.name }.getOrDefault(false) }
            ?.forEach { it.deleteRecursively() }
    }
}

private fun stagePdf(input: InputStream, target: File) {
    target.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("PDF import cancelled")
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
    }
}

private class PdfImportConnection(private val context: Context, private val files: PdfImportFiles,
    private val descriptor: ParcelFileDescriptor?,
    private val onHelper: (Int) -> Unit) : AutoCloseable {
    private val thread = HandlerThread("PDF import replies").apply { start() }
    private var binding: Binding? = null
    private var sequence = 0

    private inner class Binding : ServiceConnection {
        val messages = LinkedBlockingQueue<Message>()
        val replies = Messenger(object : Handler(thread.looper) {
            override fun handleMessage(message: Message) { messages.offer(Message.obtain(message)) }
        })
        var remote: Messenger? = null
        var registered = false
        var sentSource = false
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            remote = Messenger(service)
            messages.offer(Message.obtain().apply { what = 0 })
        }
        override fun onServiceDisconnected(name: ComponentName) = died()
        override fun onBindingDied(name: ComponentName) = died()
        override fun onNullBinding(name: ComponentName) = died()
        private fun died() { messages.offer(Message.obtain().apply { what = -1 }) }
    }

    private fun connected(): Binding {
        binding?.let { return it }
        val next = Binding()
        binding = next
        next.registered = context.bindService(Intent(context, PdfImportService::class.java),
            next, Context.BIND_AUTO_CREATE)
        check(next.registered) { "Could not start the PDF helper" }
        val ready = next.messages.poll(30, TimeUnit.SECONDS)
        if (ready == null || ready.what == -1) {
            reset()
            throw PdfHelperDied()
        }
        return next
    }

    private fun exchange(action: Int, data: Bundle = Bundle()): Bundle {
        val current = connected()
        val id = ++sequence
        val message = Message.obtain().apply {
            what = action; arg1 = id
            this.data = data.apply {
                putString("job", files.directory.name)
                if (!current.sentSource && descriptor != null) putParcelable("sourceDescriptor", descriptor)
            }
            replyTo = current.replies
        }
        try {
            requireNotNull(current.remote).send(message)
            current.sentSource = true
            while (true) {
                val reply = current.messages.take()
                if (reply.what == -1) throw PdfHelperDied()
                if (reply.arg1 != id) continue
                if (reply.what == PDF_STARTED) { onHelper(reply.data.getInt("pid")); continue }
                if (reply.what == PDF_ERROR) throw IOException(reply.data.getString("error") ?: "Could not import PDF")
                return reply.data
            }
        } catch (_: RemoteException) {
            reset()
            throw PdfHelperDied()
        } catch (error: PdfHelperDied) {
            reset()
            throw error
        }
    }

    fun count(): Int {
        try {
            return exchange(PDF_COUNT).getInt("count").also { require(it in 1..10000) }
        } catch (_: PdfHelperDied) {
            return try { exchange(PDF_COUNT).getInt("count").also { require(it in 1..10000) } }
                catch (_: PdfHelperDied) { throw IOException("The PDF engine could not open this document") }
        }
    }

    fun page(request: PdfPageRequest) {
        exchange(PDF_PAGE, Bundle().apply {
            putInt("order", request.order); putInt("source", request.sourcePage); putInt("budget", request.budget)
            putInt("shrinks", request.shrinks); putInt("quality", request.quality)
            putBoolean("metadata", request.metadata); putBoolean("skipNavigation", request.skipNavigation)
            putBoolean("overlapEncoding", request.overlapEncoding)
        })
    }

    private fun reset() {
        binding?.let { if (it.registered) runCatching { context.unbindService(it) } }
        binding = null
    }

    override fun close() {
        try {
            if (binding?.remote != null && !Thread.currentThread().isInterrupted) exchange(PDF_CLOSE)
        } catch (_: Exception) {
            // Releasing the last binding destroys the dedicated worker even after a failed command.
        } finally {
            reset()
            thread.quitSafely()
        }
    }
}

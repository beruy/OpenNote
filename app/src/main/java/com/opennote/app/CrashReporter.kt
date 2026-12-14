package com.opennote.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records the stack trace of any uncaught exception to a local file, so that the reason for a
 * crash can be read and shared on the next launch. The previous handler still runs afterwards,
 * so Android behaves exactly as before (the app closes); only the report is added.
 */
internal object CrashReporter {
    private const val FILE_NAME = "last-crash.txt"
    @Volatile private var installed = false

    private fun reportFile(context: Context) = File(context.filesDir, FILE_NAME)

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                reportFile(appContext).writeText(buildReport(appContext, thread, error))
            } catch (_: Throwable) {
                // Never let the reporter itself hide the original crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Returns the saved report from the previous run, if any, without deleting it. */
    fun pendingReport(context: Context): String? =
        reportFile(context).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    fun clear(context: Context) {
        runCatching { reportFile(context).delete() }
    }

    private fun buildReport(context: Context, thread: Thread, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        val runtime = Runtime.getRuntime()
        val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val maxMb = runtime.maxMemory() / (1024 * 1024)
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("OpenNote crash report")
            appendLine("Time: $time")
            appendLine("App version: $version")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name}")
            appendLine("Memory: $usedMb MB used of $maxMb MB")
            appendLine()
            append(trace)
        }
    }
}

/** Shows the report of the previous crash once, with options to copy or share it. */
@Composable
internal fun CrashReportDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashReporter.pendingReport(context)) }
    val text = report ?: return
    fun dismiss() {
        CrashReporter.clear(context)
        report = null
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text("OpenNote closed unexpectedly") },
        text = {
            Text("A crash report was saved. Share or copy it so the cause can be fixed.\n\n" +
                text.lineSequence().take(12).joinToString("\n"))
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "OpenNote crash report")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { context.startActivity(Intent.createChooser(send, "Share crash report")) }
                dismiss()
            }) { Text("Share") }
        },
        dismissButton = {
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("OpenNote crash report", text))
                dismiss()
            }) { Text("Copy") }
        },
    )
}

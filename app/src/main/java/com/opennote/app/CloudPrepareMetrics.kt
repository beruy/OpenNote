package com.opennote.app

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** No page/media payloads enter diagnostics. Largest entries contain notebook IDs and byte counts only. */
internal data class CloudPrepareMetrics(val distinctPageBytes: Long, val distinctMediaBytes: Long,
    val pdfChunkBytes: Long, val pageObjects: Int, val mediaObjects: Int,
    val largestBooks: List<Pair<String, Long>>, val peakJavaHeapBytes: Long, val elapsedMs: Long,
    val completed: Boolean)

internal class CloudPrepareProbe(private val observer: ((CloudPrepareMetrics) -> Unit)?) {
    var offer: LocalPullOffer? = null
    private val started = System.nanoTime()
    private val peak = AtomicLong()
    private val running = AtomicBoolean(observer != null)
    private val sampler = if (observer == null) null else Thread({
        val runtime = Runtime.getRuntime()
        while (running.get()) {
            peak.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), ::maxOf)
            try { Thread.sleep(5) } catch (_: InterruptedException) { return@Thread }
        }
    }, "OpenNote sync heap sample").apply { isDaemon = true; start() }

    fun finish(completed: Boolean) {
        running.set(false)
        try { sampler?.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        val prepared = offer ?: return
        observer?.let { report -> runCatching { report(CloudPrepareMetrics(prepared.distinctPageBytes,
            prepared.distinctMediaBytes, prepared.pdfChunkBytes, prepared.manifest.pages.size,
            prepared.mediaHashes.size, prepared.largestBooks, peak.get(),
            (System.nanoTime() - started) / 1_000_000, completed)) } }
    }
}

internal fun <T> measuredCloudPrepare(observer: ((CloudPrepareMetrics) -> Unit)?,
    block: (CloudPrepareProbe) -> T): T {
    val probe = CloudPrepareProbe(observer)
    var completed = false
    try { return block(probe).also { completed = true } }
    finally { probe.finish(completed) }
}

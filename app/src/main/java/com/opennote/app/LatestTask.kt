package com.opennote.app

import java.util.concurrent.Executor

/** At most one running and one newest waiting snapshot; slow recovery work never queues every pen stroke. */
internal class LatestTask<T : Any>(private val executor: Executor,
    private val onFailure: (Exception) -> Unit = {}, private val work: (T) -> Unit) {
    private var waiting: T? = null
    private var running = false

    @Synchronized fun offer(value: T) {
        waiting = value
        if (running) return
        running = true
        executor.execute {
            while (true) {
                val next = synchronized(this) {
                    val value = waiting
                    waiting = null
                    if (value == null) running = false
                    value
                } ?: break
                try { work(next) } catch (error: Exception) {
                    // A failed snapshot must not prevent a newer one from running.
                    onFailure(error)
                }
            }
        }
    }
}

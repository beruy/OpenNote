package com.opennote.app

import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test

class LatestTaskTest {
    @Test fun slowRecoveryKeepsOnlyTheNewestWaitingSnapshotAndDoesNotBlockSaves() {
        val recovery = ArrayDeque<Runnable>()
        val saved = mutableListOf<Int>()
        lateinit var task: LatestTask<Int>
        task = LatestTask(Executor { recovery.addLast(it) }) { value ->
            saved += value
            if (value == 2) { task.offer(3); task.offer(4) }
        }
        task.offer(1)
        task.offer(2)
        assertTrue("Offering recovery must not run it on the caller's save queue", saved.isEmpty())
        assertEquals(1, recovery.size)
        recovery.removeFirst().run()
        assertEquals(listOf(2, 4), saved)
        task.offer(5)
        recovery.removeFirst().run()
        assertEquals(listOf(2, 4, 5), saved)
    }

    @Test fun aFailedRecoveryDoesNotPreventTheNextSnapshot() {
        val jobs = ArrayDeque<Runnable>()
        val errors = mutableListOf<String>()
        val saved = mutableListOf<Int>()
        lateinit var task: LatestTask<Int>
        task = LatestTask(Executor { jobs.addLast(it) }, { errors += it.message.orEmpty() }) { value ->
            if (value == 1) { task.offer(2); throw java.io.IOException("Disk full") }
            saved += value
        }
        task.offer(1)
        jobs.removeFirst().run()
        assertEquals(listOf("Disk full"), errors)
        assertEquals(listOf(2), saved)
    }
}

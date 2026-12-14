package com.opennote.app

import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Exercises the normal app's authorization and sync lifecycle after the backed-up recovery. */
class MainActivityCloudAuditDeviceTest {
    @Test fun normalAppConfirmsTheRecoveredPersonalLibrary() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var notes: NoteViewModel
            scenario.onActivity { notes=ViewModelProvider(it)[NoteViewModel::class.java] }
            val before=notes.lastCloudSync
            val until=SystemClock.elapsedRealtime()+180_000
            var nextReport=0L
            var done=false
            while (SystemClock.elapsedRealtime()<until) {
                instrumentation.runOnMainSync {
                    done=notes.ready && notes.lastCloudSync>before && !notes.cloudBusy
                    if (SystemClock.elapsedRealtime()>=nextReport) {
                        nextReport=SystemClock.elapsedRealtime()+15_000
                        instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nNormal app: ${notes.cloudStatus}; ${notes.status}; ready=${notes.ready}; auth=${notes.cloudAuthorizationInProgress}\n") })
                    }
                }
                if (done) break
                SystemClock.sleep(200)
            }
            instrumentation.runOnMainSync {
                assertTrue("Normal sync did not finish: ${notes.cloudStatus}; ${notes.status}",done)
                assertNotNull(notes.library.folderTree().firstOrNull { it.name=="Fizik11" })
                val expected=InstrumentationRegistry.getArguments().getString("expected_books")?.toInt() ?: 28
                assertEquals(expected,notes.library.books.size)
            }
        }
    }
}

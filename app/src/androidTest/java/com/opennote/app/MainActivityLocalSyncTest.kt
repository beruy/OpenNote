package com.opennote.app

import android.os.Bundle
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Verifies the normal editor's lifecycle/authorization, without changing notebook contents. */
class MainActivityLocalSyncTest {
    @Test fun normalEditorCompletesAnAcknowledgedConnection() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        // A foreground-only peer cannot run on a sleeping tablet. Wake the display, without
        // dismissing a lock screen or changing any device setting, before launching the activity.
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP")
        ).use { it.readBytes() }
        val context=instrumentation.targetContext
        org.junit.Assume.assumeFalse("Unlock the tablet before this foreground connection test",
            context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)
        // This test observes real networking, not Compose UI interactions. A Compose rule's
        // virtual frame clock can leave authorization effects waiting while wall time passes.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
        lateinit var notes: NoteViewModel
        scenario.onActivity { activity ->
            activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            notes=ViewModelProvider(activity)[NoteViewModel::class.java]
        }
        val deadline=SystemClock.elapsedRealtime()+45000
        var nextReport=0L
        fun state(name: String) = NoteViewModel::class.java.getDeclaredField(name).apply { isAccessible=true }.get(notes)
        var connected=false
        while(!connected && SystemClock.elapsedRealtime()<deadline) {
            instrumentation.runOnMainSync {
                connected=notes.localSyncPeers>0
                if (SystemClock.elapsedRealtime()>=nextReport) {
                    nextReport=SystemClock.elapsedRealtime()+15000
                    instrumentation.sendStatus(0,Bundle().apply { putString("stream",
                        "\nWaiting for normal connection: ${notes.cloudStatus}; ${notes.localSyncStatus}; ready=${notes.ready}; " +
                            "save=${notes.status}; visible=${state("appVisible")}; setup=${state("localSetupRunning")}; " +
                            "durable=${state("durableRevision")}/${state("revision")}; cached=${state("localCredentials")!=null}; " +
                            "base=${state("localCachedBase")!=null}; network=${state("localNetwork")!=null}\n") })
                }
            }
            SystemClock.sleep(100)
        }
        var connectionStatus = ""
        instrumentation.runOnMainSync {
            instrumentation.sendStatus(0,Bundle().apply { putString("stream",
                "\nNormal editor: ${notes.cloudStatus}; ${notes.localSyncStatus}; selected_book_hash=${localHash(notes.library.selectedId.orEmpty().toByteArray()).take(10)}; page=${notes.notebook.current+1}/${notes.notebook.pages.size}\n") })
            connectionStatus = "Drive: ${notes.cloudStatus}. Wi-Fi: ${notes.localSyncStatus}."
        }
        assertTrue("Normal editor must complete data exchange with its peer. $connectionStatus", connected)
        SystemClock.sleep(5000)
        instrumentation.runOnMainSync { assertTrue(notes.localSyncPeers>0) }
        }
    }
}

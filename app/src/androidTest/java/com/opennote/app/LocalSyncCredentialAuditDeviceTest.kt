package com.opennote.app

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

/** Reads the existing private Wi-Fi key only. Never creates, changes, prints or uploads a key. */
class LocalSyncCredentialAuditDeviceTest {
    @Test fun cachedWifiKeyMatchesTheExistingDriveKey() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val authorization = Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()), 30, TimeUnit.SECONDS)
        assumeFalse("Existing authorization required; no consent is opened", authorization.hasResolution())
        val token = requireNotNull(authorization.accessToken)
        val drive = DriveClient(token)
        val library = requireNotNull(drive.findLibrary())
        val cached = LocalSyncCredentials.read(ClaudeCredentialStore(context, "local-sync").read())
        val keyFile = requireNotNull(drive.localSyncKeyFile(library.id)) { "Existing private Drive key is absent" }
        val connection = URL("https://www.googleapis.com/drive/v3/files/$keyFile?alt=media").openConnection() as HttpURLConnection
        val bytes = try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            assertEquals("Existing key download must succeed", 200, connection.responseCode)
            connection.inputStream.use { it.localReadBounded(33) }
        } finally { connection.disconnect() }
        assertEquals("Existing private key must contain exactly 32 bytes", 32, bytes.size)
        val remote = LocalSyncCredentials(library.id, bytes)
        instrumentation.sendStatus(0, Bundle().apply { putString("stream",
            "\nRead-only key audit: cached=${cached != null}, library_matches=${cached?.libraryId == library.id}, " +
                "key_matches=${cached?.key?.contentEquals(bytes)}, channel_hash=${localHash(remote.group.toByteArray()).take(12)}\n") })
        assertNotNull("Cached Wi-Fi credentials are absent or unreadable", cached)
        assertEquals("Cached key must refer to the current library", library.id, cached!!.libraryId)
        assertArrayEquals("Cached Wi-Fi key must match the existing Drive key", bytes, cached.key)
    }
}

package com.opennote.app.reader.android

import android.app.Activity
import androidx.activity.result.IntentSenderRequest
import com.opennote.app.reader.drive.DriveApi
import com.opennote.app.reader.platform.DriveAuth
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Drive access through Google Play services. The first time, Google shows its account and
 * consent screens; after that a fresh token comes back silently.
 */
class AndroidDriveAuth(private val link: ReaderActivityLink) : DriveAuth {
    private var cached: String? = null
    private var cachedAt = 0L

    override suspend fun token(forceRefresh: Boolean): String {
        if (forceRefresh) cached = null
        cached?.takeIf { System.currentTimeMillis() - cachedAt < 40 * 60_000L }?.let { return it }

        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DriveApi.READONLY_SCOPE)))
            .build()
        val activity = link.require()
        val client = Identity.getAuthorizationClient(activity)
        var result: AuthorizationResult = client.authorize(request).await()
        if (result.hasResolution()) {
            val pending = result.pendingIntent ?: throw IOException("Google sign-in is not available")
            val answer = activity.askReaderConsent(IntentSenderRequest.Builder(pending.intentSender).build())
            if (answer.resultCode != Activity.RESULT_OK) throw IOException("Google Drive access was not allowed")
            result = client.getAuthorizationResultFromIntent(answer.data)
        }
        val token = result.accessToken ?: throw IOException("Google did not return an access token")
        cached = token
        cachedAt = System.currentTimeMillis()
        return token
    }

    override suspend fun signOut() {
        cached = null
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}

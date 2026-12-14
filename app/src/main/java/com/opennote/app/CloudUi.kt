package com.opennote.app

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.text.DateFormat
import java.util.Date

/** Only files created by OpenNote are visible to it in Drive. */
private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

/**
 * Asks Google for Drive access whenever the view model needs a token. After the first approval
 * this is silent; the consent screen is shown only the first time or after access was removed.
 */
@Composable
fun CloudAuthorizationHost(notes: NoteViewModel) {
    val context = LocalContext.current
    val localPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(),notes::onLocalNetworkPermission)
    LaunchedEffect(notes.needsLocalNetworkPermission) {
        if (notes.needsLocalNetworkPermission && android.os.Build.VERSION.SDK_INT>=37) {
            notes.needsLocalNetworkPermission=false
            localPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (notes.cloudAuthorizationInProgress) {
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data) }
            .onSuccess { authorization ->
                authorization.accessToken?.let(notes::onCloudAuthorized) ?: notes.onCloudAuthorizationFailed(null)
            }
            .onFailure { notes.onCloudAuthorizationFailed(it.message) }
        }
    }
    LaunchedEffect(notes.needsCloudAuthorization) {
        if (!notes.needsCloudAuthorization) return@LaunchedEffect
        notes.needsCloudAuthorization = false
        if (notes.cloudAuthorizationInProgress) return@LaunchedEffect
        notes.cloudAuthorizationInProgress=true
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE))).build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { authorization ->
                if (!notes.cloudAuthorizationInProgress) return@addOnSuccessListener
                val pending = authorization.pendingIntent
                if (authorization.hasResolution() && pending != null) {
                    consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else authorization.accessToken?.let(notes::onCloudAuthorized) ?: notes.onCloudAuthorizationFailed(null)
            }
            .addOnFailureListener { if(notes.cloudAuthorizationInProgress) notes.onCloudAuthorizationFailed(it.message) }
    }
    notes.sharedLink?.let { link -> SharedLinkDialog(notes, link) { notes.sharedLink = null } }
}

/** Connection state, last sync, and the sync and sharing actions. */
@Composable
fun CloudDialog(notes: NoteViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val needsPermission = notes.localSyncEnabled && android.os.Build.VERSION.SDK_INT >= 37 &&
        androidx.core.content.ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") != android.content.pm.PackageManager.PERMISSION_GRANTED
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppGlyph(AppIcon.SYNC)
                Spacer(Modifier.width(12.dp))
                Text("Sync", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss) { AppGlyph(AppIcon.CLOSE, description = "Close") }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Google Drive", style = MaterialTheme.typography.titleSmall)
                        Text(notes.cloudStatus, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        notes.lastCloudProblem?.takeIf { notes.cloudEnabled && it.first > notes.lastCloudSync }?.let { (at, reason) ->
                            Text("Last failed attempt ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))}: $reason",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (notes.cloudEnabled && notes.lastCloudSync > 0) Text(
                            "Last synced ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(notes.lastCloudSync))}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val transfer = notes.cloudTransfer
                        if (transfer != null) {
                            val label = when (transfer.transfer) {
                                DriveTransfer.DOWNLOAD -> "Downloading changes"
                                DriveTransfer.UPLOAD -> "Uploading changes"
                            }
                            val percent = transfer.percent
                            Text(if (percent == null) label else "$label · $percent%", style = MaterialTheme.typography.labelSmall)
                            if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                            notes.cloudNotebookTransfer?.let { book ->
                                Text("${book.index} of ${book.count}: ${book.name}",
                                    style = MaterialTheme.typography.labelSmall, maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text("${book.percent}%", style = MaterialTheme.typography.labelSmall)
                                LinearProgressIndicator(progress = { book.percent / 100f }, modifier = Modifier.fillMaxWidth())
                            }
                        } else if (notes.cloudBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Wi-Fi sync", style = MaterialTheme.typography.titleSmall)
                        Text(if (notes.localSyncEnabled) notes.localSyncStatus else "Off",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(notes.localSyncEnabled, notes::selectLocalSync, enabled = notes.cloudEnabled)
                }
                if (needsPermission) TextButton(onClick = notes::requestLocalNetworkPermission) { Text("Allow access") }
                else if (notes.cloudEnabled && notes.localSyncEnabled && notes.localSyncPeers == 0)
                    TextButton(onClick = notes::reconnectLocalSync) { Text("Reconnect Wi-Fi") }
            }
        },
        confirmButton = {
            if (notes.cloudEnabled) Button(enabled = !notes.cloudBusy && notes.cloudTransfer == null, onClick = notes::syncNow) {
                AppGlyph(AppIcon.SYNC)
                Spacer(Modifier.width(8.dp))
                Text("Sync now")
            } else Button(enabled = !notes.cloudAuthorizationInProgress && !notes.needsCloudAuthorization,
                onClick = notes::connectCloud) { Text("Connect") }
        },
        dismissButton = {
            if (notes.cloudEnabled) TextButton(onClick = notes::disconnectCloud) { Text("Disconnect") }
        }
    )
}

/**
 * The share window (Notewise style): the notebook's view link with its QR code, copy and share
 * buttons, and a "Share with everyone" switch that turns the link on or off.
 */
@Composable
fun SharedLinkDialog(notes: NoteViewModel, link: SharedLink, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val qr = remember(link.url) { qrBitmap(link.url, 640) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Share \"${link.title}\"") }, text = {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Share with everyone", style = MaterialTheme.typography.titleSmall)
                    Text(if (link.public) "Anyone with the link can view it in a browser." else "Only you can open the link.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(link.public, onCheckedChange = notes::setLinkSharing, enabled = !link.updating)
            }
            if (link.public) {
                qr?.let { Image(it.asImageBitmap(), "QR code for the link", Modifier.size(160.dp)) }
                SelectionContainerText(link.url)

            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("OpenNote link", link.url))
                }) { Text("Copy link") }
                Button(enabled = link.public, onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, link.url) }
                    runCatching { context.startActivity(Intent.createChooser(send, "Share link")) }
                }) { Text("Share") }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

@Composable
private fun SelectionContainerText(text: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
}

/** Draws [text] as a black-on-white QR code bitmap of [size] pixels. */
fun qrBitmap(text: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()

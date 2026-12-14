package com.opennote.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

internal fun documentScannerOptions(): GmsDocumentScannerOptions = GmsDocumentScannerOptions.Builder()
    .setGalleryImportAllowed(true).setPageLimit(MAX_IMAGE_NOTEBOOK_PAGES)
    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()

private fun Context.scannerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.takeUnless { it === this }?.scannerActivity()
    else -> null
}

/** Play services owns capture and review. Only confirmed JPEG pages reach the notebook. */
@Composable
internal fun rememberDocumentScanner(onPages: (List<Uri>, String) -> Unit, onError: (String) -> Unit): (String) -> Unit {
    val activity = LocalContext.current.scannerActivity()
    val pagesCallback by rememberUpdatedState(onPages)
    val errorCallback by rememberUpdatedState(onError)
    var folder by rememberSaveable { mutableStateOf("") }
    var preparing by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { generation++; preparing = false } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pages = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages.orEmpty().map { it.imageUri }
            if (pages.isNotEmpty()) pagesCallback(pages, folder)
            else errorCallback("The scanner returned no pages. Please try again.")
        }
    }
    if (preparing) AlertDialog(onDismissRequest = { generation++; preparing = false },
        title = { Text("Preparing document scanner") },
        text = { Text("Google Play services may download the scanner on first use. Keep an internet connection available for setup.") },
        confirmButton = { TextButton(onClick = { generation++; preparing = false }) { Text("Cancel") } })
    return { destination ->
        if (!preparing) {
            if (activity == null) errorCallback("The document scanner cannot open from this screen.")
            else {
                folder = destination; preparing = true; val token = ++generation
                GmsDocumentScanning.getClient(documentScannerOptions()).getStartScanIntent(activity)
                    .addOnSuccessListener { sender ->
                        if (generation == token && !activity.isFinishing && !activity.isDestroyed) {
                            preparing = false
                            runCatching { launcher.launch(IntentSenderRequest.Builder(sender).build()) }
                                .onFailure { errorCallback("Could not open document scanner. You can use Import images instead.") }
                        }
                    }.addOnFailureListener {
                        if (generation == token) {
                            preparing = false
                            errorCallback("Document scanner unavailable. Check Google Play services and internet access for first setup, or use Import images.")
                        }
                    }
            }
        }
    }
}

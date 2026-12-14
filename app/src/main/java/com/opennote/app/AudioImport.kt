package com.opennote.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.File

/** Reads and verifies an imported clip off the UI thread; bytes travel with notebook backups. */
fun importAudioClip(context: Context, uri: Uri): Ink {
    val bytes = requireNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open audio file." }
        .use { readAudioBytes(it) }
    val temporary = File.createTempFile("audio-import-", ".media", context.cacheDir)
    try {
        temporary.writeBytes(bytes)
        val metadata = MediaMetadataRetriever()
        try {
            metadata.setDataSource(temporary.absolutePath)
            require(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") { "This file has no supported audio track." }
            val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            require(duration != null && duration in 1..Int.MAX_VALUE.toLong()) { "This audio duration is not supported." }
        } finally { metadata.release() }
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull().orEmpty()
        return importedAudioInk(Base64.encodeToString(bytes, Base64.NO_WRAP), name)
    } finally { temporary.delete() }
}

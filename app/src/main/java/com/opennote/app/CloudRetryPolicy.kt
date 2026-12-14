package com.opennote.app

/** A Drive revision failed decoding on two separate downloads, with unchanged metadata. */
internal class CloudLibraryFormatException(cause: Throwable) : java.io.IOException(cause.message, cause)

/** Format and capacity failures need an app update, recovery, or a local change rather than a timer. */
internal fun permanentCloudFailure(error: Throwable): String? {
    if (error is CloudCapacityException) return "${error.message}. Export a backup before removing any notes, then tap Sync now."
    if (error is CloudVersionChanged) return null
    val message = error.message.orEmpty()
    if (message.startsWith("Sync would exceed") || message.startsWith("Keep space for a sync conflict notebook"))
        return "$message. Fix this, then tap Sync now."
    if (error is CloudLibraryFormatException)
        return "This Drive library uses unsupported or invalid data. Update OpenNote on this tablet or restore a compatible backup, then tap Sync now. ($message)"
    return null
}

package com.opennote.app

import java.io.EOFException
import java.net.SocketTimeoutException

internal fun localSyncFailureStatus(error: Throwable): String = when (error) {
    is SocketTimeoutException -> "Wi-Fi sync timed out. Reconnecting automatically…"
    is EOFException -> "Wi-Fi connection closed. Reconnecting automatically…"
    is IllegalArgumentException -> "Wi-Fi transfer could not be validated. Reconnecting automatically…"
    else -> "Wi-Fi transfer failed. Reconnecting automatically…"
}

internal fun localSyncTransferStatus(receiving: Boolean, bytes: Long): String {
    val amount = bytes.coerceAtLeast(0L) / (1024 * 1024)
    return if (receiving) "Receiving over Wi-Fi · $amount MB" else "Sending over Wi-Fi · $amount MB"
}

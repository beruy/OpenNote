package com.opennote.app

import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class LocalSyncStatusTest {
    @Test fun failuresDescribeAutomaticRecoveryWithoutExposingPayloadDetails() {
        assertTrue(localSyncFailureStatus(SocketTimeoutException()).contains("timed out"))
        assertTrue(localSyncFailureStatus(EOFException()).contains("connection closed"))
        assertTrue(localSyncFailureStatus(IllegalArgumentException("private payload")).contains("validated"))
        for (error in listOf(IOException("private payload"), IllegalArgumentException("private payload"))) {
            val status = localSyncFailureStatus(error)
            assertTrue(status.contains("Reconnecting automatically"))
            assertFalse(status.contains("private payload"))
        }
    }

    @Test fun progressSupportsTransfersLargerThanASingleFrameAndIntegerRange() {
        assertEquals("Receiving over Wi-Fi · 72 MB", localSyncTransferStatus(true, 72L * 1024 * 1024))
        assertEquals("Sending over Wi-Fi · 3072 MB", localSyncTransferStatus(false, 3L * 1024 * 1024 * 1024))
        assertEquals("Receiving over Wi-Fi · 0 MB", localSyncTransferStatus(true, -1))
    }
}

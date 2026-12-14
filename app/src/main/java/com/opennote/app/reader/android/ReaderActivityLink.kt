package com.opennote.app.reader.android

import com.opennote.app.MainActivity
import java.io.IOException

/**
 * The OpenNote activity that is on screen now. The reader lives in a ViewModel, so it outlives a
 * rotated or recreated activity; pickers, Google's consent screen and window flags always use the
 * current one.
 */
class ReaderActivityLink {
    @Volatile
    private var current: MainActivity? = null

    fun attach(activity: MainActivity) {
        current = activity
    }

    fun detach(activity: MainActivity) {
        if (current === activity) current = null
    }

    fun require(): MainActivity = current ?: throw IOException("OpenNote is not open")

    fun orNull(): MainActivity? = current
}

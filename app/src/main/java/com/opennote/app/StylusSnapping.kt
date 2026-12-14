package com.opennote.app

/** Read on every event, so releasing the side button restores the saved snap settings immediately. */
internal fun stylusSnappingSuppressed(buttonState: Int, stylus: Boolean): Boolean =
    stylus && buttonState and android.view.MotionEvent.BUTTON_STYLUS_PRIMARY != 0

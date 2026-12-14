package com.opennote.app

/** Only unconsumed finger scrolling at the end of the notebook contributes to a pull. */
class PullToAddPage(private val threshold: Float) {
    init { require(threshold > 0f) }
    var distance = 0f
        private set
    private var eligible = false
    val progress: Float get() = (distance / threshold).coerceIn(0f, 1f)

    fun begin(singleFinger: Boolean) { distance = 0f; eligible = singleFinger }
    fun cancel() { eligible = false; distance = 0f }
    fun scroll(unconsumedY: Float, atEnd: Boolean): Float {
        if (!eligible || !atEnd) { distance = 0f; return 0f }
        val before = distance
        distance = (distance - unconsumedY).coerceIn(0f, threshold * 1.5f)
        return before - distance
    }
    fun release(): Boolean {
        val add = eligible && distance >= threshold
        cancel()
        return add
    }
}

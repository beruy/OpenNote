package com.opennote.app

/** Consecutive page groups; an odd last page retains its left-hand slot. */
internal fun pageSpreads(pageCount: Int, twoPages: Boolean): List<List<Int>> {
    require(pageCount >= 0)
    return (0 until pageCount).toList().chunked(if (twoPages) 2 else 1)
}

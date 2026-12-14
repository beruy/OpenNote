package com.opennote.app

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import java.util.concurrent.ConcurrentHashMap

/** The same unmodified font resources are used by native page rendering and Compose input. */
object TextFonts {
    private val bundled = ConcurrentHashMap<Int, Typeface>()
    fun initialize(context: Context) {
        val app = context.applicationContext
        TextFont.entries.mapNotNull { it.resId }.distinct().forEach { resource ->
            bundled.computeIfAbsent(resource) { requireNotNull(ResourcesCompat.getFont(app, it)) }
        }
    }
    fun resolve(font: TextFont, bold: Boolean = false, italic: Boolean = false): Typeface {
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val resource = font.resId
        val base = resource?.let(bundled::get) ?: Typeface.create(font.family, Typeface.NORMAL)
        return Typeface.create(base, style)
    }
}

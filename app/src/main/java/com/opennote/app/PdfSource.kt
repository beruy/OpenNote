package com.opennote.app

import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** PDF backgrounds share the existing locked image frame. Ink points remain normalized, top-left origin. */
internal data class PdfSource(val id: String, val page: Int, val manifest: String? = null) {
    init { require(UUID.fromString(id).toString() == id && page in 0..9999) }
    fun encode(): String = PREFIX + Base64.getEncoder().encodeToString(JSONObject().put("id", id)
        .put("page", page).put("manifest", manifest ?: JSONObject.NULL).toString().toByteArray())
    companion object {
        private const val PREFIX = "opennote-pdf:v1:"
        fun parse(value: String): PdfSource? {
            if (!value.startsWith(PREFIX)) return null
            return runCatching {
                val json = JSONObject(String(Base64.getDecoder().decode(value.removePrefix(PREFIX))))
                PdfSource(json.getString("id"), json.getInt("page"), json.optString("manifest")
                    .takeUnless { it.isEmpty() || it == "null" })
            }.getOrNull()
        }
    }
}

internal fun NoteDocument.pdfSource(): PdfSource? = strokes.firstOrNull { it.isBackground }
    ?.let { PdfSource.parse(it.image) }

/** Convert displayed, normalized page coordinates into the original crop box, including /Rotate. */
internal fun pdfOriginalPoint(point: InkPoint, left: Float, bottom: Float, width: Float, height: Float,
    rotation: Int): InkPoint = when ((rotation % 360 + 360) % 360) {
    90 -> InkPoint(left + point.y * width, bottom + point.x * height, point.pressure)
    180 -> InkPoint(left + (1 - point.x) * width, bottom + point.y * height, point.pressure)
    270 -> InkPoint(left + (1 - point.y) * width, bottom + (1 - point.x) * height, point.pressure)
    else -> InkPoint(left + point.x * width, bottom + (1 - point.y) * height, point.pressure)
}

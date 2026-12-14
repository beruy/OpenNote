package com.opennote.app

import androidx.core.graphics.createBitmap
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Color as AndroidColor
import com.caverock.androidsvg.SVG
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** How Claude should draw: the user picks one in the "Draw with Claude" dialog. */
enum class DrawingStyle(val label: String, val instruction: String) {
    LINE_ART("Line art", "Draw clean black line art on a transparent background, like a neat pen sketch. Few or no fills."),
    COLOUR("Colour", "Draw a friendly flat-colour illustration with simple shapes and a limited, harmonious palette."),
    DIAGRAM("Diagram with labels", "Draw a clear educational diagram with short text labels and thin leader lines pointing to the parts."),
}

const val MAX_DRAWING_PROMPT = 500
private const val MAX_SVG_CHARS = 200_000

/** Elements a drawing may use. Anything else (scripts, embedded pages or pictures, links, animation) is refused. */
private val SVG_ELEMENTS = setOf("svg", "g", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
    "text", "tspan", "defs", "lineargradient", "radialgradient", "stop", "title", "desc")

internal fun claudeDrawingRequest(prompt: String, style: DrawingStyle, model: String): JSONObject {
    require(model.startsWith("claude-haiku-") && model.length <= 100) { "Choose a Claude Haiku model ID" }
    require(prompt.isNotBlank() && prompt.length <= MAX_DRAWING_PROMPT) { "Describe the drawing in 1–$MAX_DRAWING_PROMPT characters" }
    return JSONObject().put("model", model).put("max_tokens", 8000)
        .put("system", "You draw simple, clear educational illustrations as SVG for a note-taking app. " +
            "Return ONLY one complete <svg> element with xmlns=\"http://www.w3.org/2000/svg\" and a viewBox such as 0 0 800 600. " +
            "Use only these elements: svg, g, path, rect, circle, ellipse, line, polyline, polygon, text, tspan, defs, " +
            "linearGradient, radialGradient, stop. No script or style elements, foreignObject, image, use, animation, filters, " +
            "event attributes or external URLs. Leave the background transparent. Keep the SVG under 25 KB. " +
            "Write text labels in the language of the request. If the request cannot be drawn, return a small SVG with a short " +
            "text saying so. No explanations and no markdown fences. ${style.instruction}")
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt.trim())))
}

/** The text Claude returned for a drawing request. */
internal fun claudeDrawingText(response: String): String {
    val root = JSONObject(response)
    require(root.optString("stop_reason") == "end_turn") { "Claude did not finish the drawing. Try a simpler request." }
    val blocks = root.getJSONArray("content")
    return (0 until blocks.length()).map { blocks.getJSONObject(it) }.filter { it.optString("type") == "text" }
        .joinToString("") { it.getString("text") }.trim()
}

/**
 * The SVG element from Claude's answer, checked so that it can only draw: no scripts, no external or embedded
 * files, no document type or entities, and only the plain drawing elements listed above.
 */
internal fun sanitizeClaudeSvg(text: String): String {
    require(text.length <= MAX_SVG_CHARS) { "The drawing is too large. Try a simpler request." }
    val start = text.indexOf("<svg", ignoreCase = true)
    val end = text.lastIndexOf("</svg>", ignoreCase = true)
    require(start >= 0 && end > start) { "Claude did not return a drawing. Try again." }
    // Comments carry nothing to draw; dropping them keeps the checks simple.
    val svg = text.substring(start, end + "</svg>".length).replace(Regex("(?s)<!--.*?-->"), "")
    val lower = svg.lowercase()
    val forbidden = listOf("<!", "<?", "<script", "<foreignobject", "<image", "<iframe", "<use", "<style",
        "javascript:", "data:", "http:", "https:", "ftp:", "file:", "@import")
    // Namespace declarations name a URL but never load it.
    val checked = lower.replace(Regex("xmlns(:[a-z]+)?\\s*=\\s*[\"'][^\"']*[\"']"), "")
    require(forbidden.none { it in checked }) { "The drawing contained unsafe content. Try again." }
    require(!Regex("\\son[a-z]+\\s*=").containsMatchIn(lower)) { "The drawing contained unsafe content. Try again." }
    // Links may only point inside the drawing (gradients), never to anything else.
    Regex("href\\s*=\\s*[\"']([^\"']*)[\"']").findAll(checked).forEach {
        require(it.groupValues[1].startsWith("#")) { "The drawing contained unsafe content. Try again." }
    }
    Regex("url\\(\\s*['\"]?([^)'\"]*)").findAll(lower).forEach {
        require(it.groupValues[1].startsWith("#")) { "The drawing contained unsafe content. Try again." }
    }
    Regex("</?\\s*([a-zA-Z][\\w:.-]*)").findAll(svg).forEach {
        require(it.groupValues[1].lowercase() in SVG_ELEMENTS) { "The drawing used an unsupported element (${it.groupValues[1]}). Try again." }
    }
    return svg
}

/** A drawing ready to place: the picture object and its PNG bytes for the preview. */
class ClaudeDrawing(val ink: Ink, val png: ByteArray)

/** Renders [svg] (already sanitized) to a transparent picture about 60% of the page wide. */
internal fun renderClaudeDrawing(svg: String, pageSize: PageSize): ClaudeDrawing {
    val document = SVG.getFromString(svg)
    val box = document.documentViewBox
    val aspect = when {
        box != null && box.width() > 0f && box.height() > 0f -> box.width() / box.height()
        document.documentAspectRatio > 0f -> document.documentAspectRatio
        else -> 4f / 3f
    }.coerceIn(0.2f, 5f)
    val longest = 1600
    val width = if (aspect >= 1f) longest else (longest * aspect).toInt().coerceAtLeast(1)
    val height = if (aspect >= 1f) (longest / aspect).toInt().coerceAtLeast(1) else longest
    val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        bitmap.eraseColor(AndroidColor.TRANSPARENT)
        document.renderToCanvas(Canvas(bitmap), RectF(0f, 0f, width.toFloat(), height.toFloat()))
        val png = ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        val ratio = height.toFloat() / width
        val w = minOf(0.6f, 0.6f * pageSize.height / (pageSize.width * ratio))
        val h = w * pageSize.width * ratio / pageSize.height
        val ink = Ink(objectPoints(0.2f, 0.2f, 0.2f + w, 0.2f + h), AndroidColor.BLACK, 1f, InkTool.IMAGE, image = bitmap.encoded())
        return ClaudeDrawing(ink, png)
    } finally { bitmap.recycle() }
}

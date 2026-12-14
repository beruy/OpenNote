package com.opennote.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import ru.noties.jlatexmath.JLatexMathDrawable

/**
 * A typeset formula is a picture whose text holds its LaTeX source after this prefix. Files, sync, export and older
 * app versions therefore need no new object type: they see an ordinary picture.
 */
internal const val FORMULA_PREFIX = "opennote-formula:"

/** The LaTeX source of a typeset formula object, or null for any other object. */
val Ink.formulaLatex: String?
    get() = if (tool == InkTool.IMAGE && !isBackground && text.startsWith(FORMULA_PREFIX)) text.removePrefix(FORMULA_PREFIX) else null

/** A typeset formula ready to place: its LaTeX and the picture of it. */
internal class TypesetFormula(val latex: String, val image: String, val width: Int, val height: Int)

/** [latex] drawn in [color] on a transparent background, or null when it cannot be typeset. */
internal fun typesetFormula(latex: String, color: Int, textSize: Float = 96f): Bitmap? = runCatching {
    require(latex.isNotBlank())
    val drawable = JLatexMathDrawable.builder(latex).textSize(textSize).color(color).padding(8).build()
    val width = drawable.intrinsicWidth.coerceIn(1, 4096)
    val height = drawable.intrinsicHeight.coerceIn(1, 4096)
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(bitmap))
    }
}.getOrNull()

/** [latex] typeset and encoded for a picture object, or null when it cannot be typeset. */
internal fun typesetFormulaPicture(latex: String, color: Int): TypesetFormula? {
    val bitmap = typesetFormula(latex, color) ?: return null
    return try { TypesetFormula(latex, bitmap.encoded(), bitmap.width, bitmap.height) } finally { bitmap.recycle() }
}

/**
 * The formula object for [formula], placed with its top-left corner at ([left], [top]) (page fractions) and about
 * [height] page units tall, like the handwriting it replaces. It shrinks to stay on the page.
 */
internal fun formulaInk(formula: TypesetFormula, color: Int, left: Float, top: Float, height: Float, page: PageSize): Ink {
    var h = (height / page.height).coerceIn(.01f, .9f)
    var w = h * page.height * formula.width / formula.height / page.width
    val room = 1f - left.coerceIn(0f, .99f)
    if (w > room) { h *= room / w; w = room }
    val x = left.coerceIn(0f, 1f - w)
    val y = top.coerceIn(0f, 1f - h)
    return Ink(objectPoints(x, y, x + w, y + h), color, 1f, InkTool.IMAGE, image = formula.image,
        text = FORMULA_PREFIX + formula.latex)
}

/**
 * Handwritten formula to LaTeX on this tablet with Pix2Text-MFR 1.5 (MIT licence, huggingface.co/breezedeus/pix2text-mfr-1.5):
 * a DeiT encoder reads a picture of the formula and a TrOCR decoder writes LaTeX tokens. The model (about 120 MB) is
 * downloaded once from a fixed revision, so it cannot change underneath the app; after that it works offline.
 * Calls block: run them off the main thread.
 */
internal object FormulaRecognizer {
    private const val REVISION = "1cef9f0bdcd6a4c63df7de1311fb0894593340cc"
    private const val SOURCE = "https://huggingface.co/breezedeus/pix2text-mfr-1.5/resolve/$REVISION/"
    /** Files with their approximate size; less than half of it means an error page or a broken download. */
    private val FILES = listOf("encoder_model.onnx" to 87_500_000L, "decoder_model.onnx" to 32_000_000L, "tokenizer.json" to 113_000L)
    const val DOWNLOAD_MB = 120
    private const val IMAGE_SIZE = 384
    private const val START = 1L
    private const val END = 2L
    private const val MAX_TOKENS = 256

    private class Model(val encoder: OrtSession, val decoder: OrtSession, val pieces: Array<String?>, val special: Set<Int>)
    private var model: Model? = null

    private fun directory(context: Context) = File(context.filesDir, "formula-model/${REVISION.take(12)}")

    fun installed(context: Context): Boolean =
        FILES.all { (name, size) -> File(directory(context), name).length() >= size / 2 }

    /** Downloads the missing model files; [progress] receives the whole percentage done. */
    fun download(context: Context, progress: (Int) -> Unit) {
        val folder = directory(context).apply { mkdirs() }
        val total = FILES.sumOf { it.second }
        var done = 0L
        var reported = -1
        for ((name, size) in FILES) {
            val target = File(folder, name)
            if (target.length() >= size / 2) { done += size; continue }
            val partial = File(folder, "$name.part")
            val connection = URL(SOURCE + name).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 60_000
                if (connection.responseCode !in 200..299) throw IOException("The formula model download failed (HTTP ${connection.responseCode})")
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            done += count
                            val percent = (done * 100 / total).toInt().coerceIn(0, 99)
                            if (percent != reported) { reported = percent; progress(percent) }
                        }
                    }
                }
            } finally { connection.disconnect() }
            if (partial.length() < size / 2) { partial.delete(); throw IOException("The formula model download was incomplete. Please try again.") }
            if (!partial.renameTo(target)) throw IOException("Could not save the formula model")
        }
        progress(100)
    }

    @Synchronized private fun load(context: Context): Model {
        model?.let { return it }
        require(installed(context)) { "The formula model is not downloaded yet" }
        val folder = directory(context)
        val environment = OrtEnvironment.getEnvironment()
        val encoder = environment.createSession(File(folder, "encoder_model.onnx").path, OrtSession.SessionOptions())
        val decoder = environment.createSession(File(folder, "decoder_model.onnx").path, OrtSession.SessionOptions())
        val tokenizer = JSONObject(File(folder, "tokenizer.json").readText())
        val (pieces, special) = tokenizerPieces(tokenizer)
        return Model(encoder, decoder, pieces, special).also { model = it }
    }

    /** The LaTeX written with [strokes]. */
    fun recognize(context: Context, strokes: List<Ink>, page: PageSize): String {
        val model = load(context)
        val environment = OrtEnvironment.getEnvironment()
        val picture = renderFormulaStrokes(strokes, page)
        val pixels = try { pixelValues(picture) } finally { picture.recycle() }
        val tokens = mutableListOf(START)
        OnnxTensor.createTensor(environment, pixels, longArrayOf(1, 3, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())).use { input ->
            model.encoder.run(mapOf(model.encoder.inputNames.first() to input)).use { encoded ->
                val hidden = encoded.get(0) as OnnxTensor
                val positions = hidden.info.shape[1]
                OnnxTensor.createTensor(environment, LongBuffer.wrap(LongArray(positions.toInt()) { 1L }), longArrayOf(1, positions)).use { mask ->
                    // Greedy decoding, as Pix2Text does. The exported decoder has no cache, so each step reads all tokens.
                    while (tokens.size <= MAX_TOKENS) {
                        val next = nextToken(environment, model.decoder, tokens, hidden, mask)
                        if (next == END) break
                        tokens += next
                    }
                }
            }
        }
        return decodeFormulaTokens(tokens.drop(1).map(Long::toInt), model.pieces, model.special)
    }

    private fun nextToken(environment: OrtEnvironment, decoder: OrtSession, tokens: List<Long>, hidden: OnnxTensor, mask: OnnxTensor): Long =
        OnnxTensor.createTensor(environment, LongBuffer.wrap(tokens.toLongArray()), longArrayOf(1, tokens.size.toLong())).use { ids ->
            val inputs = decoder.inputNames.associateWith { name ->
                when {
                    name.contains("encoder_hidden_states") -> hidden
                    name.contains("encoder_attention_mask") -> mask
                    name.contains("input_ids") -> ids
                    else -> throw IllegalStateException("Unexpected formula model input $name")
                }
            }
            decoder.run(inputs).use { result ->
                val logits = result.get(0) as OnnxTensor
                val size = logits.info.shape[2].toInt()
                val values = logits.floatBuffer
                val offset = (tokens.size - 1) * size
                var best = 0
                for (index in 1 until size) if (values.get(offset + index) > values.get(offset + best)) best = index
                best.toLong()
            }
        }

    /** Pixels as the model's DeiT processor prepares them: RGB, channels first, scaled to -1..1. */
    private fun pixelValues(bitmap: Bitmap): FloatBuffer {
        val scaled = Bitmap.createScaledBitmap(bitmap, IMAGE_SIZE, IMAGE_SIZE, true)
        val area = IMAGE_SIZE * IMAGE_SIZE
        val colors = IntArray(area)
        scaled.getPixels(colors, 0, IMAGE_SIZE, 0, 0, IMAGE_SIZE, IMAGE_SIZE)
        if (scaled !== bitmap) scaled.recycle()
        val values = FloatBuffer.allocate(3 * area)
        for (shift in intArrayOf(16, 8, 0)) for (color in colors) values.put(((color shr shift) and 0xFF) / 127.5f - 1f)
        values.rewind()
        return values
    }
}

/** The strokes drawn black on white, cropped to them with a margin; the longest side is about 768 pixels. */
internal fun renderFormulaStrokes(strokes: List<Ink>, page: PageSize): Bitmap {
    val box = selectionBounds(strokes, strokes.indices.toSet()) ?: throw IllegalArgumentException("Select a handwritten formula")
    val width = ((box.maxX - box.minX) * page.width).coerceAtLeast(1f)
    val height = ((box.maxY - box.minY) * page.height).coerceAtLeast(1f)
    val margin = maxOf(width, height) * .06f + 4f
    val scale = 768f / (maxOf(width, height) + 2 * margin)
    val bitmap = Bitmap.createBitmap(((width + 2 * margin) * scale).roundToInt().coerceAtLeast(16),
        ((height + 2 * margin) * scale).roundToInt().coerceAtLeast(16), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(android.graphics.Color.WHITE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK; style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    fun x(value: Float) = (value * page.width - box.minX * page.width + margin) * scale
    fun y(value: Float) = (value * page.height - box.minY * page.height + margin) * scale
    for (ink in strokes) {
        if (ink.points.isEmpty()) continue
        paint.strokeWidth = (ink.width * scale).coerceIn(3f, 14f)
        val path = Path().apply {
            moveTo(x(ink.points[0].x), y(ink.points[0].y))
            if (ink.points.size == 1) lineTo(x(ink.points[0].x) + .1f, y(ink.points[0].y))
            for (point in ink.points.drop(1)) lineTo(x(point.x), y(point.y))
        }
        canvas.drawPath(path, paint)
    }
    return bitmap
}

/** Token pieces by id and the special token ids, from a Hugging Face tokenizer.json (Unigram or BPE). */
internal fun tokenizerPieces(tokenizer: JSONObject): Pair<Array<String?>, Set<Int>> {
    val model = tokenizer.getJSONObject("model")
    val pieces = mutableMapOf<Int, String>()
    when (val vocab = model.get("vocab")) {
        is JSONArray -> for (id in 0 until vocab.length()) pieces[id] = vocab.getJSONArray(id).getString(0)
        is JSONObject -> for (piece in vocab.keys()) pieces[vocab.getInt(piece)] = piece
        else -> throw IllegalArgumentException("Unsupported formula tokenizer")
    }
    val special = mutableSetOf<Int>()
    tokenizer.optJSONArray("added_tokens")?.let { added ->
        for (index in 0 until added.length()) {
            val token = added.getJSONObject(index)
            pieces[token.getInt("id")] = token.getString("content")
            if (token.optBoolean("special")) special += token.getInt("id")
        }
    }
    val array = arrayOfNulls<String>((pieces.keys.maxOrNull() ?: -1) + 1)
    pieces.forEach { (id, piece) -> array[id] = piece }
    return array to special
}

/** Joins token pieces into LaTeX: "▁" (sentencepiece) and "Ġ" (byte-level BPE) mark spaces. */
internal fun decodeFormulaTokens(ids: List<Int>, pieces: Array<String?>, special: Set<Int>): String =
    ids.filter { it !in special }.mapNotNull { pieces.getOrNull(it) }.joinToString("")
        .replace('▁', ' ').replace('Ġ', ' ').replace(Regex("\\s+"), " ").trim()

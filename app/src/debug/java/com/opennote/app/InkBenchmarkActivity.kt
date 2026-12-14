package com.opennote.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.sin

/** Standalone debug measurement. No ViewModel, persistence, authentication, or instrumented runner. */
class InkBenchmarkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sandbox = intent.getBooleanExtra("sandbox", false)
        val style = runCatching { PenStyle.valueOf(intent.getStringExtra("inkStyle").orEmpty()) }.getOrDefault(PenStyle.NATURAL)
        val marker = intent.getBooleanExtra("marker", false)
        setContent { MaterialTheme { if (sandbox) InkSandbox(style, marker) else Benchmark() } }
    }
}

@Composable
private fun Benchmark() {
    val page = remember {
        val strokes = List(600) { index ->
            val col = index % 20; val row = index / 20
            val points = List(80) { n ->
                val t = n / 79f
                InkPoint(0.03f + col * 0.047f + t * 0.037f,
                    0.025f + row * 0.032f + sin(t * 15f + index) * 0.009f,
                    0.4f + 0.5f * sin(t * 3.14f))
            }
            Ink(points, if (index % 5 == 0) 0xFF2456D9.toInt() else 0xFF18243B.toInt(), 2.5f,
                penStyle = PenStyle.entries[index % 5])
        }
        NoteDocument(strokes = strokes, template = PageTemplate.GRID)
    }
    val cache = remember { CommittedPageCache() }
    val stats = remember { DrawStats() }
    var tick by remember { mutableIntStateOf(0) }
    var phase by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf("Warming up") }
    val samples = remember { mutableListOf<Long>() }
    LaunchedEffect(Unit) {
        repeat(2) { stage ->
            phase = stage; samples.clear()
            repeat(180) { frame -> withFrameNanos { tick = frame + 1 } }
            val sorted = samples.sorted()
            if (sorted.isNotEmpty()) {
                val summary = "%s: n=%d mean=%.3f ms p50=%.3f ms p95=%.3f ms".format(java.util.Locale.ROOT,
                    if (stage == 0) "full-redraw" else "cached-page", sorted.size,
                    sorted.average() / 1e6, sorted[sorted.size / 2] / 1e6, sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.lastIndex)] / 1e6)
                Log.i("InkBenchmark", summary)
                result = summary
            }
        }
        phase = 2
        Log.i("InkBenchmark", "complete: 600 strokes / 48000 points; cache builds=${cache.builds}")
    }
    Column(Modifier.fillMaxSize()) {
        Text("Synthetic full page: 600 strokes / 48,000 points", Modifier.padding(8.dp))
        Text(if (phase == 0) "Before: full page redraw" else "After: committed page cache", Modifier.padding(8.dp))
        Text(result, Modifier.padding(8.dp))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Canvas(Modifier.fillMaxSize()) {
                val frame = tick
                val start = System.nanoTime()
                val view = PageViewport(size.width, size.height)
                val bitmap = if (phase > 0) cache.obtain(page, view, size.width.toInt(), size.height.toInt(), this, layoutDirection) else null
                if (bitmap != null) drawImage(bitmap) else drawCommittedPage(page, view)
                val live = Ink(List(100) { n -> InkPoint(0.1f + n * 0.007f,
                    0.5f + sin(n * 0.1f + frame * 0.025f) * 0.04f, 0.7f) }, 0xFFB32332.toInt(), 4f)
                drawPageInk(live, view)
                stats.drawNanos = System.nanoTime() - start; stats.frames++
                if (frame > 30 && phase < 2) samples += stats.drawNanos
            }
            DrawingStatsLabel(stats, page.strokes)
        }
    }
}

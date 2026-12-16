package com.opennote.app.reader.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.platform.ReadingControls
import com.opennote.app.reader.platform.ReadingSession
import com.opennote.app.reader.platform.SpeechOutput
import com.opennote.app.reader.speech.ReadingStats
import com.opennote.app.reader.speech.SpeechUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads a list of sentences aloud with the voice chosen in the settings. The next sentence is
 * synthesized while the current one plays, so neural voices start without gaps.
 *
 * With a [title], reading goes on in the background and with the screen off, and the media
 * notification, the lock screen and headset buttons control it.
 */
/**
 * How much speech, in seconds, is synthesized ahead of the sentence being heard. Counting seconds
 * rather than sentences keeps a steady reserve whether the sentences are short or long; with a slow
 * neural voice this reserve is what bridges the long sentences. Neural voices report the real
 * length of their audio; for system voices it is estimated from the text.
 */
private const val AHEAD_SECONDS = 45f

/** Sentences asked for at once from an online voice (DeepInfra allows 100 requests a minute). */
private const val CLOUD_PARALLEL = 4

/** Spoken English runs at about 15 characters a second at normal speed. */
private fun estimatedSeconds(unit: SpeechUnit, rate: Float) = unit.spoken.length / 15f / rate.coerceAtLeast(0.1f)

class ReadAloudController(
    private val state: AppState,
    private val scope: CoroutineScope,
    private val title: String? = null,
) : ReadingControls {
    var units by mutableStateOf<List<SpeechUnit>>(emptyList())
        private set
    var index by mutableIntStateOf(-1)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set

    /** Called when the last sentence has been read (e.g. to continue with the next chapter or page). */
    var onFinished: (() -> Unit)? = null

    /**
     * Supplies the sentences that follow (the next page), or null at the end. They join the queue
     * while the last sentences are still playing, so there is no pause between pages.
     */
    var more: (suspend () -> List<SpeechUnit>?)? = null

    private var job: Job? = null
    private var output: SpeechOutput? = null
    private var outputKey: String? = null

    val current: SpeechUnit? get() = units.getOrNull(index)
    val active: Boolean get() = units.isNotEmpty()

    /** Called with each sentence (and its number) as it starts playing, to remember where reading stopped. */
    var onHeard: ((SpeechUnit, Int) -> Unit)? = null

    /** Reads [newUnits] aloud, starting with sentence number [from]. */
    fun start(newUnits: List<SpeechUnit>, from: Int = 0) {
        job?.cancel()
        units = newUnits
        index = if (newUnits.isEmpty()) -1 else from.coerceIn(0, newUnits.size - 1)
        if (newUnits.isEmpty()) {
            playing = false
            onFinished?.invoke()
        } else resume()
    }

    fun resume() {
        if (units.isEmpty()) return
        if (index !in units.indices) index = 0
        job?.cancel()
        playing = true
        job = scope.launch { readLoop() }
        publish()
    }

    override fun play() = resume()

    override fun pause() {
        halt()
        publish()
    }

    private fun halt() {
        playing = false
        job?.cancel()
        job = null
        loading = false
        state.platform.speech.keepScreenOn(false)
    }

    override fun stop() {
        halt()
        units = emptyList()
        index = -1
        more = null
        publish()
    }

    override fun next() = skip(1)

    override fun previous() = skip(-1)

    fun skip(delta: Int) {
        if (units.isEmpty()) return
        val wasPlaying = playing
        halt()
        index = (index + delta).coerceIn(0, units.size - 1)
        if (wasPlaying) resume() else publish()
    }

    /** Tells the background service what is being read; ends it when nothing is. */
    private fun publish() {
        val name = title ?: return
        val session = if (units.isEmpty()) null else ReadingSession(name, current?.text.orEmpty(), playing)
        runCatching { state.platform.speech.background(this, session) }
    }

    fun close() {
        stop()
        val open = output
        output = null
        outputKey = null
        open?.let { runCatching { it.close() } }
    }

    private suspend fun openOutput(settings: com.opennote.app.reader.core.ReaderSettings = state.settings): SpeechOutput {
        // Every setting that changes the voice belongs in the key, or a changed choice would keep the old voice.
        val key = listOf(
            settings.speechEngine, settings.systemEngine, settings.systemVoice, settings.kokoroVoice,
            settings.cloudModel, settings.cloudVoice, settings.speechRate,
        ).joinToString("|")
        output?.let { if (outputKey == key) return it }
        output?.let { runCatching { it.close() } }
        output = null
        val created = state.platform.speech.open(settings)
        output = created
        outputKey = key
        return created
    }

    private suspend fun readLoop() {
        state.platform.speech.keepScreenOn(true)
        try {
            coroutineScope {
                loading = true
                val settings = state.settings
                val out = openOutput(settings)
                // Synthesis runs ahead of playback until about AHEAD_SECONDS of speech is waiting.
                // Both loops run on the main thread, so they share these counters safely.
                val ready = Channel<Triple<Int, Any, Float>>(Channel.UNLIMITED)
                var waiting = 0
                var waitingSeconds = 0f
                val first = index
                var stats = ReadingStats(settings.speechEngine)
                fun now() = System.nanoTime() / 1e9f
                // An online voice answers several requests at once, so a few sentences are asked for
                // together; they are still played in order. A voice on this tablet works one at a time.
                val parallel = if (settings.speechEngine == "cloud") CLOUD_PARALLEL else 1
                val producer = launch {
                    var position = first
                    var ended = false
                    // Sentences being synthesized, oldest first, each with its synthesis time.
                    val inFlight = ArrayDeque<Pair<Int, Deferred<Pair<Any, Float>>>>()
                    while (true) {
                        val bufferFull = waiting >= 2 && waitingSeconds >= AHEAD_SECONDS
                        if (!ended && !bufferFull && position >= units.size) {
                            val extra = more?.invoke()
                            if (extra.isNullOrEmpty()) ended = true else units = units + extra
                        }
                        if (!bufferFull && inFlight.size < parallel && position < units.size) {
                            val text = units[position].spoken
                            inFlight.addLast(position to async(Dispatchers.Default) {
                                val started = now()
                                val audio = out.prepare(text)
                                audio to (now() - started)
                            })
                            position++
                            continue
                        }
                        if (inFlight.isEmpty()) {
                            if (ended && position >= units.size) break
                            delay(200)
                            continue
                        }
                        val (done, request) = inFlight.removeFirst()
                        val (audio, took) = request.await()
                        val length = out.seconds(audio)
                        stats = stats.synthesized(took, length)
                        val seconds = length ?: estimatedSeconds(units[done], settings.speechRate)
                        waiting++
                        waitingSeconds += seconds
                        ready.send(Triple(done, audio, seconds))
                    }
                    ready.close()
                }
                var askedAt = now()
                for ((position, prepared, seconds) in ready) {
                    waiting--
                    waitingSeconds -= seconds
                    stats = stats.heard(now() - askedAt, first = position == first)
                    state.readingStats = stats
                    loading = false
                    if (!playing) break
                    runCatching { onHeard?.invoke(units[position], position) }
                    out.play(prepared)
                    delay(units[position].pauseAfterMs)
                    index = position + 1
                    if (index in units.indices) publish()
                    loading = true
                    askedAt = now()
                }
                producer.cancel()
            }
            if (playing && index >= units.size) {
                playing = false
                state.platform.speech.keepScreenOn(false)
                publish()
                onFinished?.invoke()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            playing = false
            state.platform.speech.keepScreenOn(false)
            publish()
            state.message = "${Strings.readAloudError} ${e.message ?: e::class.simpleName}"
        } finally {
            loading = false
        }
    }

    /** Reads one sample sentence with the current settings (for "Try" in the settings). */
    suspend fun sample(text: String, settings: com.opennote.app.reader.core.ReaderSettings = state.settings) {
        val out = openOutput(settings)
        val prepared = withContext(Dispatchers.Default) { out.prepare(text) }
        out.play(prepared)
    }
}

/** Play/pause and sentence skipping, shown while reading aloud; [caption] is the sentence being read. */
@Composable
fun ReadAloudBar(
    controller: ReadAloudController,
    caption: String?,
    modifier: Modifier = Modifier,
    options: @Composable () -> Unit = {},
) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 6.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { controller.skip(-1) }) { Icon(AppIcons.SkipPrevious, Strings.previousSentence) }
            IconButton(onClick = { if (controller.playing) controller.pause() else controller.resume() }) {
                if (controller.loading && controller.playing) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Icon(if (controller.playing) AppIcons.Pause else AppIcons.Play, if (controller.playing) Strings.pauseReading else Strings.readAloud)
                }
            }
            IconButton(onClick = { controller.skip(1) }) { Icon(AppIcons.SkipNext, Strings.nextSentence) }
            Spacer(Modifier.width(8.dp))
            Text(
                caption ?: "",
                Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
            options()
            IconButton(onClick = { controller.stop() }) { Icon(AppIcons.Stop, Strings.stopReading) }
        }
    }
}

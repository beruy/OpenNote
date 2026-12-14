package com.opennote.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.*
import java.util.Locale

/**
 * Reads page text aloud with the tablet's own offline voices, switching voice whenever a part changes language.
 * Nothing is uploaded. [onFinished] runs after the last part of the loaded page, so the caller can load the next page.
 */
class PageReader(context: Context, private val onFinished: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var generation = 0
    private var closed = false
    private val voices = mutableMapOf<String, Voice?>()
    var ready by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    var index by mutableIntStateOf(0); private set
    internal var segments by mutableStateOf(emptyList<ReadingSegment>()); private set
    var speed by mutableFloatStateOf(1f); private set
    var status by mutableStateOf("Preparing device voice…"); private set
    /** Plays as soon as the speech engine is ready, when play was asked for before that. */
    private var pendingPlay = false

    init {
        engine = TextToSpeech(context.applicationContext) { code -> main.post {
            if (closed) return@post
            ready = code == TextToSpeech.SUCCESS
            status = if (ready) "Ready" else "No device speech engine is available"
            if (ready && pendingPlay) { pendingPlay = false; play() }
        } }
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { main.post {
                if (closed || !playing || utteranceId != "$generation:$index") return@post
                index++
                if (index < segments.size) speak() else { playing = false; status = "Page finished"; onFinished() }
            } }
            @Deprecated("Android compatibility callback")
            override fun onError(utteranceId: String?) { main.post {
                if (!closed && utteranceId == "$generation:$index") { playing = false; status = "Device speech playback failed" }
            } }
        })
    }

    /** Replaces what is read with [parts], from part [start]; reading continues at once when [play] is true. */
    internal fun load(parts: List<ReadingSegment>, start: Int = 0, play: Boolean = false, message: String? = null) {
        generation++; engine?.stop(); playing = false
        segments = parts; index = start.coerceIn(0, (parts.size - 1).coerceAtLeast(0))
        status = message ?: if (parts.isEmpty()) "Nothing to read on this page" else "Part ${index + 1} of ${parts.size}"
        if (play && parts.isNotEmpty()) play()
    }

    fun play() {
        if (closed || segments.isEmpty()) return
        if (!ready) { pendingPlay = true; return }
        if (index >= segments.size) index = 0
        generation++; playing = true; speak()
    }

    /** A missing voice is looked up again next time, so a voice installed meanwhile is found. */
    private fun voiceFor(tag: String): Voice? = voices[tag] ?: run {
        val locale = Locale.forLanguageTag(tag)
        engine?.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
            .sortedBy { if (it.locale.country == locale.country) 0 else 1 }.firstOrNull()
    }?.also { voices[tag] = it }

    private fun speak() {
        val part = segments.getOrNull(index) ?: return
        val voice = voiceFor(part.language)
        if (voice == null) {
            playing = false
            val name = ReadingLanguage.entries.firstOrNull { it.tag == part.language }?.label ?: part.language
            status = "Install an offline $name voice: Android Settings › Text-to-speech"
            return
        }
        if (engine?.voice != voice) engine?.voice = voice
        engine?.setSpeechRate(speed)
        val result = engine?.speak(part.text, TextToSpeech.QUEUE_FLUSH, null, "$generation:$index")
        if (result == TextToSpeech.ERROR) { playing = false; status = "Device speech playback failed" }
        else status = "Part ${index + 1} of ${segments.size}"
    }

    fun pause() {
        pendingPlay = false
        if (!playing) return
        generation++; playing = false; engine?.stop(); status = "Paused at part ${index + 1} of ${segments.size}"
    }

    /** Moves to part [part] of this page, reading on from there if reading was on. */
    fun seek(part: Int) {
        val resume = playing
        generation++; playing = false; engine?.stop()
        index = part.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
        status = "Part ${index + 1} of ${segments.size}"
        if (resume) play()
    }

    fun changeSpeed(value: Float) {
        speed = value.coerceIn(.5f, 2f)
        if (playing) { generation++; engine?.stop(); speak() }
    }

    fun close() { closed = true; generation++; playing = false; engine?.stop(); engine?.shutdown(); engine = null }
}

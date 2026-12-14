package com.opennote.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.*
import java.util.Locale

/** Generated study narration read using an installed device voice; no audio upload is needed. */
class GuidedNarrator(context: Context, private val onParagraph: (Int) -> Unit = {}) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var generation = 0
    private var closed = false
    private var language = "tr-TR"
    var ready by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    var index by mutableIntStateOf(0); private set
    var segments by mutableStateOf(emptyList<String>()); private set
    var speed by mutableFloatStateOf(1f); private set
    var status by mutableStateOf("Preparing device voice…"); private set
    init {
        engine = TextToSpeech(context.applicationContext) { code -> main.post {
            if (!closed) { ready = code == TextToSpeech.SUCCESS; status = if (ready) "Ready" else "No device speech engine is available" }
        } }
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { main.post {
                if (!closed && playing && utteranceId == "$generation:$index") {
                    index++
                    if (index >= segments.size) { playing = false; status = "Finished" } else speak()
                }
            } }
            @Deprecated("Android compatibility callback")
            override fun onError(utteranceId: String?) { main.post {
                if (!closed && utteranceId == "$generation:$index") { playing = false; status = "Device speech playback failed" }
            } }
        })
    }
    fun load(audio: GuidedStudyAudio) {
        pause(); language = audio.language; segments = narrationSegments(audio.script); index = 0
        status = if (ready) "Ready" else status
    }
    fun play() {
        if (!ready || segments.isEmpty() || closed) return
        val locale = Locale.forLanguageTag(language)
        val result = engine?.setLanguage(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            status = "Install a device voice for $language to listen"; return
        }
        val voice = engine?.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
            .sortedBy { if (it.locale.country == locale.country) 0 else 1 }.firstOrNull()
        if (voice == null) { status = "Install an offline device voice for $language to listen"; return }
        engine?.voice = voice
        if (index >= segments.size) index = 0
        generation++; playing = true; speak()
    }
    private fun speak() {
        onParagraph(index)
        engine?.setSpeechRate(speed)
        val result = engine?.speak(segments[index], TextToSpeech.QUEUE_FLUSH, null, "$generation:$index")
        if (result == TextToSpeech.ERROR) { playing = false; status = "Device speech playback failed" }
        else status = "Paragraph ${index + 1} of ${segments.size}"
    }
    fun pause() { generation++; playing = false; engine?.stop(); status = "Paused (resumes from this paragraph)" }
    fun seek(paragraph: Int) {
        val resume = playing; pause(); index = paragraph.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
        if (resume) play()
        else onParagraph(index)
    }
    fun changeSpeed(value: Float) { speed = value.coerceIn(.5f, 2f); if (playing) { pause(); play() } }
    fun close() { closed = true; generation++; playing = false; engine?.stop(); engine?.shutdown(); engine = null }
}

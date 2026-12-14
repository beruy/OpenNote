package com.opennote.app

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Transcription with the device's own speech recognizer (Samsung or Google), reading the recording
 * from a file instead of the microphone. Needs Android 13; prefers the on-device recognizer.
 */
internal object AndroidSpeechTranscriber {
    fun available(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(context)

    fun onDevice(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /** BCP 47 tag for the recognizer; Android has no automatic choice between Turkish and English. */
    fun languageTag(language: ReadingLanguage): String = when (language) {
        ReadingLanguage.ENGLISH -> "en-US"
        ReadingLanguage.TURKISH -> "tr-TR"
        ReadingLanguage.AUTO -> if (java.util.Locale.getDefault().language == "en") "en-US" else "tr-TR"
    }

    /** Must not run on the main thread: it waits for the recognizer, which works on the main thread. */
    @androidx.annotation.RequiresApi(33)
    fun transcribe(context: Context, samples: FloatArray, language: ReadingLanguage, cancelled: () -> Boolean = { false }): String {
        check(Looper.myLooper() != Looper.getMainLooper())
        val pcm = File.createTempFile("speech-", ".pcm", context.cacheDir)
        try {
            pcm.writeBytes(AudioDecoding.pcm16(samples))
            val descriptor = ParcelFileDescriptor.open(pcm, ParcelFileDescriptor.MODE_READ_ONLY)
            val main = Handler(Looper.getMainLooper())
            val parts = mutableListOf<String>()
            var failure: String? = null
            val finished = CountDownLatch(1)
            var recognizer: SpeechRecognizer? = null
            main.post {
                runCatching {
                    val next = if (onDevice(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                        else SpeechRecognizer.createSpeechRecognizer(context)
                    recognizer = next
                    next.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                        override fun onSegmentResults(segmentResults: Bundle) { best(segmentResults)?.let(parts::add) }
                        override fun onEndOfSegmentedSession() { finished.countDown() }
                        override fun onResults(results: Bundle?) { best(results)?.let(parts::add); finished.countDown() }
                        override fun onError(error: Int) {
                            if (parts.isEmpty() || error != SpeechRecognizer.ERROR_NO_MATCH) failure = errorMessage(error)
                            finished.countDown()
                        }
                    })
                    next.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag(language))
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, descriptor)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, WhisperFeatures.SAMPLE_RATE)
                        putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                    })
                }.onFailure { failure = it.message ?: "The speech recognizer could not start."; finished.countDown() }
            }
            try {
                // Recognition reads faster than real time; allow the length of the audio plus a minute.
                val limit = samples.size / WhisperFeatures.SAMPLE_RATE + 60L
                var waited = 0L
                while (!finished.await(1, TimeUnit.SECONDS)) {
                    if (cancelled()) throw InterruptedException("Transcription cancelled")
                    if (++waited > limit) { failure = "The speech recognizer did not finish."; break }
                }
            } finally {
                main.post { recognizer?.let { runCatching { it.cancel() }; it.destroy() } }
                runCatching { descriptor.close() }
            }
            failure?.let { throw IllegalStateException(it) }
            return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        } finally { pcm.delete() }
    }

    private fun best(results: Bundle?): String? =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech was recognized in this recording."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "This language is not installed for the device's speech recognizer. Add it in the device's speech settings, or use Whisper."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
            "The device's speech recognizer needs the internet for this language. Try again online, or use Whisper."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The speech recognizer needs microphone permission."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech recognizer is busy. Try again in a moment."
        SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_AUDIO ->
            "The device's speech recognizer cannot read recordings. Use Whisper or OpenAI instead."
        else -> "The speech recognizer failed (error $error). Use Whisper or OpenAI instead."
    }
}

package com.opennote.app.reader.android

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import com.opennote.app.reader.core.ReaderSettings
import com.opennote.app.reader.core.replaceFile
import com.opennote.app.reader.drive.DriveApi
import com.opennote.app.reader.platform.DriveAuth
import com.opennote.app.reader.platform.SecretStore
import com.opennote.app.reader.speech.CloudVoice
import com.opennote.app.reader.platform.ReadingControls
import com.opennote.app.reader.platform.ReadingSession
import com.opennote.app.reader.platform.SpeechOutput
import com.opennote.app.reader.platform.SpeechSupport
import com.opennote.app.reader.platform.TtsEngineInfo
import com.opennote.app.reader.platform.VoiceInfo
import com.opennote.app.reader.speech.AudioTools
import com.opennote.app.reader.speech.TtsServer
import com.opennote.app.reader.speech.TtsServerInfo
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech as KokoroTts
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions as KokoroOptions

private const val KOKORO_FILE = "kokoro_int8_gpu_fp16.litertlm"
private const val KOKORO_URL = "https://huggingface.co/litert-community/Kokoro-82M/resolve/main/$KOKORO_FILE"

class AndroidSpeech(
    private val link: ReaderActivityLink,
    private val context: Context,
    private val drive: DriveAuth,
    private val secrets: SecretStore,
) : SpeechSupport {
    /** Voice models are large; they stay out of Android's cloud backup of OpenNote. */
    private val modelsDir = File(context.noBackupFilesDir, "reader-models")

    /** Address and key of the user's Chatterbox server in Colab, read from their Google Drive. */
    private var serverInfo: TtsServerInfo? = null

    private suspend fun server(refresh: Boolean): TtsServerInfo {
        // A fixed server (Modal) entered in the settings comes first.
        TtsServer.manual(secrets.get(TtsServer.URL_SECRET), secrets.get(TtsServer.KEY_SECRET))?.let { return it }
        if (!refresh) serverInfo?.let { return it }
        // The token may show Google's consent screen, which needs the main thread.
        val token = withContext(Dispatchers.Main) { drive.token() }
        val bytes = withContext(Dispatchers.IO) { DriveApi.readNewest(token, TtsServer.INFO_FILE) }
            ?: throw IOException(com.opennote.app.reader.core.Strings.serverNotFound)
        val info = TtsServer.parseInfo(String(bytes, Charsets.UTF_8))
            ?: throw IOException(com.opennote.app.reader.core.Strings.serverNotFound)
        serverInfo = info
        return info
    }
    private val modelFile = File(modelsDir, KOKORO_FILE)

    private val nano = NanoModel(modelsDir)
    override fun nanoInstalled() = nano.installed()
    override val nanoDownloadSize get() = nano.size
    override suspend fun downloadNano(onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean) =
        nano.download(onProgress, isCancelled)

    override val kokoroVoices = listOf(
        VoiceInfo("af_heart", "Heart (US ♀)"), VoiceInfo("af_bella", "Bella (US ♀)"), VoiceInfo("af_nicole", "Nicole (US ♀)"),
        VoiceInfo("af_sarah", "Sarah (US ♀)"), VoiceInfo("am_michael", "Michael (US ♂)"), VoiceInfo("am_adam", "Adam (US ♂)"),
        VoiceInfo("am_fenrir", "Fenrir (US ♂)"), VoiceInfo("bf_emma", "Emma (UK ♀)"), VoiceInfo("bf_isabella", "Isabella (UK ♀)"),
        VoiceInfo("bm_george", "George (UK ♂)"), VoiceInfo("bm_lewis", "Lewis (UK ♂)"),
    )

    override val kokoroDownloadSize = 295L * 1024 * 1024

    override val kokoroSupported get() = android.os.Build.VERSION.SDK_INT >= 28

    override fun kokoroInstalled() = kokoroSupported && modelFile.isFile && modelFile.length() > 50L * 1024 * 1024

    override fun background(owner: ReadingControls, session: ReadingSession?) {
        if (session != null) link.orNull()?.askForReaderNotifications()
        ReadingService.update(context, owner, session)
    }

    override fun keepScreenOn(on: Boolean) {
        val activity = link.orNull() ?: return
        activity.runOnUiThread {
            if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override suspend fun systemEngines(): List<TtsEngineInfo> {
        val tts = createSystemTts(null)
        try {
            val default = tts.defaultEngine
            return tts.engines.map { TtsEngineInfo(it.name, it.label, it.name == default) }
        } finally {
            tts.shutdown()
        }
    }

    override suspend fun systemVoices(enginePackage: String): List<VoiceInfo> {
        val tts = createSystemTts(enginePackage.ifEmpty { null })
        try {
            val voices = runCatching { tts.voices }.getOrNull().orEmpty()
                .filter { it.locale.language == "en" }
                .sortedWith(compareBy({ it.notInstalled }, { it.isNetworkConnectionRequired }, { it.locale.toLanguageTag() }, { it.name }))
            return voices.map { voice ->
                val label = buildString {
                    append(voice.locale.getDisplayCountry(Locale.ENGLISH).ifEmpty { voice.locale.toLanguageTag() })
                    append(" · ").append(voice.name)
                    if (voice.isNetworkConnectionRequired) append(" (online)")
                    if (voice.notInstalled) append(" (").append(com.opennote.app.reader.core.Strings.notDownloaded).append(")")
                }
                VoiceInfo(voice.name, label)
            }
        } finally {
            tts.shutdown()
        }
    }

    override suspend fun downloadKokoro(onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean): Unit = withContext(Dispatchers.IO) {
        modelFile.parentFile?.mkdirs()
        val temp = File(modelFile.parentFile, "$KOKORO_FILE.part")
        val connection = URI(KOKORO_URL).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = true
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download failed: HTTP $code")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: kokoroDownloadSize
            connection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L
                    var reported = 0L
                    while (true) {
                        if (isCancelled()) throw InterruptedException("Download cancelled")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done - reported > 2L * 1024 * 1024) {
                            onProgress(done, total)
                            reported = done
                        }
                    }
                    onProgress(done, total)
                }
            }
            replaceFile(temp, modelFile)
        } catch (e: Throwable) {
            temp.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun open(settings: ReaderSettings): SpeechOutput =
        if (settings.speechEngine == "server") {
            ServerOutput({ refresh -> server(refresh) }, settings.speechRate)
        } else if (settings.speechEngine == "cloud") {
            val key = secrets.get(CloudVoice.KEY_SECRET)?.takeIf { it.isNotBlank() }
                ?: throw IOException(com.opennote.app.reader.core.Strings.cloudNeedsKey)
            val model = CloudVoice.model(settings.cloudModel)
            CloudVoiceOutput(key, model, CloudVoice.voice(model, settings.cloudVoice), settings.speechRate)
        } else if (settings.speechEngine == "chatterbox") {
            check(nano.installed()) { com.opennote.app.reader.core.Strings.nanoMissing }
            NanoOutput(nano.dir, settings.speechRate)
        } else if (settings.speechEngine == "kokoro" && !kokoroSupported) {
            throw IOException(com.opennote.app.reader.core.Strings.kokoroRequiresPie)
        } else if (settings.speechEngine == "kokoro" && kokoroInstalled()) {
            withContext(Dispatchers.IO) { KokoroOutput(context, modelFile, settings.kokoroVoice, settings.speechRate) }
        } else {
            val tts = createSystemTts(settings.systemEngine.ifEmpty { null })
            SystemOutput(tts, settings.systemVoice, settings.speechRate)
        }

    private suspend fun createSystemTts(enginePackage: String?): TextToSpeech = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            lateinit var tts: TextToSpeech
            tts = TextToSpeech(context, { status ->
                if (status == TextToSpeech.SUCCESS) continuation.resume(tts)
                else {
                    tts.shutdown()
                    continuation.resumeWithException(IOException("The text-to-speech engine could not start"))
                }
            }, enginePackage)
            continuation.invokeOnCancellation { tts.shutdown() }
        }
    }
}

/** True for a voice whose data the engine still has to download. */
private val android.speech.tts.Voice.notInstalled: Boolean
    get() = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in features.orEmpty()

/** An installed engine (Samsung TTS, Google, …); the engine itself plays the sound. */
private class SystemOutput(private val tts: TextToSpeech, voiceName: String, rate: Float) : SpeechOutput {
    private val waiting = ConcurrentHashMap<String, CancellableContinuation<Unit>>()

    init {
        tts.setSpeechRate(rate)
        tts.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val chosen = voices.firstOrNull { it.name == voiceName }
            ?: voices.filter { it.locale.language == "en" && !it.isNetworkConnectionRequired && !it.notInstalled }
                .minByOrNull { if (it.locale.country == "US") 0 else 1 }
        if (chosen != null) tts.setVoice(chosen) else tts.setLanguage(Locale.US)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                utteranceId?.let { waiting.remove(it)?.resume(Unit) }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                utteranceId?.let { waiting.remove(it)?.resume(Unit) }
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                utteranceId?.let { waiting.remove(it)?.resume(Unit) }
            }
        })
    }

    override suspend fun prepare(text: String): Any = text

    override suspend fun play(prepared: Any): Unit = suspendCancellableCoroutine<Unit> { continuation ->
        val id = UUID.randomUUID().toString()
        waiting[id] = continuation
        continuation.invokeOnCancellation {
            waiting.remove(id)
            tts.stop()
        }
        if (tts.speak(prepared as String, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            waiting.remove(id)
            continuation.resume(Unit)
        }
    }

    override fun close() {
        tts.stop()
        tts.shutdown()
    }
}

/** Kokoro-82M through MediaPipe; the vocoder runs on the GPU when possible. Sound is played with AudioTrack. */
private class KokoroOutput(context: Context, model: File, voice: String, rate: Float) : PcmOutput() {
    private val engine: KokoroTts = createEngine(context, model, voice, rate)
    private val lock = Mutex()

    private fun createEngine(context: Context, model: File, voice: String, rate: Float): KokoroTts {
        fun build(delegate: Delegate): KokoroTts {
            val base = BaseOptions.builder().setModelAssetPath(model.absolutePath).setDelegate(delegate).build()
            // Order as in MediaPipe's Java sample: base options, voice, locale, speaking rate, target bucket, cache dir.
            // Bucket 0 uses the model's full length. A small bucket (64 phonemes) splits book
            // sentences into short pieces that are synthesized separately and sound choppy.
            val options = KokoroOptions(base, voice, null, rate, 0, context.cacheDir.absolutePath)
            return KokoroTts.create(options)
        }
        return try {
            build(Delegate.GPU)
        } catch (e: Exception) {
            build(Delegate.CPU)
        }
    }


    override suspend fun prepare(text: String): Any = withContext(Dispatchers.Default) {
        lock.withLock {
            val result = engine.synthesize(text)
            // Kokoro pauses long at commas: shorten those pauses to a natural length.
            val cleaned = AudioTools.shortenPauses(AudioTools.trimAndFade(result.samples, result.sampleRateHz), result.sampleRateHz)
            Audio(cleaned, result.sampleRateHz)
        }
    }

    override fun close() {
        super.close()
        runCatching { engine.close() }
    }
}

internal abstract class PcmOutput(private val speed: Float = 1f) : SpeechOutput {
    protected class Audio(val samples: FloatArray, val rate: Int)

    override fun seconds(prepared: Any): Float? =
        (prepared as? Audio)?.let { it.samples.size.toFloat() / it.rate / speed }
    private var track: AudioTrack? = null
    private var trackRate = 0

    override suspend fun play(prepared: Any): Unit = withContext(Dispatchers.IO) {
        val audio = prepared as Audio
        if (audio.samples.isEmpty()) return@withContext
        val player = trackFor(audio.rate)
        try {
            if (player.playState != AudioTrack.PLAYSTATE_PLAYING) player.play()
            val startHead = player.playbackHeadPosition
            var offset = 0
            val chunk = audio.rate / 10
            while (offset < audio.samples.size) {
                ensureActive()
                val n = min(chunk, audio.samples.size - offset)
                val written = player.write(audio.samples, offset, n, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) throw IOException("AudioTrack write failed ($written)")
                offset += written
            }
            // Wait until the last sample has actually been heard.
            while (player.playbackHeadPosition - startHead < audio.samples.size) {
                ensureActive()
                delay(15)
            }
        } catch (e: Throwable) {
            runCatching {
                player.pause()
                player.flush()
            }
            throw e
        }
    }

    private fun trackFor(rate: Int): AudioTrack {
        track?.let { if (trackRate == rate) return it }
        track?.release()
        val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val created = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(max(minBuffer, rate * 4 / 5))
            .build()
        if (speed != 1f) {
            try {
                created.playbackParams = android.media.PlaybackParams().setPitch(1f).setSpeed(speed)
            } catch (e: Exception) {
                created.release()
                throw e
            }
        }
        track = created
        trackRate = rate
        return created
    }

    override fun close() {
        runCatching { track?.release() }
        track = null
    }
}

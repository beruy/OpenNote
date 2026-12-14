package com.opennote.app

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.util.Base64
import java.io.File

/** Small self-contained clips are included in notebook backups. */
class AudioNotes(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var player: MediaPlayer? = null
    private var playback: File? = null
    @Suppress("DEPRECATION")
    fun start(onLimit: () -> Unit) {
        check(recorder == null)
        val target = File.createTempFile("recording-", ".m4a", context.cacheDir)
        val next = MediaRecorder()
        try {
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioEncodingBitRate(32000); next.setAudioSamplingRate(22050)
            next.setMaxDuration(600000); next.setMaxFileSize(2500000)
            next.setOutputFile(target.path)
            next.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED || what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) onLimit()
            }
            next.prepare(); next.start(); file = target; recorder = next
        } catch (error: Exception) { next.release(); target.delete(); throw error }
    }
    fun pause(paused: Boolean) { if (paused) recorder?.pause() else recorder?.resume() }
    fun stop(): Ink? {
        val current = recorder ?: return null
        val target = file
        recorder = null; file = null
        try {
            current.stop()
            require(target != null && target.length() in 1..3000000)
            val encoded = Base64.encodeToString(target.readBytes(), Base64.NO_WRAP)
            return Ink(objectPoints(0.1f,0.1f,0.8f,0.17f), 0xFF2456D9.toInt(), 24f, InkTool.AUDIO,
                text = "Audio recording - select to play", image = encoded)
        } finally { current.release(); target?.delete() }
    }
    fun play(ink: Ink, onEnd: () -> Unit) {
        stopPlaying()
        val target = File.createTempFile("playback-", ".m4a", context.cacheDir)
        playback = target
        try {
            target.writeBytes(Base64.decode(ink.image, Base64.NO_WRAP))
            val next = MediaPlayer(); player = next
            next.setDataSource(target.path)
            next.setOnCompletionListener { stopPlaying(); onEnd() }
            next.setOnErrorListener { _, _, _ -> stopPlaying(); onEnd(); true }
            next.prepare(); next.start()
        } catch (error: Exception) { stopPlaying(); throw error }
    }
    val duration: Int get() = player?.let { runCatching { it.duration }.getOrDefault(0) } ?: 0
    val position: Int get() = player?.let { runCatching { it.currentPosition }.getOrDefault(0) } ?: 0
    fun pausePlayback(paused: Boolean) { player?.let { if (paused) it.pause() else it.start() } }
    fun seek(positionMillis: Int) { player?.seekTo(positionMillis.coerceIn(0, duration)) }
    fun speed(value: Float) { player?.let { it.playbackParams = it.playbackParams.setSpeed(value.coerceIn(0.5f, 2f)) } }
    fun stopPlaying() { player?.release(); player = null; playback?.delete(); playback = null }
    fun close() { recorder?.release(); recorder = null; file?.delete(); file = null; stopPlaying() }
}

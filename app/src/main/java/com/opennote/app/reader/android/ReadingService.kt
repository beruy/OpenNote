package com.opennote.app.reader.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.opennote.app.MainActivity
import com.opennote.app.R
import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.platform.ReadingControls
import com.opennote.app.reader.platform.ReadingSession

/**
 * Keeps the app alive while a book is read aloud with the app in the background or the screen
 * off: a foreground service with a media notification, a media session (lock screen, headset
 * buttons), audio focus and a CPU wake lock while playing. The reading itself stays in the reader.
 */
class ReadingService : Service() {
    companion object {
        private const val CHANNEL = "reading"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_PLAY = "com.opennote.app.reader.action.PLAY"
        private const val ACTION_PAUSE = "com.opennote.app.reader.action.PAUSE"
        private const val ACTION_NEXT = "com.opennote.app.reader.action.NEXT"
        private const val ACTION_PREVIOUS = "com.opennote.app.reader.action.PREVIOUS"
        private const val ACTION_STOP = "com.opennote.app.reader.action.STOP"
        private const val WAKE_LOCK_MS = 4L * 60 * 60 * 1000

        // Everything here is touched on the main thread only.
        private var owner: ReadingControls? = null
        private var session: ReadingSession? = null
        private var instance: ReadingService? = null
        private var starting = false

        /** Called by the reader (main thread). Returns false if the service could not be started. */
        fun update(context: Context, from: ReadingControls, next: ReadingSession?): Boolean {
            if (next == null) {
                if (owner !== from) return true
                owner = null
                session = null
                instance?.shutDown()
                return true
            }
            owner = from
            session = next
            instance?.let {
                it.refresh()
                return true
            }
            if (starting) return true
            return try {
                context.startForegroundService(Intent(context, ReadingService::class.java))
                starting = true
                true
            } catch (e: Exception) {
                // Android refuses to start it while the app is in the background; reading goes on
                // as long as the app is visible.
                false
            }
        }
    }

    private lateinit var media: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var wakeLock: PowerManager.WakeLock
    private var focus: AudioFocusRequest? = null
    private var resumeOnFocus = false
    private var foreground = false

    private val noisy = object : BroadcastReceiver() {
        // Headphones unplugged or Bluetooth disconnected: pause instead of reading out loud.
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) owner?.pause()
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocus = false
                owner?.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // A call or a navigation prompt: pause, and go on when it is over.
                if (session?.playing == true) {
                    resumeOnFocus = true
                    owner?.pause()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnFocus) {
                    resumeOnFocus = false
                    owner?.play()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        starting = false
        audio = getSystemService(AudioManager::class.java)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenNote:readAloud")
            .apply { setReferenceCounted(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, Strings.readingChannel, NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        media = MediaSession(this, "OpenNote reader").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { owner?.play() }
                override fun onPause() { owner?.pause() }
                override fun onSkipToNext() { owner?.next() }
                override fun onSkipToPrevious() { owner?.previous() }
                override fun onStop() { owner?.stop() }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                    if (action == ACTION_STOP) owner?.stop()
                }
            })
            setSessionActivity(openAppIntent())
            isActive = true
        }
        ContextCompat.registerReceiver(
            this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        instance = this
        starting = false
        // Every start must be answered with startForeground, even one that only stops the service.
        goForeground()
        when (intent?.action) {
            ACTION_PLAY -> owner?.play()
            ACTION_PAUSE -> owner?.pause()
            ACTION_NEXT -> owner?.next()
            ACTION_PREVIOUS -> owner?.previous()
            ACTION_STOP -> owner?.stop()
        }
        if (session == null) shutDown() else refresh()
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val notification = buildNotification(session ?: ReadingSession(Strings.appName, "", false))
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foreground = true
    }

    /** Brings the notification, the media session, audio focus and the wake lock up to date. */
    private fun refresh() {
        val current = session ?: return
        media.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, current.caption)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, current.caption)
                .build(),
        )
        media.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP,
                )
                .addCustomAction(
                    PlaybackState.CustomAction.Builder(ACTION_STOP, Strings.stopReading, android.R.drawable.ic_menu_close_clear_cancel).build(),
                )
                .setState(
                    if (current.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1f,
                )
                .build(),
        )
        if (current.playing) {
            requestFocus()
            wakeLock.acquire(WAKE_LOCK_MS)
        } else if (wakeLock.isHeld) {
            wakeLock.release()
        }
        if (foreground) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(current))
    }

    private fun requestFocus() {
        if (focus != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        audio.requestAudioFocus(request)
        focus = request
    }

    private fun shutDown() {
        // A reading started from now on starts the service again.
        if (instance === this) instance = null
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        resumeOnFocus = false
        if (wakeLock.isHeld) wakeLock.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        starting = false
        runCatching { unregisterReceiver(noisy) }
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        if (wakeLock.isHeld) wakeLock.release()
        media.isActive = false
        media.release()
        super.onDestroy()
    }

    private fun buildNotification(current: ReadingSession): Notification {
        fun action(icon: Int, label: String, name: String, code: Int) = Notification.Action.Builder(
            Icon.createWithResource(this, icon),
            label,
            PendingIntent.getService(
                this, code, Intent(this, ReadingService::class.java).setAction(name),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()

        val playPause = if (current.playing) {
            action(android.R.drawable.ic_media_pause, Strings.pauseReading, ACTION_PAUSE, 1)
        } else {
            action(android.R.drawable.ic_media_play, Strings.readAloud, ACTION_PLAY, 2)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_reader_notification)
            .setContentTitle(current.title)
            .setContentText(current.caption)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(action(android.R.drawable.ic_media_previous, Strings.previousSentence, ACTION_PREVIOUS, 3))
            .addAction(playPause)
            .addAction(action(android.R.drawable.ic_media_next, Strings.nextSentence, ACTION_NEXT, 4))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, Strings.stopReading, ACTION_STOP, 5))
            .setStyle(Notification.MediaStyle().setMediaSession(media.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

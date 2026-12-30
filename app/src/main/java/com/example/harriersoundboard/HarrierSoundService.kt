package com.example.harriersoundboard

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRouting
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat

class HarrierSoundService : MediaBrowserServiceCompat() {

    private lateinit var mediaSession: MediaSessionCompat
    private var mediaPlayer: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var routingListener: AudioRouting.OnRoutingChangedListener? = null

    private val audioManager by lazy {
        getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            stopMissionPassed()
        }
    }

    override fun onCreate() {
        super.onCreate()
        mediaSession = MediaSessionCompat(this, "HarrierSoundService").apply {
            setCallback(sessionCallback)
            setPlaybackToLocal(AudioManager.STREAM_MUSIC)
            isActive = true
        }
        sessionToken = mediaSession.sessionToken
        updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PLAY_ARRIVAL) {
            mainHandler.post { playMissionPassed() }
        }
        return START_NOT_STICKY
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        val extras = Bundle().apply {
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2)
        }
        return BrowserRoot("HARRIER_ROOT", extras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId("mission")
            .setTitle("Mission Passed")
            .setSubtitle("Respect +")
            .build()
        val item = MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
        result.sendResult(mutableListOf(item))
    }

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            playMissionPassed()
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            playMissionPassed()
        }

        override fun onPause() {
            stopMissionPassed()
        }

        override fun onStop() {
            stopMissionPassed()
        }
    }

    private fun playMissionPassed() {
        stopFallback()
        stopMissionPassed(updateState = false)
        mediaSession.setPlaybackToLocal(AudioManager.STREAM_MUSIC)

        val focusResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(sharedPlaybackAttributes)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = request
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
        }

        if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            updateMetadata(0L, "Focus denied ($focusResult)")
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
            return
        }

        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(sharedPlaybackAttributes)
                val afd = resources.openRawResourceFd(R.raw.mission_passed)
                    ?: throw IllegalStateException("mission_passed resource unavailable")
                afd.use {
                    setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                setOnCompletionListener { stopMissionPassed() }
                setOnErrorListener { _, what, extra ->
                    updateMetadata(0L, "Player error $what/$extra")
                    stopMissionPassed()
                    true
                }
                prepare()
            }

            val durationMs = player.duration.toLong().coerceAtLeast(0L)
            mediaPlayer = player

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val listener = AudioRouting.OnRoutingChangedListener { }
                routingListener = listener
                player.addOnRoutingChangedListener(listener, mainHandler)
            }

            mediaSession.isActive = true
            updateMetadata(durationMs)
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
            player.start()
        } catch (e: Exception) {
            updateMetadata(0L, "Error: ${e.javaClass.simpleName}")
            stopMissionPassed()
        }
    }

    private fun stopMissionPassed(updateState: Boolean = true) {
        mediaPlayer?.run {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                routingListener?.let { removeOnRoutingChangedListener(it) }
            }
            try {
                if (isPlaying) stop()
            } catch (_: IllegalStateException) {}
            release()
        }
        routingListener = null
        mediaPlayer = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
        focusRequest = null

        if (updateState) {
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }
    }

    private fun updateMetadata(durationMs: Long, subtitle: String = "Respect +") {
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, "mission")
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "Mission Passed")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
                .build()
        )
    }

    private fun updatePlaybackState(state: Int) {
        val speed = if (state == PlaybackStateCompat.STATE_PLAYING) 1.0f else 0.0f
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
            )
            .setState(state, 0L, speed)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        stopMissionPassed(updateState = false)
        mediaSession.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY_ARRIVAL = "com.example.harriersoundboard.ACTION_PLAY_ARRIVAL"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: HarrierSoundService? = null

        private var fallbackPlayer: MediaPlayer? = null
        private var fallbackFocusRequest: AudioFocusRequest? = null
        private var fallbackAudioManager: AudioManager? = null

        private val sharedPlaybackAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        private val fallbackFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                stopFallback()
            }
        }

        fun triggerArrival(context: Context) {
            val appContext = context.applicationContext
            val service = activeInstance
            if (service != null) {
                mainHandler.post { service.playMissionPassed() }
                return
            }

            try {
                val started = appContext.startService(
                    Intent(appContext, HarrierSoundService::class.java).apply {
                        action = ACTION_PLAY_ARRIVAL
                    }
                )
                if (started == null) {
                    mainHandler.post { playFallbackWithFocus(appContext) }
                }
            } catch (_: Exception) {
                mainHandler.post { playFallbackWithFocus(appContext) }
            }
        }

        private fun playFallbackWithFocus(appContext: Context) {
            stopFallback()
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            fallbackAudioManager = am

            val focusResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(sharedPlaybackAttributes)
                    .setOnAudioFocusChangeListener(fallbackFocusListener)
                    .build()
                fallbackFocusRequest = request
                am.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    fallbackFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }

            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return

            try {
                val player = MediaPlayer().apply {
                    setAudioAttributes(sharedPlaybackAttributes)
                    val afd = appContext.resources.openRawResourceFd(R.raw.mission_passed)
                        ?: throw IllegalStateException("mission_passed resource unavailable")
                    afd.use {
                        setDataSource(it.fileDescriptor, it.startOffset, it.length)
                    }
                    setOnCompletionListener { stopFallback() }
                    setOnErrorListener { _, _, _ ->
                        stopFallback()
                        true
                    }
                    prepare()
                }
                fallbackPlayer = player
                player.start()
            } catch (_: Exception) {
                stopFallback()
            }
        }

        private fun stopFallback() {
            fallbackPlayer?.run {
                try {
                    if (isPlaying) stop()
                } catch (_: IllegalStateException) {}
                release()
            }
            fallbackPlayer = null

            val am = fallbackAudioManager
            if (am != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    fallbackFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(fallbackFocusListener)
                }
            }
            fallbackFocusRequest = null
        }
    }
}

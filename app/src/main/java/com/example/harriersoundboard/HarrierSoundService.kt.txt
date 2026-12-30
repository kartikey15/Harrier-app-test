package com.example.harriersoundboard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRouting
import android.media.MediaPlayer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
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
            ArrivalListenerService.logEvent(this, "audio", false, "Service focus lost ($change)")
            stopMissionPassed(updateState = true, resumeMusic = false, clearResumeTarget = true)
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
        ArrivalListenerService.logEvent(this, "service", false, "HarrierSoundService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PLAY_ARRIVAL) {
            ArrivalListenerService.logEvent(this, "service", true, "onStartCommand ACTION_PLAY_ARRIVAL")
            mainHandler.post { playMissionPassed("startService") }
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
            playMissionPassed("onPlay")
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            playMissionPassed("onPlayFromMediaId")
        }

        override fun onPause() {
            stopMissionPassed(updateState = true, resumeMusic = false, clearResumeTarget = true)
        }

        override fun onStop() {
            stopMissionPassed(updateState = true, resumeMusic = false, clearResumeTarget = true)
        }
    }

    internal fun isClipPlaying(): Boolean = try {
        mediaPlayer?.isPlaying == true
    } catch (_: IllegalStateException) {
        false
    }

    private fun playMissionPassed(origin: String) {
        captureResumeTargetIfIdle(applicationContext)
        cancelPendingResume()
        stopFallback(resumeMusic = false, clearResumeTarget = false)
        stopMissionPassed(updateState = false, resumeMusic = false, clearResumeTarget = false)
        mediaSession.setPlaybackToLocal(AudioManager.STREAM_MUSIC)

        val focusResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(sharedPlaybackAttributes)
                .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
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
            ArrivalListenerService.logEvent(this, "audio", false, "Service ($origin) focus DENIED=$focusResult")
            resumeTargetPkg = null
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
                setOnCompletionListener {
                    ArrivalListenerService.logEvent(this@HarrierSoundService, "audio", false, "Service ($origin) completed")
                    stopMissionPassed(updateState = true, resumeMusic = true, clearResumeTarget = true)
                }
                setOnErrorListener { _, what, extra ->
                    ArrivalListenerService.logEvent(this@HarrierSoundService, "audio", false, "Service ($origin) error $what/$extra")
                    updateMetadata(0L, "Player error $what/$extra")
                    stopMissionPassed(updateState = true, resumeMusic = true, clearResumeTarget = true)
                    true
                }
                prepare()
            }

            val durationMs = player.duration.toLong().coerceAtLeast(0L)
            mediaPlayer = player

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val listener = AudioRouting.OnRoutingChangedListener { router ->
                    if (mediaPlayer === player) {
                        val label = deviceTypeName(router.routedDevice?.type)
                        ArrivalListenerService.logEvent(this@HarrierSoundService, "audio", false, "Service ($origin) route=$label")
                    }
                }
                routingListener = listener
                player.addOnRoutingChangedListener(listener, mainHandler)
            }

            mediaSession.isActive = true
            updateMetadata(durationMs)
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
            player.start()
            ArrivalListenerService.logEvent(this, "audio", true, "Service ($origin) started ${durationMs}ms")
        } catch (e: Exception) {
            ArrivalListenerService.logEvent(this, "audio", false, "Service ($origin) exception ${e.javaClass.simpleName}: ${e.message}")
            updateMetadata(0L, "Error: ${e.javaClass.simpleName}")
            stopMissionPassed(updateState = true, resumeMusic = true, clearResumeTarget = true)
        }
    }

    private fun stopMissionPassed(
        updateState: Boolean = true,
        resumeMusic: Boolean = false,
        clearResumeTarget: Boolean = true
    ) {
        val pkgToResume = if (resumeMusic) resumeTargetPkg else null
        if (clearResumeTarget) {
            cancelPendingResume()
            resumeTargetPkg = null
        }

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

        if (updateState) {
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
        focusRequest = null

        if (resumeMusic) {
            scheduleMusicResume(applicationContext, pkgToResume)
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
        ArrivalListenerService.logEvent(this, "service", false, "HarrierSoundService destroyed")
        stopMissionPassed(updateState = false, resumeMusic = false, clearResumeTarget = true)
        mediaSession.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY_ARRIVAL = "com.example.harriersoundboard.ACTION_PLAY_ARRIVAL"
        private const val RESUME_DELAY_MS = 650L

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: HarrierSoundService? = null

        private var fallbackPlayer: MediaPlayer? = null
        private var fallbackFocusRequest: AudioFocusRequest? = null
        private var fallbackAudioManager: AudioManager? = null
        private var fallbackRoutingListener: AudioRouting.OnRoutingChangedListener? = null
        private var fallbackAppContext: Context? = null

        private var resumeTargetPkg: String? = null
        private var pendingResumeRunnable: Runnable? = null

        private val sharedPlaybackAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        private val fallbackFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                getSafeContext(activeInstance)?.let { ctx ->
                    ArrivalListenerService.logEvent(ctx, "audio", false, "Fallback focus lost ($change)")
                }
                stopFallback(resumeMusic = false, clearResumeTarget = true)
            }
        }

        private fun getSafeContext(service: HarrierSoundService?): Context? =
            service?.applicationContext ?: fallbackAppContext

        private fun isAnyClipPlaying(): Boolean {
            val fallbackPlaying = try {
                fallbackPlayer?.isPlaying == true
            } catch (_: IllegalStateException) {
                false
            }
            return (activeInstance?.isClipPlaying() == true) || fallbackPlaying
        }

        private fun cancelPendingResume() {
            pendingResumeRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingResumeRunnable = null
        }

        private fun findCurrentlyPlayingPackage(appContext: Context): String? {
            return try {
                val msm = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val listener = ComponentName(appContext, ArrivalListenerService::class.java)
                val controllers = msm.getActiveSessions(listener)
                val playing = controllers.firstOrNull { controller ->
                    controller.packageName != appContext.packageName &&
                        controller.playbackState?.state == PlaybackState.STATE_PLAYING
                }
                val target = playing ?: controllers.firstOrNull { controller ->
                    controller.packageName != appContext.packageName &&
                        controller.playbackState?.state == PlaybackState.STATE_BUFFERING
                }
                target?.packageName
            } catch (_: SecurityException) {
                ArrivalListenerService.logEvent(appContext, "resume", false, "getActiveSessions denied: enable Notif Access")
                null
            } catch (_: Exception) {
                null
            }
        }

        private fun captureResumeTargetIfIdle(appContext: Context) {
            if (isAnyClipPlaying()) return
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val detectedPkg = findCurrentlyPlayingPackage(appContext)
            resumeTargetPkg = detectedPkg
            when {
                detectedPkg != null ->
                    ArrivalListenerService.logEvent(appContext, "resume", false, "Captured playing app: $detectedPkg")
                am.isMusicActive ->
                    ArrivalListenerService.logEvent(appContext, "resume", false, "Audio active, no MediaSession (check Notif Access)")
            }
        }

        private fun scheduleMusicResume(appContext: Context, targetPkg: String?) {
            if (targetPkg == null) return
            cancelPendingResume()
            val runnable = Runnable {
                pendingResumeRunnable = null
                if (isAnyClipPlaying()) return@Runnable
                val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (am.mode != AudioManager.MODE_NORMAL) {
                    ArrivalListenerService.logEvent(appContext, "resume", false, "Skipped resume (call active, mode=${am.mode})")
                    return@Runnable
                }
                if (am.isMusicActive) {
                    ArrivalListenerService.logEvent(appContext, "resume", false, "Already resumed automatically: $targetPkg")
                    return@Runnable
                }
                try {
                    val msm = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                    val listener = ComponentName(appContext, ArrivalListenerService::class.java)
                    val controller: MediaController? = msm.getActiveSessions(listener)
                        .firstOrNull { it.packageName == targetPkg }
                    val state = controller?.playbackState?.state
                    if (controller == null) {
                        ArrivalListenerService.logEvent(appContext, "resume", false, "No active session left for $targetPkg")
                    } else if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                        ArrivalListenerService.logEvent(appContext, "resume", false, "Already playing: $targetPkg")
                    } else {
                        controller.transportControls.play()
                        ArrivalListenerService.logEvent(appContext, "resume", true, "Sent play() nudge to $targetPkg (was state=$state)")
                    }
                } catch (e: Exception) {
                    ArrivalListenerService.logEvent(appContext, "resume", false, "Resume failed (${e.javaClass.simpleName}): ${e.message}")
                }
            }
            pendingResumeRunnable = runnable
            mainHandler.postDelayed(runnable, RESUME_DELAY_MS)
        }

        private fun deviceTypeName(type: Int?): String = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "PHONE_SPK"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BT_A2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT_SCO"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "AA_SUBMIX"
            null -> "NULL"
            else -> "TYPE_$type"
        }

        fun triggerArrival(context: Context) {
            val appContext = context.applicationContext
            val service = activeInstance
            if (service != null) {
                ArrivalListenerService.logEvent(appContext, "trigger", true, "Route: activeInstance")
                mainHandler.post { service.playMissionPassed("arrival-active") }
                return
            }

            try {
                ArrivalListenerService.logEvent(appContext, "trigger", false, "activeInstance=null -> trying startService()")
                val started = appContext.startService(
                    Intent(appContext, HarrierSoundService::class.java).apply {
                        action = ACTION_PLAY_ARRIVAL
                    }
                )
                if (started == null) {
                    ArrivalListenerService.logEvent(appContext, "trigger", false, "startService returned null -> fallback")
                    mainHandler.post { playFallbackWithFocus(appContext) }
                }
            } catch (e: Exception) {
                ArrivalListenerService.logEvent(appContext, "trigger", false, "startService blocked (${e.javaClass.simpleName}) -> fallback")
                mainHandler.post { playFallbackWithFocus(appContext) }
            }
        }

        private fun playFallbackWithFocus(appContext: Context) {
            fallbackAppContext = appContext
            captureResumeTargetIfIdle(appContext)
            cancelPendingResume()
            stopFallback(resumeMusic = false, clearResumeTarget = false)

            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            fallbackAudioManager = am

            val focusResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(sharedPlaybackAttributes)
                    .setOnAudioFocusChangeListener(fallbackFocusListener, mainHandler)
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

            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                ArrivalListenerService.logEvent(appContext, "audio", false, "Fallback focus DENIED=$focusResult")
                resumeTargetPkg = null
                return
            }

            try {
                val player = MediaPlayer().apply {
                    setAudioAttributes(sharedPlaybackAttributes)
                    val afd = appContext.resources.openRawResourceFd(R.raw.mission_passed)
                        ?: throw IllegalStateException("mission_passed resource unavailable")
                    afd.use {
                        setDataSource(it.fileDescriptor, it.startOffset, it.length)
                    }
                    setOnCompletionListener {
                        ArrivalListenerService.logEvent(appContext, "audio", false, "Fallback completed")
                        stopFallback(resumeMusic = true, clearResumeTarget = true)
                    }
                    setOnErrorListener { _, what, extra ->
                        ArrivalListenerService.logEvent(appContext, "audio", false, "Fallback error $what/$extra")
                        stopFallback(resumeMusic = true, clearResumeTarget = true)
                        true
                    }
                    prepare()
                }
                fallbackPlayer = player

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val listener = AudioRouting.OnRoutingChangedListener { router ->
                        if (fallbackPlayer === player) {
                            val label = deviceTypeName(router.routedDevice?.type)
                            ArrivalListenerService.logEvent(appContext, "audio", false, "Fallback route=$label")
                        }
                    }
                    fallbackRoutingListener = listener
                    player.addOnRoutingChangedListener(listener, mainHandler)
                }

                player.start()
                ArrivalListenerService.logEvent(appContext, "audio", true, "Fallback started ${player.duration}ms")
            } catch (e: Exception) {
                ArrivalListenerService.logEvent(appContext, "audio", false, "Fallback exception ${e.javaClass.simpleName}: ${e.message}")
                stopFallback(resumeMusic = true, clearResumeTarget = true)
            }
        }

        private fun stopFallback(
            resumeMusic: Boolean = false,
            clearResumeTarget: Boolean = true
        ) {
            val appContext = fallbackAppContext
            val pkgToResume = if (resumeMusic) resumeTargetPkg else null
            if (clearResumeTarget) {
                cancelPendingResume()
                resumeTargetPkg = null
            }

            fallbackPlayer?.run {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    fallbackRoutingListener?.let { removeOnRoutingChangedListener(it) }
                }
                try {
                    if (isPlaying) stop()
                } catch (_: IllegalStateException) {}
                release()
            }
            fallbackRoutingListener = null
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

            if (resumeMusic && appContext != null) {
                scheduleMusicResume(appContext, pkgToResume)
            }
        }
    }
}

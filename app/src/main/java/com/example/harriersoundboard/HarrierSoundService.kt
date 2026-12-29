package com.example.harriersoundboard

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat

class HarrierSoundService : MediaBrowserServiceCompat() {

    private lateinit var mediaSession: MediaSessionCompat
    private var toneGenerator: ToneGenerator? = null

    data class SoundTile(val id: String, val title: String, val subtitle: String, val tone: Int, val durationMs: Int)

    private val sounds = listOf(
        SoundTile("mission", "Mission Passed", "GTA Style Stinger", ToneGenerator.TONE_SUP_CONFIRM, 600),
        SoundTile("launch", "Spaceship Launch", "Thruster Countdown", ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 800),
        SoundTile("welcome", "System Online", "Cockpit Greeting", ToneGenerator.TONE_PROP_BEEP2, 400),
        SoundTile("horn", "Custom Alert", "One-Tap Tone", ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 500)
    )

    override fun onCreate() {
        super.onCreate()
        toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
        mediaSession = MediaSessionCompat(this, "HarrierSoundService").apply {
            setCallback(sessionCallback)
            isActive = true
        }
        sessionToken = mediaSession.sessionToken
        updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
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
        val items = sounds.map { sound ->
            val description = MediaDescriptionCompat.Builder()
                .setMediaId(sound.id)
                .setTitle(sound.title)
                .setSubtitle(sound.subtitle)
                .build()
            MediaBrowserCompat.MediaItem(description, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
        }.toMutableList()

        result.sendResult(items)
    }

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            val selected = sounds.find { it.id == mediaId } ?: return
            toneGenerator?.startTone(selected.tone, selected.durationMs)
            mediaSession.setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, selected.id)
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, selected.title)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, selected.subtitle)
                    .build()
            )
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
        }

        override fun onStop() {
            toneGenerator?.stopTone()
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }
    }

    private fun updatePlaybackState(state: Int) {
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or PlaybackStateCompat.ACTION_STOP)
            .setState(state, 0L, 1.0f)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    override fun onDestroy() {
        toneGenerator?.release()
        mediaSession.release()
        super.onDestroy()
    }
}

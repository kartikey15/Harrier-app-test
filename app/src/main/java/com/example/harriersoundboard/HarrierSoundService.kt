package com.example.harriersoundboard

import android.media.MediaPlayer
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat

class HarrierSoundService : MediaBrowserServiceCompat() {

    private lateinit var mediaSession: MediaSessionCompat
    private var mediaPlayer: MediaPlayer? = null

    override fun onCreate() {
        super.onCreate()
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
        val description = MediaDescriptionCompat.Builder()
            .setMediaId("mission")
            .setTitle("Mission Passed")
            .setSubtitle("Respect +")
            .build()
        val item = MediaBrowserCompat.MediaItem(description, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
        result.sendResult(mutableListOf(item))
    }

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            playMissionPassed()
        }

        override fun onStop() {
            mediaPlayer?.stop()
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }
    }

    private fun playMissionPassed() {
        mediaPlayer?.release()
        mediaPlayer = MediaPlayer.create(this, R.raw.mission_passed).apply {
            setOnCompletionListener {
                updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
            }
            start()
        }
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, "mission")
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "Mission Passed")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Respect +")
                .build()
        )
        updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
    }

    private fun updatePlaybackState(state: Int) {
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or PlaybackStateCompat.ACTION_STOP)
            .setState(state, 0L, 1.0f)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    override fun onDestroy() {
        mediaPlayer?.release()
        mediaSession.release()
        super.onDestroy()
    }
}

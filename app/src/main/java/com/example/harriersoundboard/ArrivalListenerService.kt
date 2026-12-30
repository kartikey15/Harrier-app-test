package com.example.harriersoundboard

import android.app.Notification
import android.media.MediaPlayer
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class ArrivalListenerService : NotificationListenerService() {

    private var lastPlayedMs = 0L
    private var mediaPlayer: MediaPlayer? = null

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.google.android.apps.maps") return

        val extras = sbn.notification.extras
        val title = extras.getString(Notification.EXTRA_TITLE)?.lowercase() ?: ""
        val text = extras.getString(Notification.EXTRA_TEXT)?.lowercase() ?: ""

        val arrived = title.contains("arrived") ||
            text.contains("you have arrived") ||
            text.contains("destination is on")

        val now = System.currentTimeMillis()
        if (arrived && now - lastPlayedMs > 120_000L) {
            lastPlayedMs = now
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer.create(this, R.raw.mission_passed).apply {
                start()
            }
        }
    }

    override fun onDestroy() {
        mediaPlayer?.release()
        super.onDestroy()
    }
}

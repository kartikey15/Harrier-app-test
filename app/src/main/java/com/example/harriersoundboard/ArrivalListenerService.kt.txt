package com.example.harriersoundboard

import android.app.Notification
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

class ArrivalListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        logEvent(this, "system", false, "Notification listener connected")
    }

    override fun onListenerDisconnected() {
        logEvent(this, "system", false, "Notification listener disconnected")
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != MAPS_PACKAGE) return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString().orEmpty()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString(" | ") { it.toString() }
            .orEmpty()
        val ticker = sbn.notification.tickerText?.toString().orEmpty()

        val rawCombined = listOf(
            title, titleBig, text, bigText, subText, infoText, summaryText, textLines, ticker
        )
            .filter { it.isNotBlank() }
            .joinToString(" | ")

        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            sbn.notification.channelId.orEmpty()
        } else {
            ""
        }

        val metaPrefix = "id=${sbn.id} ong=${sbn.isOngoing}"
        if (rawCombined.isBlank()) {
            logEvent(this, channel, false, "POST ($metaPrefix) <empty text>")
            return
        }

        val combined = rawCombined.lowercase()

        val isWelcomeDestination = WELCOME_REGEX.containsMatchIn(combined) &&
            !combined.contains("welcome to google maps")

        val arrived = ARRIVED_REGEX.containsMatchIn(combined) ||
            combined.contains("you have arrived") ||
            combined.contains("you've arrived") ||
            combined.contains("destination is on") ||
            combined.contains("destination is ahead") ||
            combined.contains("destination reached") ||
            combined.contains("reached your destination") ||
            combined.contains("save parking") ||
            isWelcomeDestination

        Log.d(TAG, "POST ch=$channel arrived=$arrived $metaPrefix | $rawCombined")
        logEvent(this, channel, arrived, "POST ($metaPrefix) | $rawCombined")

        if (arrived) {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastPlayedMs = prefs.getLong(KEY_LAST_PLAYED_MS, 0L)
            val now = System.currentTimeMillis()
            val elapsed = now - lastPlayedMs
            if (elapsed > COOLDOWN_MS) {
                prefs.edit().putLong(KEY_LAST_PLAYED_MS, now).apply()
                logEvent(this, "trigger", true, "Matched arrival -> calling triggerArrival()")
                HarrierSoundService.triggerArrival(this)
            } else {
                logEvent(this, "trigger", false, "Skipped by cooldown (${elapsed / 1000}s / ${COOLDOWN_MS / 1000}s)")
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != MAPS_PACKAGE) return
        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            sbn.notification.channelId.orEmpty()
        } else {
            ""
        }
        val title = sbn.notification.extras
            ?.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            .orEmpty()
        val detail = if (title.isNotBlank()) " | $title" else ""
        logEvent(this, channel, false, "REMOVED (id=${sbn.id} ong=${sbn.isOngoing})$detail")
    }

    companion object {
        private const val TAG = "HarrierArrival"
        private const val MAPS_PACKAGE = "com.google.android.apps.maps"
        private const val COOLDOWN_MS = 60_000L
        private const val MAX_LOG_ENTRIES = 40
        private val LOG_LOCK = Any()

        const val PREFS_NAME = "harrier_soundboard_logs"
        const val KEY_LAST_PLAYED_MS = "last_played_ms"
        const val KEY_LOG_ENTRIES = "maps_log_entries"

        private val ARRIVED_REGEX = Regex("\\barrived\\b")
        private val WELCOME_REGEX = Regex("\\bwelcome to\\b")

        fun logEvent(context: Context, channel: String, arrived: Boolean, text: String) {
            synchronized(LOG_LOCK) {
                val appContext = context.applicationContext
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val arr = try {
                    JSONArray(prefs.getString(KEY_LOG_ENTRIES, "[]") ?: "[]")
                } catch (_: Exception) {
                    JSONArray()
                }

                val clipped = text.take(260)
                if (arr.length() > 0) {
                    val prev = arr.optJSONObject(arr.length() - 1)
                    if (prev != null &&
                        prev.optString("text") == clipped &&
                        prev.optBoolean("arrived") == arrived
                    ) {
                        return
                    }
                }

                arr.put(
                    JSONObject()
                        .put("ts", System.currentTimeMillis())
                        .put("ch", channel)
                        .put("arrived", arrived)
                        .put("text", clipped)
                )

                val trimmed = if (arr.length() > MAX_LOG_ENTRIES) {
                    JSONArray().apply {
                        for (i in arr.length() - MAX_LOG_ENTRIES until arr.length()) {
                            put(arr.get(i))
                        }
                    }
                } else {
                    arr
                }

                prefs.edit().putString(KEY_LOG_ENTRIES, trimmed.toString()).apply()
            }
        }
    }
}

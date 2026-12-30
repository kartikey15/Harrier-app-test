package com.example.harriersoundboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var logView: TextView
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#0B0F19"))
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        val title = TextView(this).apply {
            text = "Harrier Soundboard Logs"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(title)

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        row1.addView(
            makeBtn("Test Arrival") {
                HarrierSoundService.triggerArrival(this)
                logView.postDelayed({ refreshLogs() }, 1200L)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
        )

        row1.addView(
            makeBtn("Notif Access") {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }
        row2.addView(
            makeBtn("Refresh") { refreshLogs() },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
        )
        row2.addView(
            makeBtn("Copy") {
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("HarrierLogs", logView.text))
                Toast.makeText(this, "Logs copied", Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
        )
        row2.addView(
            makeBtn("Clear") {
                getSharedPreferences(ArrivalListenerService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(ArrivalListenerService.KEY_LOG_ENTRIES)
                    .remove(ArrivalListenerService.KEY_LAST_PLAYED_MS)
                    .apply()
                refreshLogs()
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row2)

        val scroll = ScrollView(this)
        logView = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextIsSelectable(true)
            setPadding(dp(8), dp(8), dp(8), dp(24))
        }
        scroll.addView(logView)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshLogs()
    }

    private fun refreshLogs() {
        val prefs = getSharedPreferences(ArrivalListenerService.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(ArrivalListenerService.KEY_LOG_ENTRIES, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        if (arr.length() == 0) {
            logView.text = "No logs yet.\n1. Tap 'Notif Access' and toggle Harrier Soundboard ON.\n2. Start Google Maps navigation and finish a short test.\n3. Return here and tap Refresh."
            return
        }
        val sb = StringBuilder()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val ts = timeFmt.format(Date(o.optLong("ts")))
            val flag = if (o.optBoolean("arrived")) "[MATCH]" else "[info]"
            val ch = o.optString("ch").ifBlank { "-" }
            sb.append("$ts $flag ($ch)\n${o.optString("text")}\n\n")
        }
        logView.text = sb.toString()
    }

    private fun makeBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

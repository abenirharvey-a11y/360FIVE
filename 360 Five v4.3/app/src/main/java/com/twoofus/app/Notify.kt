package com.twoofus.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat

/** Choices kept on this phone: the theme, the chart type and which notifications to show. */
object Prefs {
    private fun store(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var theme by mutableStateOf("system")
        private set
    var chart by mutableStateOf("Pie")
        private set

    fun load(context: Context) {
        theme = store(context).getString("theme", "system") ?: "system"
        chart = store(context).getString("chart", "Pie") ?: "Pie"
    }

    fun chooseTheme(context: Context, value: String) {
        theme = value
        store(context).edit().putString("theme", value).apply()
    }

    fun chooseChart(context: Context, value: String) {
        chart = value
        store(context).edit().putString("chart", value).apply()
    }

    fun isOn(context: Context, key: String) = store(context).getBoolean("notify_$key", true)

    fun set(context: Context, key: String, on: Boolean) =
        store(context).edit().putBoolean("notify_$key", on).apply()
}

private val channels = mapOf(
    "sos" to "SOS", "checkin" to "Check-ins", "place" to "Place alerts", "battery" to "Low battery",
    "ping" to "Quick Pings", "chat" to "Messages", "love" to "Hearts and songs", "dates" to "Countdown reminders",
)

/** Shows a notification, unless it is switched off. An SOS is always shown. */
fun showNote(context: Context, kind: String, id: Int, title: String, text: String? = null) {
    val wanted = kind == "sos" || Prefs.isOn(context, "all") &&
        (kind != "place" && kind != "battery" || Prefs.isOn(context, kind))
    if (!wanted) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
        NotificationChannel(kind, channels.getValue(kind), NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(context, 1,
        Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    manager.notify(id, NotificationCompat.Builder(context, kind)
        .setSmallIcon(if (kind == "sos") android.R.drawable.ic_dialog_alert else android.R.drawable.ic_dialog_info)
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(open)
        .setAutoCancel(true)
        .build())
}

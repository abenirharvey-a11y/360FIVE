package com.twoofus.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source

/** An app update or a phone restart closes sharing. If it was left on, bring it back. */
class ResumeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (prefs.contains("sharingOn")) {
            if (prefs.getBoolean("sharingOn", false)) resume(context)
            return
        }
        // updating from an older version: the switch was only saved with the account
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val waiting = goAsync()
        FirebaseFirestore.getInstance().collection("users").document(uid).get(Source.CACHE)
            .addOnCompleteListener {
                if (it.isSuccessful && it.result?.getBoolean("sharing") == true) resume(context)
                waiting.finish()
            }
    }

    private fun resume(context: Context) {
        // without "Allow all the time", Android won't let location sharing start in the background
        val allowed = context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (allowed && runCatching {
                context.startForegroundService(Intent(context, ShareService::class.java))
            }.isSuccess) return
        showPaused(context)
    }
}

/** Tells the owner that sharing should be on but couldn't start by itself. */
fun showPaused(context: Context) {
    val notes = context.getSystemService(NotificationManager::class.java)
    notes.createNotificationChannel(
        NotificationChannel("resume", "Resume sharing", NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE)
    notes.notify(91, NotificationCompat.Builder(context, "resume")
        .setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("Sharing paused")
        .setContentText("Tap to turn 360 Five sharing back on.")
        .setContentIntent(open)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
        .build())
}

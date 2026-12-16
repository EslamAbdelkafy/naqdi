package com.example

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class Alarm : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val reminderId = i.getIntExtra("id", -1)

        // Android 13+ (API 33+) requires runtime POST_NOTIFICATIONS permission
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                c,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        Reminders.done(c, reminderId)

        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel("r", "تذكيرات نقدي", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val pi = PendingIntent.getActivity(
            c,
            if (reminderId >= 0) reminderId else 0,
            Intent(c, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = i.getStringExtra("t")?.takeIf { it.isNotBlank() } ?: c.getString(R.string.app_name)
        val body = i.getStringExtra("x").orEmpty()
        val n = NotificationCompat.Builder(c, "r")
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            val notifyId = if (reminderId >= 0) reminderId else (System.currentTimeMillis() and 0x7FFFFFFFL).toInt()
            nm.notify(notifyId, n)
        } catch (_: SecurityException) {
            // Permission revoked concurrently on Android 13+
        }
    }
}

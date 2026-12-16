package com.example

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Schedules reminders and keeps a copy in SharedPreferences so they can be
 * re-created after a device reboot (AlarmManager forgets everything on restart),
 * and supports cancelling individual or stale reminders when debts are paid/deleted
 * or recurring entries are stopped.
 */
object Reminders {
    private const val PREFS = "hesabaty_reminders"

    fun schedule(c: Context, id: Int, title: String, text: String, at: Long) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("r$id", JSONObject().put("t", title).put("x", text).put("at", at).toString())
            .apply()
        setAlarm(c, id, title, text, at)
    }

    /** Called when a reminder fires, so it is not rescheduled on the next boot. */
    fun done(c: Context, id: Int) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("r$id").apply()
    }

    /** Cancels a scheduled reminder in AlarmManager and removes it from SharedPreferences. */
    fun cancel(c: Context, id: Int) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("r$id").apply()
        cancelAlarmPendingIntent(c, id)
    }

    /**
     * Synchronizes currently valid reminder IDs from the app state and cancels any
     * stale reminder in SharedPreferences / AlarmManager that is no longer active.
     */
    fun syncActiveIds(c: Context, activeIdsJson: String) {
        val activeSet = mutableSetOf<Int>()
        try {
            val arr = JSONArray(activeIdsJson)
            for (idx in 0 until arr.length()) {
                activeSet.add(arr.optInt(idx))
            }
        } catch (_: Exception) {
            return
        }

        val sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ed = sp.edit()
        for (k in sp.all.keys.toList()) {
            if (!k.startsWith("r")) continue
            val id = k.substring(1).toIntOrNull() ?: continue
            if (id !in activeSet) {
                ed.remove(k)
                cancelAlarmPendingIntent(c, id)
            }
        }
        ed.apply()
    }

    /** Called after boot / app update: re-create every reminder that is still in the future. */
    fun rescheduleAll(c: Context) {
        val sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val ed = sp.edit()
        for ((k, v) in sp.all) {
            if (!k.startsWith("r") || v !is String) continue
            try {
                val id = k.substring(1).toInt()
                val o = JSONObject(v)
                val at = o.getLong("at")
                if (at > now) setAlarm(c, id, o.getString("t"), o.getString("x"), at) else ed.remove(k)
            } catch (e: Exception) {
                ed.remove(k)
            }
        }
        ed.apply()
    }

    private fun cancelAlarmPendingIntent(c: Context, id: Int) {
        try {
            val i = Intent(c, Alarm::class.java)
            val pi = PendingIntent.getBroadcast(
                c,
                id,
                i,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.cancel(pi)
                pi.cancel()
            }
        } catch (_: Exception) {
        }
    }

    private fun setAlarm(c: Context, id: Int, title: String, text: String, at: Long) {
        val i = Intent(c, Alarm::class.java)
            .putExtra("id", id)
            .putExtra("t", title)
            .putExtra("x", text)
        val pi = PendingIntent.getBroadcast(
            c, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.set(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}

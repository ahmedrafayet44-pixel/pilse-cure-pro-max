package com.pilescare.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.media.RingtoneManager
import org.json.JSONArray
import java.util.Calendar

object Reminders {
    private const val PREF = "reminders"
    private const val CH = "rem2"          // নতুন চ্যানেল: HIGH importance (শব্দ + ভাইব্রেশন + হেডসআপ)
    private const val USE_ALARM_CLOCK = true // true = সবচেয়ে নির্ভরযোগ্য, Doze-এও ঠিক সময়ে বাজে

    fun channel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel("rem") // পুরনো (কম importance) চ্যানেল
            val ch = NotificationChannel(CH, "রিমাইন্ডার", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "পানি, ব্যথা, খাবার ও সিটজ বাথের রিমাইন্ডার"
            ch.enableVibration(true)
            ch.vibrationPattern = longArrayOf(0, 250, 150, 250)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
    }

    // বড় পর্দার অ্যালার্মের সেটিংস (চালু/বন্ধ + কত মিনিট বাজবে)
    fun fsEnabled(c: Context): Boolean = prefs(c).getBoolean("fs_on", true)
    fun fsMinutes(c: Context): Int = if (prefs(c).getInt("fs_min", 1) == 2) 2 else 1
    fun setFs(c: Context, on: Boolean, min: Int) {
        prefs(c).edit().putBoolean("fs_on", on).putInt("fs_min", if (min == 2) 2 else 1).apply()
    }

    // v11: অ্যালার্মের শব্দের ধরন (RingtoneManager type: 4=ALARM, 2=RINGTONE, 5=NOTIFICATION); default ALARM
    fun fsSound(c: Context): Int = prefs(c).getInt("fs_sound", RingtoneManager.TYPE_ALARM)
    fun setFsSound(c: Context, type: Int) {
        val t = if (type == RingtoneManager.TYPE_RINGTONE || type == RingtoneManager.TYPE_NOTIFICATION) type else RingtoneManager.TYPE_ALARM
        prefs(c).edit().putInt("fs_sound", t).apply()
    }

    // রিমাইন্ডার বাজলে বড় পর্দার অ্যালার্ম স্ক্রিন দেখাও (সেটিংসে বন্ধ থাকলে কিছু নয়)
    fun launchAlarm(c: Context, id: Int, k: String, t: String, x: String) {
        if (!fsEnabled(c)) return
        // ১) সরাসরি স্ক্রিন খোলার চেষ্টা
        try { c.startActivity(AlarmActivity.intent(c, id, k, t, x)) } catch (e: Exception) { }
        // ২) লক স্ক্রিনে থাকলে ফুল-স্ক্রিন নোটিফিকেশনই স্ক্রিনটি খুলে দেবে
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel("alarmfs", "অ্যালার্ম স্ক্রিন", NotificationManager.IMPORTANCE_HIGH)
                ch.description = "রিমাইন্ডারের বড় পর্দার অ্যালার্ম"
                ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                nm.createNotificationChannel(ch)
            }
            val pi = PendingIntent.getActivity(
                c, id + 20000, AlarmActivity.intent(c, id, k, t, x),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, "alarmfs") else Notification.Builder(c)
            b.setSmallIcon(R.drawable.ic_stat).setContentTitle(t).setContentText(x)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi).setAutoCancel(true)
            if (Build.VERSION.SDK_INT < 26) {
                @Suppress("DEPRECATION")
                b.setPriority(Notification.PRIORITY_MAX).setDefaults(Notification.DEFAULT_ALL)
            }
            nm.notify(id + 20000, b.build())
        } catch (e: Exception) { }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun saved(c: Context) = try { JSONArray(prefs(c).getString("json", "[]")) } catch (e: Exception) { JSONArray() }

    fun exists(c: Context, id: Int): Boolean {
        val arr = saved(c)
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optInt("id", -1) == id) return true
        return false
    }

    fun canExact(c: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    fun apply(c: Context, json: String) {
        cancelAll(c)
        prefs(c).edit().putString("json", json).apply()
        scheduleAll(c)
    }

    private fun cancelAll(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val arr = saved(c)
        for (i in 0 until arr.length()) {
            val id = arr.getJSONObject(i).getInt("id")
            val p = PendingIntent.getBroadcast(
                c, id, Intent(c, AlarmReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (p != null) am.cancel(p)
        }
    }

    fun scheduleAll(c: Context) {
        val arr = saved(c)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.has("at")) {
                // একবারের রিমাইন্ডার (যেমন ডাক্তারের অ্যাপয়েন্টমেন্ট): নির্দিষ্ট তারিখ+সময়ে একবারই বাজে
                val at = o.optLong("at", 0L)
                if (at > System.currentTimeMillis()) {
                    scheduleAt(c, o.getInt("id"), at, o.getInt("h"), o.getInt("m"),
                        o.getString("t"), o.getString("x"), o.getString("k"), true)
                }
            } else {
                scheduleOne(c, o.getInt("id"), o.getInt("h"), o.getInt("m"),
                    o.getString("t"), o.getString("x"), o.getString("k"))
            }
        }
    }

    fun scheduleOne(c: Context, id: Int, h: Int, m: Int, t: String, x: String, k: String) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 1000) add(Calendar.DAY_OF_YEAR, 1)
        }
        scheduleAt(c, id, cal.timeInMillis, h, m, t, x, k, false)
    }

    fun scheduleAt(c: Context, id: Int, at: Long, h: Int, m: Int, t: String, x: String, k: String, once: Boolean) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val i = Intent(c, AlarmReceiver::class.java)
            .putExtra("id", id).putExtra("h", h).putExtra("m", m)
            .putExtra("t", t).putExtra("x", x).putExtra("k", k).putExtra("once", once)
        val p = PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            if (canExact(c)) {
                if (USE_ALARM_CLOCK) {
                    val show = PendingIntent.getActivity(
                        c, 0, Intent(c, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), p)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
                }
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    fun show(c: Context, id: Int, k: String, t: String, x: String) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.areNotificationsEnabled()) return
        channel(c)
        val open = PendingIntent.getActivity(
            c, id,
            Intent(c, MainActivity::class.java).putExtra("tab", k)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH) else Notification.Builder(c)
        b.setSmallIcon(R.drawable.ic_stat).setContentTitle(t).setContentText(x)
            .setStyle(Notification.BigTextStyle().bigText(x))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(0xFF0D9F7F.toInt())
            .setWhen(System.currentTimeMillis()).setShowWhen(true)
            .setContentIntent(open).setAutoCancel(true)
        if (Build.VERSION.SDK_INT < 26) {
            b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
        }
        nm.notify(id, b.build())
    }
}

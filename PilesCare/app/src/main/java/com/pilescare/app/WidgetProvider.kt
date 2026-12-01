package com.pilescare.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

// হোম স্ক্রিন উইজেট: আজকের পানির গ্লাস আর পরের রিমাইন্ডার দেখায়।
// তথ্য আসে SharedPreferences("widget") থেকে — WebView Native.setWidgetData দিয়ে লিখে দেয়।
class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) mgr.updateAppWidget(id, views(c))
    }

    companion object {
        fun views(c: Context): RemoteViews {
            val p = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val w = p.getInt("water", 0)
            val goal = p.getInt("goal", 8)
            val next = p.getString("next", "") ?: ""
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setTextViewText(R.id.wgWater, "💧 $w / $goal")
            v.setTextViewText(
                R.id.wgNext,
                if (next.isEmpty()) "কোনো রিমাইন্ডার চালু নেই" else "⏰ $next"
            )
            val open = PendingIntent.getActivity(
                c, 0, Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            v.setOnClickPendingIntent(R.id.wgRoot, open)
            return v
        }

        fun refresh(c: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(c)
                val cn = ComponentName(c, WidgetProvider::class.java)
                val ids = mgr.getAppWidgetIds(cn)
                for (id in ids) mgr.updateAppWidget(id, views(c))
            } catch (e: Exception) { }
        }
    }
}

package com.pilescare.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val k = i.getStringExtra("k") ?: return
        val id = i.getIntExtra("id", 0)
        val t = i.getStringExtra("t") ?: ""
        val x = i.getStringExtra("x") ?: ""
        if (!i.getBooleanExtra("once", false)) {
            // বন্ধ/মুছে ফেলা রিমাইন্ডার আর বাজবে না
            if (!Reminders.exists(c, id)) return
            // আগে আগামীকালের অ্যালার্ম সেট, তারপর নোটিফিকেশন (যাতে কখনো বাদ না পড়ে)
            Reminders.scheduleOne(c, id, i.getIntExtra("h", 8), i.getIntExtra("m", 0), t, x, k)
        }
        Reminders.show(c, id, k, t, x)
        // বড় পর্দার বাজনা-অ্যালার্ম (সেটিংসে চালু থাকলে)
        Reminders.launchAlarm(c, id, k, t, x)
    }
}

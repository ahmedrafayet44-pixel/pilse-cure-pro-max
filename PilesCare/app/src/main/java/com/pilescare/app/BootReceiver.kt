package com.pilescare.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try { Reminders.channel(c); Reminders.scheduleAll(c) } catch (e: Exception) { }
    }
}

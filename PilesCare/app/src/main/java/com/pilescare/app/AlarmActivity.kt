package com.pilescare.app

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

// বড় পর্দার অ্যালার্ম স্ক্রিন: রিমাইন্ডার বাজলে ফোনের লক স্ক্রিনের উপরেও দেখা যায়,
// অ্যালার্মের শব্দ বাজে ও ভাইব্রেশন হয়, নিজে থেকে ১ বা ২ মিনিট পরে থামে।
class AlarmActivity : Activity() {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    private var stopped = false
    private var notifId = 0
    private var remId = 0
    private var title = ""
    private var body = ""
    private var kind = "rem"

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )

        remId = intent.getIntExtra("id", 0)
        notifId = remId + 20000
        title = intent.getStringExtra("t") ?: "⏰ রিমাইন্ডার"
        body = intent.getStringExtra("x") ?: ""
        kind = intent.getStringExtra("k") ?: "rem"

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER
        root.setPadding(dp(28), dp(28), dp(28), dp(28))
        root.setBackgroundColor(Color.WHITE)

        val bell = TextView(this)
        bell.text = "⏰"
        bell.textSize = 72f
        bell.gravity = Gravity.CENTER
        root.addView(bell)

        val tvT = TextView(this)
        tvT.text = title
        tvT.textSize = 30f
        tvT.setTextColor(Color.parseColor("#11151C"))
        tvT.gravity = Gravity.CENTER
        tvT.setPadding(0, dp(16), 0, dp(8))
        root.addView(tvT)

        val tvX = TextView(this)
        tvX.text = body
        tvX.textSize = 20f
        tvX.setTextColor(Color.parseColor("#444B57"))
        tvX.gravity = Gravity.CENTER
        tvX.setPadding(0, 0, 0, dp(12))
        root.addView(tvX)

        val tvTime = TextView(this)
        val cal = Calendar.getInstance()
        tvTime.text = String.format("%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        tvTime.textSize = 44f
        tvTime.setTextColor(Color.parseColor("#0D9F7F"))
        tvTime.gravity = Gravity.CENTER
        tvTime.setPadding(0, 0, 0, dp(36))
        root.addView(tvTime)

        val stop = Button(this)
        stop.text = "বন্ধ করুন"
        stop.textSize = 22f
        stop.setOnClickListener { stopAll() }
        val lp1 = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64))
        lp1.setMargins(0, 0, 0, dp(16))
        root.addView(stop, lp1)

        val snooze = Button(this)
        snooze.text = "স্নুজ (৫ মিনিট পরে আবার)"
        snooze.textSize = 18f
        snooze.setOnClickListener { snooze() }
        val lp2 = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56))
        root.addView(snooze, lp2)

        setContentView(root)

        startSound()
        val minutes = Reminders.fsMinutes(this)
        handler.postDelayed({ stopAll() }, minutes * 60_000L)
    }

    private fun startSound() {
        try {
            val uri: Uri = RingtoneManager.getDefaultUri(Reminders.fsSound(this))
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            player = mp
        } catch (e: Exception) {
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                RingtoneManager.getRingtone(this, uri)?.play()
            } catch (e2: Exception) { }
        }
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator = v
            val pattern = longArrayOf(0, 600, 400, 600)
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, 0)
            }
        } catch (e: Exception) { }
    }

    private fun cleanup() {
        handler.removeCallbacksAndMessages(null)
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        try { vibrator?.cancel() } catch (e: Exception) { }
        try {
            getSystemService(NotificationManager::class.java).cancel(notifId)
        } catch (e: Exception) { }
    }

    private fun stopAll() {
        if (stopped) { finish(); return }
        stopped = true
        cleanup()
        finish()
    }

    private fun snooze() {
        if (stopped) return
        stopped = true
        try {
            val at = System.currentTimeMillis() + 5 * 60_000L
            val cal = Calendar.getInstance().apply { timeInMillis = at }
            Reminders.scheduleAt(
                this, remId + 30000, at,
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE),
                title, body, kind, true
            )
        } catch (e: Exception) { }
        cleanup()
        finish()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    // ব্যাক বোতামে দুর্ঘটনাক্রমে বন্ধ না হয়ে যায় — “বন্ধ করুন” বোতামই ব্যবহার করতে হবে
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        stopAll()
    }

    companion object {
        fun intent(c: Context, id: Int, k: String, t: String, x: String): Intent =
            Intent(c, AlarmActivity::class.java)
                .putExtra("id", id).putExtra("k", k).putExtra("t", t).putExtra("x", x)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
    }
}

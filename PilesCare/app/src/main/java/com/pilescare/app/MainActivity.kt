package com.pilescare.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.Settings
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var printWeb: WebView? = null
    // v16: WebView ক্যামেরা/মাইক অনুরোধের জন্য অপেক্ষমাণ PermissionRequest (QR স্ক্যানার + ভয়েস নোট)
    private var pendingWebPerm: PermissionRequest? = null
    // v20: ফাইল পিকারে পাঠানোর অপেক্ষমাণ ব্যাকআপ (নাম + JSON লেখা)
    private var pendingBakName: String? = null
    private var pendingBakContent: String? = null
    // v46: অটো স্টেপ কাউন্টারের লিসেনার (TYPE_STEP_COUNTER)
    private var stepListener: SensorEventListener? = null
    // v48: পেজ লোড শেষ হলেই কেবল JS-এ লাইভ স্টেপ পাঠানো যায়
    private var pageReady = false

    private companion object {
        // v20 SAF রিকোয়েস্ট কোড — 1 (POST_NOTIFICATIONS) ও 77/78 (ওয়েব পারমিশন) এর সঙ্গে মিল নেই
        const val REQ_BAK_SAVE = 81
        const val REQ_BAK_LOAD = 82
    }

    // v20: ব্যাকআপ সেভের ফল WebView-কে জানাও ('saved' | 'error')
    private fun bakResult(state: String) {
        try {
            if (::web.isInitialized)
                web.evaluateJavascript("window.__bakFileResult&&window.__bakFileResult('$state')", null)
        } catch (e: Exception) { }
    }

    // v20: পিকার থেকে পড়া ব্যাকআপ লেখা WebView-কে পাঠাও (null = পড়া যায়নি)
    private fun bakLoaded(text: String?) {
        try {
            if (!::web.isInitialized) return
            val js = if (text == null)
                "window.__bakFileLoaded&&window.__bakFileLoaded(null)"
            else
                "window.__bakFileLoaded&&window.__bakFileLoaded(" + org.json.JSONObject.quote(text) + ")"
            web.evaluateJavascript(js, null)
        } catch (e: Exception) { }
    }

    private fun dark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun openNotifSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (e: Exception) { openAppSettings() }
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }


    // v46: স্টেপ সেন্সরের মোট মান (বুটের পর থেকে) থেকে আজকের ধাপ বের করা —
    // অ্যাপ বন্ধ থাকলেও হার্ডওয়্যার কাউন্টার বাড়ে, তাই পরে খুললেই বাকি ধাপ যোগ হয়ে যায়
    private fun stepPrefs() = getSharedPreferences("steps", Context.MODE_PRIVATE)

    private fun stepTodayKey(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    private fun onStepValue(v: Float) {
        try {
            val p = stepPrefs()
            val today = stepTodayKey()
            var date = p.getString("date", "") ?: ""
            var steps = p.getLong("today", 0L)
            val last = p.getFloat("last", -1f)
            if (date != today) { date = today; steps = 0L }
            if (last >= 0f) {
                val delta = if (v >= last) (v - last).toLong() else v.toLong() // রিবুট হলে কাউন্টার আবার ০ থেকে শুরু হয়
                if (delta > 0) steps += delta
            }
            p.edit().putString("date", date).putFloat("last", v).putLong("today", steps).apply()
            // v48: অ্যাপ খোলা থাকলে হোম/হাঁটার পেজে সংখ্যাটা লাইভ পাঠিয়ে দাও
            if (pageReady && ::web.isInitialized) {
                try { web.evaluateJavascript("window.onStepsNative&&window.onStepsNative($steps)", null) } catch (e: Exception) { }
            }
        } catch (e: Exception) { }
    }

    private fun startSteps() {
        try {
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
            if (stepListener == null) {
                stepListener = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        if (e.values.isNotEmpty()) onStepValue(e.values[0])
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { }
                }
            }
            sm.registerListener(stepListener, s, SensorManager.SENSOR_DELAY_NORMAL)
        } catch (e: Exception) { }
    }

    private fun stopSteps() {
        try {
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            stepListener?.let { sm.unregisterListener(it) }
        } catch (e: Exception) { }
    }

    inner class Bridge {
        @JavascriptInterface
        fun setReminders(json: String) {
            try { Reminders.apply(this@MainActivity, json) } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun askPermission() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                } else if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                    openNotifSettings()
                }
            }
        }

        @JavascriptInterface
        fun canNotify(): Boolean =
            getSystemService(NotificationManager::class.java).areNotificationsEnabled()

        @JavascriptInterface
        fun status(): String {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val n = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            val e = Reminders.canExact(this@MainActivity)
            val b = pm.isIgnoringBatteryOptimizations(packageName)
            return "{\"n\":$n,\"e\":$e,\"b\":$b}"
        }

        @JavascriptInterface
        fun openExact() {
            runOnUiThread {
                try {
                    if (Build.VERSION.SDK_INT >= 31)
                        startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                } catch (e: Exception) { openAppSettings() }
            }
        }

        @JavascriptInterface
        fun openBattery() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    catch (e2: Exception) { openAppSettings() }
                }
            }
        }

        @JavascriptInterface
        fun openAppSettingsPage() { runOnUiThread { openAppSettings() } }

        @JavascriptInterface
        fun isDark(): Boolean = dark()

        @JavascriptInterface
        fun setBars(color: String, lightBg: Boolean) {
            runOnUiThread {
                val c = Color.parseColor(color)
                window.statusBarColor = c
                window.navigationBarColor = c
                var f = window.decorView.systemUiVisibility
                f = if (lightBg) f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                if (Build.VERSION.SDK_INT >= 26) {
                    f = if (lightBg) f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                }
                window.decorView.systemUiVisibility = f
            }
        }

        @JavascriptInterface
        fun printReport(html: String, name: String) {
            runOnUiThread {
                val w = WebView(this@MainActivity)
                printWeb = w
                var done = false
                w.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView, url: String?) {
                        if (done) return
                        done = true
                        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                        pm.print(
                            name, v.createPrintDocumentAdapter(name),
                            PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build()
                        )
                    }
                }
                w.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }

        // ডাক্তারের নতুন বার্তা এলে সিস্টেম নোটিফিকেশন দেখানো (JS থেকে লোকালাইজড title/body আসে)
        @JavascriptInterface
        fun notify(title: String, body: String) {
            try {
                val nm = getSystemService(NotificationManager::class.java)
                if (Build.VERSION.SDK_INT >= 26) {
                    val ch = NotificationChannel("docmsg", "ডাক্তারের বার্তা", NotificationManager.IMPORTANCE_HIGH)
                    ch.description = "ডাক্তারের পাঠানো বার্তা ও পরের অ্যাপয়েন্টমেন্ট"
                    nm.createNotificationChannel(ch)
                }
                if (!nm.areNotificationsEnabled()) return
                val intent = Intent(this@MainActivity, MainActivity::class.java)
                val pi = PendingIntent.getActivity(
                    this@MainActivity, 7001, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this@MainActivity, "docmsg")
                        else Notification.Builder(this@MainActivity)
                b.setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(Notification.BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                nm.notify((System.currentTimeMillis() / 1000).toInt(), b.build())
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun test() {
            Reminders.show(this@MainActivity, 999, "water", "💧 পরীক্ষা", "রিমাইন্ডার ঠিকমতো কাজ করছে ✓")
        }

        @JavascriptInterface
        fun getAlarmPrefs(): String =
            "{\"on\":${Reminders.fsEnabled(this@MainActivity)},\"min\":${Reminders.fsMinutes(this@MainActivity)}}"

        @JavascriptInterface
        fun setAlarmPrefs(on: Boolean, min: Int) {
            Reminders.setFs(this@MainActivity, on, min)
        }

        // v11: অ্যালার্মের শব্দের ধরন বাছাই (WebView Settings থেকে)
        @JavascriptInterface
        fun getAlarmSound(): Int = Reminders.fsSound(this@MainActivity)

        @JavascriptInterface
        fun setAlarmSound(type: Int) {
            Reminders.setFsSound(this@MainActivity, type)
        }

        // হোম স্ক্রিন উইজেটের তথ্য (আজকের পানি + পরের রিমাইন্ডার) SharedPreferences-এ রাখা
        @JavascriptInterface
        fun setWidgetData(json: String) {
            try {
                val o = org.json.JSONObject(json)
                getSharedPreferences("widget", Context.MODE_PRIVATE).edit()
                    .putInt("water", o.optInt("water", 0))
                    .putInt("goal", o.optInt("goal", 8))
                    .putString("next", o.optString("next", ""))
                    .apply()
                WidgetProvider.refresh(this@MainActivity)
            } catch (e: Exception) { }
        }

        // ব্যাকআপ: JSON লেখা শেয়ার শিটে পাঠানো (যেকোনো অ্যাপে সেভ করা যায়)
        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                try {
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text)
                    startActivity(Intent.createChooser(i, "PilesCare Backup"))
                } catch (e: Exception) { }
            }
        }

        // ব্যাকআপ: JSON ক্লিপবোর্ডে কপি
        @JavascriptInterface
        fun copyText(text: String) {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("PilesCare backup", text))
            } catch (e: Exception) { }
        }

        // v20: ব্যাকআপ ফাইল সেভ — সিস্টেম ফাইল পিকার (SAF) খোলে; ব্যবহারকারী Google Drive
        // বা ফোনের স্টোরেজ বেছে নেয়। কোনো আলাদা পারমিশন লাগে না।
        // রিকোয়েস্ট কোড 81/82: বিদ্যমান কোড 1 (নোটিফিকেশন), 77/78 (ওয়েব পারমিশন) থেকে আলাদা।
        @JavascriptInterface
        fun saveBackupFile(name: String, content: String) {
            runOnUiThread {
                try {
                    pendingBakName = name
                    pendingBakContent = content
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, name)
                    startActivityForResult(i, REQ_BAK_SAVE)
                } catch (e: Exception) {
                    pendingBakName = null
                    pendingBakContent = null
                    bakResult("error")
                }
            }
        }

        // v20: ব্যাকআপ ফাইল থেকে রিস্টোর — পিকার থেকে বেছে নেওয়া ফাইল পড়ে WebView-তে পাঠায়
        @JavascriptInterface
        fun loadBackupFile() {
            runOnUiThread {
                try {
                    val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
                    startActivityForResult(i, REQ_BAK_LOAD)
                } catch (e: Exception) {
                    bakLoaded(null)
                }
            }
        }

        // v46: আজকের অটো ধাপ — JS হোম টাইল ও হাঁটার পেজে দেখায়
        @JavascriptInterface
        fun getSteps(): String {
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
            val perm = Build.VERSION.SDK_INT < 29 ||
                checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
            val p = stepPrefs()
            val today = if (p.getString("date", "") == stepTodayKey()) p.getLong("today", 0L) else 0L
            return "{\"today\":$today,\"perm\":$perm,\"sensor\":$sensor}"
        }

        @JavascriptInterface
        fun askStepsPermission() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= 29 &&
                    checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
                ) {
                    try { requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 79) } catch (e: Exception) { }
                }
            }
        }

        @JavascriptInterface
        fun testIn(sec: Int) {
            Reminders.scheduleAt(
                this@MainActivity, 998, System.currentTimeMillis() + sec * 1000L, 0, 0,
                "⏰ অ্যালার্ম পরীক্ষা", "ঠিক সময়ে বেজেছে ✓", "water", true
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = Color.WHITE // হালকা (সাদা) থিমই এখন ডিফল্ট
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.setBackgroundColor(bg)
        Reminders.channel(this)
        web = WebView(this)
        web.setBackgroundColor(bg)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "Native")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String?) { pageReady = true }
        }
        // v16: getUserMedia (QR স্ক্যানারের ক্যামেরা, ভয়েস নোটের মাইক) — রানটাইম অনুমতি চেয়ে তবেই grant
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val wantsCam = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                val wantsMic = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                runOnUiThread {
                    when {
                        wantsCam && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED -> {
                            pendingWebPerm = request
                            requestPermissions(arrayOf(Manifest.permission.CAMERA), 77)
                        }
                        wantsMic && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> {
                            pendingWebPerm = request
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 78)
                        }
                        else -> {
                            val grant = mutableListOf<String>()
                            if (wantsCam) grant.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                            if (wantsMic) grant.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                            if (grant.isEmpty()) request.deny() else request.grant(grant.toTypedArray())
                        }
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingWebPerm === request) pendingWebPerm = null
            }
        }
        setContentView(web)
        // v43: অ্যাপ খুললেই নোটিফিকেশনের অনুমতি চাও (আগে শুধু রিমাইন্ডার চালু করলে চাইত) —
        // অনুমতি না থাকলে কোনো রিমাইন্ডার/অ্যালার্মই দেখা যায় না
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            try { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) } catch (e: Exception) { }
        }
        // v46: স্টেপ কাউন্টারের অনুমতি (Android 10+) — নোটিফিকেশনের অনুরোধ একই লঞ্চে হয়ে থাকলে এইবার বাদ
        if (Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED &&
            !(Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        ) {
            try { requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 79) } catch (e: Exception) { }
        }
        if (savedInstanceState == null) {
            val tab = intent.getStringExtra("tab")
            web.loadUrl("file:///android_asset/index.html" + if (tab != null) "#$tab" else "")
        } else {
            web.restoreState(savedInstanceState)
        }
    }

    // v43: ফোনের ব্যাক বাটন — আগে সরাসরি অ্যাপ বন্ধ হয়ে যেত; এখন WebView-র ভিতরের
    // পেজ-ইতিহাসে এক ধাপ পেছনে যায়, একদম শুরুর পেজে থাকলেই কেবল অ্যাপ বন্ধ হয়
    override fun onBackPressed() {
        if (!::web.isInitialized) { super.onBackPressed(); return }
        web.evaluateJavascript("window.appBack?appBack():false") { r ->
            if (r != "true") super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        startSteps()
        // সেটিংস থেকে ফিরলে অবস্থা আবার দেখাও এবং অ্যালার্ম নতুন করে সেট করো
        try { Reminders.scheduleAll(this) } catch (e: Exception) { }
        if (::web.isInitialized) web.evaluateJavascript("window.onResumeNative&&onResumeNative()", null)
    }

    override fun onPause() {
        stopSteps()
        super.onPause()
    }

    // v20: SAF ফাইল পিকারের ফলাফল — সেভ হলে অপেক্ষমাণ JSON লেখা হয়, লোড হলে ফাইল পড়ে WebView-তে যায়।
    // ব্যবহারকারী পিকার বাতিল করলে (RESULT_CANCELED) চুপচাপ ফিরে আসা হয়, কোনো টোস্ট নয়।
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_BAK_SAVE) {
            val content = pendingBakContent
            pendingBakName = null
            pendingBakContent = null
            if (resultCode != Activity.RESULT_OK) return
            val uri = data?.data
            if (uri == null || content == null) { bakResult("error"); return }
            try {
                val os = contentResolver.openOutputStream(uri, "wt")
                if (os == null) { bakResult("error"); return }
                os.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                bakResult("saved")
            } catch (e: Exception) { bakResult("error") }
        } else if (requestCode == REQ_BAK_LOAD) {
            if (resultCode != Activity.RESULT_OK) return
            val uri = data?.data
            if (uri == null) { bakLoaded(null); return }
            try {
                val ins = contentResolver.openInputStream(uri)
                if (ins == null) { bakLoaded(null); return }
                val text = ins.bufferedReader(Charsets.UTF_8).use { it.readText() }
                bakLoaded(text)
            } catch (e: Exception) { bakLoaded(null) }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        // v16: ক্যামেরা/মাইকের ফলাফল অপেক্ষমাণ WebView অনুরোধে ফেরত দাও (নোটিফিকেশন সেটিংসে যাবে না)
        if (code == 77 || code == 78) {
            val req = pendingWebPerm
            pendingWebPerm = null
            if (req != null) {
                val granted = res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED
                val resName = if (code == 77) PermissionRequest.RESOURCE_VIDEO_CAPTURE else PermissionRequest.RESOURCE_AUDIO_CAPTURE
                if (granted) req.grant(arrayOf(resName)) else req.deny()
            }
            return
        }
        // v46: শুধু নোটিফিকেশন অনুমতি না পেলেই নোটিফিকেশন সেটিংস খোলো (স্টেপ অনুমতির জন্য নয়)
        val ni = perms.indexOf(Manifest.permission.POST_NOTIFICATIONS)
        if (ni >= 0 && ni < res.size && res[ni] != PackageManager.PERMISSION_GRANTED) openNotifSettings()
        web.evaluateJavascript("window.onResumeNative&&onResumeNative()", null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val tab = intent.getStringExtra("tab")
        if (tab in listOf("water", "pain", "food", "sitz", "sleep", "rem", "rep")) {
            web.evaluateJavascript("go('$tab')", null)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }
}

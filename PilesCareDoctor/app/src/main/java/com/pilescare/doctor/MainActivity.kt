package com.pilescare.doctor

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient

// PilesCare Doctor — minimal WebView shell. All logic lives in assets/index.html;
// data flows over Supabase REST from the WebView, so no native networking is needed.
class MainActivity : Activity() {
    private lateinit var web: WebView
    // v5: WebView ক্যামেরা/মাইক অনুরোধের জন্য অপেক্ষমাণ PermissionRequest (QR স্ক্যানার)
    private var pendingWebPerm: PermissionRequest? = null

    inner class Bridge {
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
        fun copyText(text: String) {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("PilesCare Doctor", text))
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                try {
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text)
                    startActivity(Intent.createChooser(i, "PilesCare Doctor"))
                } catch (e: Exception) { }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = Color.WHITE
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.setBackgroundColor(bg)
        web = WebView(this)
        web.setBackgroundColor(bg)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "Native")
        web.webViewClient = WebViewClient()
        // v5: getUserMedia (QR স্ক্যানারের ক্যামেরা) — রানটাইম অনুমতি চেয়ে তবেই grant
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
        if (savedInstanceState == null) {
            web.loadUrl("file:///android_asset/index.html")
        } else {
            web.restoreState(savedInstanceState)
        }
    }

    // v5: ক্যামেরা/মাইকের ফলাফল অপেক্ষমাণ WebView অনুরোধে ফেরত দাও
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 77 || code == 78) {
            val req = pendingWebPerm
            pendingWebPerm = null
            if (req != null) {
                val granted = res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED
                val resName = if (code == 77) PermissionRequest.RESOURCE_VIDEO_CAPTURE else PermissionRequest.RESOURCE_AUDIO_CAPTURE
                if (granted) req.grant(arrayOf(resName)) else req.deny()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::web.isInitialized) web.saveState(outState)
    }
}

package com.dl.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var bridge: DlBridge
    private var pageLoaded = false
    private var pendingSharedUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        bridge = DlBridge(this, webView) { isDark ->
            runOnUiThread {
                val bg = if (isDark) Color.parseColor("#0E1013") else Color.parseColor("#F2F3F5")
                window.statusBarColor = bg
                window.navigationBarColor = bg
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
        }

        webView.addJavascriptInterface(bridge, "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageLoaded = true
                bridge.notifyEngineState()
                pendingSharedUrl?.let { shared ->
                    dispatchSharedUrl(shared)
                    pendingSharedUrl = null
                }
            }
        }

        extractSharedUrl(intent)?.let { pendingSharedUrl = it }
        webView.loadUrl("file:///android_asset/www/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSharedUrl(intent)?.let { shared ->
            if (pageLoaded) {
                dispatchSharedUrl(shared)
            } else {
                pendingSharedUrl = shared
            }
        }
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        val regex = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
        return regex.find(text)?.value
    }

    private fun dispatchSharedUrl(url: String) {
        val safe = JSONObject.quote(url)
        webView.post {
            webView.evaluateJavascript("window.onSharedUrl && window.onSharedUrl($safe);", null)
        }
    }

    override fun onDestroy() {
        bridge.shutdown()
        super.onDestroy()
    }
}

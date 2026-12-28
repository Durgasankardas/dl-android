package com.dl.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import org.json.JSONObject
import java.io.File
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat


class MainActivity : AppCompatActivity() {

    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: WebView
    private lateinit var bridge: DlBridge

    private var loginOverlay: LinearLayout? = null
    private var loginWebView: WebView? = null

    private var videoOverlay: LinearLayout? = null
    private var activeVideoView: VideoView? = null

    private var pageLoaded = false
    private var pendingSharedUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootLayout = FrameLayout(this)
        webView = WebView(this)
        rootLayout.addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(rootLayout)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        bridge = DlBridge(
            context = this,
            webView = webView,
            onThemeChange = { isDark ->
                runOnUiThread {
                    val bg = if (isDark) Color.parseColor("#0E1013") else Color.parseColor("#F2F3F5")
                    window.statusBarColor = bg
                    window.navigationBarColor = bg
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !isDark
                    controller.isAppearanceLightNavigationBars = !isDark
                }
            },
            onOpenLogin = {
                runOnUiThread { showLoginOverlay() }
            },
            onPlayVideo = { title, uriStr, mime ->
                runOnUiThread { showVideoOverlay(title, uriStr, mime) }
            }
        )

        webView.addJavascriptInterface(bridge, "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageLoaded = true
                bridge.notifyEngineState()
                bridge.notifyCookieState()
                bridge.notifyQueueState()
                bridge.notifyLibraryState()
                pendingSharedUrl?.let { shared ->
                    dispatchSharedUrl(shared)
                    pendingSharedUrl = null
                }
            }
        }

        extractSharedUrl(intent)?.let { pendingSharedUrl = it }
        webView.loadUrl("file:///android_asset/www/index.html")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            }
        }

    }

    private fun showVideoOverlay(title: String, uriStr: String, mime: String) {
        closeVideoOverlay()
        bridge.stopAudio()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0C0F"))
            isClickable = true
            isFocusable = true
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14171C"))
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }

        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#F1F3F5"))
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }

        val extBtn = Button(this).apply {
            text = "External"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#38BDF8"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                closeVideoOverlay()
                openExternalMedia(uriStr, mime)
            }
        }

        val closeBtn = Button(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#8B94A3"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { closeVideoOverlay() }
        }

        bar.addView(titleView)
        bar.addView(extBtn)
        bar.addView(closeBtn)

        val videoHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.BLACK)
        }

        val videoView = VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
        }

        val controller = MediaController(this)
        controller.setAnchorView(videoHolder)
        videoView.setMediaController(controller)

        videoView.setOnPreparedListener { mp ->
            mp.isLooping = false
            videoView.start()
        }

        videoView.setOnErrorListener { _, _, _ ->
            closeVideoOverlay()
            openExternalMedia(uriStr, mime)
            true
        }

        videoView.setVideoURI(Uri.parse(uriStr))
        videoHolder.addView(videoView)

        container.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        container.addView(videoHolder)

        videoOverlay = container
        activeVideoView = videoView
        rootLayout.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun closeVideoOverlay() {
        activeVideoView?.apply {
            try {
                stopPlayback()
            } catch (_: Exception) {}
        }
        activeVideoView = null
        videoOverlay?.let { rootLayout.removeView(it) }
        videoOverlay = null
    }

    private fun openExternalMedia(uriStr: String, mime: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uriStr), mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Play with"))
        } catch (_: Exception) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showLoginOverlay() {
        if (loginOverlay != null) return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1013"))
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#171A20"))
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }

        val titleView = TextView(this).apply {
            text = "YouTube Sign-In"
            setTextColor(Color.parseColor("#F1F3F5"))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }

        val clearBtn = Button(this).apply {
            text = "Clear"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#F87171"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                clearYouTubeCookies()
                closeLoginOverlay()
            }
        }

        val saveBtn = Button(this).apply {
            text = "Save"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#38BDF8"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                if (saveYouTubeCookies()) {
                    closeLoginOverlay()
                } else {
                    titleView.text = "Sign in first, then tap Save"
                }
            }
        }

        val closeBtn = Button(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#8B94A3"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { closeLoginOverlay() }
        }

        bar.addView(titleView)
        bar.addView(clearBtn)
        bar.addView(saveBtn)
        bar.addView(closeBtn)

        val authWebView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                userAgentString = userAgentString.replace("; wv", "")
            }
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)
            webViewClient = WebViewClient()
            loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https://m.youtube.com/")
        }

        container.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        container.addView(authWebView)

        loginOverlay = container
        loginWebView = authWebView
        rootLayout.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun closeLoginOverlay() {
        loginWebView?.apply {
            stopLoading()
            destroy()
        }
        loginWebView = null
        loginOverlay?.let { rootLayout.removeView(it) }
        loginOverlay = null
    }

    private fun saveYouTubeCookies(): Boolean {
        val cm = CookieManager.getInstance()
        cm.flush()

        val cookieMap = LinkedHashMap<String, String>()
        val domains = listOf("https://www.youtube.com", "https://m.youtube.com")
        for (domain in domains) {
            val raw = cm.getCookie(domain) ?: continue
            raw.split(";").forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val key = part.substring(0, idx).trim()
                    val value = part.substring(idx + 1).trim()
                    if (key.isNotEmpty()) cookieMap[key] = value
                }
            }
        }

        val loggedIn = cookieMap.containsKey("LOGIN_INFO") ||
            cookieMap.containsKey("SAPISID") ||
            cookieMap.containsKey("__Secure-1PSID") ||
            cookieMap.containsKey("SID")

        if (!loggedIn) return false

        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        for ((k, v) in cookieMap) {
            sb.append(".youtube.com\tTRUE\t/\tTRUE\t2147483647\t$k\t$v\n")
        }

        File(filesDir, "youtube_cookies.txt").writeText(sb.toString())
        bridge.onCookiesUpdated(true, "YouTube connected — ready to download")
        return true
    }

    private fun clearYouTubeCookies() {
        File(filesDir, "youtube_cookies.txt").delete()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        bridge.onCookiesUpdated(false, "YouTube cookies cleared")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (videoOverlay != null) {
            closeVideoOverlay()
            return
        }
        val auth = loginWebView
        if (loginOverlay != null) {
            if (auth != null && auth.canGoBack()) {
                auth.goBack()
            } else {
                closeLoginOverlay()
            }
            return
        }
                if (bridge.hasActiveDownloads()) {
            moveTaskToBack(true)
            return
        }
        super.onBackPressed()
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
        closeVideoOverlay()
        closeLoginOverlay()
        bridge.shutdown()
        super.onDestroy()
    }
}

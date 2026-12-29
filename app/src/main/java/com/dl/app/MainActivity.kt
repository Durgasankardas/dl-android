package com.dl.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: WebView
    private lateinit var bridge: DlBridge

    private val imageLoader = Executors.newSingleThreadExecutor()

    private var loginOverlay: LinearLayout? = null
    private var loginWebView: WebView? = null

    private var videoOverlay: LinearLayout? = null
    private var activeVideoView: VideoView? = null

    private var imageOverlay: LinearLayout? = null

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
            allowContentAccess = true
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
            onOpenAccounts = { platform ->
                runOnUiThread {
                    when (platform) {
                        "youtube" -> showLoginOverlay("youtube")
                        "instagram" -> showLoginOverlay("instagram")
                        else -> showAccountChooser()
                    }
                }
            },
            onPlayVideo = { title, uriStr, mime ->
                runOnUiThread { showVideoOverlay(title, uriStr, mime) }
            },
            onPlayImage = { title, uriStr, mime ->
                runOnUiThread { showImageOverlay(title, uriStr, mime) }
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

    private fun showAccountChooser() {
        val ytOk = File(filesDir, "youtube_cookies.txt").let { it.exists() && it.length() > 40 }
        val igOk = File(filesDir, "instagram_cookie_header.txt").let { it.exists() && it.length() > 20 }

        val items = arrayOf(
            "YouTube  ·  ${if (ytOk) "Connected ✓" else "Sign in"}",
            "Instagram  ·  ${if (igOk) "Connected ✓" else "Sign in (Optional)"}"
        )

        AlertDialog.Builder(this)
            .setTitle("Connected Accounts")
            .setItems(items) { _, which ->
                if (which == 0) showLoginOverlay("youtube")
                else showLoginOverlay("instagram")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showImageOverlay(title: String, uriStr: String, mime: String) {
        closeImageOverlay()
        closeVideoOverlay()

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
            text = "Gallery"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#38BDF8"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                closeImageOverlay()
                openExternalMedia(uriStr, mime)
            }
        }

        val closeBtn = Button(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#8B94A3"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { closeImageOverlay() }
        }

        bar.addView(titleView)
        bar.addView(extBtn)
        bar.addView(closeBtn)

        val imageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }

        container.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        container.addView(imageView)

        imageOverlay = container
        rootLayout.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        imageLoader.execute {
            val bmp = decodeScaledBitmap(Uri.parse(uriStr), 2048)
            runOnUiThread {
                if (imageOverlay != container) return@runOnUiThread
                if (bmp != null) {
                    imageView.setImageBitmap(bmp)
                } else {
                    closeImageOverlay()
                    openExternalMedia(uriStr, mime)
                }
            }
        }
    }

    private fun decodeScaledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            var sample = 1
            while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        } catch (_: Exception) {
            null
        }
    }

    private fun closeImageOverlay() {
        imageOverlay?.let { rootLayout.removeView(it) }
        imageOverlay = null
    }

    private fun showVideoOverlay(title: String, uriStr: String, mime: String) {
        closeImageOverlay()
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
            startActivity(Intent.createChooser(intent, "Open with"))
        } catch (_: Exception) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showLoginOverlay(platform: String) {
        if (loginOverlay != null) closeLoginOverlay()
        val isIg = platform == "instagram"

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
            text = if (isIg) "Instagram Sign-In" else "YouTube Sign-In"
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
                if (isIg) clearInstagramCookies() else clearYouTubeCookies()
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
                val ok = if (isIg) saveInstagramCookies() else saveYouTubeCookies()
                if (ok) {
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

        val loginUrl = if (isIg) {
            "https://www.instagram.com/accounts/login/"
        } else {
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https://m.youtube.com/"
        }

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
            loadUrl(loginUrl)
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

    private fun readCookiesForDomains(domains: List<String>): LinkedHashMap<String, String> {
        val cm = CookieManager.getInstance()
        cm.flush()
        val cookieMap = LinkedHashMap<String, String>()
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
        return cookieMap
    }

    private fun saveYouTubeCookies(): Boolean {
        val cookieMap = readCookiesForDomains(listOf("https://www.youtube.com", "https://m.youtube.com"))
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
        bridge.onCookiesUpdated("YouTube connected — ready to download")
        return true
    }

    private fun clearYouTubeCookies() {
        File(filesDir, "youtube_cookies.txt").delete()
        bridge.onCookiesUpdated("YouTube cookies cleared")
    }

    private fun saveInstagramCookies(): Boolean {
        val cookieMap = readCookiesForDomains(listOf("https://www.instagram.com", "https://m.instagram.com"))
        val loggedIn = cookieMap.containsKey("sessionid") && cookieMap["sessionid"].orEmpty().isNotBlank()
        if (!loggedIn) return false

        val netscape = StringBuilder("# Netscape HTTP Cookie File\n")
        val headerParts = ArrayList<String>()
        for ((k, v) in cookieMap) {
            netscape.append(".instagram.com\tTRUE\t/\tTRUE\t2147483647\t$k\t$v\n")
            headerParts.add("$k=$v")
        }

        File(filesDir, "instagram_cookies.txt").writeText(netscape.toString())
        File(filesDir, "instagram_cookie_header.txt").writeText(headerParts.joinToString("; "))
        bridge.onCookiesUpdated("Instagram connected — photos & reels ready")
        return true
    }

    private fun clearInstagramCookies() {
        File(filesDir, "instagram_cookies.txt").delete()
        File(filesDir, "instagram_cookie_header.txt").delete()
        bridge.onCookiesUpdated("Instagram cookies cleared")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (imageOverlay != null) {
            closeImageOverlay()
            return
        }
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
        closeImageOverlay()
        closeVideoOverlay()
        closeLoginOverlay()
        imageLoader.shutdownNow()
        bridge.shutdown()
        super.onDestroy()
    }
}

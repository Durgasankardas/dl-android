package com.dl.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class DlBridge(
    private val context: Context,
    private val webView: WebView,
    private val onThemeChange: (Boolean) -> Unit,
    private val onOpenLogin: () -> Unit
) {
    private val executor = Executors.newCachedThreadPool()
    private val engineReady = AtomicBoolean(false)
    private var initError: String? = null

    @Volatile private var infoCancelled = false
    @Volatile private var dlCancelled = false

    private val videoSortMap = mapOf(
        "2160" to "res:2160,vcodec:vp9,acodec:m4a",
        "1440" to "res:1440,vcodec:vp9,acodec:m4a",
        "1080" to "res:1080,vcodec:h264,acodec:m4a",
        "720" to "res:720,vcodec:h264,acodec:m4a",
        "480" to "res:480,vcodec:h264,acodec:m4a"
    )

    private val audioBitrateMap = mapOf(
        "320" to "320K",
        "192" to "192K",
        "128" to "128K"
    )

    init {
        executor.execute {
            try {
                val appCtx = context.applicationContext
                YoutubeDL.getInstance().init(appCtx)
                FFmpeg.getInstance().init(appCtx)

                val prefs = appCtx.getSharedPreferences("dl_prefs", Context.MODE_PRIVATE)
                if (!prefs.getBoolean("ytdlp_updated_v1", false)) {
                    try {
                        val status = YoutubeDL.getInstance().updateYoutubeDL(
                            appCtx,
                            YoutubeDL.UpdateChannel.NIGHTLY
                        )
                        if (status == YoutubeDL.UpdateStatus.DONE ||
                            status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
                        ) {
                            prefs.edit().putBoolean("ytdlp_updated_v1", true).apply()
                        }
                    } catch (_: Exception) {}
                }

                engineReady.set(true)
            } catch (e: Exception) {
                initError = extractCleanError(e.message) ?: "Engine init failed"
            }
            notifyEngineState()
        }
    }

    private fun getCookiesFile(): File? {
        val file = File(context.filesDir, "youtube_cookies.txt")
        return if (file.exists() && file.length() > 40) file else null
    }

    private fun getQuickJsPath(): String? {
        val qjs = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        return if (qjs.exists()) qjs.absolutePath else null
    }

    private fun getCacheDirPath(): String {
        val dir = File(context.cacheDir, "ytdlp-cache").apply { mkdirs() }
        return dir.absolutePath
    }

    private fun YoutubeDLRequest.applyJsRuntimeAndCache() {
        addOption("--cache-dir", getCacheDirPath())
        getQuickJsPath()?.let { qjsPath ->
            addOption("--js-runtimes", "quickjs:$qjsPath")
            addOption("--remote-components", "ejs:github")
        }
    }

    private fun isYouTubeUrl(url: String): Boolean =
        url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true)

    fun notifyEngineState() {
        val ready = engineReady.get()
        val err = if (initError != null) JSONObject.quote(initError) else "null"
        emitJs("window.onEngineState && window.onEngineState($ready, $err);")
    }

    fun notifyCookieState() {
        val connected = getCookiesFile() != null
        emitJs("window.onCookieState && window.onCookieState($connected, null);")
    }

    fun onCookiesUpdated(connected: Boolean, msg: String) {
        emitJs("window.onCookieState && window.onCookieState($connected, ${JSONObject.quote(msg)});")
    }

    @JavascriptInterface
    fun openYouTubeLogin() {
        onOpenLogin()
    }

    @JavascriptInterface
    fun setTheme(theme: String) {
        onThemeChange(theme == "dark")
    }

    @JavascriptInterface
    fun readClipboard(): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip: ClipData? = cm.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(context).toString().trim()
            } else ""
        } catch (_: Exception) {
            ""
        }
    }

    @JavascriptInterface
    fun cancelInfo() {
        infoCancelled = true
        try {
            YoutubeDL.getInstance().destroyProcessById("info")
        } catch (_: Exception) {}
    }

    @JavascriptInterface
    fun getInfo(url: String) {
        cancelInfo()
        infoCancelled = false

        executor.execute {
            var sentQuickPreview = false

            // 1. Instant YouTube preview (~0.3s) so formats open immediately
            if (isYouTubeUrl(url)) {
                val quick = fetchYouTubeOEmbed(url)
                if (quick != null && !infoCancelled) {
                    sentQuickPreview = true
                    emitJs("window.onInfoResult && window.onInfoResult(${JSONObject.quote(quick.toString())});")
                }
            }

            if (infoCancelled) return@execute

            if (!waitForEngine()) {
                if (!sentQuickPreview) {
                    emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote(initError ?: "Engine not ready")});")
                }
                return@execute
            }

            // 2. Background full metadata fetch for duration & max resolution
            try {
                val cookies = if (isYouTubeUrl(url)) getCookiesFile() else null
                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--skip-download")
                    addOption("--dump-json")
                    addOption("--no-warnings")
                    applyJsRuntimeAndCache()
                    if (cookies != null) {
                        addOption("--cookies", cookies.absolutePath)
                    }
                }

                val response = YoutubeDL.getInstance().execute(request, "info")
                if (infoCancelled) return@execute

                val jsonLine = response.out
                    .lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("{") }
                    ?: throw Exception("Preview unavailable")

                val info = JSONObject(jsonLine)
                val title = info.optString("title", "Untitled video")
                val durationSec = info.optDouble("duration", -1.0)
                val uploader = info.optString("channel", "").ifBlank {
                    info.optString("uploader", "")
                }
                val platform = info.optString("extractor_key", "")

                var thumbnail = info.optString("thumbnail", "")
                if (thumbnail.isBlank()) {
                    val thumbs = info.optJSONArray("thumbnails")
                    if (thumbs != null && thumbs.length() > 0) {
                        thumbnail = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "") ?: ""
                    }
                }

                var maxHeight = 0
                val formats = info.optJSONArray("formats")
                if (formats != null) {
                    for (i in 0 until formats.length()) {
                        val f = formats.optJSONObject(i) ?: continue
                        val vcodec = f.optString("vcodec", "none")
                        if (vcodec != "none" && vcodec.isNotBlank()) {
                            val tier = getFormatTier(f.optInt("width", 0), f.optInt("height", 0))
                            if (tier > maxHeight) maxHeight = tier
                        }
                    }
                }
                if (maxHeight == 0) {
                    maxHeight = getFormatTier(info.optInt("width", 0), info.optInt("height", 0))
                }

                val payload = JSONObject().apply {
                    put("title", title)
                    put("thumbnail", thumbnail.ifBlank { JSONObject.NULL })
                    put("duration", formatDuration(durationSec) ?: JSONObject.NULL)
                    put("uploader", uploader.ifBlank { JSONObject.NULL })
                    put("platform", platform.ifBlank { JSONObject.NULL })
                    put("maxHeight", if (maxHeight > 0) maxHeight else JSONObject.NULL)
                    put("maxQuality", tierToLabel(maxHeight) ?: JSONObject.NULL)
                }

                emitJs("window.onInfoResult && window.onInfoResult(${JSONObject.quote(payload.toString())});")
            } catch (e: Exception) {
                if (infoCancelled || sentQuickPreview) return@execute
                val msg = extractCleanError(e.message) ?: "Preview unavailable"
                emitJs("window.onInfoError && window.onInfoError(${JSONObject.quote(msg)});")
            }
        }
    }

    @JavascriptInterface
    fun cancelDownload() {
        dlCancelled = true
        try {
            YoutubeDL.getInstance().destroyProcessById("dl")
        } catch (_: Exception) {}
    }

    @JavascriptInterface
    fun startDownload(url: String, format: String, quality: String) {
        // Stop background metadata fetch so it doesn't compete with download
        cancelInfo()
        cancelDownload()
        dlCancelled = false

        executor.execute {
            if (!waitForEngine()) {
                emitJs("window.onDownloadError && window.onDownloadError(${JSONObject.quote(initError ?: "Engine not ready")});")
                return@execute
            }

            val safeFormat = if (format == "mp3") "mp3" else "mp4"
            val tempDir = File(context.cacheDir, "dl-${System.currentTimeMillis()}").apply { mkdirs() }

            try {
                val outputTemplate = File(tempDir, "%(title).80s.%(ext)s").absolutePath
                val cookies = if (isYouTubeUrl(url)) getCookiesFile() else null

                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--restrict-filenames")
                    addOption("--no-mtime")
                    addOption("-N", "8")
                    addOption("--http-chunk-size", "10M")
                    addOption("--newline")
                    applyJsRuntimeAndCache()

                    if (cookies != null) {
                        addOption("--cookies", cookies.absolutePath)
                    }

                    if (safeFormat == "mp3") {
                        val bitrate = audioBitrateMap[quality] ?: "320K"
                        addOption("-f", "ba[ext=m4a]/ba/b")
                        addOption("-x")
                        addOption("--audio-format", "mp3")
                        addOption("--audio-quality", bitrate)
                        addOption("--postprocessor-args", "ExtractAudio+ffmpeg_o:-threads 4")
                    } else {
                        val sort = videoSortMap[quality] ?: videoSortMap["1080"]!!
                        // Grab native AAC (m4a) so FFmpeg merges via instant stream-copy (no re-encode)
                        addOption("-f", "bv*+ba[ext=m4a]/bv*+ba/b")
                        addOption("-S", sort)
                        addOption("--merge-output-format", "mp4")
                    }

                    addOption("-o", outputTemplate)
                }

                YoutubeDL.getInstance().execute(request, "dl") { progress, _, line ->
                    if (!dlCancelled) {
                        val pct = if (progress >= 0f) progress.coerceIn(0f, 100f) else -1f
                        emitJs("window.onDownloadProgress && window.onDownloadProgress($pct, ${JSONObject.quote(line)});")
                    }
                }

                if (dlCancelled) {
                    emitJs("window.onDownloadCancelled && window.onDownloadCancelled();")
                    return@execute
                }

                val targetExt = ".$safeFormat"
                val files = tempDir.listFiles()?.toList().orEmpty()
                val outFile = files.firstOrNull { it.name.endsWith(targetExt, ignoreCase = true) }
                    ?: files.firstOrNull { !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?: throw Exception("Output file generate nahi hui.")

                val savedName = saveToPublicDownloads(outFile, safeFormat)
                emitJs("window.onDownloadSuccess && window.onDownloadSuccess(${JSONObject.quote(savedName)});")
            } catch (e: Exception) {
                if (dlCancelled) {
                    emitJs("window.onDownloadCancelled && window.onDownloadCancelled();")
                } else {
                    val rawMsg = extractCleanError(e.message) ?: "Download failed"
                    val friendlyMsg = if (
                        rawMsg.contains("sign in", ignoreCase = true) ||
                        rawMsg.contains("not a bot", ignoreCase = true)
                    ) {
                        "YouTube sign-in needed — tap the key icon above"
                    } else {
                        rawMsg
                    }
                    emitJs("window.onDownloadError && window.onDownloadError(${JSONObject.quote(friendlyMsg)});")
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    @JavascriptInterface
    fun updateEngine() {
        executor.execute {
            if (!waitForEngine()) {
                emitJs("window.onUpdateResult && window.onUpdateResult(false, ${JSONObject.quote("Engine not ready")});")
                return@execute
            }
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    context.applicationContext,
                    YoutubeDL.UpdateChannel.NIGHTLY
                )
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "Engine updated to latest"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Engine already up to date"
                    else -> "Update check complete"
                }
                emitJs("window.onUpdateResult && window.onUpdateResult(true, ${JSONObject.quote(msg)});")
            } catch (e: Exception) {
                val msg = extractCleanError(e.message) ?: "Update failed"
                emitJs("window.onUpdateResult && window.onUpdateResult(false, ${JSONObject.quote(msg)});")
            }
        }
    }

    private fun fetchYouTubeOEmbed(url: String): JSONObject? {
        if (!isYouTubeUrl(url)) return null
        return try {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val conn = URL("https://www.youtube.com/oembed?url=$encoded&format=json")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            if (conn.responseCode != 200) return null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            JSONObject().apply {
                put("title", json.optString("title", "YouTube video"))
                put("thumbnail", json.optString("thumbnail_url", "").ifBlank { JSONObject.NULL })
                put("duration", JSONObject.NULL)
                put("uploader", json.optString("author_name", "").ifBlank { JSONObject.NULL })
                put("platform", "YouTube")
                put("maxHeight", JSONObject.NULL)
                put("maxQuality", JSONObject.NULL)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractCleanError(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val errorLine = lines.lastOrNull { it.contains("ERROR:", ignoreCase = true) }
        val chosen = errorLine ?: lines.lastOrNull() ?: return null
        return chosen.replace(Regex("^.*ERROR:\\s*", RegexOption.IGNORE_CASE), "").trim()
    }

    private fun saveToPublicDownloads(file: File, format: String): String {
        val mime = if (format == "mp3") "audio/mpeg" else "video/mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/dl")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Downloads folder me file save nahi ho payi.")
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return file.name
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "dl"
            ).apply { mkdirs() }
            val dest = File(dir, file.name)
            file.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
            return dest.name
        }
    }

    private fun waitForEngine(): Boolean {
        val deadline = System.currentTimeMillis() + 30_000
        while (!engineReady.get() && initError == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(150)
        }
        return engineReady.get()
    }

    private fun getFormatTier(width: Int, height: Int): Int {
        if (width <= 0 && height <= 0) return 0
        if (width <= 0 || height <= 0) return height
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)
        return when {
            longSide >= 3800 || shortSide >= 2160 -> 2160
            longSide >= 2500 || shortSide >= 1440 -> 1440
            shortSide >= 1080 -> 1080
            shortSide >= 720 -> 720
            shortSide >= 480 -> 480
            else -> shortSide
        }
    }

    private fun tierToLabel(tier: Int): String? = when {
        tier <= 0 -> null
        tier >= 2160 -> "4K"
        tier >= 1440 -> "2K"
        else -> "${tier}p"
    }

    private fun formatDuration(seconds: Double): String? {
        if (seconds <= 0.0 || seconds.isNaN()) return null
        val total = seconds.toLong()
        val hrs = total / 3600
        val mins = (total % 3600) / 60
        val secs = total % 60
        return if (hrs > 0) {
            String.format("%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format("%d:%02d", mins, secs)
        }
    }

    private fun emitJs(script: String) {
        webView.post { webView.evaluateJavascript(script, null) }
    }

    fun shutdown() {
        cancelInfo()
        cancelDownload()
        executor.shutdownNow()
    }
}

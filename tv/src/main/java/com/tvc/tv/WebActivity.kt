package com.tvc.tv
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.*

// Plays page links: official web players for big sites, stream detection for other pages
class WebActivity : Activity() {
    companion object { var current: WebActivity? = null }
    private lateinit var web: WebView
    private var lastKey = ""
    private var lastTime = 0L
    private var known = false
    private var handed = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        current = this
        web = WebView(this).apply { keepScreenOn = true; setBackgroundColor(0xFF000000.toInt()) }
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false }
        web.webChromeClient = WebChromeClient()
        val link = intent.getStringExtra("url")!!
        val host = Uri.parse(link).host.orEmpty()
        val youtube = Regex("(?:v=|youtu\\.be/|shorts/|live/|embed/)([\\w-]{11})").find(link)?.groupValues?.get(1)
        val daily = Regex("(?:video/|dai\\.ly/)([A-Za-z0-9]+)").find(link)?.groupValues?.get(1)
        val target = when {
            youtube != null && "youtu" in host -> "https://www.youtube.com/embed/$youtube?autoplay=1"
            daily != null && ("dailymotion" in host || "dai.ly" in host) -> "https://www.dailymotion.com/embed/video/$daily?autoplay=1"
            "facebook" in host || "fb.watch" in host -> "https://www.facebook.com/plugins/video.php?autoplay=true&href=" + Uri.encode(link)
            "instagram" in host -> link.substringBefore("?").trimEnd('/') + "/embed"
            else -> link
        }
        known = target != link || "youtu" in host || "instagram" in host
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.scheme !in listOf("http", "https")
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val path = r.url.path.orEmpty().lowercase()
                if (!known && !handed && listOf(".m3u8", ".mpd", ".mp4").any { path.endsWith(it) }) {
                    handed = true
                    val headers = r.requestHeaders.toMutableMap()
                    headers.remove("Range")
                    CookieManager.getInstance().getCookie(r.url.toString())?.let { headers["Cookie"] = it }
                    runOnUiThread { TvService.instance?.playStream(r.url, headers); finish() }
                }
                return null
            }
        }
        setContentView(web)
        web.loadUrl(target, mapOf("Referer" to "https://com.tvc.tv"))
    }

    private fun video(js: String) = web.evaluateJavascript(
        "(function(){var v=document.querySelector('video');if(!v)return false;$js;return true})()", null)

    fun command(c: String) {
        when (c) {
            "stop" -> finish()
            "toggle" -> web.evaluateJavascript("(function(){var v=document.querySelector('video');if(!v)return false;v.paused?v.play():v.pause();return true})()") {
                if (it != "true") tap()
            }
            "back", "fwd" -> {
                val now = SystemClock.elapsedRealtime()
                val double = c == lastKey && now - lastTime < 400
                val seconds = (if (double) 295 else 5) * if (c == "back") -1 else 1
                video("v.currentTime+=($seconds)")
                lastKey = if (double) "" else c
                lastTime = now
            }
        }
    }

    private fun tap() {
        val t = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(t, t, action, web.width / 2f, web.height / 2f, 0)
            web.dispatchTouchEvent(e); e.recycle()
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val c = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> "toggle"
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> "back"
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "fwd"
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP -> "stop"
            else -> return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) command(c)
        return true
    }

    override fun onDestroy() { if (current == this) current = null; web.destroy(); super.onDestroy() }
}

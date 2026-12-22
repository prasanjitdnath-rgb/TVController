package com.tvc.tv
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.ui.PlayerView

class PlayerActivity : Activity() {
    private lateinit var view: PlayerView
    private lateinit var hint: TextView
    private var lastKey = 0
    private var lastTime = 0L
    private var startPosition = 0L
    private val hide = Runnable { hint.visibility = View.GONE }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        view = PlayerView(this).apply { keepScreenOn = true; useController = false; player = TvService.player }
        hint = TextView(this).apply {
            textSize = 24f; setTextColor(-1); setBackgroundColor(0xAA000000.toInt()); setPadding(40, 20, 40, 20); visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(hint, FrameLayout.LayoutParams(-2, -2, 81).apply { bottomMargin = 60 })
        })
        val check = object : Runnable {
            override fun run() {
                if ((TvService.player?.mediaItemCount ?: 0) == 0) finish() else view.postDelayed(this, 500)
            }
        }
        view.postDelayed(check, 500)
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        // Immersive full screen: hide status and navigation bars
        if (focus) window.decorView.systemUiVisibility = 0x1706
    }

    private fun time(ms: Long) = android.text.format.DateUtils.formatElapsedTime(ms / 1000)

    private fun show(label: String, position: Long? = null) {
        val p = TvService.player ?: return
        hint.text = "$label   ${time(position ?: p.currentPosition)} / ${time(maxOf(p.duration, 0))}"
        hint.visibility = View.VISIBLE
        hint.removeCallbacks(hide); hint.postDelayed(hide, 2000)
    }

    // Single press = 5 seconds, double press = 5 minutes in total
    private fun seek(key: Int, direction: Int) {
        val p = TvService.player ?: return
        val now = SystemClock.elapsedRealtime()
        val double = key == lastKey && now - lastTime < 400
        if (!double) startPosition = p.currentPosition
        var target = startPosition + direction * if (double) 300_000L else 5_000L
        if (p.duration > 0) target = minOf(target, p.duration)
        target = maxOf(target, 0L)
        p.seekTo(target)
        lastKey = if (double) 0 else key
        lastTime = now
        show((if (direction < 0) "⏪ " else "⏩ ") + if (double) "5 min" else "5 sec", target)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val p = TvService.player ?: return super.dispatchKeyEvent(e)
        val first = e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (first) seek(21, -1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (first) seek(22, 1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (first) {
                if (p.isPlaying) { p.pause(); show("⏸ Pause") } else { p.play(); show("▶ Play") }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { p.play(); show("▶ Play") }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) { p.pause(); show("⏸ Pause") }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP ->
                if (e.action == KeyEvent.ACTION_UP) { p.stop(); p.clearMediaItems(); finish() }
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }
}

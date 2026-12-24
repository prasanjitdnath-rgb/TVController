package com.tvc.tv
import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import java.util.Locale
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
    private lateinit var panel: LinearLayout
    private lateinit var bar: ProgressBar
    private lateinit var clock: TextView
    private val hide = Runnable { if (TvService.player?.isPlaying == true) panel.visibility = View.GONE }
    private val refresh = object : Runnable {
        override fun run() { update(); view.postDelayed(this, 500) }
    }
    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = reveal()
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) = reveal()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        view = PlayerView(this).apply { keepScreenOn = true; useController = false; player = TvService.player }
        fun label(size: Float) = TextView(this).apply { textSize = size; setTextColor(-1); setShadowLayer(8f, 0f, 2f, 0xFF000000.toInt()) }
        hint = label(22f).apply { gravity = 17 }
        clock = label(16f)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(0xFF6A8BFF.toInt())
            secondaryProgressTintList = ColorStateList.valueOf(0x88FFFFFF.toInt())
            progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
        }
        val info = LinearLayout(this).apply {
            addView(clock, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label(16f).apply { text = "▲  Audio        ▼  Subtitles" })
        }
        // No background: the video stays fully visible behind the timeline
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(64, 0, 64, 40)
            addView(hint); addView(bar, LinearLayout.LayoutParams(-1, -2)); addView(info)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(panel, FrameLayout.LayoutParams(-1, -2, 80))
        })
        TvService.player?.addListener(listener)
        view.post(refresh)
        val check = object : Runnable {
            override fun run() {
                if ((TvService.player?.mediaItemCount ?: 0) == 0) finish() else view.postDelayed(this, 500)
            }
        }
        view.postDelayed(check, 500)
        reveal()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        // Immersive full screen: hide status and navigation bars
        if (focus) window.decorView.systemUiVisibility = 0x1706
    }

    private fun time(ms: Long) = android.text.format.DateUtils.formatElapsedTime(ms / 1000)

    private fun update(position: Long? = null) {
        val p = TvService.player ?: return
        val now = position ?: p.currentPosition
        val total = maxOf(p.duration, 0L)
        bar.progress = if (total > 0) (now * 1000 / total).toInt() else 0
        bar.secondaryProgress = p.bufferedPercentage * 10
        clock.text = if (total > 0) "${time(now)}  /  ${time(total)}" else time(now)
    }

    private fun reveal() {
        panel.visibility = View.VISIBLE
        panel.removeCallbacks(hide); panel.postDelayed(hide, 4000)
        update()
    }

    private fun show(label: String, position: Long? = null) {
        hint.text = label
        reveal()
        update(position)
    }

    override fun onDestroy() {
        TvService.player?.removeListener(listener)
        view.removeCallbacks(refresh)
        super.onDestroy()
    }

    private fun tracks(type: Int, title: String) {
        val p = TvService.player ?: return
        val names = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        var checked = -1
        val subtitles = type == C.TRACK_TYPE_TEXT
        fun params() = p.trackSelectionParameters.buildUpon()
        if (subtitles) {
            names.add("Off")
            actions.add { p.trackSelectionParameters = params().setTrackTypeDisabled(type, true).build() }
        }
        for (group in p.currentTracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val f = group.getTrackFormat(i)
                if (group.isTrackSelected(i)) checked = names.size
                val language = f.language?.let { Locale.forLanguageTag(it).displayLanguage }
                val channels = if (f.channelCount > 0) "${f.channelCount} ch" else null
                names.add(listOfNotNull(language, f.label, channels).joinToString(" • ").ifEmpty { "Track ${names.size + 1}" })
                actions.add {
                    p.trackSelectionParameters = params().setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                }
            }
        }
        if (names.size == (if (subtitles) 1 else 0)) {
            show(if (subtitles) "No subtitles in this video" else "No other audio found")
            return
        }
        if (subtitles && checked < 0) checked = 0
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(), checked) { dialog, which -> actions[which](); dialog.dismiss() }
            .show()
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
        if (first) { hint.text = ""; reveal() }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (first) seek(21, -1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (first) seek(22, 1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (first) {
                if (p.isPlaying) { p.pause(); show("⏸ Pause") } else { p.play(); show("▶ Play") }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { p.play(); show("▶ Play") }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) { p.pause(); show("⏸ Pause") }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK ->
                if (first) tracks(C.TRACK_TYPE_AUDIO, "Audio")
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CAPTIONS -> if (first) tracks(C.TRACK_TYPE_TEXT, "Subtitles")
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP ->
                if (e.action == KeyEvent.ACTION_UP) { p.stop(); p.clearMediaItems(); finish() }
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }
}

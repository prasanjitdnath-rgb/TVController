package com.tvc.tv
import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import androidx.media3.ui.PlayerView

class PlayerActivity : Activity() {
    private lateinit var view: PlayerView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        view = PlayerView(this).apply { keepScreenOn = true; player = TvService.player }
        setContentView(view)
        view.requestFocus()
        val check = object : Runnable {
            override fun run() {
                if ((TvService.player?.mediaItemCount ?: 0) == 0) finish() else view.postDelayed(this, 500)
            }
        }
        view.postDelayed(check, 500)
    }

    // TV remote: the player controls handle D-pad and media keys; Back stops playback
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (e.action == KeyEvent.ACTION_UP) { TvService.player?.run { stop(); clearMediaItems() }; finish() }
            return true
        }
        return view.dispatchKeyEvent(e) || super.dispatchKeyEvent(e)
    }
}

package com.tvc.tv
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private lateinit var tick: Runnable

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        startService(Intent(this, TvService::class.java))
        fun label(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; setTextColor(-1); gravity = 17 }
        val status = label("", 22f)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = 17; setPadding(96, 48, 96, 48)
            addView(label("TV Receiver", 36f))
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 48; bottomMargin = 32 })
            addView(bar, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(android.widget.FrameLayout(this).apply { addView(BackgroundView(context)); addView(content) })
        var asking = false
        val prefs = getSharedPreferences("tv", MODE_PRIVATE)
        tick = object : Runnable {
            override fun run() {
                status.text = TvService.status
                bar.visibility = if (TvService.percent < 0) 4 else 0
                bar.progress = TvService.percent
                val request = TvService.pending
                if (request != null && !asking) {
                    asking = true
                    android.app.AlertDialog.Builder(this@MainActivity).setTitle("Allow ${request.second} to control this TV?")
                        .setPositiveButton("Allow") { _, _ -> prefs.edit().putStringSet("ok", prefs.getStringSet("ok", emptySet())!! + request.first).apply() }
                        .setNegativeButton("Deny") { _, _ -> TvService.denied.add(request.first) }
                        .setOnDismissListener { TvService.pending = null; asking = false }.show()
                }
                status.postDelayed(this, 300)
            }
        }
        tick.run()
        if (android.os.Build.VERSION.SDK_INT < 29) requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls())
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
    }
}

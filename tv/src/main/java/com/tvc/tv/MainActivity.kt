package com.tvc.tv
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.media3.ui.PlayerView
import java.net.NetworkInterface

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        startService(Intent(this, TvService::class.java))
        val prefs = getSharedPreferences("tv", MODE_PRIVATE)
        if (!prefs.contains("pin")) prefs.edit().putString("pin", (100000 + java.security.SecureRandom().nextInt(900000)).toString()).commit()
        val ip = NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }?.hostAddress ?: "No network"
        fun label(t: String, size: Float, color: Int) = TextView(this).apply { text = t; textSize = size; setTextColor(color); gravity = 17 }
        val view = PlayerView(this).apply { keepScreenOn = true }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 24, 48, 24); setBackgroundColor(0xFF0B1020.toInt())
            addView(label("TV Receiver  •  PIN ${prefs.getString("pin", "")}", 28f, -1))
            addView(label("Choose this TV in the phone app (IP $ip)", 16f, 0xFF9AA4C0.toInt()))
            addView(view, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 24 })
        })
        if (android.os.Build.VERSION.SDK_INT < 29) requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        view.postDelayed({ view.player = TvService.player }, 500)
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls())
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
    }
}

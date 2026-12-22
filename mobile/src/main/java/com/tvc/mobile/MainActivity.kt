package com.tvc.mobile
import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private lateinit var info: TextView
    private var ip = ""
    private var tick: Runnable? = null
    private lateinit var tvs: LinearLayout
    private var discovery: NsdManager.DiscoveryListener? = null
    private val nsd by lazy { getSystemService(NSD_SERVICE) as NsdManager }

    private fun round(color: Long) = GradientDrawable().apply { setColor(color.toInt()); cornerRadius = 32f }

    private fun card(parent: LinearLayout, title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = round(0xFF171E33); setPadding(40, 32, 40, 32)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 })
        addView(TextView(context).apply { text = title; textSize = 18f; setTextColor(-1) })
    }

    private fun button(parent: LinearLayout, t: String, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(-1); background = round(0xFF3D5AFE); setOnClickListener { f() }
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 20 })
    }

    private fun field(parent: LinearLayout, h: String, v: String) = EditText(this).apply {
        hint = h; setText(v); setSingleLine(); setTextColor(-1); setHintTextColor(0xFF9AA4C0.toInt()); parent.addView(this)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 100, 40, 60) }
        box.addView(TextView(this).apply { text = "TV Controller"; textSize = 30f; setTextColor(-1) })
        val connect = card(box, "Connect")
        tvs = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; connect.addView(this) }
        info = TextView(this).apply { text = "Searching for your TV…"; setTextColor(-1); connect.addView(this) }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { connect.addView(this) }
        tick = object : Runnable {
            override fun run() {
                if (SendService.status.isNotEmpty()) info.text = SendService.status
                bar.visibility = if (SendService.percent < 0) 8 else 0
                bar.progress = SendService.percent
                bar.postDelayed(this, 300)
            }
        }.also { it.run() }
        val cast = card(box, "Play on TV")
        button(cast, "Stream a phone video") { pick("video/*", 1) }
        val url = field(cast, "Direct video URL", "")
        button(cast, "Play URL") { send(Intent().putExtra("url", url.text.toString().trim())) }
        val remote = card(box, "Remote")
        listOf("Play / Pause" to "toggle", "⏪ Rewind" to "back", "Forward ⏩" to "fwd", "Volume +" to "volup",
            "Volume −" to "voldown", "Mute" to "mute", "Exit player" to "stop")
            .forEach { (t, c) -> button(remote, t) { send(Intent().putExtra("cmd", c)) } }
        button(cast, "Stop phone streaming") { stopService(Intent(this, SendService::class.java)) }
        val tools = card(box, "Tools")
        button(tools, "Send file to TV Downloads") { pick("*/*", 2) }
        button(tools, "Install APK on TV") { pick("application/vnd.android.package-archive", 2) }
        button(tools, "Mirror screen") {
            runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                .onFailure { Toast.makeText(this, "Use Screen Cast in quick settings", Toast.LENGTH_LONG).show() }
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF0B1020.toInt()); addView(box) })
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onStart() {
        super.onStart()
        tvs.removeAllViews()
        val found = mutableMapOf<String, Button>()
        discovery = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) = runOnUiThread {
                if (s.serviceName !in found) found[s.serviceName] = button(tvs, s.serviceName) { resolve(s) }
                if (found.size == 1) resolve(s)
            }
            override fun onServiceLost(s: NsdServiceInfo) = runOnUiThread { found.remove(s.serviceName)?.let { tvs.removeView(it) } }
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        nsd.discoverServices("_tvc._tcp.", NsdManager.PROTOCOL_DNS_SD, discovery)
    }

    override fun onStop() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        super.onStop()
    }

    private fun resolve(s: NsdServiceInfo) = nsd.resolveService(s, object : NsdManager.ResolveListener {
        override fun onResolveFailed(i: NsdServiceInfo, e: Int) = runOnUiThread { Toast.makeText(this@MainActivity, "Tap the TV again", Toast.LENGTH_SHORT).show() }
        override fun onServiceResolved(i: NsdServiceInfo) = runOnUiThread { ip = i.host.hostAddress ?: ""; send(Intent()) }
    })

    private fun pick(type: String, code: Int) =
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE), code)

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (res == RESULT_OK) send(Intent().setData(uri).putExtra("stream", req == 1).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun send(i: Intent) {
        if (ip.isEmpty()) { Toast.makeText(this, "No TV found yet", Toast.LENGTH_SHORT).show(); return }
        i.setClass(this, SendService::class.java).putExtra("ip", ip)
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }
}

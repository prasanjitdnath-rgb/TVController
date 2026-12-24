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

    private var shared: String? = null
    private lateinit var url: EditText
    private val white = -1
    private val muted = 0xFF9AA4C0.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(vararg colors: Long) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        if (colors.size == 1) setColor(colors[0].toInt()) else {
            this.colors = IntArray(colors.size) { colors[it].toInt() }; orientation = GradientDrawable.Orientation.LEFT_RIGHT
        }
    }

    private fun text(parent: LinearLayout, t: String, size: Float, color: Int) =
        TextView(this).apply { text = t; textSize = size; setTextColor(color); parent.addView(this) }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card(parent: LinearLayout, title: String) = column().apply {
        background = round(0xFF161C30); setPadding(dp(16), dp(14), dp(16), dp(16))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        text(this, title.uppercase(), 12f, muted).letterSpacing = 0.12f
    }

    private fun button(parent: LinearLayout, t: String, primary: Boolean = false, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(white); textSize = 15f; stateListAnimator = null
        background = if (primary) round(0xFF6A3DF0, 0xFF3D6BFF) else round(0xFF252D48)
        setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); f() }
        val inRow = parent.orientation == LinearLayout.HORIZONTAL
        parent.addView(this, LinearLayout.LayoutParams(if (inRow) 0 else -1, dp(54), if (inRow) 1f else 0f).apply { topMargin = dp(10); marginStart = dp(4); marginEnd = dp(4) })
    }

    private fun row(parent: LinearLayout) = LinearLayout(this).apply { parent.addView(this) }

    private fun remote(parent: LinearLayout, label: String, cmd: String, primary: Boolean = false) =
        button(parent, label, primary) { send(Intent().putExtra("cmd", cmd)) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = column().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
        text(box, "TV Controller", 28f, white).typeface = android.graphics.Typeface.DEFAULT_BOLD
        text(box, "Stream, share and control your TV", 14f, muted)
        val connect = card(box, "Your TV")
        tvs = column().also { connect.addView(it) }
        info = text(connect, "Searching for your TV…", 14f, muted)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { connect.addView(this) }
        tick = object : Runnable {
            override fun run() {
                if (SendService.status.isNotEmpty()) info.text = SendService.status
                bar.visibility = if (SendService.percent < 0) 8 else 0
                bar.progress = SendService.percent
                bar.postDelayed(this, 300)
            }
        }.also { it.run() }

        val link = card(box, "Play a link")
        url = EditText(this).apply {
            hint = "Paste a video or page link"; setSingleLine(); setTextColor(white); setHintTextColor(muted)
            background = round(0xFF0B1020); setPadding(dp(14), dp(14), dp(14), dp(14))
            link.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        val actions = row(link)
        button(actions, "Paste") {
            val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
            url.setText(clip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty())
        }
        button(actions, "▶  Play on TV", true) { playLink(url.text.toString()) }

        val media = card(box, "Phone to TV")
        val one = row(media)
        button(one, "🎬  Stream video", true) { pick("video/*", 1) }
        button(one, "📁  Send file") { pick("*/*", 2) }
        val two = row(media)
        button(two, "📦  Install APK") { pick("application/vnd.android.package-archive", 2) }
        button(two, "🪞  Mirror") {
            runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                .onFailure { Toast.makeText(this, "Use Screen Cast in quick settings", Toast.LENGTH_LONG).show() }
        }
        button(media, "Stop phone streaming") { stopService(Intent(this, SendService::class.java)) }

        val pad = card(box, "Remote")
        val play = row(pad)
        remote(play, "⏪", "back"); remote(play, "⏯", "toggle", true); remote(play, "⏩", "fwd")
        val volume = row(pad)
        remote(volume, "Vol −", "voldown"); remote(volume, "Mute", "mute"); remote(volume, "Vol +", "volup")
        remote(pad, "Exit player", "stop")

        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF0B1020.toInt()); fitsSystemWindows = true; addView(box) })
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        readShare(intent)
    }

    // Links shared from YouTube, Facebook, a browser and so on
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); readShare(i) }

    private fun readShare(i: Intent) {
        if (i.action != Intent.ACTION_SEND) return
        val link = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        url.setText(link)
        if (ip.isEmpty()) shared = link else playLink(link)
    }

    private fun playLink(value: String) {
        val link = Regex("https?://\\S+").find(value)?.value
        if (link == null) Toast.makeText(this, "Paste a link first", Toast.LENGTH_SHORT).show()
        else send(Intent().putExtra("url", link))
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
        override fun onServiceResolved(i: NsdServiceInfo) = runOnUiThread { ip = i.host.hostAddress ?: ""; val link = shared; shared = null; if (link != null) playLink(link) else send(Intent()) }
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

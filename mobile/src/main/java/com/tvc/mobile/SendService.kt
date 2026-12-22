package com.tvc.mobile
import android.app.*
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import java.io.FileInputStream
import java.util.UUID
import kotlin.concurrent.thread
import android.os.*
import android.provider.OpenableColumns
import android.widget.Toast
import java.net.*
import java.util.concurrent.Executors

class SendService : Service() {
    companion object { @Volatile var status = ""; @Volatile var percent = -1 }
    private val active = java.util.concurrent.atomic.AtomicInteger()
    private val queue = Executors.newCachedThreadPool()
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("s", "Transfers", NotificationManager.IMPORTANCE_LOW))
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "s") else Notification.Builder(this)
        startForeground(1, builder.setContentTitle("TV Controller is active").setSmallIcon(android.R.drawable.stat_sys_upload).build())
        active.incrementAndGet()
        queue.execute {
            status = runCatching { send(i!!) }.getOrElse { "Failed: ${it.message}" }
            percent = -1
            if (active.decrementAndGet() == 0 && server == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private var server: ServerSocket? = null
    private var lock: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        lock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvc:send")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tvc:wifi").apply { acquire() }
    }

    override fun onDestroy() { server?.close(); lock?.release(); wifi?.release(); queue.shutdown(); super.onDestroy() }

    // Serves one picked video to the TV, with Range support so seeking works
    private fun stream(uri: Uri, tv: String): String {
        val host = Socket().use { it.connect(InetSocketAddress(tv, 8765), 5000); it.localAddress.hostAddress }
        server?.close()
        val s = ServerSocket(0); server = s
        val token = UUID.randomUUID().toString()
        thread { while (!s.isClosed) runCatching { val c = s.accept(); thread { runCatching { c.use { serve(it, uri, token) } } } } }
        return "http://$host:${s.localPort}/$token"
    }

    private fun serve(c: Socket, uri: Uri, token: String) {
        val reader = c.getInputStream().bufferedReader()
        if (reader.readLine()?.contains(token) != true) return
        var range: String? = null
        while (true) {
            val h = reader.readLine()
            if (h.isNullOrEmpty()) break
            if (h.startsWith("Range:", true)) range = h.substringAfter("bytes=")
        }
        contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
            val size = fd.statSize
            val from = range?.substringBefore("-")?.toLongOrNull() ?: 0L
            val to = range?.substringAfter("-")?.toLongOrNull() ?: (size - 1)
            val status = if (range == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $from-$to/$size"
            val out = c.getOutputStream()
            out.write("HTTP/1.1 $status\r\nAccept-Ranges: bytes\r\nContent-Length: ${to - from + 1}\r\nConnection: close\r\n\r\n".toByteArray())
            val input = FileInputStream(fd.fileDescriptor)
            input.channel.position(from)
            val buf = ByteArray(65536)
            var left = to - from + 1
            while (left > 0) {
                val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (n < 0) break
                out.write(buf, 0, n); left -= n
            }
        }
    }

    private fun send(i: Intent): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val host = i.getStringExtra("ip")!!
        val prefs = getSharedPreferences("m", MODE_PRIVATE)
        val id = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).commit() }
        fun open(path: String) = (URL("http://$host:8765/$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000; requestMethod = "POST"
            setRequestProperty("X-Id", id); setRequestProperty("X-Name", enc(Build.MODEL))
        }
        var tries = 0
        while (true) {
            val code = open("hello").responseCode
            if (code == 200) break
            if (code == 401) return "The TV denied this phone"
            if (++tries > 20) return "Not approved. Tap the TV name to retry."
            status = "Press Allow on the TV"
            Thread.sleep(1500)
        }
        var name = "file"; var size = -1L
        i.data?.let { u -> contentResolver.query(u, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                size = it.getLong(it.getColumnIndexOrThrow(OpenableColumns.SIZE))
            }
        } }
        val streaming = i.getBooleanExtra("stream", false)
        val path = when {
            streaming -> "play?u=${enc(stream(i.data!!, host))}"
            i.data != null -> "file?n=${enc(name)}"
            i.hasExtra("url") -> "play?u=${enc(i.getStringExtra("url")!!)}"
            i.hasExtra("cmd") -> "cmd?c=${i.getStringExtra("cmd")}"
            else -> return "Connected to TV"
        }
        val c = open(path)
        val upload = i.data != null && !streaming
        if (upload) {
            require(size > 0) { "Unknown file size" }
            c.doOutput = true; c.setFixedLengthStreamingMode(size)
            c.outputStream.use { out -> contentResolver.openInputStream(i.data!!)!!.use { input ->
                val buf = ByteArray(65536); var sent = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); sent += n
                    percent = (sent * 100 / size).toInt(); status = "Sending $name  $percent%"
                }
            } }
        }
        if (c.responseCode != 200) return "TV error ${c.responseCode}"
        return if (upload) "Sent: $name" else if (streaming) "Streaming to TV" else "Done"
    }
}

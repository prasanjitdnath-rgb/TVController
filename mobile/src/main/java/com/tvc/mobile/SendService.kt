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
    private val queue = Executors.newSingleThreadExecutor()
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("s", "Transfers", NotificationManager.IMPORTANCE_LOW))
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "s") else Notification.Builder(this)
        startForeground(1, builder.setContentTitle("TV Controller is active").setSmallIcon(android.R.drawable.stat_sys_upload).build())
        queue.execute {
            val msg = runCatching { send(i!!) }.getOrElse { "Failed: ${it.message}" }
            Handler(Looper.getMainLooper()).post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            if (server == null) stopSelf(id)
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

    private fun send(source: Intent): String {
        var i = source
        if (i.getBooleanExtra("stream", false)) i = Intent().putExtra("url", stream(i.data!!, i.getStringExtra("ip")!!))
            .putExtra("ip", i.getStringExtra("ip")).putExtra("pin", i.getStringExtra("pin"))
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        var name = "file"; var size = -1L
        i.data?.let { u -> contentResolver.query(u, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                size = it.getLong(it.getColumnIndexOrThrow(OpenableColumns.SIZE))
            }
        } }
        val path = when {
            i.data != null -> "file?n=${enc(name)}"
            i.hasExtra("url") -> "play?u=${enc(i.getStringExtra("url")!!)}"
            else -> "toggle"
        }
        val c = URL("http://${i.getStringExtra("ip")}:8765/$path").openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.requestMethod = "POST"
        c.setRequestProperty("X-Pin", i.getStringExtra("pin"))
        i.data?.let { u ->
            require(size > 0) { "Unknown file size" }
            c.doOutput = true; c.setFixedLengthStreamingMode(size)
            c.outputStream.use { out -> contentResolver.openInputStream(u)!!.use { it.copyTo(out, 65536) } }
        }
        return when (c.responseCode) { 200 -> "Done"; 403 -> "Wrong PIN"; else -> "TV error ${c.responseCode}" }
    }
}

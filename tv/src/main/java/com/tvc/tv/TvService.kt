package com.tvc.tv
import android.content.Intent
import android.net.Uri
import android.content.ContentValues
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.*
import java.net.*
import kotlin.concurrent.thread

class TvService : MediaSessionService() {
    companion object { var player: ExoPlayer? = null }
    private var session: MediaSession? = null
    private var server: ServerSocket? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        val p = ExoPlayer.Builder(this).setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(AudioAttributes.DEFAULT, true).build()
        player = p
        session = MediaSession.Builder(this, p).build().also { addSession(it) }
        val info = NsdServiceInfo().apply { serviceName = "TV " + Build.MODEL; serviceType = "_tvc._tcp."; port = 8765 }
        (getSystemService(NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD, nsdListener)
        thread {
            try {
                val s = ServerSocket(8765); server = s
                while (!s.isClosed) s.accept().use { runCatching { handle(it) } }
            } catch (e: IOException) { }
        }
    }

    private fun InputStream.line(): String {
        val sb = StringBuilder()
        while (sb.length < 8192) { val c = read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) sb.append(c.toChar()) }
        return sb.toString()
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 15000
        val input = BufferedInputStream(sock.getInputStream())
        val target = input.line().split(" ").getOrNull(1) ?: return
        val headers = generateSequence { input.line().ifEmpty { null } }
            .associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
        fun reply(code: String) = sock.getOutputStream().write("HTTP/1.1 $code\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        if (headers["x-pin"] != getSharedPreferences("tv", MODE_PRIVATE).getString("pin", null)) {
            Thread.sleep(1000); reply("403 Forbidden"); return
        }
        val value = URLDecoder.decode(target.substringAfter("=", ""), "UTF-8")
        when (target.substringBefore("?")) {
            "/play" -> play(Uri.parse(value))
            "/toggle" -> main.post { player?.let { if (it.isPlaying) it.pause() else it.play() } }
            "/file" -> save(input, File(value).name, headers["content-length"]!!.toLong())
        }
        reply("200 OK")
    }

    private fun play(uri: Uri) = main.post { player?.run { setMediaItem(MediaItem.fromUri(uri)); prepare(); play() } }

    private fun save(input: InputStream, name: String, size: Long) {
        val ext = name.substringAfterLast('.', "").lowercase()
        val apk = "application/vnd.android.package-archive"
        val mime = if (ext == "apk") apk else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        fun copy(out: OutputStream) {
            var left = size
            val buf = ByteArray(65536)
            while (left > 0) {
                val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (n < 0) throw IOException("Incomplete")
                out.write(buf, 0, n); left -= n
            }
        }
        val uri: Uri
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime); put(MediaStore.Downloads.IS_PENDING, 1)
            }
            uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            try { contentResolver.openOutputStream(uri)!!.use { copy(it) } }
            catch (e: Exception) { contentResolver.delete(uri, null, null); throw e }
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } else {
            val file = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
            file.parentFile?.mkdirs()
            file.outputStream().use { copy(it) }
            uri = FileProvider.getUriForFile(this, "com.tvc.tv.files", file)
        }
        if (ext == "apk") startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, apk)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private val nsdListener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(s: NsdServiceInfo) {}
        override fun onServiceUnregistered(s: NsdServiceInfo) {}
        override fun onRegistrationFailed(s: NsdServiceInfo, e: Int) {}
        override fun onUnregistrationFailed(s: NsdServiceInfo, e: Int) {}
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onDestroy() { runCatching { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(nsdListener) }; server?.close(); session?.release(); player?.release(); player = null; super.onDestroy() }
}

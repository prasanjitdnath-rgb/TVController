package com.tvc.tv
import android.content.Intent
import android.net.Uri
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import android.media.AudioManager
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
    companion object {
        var player: ExoPlayer? = null
        var instance: TvService? = null
        @Volatile var status = "Ready. Open TV Controller on your phone."
        @Volatile var percent = -1
        @Volatile var pending: Pair<String, String>? = null
        val denied = mutableSetOf<String>()
    }
    private var session: MediaSession? = null
    private var server: ServerSocket? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        val p = ExoPlayer.Builder(this).setSeekBackIncrementMs(5000).setSeekForwardIncrementMs(5000).setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(AudioAttributes.DEFAULT, true).build()
        player = p
        instance = this
        session = MediaSession.Builder(this, p).build().also { addSession(it) }
        val info = NsdServiceInfo().apply { serviceName = "TV " + Build.MODEL; serviceType = "_tvc._tcp."; port = 8765 }
        (getSystemService(NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD, nsdListener)
        thread {
            try {
                val s = ServerSocket(8765); server = s
                while (!s.isClosed) {
                    val c = s.accept()
                    thread { c.use { runCatching { handle(it) }.onFailure { status = "Transfer failed"; percent = -1 } } }
                }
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
        val id = headers["x-id"] ?: return
        if (id in denied) { reply("401 Unauthorized"); return }
        if (id !in getSharedPreferences("tv", MODE_PRIVATE).getStringSet("ok", emptySet())!!) {
            if (pending == null) pending = id to URLDecoder.decode(headers["x-name"] ?: "Phone", "UTF-8")
            reply("403 Forbidden"); return
        }
        val value = URLDecoder.decode(target.substringAfter("=", ""), "UTF-8")
        when (target.substringBefore("?")) {
            "/play" -> play(Uri.parse(value))
            "/web" -> main.post { open(value) }
            "/cmd" -> main.post { command(value) }
            "/file" -> save(input, File(value).name, headers["content-length"]!!.toLong())
        }
        reply("200 OK")
    }

    private fun command(c: String) {
        if (c in listOf("toggle", "back", "fwd", "stop")) WebActivity.current?.let { it.command(c); return }
        val p = player ?: return
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        fun volume(d: Int) = audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, d, AudioManager.FLAG_SHOW_UI)
        when (c) {
            "toggle" -> if (p.isPlaying) p.pause() else p.play()
            "back" -> p.seekBack()
            "fwd" -> p.seekForward()
            "volup" -> volume(AudioManager.ADJUST_RAISE)
            "voldown" -> volume(AudioManager.ADJUST_LOWER)
            "mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            "stop" -> { p.stop(); p.clearMediaItems() }
        }
    }

    private fun open(link: String) {
        val uri = Uri.parse(link)
        if (uri.scheme !in listOf("http", "https")) return
        val path = uri.path.orEmpty().lowercase()
        WebActivity.current?.finish()
        if (listOf(".mp4", ".mkv", ".webm", ".m3u8", ".mpd", ".mp3", ".m4a", ".mov").any { path.endsWith(it) }) { play(uri); return }
        player?.run { stop(); clearMediaItems() }
        startActivity(Intent(this, WebActivity::class.java).putExtra("url", link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun playStream(uri: Uri, headers: Map<String, String>) {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers)
        player?.run { setMediaSource(DefaultMediaSourceFactory(this@TvService).setDataSourceFactory(http).createMediaSource(MediaItem.fromUri(uri))); prepare(); play() }
        startActivity(Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun play(uri: Uri) = main.post {
        WebActivity.current?.finish()
        player?.run { setMediaItem(MediaItem.fromUri(uri)); prepare(); play() }
        startActivity(Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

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
                percent = ((size - left) * 100 / maxOf(size, 1)).toInt()
                status = "Receiving $name  $percent%"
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
        status = "Saved to Download: $name"; percent = -1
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
    override fun onDestroy() { runCatching { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(nsdListener) }; server?.close(); session?.release(); player?.release(); player = null; instance = null; super.onDestroy() }
}

package com.mohammad.pcultimate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class SendProgress(val name: String, val index: Int, val count: Int, val sent: Long, val total: Long, val perSecond: Long, val waiting: Boolean = false) {
    val fraction get() = if (total > 0) (sent.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** How the last sending ended. [error] is empty when everything arrived. */
data class SendResult(val names: List<String>, val clipboard: Boolean, val pasted: Boolean, val error: String = "", val skipped: Int = 0)

/** What the home screen shows. Changed on the main thread. */
object SendState {
    var progress by mutableStateOf<SendProgress?>(null)
    var result by mutableStateOf<SendResult?>(null)
}

fun sizeText(b: Long): String = when {
    b >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.2f GB", b / 1e9)
    b >= 1_000_000 -> String.format(java.util.Locale.US, "%.1f MB", b / 1e6)
    else -> "${maxOf(b / 1000, if (b > 0) 1 else 0)} KB"
}

/**
 * Sends files to the PC's Downloads folder over a connection of their own, so the touchpad stays quick.
 * At home it goes straight over the network, from anywhere else through the same way as the remote control.
 * A dropped connection continues from where it stopped (see pc/transfer.py for the messages).
 */
class SendService : Service() {
    private class Job(val startId: Int, val uris: List<Uri>, val ids: List<String>, val paste: Boolean)
    private class Item(val uri: Uri, val id: String, val name: String, val size: Long)
    private class Fatal(message: String) : Exception(message)
    private class Cancelled : Exception()

    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(10, TimeUnit.SECONDS).build()
    private val jobs = LinkedBlockingQueue<Job>()
    private var worker: Thread? = null
    @Volatile private var cancelled = false
    @Volatile private var pipe: Pipe? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelled = true
            pipe?.wake()
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, working("Sending to your PC", null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val clip = intent?.clipData
        val ids = intent?.getStringArrayListExtra("ids")
        if (clip == null || ids == null) { stopSelf(startId); return START_NOT_STICKY }
        val again = flags and START_FLAG_REDELIVERY != 0
        val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        jobs.add(Job(startId, uris, ids, intent.getBooleanExtra("paste", false) && !again))
        if (worker == null) worker = Thread(::work, "send-files").apply { start() }
        // if Android kills the app half way, it starts again with the same files and carries on
        return START_REDELIVER_INTENT
    }

    private fun work() {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pcu:send")
        lock.acquire(6 * 3600_000L)
        try {
            while (!cancelled) {
                val job = jobs.poll(1, TimeUnit.SECONDS) ?: continue
                val result = try { run(job) } catch (e: Cancelled) { null }
                    catch (e: Exception) { SendResult(emptyList(), false, false, (e as? Fatal)?.message ?: "Couldn't send the files") }
                main.post {
                    SendState.progress = null
                    if (result != null) { SendState.result = result; announce(result) }
                    stopSelf(job.startId) // the last one ends the service
                }
            }
        } catch (_: InterruptedException) {
        } finally {
            pipe?.close(); pipe = null
            lock.release()
            if (cancelled) main.post { SendState.progress = null; stopSelf() }
        }
    }

    override fun onDestroy() {
        cancelled = true
        worker?.interrupt()
        SendState.progress = null
        super.onDestroy()
    }

    // ------------------------------------------------------------ one sending

    private fun run(job: Job): SendResult {
        val begun = SystemClock.elapsedRealtime()
        val items = job.uris.zip(job.ids).map { (u, id) -> describe(u, id) }
        val meter = Meter(items)
        val arrived = ArrayList<String>()
        var skipped = 0
        var next = 0
        var lastProgress = begun
        while (true) {
            if (cancelled) throw Cancelled()
            try {
                val p = pipe?.takeIf { it.open } ?: open().also { pipe = it }
                while (next < items.size) {
                    if (sendOne(p, items[next], next, meter) { lastProgress = SystemClock.elapsedRealtime() }) arrived.add(items[next].id)
                    else skipped++
                    next++
                }
                if (arrived.isEmpty()) throw Fatal(if (items.size == 1) "This file can't be read" else "These files can't be read")
                // after a long wait the person has moved on: the files stay on the clipboard, nothing is typed for them
                val paste = job.paste && SystemClock.elapsedRealtime() - begun < PASTE_WITHIN_MS
                p.send(JSONObject().put("t", "batch_end").put("ids", JSONArray(arrived)).put("paste", paste))
                val r = p.await("batch_done", 60)
                val names = r.optJSONArray("names") ?: JSONArray()
                return SendResult((0 until names.length()).map { names.getString(it) }, r.optBoolean("clipboard"), r.optBoolean("pasted"), skipped = skipped)
            } catch (e: Lost) {
                pipe?.close(); pipe = null
                if (cancelled) throw Cancelled()
                if (SystemClock.elapsedRealtime() - lastProgress > GIVE_UP_MS) throw Fatal("Your PC couldn't be reached")
                meter.waiting()
                for (i in 1..30) { if (cancelled) throw Cancelled(); Thread.sleep(100) }
            }
        }
    }

    /** false when the phone can't read this file. */
    private fun sendOne(p: Pipe, item: Item, index: Int, meter: Meter, onProgress: () -> Unit): Boolean {
        val input: InputStream = try { contentResolver.openInputStream(item.uri) } catch (e: Exception) { null } ?: return false
        input.use {
            p.send(JSONObject().put("t", "file_start").put("id", item.id).put("name", item.name).put("size", item.size))
            val first = p.await(setOf("file_ok", "file_done"), 30)
            if (first.optString("t") == "file_done") return true // it had arrived just before the connection dropped
            var pos = first.optLong("have")
            var acked = pos
            fun acks(m: JSONObject) { acked = maxOf(acked, m.optLong("got")); onProgress(); meter.at(index, acked) }
            val buf = ByteArray(p.chunk)
            try {
                var skip = pos
                while (skip > 0) {
                    val n = input.read(buf, 0, minOf(skip, buf.size.toLong()).toInt())
                    if (n < 0) break
                    skip -= n
                }
                meter.at(index, pos)
                while (true) {
                    if (cancelled) { p.trySend(JSONObject().put("t", "file_cancel")); throw Cancelled() }
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    while (true) acks(p.poll() ?: break)
                    while (pos - acked >= p.window) acks(p.await("file_ack", 30))
                    p.send(buf, n)
                    pos += n
                }
            } catch (e: Lost) { throw e } catch (e: IOException) {
                p.trySend(JSONObject().put("t", "file_cancel"))
                return false
            }
            p.send(JSONObject().put("t", "file_end").put("id", item.id).put("size", pos))
            while (true) {
                val m = p.await(setOf("file_ack", "file_done"), 60)
                if (m.optString("t") == "file_done") break
                acks(m)
            }
            meter.at(index, pos)
            onProgress()
            return true
        }
    }

    private fun describe(u: Uri, id: String): Item {
        var name = ""
        var size = -1L
        try {
            contentResolver.query(u, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
        } catch (_: Exception) {}
        if (size <= 0) size = try { contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } ?: -1L } catch (_: Exception) { -1L }
        if (name.isBlank()) name = u.lastPathSegment?.substringAfterLast('/')?.takeIf { '.' in it } ?: "From phone"
        if ('.' !in name) {
            val mime = try { contentResolver.getType(u) } catch (_: Exception) { null }
            MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { name += ".$it" }
        }
        return Item(u, id, name, size)
    }

    /** Turns "this many bytes of file n" into progress, a few times a second. */
    private inner class Meter(val items: List<Item>) {
        private val total = if (items.any { it.size < 0 }) -1L else items.sumOf { it.size }
        private var shown = 0L
        private var mark = 0L
        private var markAt = 0L
        private var speed = 0L

        fun at(index: Int, got: Long) {
            val now = SystemClock.elapsedRealtime()
            val sent = items.take(index).sumOf { maxOf(it.size, 0) } + got
            if (markAt == 0L || sent < mark) { mark = sent; markAt = now }
            if (now - markAt >= 700) {
                val v = (sent - mark) * 1000 / (now - markAt)
                speed = if (speed == 0L) v else (speed * 2 + v) / 3
                mark = sent; markAt = now
            }
            if (now - shown < 300) return
            shown = now
            show(SendProgress(items[index].name, index + 1, items.size, sent, total, speed))
        }

        fun waiting() {
            markAt = 0; speed = 0
            show(SendProgress(items.firstOrNull()?.name ?: "", 1, items.size, 0, total, 0, waiting = true))
        }

        private fun show(p: SendProgress) = main.post {
            if (cancelled) return@post
            SendState.progress = p
            val title = if (p.waiting) "Waiting for your PC" else if (p.count > 1) "Sending ${p.index} of ${p.count}" else "Sending ${p.name}"
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, working(title, p))
        }
    }

    // ------------------------------------------------------------ connection

    private class Lost(why: String) : IOException(why)

    /** Sends and receives on whichever connection it is; used by the worker thread only, except [wake] and callbacks. */
    private abstract inner class Pipe(val chunk: Int, val window: Long) {
        private val inbox = LinkedBlockingQueue<JSONObject>()
        @Volatile var open = true
        @Volatile private var fatal = ""

        fun received(text: String) { try { inbox.add(JSONObject(text)) } catch (_: Exception) {} }
        fun lost(fatalReason: String = "") { if (fatalReason.isNotEmpty()) fatal = fatalReason; open = false; wake() }
        fun wake() { inbox.add(JSONObject()) }

        protected abstract fun put(s: String): Boolean
        protected abstract fun put(b: ByteArray, n: Int): Boolean
        abstract fun shut()

        fun send(o: JSONObject) { if (!open || !put(o.toString())) throw Lost("send") }
        fun send(b: ByteArray, n: Int) { if (!open || !put(b, n)) throw Lost("send") }
        fun trySend(o: JSONObject) { try { put(o.toString()) } catch (_: Exception) {} }
        fun close() { open = false; shut() }

        private fun check(m: JSONObject): JSONObject {
            when (m.optString("t")) {
                "file_error" -> when (m.optString("reason")) {
                    "disk_full" -> throw Fatal("There isn't enough room on your PC")
                    "incomplete" -> throw Lost("incomplete")
                    else -> throw Fatal("Your PC couldn't save the file")
                }
                "auth_fail" -> throw Fatal("Your PC didn't accept this phone")
                "hello" -> throw Fatal("Update the PC app to send files")
                "pair_wait" -> toast("Approve this phone on your PC")
            }
            return m
        }

        /** An acknowledgement that is already here, or null. */
        fun poll(): JSONObject? {
            val m = inbox.poll() ?: return null
            if (m.length() == 0) { if (!open) throw Lost("closed"); return poll() }
            return check(m)
        }

        fun await(type: String, seconds: Long) = await(setOf(type), seconds)
        fun await(types: Set<String>, seconds: Long): JSONObject {
            val until = SystemClock.elapsedRealtime() + seconds * 1000
            while (true) {
                if (cancelled) { trySend(JSONObject().put("t", "file_cancel")); throw Cancelled() }
                if (!open && inbox.isEmpty()) { if (fatal.isNotEmpty()) throw Fatal(fatal); throw Lost("closed") }
                val left = until - SystemClock.elapsedRealtime()
                if (left <= 0) throw Lost("timeout")
                val m = check(inbox.poll(left, TimeUnit.MILLISECONDS) ?: throw Lost("timeout"))
                if (m.optString("t") in types) return m
            }
        }
    }

    private inner class HomePipe : Pipe(256 * 1024, 8L * 1024 * 1024) {
        private val c = this@SendService
        private val ws = http.newWebSocket(Request.Builder().url("ws://${Prefs.host(c)}:${Prefs.port(c)}").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val auth = JSONObject().put("t", "auth").put("token", Prefs.token(c)).put("device", Prefs.deviceName(c)).put("mode", "files")
                Prefs.pin(c).takeIf { it.isNotBlank() }?.let { auth.put("pin", it) }
                webSocket.send(auth.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) = received(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); lost() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost()
        })
        override fun put(s: String) = ws.send(s)
        override fun put(b: ByteArray, n: Int) = ws.send(b.toByteString(0, n))
        override fun shut() { if (!ws.close(1000, null)) ws.cancel() }
    }

    private inner class RemotePipe : Pipe(16 * 1024, 2L * 1024 * 1024) {
        private val link = RemoteLink(this@SendService, Prefs.relay(this@SendService), Prefs.roomId(this@SendService),
            onOpen = {}, onText = { received(it) },
            onClosed = { why, fatal -> lost(if (fatal) why else "") }, files = true)
        init { link.start() }
        override fun put(s: String) = link.sendCtl(s)
        override fun put(b: ByteArray, n: Int) = link.sendBytes(b, n)
        override fun shut() = link.close()
    }

    private fun open(): Pipe {
        val remote = Prefs.relay(this).isNotBlank() && Prefs.roomId(this).isNotBlank()
        val home = Prefs.host(this).isNotBlank() && !(PcClient.viaRemote && remote)
        if (home) {
            val p = HomePipe()
            pipe = p
            try { p.await("files_ready", if (remote) 8 else 70); return p }
            catch (e: Lost) { p.close(); if (!remote) throw e }
        }
        if (!remote) throw Lost("nowhere")
        val p = RemotePipe()
        pipe = p
        p.await("files_ready", 40)
        return p
    }

    // ------------------------------------------------------------ notifications

    private fun toast(text: String) { main.post { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() } }

    private fun openApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun working(title: String, p: SendProgress?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Sending files", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, SendService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_send).setContentTitle(title).setContentIntent(openApp())
            .setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(1000, ((p?.fraction ?: 0f) * 1000).toInt(), p == null || p.total <= 0 || p.waiting)
            .addAction(Notification.Action.Builder(null, "Cancel", stop).build())
        if (p != null && !p.waiting) b.setContentText(progressText(p))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    private fun announce(r: SendResult) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(DONE_CHANNEL, "Files sent", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { setSound(null, null); enableVibration(false) })
        val b = Notification.Builder(this, DONE_CHANNEL).setSmallIcon(R.drawable.ic_send).setContentIntent(openApp()).setAutoCancel(true)
            .setContentTitle(resultTitle(r)).setContentText(resultText(r)).setTimeoutAfter(10 * 60_000L)
        if (r.error.isEmpty() && r.clipboard && !r.pasted) {
            val paste = PendingIntent.getForegroundService(this, 21, PcService.intent(this, PcService.ACTION_PASTE), PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, "Paste on PC now", paste).build())
        }
        nm.notify(NOTIFICATION_ID + 1, b.build())
    }

    companion object {
        private const val CHANNEL = "send"
        private const val DONE_CHANNEL = "sent"
        private const val NOTIFICATION_ID = 8
        private const val ACTION_STOP = "stop"
        private const val PASTE_WITHIN_MS = 60_000L
        private const val GIVE_UP_MS = 10 * 60_000L

        fun progressText(p: SendProgress): String {
            val amount = if (p.total > 0) "${sizeText(p.sent)} of ${sizeText(p.total)}" else sizeText(p.sent)
            return if (p.perSecond > 0) "$amount, ${sizeText(p.perSecond)}/s" else amount
        }

        fun resultTitle(r: SendResult) = when {
            r.error.isNotEmpty() -> "Not sent"
            r.names.size == 1 -> "Sent ${r.names[0]}"
            else -> "Sent ${r.names.size} files"
        }

        fun resultText(r: SendResult): String {
            if (r.error.isNotEmpty()) return r.error
            val where = when {
                r.pasted -> "Pasted, and saved in Downloads"
                r.clipboard -> "In Downloads. Press Ctrl+V on your PC to paste"
                else -> "Saved in Downloads on your PC"
            }
            return if (r.skipped > 0) "$where. ${r.skipped} couldn't be read" else where
        }

        /** Call it while the app has access to the files (from an activity). */
        fun send(c: Context, uris: List<Uri>, paste: Boolean) {
            if (uris.isEmpty()) return
            if (Prefs.host(c).isBlank() && Prefs.roomId(c).isBlank()) {
                Toast.makeText(c, "Set up your PC first", Toast.LENGTH_LONG).show(); return
            }
            val clip = ClipData.newRawUri("files", uris[0])
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            val i = Intent(c, SendService::class.java).putExtra("paste", paste)
                .putStringArrayListExtra("ids", ArrayList(uris.map { UUID.randomUUID().toString().replace("-", "") }))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.clipData = clip
            SendState.result = null
            SendState.progress = SendProgress("", 1, uris.size, 0, 0, 0)
            try { c.startForegroundService(i) } catch (e: Exception) {
                SendState.progress = null
                Toast.makeText(c, "These files can't be read", Toast.LENGTH_LONG).show()
            }
        }

        fun cancel(c: Context) {
            c.startService(Intent(c, SendService::class.java).setAction(ACTION_STOP))
        }
    }
}

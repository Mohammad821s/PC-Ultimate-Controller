package com.mohammad.pcultimate

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Whether the phone's microphone is feeding the PC (read by the home screen). */
object MicState {
    var on by mutableStateOf(false)
}

/**
 * Android gives the microphone to one recording at a time: while a voice command listens, the feed to
 * the PC lets go of it, then carries on by itself. Main thread sets it.
 */
object PhoneMic {
    @Volatile var borrowed = false
        private set
    internal var onChange: (() -> Unit)? = null
    fun borrow() = set(true)
    fun giveBack() = set(false)
    private fun set(v: Boolean) { if (borrowed == v) return; borrowed = v; onChange?.invoke() }
}

/**
 * Sends the phone's microphone to the PC. At home: 20 ms chunks of 48 kHz mono PCM over their own WebSocket.
 * From any other network: Opus over WebRTC, introduced by the relay like the rest of the remote control.
 * A foreground service, so it keeps working while another app is on screen.
 */
class MicService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(5, TimeUnit.SECONDS)
        .build()
    // main thread only
    private var ws: WebSocket? = null
    private var link: RemoteLink? = null
    private var retries = 0
    private var started = false
    private val startedAt = System.currentTimeMillis()
    @Volatile private var recording: WebSocket? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        startForeground(NOTIFICATION_ID, notification(LIVE), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (started) return START_NOT_STICKY
        started = true
        MicState.on = true
        PhoneMic.onChange = { link?.setRecording(!PhoneMic.borrowed) }
        Widgets.refreshSoon(this)
        connect()
        return START_NOT_STICKY
    }

    private fun canGoRemote() = Prefs.relay(this).isNotBlank() && Prefs.roomId(this).isNotBlank()

    private fun connect() {
        if (!MicState.on) return
        if (Prefs.host(this).isBlank() || (PcClient.viaRemote && canGoRemote())) connectRemote() else connectHome()
    }

    private fun connectHome() {
        val req = Request.Builder().url("ws://${Prefs.host(this)}:${Prefs.port(this)}").build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val auth = JSONObject().put("t", "auth").put("token", Prefs.token(this@MicService))
                    .put("device", Prefs.deviceName(this@MicService)).put("mode", "mic")
                Prefs.pin(this@MicService).takeIf { it.isNotBlank() }?.let { auth.put("pin", it) }
                webSocket.send(auth.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                when (type(text)) {
                    "mic_ready" -> { connected(); record(webSocket) }
                    "mic_error" -> fail("Install VB-CABLE on your PC first (vb-audio.com/Cable)")
                    "auth_fail" -> fail("Your PC didn't accept this phone")
                    "pair_wait" -> say("Approve this phone on your PC")
                    "hello" -> fail(OLD_PC)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (recording === webSocket) recording = null
                main.post {
                    if (ws !== webSocket) return@post
                    // 1000: the PC ended it on purpose (another phone took over); anything else, it restarted
                    if (code == 1000) fail("The microphone was turned off on the PC")
                    else { ws = null; retry() }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (recording === webSocket) recording = null
                main.post {
                    if (ws !== webSocket || !MicState.on) return@post
                    ws = null
                    // not at home (or just left it): go through the internet
                    if (canGoRemote()) connectRemote() else retry()
                }
            }
        })
    }

    private fun connectRemote() {
        lateinit var l: RemoteLink
        l = RemoteLink(this, Prefs.relay(this), Prefs.roomId(this),
            onOpen = {},
            onText = { text ->
                when (type(text)) {
                    "mic_ready" -> { connected(); if (PhoneMic.borrowed) link?.setRecording(false) }
                    "hello" -> fail(OLD_PC)
                }
            },
            onClosed = closed@{ why, fatal ->
                if (link !== l) return@closed
                link = null
                if (fatal) fail(why) else retry()
            },
            mic = true)
        link = l
        l.start()
    }

    /** The network changed or dropped: keep trying until the user turns the mic off. */
    private fun retry() {
        if (!MicState.on) return
        retries++
        show("Mic on, reconnecting to your PC…")
        main.postDelayed({ if (ws == null && link == null) connect() }, minOf(2000L * retries, 15000L))
    }

    private fun connected() {
        main.post { retries = 0; show(LIVE) }
    }

    private fun show(title: String) {
        if (MicState.on) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(title))
    }

    private fun type(text: String) = try { JSONObject(text).optString("t") } catch (e: Exception) { "" }

    @SuppressLint("MissingPermission")
    private fun record(socket: WebSocket) {
        if (recording === socket) return
        recording = socket
        Thread({
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4)
                )
                rec.startRecording()
                val buf = ByteArray(CHUNK)
                val silence = ByteArray(CHUNK)
                var lent = false
                while (recording === socket) {
                    if (PhoneMic.borrowed) {
                        if (!lent) { rec.stop(); lent = true }
                        if (socket.queueSize() < CHUNK * 10) socket.send(silence.toByteString())
                        Thread.sleep(20)
                        continue
                    }
                    if (lent) { rec.startRecording(); lent = false }
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) { fail("Another app is using the microphone"); break }
                    // on a slow network, skip rather than let the delay grow
                    if (n > 0 && socket.queueSize() < CHUNK * 10) socket.send(buf.toByteString(0, n))
                }
            } catch (e: Exception) {
                fail("Couldn't open the microphone")
            } finally {
                rec?.release()
            }
        }, "phone-mic").start()
    }

    private fun say(text: String) {
        main.post { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() }
    }

    private fun fail(text: String) {
        main.post {
            if (MicState.on) {
                MicState.on = false
                Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        recording = null
        MicState.on = false
        PhoneMic.onChange = null
        Widgets.refreshSoon(this)
        main.removeCallbacksAndMessages(null)
        ws?.close(1000, null)
        ws = null
        link?.close()
        link = null
        super.onDestroy()
    }

    private fun notification(title: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("mic") // the old, easy to miss one
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Microphone", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setSound(null, null); enableVibration(false) }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, MicService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setWhen(startedAt)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
        // Android 12+ otherwise holds a service's notification back for 10 seconds
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    companion object {
        private const val RATE = 48000
        private const val CHUNK = 1920 // 20 ms
        private const val CHANNEL = "mic_on"
        private const val LIVE = "Your mic is live on the PC"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "stop"
        private const val OLD_PC = "Update the PC app to use the microphone"

        fun allowed(c: Context) =
            c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun toggle(c: Context) {
            val i = Intent(c, MicService::class.java)
            if (MicState.on) { c.stopService(i); return }
            if (Prefs.host(c).isBlank() && Prefs.roomId(c).isBlank())
                Toast.makeText(c, "Set up your PC first", Toast.LENGTH_LONG).show()
            else {
                if (!c.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
                    Toast.makeText(c, "Turn on notifications to see when the mic is on", Toast.LENGTH_LONG).show()
                c.startForegroundService(i)
            }
        }
    }
}

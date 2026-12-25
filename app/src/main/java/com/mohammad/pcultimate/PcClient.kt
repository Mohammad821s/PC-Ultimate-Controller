package com.mohammad.pcultimate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

data class MediaState(
    val title: String,
    val artist: String,
    val app: String,
    val playing: Boolean,
    val thumb: Bitmap?
)

data class Shortcut(
    val id: String,
    val name: String,
    val type: String,          // website | app | command
    val url: String = "",
    val browser: String = "",
    val profile: String = "",
    val appId: String = "",
    val appName: String = "",
    val command: String = "",
    /** how a website opens: "" in a tab, window, app (a window without tabs) or private */
    val opens: String = "",
    val iconB64: String? = null,
    val icon: Bitmap? = null
) {
    fun toJson(includeIcon: Boolean): JSONObject = JSONObject().apply {
        if (id.isNotEmpty()) put("id", id)
        put("name", name); put("type", type)
        put("url", url); put("browser", browser); put("profile", profile)
        put("app_id", appId); put("app_name", appName); put("command", command)
        if (opens.isNotEmpty()) put("opens", opens)
        if (includeIcon && iconB64 != null) put("icon", iconB64)
    }

    companion object {
        fun fromJson(j: JSONObject): Shortcut {
            val b64 = if (j.isNull("icon")) null else j.optString("icon").ifEmpty { null }
            return Shortcut(
                id = j.optString("id"), name = j.optString("name"), type = j.optString("type"),
                url = j.optString("url"), browser = j.optString("browser"), profile = j.optString("profile"),
                appId = j.optString("app_id"), appName = j.optString("app_name"), command = j.optString("command"), opens = j.optString("opens"),
                iconB64 = b64, icon = b64?.let { decodeBitmap(it) }
            )
        }
    }
}

data class AppEntry(val name: String, val id: String)
data class BrowserEntry(val name: String, val path: String, val profiles: List<String>, /** the account signed in to each profile, "" when none */ val accounts: List<String> = emptyList()) {
    fun account(profile: String) = accounts.getOrNull(profiles.indexOf(profile)).orEmpty()
}

fun decodeBitmap(b64: String): Bitmap? = try {
    val bytes = Base64.decode(b64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
} catch (e: Exception) { null }

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("pc", Context.MODE_PRIVATE)
    fun host(c: Context): String = p(c).getString("host", "") ?: ""
    /** the encrypted port; "port" was the one of older versions */
    fun port(c: Context): Int = p(c).getInt("tls_port", SECURE_PORT)
    /** the certificate of the PC this phone is paired with (SHA-256), or "" */
    fun fingerprint(c: Context): String = p(c).getString("tls_fp", "") ?: ""
    fun saveFingerprint(c: Context, v: String) { if (v != fingerprint(c)) p(c).edit().putString("tls_fp", v).apply() }
    const val SECURE_PORT = 8768
    /** the PC knows this phone's key: from outside home, offers are signed instead of carrying the token */
    fun signs(c: Context): Boolean = p(c).getBoolean("signs", false)
    fun saveSigns(c: Context, v: Boolean) { if (v != signs(c)) p(c).edit().putBoolean("signs", v).apply() }
    fun sens(c: Context): Float = p(c).getFloat("sens", 2.0f)
    fun save(c: Context, host: String, port: Int) {
        p(c).edit().putString("host", host).putInt("tls_port", port).apply()
    }
    /** Random id this phone uses to identify itself once the PC has approved it. */
    fun token(c: Context): String {
        p(c).getString("token", null)?.let { return it }
        val t = java.util.UUID.randomUUID().toString().replace("-", "")
        p(c).edit().putString("token", t).apply()
        return t
    }
    fun deviceName(c: Context): String =
        (try { android.provider.Settings.Global.getString(c.contentResolver, "device_name") } catch (e: Exception) { null })
            ?.takeIf { it.isNotBlank() } ?: "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
    fun relay(c: Context): String = p(c).getString("relay", "") ?: ""
    fun pcName(c: Context): String = p(c).getString("pcname", "") ?: ""
    fun savePcName(c: Context, v: String) { p(c).edit().putString("pcname", v).apply() }
    fun roomId(c: Context): String = p(c).getString("rid", "") ?: ""
    fun saveRemote(c: Context, relay: String, rid: String) {
        p(c).edit().putString("relay", relay).putString("rid", rid).apply()
    }
    fun saveSens(c: Context, v: Float) { p(c).edit().putFloat("sens", v).apply() }
}

/** Observable state for the Compose UI. Always changed on the main thread. */
object PcState {
    var connected by mutableStateOf(false)
    var status by mutableStateOf("Not connected")
    /** the PC that answers isn't the one this phone was paired with */
    var otherPc by mutableStateOf(false)
    var pcName by mutableStateOf("")
    var pcVersion by mutableStateOf("")
    /** "windows" or "mac": the keyboard shows the matching keys and shortcuts. */
    var pcOs by mutableStateOf("windows")
    /** Short name of the PC's keyboard language after the last switch from the phone, e.g. "EN". */
    var pcLang by mutableStateOf("")
    var media by mutableStateOf<MediaState?>(null)
    var volume by mutableStateOf<Float?>(null)
    /** null when the PC didn't say */
    var muted by mutableStateOf<Boolean?>(null)
    /** the PC app is new enough to shut the PC down from the phone */
    var canPower by mutableStateOf(false)
    /** the PC app is new enough to take text and files from the phone */
    var canFiles by mutableStateOf(false)
    /** the PC app is new enough for voice commands */
    var canVoice by mutableStateOf(false)
    /** the PC can switch its monitor off and on by itself */
    var canMonitor by mutableStateOf(false)
    /** the PC app can link this device with Sunshine */
    var canPlay by mutableStateOf(false)
    var shortcuts by mutableStateOf<List<Shortcut>>(emptyList())
    var apps by mutableStateOf<List<AppEntry>>(emptyList())
    var browsers by mutableStateOf<List<BrowserEntry>>(emptyList())
    var lastSavedId by mutableStateOf("")
}

object PcClient {
    interface Listener {
        fun onStatus(connected: Boolean, text: String) {}
        fun onMedia(m: MediaState?) {}
        fun onShortcuts(items: List<Shortcut>) {}
        fun onVolume(v: Float?) {}
    }

    /** Turns off Nagle's algorithm so every small message leaves immediately. */
    private object NoDelaySocketFactory : SocketFactory() {
        private val base = SocketFactory.getDefault()
        private fun tune(s: Socket): Socket = s.apply { tcpNoDelay = true }
        override fun createSocket(): Socket = tune(base.createSocket())
        override fun createSocket(host: String?, port: Int): Socket = tune(base.createSocket(host, port))
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            tune(base.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress?, port: Int): Socket = tune(base.createSocket(host, port))
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            tune(base.createSocket(address, port, localAddress, localPort))
    }

    private val http = OkHttpClient.Builder()
        .socketFactory(NoDelaySocketFactory)
        .pingInterval(10, TimeUnit.SECONDS)
        .connectTimeout(4, TimeUnit.SECONDS)
        .build()
    val web: OkHttpClient = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).build()
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentLinkedQueue<String>()
    val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var remote: RemoteLink? = null
    /** true while connected from outside the home network (WebRTC through the relay) */
    @Volatile var viaRemote = false
        private set
    @Volatile var connected = false
        private set
    @Volatile var statusText = "Not connected"
        private set
    @Volatile var media: MediaState? = null
        private set
    @Volatile private var badPin = false
    @Volatile private var failText = ""

    private val udpThread = HandlerThread("pc-udp").apply { start() }
    private val udpHandler = Handler(udpThread.looper)
    private var udpSocket: DatagramSocket? = null
    @Volatile private var udpTarget: InetAddress? = null
    @Volatile private var udpPort = 0
    /** encrypts the pointer's packets; made anew by each connection */
    @Volatile private var udpSeal: PointerSeal? = null

    private var appCtx: Context? = null
    private var lastThumbKey = ""
    private var lastThumb: Bitmap? = null

    internal val app get() = appCtx

    fun init(c: Context) {
        if (appCtx != null) return
        appCtx = c.applicationContext
        loadShortcutCache()
        // so widgets can name the PC and offer to turn it on before anything connects
        PcWaker.load(c)
        PcState.pcName = Prefs.pcName(c)
    }

    // ------------------------------------------------------------ shortcut cache (for widgets and offline use)

    private fun cacheFile(): File? = appCtx?.let { File(it.filesDir, "shortcuts.json") }

    private fun loadShortcutCache() {
        val f = cacheFile() ?: return
        if (!f.exists()) return
        try {
            val arr = JSONArray(f.readText())
            PcState.shortcuts = (0 until arr.length()).map { Shortcut.fromJson(arr.getJSONObject(it)) }
        } catch (_: Exception) {
        }
    }

    private fun storeShortcutCache(raw: JSONArray) {
        try { cacheFile()?.writeText(raw.toString()) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ connection

    private fun setStatus(isConnected: Boolean, text: String) {
        if (!isConnected) udpSeal = null
        connected = isConnected
        statusText = text
        main.post {
            PcState.connected = isConnected
            PcState.status = text
            PcState.otherPc = !isConnected && otherPc
            listeners.forEach { it.onStatus(isConnected, text) }
        }
    }

    private fun canGoRemote(c: Context) = Prefs.relay(c).isNotBlank() && Prefs.roomId(c).isNotBlank()

    private fun onWifi(c: Context): Boolean = try {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
    } catch (e: Exception) { true }

    @Synchronized
    fun connect() {
        val c = appCtx ?: return
        if (ws != null || remote != null) return
        val host = Prefs.host(c)
        if (host.isBlank()) {
            if (canGoRemote(c)) startRemote(c) else setStatus(false, "Set up your PC to connect")
            return
        }
        // on mobile data the home address can't work: go straight to the remote path
        if (!onWifi(c) && canGoRemote(c)) { startRemote(c); return }
        setStatus(false, "Connecting…")
        ws = HomeLink.open(c, http, "", listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) = handle(text) { webSocket.send(it) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                dropped(webSocket, if (badPin) failText else "Disconnected")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // not at home (or the PC is off): try from outside if this phone knows the way
                if (!badPin && !connected && canGoRemote(c)) {
                    synchronized(this@PcClient) { if (ws === webSocket) ws = null }
                    startRemote(c)
                    return
                }
                dropped(webSocket, if (badPin) failText else "Can't reach your PC")
            }
        })
    }

    @Synchronized
    private fun startRemote(c: Context) {
        if (remote != null) return
        setStatus(false, "Connecting from outside your home…")
        lateinit var link: RemoteLink
        link = RemoteLink(c, Prefs.relay(c), Prefs.roomId(c),
            onOpen = { viaRemote = true },
            onText = { text -> handle(text) { link.sendCtl(it) } },
            onClosed = { why, fatal ->
                synchronized(this) { if (remote === link) remote = null }
                viaRemote = false
                if (fatal) { badPin = true; failText = why }
                setStatus(false, why)
                if (!fatal) main.postDelayed({ if (!connected && listeners.isNotEmpty()) connect() }, 5000)
            })
        remote = link
        link.start()
    }

    private fun dropped(w: WebSocket, why: String) {
        synchronized(this) {
            if (ws !== w) return
            ws = null
        }
        setStatus(false, why)
        if (!badPin) main.postDelayed({ if (!connected && listeners.isNotEmpty()) connect() }, 3000)
    }

    /** Another PC answers at this address, or the same one with a new certificate. Only the person can decide to pair with it. */
    @Volatile private var otherPc = false

    /** Forgets the PC this phone was paired with, so it can be paired with the one that answers now. */
    fun pairAgain() {
        appCtx?.let { Prefs.saveFingerprint(it, "") }
        reconnect()
    }

    fun reconnect() {
        badPin = false; otherPc = false
        synchronized(this) { ws?.cancel(); ws = null; remote?.close(); remote = null }
        viaRemote = false
        connect()
    }

    private fun handle(text: String, reply: (String) -> Unit) {
        val j = try { JSONObject(text) } catch (e: Exception) { return }
        when (j.optString("t")) {
            "hello" -> {
                badPin = false
                udpPort = j.optInt("udp", 0)
                udpSeal = j.optString("udp_key").takeIf { it.length == 64 }?.let { PointerSeal(j.optLong("udp_id"), it) }
                val name = j.optString("name")
                val version = j.optString("version")
                val host = appCtx?.let { Prefs.host(it) } ?: ""
                udpHandler.post { udpTarget = try { InetAddress.getByName(host) } catch (e: Exception) { null } }
                val os = j.optString("os", "windows").ifBlank { "windows" }
                val power = j.optBoolean("power")
                val files = j.optBoolean("files")
                val voice = j.optBoolean("voice")
                val monitor = j.optBoolean("monitor"); val play = j.optBoolean("play")
                appCtx?.let { Prefs.savePcName(it, name) }
                main.post { PcState.pcName = name; PcState.pcVersion = version; PcState.pcOs = os; PcState.canPower = power; PcState.canFiles = files; PcState.canVoice = voice; PcState.canMonitor = monitor; PcState.canPlay = play }
                val isRemote = j.optBoolean("remote")
                if (!isRemote) {
                    appCtx?.let { Prefs.saveSigns(it, j.optBoolean("proof")) }
                    val relay = j.optString("relay"); val rid = j.optString("rid")
                    if (relay.isNotBlank() && rid.isNotBlank()) appCtx?.let { Prefs.saveRemote(it, relay, rid) }
                }
                appCtx?.let { PcWaker.setLinked(it, j.optBoolean("waker")) }
                setStatus(true, if (isRemote) "Connected from outside" else "Connected")
                while (true) { val s = pending.poll() ?: break; reply(s) }
                send(JSONObject().put("t", "list_shortcuts"))
                if (voice) send(JSONObject().put("t", "voice_state"))
                if (play) send(JSONObject().put("t", "stream_info"))
            }
            "pair_wait" -> setStatus(false, "Approve this phone on your PC")
            "auth_fail" -> {
                failText = when (j.optString("reason")) {
                    "denied" -> "Not allowed on your PC. Tap Connect to ask again"
                    "busy" -> "Your PC is answering another phone. Try again"
                    "wrong_pin" -> "Wrong PIN"
                    "locked" -> "Too many wrong PINs. Try again in 15 minutes"
                    "code" -> "Not paired, because the codes weren't the same"
                    "other_pc" -> { otherPc = true; "This isn't the PC this phone was paired with" }
                    else -> "Your PC didn't accept this phone"
                }
                badPin = true
            }
            "media" -> {
                val m = if (!j.optBoolean("has")) null else {
                    val key = j.optString("title") + "|" + j.optString("app")
                    if (j.has("thumb")) {
                        val b64 = j.optString("thumb")
                        lastThumb = if (b64.isEmpty()) null else decodeBitmap(b64)
                        lastThumbKey = key
                    } else if (key != lastThumbKey) {
                        lastThumb = null; lastThumbKey = key
                    }
                    MediaState(j.optString("title"), j.optString("artist"), j.optString("app"),
                        j.optBoolean("playing"), lastThumb)
                }
                media = m
                main.post { PcState.media = m; listeners.forEach { it.onMedia(m) } }
            }
            "clip_done" -> {
                val ok = j.optBoolean("ok")
                if (!ok || tellClip) appCtx?.let { c -> main.post {
                    android.widget.Toast.makeText(c, if (ok) "Copied to your PC. Press Ctrl+V there" else "The PC's clipboard is busy. Try again",
                        android.widget.Toast.LENGTH_LONG).show()
                } }
            }
            "voice" -> main.post { VoiceTalk.onPc(j) }
            "voice_state" -> main.post { VoicePc.onPc(j) }
            "voice_read" -> main.post { VoicePc.read = j }
            "stream_info", "stream_pair" -> appCtx?.let { PcPlay.onPcMessage(it, j) }
            "power" -> main.post { PcPower.onPcMessage(j) }
            "waker_state", "waker_link" -> appCtx?.let { PcWaker.onPcMessage(it, j) }
            "volume" -> {
                val v = if (j.isNull("v")) null else j.optDouble("v").toFloat()
                val quiet = if (v == null || !j.has("muted")) null else j.optBoolean("muted")
                main.post { PcState.volume = v; PcState.muted = quiet; listeners.forEach { it.onVolume(v) } }
            }
            "shortcuts" -> {
                val arr = j.optJSONArray("items") ?: JSONArray()
                storeShortcutCache(arr)
                val items = (0 until arr.length()).map { Shortcut.fromJson(arr.getJSONObject(it)) }
                main.post { PcState.shortcuts = items; listeners.forEach { it.onShortcuts(items) } }
            }
            "apps" -> {
                val arr = j.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).map {
                    val o = arr.getJSONObject(it); AppEntry(o.optString("name"), o.optString("id"))
                }
                main.post { PcState.apps = items }
            }
            "browsers" -> {
                val arr = j.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    val profs = o.optJSONArray("profiles") ?: JSONArray()
                    BrowserEntry(o.optString("name"), o.optString("path"),
                        (0 until profs.length()).map { i -> profs.getJSONObject(i).optString("name") },
                        (0 until profs.length()).map { i -> profs.getJSONObject(i).optString("account") })
                }
                main.post { PcState.browsers = items }
            }
            "lang" -> { val l = j.optString("name"); main.post { PcState.pcLang = l } }
            "saved" -> { val id = j.optString("id"); main.post { PcState.lastSavedId = id } }
        }
    }

    private fun send(o: JSONObject, queueIfOffline: Boolean = true) {
        val s = o.toString()
        val w = ws
        val r = remote
        val sent = connected && (if (w != null) w.send(s) else r?.sendCtl(s) == true)
        if (!sent) {
            if (queueIfOffline && pending.size < 200) pending.add(s)
            connect()
        }
    }

    private fun sendFast(payload: String): Boolean {
        remote?.let { if (it.open) return it.sendFast(payload) }
        val target = udpTarget
        val seal = udpSeal
        if (!connected || target == null || udpPort == 0 || seal == null) return false
        val port = udpPort
        udpHandler.post {
            try {
                val sock = udpSocket ?: DatagramSocket().also { udpSocket = it }
                val b = seal.seal(payload)
                sock.send(DatagramPacket(b, b.size, target, port))
            } catch (_: Exception) {
            }
        }
        return true
    }

    fun move(dx: Int, dy: Int) {
        if (BtHid.active) { BtHid.move(dx, dy); return }
        if (!sendFast("m,$dx,$dy")) send(JSONObject().put("t", "move").put("dx", dx).put("dy", dy), false)
    }
    fun scroll(steps: Int) {
        if (BtHid.active) { BtHid.scroll(steps); return }
        if (!sendFast("s,$steps")) send(JSONObject().put("t", "scroll").put("n", steps), false)
    }
    fun sendRaw(o: JSONObject) = send(o, queueIfOffline = false)
    fun click(button: String) = if (BtHid.active) BtHid.click(button) else send(JSONObject().put("t", "click").put("b", button))
    /** Mouse button held or let go. Letting go is kept for later when offline, so the PC never stays with it pressed. */
    fun button(b: String, down: Boolean) =
        if (BtHid.active) BtHid.button(b, down) else send(JSONObject().put("t", "button").put("b", b).put("down", down), !down)
    fun key(k: String) = if (BtHid.active) BtHid.key(k) else send(JSONObject().put("t", "key").put("k", k))
    fun text(s: String) = if (BtHid.active) BtHid.text(s) { keysForChar(it) } else send(JSONObject().put("t", "text").put("s", s))
    /** Key held down / let go, by name ("ctrl", "a", "f5", "left"...). Never queued: a late key is worse than none. */
    fun keyDown(k: String) = if (BtHid.active) BtHid.keyDown(k) else send(JSONObject().put("t", "kdown").put("k", k), false)
    fun keyUp(k: String) = if (BtHid.active) BtHid.keyUp(k) else send(JSONObject().put("t", "kup").put("k", k), false)
    /** Presses the keys together and lets go, like Ctrl+C. */
    fun combo(keys: List<String>) = if (BtHid.active) BtHid.combo(keys) else send(JSONObject().put("t", "combo").put("k", JSONArray(keys)), false)
    fun releaseAll() = if (BtHid.active) BtHid.releaseAll() else send(JSONObject().put("t", "release_all"), false)
    /** Next keyboard language on the PC (Windows ignores a simulated Win+Space). */
    fun switchLanguage() {
        // over Bluetooth this is a real key press, so the system's own shortcut works
        if (BtHid.active) BtHid.combo(if (KbLayout.mac()) listOf("ctrl", "space") else listOf("meta", "space"))
        else send(JSONObject().put("t", "lang"), false)
    }
    @Volatile private var tellClip = false

    /** Puts text on the PC's clipboard and, with [paste], presses Ctrl+V there. Long text goes in parts. */
    fun clip(s: String, paste: Boolean) {
        tellClip = !paste
        val parts = splitText(s, 8000)
        parts.forEachIndexed { i, p ->
            send(JSONObject().put("t", "clip").put("s", p).put("first", i == 0).put("more", i < parts.size - 1).put("paste", paste), !paste)
        }
    }

    /** Ctrl+V (Cmd+V) on the PC. */
    fun pasteNow() = send(JSONObject().put("t", "paste"), false)

    /** Pieces of at most [max] characters that never cut an emoji in two. */
    internal fun splitText(s: String, max: Int): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            var e = minOf(i + max, s.length)
            if (e < s.length && Character.isHighSurrogate(s[e - 1])) e--
            out.add(s.substring(i, e)); i = e
        }
        return out.ifEmpty { listOf("") }
    }

    fun media(action: String) = if (BtHid.active) BtHid.media(action) else send(JSONObject().put("t", "media").put("a", action))
    fun shortcut(id: String) = send(JSONObject().put("t", "shortcut").put("id", id))
    fun setVolume(v: Float) = send(JSONObject().put("t", "volume").put("v", v.toDouble()), false)
    fun requestApps(refresh: Boolean = false) = send(JSONObject().put("t", "list_apps").put("refresh", refresh))
    fun requestBrowsers() = send(JSONObject().put("t", "list_browsers"))
    fun saveShortcut(s: Shortcut) = send(JSONObject().put("t", "save_shortcut").put("item", s.toJson(true)))
    fun testShortcut(s: Shortcut) = send(JSONObject().put("t", "test_shortcut").put("item", s.toJson(false)))
    fun deleteShortcut(id: String) = send(JSONObject().put("t", "delete_shortcut").put("id", id))

    /** Finds the PC on the local network: address, encrypted port (0: its app is too old for that) and name. Call from a background thread. */
    fun discover(): Triple<String, Int, String>? = try {
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 2000
            val d = "PUC?".toByteArray()
            s.send(DatagramPacket(d, d.size, InetAddress.getByName("255.255.255.255"), 8766))
            val buf = ByteArray(1024)
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            val j = JSONObject(String(p.data, 0, p.length))
            Triple(p.address.hostAddress ?: "", j.optInt("tls", 0), j.optString("name"))
        }
    } catch (e: Exception) {
        null
    }

    /** Downloads a site's icon (PNG, base64). Call from a background thread. */
    fun fetchFavicon(url: String): String? = try {
        val host = android.net.Uri.parse(if ("://" in url) url else "https://$url").host ?: ""
        if (host.isEmpty()) null else {
            val req = Request.Builder().url("https://www.google.com/s2/favicons?domain=$host&sz=128").build()
            web.newCall(req).execute().use { r ->
                val bytes = r.body?.bytes()
                if (!r.isSuccessful || bytes == null || bytes.size < 100) null
                else Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
        }
    } catch (e: Exception) { null }
}

package com.mohammad.pcultimate

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.limelight.Game
import com.limelight.binding.PlatformBinding
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Playing the PC's games on this device. One tap does everything it takes: turns the PC on, waits
 * for it, pairs with Sunshine the first time (the PC app hands Sunshine the PIN), and opens the game
 * stream. The stream itself is Moonlight's, in the :stream module.
 */
object PcPlay {
    enum class Step { IDLE, WAKING, WAITING, PAIRING, STARTING, FAILED }

    var step by mutableStateOf(Step.IDLE)
        private set
    /** what is going on, or what went wrong, in words */
    var note by mutableStateOf("")
        private set
    /** the PIN to type into Sunshine by hand, only when the PC app can't do it */
    var pin by mutableStateOf("")
        private set
    val busy get() = step != Step.IDLE && step != Step.FAILED

    /** Desktop, Steam Big Picture and whatever else Sunshine offers. */
    var apps by mutableStateOf<List<String>>(emptyList())
        private set
    var app by mutableStateOf("Desktop")
        private set

    /** the stream closed only to come back with lighter settings */
    @Volatile var again = false

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var run = 0
    @Volatile private var pairReply: JSONObject? = null
    @Volatile private var pairLatch: CountDownLatch? = null

    private fun p(c: Context) = c.getSharedPreferences("play", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val s = p(c)
        app = s.getString("app", "Desktop") ?: "Desktop"
        apps = (s.getString("apps", "") ?: "").split('\n').filter { it.isNotBlank() }
    }

    fun choose(c: Context, name: String) { app = name; p(c).edit().putString("app", name).apply() }

    /** Where the PC can be, best first. Kept, so the PC is found while its own app isn't up yet (at the lock screen). */
    internal fun hosts(c: Context): List<String> {
        val saved = try { JSONArray(p(c).getString("hosts", "[]")).let { a -> List(a.length()) { a.getString(it) } } } catch (e: Exception) { emptyList() }
        return (listOf(Prefs.host(c)) + saved).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /** Sunshine has been linked with this device. */
    fun paired(c: Context) = p(c).contains("cert")

    fun forget(c: Context) { p(c).edit().remove("cert").apply() }

    fun onPcMessage(c: Context, j: JSONObject) {
        when (j.optString("t")) {
            "stream_info" -> {
                val a = j.optJSONArray("hosts") ?: return
                p(c).edit().putString("hosts", a.toString()).putInt("port", j.optInt("port", NvHTTP.DEFAULT_HTTP_PORT)).apply()
            }
            "stream_pair" -> if (j.optString("name") == pairName(c)) {
                if (j.optBoolean("ask")) say(Step.PAIRING, "Enter your Sunshine user name and password in the box on your PC. Needed only once.")
                else { pairReply = j; pairLatch?.countDown() }
            }
        }
    }

    /** What Sunshine calls this device while it waits, so the PC app approves this one and no other. */
    private fun pairName(c: Context): String {
        p(c).getString("name", null)?.let { return it }
        val n = "PCU-" + java.util.UUID.randomUUID().toString().take(8)
        p(c).edit().putString("name", n).apply()
        return n
    }

    private fun say(s: Step, text: String) = main.post { step = s; note = text }

    fun cancel() { run++; pairLatch?.countDown(); main.post { step = Step.IDLE; note = ""; pin = "" } }

    /** Everything from one tap. */
    fun start(a: Activity) {
        if (busy) return
        val me = ++run
        step = Step.WAITING; note = "Looking for your PC…"; pin = ""
        val c = a.applicationContext
        thread(name = "play") {
            try {
                val intent = prepare(c, me) ?: return@thread
                main.post {
                    if (me != run) return@post
                    step = Step.STARTING; note = "Starting…"
                    a.startActivity(intent)
                    main.postDelayed({ if (step == Step.STARTING) { step = Step.IDLE; note = "" } }, 1500)
                }
            } catch (e: Stop) {
                if (me == run) { say(Step.FAILED, e.message ?: ""); main.post { pin = "" } }
            } catch (e: Exception) {
                if (me == run) say(Step.FAILED, "Couldn't start: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private class Stop(why: String) : Exception(why)

    private fun prepare(c: Context, me: Int): Intent? {
        val port = p(c).getInt("port", NvHTTP.DEFAULT_HTTP_PORT)
        if (PcClient.connected) PcClient.sendRaw(JSONObject().put("t", "stream_info"))
        if (hosts(c).isEmpty() && !PcClient.connected) throw Stop("Connect to your PC once first")
        if (PcClient.connected && hosts(c).size < 2) Thread.sleep(600)   // the answer adds the address that works outside
        var host = reach(hosts(c), port)
        if (host == null) {
            val off = !PcClient.connected
            if (off && PcWaker.linked) {
                say(Step.WAKING, "Turning your PC on…")
                val sent = CountDownLatch(1)
                main.post { PcWaker.wake(c) { sent.countDown() } }
                sent.await(13, TimeUnit.SECONDS)
                val end = System.currentTimeMillis() + 180_000
                say(Step.WAITING, "Waiting for your PC to start…")
                while (host == null && me == run && System.currentTimeMillis() < end) {
                    Thread.sleep(2000)
                    host = reach(hosts(c), port)
                }
            }
            if (me != run) return null
            if (host == null) throw Stop(missing(c, off))
        }
        val crypto = PlatformBinding.getCryptoProvider(c)
        val at = ComputerDetails.AddressTuple(host, port)
        var cert = savedCert(c)
        var http = NvHTTP(at, 0, "", cert, crypto)
        // the same PC with a new Sunshine has a new certificate: that is a new pairing, not an error
        val ready = cert != null && try { http.getPairState() == PairingManager.PairState.PAIRED } catch (e: javax.net.ssl.SSLException) { false }
        if (!ready) {
            cert = pair(c, NvHTTP(at, 0, "", null, crypto), me) ?: return null
            http = NvHTTP(at, 0, "", cert, crypto)
        }
        if (me != run) return null
        say(Step.STARTING, "Starting…")
        val list = http.appList
        val names = list.map { it.appName }
        main.post { apps = names }
        p(c).edit().putString("apps", names.joinToString("\n")).apply()
        val target = list.firstOrNull { it.appName == app } ?: list.firstOrNull { it.appName.equals("Desktop", true) } ?: list.firstOrNull()
            ?: throw Stop("Sunshine has nothing to show. Add Desktop in its Applications page")
        StreamPrefs.apply(c)
        last = Session(at, http.getHttpsPort(http.getServerInfo(true)), cert!!, target)
        return Intent(c, PlayActivity::class.java)
            .putExtra(Game.EXTRA_HOST, host).putExtra(Game.EXTRA_PORT, port)
            .putExtra(Game.EXTRA_HTTPS_PORT, last!!.httpsPort)
            .putExtra(Game.EXTRA_APP_NAME, target.appName).putExtra(Game.EXTRA_APP_ID, target.appId)
            .putExtra(Game.EXTRA_APP_HDR, target.isHdrSupported)
            .putExtra(Game.EXTRA_UNIQUEID, "").putExtra(Game.EXTRA_PC_UUID, "")
            .putExtra(Game.EXTRA_PC_NAME, Prefs.pcName(c).ifBlank { "PC" })
            .putExtra(Game.EXTRA_SERVER_CERT, cert.encoded)
    }

    internal fun missing(c: Context, pcAppOff: Boolean): String = when {
        !pcAppOff && PcClient.viaRemote -> "You're away from home. Turn Tailscale on, on this device and on your PC, then try again"
        !pcAppOff -> "Sunshine isn't running on your PC. Install it or start it there"
        hosts(c).none { outside(it) } -> "Can't reach your PC. Connect at home once so this device learns the way from outside"
        else -> "Can't reach your PC. Away from home? Turn Tailscale on, on this device and on your PC"
    }

    internal fun outside(ip: String): Boolean {
        val b = ip.split('.').mapNotNull { it.toIntOrNull() }
        return b.size == 4 && b[0] == 100 && b[1] in 64..127
    }

    /** The first address, in order of preference, that answers. All are tried at once. */
    internal fun reach(hosts: List<String>, port: Int, timeout: Int = 2500): String? {
        if (hosts.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(hosts.size)
        return try {
            val tries = hosts.map { h -> h to pool.submit<Boolean> {
                try { Socket().use { it.connect(InetSocketAddress(h, port), timeout) }; true } catch (e: Exception) { false }
            } }
            tries.firstOrNull { it.second.get() }?.first
        } finally { pool.shutdown() }
    }

    private fun savedCert(c: Context): X509Certificate? = p(c).getString("cert", null)?.let {
        try {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(Base64.decode(it, Base64.NO_WRAP))) as X509Certificate
        } catch (e: Exception) { null }
    }

    private fun pair(c: Context, http: NvHTTP, me: Int): X509Certificate? {
        val code = PairingManager.generatePinString()
        val name = pairName(c)
        NvHTTP.pairName = name
        pairReply = null
        val latch = CountDownLatch(1); pairLatch = latch
        val auto = PcClient.connected
        say(Step.PAIRING, if (auto) "Linking with Sunshine…" else "On your PC, open https://localhost:47990/pin and enter this PIN")
        if (!auto) main.post { pin = code }
        if (auto) {
            PcClient.sendRaw(JSONObject().put("t", "stream_pair").put("name", name).put("pin", code).put("device", Prefs.deviceName(c)))
            thread {
                latch.await()
                val r = pairReply ?: return@thread
                if (me != run || r.optBoolean("ok")) return@thread
                // still possible by hand: Sunshine keeps waiting for the PIN
                main.post { pin = code }
                say(Step.PAIRING, (when (r.optString("error")) {
                    "login" -> "No password was entered. "
                    "" -> ""
                    else -> "Your PC app couldn't link it. "
                }) + "On your PC, open https://localhost:47990/pin and enter this PIN")
            }
        }
        val done = CountDownLatch(1)
        var state: PairingManager.PairState? = null
        var error: Exception? = null
        thread(name = "pair") {
            try { state = http.pairingManager.pair(http.getServerInfo(true), code) } catch (e: Exception) { error = e }
            done.countDown()
        }
        while (!done.await(300, TimeUnit.MILLISECONDS)) if (me != run) return null
        latch.countDown()
        main.post { pin = "" }
        if (me != run) return null
        error?.let { throw Stop("Linking with Sunshine didn't finish: ${it.message ?: "no answer"}") }
        when (state) {
            PairingManager.PairState.PAIRED -> {}
            PairingManager.PairState.PIN_WRONG -> throw Stop("That PIN didn't match. Try again")
            PairingManager.PairState.ALREADY_IN_PROGRESS -> throw Stop("Another device is linking with Sunshine right now. Try again in a moment")
            else -> throw Stop("Sunshine didn't accept this device. Try again")
        }
        val cert = http.pairingManager.pairedCert
        p(c).edit().putString("cert", Base64.encodeToString(cert.encoded, Base64.NO_WRAP)).apply()
        return cert
    }

    private class Session(val at: ComputerDetails.AddressTuple, val httpsPort: Int, val cert: X509Certificate, val app: NvApp)
    @Volatile private var last: Session? = null

    /** Ends the session on the PC too. Games opened from the desktop stay open. */
    fun quit(c: Context) {
        val s = last ?: return
        val ctx = c.applicationContext
        thread {
            Thread.sleep(700)   // let the stream itself close first
            try { NvHTTP(s.at, s.httpsPort, "", s.cert, PlatformBinding.getCryptoProvider(ctx)).quitApp() } catch (_: Exception) {}
        }
    }
}

package com.mohammad.pcultimate

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** The sums both sides do; pc/secure.py has the same ones and explains the whole conversation. */
internal object LinkMath {
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    fun sha(b: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(b))
    private fun sha(vararg parts: String) = sha(parts.joinToString("|").toByteArray())

    /** What the PC keeps of a token. */
    fun tokenHash(token: String) = sha(token.toByteArray())
    fun keyId(tokenHash: String) = sha("puc-id", tokenHash)
    fun lanKey(token: String) = sha("puc-lan", token)
    fun code(fingerprint: String, phone: String, pc: String): String {
        val n = sha("puc-code", fingerprint, phone, pc).substring(0, 15).toLong(16) % 1_000_000
        return "%03d %03d".format(java.util.Locale.ROOT, n / 1000, n % 1000)
    }
    fun proof(who: String, key: String, fingerprint: String, phone: String, pc: String): String =
        mac(key, "puc-$who|$fingerprint|$phone|$pc")
    private fun mac(key: String, text: String) = hex(Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(bytes(key), "HmacSHA256")); doFinal(text.toByteArray()) })
    fun offerProof(key: String, room: String, offer: String) = mac(key, "puc-offer|$room|$offer")
    fun answerProof(key: String, offer: String, answer: String) = mac(key, "puc-answer|$offer|$answer")
    fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}

/** Encrypts the pointer's packets with the key of this connection; each packet has its own number. */
internal class PointerSeal(private val connection: Long, key: String) {
    private val key = SecretKeySpec(LinkMath.bytes(key), "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var count = 0L

    fun seal(text: String): ByteArray {
        val head = ByteBuffer.allocate(13).put(2).putInt(connection.toInt()).putLong(++count).array()
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, head, 1, 12))
        cipher.updateAAD(head)
        return head + cipher.doFinal(text.toByteArray(Charsets.US_ASCII))
    }
}

/** A new PC: the person compares this code with the one on the PC. */
class PairQuestion(val code: String, private val onAnswer: (Boolean) -> Unit) {
    var said by mutableStateOf(false); private set
    fun answer(yes: Boolean) { if (!said) { said = true; onAnswer(yes) } }
}

/**
 * Every connection to the PC on the home network: TLS, to the one certificate this phone was paired with.
 * The token never leaves the phone; both sides prove that they know the key made from it (see pc/secure.py).
 */
object HomeLink {
    /** the code to compare, while pairing */
    var question by mutableStateOf<PairQuestion?>(null)
        private set
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * Opens a connection and signs in. [listener] hears of it only when that is done; onOpen means "signed in".
     * Before, it may get the messages pair_wait and auth_fail. [mode]: "" for the main connection.
     */
    fun open(c: Context, http: OkHttpClient, mode: String, more: JSONObject? = null, listener: WebSocketListener): WebSocket {
        val app = c.applicationContext
        var mine: PairQuestion? = null
        return open(http, "wss://${Prefs.host(app)}:${Prefs.port(app)}", Prefs.token(app), Prefs.fingerprint(app), Prefs.deviceName(app), mode, more,
            onPin = { Prefs.saveFingerprint(app, it) },
            onQuestion = { q -> main.post { if (q != null) { mine = q; question = q } else if (question === mine) question = null } }, listener)
    }

    internal fun open(http: OkHttpClient, url: String, token: String, pin: String, device: String, mode: String, more: JSONObject?,
                      onPin: (String) -> Unit, onQuestion: (PairQuestion?) -> Unit, listener: WebSocketListener): WebSocket {
        val trust = OnlyThisPc(pin)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        // the certificate isn't about a name; the fingerprint is what counts
        val client = http.newBuilder().sslSocketFactory(tls.socketFactory, trust).hostnameVerifier { _, _ -> true }.build()
        return client.newWebSocket(Request.Builder().url(url).build(), SignIn(trust, token, device, mode, more, onPin, onQuestion, listener))
    }

    class OtherPc : CertificateException("not the PC this phone was paired with")

    /** Accepts the certificate with this fingerprint, or notes the one it sees when there is none yet. */
    private class OnlyThisPc(private val pin: String) : X509TrustManager {
        @Volatile var seen = ""
        @Volatile var refused = false
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val c = chain?.firstOrNull() ?: throw CertificateException("no certificate")
            seen = LinkMath.sha(c.encoded)
            if (pin.isNotEmpty() && !LinkMath.same(seen, pin)) { refused = true; throw OtherPc() }
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class SignIn(private val trust: OnlyThisPc, private val token: String, private val device: String, private val mode: String, private val more: JSONObject?,
                         private val onPin: (String) -> Unit, private val onQuestion: (PairQuestion?) -> Unit, private val to: WebSocketListener) : WebSocketListener() {
        private val number = LinkMath.hex(ByteArray(32).also { SecureRandom().nextBytes(it) })
        private val hash = LinkMath.tokenHash(token)
        private var theirs = ""
        private var key = ""
        private var known = false
        private var pcYes = false
        private var phoneYes = false
        private var asked = false
        private lateinit var opened: Response
        @Volatile private var done = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened = response
            val o = JSONObject(more?.toString() ?: "{}").put("t", "auth").put("v", 2).put("kid", LinkMath.keyId(hash))
                .put("commit", LinkMath.sha(LinkMath.bytes(number))).put("device", device)
            if (mode.isNotEmpty()) o.put("mode", mode)
            webSocket.send(o.toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (done) { to.onMessage(webSocket, text); return }
            val j = try { JSONObject(text) } catch (_: Exception) { webSocket.cancel(); return }
            when (j.optString("t")) {
                "nonce" -> {
                    theirs = j.optString("n"); known = j.optBoolean("known")
                    if (!Regex("[0-9a-f]{64}").matches(theirs)) { webSocket.cancel(); return }
                    key = if (j.optString("key") == "lan") LinkMath.lanKey(token) else hash
                    webSocket.send(JSONObject().put("t", "reveal").put("n", number).toString())
                }
                "prove" -> {
                    if (!known || !LinkMath.same(j.optString("p"), LinkMath.proof("pc", key, trust.seen, number, theirs))) { refuse(webSocket, "other_pc"); return }
                    webSocket.send(JSONObject().put("t", "prove").put("p", LinkMath.proof("phone", key, trust.seen, number, theirs)).put("lan", LinkMath.lanKey(token)).toString())
                    finish(webSocket)
                }
                "pair_code" -> {
                    if (known || theirs.isEmpty()) { webSocket.cancel(); return }
                    asked = true
                    to.onMessage(webSocket, """{"t":"pair_wait"}""")
                    onQuestion(PairQuestion(LinkMath.code(trust.seen, number, theirs)) { yes ->
                        if (yes) synchronized(this) { phoneYes = true; pair(webSocket) } else refuse(webSocket, "code")
                    })
                }
                "pair_yes" -> synchronized(this) { pcYes = asked; pair(webSocket) }
                "auth_fail" -> { over(); to.onMessage(webSocket, text) }
            }
        }

        /** Both said yes: only now this phone hands over what lets it in. */
        private fun pair(ws: WebSocket) {
            if (!pcYes || !phoneYes || done) return
            ws.send(JSONObject().put("t", "pair").put("token", hash).put("lan", LinkMath.lanKey(token)).toString())
            finish(ws)
        }

        private fun finish(ws: WebSocket) { over(); onPin(trust.seen); done = true; to.onOpen(ws, opened) }
        private fun over() { if (asked) onQuestion(null) }
        private fun refuse(ws: WebSocket, why: String) {
            over(); to.onMessage(ws, """{"t":"auth_fail","reason":"$why"}"""); ws.cancel()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (done) to.onMessage(webSocket, bytes) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { over(); to.onClosing(webSocket, code, reason) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { over(); to.onClosed(webSocket, code, reason) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            over()
            if (trust.refused) to.onMessage(webSocket, """{"t":"auth_fail","reason":"other_pc"}""")
            to.onFailure(webSocket, t, response)
        }
    }
}

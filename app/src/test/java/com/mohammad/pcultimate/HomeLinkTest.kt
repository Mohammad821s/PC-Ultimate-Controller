package com.mohammad.pcultimate

import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The app's side of the encrypted connection against the PC's real server code (pc/test_peer.py). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeLinkTest {
    private val token = "0123456789abcdef0123456789abcdef"
    private lateinit var pc: Process
    private val said = LinkedBlockingQueue<String>()
    private var port = 0; private var udp = 0; private var print = ""
    private val http = OkHttpClient()

    @Before fun start() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "pc") }.first { File(it, "test_peer.py").exists() }
        port = ServerSocket(0).use { it.localPort }; udp = DatagramSocket(0).use { it.localPort }
        pc = ProcessBuilder("python3", "test_peer.py", "$port", "$udp", LinkMath.tokenHash(token)).directory(dir).redirectError(File("/dev/null")).start()
        Thread { pc.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { said.add(it) }; said.add("end") }.apply { isDaemon = true }.start()
        val ready = heard("ready")
        assumeTrue("the PC side needs python3 with websockets and cryptography", ready != null || System.getenv("CI") == null)
        print = ready!!.removePrefix("ready ")
    }
    @After fun stop() { pc.destroyForcibly(); http.dispatcher.executorService.shutdown() }

    /** What the PC told, that starts with [kind]. */
    private fun heard(kind: String): String? {
        while (true) { val l = said.poll(15, TimeUnit.SECONDS) ?: return null; if (l.startsWith(kind)) return l; if (l == "end") return null }
    }

    private inner class Phone(token: String, pin: String = "", mode: String = "", device: String = "Phone", answer: Boolean? = null) {
        val got = LinkedBlockingQueue<String>(); var pinned = ""; var question: PairQuestion? = null
        val ws = HomeLink.open(http, "wss://127.0.0.1:$port", token, pin, device, mode, null, { pinned = it },
            { q -> if (q != null) { question = q; got.add("question"); if (answer != null) q.answer(answer) } else got.add("answered") }, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { got.add("open") }
                override fun onMessage(webSocket: WebSocket, text: String) { got.add(text) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { got.add("failed") }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { got.add("closed"); webSocket.close(1000, null) }
            })
        fun next() = got.poll(10, TimeUnit.SECONDS)
    }

    @Test fun pairedPhone() {
        val p = Phone(token)
        assertEquals("open", p.next())
        assertEquals(print, p.pinned)
        val hello = JSONObject(p.next()!!)
        assertEquals("hello", hello.getString("t"))
        p.ws.send(JSONObject().put("t", "text").put("s", "مرحبا").toString())
        assertEquals("text مرحبا", heard("text"))
        // the pointer, encrypted, and not twice
        val seal = PointerSeal(hello.getLong("udp_id"), hello.getString("udp_key"))
        val one = seal.seal("m,3,-4"); val two = seal.seal("m,5,6")
        DatagramSocket().use { s -> for (b in listOf(one, one, two)) s.send(DatagramPacket(b, b.size, InetAddress.getByName("127.0.0.1"), udp)) }
        assertEquals("move 3 -4", heard("move")); assertEquals("move 5 6", heard("move"))
        p.ws.close(1000, null)
        // again, now it knows the PC; and the microphone's own connection
        assertEquals("open", Phone(token, print).next())
        val mic = Phone(token, print, "mic")
        assertEquals("open", mic.next()); mic.ws.send(ByteArray(1920).toByteString())
        assertEquals("mic 1920", heard("mic"))
    }

    @Test fun anotherPcIsRefused() {
        val p = Phone(token, "ab".repeat(32))
        assertEquals("other_pc", JSONObject(p.next()!!).getString("reason"))
        assertEquals("failed", p.next())
        assertEquals("", p.pinned)
    }

    @Test fun newPhone() {
        val p = Phone("another-token")
        assertEquals("pair_wait", JSONObject(p.next()!!).getString("t"))
        assertEquals("question", p.next())
        // the same six digits on the PC
        assertEquals("ask ${p.question!!.code} Phone", heard("ask"))
        assertTrue(Regex("\\d{3} \\d{3}").matches(p.question!!.code))
        assertNull("nothing before the person says yes", p.got.poll(700, TimeUnit.MILLISECONDS))
        assertEquals("", p.pinned)
        p.question!!.answer(true)
        assertEquals("answered", p.next()); assertEquals("open", p.next())
        assertEquals(print, p.pinned)
        assertEquals("open", Phone("another-token", print).next())
    }

    @Test fun differentCodes() {
        val p = Phone("third-token", answer = false)
        assertEquals("pair_wait", JSONObject(p.next()!!).getString("t"))
        assertEquals(listOf("question", "answered"), listOf(p.next(), p.next()).sortedDescending())
        assertEquals("code", JSONObject(p.next()!!).getString("reason"))
        assertEquals("", p.pinned)
        // no on the PC
        val q = Phone("fourth-token", device = "Unwanted")
        assertEquals("pair_wait", JSONObject(q.next()!!).getString("t"))
        assertEquals("question", q.next()); assertEquals("answered", q.next())
        assertEquals("denied", JSONObject(q.next()!!).getString("reason"))
    }

    /** The same sums as in pc/secure.py, whose results these are. */
    @Test fun signsLikeThePcExpects() {
        assertEquals("89d726a510705ed38fe39ca2aa01e43bdf8429d6efdcc4dc22aa4da1d573d548", LinkMath.offerProof(LinkMath.lanKey(token), "room1", "v=0\r\na=é"))
        assertEquals("102ef8cd6c8ada2df879f2b95cc4d099300dd59f999966949793848d410b23a9", LinkMath.answerProof(LinkMath.lanKey(token), "v=0", "v=1"))
    }

    /** The app never says anything over an unencrypted connection to the PC. */
    @Test fun nothingUnencrypted() {
        val src = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java") }.first { it.exists() }
        val plain = src.walk().filter { it.extension == "kt" }.filter { "\"ws://" in it.readText() }.map { it.name }.toList()
        assertEquals(emptyList<String>(), plain)
    }
}

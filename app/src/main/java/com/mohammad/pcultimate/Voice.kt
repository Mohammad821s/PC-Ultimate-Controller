package com.mohammad.pcultimate

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.sqrt

/** One sentence of the person's own and what it does; the steps are the PC's, only shown here. */
data class VoicePhrase(val id: String, val say: List<String>, val steps: JSONArray) {
    val labels get() = (0 until steps.length()).map { steps.getJSONObject(it).optString("label") }
    fun toJson() = JSONObject().put("id", id).put("say", JSONArray(say)).put("steps", steps)
}

/** What the PC says about its side of the voice commands. */
object VoicePc {
    var known by mutableStateOf(false)
    var ai by mutableStateOf(true)
    var ready by mutableStateOf(false)
    var game by mutableStateOf("")
    var dir by mutableStateOf("")
    /** null when nothing is being set up */
    var setup by mutableStateOf<String?>(null)
    var setupDone by mutableFloatStateOf(0f)
    var setupError by mutableStateOf("")
    var why by mutableStateOf<String?>(null)
    var need by mutableFloatStateOf(0f)
    var drives by mutableStateOf<List<Pair<String, Float>>>(emptyList())
    var openNow by mutableStateOf<List<String>>(emptyList())
    var heavy by mutableStateOf<List<String>>(emptyList())
    var light by mutableStateOf<List<String>>(emptyList())
    var phrases by mutableStateOf<List<VoicePhrase>>(emptyList())
    /** answer to "what would this sentence do" */
    var read by mutableStateOf<JSONObject?>(null)

    private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    /** Main thread. */
    fun onPc(j: JSONObject) {
        known = true
        ai = j.optBoolean("ai", true); ready = j.optBoolean("ready"); game = j.optString("game"); dir = j.optString("dir")
        val s = j.optJSONObject("setup")
        setupError = s?.optString("error").orEmpty()
        setup = s?.optString("label")?.takeIf { setupError.isEmpty() }
        setupDone = s?.optDouble("done")?.toFloat() ?: 0f
        heavy = j.optJSONArray("heavy").strings(); light = j.optJSONArray("light").strings()
        phrases = j.optJSONArray("phrases").let { a -> if (a == null) emptyList() else (0 until a.length()).map { i ->
            val p = a.getJSONObject(i); VoicePhrase(p.optString("id"), p.optJSONArray("say").strings(), p.optJSONArray("steps") ?: JSONArray()) } }
        if (j.has("why")) {
            why = j.optString("why"); need = j.optDouble("need").toFloat()
            openNow = j.optJSONArray("open").strings()
            drives = j.optJSONArray("drives").let { a -> if (a == null) emptyList() else (0 until a.length()).map { i -> a.getJSONObject(i).let { it.optString("drive") to it.optDouble("free").toFloat() } } }
        }
    }

    private fun send(t: String, fill: JSONObject.() -> Unit = {}) = PcClient.sendRaw(JSONObject().put("t", t).apply(fill))
    fun ask() = send("voice_info")
    fun turn(on: Boolean) { ai = on; send("voice_set") { put("ai", on) } }
    fun setUp(drive: String) { setup = "Starting"; setupDone = 0f; setupError = ""; send("voice_setup") { put("dir", drive.trimEnd('\\') + "\\PC-Controller-AI") } }
    fun setHeavy(name: String, on: Boolean) {
        heavy = if (on) heavy + name else heavy - name
        if (on) light = light - name
        send("voice_set") { put("heavy", JSONArray(heavy)).put("light", JSONArray(light)) }
    }
    fun setLight(name: String, on: Boolean) {
        light = if (on) light + name else light - name
        if (on) heavy = heavy - name
        send("voice_set") { put("heavy", JSONArray(heavy)).put("light", JSONArray(light)) }
    }
    fun savePhrases(l: List<VoicePhrase>) { phrases = l; send("voice_set") { put("phrases", JSONArray(l.map { it.toJson() })) } }
    fun wouldDo(s: String) { read = null; send("voice_read") { put("s", s) } }
    fun tryOut(steps: JSONArray) = send("voice_try") { put("id", "try").put("steps", steps) }
}

object VoicePrefs {
    /** ar, en or auto */
    var lang by mutableStateOf("ar")
    /** voice, buzz or silent */
    var answer by mutableStateOf("voice")
    /** auto: the PC when it can, or phone */
    var by by mutableStateOf("auto")
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val p = c.getSharedPreferences("voice", Context.MODE_PRIVATE)
        lang = p.getString("lang", null) ?: guess()
        answer = p.getString("answer", "voice") ?: "voice"
        by = p.getString("by", "auto") ?: "auto"
    }

    /** Arabic where the phone, or the place it is in, speaks it. */
    private fun guess(): String {
        val langs = android.content.res.Resources.getSystem().configuration.locales
        val arabic = (0 until langs.size()).any { langs[it].language == "ar" } ||
            java.util.TimeZone.getDefault().id in listOf("Asia/Baghdad", "Asia/Riyadh", "Asia/Kuwait", "Asia/Dubai", "Asia/Qatar", "Asia/Amman", "Asia/Beirut", "Asia/Damascus", "Asia/Bahrain", "Asia/Muscat", "Asia/Aden", "Africa/Cairo")
        return if (arabic) "ar" else "en"
    }

    fun save(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE).edit().putString("lang", lang).putString("answer", answer).putString("by", by).apply()
}

/**
 * Decides when somebody has finished speaking, from the loudness of each 20 ms.
 * It measures against the room, so a fan or a quiet film doesn't count as speech.
 */
class SpeechEnd(private val quietMs: Int = 1100, private val waitMs: Int = 6000, private val mostMs: Int = 15000) {
    enum class Is { LISTENING, FINISHED, NOTHING }
    private var room = -1f
    private var at = 0
    private var loudRun = 0
    private var spokenMs = 0
    private var quiet = 0
    val spoke get() = spokenMs >= 120

    fun add(rms: Float): Is {
        at += FRAME_MS
        if (room < 0) room = rms.coerceIn(20f, 250f) // the person may already be speaking
        // follows the room down quickly and up slowly, so speech doesn't become the new silence
        room = (if (rms < room) room * 0.8f + rms * 0.2f else room * 0.998f + rms * 0.002f).coerceAtLeast(20f)
        if (rms > max(room * 2.6f, 260f)) {
            loudRun += FRAME_MS
            if (loudRun >= 60) { spokenMs += FRAME_MS; quiet = 0 }
        } else { loudRun = 0; quiet += FRAME_MS }
        return when {
            spoke && quiet >= quietMs -> Is.FINISHED
            !spoke && at >= waitMs -> Is.NOTHING
            at >= mostMs -> if (spoke) Is.FINISHED else Is.NOTHING
            else -> Is.LISTENING
        }
    }

    companion object { const val FRAME_MS = 20 }
}

/** Speaks the PC's short answers with the phone's own voice. */
object Speaker {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var next: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    private fun done() = main.post { val n = next; next = null; n?.invoke() }

    /** Starting the voice engine takes a moment, so it is done while the person is still talking. */
    fun prepare(c: Context) {
        if (tts != null) return
        tts = TextToSpeech(c.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { done() }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { done() }
            })
        }
    }

    /** [then] runs when it has been said, or right away when the phone can't say it. */
    fun say(c: Context, text: String, good: Boolean, then: () -> Unit = {}) {
        stop()
        if (VoicePrefs.answer != "silent") buzz(c, good)
        val t = tts
        if (VoicePrefs.answer != "voice" || text.isBlank() || t == null || !ready) { then(); return }
        val arabic = text.any { it in '\u0600'..'\u06FF' }
        val have = t.setLanguage(if (arabic) Locale("ar") else Locale.US)
        if (have < TextToSpeech.LANG_AVAILABLE) { then(); return }
        next = then
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "answer") != TextToSpeech.SUCCESS) done()
    }

    fun stop() { next = null; tts?.stop() }

    private fun buzz(c: Context, good: Boolean) {
        val v = c.getSystemService(Vibrator::class.java) ?: return
        v.vibrate(if (good) VibrationEffect.createOneShot(35, 120) else VibrationEffect.createWaveform(longArrayOf(0, 40, 90, 40), -1))
    }
}

/**
 * One voice command from the tap to the answer. The PC's speech recognition gets the sound as it is spoken;
 * when it can't listen (a game is running, or it isn't set up) the phone's own does. Main thread only.
 */
object VoiceTalk {
    enum class Phase { IDLE, CONNECTING, LISTENING, WORKING, THINKING, ASKING, DONE, FAILED }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    var heard by mutableStateOf("")
        private set
    var answer by mutableStateOf("")
        private set
    var steps by mutableStateOf<List<String>>(emptyList())
        private set
    /** the AI worked this one out: it can be remembered as a phrase */
    var byAi by mutableStateOf(false)
        private set
    var saved by mutableStateOf(false)
        private set
    /** why it failed: "game" can be sent again with the AI */
    var why by mutableStateOf("")
        private set
    /** 0 to 1, for the moving bars */
    var level by mutableFloatStateOf(0f)
        private set
    /** who is listening, for the small line under the title */
    var byPhone by mutableStateOf(false)
        private set
    /** the AI has to be loaded first, which takes longer */
    var waking by mutableStateOf(false)
        private set
    /** the sheet closes itself after a success */
    var close by mutableStateOf(false)

    private val main = Handler(Looper.getMainLooper())
    private var id = ""
    private var raw = JSONArray()
    @Volatile private var recording: Any? = null
    private val kept = ArrayList<String>()
    private var flowing = false
    private var recognizer: SpeechRecognizer? = null
    private var ctx: Context? = null
    private var decided = false

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Opens the listening sheet over whatever is on the screen. */
    fun open(c: Context) {
        val front = App.visible > 0
        if (!front && !Settings.canDrawOverlays(c)) {
            // Android only lets an app come forward by itself with this permission
            Toast.makeText(c, "Allow \"Appear on top\" for PC Ultimate Controller to start voice commands with a gesture", Toast.LENGTH_LONG).show()
            return
        }
        c.startActivity(Intent(c, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun send(t: String, fill: JSONObject.() -> Unit = {}) = PcClient.sendRaw(JSONObject().put("t", t).put("id", id).apply(fill))
    private fun later(ms: Long, forId: String = id, what: () -> Unit) { main.postDelayed({ if (id == forId) what() }, ms) }

    fun start(c: Context, again: Boolean = false) {
        ctx = c.applicationContext
        VoicePrefs.load(c)
        Speaker.stop(); Speaker.prepare(c)
        stopEars()
        main.removeCallbacksAndMessages(null)
        if (!again) {
            id = UUID.randomUUID().toString().take(12)
            heard = ""; answer = ""; steps = emptyList(); byAi = false; saved = false; why = ""; close = false; raw = JSONArray()
        }
        listenSoon(16)
    }

    private fun listenSoon(tries: Int) {
        when {
            PcClient.connected && !PcState.canVoice -> fail("Update the app on your PC first")
            PcClient.connected -> listen()
            tries > 0 -> {
                phase = Phase.CONNECTING
                if (tries == 16) PcClient.connect()
                later(400) { listenSoon(tries - 1) }
            }
            else -> fail("Can't reach your PC")
        }
    }

    private fun listen() {
        val asking = phase == Phase.ASKING
        level = 0f; decided = false; kept.clear(); flowing = false
        val phoneFirst = VoicePrefs.by == "phone" || (VoicePc.known && (!VoicePc.ready || !VoicePc.ai || VoicePc.game.isNotEmpty()))
        byPhone = phoneFirst
        if (!asking) phase = Phase.LISTENING
        PhoneMic.borrow()
        // recording starts at once, so the first word isn't lost while the PC answers
        if (!phoneFirst) record()
        send("voice_start") { put("lang", VoicePrefs.lang).put("by", VoicePrefs.by) }
        later(if (phoneFirst) 1500 else 2500) { if (!decided) { decided = true; stopRecording(); phoneListens() } }
    }

    /** Main thread. */
    fun onPc(j: JSONObject) {
        if (j.optString("id") != id) return
        when (j.optString("stage")) {
            "listen" -> if (!decided) {
                decided = true
                VoicePc.game = j.optString("game")
                if (j.optString("by") == "pc") {
                    byPhone = false
                    if (recording == null) record()
                    kept.forEach { s -> send("voice_audio") { put("s", s) } }
                    kept.clear(); flowing = true
                    if (recording === ENDED) end()
                } else { stopRecording(); phoneListens() }
            }
            "heard" -> { heard = j.optString("text"); phase = Phase.WORKING }
            "thinking" -> { waking = j.optBoolean("cold"); phase = Phase.THINKING }
            "ask" -> {
                heard = j.optString("text"); answer = j.optString("say"); steps = labels(j); phase = Phase.ASKING
                ctx?.let { c -> Speaker.say(c, answer, true) { if (phase == Phase.ASKING) { decided = false; listen() } } }
            }
            "done" -> {
                stopEars()
                heard = j.optString("text").ifBlank { heard }; answer = j.optString("say"); steps = labels(j)
                raw = j.optJSONArray("raw") ?: JSONArray(); byAi = j.optBoolean("ai"); phase = Phase.DONE
                ctx?.let { Speaker.say(it, answer, true) }
                later(if (byAi) 7000 else 2200) { close = true }
            }
            "fail" -> {
                if (phase == Phase.ASKING && j.optString("why") == "nothing") return // the buttons are still there
                stopEars()
                heard = j.optString("text").ifBlank { heard }; why = j.optString("why"); answer = j.optString("say"); phase = Phase.FAILED
                ctx?.let { Speaker.say(it, answer, false) }
            }
        }
    }

    private fun labels(j: JSONObject) = j.optJSONArray("steps").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) } }

    private fun fail(text: String) {
        stopEars()
        why = "phone"; answer = text; phase = Phase.FAILED
    }

    /** The person tapped "done talking". */
    fun finish() {
        if (recording != null) end() else recognizer?.stopListening()
    }

    fun yes(v: Boolean) { Speaker.stop(); stopEars(); send("voice_yes") { put("yes", v) } }

    /** The same sentence once more, with the AI although a game is running. */
    fun useAi() { phase = Phase.THINKING; send("voice_text") { put("s", heard).put("force", true) } }

    /** A sentence that was typed or picked instead of spoken. */
    fun type(c: Context, s: String) {
        ctx = c.applicationContext
        VoicePrefs.load(c); Speaker.prepare(c); stopEars(); main.removeCallbacksAndMessages(null)
        id = UUID.randomUUID().toString().take(12)
        heard = s; answer = ""; steps = emptyList(); byAi = false; saved = false; why = ""; close = false; phase = Phase.WORKING
        send("voice_text") { put("s", s) }
    }

    fun remember() {
        if (raw.length() == 0 || heard.isBlank()) return
        saved = true
        for (i in 0 until raw.length()) raw.getJSONObject(i).put("label", steps.getOrElse(i) { "" })
        VoicePc.savePhrases(VoicePc.phrases + VoicePhrase(id, listOf(heard.trim(' ', '.', '،', '؟', '?')), raw))
    }

    /** The sheet was closed. */
    fun end(leaving: Boolean) {
        if (!leaving) return
        if (phase != Phase.DONE && phase != Phase.FAILED && phase != Phase.IDLE) send("voice_cancel")
        stopEars(); main.removeCallbacksAndMessages(null)
        id = ""; phase = Phase.IDLE
        if (!close) Speaker.stop() // after a success the last word may finish
    }

    // ------------------------------------------------------------ the PC listens

    private val ENDED = Any()

    @SuppressLint("MissingPermission")
    private fun record() {
        val me = Any()
        recording = me
        Thread({
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, FRAME * 20))
                rec.startRecording()
                val ends = SpeechEnd()
                val frame = ShortArray(FRAME)
                val part = java.io.ByteArrayOutputStream()
                fun flush() {
                    if (part.size() == 0) return
                    val s = Base64.encodeToString(part.toByteArray(), Base64.NO_WRAP); part.reset()
                    main.post { if (recording === me || recording === ENDED) { if (flowing) send("voice_audio") { put("s", s) } else kept.add(s) } }
                }
                while (recording === me) {
                    var n = 0
                    while (n < FRAME) { val r = rec.read(frame, n, FRAME - n); if (r <= 0) throw IllegalStateException("read $r"); n += r }
                    var sum = 0.0
                    for (v in frame) { sum += v * v.toDouble(); part.write(v.toInt()); part.write(v.toInt() shr 8) }
                    val rms = sqrt(sum / FRAME).toFloat()
                    main.post { if (recording === me) level = level * 0.6f + (rms / 3500f).coerceIn(0f, 1f) * 0.4f }
                    if (part.size() >= FRAME * 2 * 8) flush()
                    val now = ends.add(rms)
                    if (now != SpeechEnd.Is.LISTENING) {
                        flush()
                        main.post { if (recording === me) { if (now == SpeechEnd.Is.FINISHED) end() else silent() } }
                        break
                    }
                }
            } catch (e: Exception) {
                main.post { if (recording === me) fail("Couldn't open the microphone. Another app may be using it") }
            } finally {
                rec?.release()
            }
        }, "voice").start()
    }

    private fun end() {
        level = 0f
        PhoneMic.giveBack()
        if (!flowing) { recording = ENDED; return } // the PC hasn't said yet that it listens
        recording = null; flowing = false
        if (phase != Phase.ASKING) phase = Phase.WORKING
        send("voice_end")
        val mine = heard
        later(60000) { if (phase == Phase.WORKING && heard == mine) fail("Your PC took too long to answer") }
    }

    private fun silent() {
        stopRecording()
        if (phase == Phase.ASKING) return // the buttons are still there
        send("voice_cancel")
        why = "nothing"; answer = if (VoicePrefs.lang == "en") "I didn't hear anything" else "ما سمعت شي"; phase = Phase.FAILED
    }

    private fun stopRecording() { recording = null; flowing = false; kept.clear(); level = 0f; PhoneMic.giveBack() }

    private fun stopEars() {
        stopRecording()
        recognizer?.let { try { it.cancel(); it.destroy() } catch (_: Exception) {} }
        recognizer = null
    }

    // ------------------------------------------------------------ the phone listens

    private fun phoneListens() {
        val c = ctx ?: return
        byPhone = true
        PhoneMic.borrow()
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { fail("This phone has no speech recognition. Set up the AI on your PC, or install the Google app"); return }
        val mine = id
        recognizer = SpeechRecognizer.createSpeechRecognizer(c).apply {
            setRecognitionListener(object : RecognitionListener {
                private fun live() = id == mine && recognizer === this@apply
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(db: Float) { if (live()) level = ((db + 2f) / 12f).coerceIn(0f, 1f) }
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { if (live()) { level = 0f; if (phase == Phase.LISTENING) phase = Phase.WORKING } }
                override fun onPartialResults(r: Bundle?) {
                    val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (live() && !t.isNullOrBlank() && phase != Phase.ASKING) heard = t
                }
                override fun onEvent(type: Int, p: Bundle?) {}
                override fun onResults(r: Bundle?) {
                    if (!live()) return
                    PhoneMic.giveBack()
                    val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (t.isBlank()) { silent(); return }
                    if (phase != Phase.ASKING) { heard = t; phase = Phase.WORKING }
                    send("voice_text") { put("s", t) }
                }
                override fun onError(e: Int) {
                    if (!live()) return
                    PhoneMic.giveBack()
                    when (e) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> silent()
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> fail("Speech recognition on this phone needs the internet")
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> fail("This phone can't recognise this language yet. Add it in the phone's voice typing settings")
                        else -> fail("Speech recognition on this phone stopped (error $e)")
                    }
                }
            })
            val tag = when (VoicePrefs.lang) { "en" -> "en-US"; "ar" -> "ar-IQ"; else -> Locale.getDefault().toLanguageTag() }
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag).putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.packageName))
        }
    }

    /** Only for the pictures of the screens. */
    internal fun pose(p: Phase, text: String = "", say: String = "", did: List<String> = emptyList(), ai: Boolean = false, because: String = "", loud: Float = 0f) {
        phase = p; heard = text; answer = say; steps = did; byAi = ai; why = because; level = loud; saved = false; close = false; byPhone = false
    }

    private const val RATE = 16000
    private const val FRAME = 320 // 20 ms
}

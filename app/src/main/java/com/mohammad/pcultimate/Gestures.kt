package com.mohammad.pcultimate

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * What a gesture does. [type]: media, mouse, keys (names with +), shortcut (its id), open (a website, app or command of its own, see [Shortcut]),
 * say (a sentence for the voice commands), power (lock, monitor_off, monitor_on, sleep), all on the PC, or phone.
 */
data class Command(val type: String, val value: String, val label: String) {
    /** what it opens, for "open" */
    val target get() = if (type != "open") null else try { Shortcut.fromJson(JSONObject(value)) } catch (_: Exception) { null }
    fun toJson(): JSONObject = JSONObject().put("type", type).put("value", value).put("label", label)

    companion object {
        val media = listOf("playpause" to "Play or pause", "mute" to "Mute or sound on", "volup" to "Volume up", "voldown" to "Volume down",
            "right" to "Forward 10 s", "left" to "Back 10 s", "next" to "Next", "prev" to "Previous", "fullscreen" to "Full screen")
            .map { Command("media", it.first, it.second) }
        val mouse = listOf("left" to "Click", "double" to "Double click", "right" to "Right click", "middle" to "Middle click",
            "up" to "Scroll up", "down" to "Scroll down").map { Command("mouse", it.first, it.second) }
        val keys = listOf("esc" to "Escape", "enter" to "Enter", "space" to "Space", "alt+tab" to "Switch app", "meta+d" to "Show desktop",
            "ctrl+c" to "Copy", "ctrl+v" to "Paste", "ctrl+z" to "Undo", "ctrl+w" to "Close tab", "ctrl+t" to "New tab")
            .map { Command("keys", it.first, it.second) }
        fun fromJson(o: JSONObject) = Command(o.getString("type"), o.getString("value"), o.getString("label"))

        val power = listOf("lock" to "Lock the PC", "monitor_off" to "Monitor off", "monitor_on" to "Monitor on", "sleep" to "Sleep").map { Command("power", it.first, it.second) }

        /** Something of its own to open, that needn't be a shortcut. */
        fun open(s: Shortcut) = Command("open", s.toJson(false).toString(), s.name)
        fun say(text: String) = Command("say", text, text)

        val phone = listOf(Command("phone", "voice", "Voice command"))

        private val names = mapOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Shift", "meta" to "Win", "esc" to "Esc", "pageup" to "Page up",
            "pagedown" to "Page down", "printscreen" to "PrtSc", "left" to "Left", "right" to "Right", "up" to "Up", "down" to "Down")
        fun keyName(k: String) = names[k] ?: k.replaceFirstChar { it.uppercase() }
        fun ofKeys(k: List<String>) = k.joinToString("+").let { v -> keys.firstOrNull { it.value == v } ?: Command("keys", v, k.joinToString(" + ") { keyName(it) }) }
    }
}

/** The hand of a gesture. [counts]: which fingers matter; [direction] and [facing] only when they matter. */
data class HandPose(val shape: HandShape, val counts: List<Boolean> = List(5) { true }, val direction: Float? = null, /** 1 palm, -1 back, 0 either */ val facing: Int = 0)

enum class Strict(val label: String, val room: Float, val part: Float) {
    EASY("Easy", 1.3f, 0.36f), NORMAL("Normal", 1f, 0.5f), EXACT("Exact", 0.68f, 0.72f)
}

/** One gesture: a [hand] or a [face] (what moves and how far, from 0 to 1). */
data class Gesture(
    val id: String, val name: String, val hand: HandPose? = null, val face: Map<String, Float> = emptyMap(), val command: Command? = null,
    val hold: Int = HOLD, val strict: Strict = Strict.NORMAL, val repeat: Boolean = false, val on: Boolean = true
) {
    /** Closed eyes alone would also be every blink, so they take longer. */
    val holds get() = if (face["eyeL"] != null && face["eyeR"] != null) maxOf(hold, 800) else hold

    fun toJson() = JSONObject().put("id", id).put("name", name).put("hold", hold).put("strict", strict.name).put("repeat", repeat).put("on", on).also { o ->
        hand?.let { h ->
            o.put("hand", JSONObject().put("shape", JSONArray(h.shape.v.map { it.toDouble() })).put("counts", JSONArray(h.counts)).put("facing", h.facing)
                .also { j -> h.direction?.let { j.put("direction", it.toDouble()) } })
        }
        if (face.isNotEmpty()) o.put("face", JSONObject().also { f -> face.forEach { (k, v) -> f.put(k, v.toDouble()) } })
        command?.let { o.put("command", it.toJson()) }
    }

    companion object {
        /** how long a gesture is held unless the person says otherwise, and the shortest that can be chosen (ms) */
        const val HOLD = 500
        const val SHORTEST = 100

        fun fromJson(o: JSONObject): Gesture? = try {
            val hand = o.optJSONObject("hand")?.let { h ->
                val s = h.getJSONArray("shape"); val c = h.getJSONArray("counts")
                HandPose(HandShape(FloatArray(15) { s.getDouble(it).toFloat() }), List(5) { c.getBoolean(it) },
                    if (h.has("direction")) h.getDouble("direction").toFloat() else null, h.optInt("facing"))
            }
            val face = o.optJSONObject("face")?.let { f -> f.keys().asSequence().filter { k -> FaceControl.of(k) != null }.associateWith { f.getDouble(it).toFloat() } }.orEmpty()
            Gesture(o.getString("id"), o.getString("name"), hand, face,
                o.optJSONObject("command")?.let { Command.fromJson(it) },
                o.optInt("hold", 400), Strict.entries.firstOrNull { it.name == o.optString("strict") } ?: Strict.NORMAL, o.optBoolean("repeat"), o.optBoolean("on", true))
                .takeIf { hand != null || face.isNotEmpty() }
        } catch (_: Exception) { null }
    }
}

enum class FacePart(val label: String) { EYES("Eyes"), BROWS("Brows"), MOUTH("Mouth"), HEAD("Head") }

/**
 * Something a face can do that the camera reads well enough. "Left" is the person's own left.
 * [reads]: names in Google's face model, averaged; [moves]: shapes of the virtual face; [lights]: parts of its net that light up;
 * [other]: the same on the other side; [against]: can't be done together.
 */
class FaceControl(val id: String, val label: String, val part: FacePart, val reads: List<String>, val gain: Float, val moves: List<Pair<String, Float>>,
                  val lights: List<Int>, val other: String? = null, val against: List<String> = emptyList()) {
    companion object {
        private const val BROW_L = 1; private const val BROW_R = 2; private const val EYE_L = 3; private const val EYE_R = 4
        private const val MOUTH_L = 5; private const val MOUTH_R = 6; private const val CHIN = 7; private const val SCALP = 8
        private fun both(n: String, k: Float = 1f) = listOf("${n}_L" to k, "${n}_R" to k)
        // Only what Google's model really tells apart; frowning, a jaw to the side and a wrinkled nose hardly show in it.
        val all = listOf(
            FaceControl("eyeL", "Left eye closed", FacePart.EYES, listOf("eyeBlinkLeft"), 1.35f, listOf("eyeBlink_L" to 1f), listOf(EYE_L), "eyeR", listOf("wide")),
            FaceControl("eyeR", "Right eye closed", FacePart.EYES, listOf("eyeBlinkRight"), 1.35f, listOf("eyeBlink_R" to 1f), listOf(EYE_R), "eyeL", listOf("wide")),
            FaceControl("wide", "Eyes wide open", FacePart.EYES, listOf("eyeWideLeft", "eyeWideRight"), 2f, both("eyeWide"), listOf(EYE_L, EYE_R), null, listOf("eyeL", "eyeR", "squint")),
            FaceControl("squint", "Eyes narrowed", FacePart.EYES, listOf("eyeSquintLeft", "eyeSquintRight"), 1.5f, both("eyeSquint") + both("cheekRaiser", 0.7f), listOf(EYE_L, EYE_R), null, listOf("wide")),
            FaceControl("lookL", "Look left", FacePart.EYES, listOf("eyeLookOutLeft", "eyeLookInRight"), 1.3f, listOf("eyeLookOut_L" to 1f, "eyeLookIn_R" to 1f), listOf(EYE_L, EYE_R), null, listOf("lookR")),
            FaceControl("lookR", "Look right", FacePart.EYES, listOf("eyeLookInLeft", "eyeLookOutRight"), 1.3f, listOf("eyeLookIn_L" to 1f, "eyeLookOut_R" to 1f), listOf(EYE_L, EYE_R), null, listOf("lookL")),
            FaceControl("lookU", "Look up", FacePart.EYES, listOf("eyeLookUpLeft", "eyeLookUpRight"), 1.6f, both("eyeLookUp"), listOf(EYE_L, EYE_R), null, listOf("lookD")),
            FaceControl("lookD", "Look down", FacePart.EYES, listOf("eyeLookDownLeft", "eyeLookDownRight"), 1.3f, both("eyeLookDown"), listOf(EYE_L, EYE_R), null, listOf("lookU")),
            FaceControl("browL", "Left brow up", FacePart.BROWS, listOf("browOuterUpLeft"), 1.3f, listOf("browOuterUp_L" to 1f, "browInnerUp_L" to 0.8f), listOf(BROW_L), "browR", listOf("browD")),
            FaceControl("browR", "Right brow up", FacePart.BROWS, listOf("browOuterUpRight"), 1.3f, listOf("browOuterUp_R" to 1f, "browInnerUp_R" to 0.8f), listOf(BROW_R), "browL", listOf("browD")),
            FaceControl("browD", "Brows down", FacePart.BROWS, listOf("browDownLeft", "browDownRight"), 1.4f, both("browDown"), listOf(BROW_L, BROW_R), null, listOf("browL", "browR")),
            FaceControl("open", "Mouth open", FacePart.MOUTH, listOf("jawOpen"), 1.3f, listOf("jawOpen" to 0.85f), listOf(MOUTH_L, MOUTH_R, CHIN), null, listOf("lips")),
            FaceControl("smileL", "Smile, left side", FacePart.MOUTH, listOf("mouthSmileLeft"), 1.15f, listOf("mouthSmile_L" to 1f), listOf(MOUTH_L), "smileR", listOf("kiss", "round")),
            FaceControl("smileR", "Smile, right side", FacePart.MOUTH, listOf("mouthSmileRight"), 1.15f, listOf("mouthSmile_R" to 1f), listOf(MOUTH_R), "smileL", listOf("kiss", "round")),
            FaceControl("kiss", "Kiss", FacePart.MOUTH, listOf("mouthPucker"), 1.05f, listOf("mouthPucker" to 1f), listOf(MOUTH_L, MOUTH_R), null, listOf("smileL", "smileR", "round", "lips")),
            FaceControl("round", "Round mouth, like “oh”", FacePart.MOUTH, listOf("mouthFunnel"), 1.7f, listOf("mouthFunnel" to 1f, "jawOpen" to 0.25f), listOf(MOUTH_L, MOUTH_R), null, listOf("smileL", "smileR", "kiss", "lips")),
            FaceControl("mouthL", "Mouth to the left", FacePart.MOUTH, listOf("mouthLeft"), 1.4f, listOf("mouthLeft" to 1f), listOf(MOUTH_L), null, listOf("mouthR")),
            FaceControl("mouthR", "Mouth to the right", FacePart.MOUTH, listOf("mouthRight"), 1.4f, listOf("mouthRight" to 1f), listOf(MOUTH_R), null, listOf("mouthL")),
            FaceControl("lips", "Lips pressed in", FacePart.MOUTH, listOf("mouthRollLower", "mouthRollUpper"), 1.5f, listOf("mouthRollLower" to 0.8f, "mouthRollUpper" to 0.8f), listOf(MOUTH_L, MOUTH_R), null, listOf("open", "kiss", "round")),
            FaceControl("pout", "Lower lip up", FacePart.MOUTH, listOf("mouthShrugLower"), 1.5f, listOf("mouthShrugLower" to 1f, "mouthShrugUpper" to 0.4f), listOf(MOUTH_L, MOUTH_R, CHIN), null, listOf("open")),
            FaceControl("turnL", "Turn left", FacePart.HEAD, emptyList(), 1f, emptyList(), listOf(SCALP), null, listOf("turnR")),
            FaceControl("turnR", "Turn right", FacePart.HEAD, emptyList(), 1f, emptyList(), listOf(SCALP), null, listOf("turnL")),
            FaceControl("tiltL", "Tilt to the left shoulder", FacePart.HEAD, emptyList(), 1f, emptyList(), listOf(SCALP), null, listOf("tiltR")),
            FaceControl("tiltR", "Tilt to the right shoulder", FacePart.HEAD, emptyList(), 1f, emptyList(), listOf(SCALP), null, listOf("tiltL")),
            FaceControl("headU", "Head up", FacePart.HEAD, emptyList(), 1f, emptyList(), listOf(SCALP), null, listOf("headD")),
            FaceControl("headD", "Head down", FacePart.HEAD, emptyList(), 1f, emptyList(), listOf(SCALP), null, listOf("headU")),
        )
        private val byId = all.associateBy { it.id }
        fun of(id: String) = byId[id]

        /** Degrees of the head when a control is all the way. */
        const val TURN = 38f; const val TILT = 28f; const val NOD = 26f

        /** How the virtual head stands: yaw, pitch and roll. */
        fun head(f: Map<String, Float>): FloatArray {
            fun v(k: String) = f[k] ?: 0f
            return floatArrayOf((v("turnL") - v("turnR")) * TURN, (v("headD") - v("headU")) * NOD, (v("tiltR") - v("tiltL")) * TILT)
        }

        fun with(f: Map<String, Float>, id: String, value: Float): Map<String, Float> {
            val out = LinkedHashMap(f)
            if (value < 0.05f) out.remove(id) else { out[id] = value.coerceAtMost(1f); of(id)?.against?.forEach { out.remove(it) } }
            return out
        }
    }
}

/**
 * Turns what Google's model says about a face into the controls above, measured from how this person looks when relaxed:
 * everyone's brows and lips rest somewhere else, and the phone rarely stands exactly in front.
 */
class FaceReader {
    private val rest = HashMap<String, Float>()
    private val lowest = HashMap<String, Float>()
    private var last = 0L
    private var began = 0L
    private var gone = 0L

    fun reset() { rest.clear(); lowest.clear(); last = 0L; began = 0L }

    /** ready once it has seen the relaxed face for a moment */
    var ready = false; private set

    fun next(now: Long, shapes: Map<String, Float>, head: FloatArray?): Map<String, Float> {
        if (last != 0L && now - last > 4000) reset() // someone else may sit there now
        if (began == 0L) began = now
        val dt = ((now - last).coerceIn(0, 200)) / 1000f; last = now
        val start = now - began < 700
        ready = !start
        val out = HashMap<String, Float>()
        fun follow(k: String, raw: Float, up: Float, down: Float, most: Float): Float {
            val r = rest[k]
            val n = when {
                r == null -> raw
                start -> if (most < 1f) minOf(r, raw) else r + (raw - r) * 0.2f
                raw < r -> r + (raw - r) * (1 - exp(-dt / down))
                else -> r + (raw - r) * (1 - exp(-dt / up))
            }.coerceAtMost(most)
            rest[k] = n
            return n
        }
        for (c in FaceControl.all) {
            if (c.reads.isEmpty()) continue
            var raw = 0f
            for (n in c.reads) raw += shapes[n] ?: 0f
            raw /= c.reads.size
            val r = follow(c.id, raw, 45f, 1.5f, 0.75f)
            out[c.id] = ((raw - r) / (1 - r) * c.gain).coerceIn(0f, 1f)
        }
        if (head != null) {
            val yaw = head[0] - follow("yaw", head[0], 20f, 20f, 999f); val pitch = head[1] - follow("pitch", head[1], 20f, 20f, 999f)
            val roll = head[2] - follow("roll", head[2], 20f, 20f, 999f)
            fun put(plus: String, minus: String, v: Float, all: Float) {
                out[plus] = (v / all).coerceIn(0f, 1f); out[minus] = (-v / all).coerceIn(0f, 1f)
            }
            put("turnL", "turnR", yaw, FaceControl.TURN); put("headD", "headU", pitch, FaceControl.NOD); put("tiltR", "tiltL", roll, FaceControl.TILT)
        }
        return out
    }

    companion object {
        /** Yaw, pitch and roll in degrees from the model's 4 by 4 matrix, whichever way it is written down. */
        fun head(m: FloatArray): FloatArray? {
            if (m.size != 16) return null
            val columns = abs(m[3]) + abs(m[7]) + abs(m[11]) < 1e-3f
            fun at(r: Int, c: Int) = if (columns) m[c * 4 + r] else m[r * 4 + c]
            val s = FloatArray(3) { c -> maxOf(sqrt(at(0, c) * at(0, c) + at(1, c) * at(1, c) + at(2, c) * at(2, c)), 1e-6f) }
            val deg = 180 / Math.PI.toFloat()
            return floatArrayOf(asin((at(0, 2) / s[2]).coerceIn(-1f, 1f)) * deg, atan2(-at(1, 2) / s[2], at(2, 2) / s[2]) * deg, atan2(-at(0, 1) / s[1], at(0, 0) / s[0]) * deg)
        }

        /** What was meant when a face was copied: the clear movements, without the small ones that always come along. */
        fun meant(f: Map<String, Float>): Map<String, Float> {
            val m = HashMap(f.filterValues { it >= 0.22f })
            fun v(k: String) = f[k] ?: 0f
            fun drop(vararg k: String) = k.forEach { m.remove(it) }
            for (c in FaceControl.all) c.other?.let { o -> if (v(c.id) < v(o) * 0.55f) m.remove(c.id) }
            if (m.containsKey("eyeL") || m.containsKey("eyeR")) drop("squint", "wide", "lookL", "lookR", "lookU", "lookD")
            if (m.containsKey("smileL") || m.containsKey("smileR")) { drop("squint"); if (maxOf(v("mouthL"), v("mouthR")) < maxOf(v("smileL"), v("smileR"))) drop("mouthL", "mouthR") }
            if (maxOf(v("headU"), v("headD"), v("turnL"), v("turnR")) > 0.3f) drop("lookL", "lookR", "lookU", "lookD")
            if (v("browL") + v("browR") > 0.4f) drop("wide")
            for ((a, b) in listOf("kiss" to "round", "lips" to "pout", "mouthL" to "mouthR", "browL" to "browD")) if (v(a) >= v(b)) m.remove(b) else m.remove(a)
            // what moved most is what it is about
            val top = m.values.maxOrNull() ?: return emptyMap()
            return m.filterValues { it >= top * 0.4f }
        }
    }
}

object Match {
    private fun over(d: Float, room: Float) = d / room

    /**
     * How well a hand fits, finger by finger (thumb first), then direction and side: up to 1 is good enough.
     * [target] is the virtual hand read the same way as a real one.
     */
    fun hand(p: HandPose, target: HandRead, live: HandRead, strict: Strict): FloatArray {
        val out = FloatArray(7); val k = strict.room
        val a = target.shape; val b = live.shape
        fun fold(s: HandShape, f: Int) = s.fold(f).coerceIn(12f, 130f)
        for (f in 0..4) if (p.counts[f]) {
            out[f] = if (f == 0) maxOf(over(abs(a.fold(0) - b.fold(0)).coerceAtMost(90f), 34f * k), over(abs(a[0, 1] - b[0, 1]), 46f * k))
                else maxOf(over(abs(fold(a, f) - fold(b, f)), 42f * k), over(abs(a[f, 2].coerceIn(10f, 85f) - b[f, 2].coerceIn(10f, 85f)), 52f * k))
        }
        // every finger a little off is another gesture too
        val four = (1..4).filter { p.counts[it] }
        if (four.size > 1) {
            val off = four.map { abs(fold(a, it) - fold(b, it)) }
            val o = over(off.average().toFloat(), 25f * k); val most = four[off.indexOf(off.max())]
            out[most] = maxOf(out[most], o)
        }
        // together or apart shows only between straight fingers
        for (f in 1..3) if (p.counts[f] && p.counts[f + 1] && maxOf(a.fold(f), a.fold(f + 1), b.fold(f), b.fold(f + 1)) < 70f) {
            val o = over(abs((a[f, 1] - a[f + 1, 1]) - (b[f, 1] - b[f + 1, 1])), (if (f == 3) 26f else 15f) * k)
            out[f] = maxOf(out[f], o); out[f + 1] = maxOf(out[f + 1], o)
        }
        // the thumb on a finger, or clearly not on it
        if (p.counts[0]) for (f in 1..4) if (p.counts[f]) {
            val t = target.touch[f - 1]; val l = live.touch[f - 1]
            // over a closed hand the thumb is near every tip anyway
            val o = if (t < 0.36f && a.fold(f) < 125f) { if (l < 0.42f) out[0].coerceAtMost(0.9f) else over(l - 0.2f, 0.24f * k) }
                else if (t > 0.65f && l < 0.36f && b.fold(f) in 45f..125f) over(t - l, 0.25f) else continue
            if (t < 0.36f) { out[0] = o; if (o > 1) out[f] = maxOf(out[f], o) } else out[0] = maxOf(out[0], o)
        }
        p.direction?.let { out[5] = over(HandRig.between(it, live.direction), 42f * k) }
        if (p.facing != 0) out[6] = if (live.facing * p.facing > 0.05f) 0f else 2f
        return out
    }

    /** 1 or more: the face does it. */
    fun face(want: Map<String, Float>, live: Map<String, Float>, strict: Strict): Float {
        if (want.isEmpty()) return 0f
        var worst = Float.MAX_VALUE
        for ((k, t) in want) {
            val v = live[k] ?: 0f
            var s = v / maxOf(t * strict.part, 0.15f)
            if (strict == Strict.EXACT && v > t + 0.28f) s = minOf(s, 0.8f)
            // one eye, brow or corner of the mouth: the other one has to stay clearly behind
            val other = FaceControl.of(k)?.other
            if (other != null && other !in want && (live[other] ?: 0f) > v * 0.62f) s = minOf(s, 0.8f)
            worst = minOf(worst, s)
        }
        return worst
    }
}

/** Follows the person's own gestures; one hand and one face at a time. */
class OwnGestures(private val rig: HandRig) {
    private class Follow { var id: String? = null; var since = 0L; var seen = 0L; var fired = false; var next = 0L }
    private val hand = Follow()
    private val face = Follow()
    private val targets = HashMap<HandShape, HandRead>()

    /** the hand is making one of the person's own gestures: the built-in ones wait */
    val busy get() = hand.id != null

    fun target(s: HandShape) = targets.getOrPut(s) { if (targets.size > 200) targets.clear(); HandRig.read(rig.pose(s).landmarks) }

    fun next(now: Long, list: List<Gesture>, h: HandRead?, f: Map<String, Float>?): List<Gesture> {
        val out = ArrayList<Gesture>(1)
        var best: Gesture? = null; var how = 1f
        if (h != null) for (g in list) if (g.on && g.command != null && g.hand != null) {
            val worst = Match.hand(g.hand, target(g.hand.shape), h, g.strict).max() / if (hand.id == g.id) 1.15f else 1f
            if (worst < how) { how = worst; best = g }
        }
        step(now, hand, best, list, 130, out)
        best = null; how = 0f
        if (f != null) for (g in list) if (g.on && g.command != null && g.face.isNotEmpty()) {
            val s = Match.face(g.face, f, g.strict) * if (face.id == g.id) 1.2f else 1f
            // several fit: the one that asks for more is meant
            if (s >= 1f && g.face.size + minOf(s, 3f) / 4 > how) { how = g.face.size + minOf(s, 3f) / 4; best = g }
        }
        step(now, face, best, list, 160, out)
        return out
    }

    private fun step(now: Long, s: Follow, g: Gesture?, list: List<Gesture>, gap: Long, out: MutableList<Gesture>) {
        if (g == null) { if (s.id != null && now - s.seen > gap) s.id = null; return }
        if (g.id != s.id) {
            // a moment of something else in between doesn't count
            if (s.id != null && now - s.seen <= 60 && list.any { it.id == s.id }) return
            s.id = g.id; s.since = now; s.fired = false
        }
        s.seen = now
        if (!s.fired && now - s.since >= g.holds) { s.fired = true; s.next = now + 450; out.add(g) }
        else if (s.fired && g.repeat && now >= s.next) { s.next = now + 200; out.add(g) }
    }
}

/** What can be set on a built-in gesture. [does]: null where it does what it always did. */
data class Tune(val hold: Int, val every: Int, val speed: Float, val strict: Strict, val does: List<Command?>) {
    fun toJson(): JSONObject = JSONObject().put("hold", hold).put("every", every).put("speed", speed.toDouble()).put("strict", strict.name)
        .put("does", JSONArray(does.map { it?.toJson() ?: JSONObject.NULL }))

    companion object {
        fun fromJson(o: JSONObject, d: Tune) = try {
            val a = o.optJSONArray("does")
            Tune(o.optInt("hold", d.hold).coerceIn(Gesture.SHORTEST, 3000), o.optInt("every", d.every), o.optDouble("speed", d.speed.toDouble()).toFloat().coerceIn(0.25f, 3f),
                Strict.entries.firstOrNull { it.name == o.optString("strict") } ?: d.strict, d.does.indices.map { i -> a?.optJSONObject(i)?.let { Command.fromJson(it) } })
        } catch (_: Exception) { d }
    }
}

/**
 * The gestures that come with the app. What each one does, how long it is held and how exact it has to be can be set ([Tune]).
 * [parts]: what it does, one for each direction it knows. [hold]: ms, 0 when it works while it lasts; [every]: ms between repeats, 0 when it doesn't.
 */
class BuiltIn(val id: String, val name: String, val how: String, val hand: HandPose, val hold: Int, val parts: List<Pair<String, Command>> = emptyList(),
              val every: Int = 0, val speeds: Boolean = false) {
    val normal = Tune(hold, every, 1f, Strict.NORMAL, parts.map { null })

    companion object {
        fun of(id: String) = all.first { it.id == id }
        private fun media(v: String) = Command.media.first { it.value == v }
        val PINCH_INDEX = HandShape(floatArrayOf(19f, 40f, 15f, 48f, 8f, 54f, 3f, 0f, 8f, 3f, -5f, 8f, 5f, -13f, 8f))
        val PINCH_MIDDLE = HandShape(floatArrayOf(10f, 37f, 18f, 5f, 5f, 8f, 51f, 12f, 54f, 3f, -5f, 8f, 5f, -13f, 8f))
        private fun h(up: String, direction: Float? = null, change: (HandShape) -> HandShape = { it }) = HandPose(change(HandShape.of(up)), direction = direction)
        private val thumb: (HandShape) -> HandShape = { it.with(0, 0, 32f).with(0, 1, 8f).with(0, 2, -25f) }
        val all = listOf(
            BuiltIn("move", "Move the pointer", "Index finger up, the others closed. Move your hand.", h("01000"), 0, speeds = true),
            BuiltIn("click", "Click and drag", "Touch thumb and index finger together. Keep them together and move to drag.", h("11111") { PINCH_INDEX }, 100, listOf("" to Command.mouse[0]), speeds = true),
            BuiltIn("right", "Right click", "Touch thumb and middle finger together.", h("11111") { PINCH_MIDDLE }, 100, listOf("" to Command.mouse[2])),
            BuiltIn("scroll", "Scroll", "Index and middle finger up. Move them up or down.", h("01100"), 0, speeds = true),
            BuiltIn("play", "Play or pause", "Open palm, still for a moment.", h("11111"), 500, listOf("" to media("playpause"))),
            BuiltIn("skip", "Forward or back", "Fist with the thumb out, pointing right or left. Keep it for more.", h("10000", null, thumb), 500, listOf("Thumb to the right" to media("right"), "Thumb to the left" to media("left")), 900),
            BuiltIn("full", "Full screen", "Make a fist for a moment, then open it.", h("00000"), 500, listOf("" to media("fullscreen"))),
            BuiltIn("volume", "Volume", "Fist with the thumb up or down, as long as you hold it.", h("10000", -90f, thumb), 500, listOf("Thumb up" to media("volup"), "Thumb down" to media("voldown")), 200),
            BuiltIn("mute", "Mute or sound on", "Index finger on your lips for a moment, like “shh”.", h("01000"), 500, listOf("" to media("mute"))),
        )

        fun of(a: HandAction) = when (a) {
            is HandAction.Move -> "move"
            HandAction.Press, HandAction.Release, HandAction.Drag -> "click"
            HandAction.RightClick -> "right"
            is HandAction.Scroll -> "scroll"
            HandAction.PlayPause -> "play"
            HandAction.Forward, HandAction.Back -> "skip"
            HandAction.FullScreen -> "full"
            HandAction.VolumeUp, HandAction.VolumeDown -> "volume"
            HandAction.Mute -> "mute"
        }

        /** which of its [parts] an action is */
        fun part(a: HandAction) = if (a == HandAction.Back || a == HandAction.VolumeDown) 1 else 0
    }
}

/** The person's gestures, kept on this phone. */
object GestureStore {
    var list by mutableStateOf(emptyList<Gesture>()); private set
    /** built-in gestures that are switched off */
    var off by mutableStateOf(emptySet<String>()); private set
    /** what was changed about the built-in ones */
    var tunes by mutableStateOf(emptyMap<String, Tune>()); private set
    fun tune(id: String) = tunes[id] ?: BuiltIn.of(id).normal
    /** what the person chose for a built-in gesture instead of what it always did, or null */
    fun instead(a: HandAction): Command? = tunes[BuiltIn.of(a)]?.does?.getOrNull(BuiltIn.part(a))
    private var loaded = false

    private fun file(c: Context) = File(c.filesDir, "gestures.json")

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        try {
            val o = JSONObject(file(c).readText())
            val a = o.getJSONArray("gestures")
            list = (0 until a.length()).mapNotNull { Gesture.fromJson(a.getJSONObject(it)) }
            off = o.optJSONArray("off")?.let { x -> (0 until x.length()).map { x.getString(it) }.toSet() }.orEmpty()
            tunes = o.optJSONObject("tunes")?.let { t -> BuiltIn.all.filter { t.has(it.id) }.associate { it.id to Tune.fromJson(t.getJSONObject(it.id), it.normal) } }.orEmpty()
        } catch (_: Exception) { /* none yet */ }
    }

    private fun write(c: Context) {
        val o = JSONObject().put("gestures", JSONArray(list.map { it.toJson() })).put("off", JSONArray(off.toList()))
            .put("tunes", JSONObject().also { t -> tunes.forEach { (k, v) -> t.put(k, v.toJson()) } })
        try {
            val t = File(c.filesDir, "gestures.json.new")
            t.writeText(o.toString()); t.renameTo(file(c))
        } catch (e: Exception) { android.util.Log.e("Gestures", "not saved", e) }
    }

    fun put(c: Context, g: Gesture) { list = if (list.any { it.id == g.id }) list.map { if (it.id == g.id) g else it } else list + g; write(c) }
    fun remove(c: Context, id: String) { list = list.filter { it.id != id }; write(c) }
    fun switch(c: Context, id: String, on: Boolean) { off = if (on) off - id else off + id; write(c) }
    fun builtInBack(c: Context) { off = emptySet(); write(c) }
    fun tune(c: Context, id: String, t: Tune) { tunes = if (t == BuiltIn.of(id).normal) tunes - id else tunes + (id to t); write(c) }
    fun newId() = "g" + System.currentTimeMillis().toString(36)
}

/** Sends what a gesture stands for to the PC. */
object CommandRunner {
    fun run(c: Command) {
        when (c.type) {
            "media" -> PcClient.media(c.value)
            "mouse" -> when (c.value) {
                "double" -> { PcClient.click("left"); PcClient.click("left") }
                "up" -> PcClient.scroll(3)
                "down" -> PcClient.scroll(-3)
                else -> PcClient.click(c.value)
            }
            "keys" -> PcClient.combo(c.value.split("+"))
            "shortcut" -> PcClient.shortcut(c.value)
            "open" -> c.target?.let { PcClient.testShortcut(it) }
            "say" -> PcClient.sendRaw(JSONObject().put("t", "voice_text").put("id", "gesture").put("s", c.value))
            "power" -> PcClient.sendRaw(JSONObject().put("t", "power").put("a", c.value))
            "phone" -> PcClient.app?.let { VoiceTalk.open(it) }
        }
    }
}

/**
 * Copies a gesture from the camera: waits until the hand or face keeps still, then takes the average.
 * The first moment is for getting ready.
 */
class Copier(private val face: Boolean) {
    private class Moment(val at: Long, val v: FloatArray, val hand: HandRead?, val keys: Set<String>)
    private val kept = ArrayDeque<Moment>()
    private var first = 0L
    /** 0 to 1, how long it kept still */
    var progress = 0f; private set

    /** A finished hand or face, or null when it isn't one yet. */
    fun hand(now: Long, h: HandRead?): HandPose? {
        if (h == null) { lost(now); return null }
        val v = h.shape.v + floatArrayOf(h.direction)
        val still = keep(now, Moment(now, v, h, emptySet()), 1600) { a, b ->
            (0..4).all { f -> abs(HandShape(a).fold(f) - HandShape(b).fold(f)) < 20f } && HandRig.between(a[15], b[15]) < 14f }
        if (!still) return null
        val n = kept.size.toFloat(); val s = FloatArray(15); var x = 0f; var y = 0f; var palm = 0f
        for (m in kept) { for (i in 0..14) s[i] += m.v[i] / n; val d = m.v[15] * Turn.RAD; x += kotlin.math.sin(d); y += kotlin.math.cos(d); palm += m.hand!!.facing }
        return HandPose(HandShape(s).limited(), direction = atan2(x, y) * 180 / Math.PI.toFloat(), facing = if (palm > 0) 1 else -1)
    }

    fun face(now: Long, f: Map<String, Float>?, ready: Boolean): Map<String, Float>? {
        if (f == null || !ready) { lost(now); return null }
        val meant = FaceReader.meant(f)
        if (meant.isEmpty()) { kept.clear(); progress = 0f; return null }
        val ids = FaceControl.all
        val still = keep(now, Moment(now, FloatArray(ids.size) { f[ids[it].id] ?: 0f }, null, meant.keys), 0) { a, b -> a.indices.all { abs(a[it] - b[it]) < 0.3f } }
        if (!still) return null
        val n = kept.size
        val often = ids.filter { c -> kept.count { c.id in it.keys } > n / 2 }
        return often.associate { c -> val i = ids.indexOf(c); c.id to (kept.sumOf { it.v[i].toDouble() } / n).toFloat().coerceIn(0.15f, 1f) }.takeIf { it.isNotEmpty() }
    }

    private fun lost(now: Long) { if (kept.isNotEmpty() && now - kept.last().at > 200) { kept.clear(); progress = 0f } }

    private fun keep(now: Long, m: Moment, ready: Long, same: (FloatArray, FloatArray) -> Boolean): Boolean {
        if (first == 0L) first = now
        if (now - first < ready) return false
        kept.addLast(m)
        while (kept.size > 1 && !kept.all { same(it.v, m.v) }) kept.removeFirst()
        progress = ((now - kept.first().at) / STILL.toFloat()).coerceAtMost(1f)
        return progress >= 1f && kept.size >= 5
    }

    private companion object { const val STILL = 900L }
}

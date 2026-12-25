package com.mohammad.pcultimate

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** What the hand asks for. */
sealed interface HandAction {
    /** pointer, in pixels at normal touchpad speed */
    data class Move(val dx: Float, val dy: Float) : HandAction
    /** wheel notches; down is positive, the way the hand moved */
    data class Scroll(val steps: Int) : HandAction
    /** left button down and up again: a quick one is a click, moving in between drags */
    data object Press : HandAction
    data object Release : HandAction
    data object Drag : HandAction
    data object RightClick : HandAction
    data object PlayPause : HandAction
    data object VolumeUp : HandAction
    data object VolumeDown : HandAction
    data object Forward : HandAction
    data object Back : HandAction
    data object FullScreen : HandAction
    data object Mute : HandAction
}

object HandLogic {
    /** The 21 joints of a hand and the lines between them (wrist 0, then four per finger from the thumb on). */
    val lines = listOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4,
        0 to 5, 5 to 6, 6 to 7, 7 to 8,
        5 to 9, 9 to 10, 10 to 11, 11 to 12,
        9 to 13, 13 to 14, 14 to 15, 15 to 16,
        13 to 17, 17 to 18, 18 to 19, 19 to 20, 0 to 17,
    )

    /**
     * Joints (x, y, x, y… from 0 to 1) found in a picture that was turned [turned] degrees clockwise, moved to
     * where they are in the preview, which is always turned [shown] degrees and [mirror]ed for the front camera.
     */
    fun toPreview(joints: FloatArray, turned: Int, shown: Int, mirror: Boolean): FloatArray {
        val steps = ((shown - turned) / 90 + 8) % 4
        val out = FloatArray(joints.size)
        for (i in joints.indices step 2) {
            var x = joints[i]; var y = joints[i + 1]
            repeat(steps) { val old = x; x = 1 - y; y = old }
            out[i] = if (mirror) 1 - x else x
            out[i + 1] = y
        }
        return out
    }

    /** The picture size for finding hands: same shape as the video, big enough to follow a hand across the room exactly. */
    fun size(sizes: List<Pair<Int, Int>>, width: Int, height: Int): Pair<Int, Int> =
        sizes.filter { (w, h) -> h in 720..height && Math.abs(w / h.toFloat() - width / height.toFloat()) < 0.02f }
            .minByOrNull { it.second } ?: (width to height)

    /** Camera picture (YUV) to upright ARGB, every [step]th pixel. [out] holds (w/step)*(h/step) pixels. */
    fun upright(
        ys: ByteArray, us: ByteArray, vs: ByteArray, w: Int, h: Int, yRow: Int, yPixel: Int, uvRow: Int, uvPixel: Int,
        turn: Int, step: Int, out: IntArray
    ) {
        val sw = w / step; val sh = h / step
        val outW = if (turn % 180 == 0) sw else sh
        for (j in 0 until sh) for (i in 0 until sw) {
            val px = i * step; val py = j * step
            val y = ys[py * yRow + px * yPixel].toInt() and 0xFF
            val at = (py / 2) * uvRow + (px / 2) * uvPixel
            val u = (us[at].toInt() and 0xFF) - 128
            val v = (vs[at].toInt() and 0xFF) - 128
            val r = (y + (1436 * v shr 10)).coerceIn(0, 255)
            val g = (y - (352 * u + 731 * v shr 10)).coerceIn(0, 255)
            val b = (y + (1815 * u shr 10)).coerceIn(0, 255)
            val to = when (turn) {
                90 -> i * outW + (sh - 1 - j)
                180 -> (sh - 1 - j) * outW + (sw - 1 - i)
                270 -> (sw - 1 - i) * outW + j
                else -> j * outW + i
            }
            out[to] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

/** Takes the trembling out of a moving point: calm when slow, quick when fast (the "one euro" filter). */
private class Steady {
    private var last = 0f
    private var speed = 0f
    private var fresh = true
    fun reset() { fresh = true; speed = 0f }
    fun next(v: Float, dt: Float): Float {
        if (fresh) { fresh = false; last = v; return v }
        fun part(cutoff: Float) = 1f / (1f + 1f / (2f * PI.toFloat() * cutoff * dt))
        speed += ((v - last) / dt - speed) * part(1.5f)
        last += (v - last) * part(0.8f + 3.5f * abs(speed))
        return last
    }
}

/**
 * Turns what the hand does into actions. A pose has to be held for a moment, so passing movements do nothing.
 *
 * index finger alone: pointer; thumb and index together: left button; thumb and middle: right click;
 * index and middle: scroll; open palm held still: play or pause; fist, then open: full screen;
 * fist with the thumb out, up or down: volume, right or left: skip; index finger on the lips: mute.
 *
 * Distances are in hand lengths (wrist to middle knuckle), so it works the same near and far. The limits
 * come from several thousand recorded hands (see HandLogicTest).
 */
class HandCommands(/** what the person set for each built-in gesture */ private val tune: (String) -> Tune = { BuiltIn.of(it).normal }) {
    private enum class Pose { NONE, POINT, PINCH, RIGHT, SCROLL, PALM, FIST, UP, DOWN, THUMB_RIGHT, THUMB_LEFT, HUSH }

    private var pose = Pose.NONE
    private var since = 0L
    private var seen = 0L
    private var next = Pose.NONE
    private var nextSince = 0L
    private var fired = false
    private var step = 0L

    private var openAt = NEVER
    private var openMiddleAt = NEVER
    private var pointAt = NEVER
    private var fistAt = NEVER
    /** the palm already did something, or another gesture opened into one: it has to go away before it counts again */
    private var palmUsed = false
    private var lips: Mouth? = null
    private var lipsAt = NEVER
    private var hushAt = NEVER
    private var hushUsed = false
    /** a finger points up: it may be on its way to the mouth */
    var fingerUp = false; private set
    private var holdSince = NEVER
    private var holdX = 0f
    private var holdY = 0f

    private var length = 0f
    private var lastSeen = 0L
    private val knuckles = Follower()
    private val tips = Follower()
    private var pressed = false
    private var dragging = false
    private var pinchX = 0f
    private var pinchY = 0f
    private var wheel = 0f

    /** Adds up the movement of a point, in hand lengths. A hand that seems to grow or shrink doesn't move it. */
    private class Follower {
        private val steadyX = Steady()
        private val steadyY = Steady()
        private var rawX = 0f
        private var rawY = 0f
        private var fresh = true
        var x = 0f; private set
        var y = 0f; private set
        var dx = 0f; private set
        var dy = 0f; private set
        private var sumX = 0f
        private var sumY = 0f

        fun reset() { fresh = true; steadyX.reset(); steadyY.reset(); sumX = 0f; sumY = 0f; x = 0f; y = 0f; dx = 0f; dy = 0f }
        fun next(px: Float, py: Float, length: Float, dt: Float) {
            if (!fresh) { sumX += (px - rawX) / length; sumY += (py - rawY) / length }
            fresh = false; rawX = px; rawY = py
            val nx = steadyX.next(sumX, dt); val ny = steadyY.next(sumY, dt)
            dx = nx - x; dy = ny - y; x = nx; y = ny
        }
    }

    /**
     * For each picture. [j]: joints, null when there is no hand. [aspect]: picture width / height.
     * [gesture]: what the model calls it. [mirror]: right in the picture is left for the person (front camera).
     * [world]: the joints in space (x, y, z…), when known. [mouth]: when a face was found.
     * [wait]: the hand is making one of the person's own gestures, which come first.
     */
    fun next(now: Long, j: FloatArray?, aspect: Float, gesture: String, score: Float, mirror: Boolean = false, world: FloatArray? = null, mouth: Mouth? = null, wait: Boolean = false): List<HandAction> {
        val out = ArrayList<HandAction>(2)
        // the hand can hide the face; the mouth is still about where it was
        if (mouth != null) { lips = mouth; lipsAt = now } else if (now - lipsAt > 1000) lips = null
        if (j == null) {
            fingerUp = false
            change(now, Pose.NONE, false, out)
            if (now - lastSeen > GAP) forget()
            return out
        }
        val hand = Hand(j, aspect, world)
        length = if (length == 0f) hand.length else length + (hand.length - length) * 0.08f
        val dt = ((now - lastSeen).coerceIn(5, 100)) / 1000f
        lastSeen = now
        val side = aspect * (if (mirror) -1 else 1)
        // the knuckles stay put while the fingers close for a click; the finger tips don't
        knuckles.next((j[10] + j[18] + j[26] + j[34]) / 4 * side, (j[11] + j[19] + j[27] + j[35]) / 4, length, dt)
        // scrolling is often done with the fingers only
        tips.next((j[16] + j[24]) / 2 * side, (j[17] + j[25]) / 2, length, dt)

        val fast = hypot(knuckles.dx, knuckles.dy) / dt > 2.5f
        val straight = hand.up(8) && !hand.up(12, 45f)
        fingerUp = straight && abs(atan2((j[16] - j[10]) * aspect, j[11] - j[17])) < 0.9f
        val onLips = straight && !pressed && lips?.hushed(j, aspect, hand.length) == true
        if (now - hushAt > 700) hushUsed = false
        if (onLips && !wait) hushAt = now
        val p = if (wait) Pose.NONE else if (onLips && (pose == Pose.HUSH || hypot(knuckles.dx, knuckles.dy) / dt < 1.2f)) Pose.HUSH
            else see(now, hand, gesture, score, mirror, fast)
        change(now, p, true, out)
        // only while the pose is really there in this picture
        if (p != pose) return out
        val held = now - since
        when (pose) {
            Pose.POINT -> { pointAt = now; if (held >= 80 && hand.gap(8) > 0.42f) move(dt, tune("move").speed, out) }
            Pose.PINCH -> {
                if (!pressed && !fired && held >= tune("click").hold - EARLY) {
                    fired = true; pressed = true; dragging = false; palmUsed = true
                    pinchX = knuckles.x; pinchY = knuckles.y
                    out.add(HandAction.Press)
                } else if (pressed) {
                    if (!dragging && hypot(knuckles.x - pinchX, knuckles.y - pinchY) > 0.15f) { dragging = true; out.add(HandAction.Drag) }
                    if (dragging) move(dt, tune("click").speed, out)
                }
            }
            Pose.RIGHT -> if (!fired && held >= tune("right").hold - EARLY) { fired = true; palmUsed = true; out.add(HandAction.RightClick) }
            Pose.SCROLL -> if (held >= 80) {
                wheel += tips.dy / NOTCH * tune("scroll").speed
                val n = wheel.toInt()
                if (n != 0) { wheel -= n; out.add(HandAction.Scroll(n)) }
            }
            Pose.PALM -> palm(now, held, out)
            Pose.FIST -> if (held >= tune("full").hold) fistAt = now
            Pose.UP -> hold(now, held, tune("volume"), HandAction.VolumeUp, out)
            Pose.DOWN -> hold(now, held, tune("volume"), HandAction.VolumeDown, out)
            Pose.THUMB_RIGHT -> hold(now, held, tune("skip"), HandAction.Forward, out)
            Pose.THUMB_LEFT -> hold(now, held, tune("skip"), HandAction.Back, out)
            // once; the finger has to leave the lips before it counts again
            Pose.HUSH -> if (held >= tune("mute").hold && !hushUsed) { hushUsed = true; palmUsed = true; out.add(HandAction.Mute) }
            Pose.NONE -> {}
        }
        return out
    }

    /** After a moment, and again every so often while it lasts. */
    private fun hold(now: Long, held: Long, t: Tune, what: HandAction, out: MutableList<HandAction>) {
        if (held < t.hold || (fired && (t.every == 0 || now < step))) return
        fired = true; step = now + t.every; palmUsed = true
        out.add(what)
    }

    private fun palm(now: Long, held: Long, out: MutableList<HandAction>) {
        if (held < 60) return
        if (now - fistAt < 900) {
            fistAt = NEVER; palmUsed = true
            out.add(HandAction.FullScreen)
            return
        }
        // it has to stay where it is; a palm that wanders starts again
        if (holdSince < since || hypot(knuckles.x - holdX, knuckles.y - holdY) > 0.35f) {
            holdSince = now; holdX = knuckles.x; holdY = knuckles.y
        } else if (!palmUsed && now - holdSince >= tune("play").hold) { palmUsed = true; out.add(HandAction.PlayPause) }
    }

    private fun move(dt: Float, speed: Float, out: MutableList<HandAction>) {
        val dx = knuckles.dx; val dy = knuckles.dy
        val far = hypot(dx, dy)
        if (far < 0.001f) return
        // slow for aiming at small buttons, fast for crossing the screen
        val gain = (240f + 560f * minOf(far / dt, 3f)) * speed
        out.add(HandAction.Move(dx * gain, dy * gain))
    }

    /** Takes over the new pose once it is certain. */
    private fun change(now: Long, p: Pose, hand: Boolean, out: MutableList<HandAction>) {
        if (p == pose) { seen = now; next = p; return }
        if (p != next) { next = p; nextSince = now }
        val sure = when {
            pose == Pose.NONE -> true
            // a missed picture or two don't interrupt; fingers seen opening do, so a double click works
            p == Pose.NONE && !(hand && (pose == Pose.PINCH || pose == Pose.RIGHT)) -> now - seen >= GAP
            else -> now - nextSince >= 30
        }
        if (!sure) return
        if (pressed) { pressed = false; dragging = false; out.add(HandAction.Release) }
        if (p == Pose.POINT || p == Pose.SCROLL || (p == Pose.NONE && !hand)) palmUsed = false
        if (p != Pose.PALM && p != Pose.NONE && p != Pose.FIST) fistAt = NEVER
        pose = p; since = if (p == Pose.NONE) now else nextSince; seen = now; fired = false; wheel = 0f
    }

    private fun forget() {
        knuckles.reset(); tips.reset(); length = 0f
        palmUsed = false; openAt = NEVER; openMiddleAt = NEVER; pointAt = NEVER
    }

    /** Measures one picture of a hand. */
    private class Hand(private val j: FloatArray, private val aspect: Float, private val world: FloatArray?) {
        fun apart(a: Int, b: Int) = hypot((j[a * 2] - j[b * 2]) * aspect, j[a * 2 + 1] - j[b * 2 + 1])
        val length = maxOf(apart(0, 9), apart(5, 17) * 1.2f, 1e-4f)
        fun gap(tip: Int) = apart(4, tip) / length
        fun reach(tip: Int) = apart(tip, 0) / length
        fun bend(tip: Int) = apart(tip, 0) / maxOf(apart(tip - 2, 0), 1e-4f)

        private fun angle(tip: Int, size: Int, at: (Int) -> Float): Float {
            var dot = 0f; var a = 0f; var b = 0f
            for (k in 0 until size) {
                val u = at((tip - 2) * size + k) - at((tip - 3) * size + k)
                val v = at(tip * size + k) - at((tip - 2) * size + k)
                dot += u * v; a += u * u; b += v * v
            }
            return Math.toDegrees(acos((dot / sqrt(a * b + 1e-12f)).coerceIn(-1f, 1f)).toDouble()).toFloat()
        }
        /** how far a finger is bent as the camera sees it: 0 straight, over 130 rolled up */
        fun bentInPicture(tip: Int) = angle(tip, 2) { if (it % 2 == 0) j[it] * aspect else j[it] }
        /** the same in space when known: also right for fingers that point at the camera */
        fun bent(tip: Int) = world?.let { w -> angle(tip, 3) { w[it] } } ?: bentInPicture(tip)
        fun up(tip: Int, limit: Float = 60f) = bent(tip) < limit && bend(tip) > 1f

        /** how sure it is that the thumb touches the index and the middle finger, from any side; null when the joints in space aren't known */
        val touch by lazy { world?.let { TouchSense.look(j, aspect, it) } }
        /** Degrees of the thumb: 0 right, 90 up, 180 left, -90 down. */
        val thumb get() = Math.toDegrees(atan2(-(j[9] - j[5]), (j[8] - j[4]) * aspect).toDouble()).toFloat()
        val thumbOut get() = minOf(apart(4, 5), apart(4, 6), apart(4, 10)) / length > 0.5f && apart(4, 2) / length > 0.42f
    }

    private fun see(now: Long, h: Hand, gesture: String, score: Float, mirror: Boolean, fast: Boolean): Pose {
        val index = h.gap(8)
        val touch = h.touch
        if (touch != null) {
            // two pictures together: one that is read wrong neither starts nor ends a click
            onIndex = if (now - touchAt > 120) touch[0] else (onIndex + touch[0]) / 2
            onMiddle = if (now - touchAt > 120) touch[1] else (onMiddle + touch[1]) / 2
            touchAt = now
            if (touch[0] < 0.3f) openAt = now
            if (touch[1] < 0.3f) openMiddleAt = now
            if (pose == Pose.PINCH && onIndex > LET_GO) return Pose.PINCH
            if (pose == Pose.RIGHT && onMiddle > LET_GO) return Pose.RIGHT
            // a straight index finger doesn't touch anything; and while pointing, the thumb often lies on the middle finger
            if (!fast && onIndex > sure("click") && now - openAt < 600 && maxOf(h.bentInPicture(8), h.bent(8)) > 22f) return Pose.PINCH
            if (!fast && onMiddle > sure("right") && now - openMiddleAt < 600 && h.bent(12) < (if (h.up(8, 35f)) 80f else 100f)) return Pose.RIGHT
        } else flatTouch(now, h, fast)?.let { return it }

        val rolled = h.bend(8) < 1f && h.bend(12) < 1f && h.bend(16) < 1f && h.bend(20) < 1f
        fun known(name: String, id: String) = gesture == name && score >= 0.6f / tune(id).strict.room.coerceIn(0.8f, 1.2f)
        if (known("Thumb_Up", "volume") || known("Thumb_Down", "volume") || (rolled && h.thumbOut)) {
            val t = h.thumb
            val up = minOf(40f * tune("volume").strict.room, 48f); val side = minOf(38f * tune("skip").strict.room, 42f)
            return when {
                abs(t - 90) < up -> Pose.UP
                abs(t + 90) < up -> Pose.DOWN
                abs(t) < side -> if (mirror) Pose.THUMB_LEFT else Pose.THUMB_RIGHT
                abs(t) > 180 - side -> if (mirror) Pose.THUMB_RIGHT else Pose.THUMB_LEFT
                else -> Pose.NONE
            }
        }
        if (known("Closed_Fist", "full")) return Pose.FIST

        fun straight(id: String) = h.up(8, minOf(60f * tune(id).strict.room, 75f))
        if (h.up(8, 75f)) {
            val m = h.up(12); val r = h.up(16); val l = h.up(20)
            // once scrolling, a ring finger that comes up a little doesn't stop it
            if (m && !l && (!r || pose == Pose.SCROLL || !h.up(16, 40f))) return if (straight("scroll")) Pose.SCROLL else Pose.NONE
            if (!m && !r && !l) return if (straight("move")) Pose.POINT else Pose.NONE
            if (m && r && l && index > 0.45f && (known("Open_Palm", "play") || pose == Pose.PALM)) return Pose.PALM
        }
        return Pose.NONE
    }

    private var onIndex = 0f
    private var onMiddle = 0f
    private var touchAt = NEVER
    private fun sure(id: String) = when (tune(id).strict) { Strict.EASY -> 0.42f; Strict.NORMAL -> 0.55f; Strict.EXACT -> 0.78f }

    /** The same from the picture alone, for a model that doesn't say where the joints are in space. */
    private fun flatTouch(now: Long, h: Hand, fast: Boolean): Pose? {
        val index = h.gap(8); val middle = h.gap(12)
        if (index > 0.4f) openAt = now
        if (middle > 0.4f) openMiddleAt = now
        // what is already pinched stays so until it clearly opens
        if (pose == Pose.PINCH && index < 0.36f && h.reach(8) > 0.9f) return Pose.PINCH
        if (pose == Pose.RIGHT && middle < 0.36f) return Pose.RIGHT

        // Click: the finger bends to meet the thumb. In a fist it is rolled up, while pointing it is straight.
        // A hand that is closing also passes through this shape, so with the other fingers closed it has to
        // come from pointing.
        val closed = h.bend(12) < 1f && h.bend(16) < 1f
        if (!fast && index < 0.26f && index <= middle && h.reach(8) > 1f && h.bentInPicture(8) in 40f..125f &&
            now - openAt < 600 && (!closed || now - pointAt < 700)) return Pose.PINCH
        if (!fast && middle < 0.24f && index > 0.3f && h.reach(12) > 1f && h.bentInPicture(12) in 40f..125f &&
            now - openMiddleAt < 600) return Pose.RIGHT
        return null
    }

    private companion object {
        const val GAP = 150L
        /** the touch is seen a picture after it happened */
        const val EARLY = 33L
        const val LET_GO = 0.35f
        /** how far the fingers move for one notch of the wheel */
        const val NOTCH = 0.12f
        const val NEVER = -1_000_000L
    }
}

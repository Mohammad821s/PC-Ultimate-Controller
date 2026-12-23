package com.mohammad.pcultimate

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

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

    /** The picture size for finding hands: same shape as the video, small, but enough to see fingers. */
    fun size(sizes: List<Pair<Int, Int>>, width: Int, height: Int): Pair<Int, Int> =
        sizes.filter { (w, h) -> h in 360..height && Math.abs(w / h.toFloat() - width / height.toFloat()) < 0.02f }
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
        last += (v - last) * part(1f + 4f * abs(speed))
        return last
    }
}

/**
 * Turns what the hand does into actions. A pose has to be held for a moment, so passing movements do nothing.
 *
 * index finger alone: pointer; thumb and index together: left button; thumb and middle: right click;
 * index and middle side by side: scroll; open palm held still: play or pause; open palm moved fast sideways: skip;
 * fist, then open: full screen; thumb up or down: volume.
 *
 * Distances are in hand lengths (wrist to middle knuckle), so it works the same near and far.
 */
class HandCommands {
    private enum class Pose { NONE, POINT, PINCH, RIGHT, SCROLL, PALM, FIST, UP, DOWN }
    private class Spot(val t: Long, val x: Float, val y: Float)

    private var pose = Pose.NONE
    private var since = 0L
    private var seen = 0L
    private var next = Pose.NONE
    private var nextSince = 0L
    private var fired = false
    private var step = 0L

    private var openAt = NEVER
    private var openMiddleAt = NEVER
    private var fistAt = NEVER
    /** the palm already did something, or a click opened into one: it has to go away before it counts again */
    private var palmUsed = false
    private var stillAt = NEVER
    private var stillX = 0f
    private var stillY = 0f
    private var holdSince = NEVER
    private var holdX = 0f
    private var holdY = 0f
    private var skippedAt = NEVER
    private var skippedRight = false
    private val trail = ArrayDeque<Spot>()

    private var length = 0f
    private var lastSeen = 0L
    private val steadyX = Steady()
    private val steadyY = Steady()
    private var x = 0f
    private var y = 0f
    private var hasPlace = false
    private var pressed = false
    private var dragging = false
    private var pinchX = 0f
    private var pinchY = 0f
    private var wheel = 0f

    /**
     * For each picture. [joints] null: no hand. [aspect]: picture width / height. [gesture]: what the model calls it.
     * [mirror]: right in the picture is left for the person (front camera).
     */
    fun next(now: Long, joints: FloatArray?, aspect: Float, gesture: String, score: Float, mirror: Boolean = false): List<HandAction> {
        val out = ArrayList<HandAction>(2)
        val p = if (joints == null) Pose.NONE else see(now, joints, aspect, gesture, score)
        val before = pose
        change(now, p, joints != null, out)
        if (joints == null) { if (now - lastSeen > GAP) forget(); return out }

        val dt = ((now - lastSeen).coerceIn(5, 100)) / 1000f
        lastSeen = now
        // the knuckles stay put while the fingers close for a click; the finger tips don't
        val kx = (joints[10] + joints[18]) / 2 * aspect * (if (mirror) -1 else 1) / length
        val ky = (joints[11] + joints[19]) / 2 / length
        val nx = steadyX.next(kx, dt); val ny = steadyY.next(ky, dt)
        val dx = if (hasPlace) nx - x else 0f
        val dy = if (hasPlace) ny - y else 0f
        x = nx; y = ny; hasPlace = true
        trail.addLast(Spot(now, kx, ky))
        while (now - trail.first().t > 200) trail.removeFirst()

        // only while the pose is really there in this picture
        if (p != pose) return out
        val held = now - since
        when (pose) {
            Pose.POINT -> if (held >= 100 && gap(joints, aspect, 8) > 0.42f) move(dx, dy, dt, out)
            Pose.PINCH -> {
                if (!pressed && !fired && held >= 100) {
                    fired = true; pressed = true; dragging = false; palmUsed = true
                    pinchX = x; pinchY = y
                    out.add(HandAction.Press)
                } else if (pressed) {
                    if (!dragging && hypot(x - pinchX, y - pinchY) > 0.15f) { dragging = true; out.add(HandAction.Drag) }
                    if (dragging) move(dx, dy, dt, out)
                }
            }
            Pose.RIGHT -> if (!fired && held >= 100) { fired = true; palmUsed = true; out.add(HandAction.RightClick) }
            Pose.SCROLL -> if (held >= 130) {
                if (before != Pose.SCROLL) wheel = 0f
                wheel += dy / NOTCH
                val n = wheel.toInt()
                if (n != 0) { wheel -= n; out.add(HandAction.Scroll(n)) }
            }
            Pose.PALM -> palm(now, held, out)
            Pose.FIST -> if (held >= 400) fistAt = now
            Pose.UP, Pose.DOWN -> if (held >= 500 && (!fired || now >= step)) {
                fired = true; step = now + 200
                out.add(if (pose == Pose.UP) HandAction.VolumeUp else HandAction.VolumeDown)
            }
            Pose.NONE -> {}
        }
        return out
    }

    private fun palm(now: Long, held: Long, out: MutableList<HandAction>) {
        if (held < 60) return
        if (now - fistAt < 900) {
            fistAt = NEVER; palmUsed = true; stillAt = NEVER
            out.add(HandAction.FullScreen)
            return
        }
        val here = trail.last()
        val still = held >= 200 && trail.all { hypot(it.x - here.x, it.y - here.y) < 0.25f }
        if (still) { stillAt = now; stillX = here.x; stillY = here.y }
        // a skip starts from a hand that was still, so raising or lowering the hand isn't one
        if (now - stillAt < 400) {
            val across = here.x - stillX
            val right = across > 0
            if (abs(across) > 1.1f && abs(here.y - stillY) < abs(across) * 0.6f &&
                now - skippedAt > (if (right == skippedRight) 500 else 1500)) { // the hand coming back is not a skip
                skippedAt = now; skippedRight = right; palmUsed = true; stillAt = NEVER
                out.add(if (right) HandAction.Forward else HandAction.Back)
                return
            }
        }
        // the hold starts again after moving, slowly too
        if (!still || hypot(here.x - holdX, here.y - holdY) > 0.35f) { holdSince = now - minOf(held, 200); holdX = here.x; holdY = here.y }
        else if (!palmUsed && now - maxOf(holdSince, since) >= 700) { palmUsed = true; out.add(HandAction.PlayPause) }
    }

    private fun move(dx: Float, dy: Float, dt: Float, out: MutableList<HandAction>) {
        val far = hypot(dx, dy)
        if (far < 0.0015f) return
        // slow for aiming, fast for crossing the screen
        val gain = 900f * (0.45f + 0.45f * minOf(far / dt, 3f))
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
        pose = p; since = if (p == Pose.NONE) now else nextSince; seen = now; fired = false; wheel = 0f
    }

    private fun forget() {
        steadyX.reset(); steadyY.reset(); trail.clear(); hasPlace = false; length = 0f
        stillAt = NEVER; palmUsed = false
    }

    private fun apart(j: FloatArray, aspect: Float, a: Int, b: Int) =
        hypot((j[a * 2] - j[b * 2]) * aspect, j[a * 2 + 1] - j[b * 2 + 1])
    private fun hand(j: FloatArray, aspect: Float) = maxOf(apart(j, aspect, 0, 9), apart(j, aspect, 5, 17) * 1.2f, 1e-4f)
    private fun gap(j: FloatArray, aspect: Float, tip: Int) = apart(j, aspect, 4, tip) / hand(j, aspect)

    private fun see(now: Long, j: FloatArray, aspect: Float, gesture: String, score: Float): Pose {
        val hand = hand(j, aspect)
        length = if (length == 0f) hand else length + (hand - length) * 0.08f
        fun reach(tip: Int) = apart(j, aspect, tip, 0) / hand
        fun bend(tip: Int) = apart(j, aspect, tip, 0) / maxOf(apart(j, aspect, tip - 2, 0), 1e-4f)
        fun up(tip: Int) = bend(tip) > 1.12f
        fun down(tip: Int) = bend(tip) < 1.05f

        val index = gap(j, aspect, 8); val middle = gap(j, aspect, 12)
        if (index > 0.4f) openAt = now
        if (middle > 0.4f) openMiddleAt = now
        // what is already pinched stays so until it clearly opens
        if (pose == Pose.PINCH && index < 0.36f && reach(8) > 0.95f) return Pose.PINCH
        if (pose == Pose.RIGHT && middle < 0.36f) return Pose.RIGHT

        val known = if (score >= 0.6f) gesture else ""
        if (known == "Thumb_Up") return Pose.UP
        if (known == "Thumb_Down") return Pose.DOWN
        // the fingers have to come together in view, and away from the palm (a fist isn't a click)
        if (index < 0.24f && index <= middle && reach(8) > 1.05f && now - openAt < 1500) return Pose.PINCH
        if (middle < 0.24f && index > 0.3f && reach(12) > 1.15f && now - openMiddleAt < 1500) return Pose.RIGHT
        if (known == "Closed_Fist") return Pose.FIST
        if (up(8) && down(16) && down(20)) {
            if (down(12)) return Pose.POINT
            if (up(12) && apart(j, aspect, 8, 12) / hand < 0.5f) return Pose.SCROLL
        }
        if (up(8) && up(12) && up(16) && up(20) && index > 0.45f && (known == "Open_Palm" || pose == Pose.PALM)) return Pose.PALM
        return Pose.NONE
    }

    private companion object {
        const val GAP = 150L
        /** how far the hand moves for one notch of the wheel */
        const val NOTCH = 0.13f
        const val NEVER = -1_000_000L
    }
}

package com.mohammad.pcultimate

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point or direction. Everything about the virtual hand is in: x right, y up, z towards the viewer. */
data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = V3(x * k, y * k, z * k)
    infix fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length get() = sqrt(this dot this)
    fun unit() = this * (1f / maxOf(length, 1e-6f))
}

/** Three directions as the columns of a turn. */
data class Turn(val a: V3, val b: V3, val c: V3) {
    operator fun times(v: V3) = a * v.x + b * v.y + c * v.z
    operator fun times(o: Turn) = Turn(this * o.a, this * o.b, this * o.c)
    /** the opposite turn */
    val back get() = Turn(V3(a.x, b.x, c.x), V3(a.y, b.y, c.y), V3(a.z, b.z, c.z))

    companion object {
        val NONE = Turn(V3(1f, 0f, 0f), V3(0f, 1f, 0f), V3(0f, 0f, 1f))
        fun around(axis: V3, degrees: Float): Turn {
            val r = degrees * RAD; val s = sin(r); val c = cos(r); val k = 1 - c
            val (x, y, z) = axis.unit()
            return Turn(V3(c + x * x * k, y * x * k + z * s, z * x * k - y * s),
                V3(x * y * k - z * s, c + y * y * k, z * y * k + x * s),
                V3(x * z * k + y * s, y * z * k - x * s, c + z * z * k))
        }
        /** The view after dragging: first to the side, then up or down. */
        fun view(yaw: Float, pitch: Float, roll: Float = 0f) =
            around(V3(1f, 0f, 0f), pitch) * around(V3(0f, 1f, 0f), yaw) * around(V3(0f, 0f, 1f), roll)
        const val RAD = (PI / 180).toFloat()
    }
}

private const val DEG = (180 / PI).toFloat()

/**
 * How the fingers stand, in degrees, three numbers for each finger from the thumb on.
 * Thumb: how far out from the hand, how far in front of the palm, how much it is bent.
 * Others: how far the finger leans forward at its knuckle, how far to the side, how much it is bent.
 */
class HandShape(val v: FloatArray) {
    operator fun get(finger: Int, what: Int) = v[finger * 3 + what]
    fun with(finger: Int, what: Int, value: Float) =
        HandShape(v.copyOf().also { it[finger * 3 + what] = value.coerceIn(low(finger, what), high(finger, what)) })
    /** 0 straight, about 150 rolled up */
    fun fold(finger: Int) = if (finger == 0) this[0, 2] * 0.6f - this[0, 0] else this[finger, 0] + this[finger, 2]
    fun limited() = HandShape(FloatArray(15) { v[it].coerceIn(low(it / 3, it % 3), high(it / 3, it % 3)) })
    override fun equals(other: Any?) = other is HandShape && v.contentEquals(other.v)
    override fun hashCode() = v.contentHashCode()

    companion object {
        const val BASE = 0; const val SIDE = 1; const val BEND = 2
        fun low(finger: Int, what: Int) = if (finger == 0) floatArrayOf(-10f, -10f, -40f)[what] else floatArrayOf(-20f, -28f, 0f)[what]
        fun high(finger: Int, what: Int) = if (finger == 0) floatArrayOf(70f, 70f, 90f)[what] else floatArrayOf(95f, 28f, 105f)[what]
        private val open = arrayOf(floatArrayOf(40f, 15f, -10f), floatArrayOf(5f, 5f, 8f), floatArrayOf(3f, 0f, 8f), floatArrayOf(3f, -5f, 8f), floatArrayOf(5f, -13f, 8f))
        private val closed = arrayOf(floatArrayOf(18f, 48f, 60f), floatArrayOf(72f, 2f, 95f), floatArrayOf(72f, 0f, 95f), floatArrayOf(72f, -2f, 95f), floatArrayOf(72f, -5f, 95f))
        /** [up]: '1' for each straight finger from the thumb on */
        fun of(up: String) = HandShape(FloatArray(15) { (if (up[it / 3] == '1') open else closed)[it / 3][it % 3] })
        val OPEN = of("11111")
        fun straight(finger: Int) = open[finger]
        fun closed(finger: Int) = closed[finger]
    }
}

/** What can be read from the 21 joints of a hand in space. */
class HandRead(val shape: HandShape, /** from the thumb's tip to the other four, in palm lengths */ val touch: FloatArray,
               /** where the fingers point in the picture: 0 up, 90 right, as a right hand */ val direction: Float,
               /** the palm looks at the camera: 1, its back: -1 */ val facing: Float, /** the whole hand's turn */ val turn: Turn)

/** The virtual hand: a ready-made model (WebXR, MIT), whose joints follow a [HandShape]. */
class HandRig(/** 25 joints of the model with the hand open */ private val rest: List<V3>) {
    private val frame = frame(LANDMARKS.map { rest[it] })
    private val restShape = read(LANDMARKS.map { rest[it] }).shape

    class Pose(val turns: Array<Turn>, val joints: Array<V3>) {
        fun landmark(i: Int) = joints[LANDMARKS[i]]
        val landmarks get() = LANDMARKS.map { joints[it] }
    }

    private fun finger(base: Float, side: Float): Turn {
        val b = base * Turn.RAD; val s = side * Turn.RAD
        val q = frame.up * cos(b) + frame.palm * sin(b)
        val along = q * cos(s) + frame.across * sin(s); val hinge = frame.across * cos(s) - q * sin(s)
        return Turn(along, hinge, along cross hinge)
    }

    private fun thumb(out: Float, front: Float): Turn {
        val o = out * Turn.RAD; val f = front * Turn.RAD
        val along = (frame.up * cos(o) + frame.across * sin(o)) * cos(f) + frame.palm * sin(f)
        val hinge = (frame.palm cross along).unit()
        return Turn(along, hinge, along cross hinge)
    }

    fun pose(s: HandShape): Pose {
        val turns = Array(25) { Turn.NONE }; val at = Array(25) { rest[it] }
        fun chain(first: Int, r: Turn, axis: V3, more: Float, k1: Float, k2: Float) {
            val second = Turn.around(axis, more * k1) * r; val third = Turn.around(axis, more * k2) * second
            turns[first] = r; turns[first + 1] = second; turns[first + 2] = third; turns[first + 3] = third
            for (j in first + 1..first + 3) at[j] = at[j - 1] + turns[j - 1] * (rest[j] - rest[j - 1])
        }
        val t = thumb(s[0, 0], s[0, 1])
        chain(1, t * thumb(restShape[0, 0], restShape[0, 1]).back, hinge(t.a, frame), s[0, 2] - restShape[0, 2], 0.4f, 0.6f)
        for (f in 1..4) {
            val now = finger(s[f, 0], s[f, 1])
            chain(f * 5 + 1, now * finger(restShape[f, 0], restShape[f, 1]).back, now.b, s[f, 2] - restShape[f, 2], 1f, 0.65f)
        }
        return Pose(turns, at)
    }

    /**
     * Changes [which] of the 15 numbers so that [miss] gets as small as possible, staying near the start.
     * [miss]: how far off, a few numbers that should all become 0.
     */
    fun solve(from: HandShape, which: IntArray, stay: Float, steps: Int = 12, miss: (Pose) -> FloatArray): HandShape {
        var best = from.v.copyOf()
        fun off(v: FloatArray): FloatArray = miss(pose(HandShape(v))) + FloatArray(which.size) { (v[which[it]] - from.v[which[it]]) / 60f * stay }
        fun cost(o: FloatArray): Float { var s = 0f; for (x in o) s += x * x; return s }
        var now = off(best); var damp = 0.02f
        repeat(steps) {
            val n = which.size
            val slopes = Array(n) { i -> val w = best.copyOf(); w[which[i]] += 1f; val o = off(w); FloatArray(o.size) { k -> o[k] - now[k] } }
            // (J'J + damp) d = -J'r, by Gauss
            val m = Array(n) { r -> FloatArray(n + 1) { c -> if (c == n) -dot(slopes[r], now) else dot(slopes[r], slopes[c]) } }
            for (i in 0 until n) m[i][i] += damp * 0.01f + m[i][i] * damp + 1e-9f
            for (i in 0 until n) for (r in 0 until n) if (r != i) {
                val k = m[r][i] / m[i][i]; for (c in i..n) m[r][c] -= k * m[i][c]
            }
            val w = best.copyOf()
            for (i in 0 until n) { val at = which[i]; w[at] = (w[at] + (m[i][n] / m[i][i]).coerceIn(-25f, 25f)).coerceIn(HandShape.low(at / 3, at % 3), HandShape.high(at / 3, at % 3)) }
            val o = off(w)
            if (cost(o) < cost(now)) { best = w; now = o; damp = maxOf(damp * 0.4f, 1e-4f) } else damp = minOf(damp * 5f, 100f)
        }
        return HandShape(best)
    }

    /** The thumb's tip meets the tip of [finger] (1 to 4), or lets go of it for 0. */
    fun touching(s: HandShape, finger: Int): HandShape {
        if (finger == 0) return s.with(0, 0, 40f).with(0, 1, 15f).with(0, 2, -10f)
        // starts half bent, so it ends up as a round pinch and not as a crossed finger
        val from = s.with(0, 0, 25f).with(0, 1, 45f).with(0, 2, 15f).with(finger, 0, 42f).with(finger, 2, 52f)
        val f = finger * 3
        return solve(from, intArrayOf(0, 1, 2, f, f + 1, f + 2), 0.12f, 30) { p ->
            val d = p.landmark(4) - p.landmark(4 + finger * 4)
            // the skin of the tips is outside the joints
            val gap = d.length; val k = (gap - 0.15f) / maxOf(gap, 1e-4f)
            floatArrayOf(d.x * k, d.y * k, d.z * k)
        }
    }

    companion object {
        /** the 21 joints the camera finds, among the 25 of the model */
        val LANDMARKS = intArrayOf(0, 1, 2, 3, 4, 6, 7, 8, 9, 11, 12, 13, 14, 16, 17, 18, 19, 21, 22, 23, 24)

        class Frame(val up: V3, val across: V3, val palm: V3)

        private fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }

        fun frame(p: List<V3>): Frame {
            val up = ((p[5] + p[9] + p[13] + p[17]) * 0.25f - p[0]).unit()
            val side = p[5] - p[17]
            val across = (side - up * (side dot up)).unit()
            return Frame(up, across, across cross up)
        }

        /** the thumb bends across the palm, a little to the front */
        private fun hinge(along: V3, f: Frame) = (along cross (f.across * -0.8f + f.palm * 0.55f)).unit()
        private fun bend(a: V3, b: V3, around: V3) = atan2((a cross b) dot around, a dot b) * DEG
        private fun angle(a: V3, b: V3) = atan2((a cross b).length, a dot b) * DEG

        /** Reads a right hand; a left one has to be mirrored before. */
        fun read(p: List<V3>): HandRead {
            val f = frame(p); val v = FloatArray(15)
            val d = (p[2] - p[1]).unit(); val h = hinge(d, f)
            v[0] = atan2(d dot f.across, d dot f.up) * DEG
            v[1] = asin((d dot f.palm).coerceIn(-1f, 1f)) * DEG
            v[2] = bend(p[2] - p[1], p[3] - p[2], h) + bend(p[3] - p[2], p[4] - p[3], h)
            for (i in 1..4) {
                val k = 1 + 4 * i; val a = (p[k + 1] - p[k]).unit()
                var b = atan2(a dot f.palm, a dot f.up) * DEG
                if (b < -90) b += 360
                v[i * 3] = b
                v[i * 3 + 1] = asin((a dot f.across).coerceIn(-1f, 1f)) * DEG
                v[i * 3 + 2] = angle(p[k + 1] - p[k], p[k + 2] - p[k + 1])
            }
            val size = maxOf((p[9] - p[0]).length, 1e-5f)
            return HandRead(HandShape(v), FloatArray(4) { (p[4] - p[8 + it * 4]).length / size },
                atan2(f.up.x, f.up.y) * DEG, f.palm.z, Turn(f.across, f.up, f.palm))
        }

        /** From the camera: x, y, z of 21 joints, y down and z away. [left]: a left hand, seen as if it were a right one. */
        fun read(world: FloatArray, left: Boolean) =
            read(List(21) { V3(if (left) -world[it * 3] else world[it * 3], -world[it * 3 + 1], -world[it * 3 + 2]) })

        /** Between two directions, 0 to 180. */
        fun between(a: Float, b: Float): Float { val d = abs(a - b) % 360; return if (d > 180) 360 - d else d }
    }
}

package com.mohammad.pcultimate

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot

/** One face: 478 points as x, y from 0 to 1 in the upright picture. [aspect]: picture width / height. */
class FaceSeen(val points: FloatArray, val aspect: Float, /** what the model says about the expression, 0 to 1 */ val shapes: Map<String, Float> = emptyMap(),
               /** yaw, pitch and roll in degrees */ val head: FloatArray? = null) {
    private fun x(i: Int) = points[i * 2]
    private fun y(i: Int) = points[i * 2 + 1]
    /** forehead to chin, in picture heights */
    val height = maxOf(hypot((x(TOP) - x(CHIN)) * aspect, y(TOP) - y(CHIN)), 1e-4f)
    val centerX get() = (x(TOP) + x(CHIN)) / 2
    val centerY get() = (y(TOP) + y(CHIN)) / 2
    val mouth get() = Mouth((x(13) + x(14)) / 2 * aspect, (y(13) + y(14)) / 2, height,
        atan2((x(TOP) - x(CHIN)) * aspect, y(CHIN) - y(TOP)))

    private companion object { const val TOP = 10; const val CHIN = 152 }
}

/** Where the lips meet, and the size of the face, in picture heights. [lean]: how far the head leans, in radians. */
data class Mouth(val x: Float, val y: Float, val face: Float, val lean: Float) {
    /** The index finger ([j]: hand joints) lies on the lips, along the face, like asking for silence. */
    fun hushed(j: FloatArray, aspect: Float, hand: Float): Boolean {
        val px = j[12] * aspect; val py = j[13]; val tx = j[16] * aspect; val ty = j[17]
        val dx = tx - px; val dy = ty - py
        val at = (((x - px) * dx + (y - py) * dy) / (dx * dx + dy * dy + 1e-9f)).coerceIn(0f, 1f)
        val off = hypot(px + dx * at - x, py + dy * at - y) / face
        val tip = hypot(tx - x, ty - y) / face
        var turn = abs(atan2(dx, -dy) - lean); if (turn > Math.PI) turn = 2 * Math.PI.toFloat() - turn
        // a hand held out towards the camera covers the mouth too, but looks much bigger than the face allows
        return off < 0.12f && tip < 0.42f && turn < 0.7f && hand / face in 0.28f..1f
    }
}

/** A part of the picture, in pixels. */
data class Area(val x: Int, val y: Int, val w: Int, val h: Int)

object FaceLogic {
    /** Where to look for a face, one after the other: far faces are too small for the model in the whole picture. */
    fun search(w: Int, h: Int): List<Area> {
        val a = minOf(w, h); val b = maxOf(w, h)
        val out = arrayListOf(Area(0, 0, w, h))
        for ((size, along, across) in listOf(Triple(a, 3, 1), Triple(a * 2 / 3, 4, 2)))
            for (j in 0 until across) for (i in 0 until along) {
                val u = (b - size) * i / (along - 1); val v = if (across > 1) (a - size) * j / (across - 1) else 0
                out.add(if (w >= h) Area(u, v, size, size) else Area(v, u, size, size))
            }
        return out
    }

    /** A square of [size] around a point, inside the picture. */
    fun around(cx: Float, cy: Float, size: Float, w: Int, h: Int): Area {
        val s = size.toInt().coerceIn(64, minOf(w, h))
        return Area((cx - s / 2).toInt().coerceIn(0, w - s), (cy - s / 2).toInt().coerceIn(0, h - s), s, s)
    }

    /** The part to look at next, now that the face was found: the same as long as it fits, so the model can follow it. */
    fun follow(now: Area, points: FloatArray, w: Int, h: Int): Area {
        var l = Float.MAX_VALUE; var t = l; var r = -l; var b = -l
        for (i in points.indices step 2) {
            val x = points[i] * w; val y = points[i + 1] * h
            l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y)
        }
        val size = maxOf(r - l, b - t)
        val edge = size * 0.25f
        fun near(gap: Float, atPictureEdge: Boolean) = !atPictureEdge && gap < edge
        val leaving = near(l - now.x, now.x <= 0) || near(t - now.y, now.y <= 0) ||
            near(now.x + now.w - r, now.x + now.w >= w) || near(now.y + now.h - b, now.y + now.h >= h)
        val part = size / maxOf(now.w, now.h)
        if (!leaving && part in 0.22f..0.75f) return now
        if (size * 2.6f > minOf(w, h)) return Area(0, 0, w, h).takeIf { size / maxOf(w, h) > 0.22f } ?: around((l + r) / 2, (t + b) / 2, minOf(w, h).toFloat(), w, h)
        return around((l + r) / 2, (t + b) / 2, size * 2.6f, w, h)
    }

    /** Points of the lines, two and two: first eyes, brows, lips and outline, then the net over the whole face. */
    fun lines(text: String): List<IntArray> = text.trim().lines().map { l -> l.split(",").map { it.toInt() }.toIntArray() }
}

/** The part of the upright picture the PC shows: middle and width from 0 to 1. Its shape is always 16:9. */
data class View(val x: Float, val y: Float, val w: Float)

/**
 * Keeps the face in the picture, like a person moving the camera: still while the face stays about where it is,
 * then a smooth move. When nobody is there it slowly opens up again.
 */
class Framing {
    private var x = 0f; private var y = 0f; private var w = 0f
    private var tx = 0f; private var ty = 0f; private var tw = 0f
    private var aspect = 0f
    private var moving = false
    private var at = 0L
    private var seen = 0L

    /** [cx], [cy], [height]: the face, [cx] and [cy] from 0 to 1, [height] in picture heights; 0 when there is none. */
    fun next(now: Long, cx: Float, cy: Float, height: Float, aspect: Float): View {
        val most = minOf(aspect, WIDE)
        if (this.aspect != aspect) { // first picture, or the phone was turned
            this.aspect = aspect
            x = aspect / 2; y = 0.5f; w = most; tx = x; ty = y; tw = w; at = now; seen = now
        }
        val dt = (now - at).coerceIn(0, 200) / 1000f
        at = now
        if (height > 0f) {
            seen = now
            // head and shoulders: the face takes about a third of the height, a little above the middle
            tw = (height / 0.34f * WIDE).coerceIn(most / CLOSEST, most)
            tx = cx * aspect; ty = cy + tw / WIDE * 0.05f
        } else if (now - seen > 2500) { tw = most }
        // only what is possible: the view never leaves the picture
        tx = tx.coerceIn(tw / 2, aspect - tw / 2); ty = ty.coerceIn(tw / WIDE / 2, 1 - tw / WIDE / 2)
        val off = maxOf(abs(tx - x) / w, abs(ty - y) / (w / WIDE), abs(tw - w) / w * 0.6f)
        if (off > 0.1f) moving = true else if (off < 0.012f) moving = false
        if (moving) {
            val k = 1 - exp(-dt * 3.2f)
            x += (tx - x) * k; y += (ty - y) * k; w += (tw - w) * k
            x = x.coerceIn(w / 2, aspect - w / 2); y = y.coerceIn(w / WIDE / 2, 1 - w / WIDE / 2)
        }
        return View(x / aspect, y, w / aspect)
    }

    companion object {
        const val WIDE = 16 / 9f
        /** closer than this the picture would get blurry */
        const val CLOSEST = 2.2f
    }
}

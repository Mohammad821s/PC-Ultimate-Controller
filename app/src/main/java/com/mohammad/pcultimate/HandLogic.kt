package com.mohammad.pcultimate

import kotlin.math.hypot

enum class HandCommand(val label: String) {
    CLICK("Click"), PLAY_PAUSE("Play or pause"), VOLUME_UP("Volume up"), VOLUME_DOWN("Volume down")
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

/**
 * Turns what the hand does into commands. Everything has to be held for a moment, so passing movements do nothing:
 * thumb and index finger together = click, open palm = play or pause (once), thumb up or down = volume while it is held.
 */
class HandCommands {
    private var pose = ""
    private var since = 0L
    private var seen = 0L
    private var fired = false
    private var nextStep = 0L
    private var openAt = NEVER
    private var clickedAt = NEVER

    /** For each picture. [joints] null: no hand. [aspect]: picture width / height. [gesture]: what the model calls it. */
    fun next(now: Long, joints: FloatArray?, aspect: Float, gesture: String, score: Float): HandCommand? {
        val p = if (joints == null) "" else pose(now, joints, aspect, gesture, score)
        if (p != pose) {
            // one or two missed pictures don't interrupt what the hand is doing
            if (pose.isNotEmpty() && now - seen < GAP) return null
            pose = p; since = now; fired = false
        }
        seen = now
        val held = now - since
        return when (p) {
            PINCH -> if (!fired && held >= 100) { fired = true; clickedAt = now; openAt = NEVER; HandCommand.CLICK } else null
            // opening the fingers after a click is not an open palm
            PALM -> if (!fired && held >= HOLD && now - clickedAt > 1500) { fired = true; HandCommand.PLAY_PAUSE } else null
            UP, DOWN -> if (held >= HOLD && (!fired || now >= nextStep)) {
                fired = true; nextStep = now + STEP
                if (p == UP) HandCommand.VOLUME_UP else HandCommand.VOLUME_DOWN
            } else null
            else -> null
        }
    }

    private fun pose(now: Long, j: FloatArray, aspect: Float, gesture: String, score: Float): String {
        fun apart(a: Int, b: Int) = hypot((j[a * 2] - j[b * 2]) * aspect, j[a * 2 + 1] - j[b * 2 + 1])
        val hand = maxOf(apart(0, 9), apart(5, 17) * 1.2f)
        if (hand <= 0f) return ""
        val gap = apart(4, 8) / hand
        val known = if (score >= 0.6f) gesture else ""
        if (known == "Thumb_Up") return UP
        if (known == "Thumb_Down") return DOWN
        if (known == "Closed_Fist") return ""
        // a click needs the fingers to come together, and the index finger away from the palm (a fist isn't a click)
        if (gap > 0.4f) openAt = now
        if (gap < (if (pose == PINCH) 0.36f else 0.24f) && apart(8, 0) / hand > 1.05f && (pose == PINCH || now - openAt < 1500)) return PINCH
        return if (known == "Open_Palm" && gap > 0.45f) PALM else ""
    }

    private companion object {
        const val PINCH = "pinch"
        const val PALM = "palm"
        const val UP = "up"
        const val DOWN = "down"
        const val HOLD = 500L
        const val STEP = 200L
        const val GAP = 150L
        const val NEVER = -1_000_000L
    }
}

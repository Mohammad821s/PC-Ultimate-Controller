package com.mohammad.pcultimate

import org.junit.Assert.*
import org.junit.Test

class HandLogicTest {
    /** Upright hand: wrist at the bottom, thumb tip [gap] hand lengths from the index tip. */
    private fun hand(gap: Float, indexUp: Float = 0.35f): FloatArray {
        val j = FloatArray(42) { 0.5f }
        fun put(i: Int, x: Float, y: Float) { j[i * 2] = x; j[i * 2 + 1] = y }
        put(0, 0.5f, 0.8f); put(9, 0.5f, 0.6f); put(5, 0.45f, 0.6f); put(17, 0.58f, 0.62f)
        put(8, 0.45f, 0.8f - indexUp); put(4, 0.45f - 0.2f * gap, 0.8f - indexUp)
        return j
    }

    /** Plays poses (milliseconds, joints, gesture) at 30 pictures a second and collects the commands. */
    private fun play(vararg parts: Triple<Int, FloatArray?, String>): List<HandCommand> {
        val c = HandCommands(); val out = ArrayList<HandCommand>(); var t = 1000L
        for ((ms, j, g) in parts) { val end = t + ms; while (t < end) { c.next(t, j, 1f, g, 0.9f)?.let { out.add(it) }; t += 33 } }
        return out
    }
    private val open = hand(1f); private val closed = hand(0.1f)

    @Test fun pinchClicksOnce() {
        assertEquals(listOf(HandCommand.CLICK), play(Triple(300, open, "None"), Triple(1500, closed, "None")))
        assertEquals(2, play(Triple(300, open, ""), Triple(200, closed, ""), Triple(400, open, ""), Triple(200, closed, "")).size)
    }

    @Test fun accidentsDoNothing() {
        assertEquals(emptyList<HandCommand>(), play(Triple(2000, closed, "None"))) // came in already closed
        assertEquals(emptyList<HandCommand>(), play(Triple(300, open, ""), Triple(60, closed, ""), Triple(300, open, "")))
        assertEquals(emptyList<HandCommand>(), play(Triple(300, open, ""), Triple(900, hand(0.1f, 0.18f), "Closed_Fist")))
        assertEquals(emptyList<HandCommand>(), play(Triple(300, open, "Open_Palm"), Triple(300, null, "")))
    }

    @Test fun palmOnceThenAgain() {
        assertEquals(listOf(HandCommand.PLAY_PAUSE), play(Triple(4000, open, "Open_Palm")))
        assertEquals(2, play(Triple(900, open, "Open_Palm"), Triple(400, null, ""), Triple(900, open, "Open_Palm")).size)
        // a flicker of the model is not a second time
        assertEquals(1, play(Triple(900, open, "Open_Palm"), Triple(66, null, ""), Triple(900, open, "Open_Palm")).size)
        assertEquals(listOf(HandCommand.CLICK), play(Triple(300, open, ""), Triple(200, closed, ""), Triple(1000, open, "Open_Palm")))
    }

    @Test fun volumeWhileHeld() {
        val up = play(Triple(1600, open, "Thumb_Up"))
        assertTrue("$up", up.size in 5..7 && up.all { it == HandCommand.VOLUME_UP })
        assertEquals(HandCommand.VOLUME_DOWN, play(Triple(600, open, "Thumb_Down")).first())
    }

    @Test fun jointsLandOnThePreview() {
        val p = floatArrayOf(0.2f, 0.1f)
        assertArrayEquals(floatArrayOf(0.2f, 0.1f), HandLogic.toPreview(p, 90, 90, false), 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.1f), HandLogic.toPreview(p, 270, 270, true), 1e-5f)
        assertArrayEquals(floatArrayOf(0.9f, 0.2f), HandLogic.toPreview(p, 0, 90, false), 1e-5f)
        assertArrayEquals(floatArrayOf(0.1f, 0.8f), HandLogic.toPreview(p, 180, 90, false), 1e-5f)
    }

    /** The pixels and the joints must turn the same way: a white dot is followed through both. */
    @Test fun picturesAndJointsAgree() {
        val w = 8; val h = 4; val ys = ByteArray(w * h); ys[1 * w + 6] = 255.toByte()
        val uv = ByteArray(w * h) { 128.toByte() }
        for (turn in listOf(0, 90, 180, 270)) {
            val out = IntArray(w * h)
            HandLogic.upright(ys, uv, uv, w, h, w, 1, w / 2, 1, turn, 1, out)
            val at = out.indexOfFirst { it == -1 }
            val ow = if (turn % 180 == 0) w else h; val oh = w * h / ow
            val joint = floatArrayOf((at % ow + 0.5f) / ow, (at / ow + 0.5f) / oh)
            assertArrayEquals("$turn", floatArrayOf(6.5f / w, 1.5f / h), HandLogic.toPreview(joint, turn, 0, false), 1e-5f)
        }
    }

    @Test fun size() {
        val all = listOf(1920 to 1080, 1280 to 720, 960 to 720, 640 to 480, 640 to 360, 320 to 180)
        assertEquals(640 to 360, HandLogic.size(all, 1280, 720))
        assertEquals(1280 to 720, HandLogic.size(emptyList(), 1280, 720))
    }
}

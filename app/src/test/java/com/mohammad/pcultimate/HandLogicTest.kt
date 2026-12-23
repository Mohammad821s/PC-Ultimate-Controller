package com.mohammad.pcultimate

import org.junit.Assert.*
import org.junit.Test

class HandLogicTest {
    private val L = 0.2f // hand length in the picture
    private var clock = 1000L

    /**
     * A hand moved by [x], [y] hand lengths; [up]: which of index, middle, ring and little finger are straight.
     * [touch]: the finger tip (8 or 12) the thumb is on, [spread]: between index and middle tip.
     */
    private fun hand(up: String, x: Float = 0f, y: Float = 0f, touch: Int = 0, near: Float = 0.1f, spread: Float = 0.3f): FloatArray {
        val j = FloatArray(42)
        fun put(i: Int, px: Float, py: Float) { j[i * 2] = 0.5f + (px + x) * L; j[i * 2 + 1] = 0.6f + (py + y) * L }
        put(0, 0f, 0f); put(1, -0.3f, -0.2f); put(2, -0.5f, -0.45f); put(3, -0.65f, -0.65f); put(4, -0.8f, -0.85f)
        for (f in 0..3) {
            val at = 5 + f * 4; val kx = -0.3f + 0.2f * f + if (f == 0) 0.3f - spread else 0f
            val straight = up[f] == '1'
            put(at, -0.3f + 0.2f * f, -1f); put(at + 1, kx, -1.35f)
            put(at + 2, kx, if (straight) -1.65f else -1.1f); put(at + 3, kx, if (straight) -1.9f else -0.75f)
        }
        if (touch != 0) {
            put(touch, -0.45f, -1.35f); put(4, -0.45f - near, -1.35f)
        }
        return j
    }

    private inner class Player(val mirror: Boolean = false) {
        val c = HandCommands(); val out = ArrayList<HandAction>()
        /** [ms] of a pose at 30 pictures a second; [at] gives the joints for 0..1 of that time. */
        fun show(ms: Int, gesture: String = "None", at: (Float) -> FloatArray?): Player {
            val from = clock
            while (clock < from + ms) { out += c.next(clock, at((clock - from) / ms.toFloat()), 1f, gesture, 0.9f, mirror); clock += 33 }
            return this
        }
        val moves get() = out.filterIsInstance<HandAction.Move>()
        val rest get() = out.filter { it !is HandAction.Move }
    }
    private val click = listOf(HandAction.Press, HandAction.Release)

    @Test fun pointerFollows() {
        val p = Player().show(300) { hand("1000") }.show(600) { hand("1000", x = it) }.show(200) { hand("1000", x = 1f) }
        assertEquals(emptyList<HandAction>(), p.rest)
        assertTrue("${p.moves.sumOf { it.dx.toDouble() }}", p.moves.sumOf { it.dx.toDouble() } in 700.0..1500.0)
        assertTrue(Math.abs(p.moves.sumOf { it.dy.toDouble() }) < 20)
        val m = Player(mirror = true).show(300) { hand("1000") }.show(600) { hand("1000", x = it) }
        assertTrue(m.moves.sumOf { it.dx.toDouble() } < -600)
    }

    @Test fun tremblingStaysPut() {
        val r = java.util.Random(1)
        val p = Player().show(3000) { hand("1000", x = r.nextGaussian().toFloat() * 0.006f, y = r.nextGaussian().toFloat() * 0.006f) }
        var x = 0f; var y = 0f; var far = 0f
        p.moves.forEach { x += it.dx; y += it.dy; far = maxOf(far, Math.hypot(x.toDouble(), y.toDouble()).toFloat()) }
        assertTrue("wandered $far px", far < 8f)
    }

    @Test fun clickDoubleClickDrag() {
        val p = Player().show(400) { hand("1000") }.show(200) { hand("1000", touch = 8) }.show(300) { hand("1000") }
        assertEquals(click, p.rest)
        assertTrue("pointer jumped while clicking", p.moves.all { Math.abs(it.dx) + Math.abs(it.dy) < 1 })
        val d = Player().show(400) { hand("1000") }.show(170) { hand("1000", touch = 8) }.show(135) { hand("1000") }.show(170) { hand("1000", touch = 8) }.show(300) { hand("1000") }
        assertEquals(click + click, d.rest)
        val g = Player().show(400) { hand("1000") }.show(200) { hand("1000", touch = 8) }.show(600) { hand("1000", x = it, touch = 8) }.show(200) { hand("1000", x = 1f) }
        assertEquals(listOf(HandAction.Press, HandAction.Drag, HandAction.Release), g.rest)
        assertTrue(g.moves.sumOf { it.dx.toDouble() } > 500)
    }

    @Test fun buttonIsLetGoWhenTheHandLeaves() {
        assertEquals(click, Player().show(400) { hand("1000") }.show(300) { hand("1000", touch = 8) }.show(300) { null }.rest)
        // one missed picture doesn't
        assertEquals(click, Player().show(400) { hand("1000") }.show(200) { hand("1000", touch = 8) }.show(66) { null }.show(200) { hand("1000", touch = 8) }.show(200) { hand("1000") }.rest)
    }

    @Test fun rightClickAndScroll() {
        assertEquals(listOf(HandAction.RightClick), Player().show(400) { hand("1100") }.show(500) { hand("1011", touch = 12) }.show(300) { hand("1100") }.rest)
        val s = Player().show(400) { hand("1100") }.show(600) { hand("1100", y = it) }.show(200) { hand("1100", y = 1f) }
        assertTrue(s.out.all { it is HandAction.Scroll })
        assertTrue("${s.out}", s.out.sumOf { (it as HandAction.Scroll).steps } in 6..8)
        assertEquals(emptyList<HandAction>(), Player().show(400) { hand("1100", spread = 0.9f) }.show(600) { hand("1100", y = it, spread = 0.9f) }.out)
    }

    @Test fun palm() {
        assertEquals(listOf(HandAction.PlayPause), Player().show(4000, "Open_Palm") { hand("1111") }.out)
        assertEquals(2, Player().show(1000, "Open_Palm") { hand("1111") }.show(400) { null }.show(1000, "Open_Palm") { hand("1111") }.out.size)
        assertEquals(1, Player().show(1000, "Open_Palm") { hand("1111") }.show(66) { null }.show(1000, "Open_Palm") { hand("1111") }.out.size)
        // a hand that opens after a click and stays open
        assertEquals(click, Player().show(400) { hand("1000") }.show(200) { hand("1000", touch = 8) }.show(3000, "Open_Palm") { hand("1111") }.rest)
    }

    @Test fun skipping() {
        fun swipe(to: Float) = Player().show(400, "Open_Palm") { hand("1111") }.show(260) { hand("1111", x = to * it) }
        assertEquals(listOf(HandAction.Forward), swipe(1.8f).show(1500, "Open_Palm") { hand("1111", x = 1.8f) }.out)
        assertEquals(listOf(HandAction.Back), swipe(-1.8f).out)
        // the hand coming back
        assertEquals(listOf(HandAction.Forward), swipe(1.8f).show(300, "Open_Palm") { hand("1111", x = 1.8f) }.show(300, "Open_Palm") { hand("1111", x = 1.8f * (1 - it)) }.show(500, "Open_Palm") { hand("1111") }.out)
        // raised from the side, moved slowly, moved up
        assertEquals(emptyList<HandAction>(), Player().show(300, "Open_Palm") { hand("1111", x = 2f * it) }.show(300, "Open_Palm") { hand("1111", x = 2f) }.out)
        assertEquals(emptyList<HandAction>(), Player().show(300, "Open_Palm") { hand("1111") }.show(1500, "Open_Palm") { hand("1111", x = 1.8f * it) }.out)
        assertEquals(emptyList<HandAction>(), Player().show(400, "Open_Palm") { hand("1111") }.show(260) { hand("1111", y = -1.8f * it) }.out)
    }

    @Test fun fullScreen() {
        assertEquals(listOf(HandAction.FullScreen), Player().show(600, "Closed_Fist") { hand("0000") }.show(100) { hand("0000") }.show(2500, "Open_Palm") { hand("1111") }.out)
        assertEquals(emptyList<HandAction>(), Player().show(200, "Closed_Fist") { hand("0000") }.show(500, "Open_Palm") { hand("1111") }.out)
        assertEquals(emptyList<HandAction>(), Player().show(2000, "Closed_Fist") { hand("0000") }.out)
    }

    @Test fun volumeWhileHeld() {
        val up = Player().show(1600, "Thumb_Up") { hand("0000") }.out
        assertTrue("$up", up.size in 5..7 && up.all { it == HandAction.VolumeUp })
        assertEquals(HandAction.VolumeDown, Player().show(600, "Thumb_Down") { hand("0000") }.out.first())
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

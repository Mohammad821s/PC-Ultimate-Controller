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
    private fun hand(up: String, x: Float = 0f, y: Float = 0f, touch: Int = 0, near: Float = 0.1f, spread: Float = 0.3f, thumb: Int? = null): FloatArray {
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
            val kx = if (touch == 8) -0.3f else -0.1f
            put(touch - 2, kx, -1.4f); put(touch - 1, kx - 0.2f, -1.5f); put(touch, kx - 0.35f, -1.35f); put(4, kx - 0.35f - near, -1.35f)
        }
        if (up == "0000" && thumb == null) put(4, -0.15f, -1.0f) // over the closed fingers
        if (thumb != null) { // a fist with the thumb out
            put(2, -0.4f, -0.8f); put(4, -0.4f + 0.75f * Math.cos(Math.toRadians(thumb.toDouble())).toFloat(), -0.8f - 0.75f * Math.sin(Math.toRadians(thumb.toDouble())).toFloat())
        }
        return j
    }

    private inner class Player(val mirror: Boolean = false) {
        val c = HandCommands(); val out = ArrayList<HandAction>()
        /** [ms] of a pose at 30 pictures a second; [at] gives the joints for 0..1 of that time. */
        fun show(ms: Int, gesture: String = "None", mouth: Mouth? = null, at: (Float) -> FloatArray?): Player {
            val from = clock
            while (clock < from + ms) { out += c.next(clock, at((clock - from) / ms.toFloat()), 1f, gesture, 0.9f, mirror, mouth = mouth); clock += 33 }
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
        // fingers apart scroll too
        assertTrue(Player().show(400) { hand("1100", spread = 0.9f) }.show(600) { hand("1100", y = it, spread = 0.9f) }.out.size in 5..9)
    }

    @Test fun palm() {
        assertEquals(listOf(HandAction.PlayPause), Player().show(4000, "Open_Palm") { hand("1111") }.out)
        assertEquals(2, Player().show(1000, "Open_Palm") { hand("1111") }.show(400) { null }.show(1000, "Open_Palm") { hand("1111") }.out.size)
        assertEquals(1, Player().show(1000, "Open_Palm") { hand("1111") }.show(66) { null }.show(1000, "Open_Palm") { hand("1111") }.out.size)
        // a hand that opens after a click and stays open
        assertEquals(click, Player().show(400) { hand("1000") }.show(200) { hand("1000", touch = 8) }.show(3000, "Open_Palm") { hand("1111") }.rest)
    }

    @Test fun skipping() {
        val right = Player().show(700) { hand("0000", thumb = 0) }.show(1000, "Open_Palm") { hand("1111") }
        assertEquals(listOf(HandAction.Forward), right.out)
        assertEquals(listOf(HandAction.Back), Player().show(700) { hand("0000", thumb = 180) }.out)
        assertEquals(listOf(HandAction.Back), Player(mirror = true).show(700) { hand("0000", thumb = 0) }.out)
        assertEquals(3, Player().show(2500) { hand("0000", thumb = 10) }.out.size)
        assertEquals(emptyList<HandAction>(), Player().show(300) { hand("0000", thumb = 0) }.show(300) { null }.out)
        // between sideways and up: nothing rather than the wrong one
        assertEquals(emptyList<HandAction>(), Player().show(1000) { hand("0000", thumb = 44) }.out)
        assertTrue(Player().show(1000) { hand("0000", thumb = 95) }.out.all { it == HandAction.VolumeUp })
        // waving an open palm does nothing any more
        assertEquals(emptyList<HandAction>(), Player().show(300, "Open_Palm") { hand("1111") }.show(250, "Open_Palm") { hand("1111", x = 1.8f * it) }.show(250, "Open_Palm") { hand("1111", x = 1.8f * (1 - it)) }.out)
    }

    /** A hand that tilts looks longer or shorter; the pointer must not run away because of that. */
    @Test fun tiltingDoesNotMoveThePointer() {
        fun tilt(k: Float): FloatArray { // around the knuckles
            val j = hand("1000"); val cy = (j[11] + j[19] + j[27] + j[35]) / 4
            return FloatArray(42) { if (it % 2 == 1) cy + (j[it] - cy) * k else j[it] }
        }
        val p = Player().show(400) { hand("1000") }.show(2000) { tilt(1f - 0.12f * Math.sin(it * 12.0).toFloat()) }
        assertTrue("${p.moves.size}", Math.abs(p.moves.sumOf { it.dy.toDouble() }) < 5)
    }

    private val recorded: Map<Int, List<FloatArray>> by lazy {
        javaClass.getResource("/hands.csv")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { l -> l.split(",") }.groupBy({ it[0].toInt() }, { l -> FloatArray(42) { 0.5f + l[it + 1].toFloat() * 0.3f } })
    }

    @Test fun recordedHands() {
        val open = recorded[0]!!; val fist = recorded[1]!!; val point = recorded[2]!!; val ok = recorded[3]!!
        fun share(l: List<FloatArray>, start: (Int) -> FloatArray, what: HandAction) = l.indices.count { i ->
            Player().show(300) { start(i) }.show(500) { l[i] }.out.contains(what) } * 100 / l.size
        val clicks = share(ok, { open[it] }, HandAction.Press)
        val fistFromOpen = share(fist, { open[it] }, HandAction.Press)
        val fistFromPoint = share(fist, { point[it] }, HandAction.Press)
        val pointing = share(point, { open[it] }, HandAction.Press)
        val opening = share(open, { point[it] }, HandAction.Press)
        println("real clicks $clicks%, wrong: open to fist $fistFromOpen%, point to fist $fistFromPoint%, pointing $pointing%, opening $opening%")
        assertTrue("clicks $clicks", clicks >= 85)
        assertTrue("wrong $fistFromOpen $fistFromPoint $pointing $opening", fistFromOpen <= 1 && fistFromPoint <= 5 && pointing <= 1 && opening <= 1)
    }

    /** Clicking from the front, the sides, above, below and behind; and hands that do something else from the same places. */
    @Test fun clicksFromEverySide() {
        val rows = javaClass.getResource("/angles.csv")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(",") }
        val results = rows.groupBy { it[0] to "${it[1]},${it[2]}" }.map { (k, v) ->
            val c = HandCommands(); val out = ArrayList<HandAction>(); var now = 1000L
            for (r in v.sortedBy { it[3].toInt() }) {
                now += 33
                out += if (r[4] == "-") c.next(now, null, 4 / 3f, "", 0f) else c.next(now, FloatArray(42) { r[4 + it].toFloat() }, 4 / 3f, "None", 0f, world = FloatArray(63) { r[46 + it].toFloat() })
            }
            repeat(8) { now += 33; out += c.next(now, null, 4 / 3f, "", 0f) }
            Triple(k.first, k.second, out.filter { it is HandAction.Press || it is HandAction.Release || it is HandAction.RightClick })
        }
        for ((what, l) in results.groupBy { it.first }) {
            val good = l.filter { if (what.startsWith("click")) it.third == click else it.third.isEmpty() }
            println("$what: ${good.size} of ${l.size}; not from ${(l - good.toSet()).map { it.second }}")
            assertTrue("$what ${good.size} of ${l.size}", good.size >= if (what.startsWith("click")) l.size - 2 else l.size)
        }
    }

    private fun with(id: String, change: (Tune) -> Tune) = HandCommands { BuiltIn.of(it).normal.let { t -> if (it == id) change(t) else t } }
    private fun HandCommands.play(ms: Int, gesture: String = "None", at: (Float) -> FloatArray?): List<HandAction> {
        val out = ArrayList<HandAction>(); val from = clock
        while (clock < from + ms) { out += next(clock, at((clock - from) / ms.toFloat()), 1f, gesture, 0.9f); clock += 33 }
        return out
    }

    @Test fun timesCanBeSet() {
        val palm = { _: Float -> hand("1111") }
        assertEquals(listOf(HandAction.PlayPause), with("play") { it.copy(hold = 100) }.play(300, "Open_Palm", palm))
        assertEquals(emptyList<HandAction>(), HandCommands().play(300, "Open_Palm", palm))
        assertEquals(emptyList<HandAction>(), with("play") { it.copy(hold = 1500) }.play(1400, "Open_Palm", palm))
        // volume: once only, or more often
        val up = { _: Float -> hand("0000", thumb = 90) }
        assertEquals(1, with("volume") { it.copy(every = 0) }.play(3000, "Thumb_Up", up).size)
        assertTrue(with("volume") { it.copy(hold = 100, every = 100) }.play(1000, "Thumb_Up", up).size >= 7)
        // a click that has to be held, and the pointer's speed
        val c = with("click") { it.copy(hold = 600) }
        c.play(300) { hand("1000") }
        assertEquals(emptyList<HandAction>(), c.play(400) { hand("1000", touch = 8) }.filter { it !is HandAction.Move })
        assertEquals(listOf(HandAction.Press), c.play(400) { hand("1000", touch = 8) })
        fun far(k: Float) = with("move") { it.copy(speed = k) }.let { m -> m.play(200) { hand("1000") }; m.play(600) { hand("1000", x = it) } }.filterIsInstance<HandAction.Move>().sumOf { it.dx.toDouble() }
        assertEquals(far(1f) * 2, far(2f), far(1f) * 0.02)
    }

    @Test fun fullScreen() {
        assertEquals(listOf(HandAction.FullScreen), Player().show(600, "Closed_Fist") { hand("0000") }.show(100) { hand("0000") }.show(2500, "Open_Palm") { hand("1111") }.out)
        assertEquals(emptyList<HandAction>(), Player().show(200, "Closed_Fist") { hand("0000") }.show(500, "Open_Palm") { hand("1111") }.out)
        assertEquals(emptyList<HandAction>(), Player().show(2000, "Closed_Fist") { hand("0000") }.out)
    }

    /** The lips are where the middle of the raised index finger is; a face is about twice as long as a hand. */
    private val lips = Mouth(0.5f - 0.3f * L, 0.6f - 1.75f * L, 1.8f * L, 0f)

    @Test fun fingerOnLipsMutes() {
        val once = listOf(HandAction.Mute)
        assertEquals(once, Player().show(700, mouth = lips) { hand("1000") }.rest)
        // however long it stays, also when a few pictures are missed or the hand hides the face
        assertEquals(once, Player().show(700, mouth = lips) { hand("1000") }.show(200) { null }.show(2500, mouth = lips) { hand("1000") }.rest)
        assertEquals(once, Player().show(100, mouth = lips) { hand("1000") }.show(600) { hand("1000") }.rest)
        // away and back again: sound on
        assertEquals(once + once, Player().show(700, mouth = lips) { hand("1000") }.show(900, mouth = lips) { null }.show(700, mouth = lips) { hand("1000") }.rest)
        // the pointer rests meanwhile
        assertEquals(once, Player().show(700, mouth = lips) { hand("1000", y = it * 0.05f) }.out)
        // opening the hand afterwards is not play or pause
        assertEquals(once, Player().show(700, mouth = lips) { hand("1000") }.show(2000, "Open_Palm", lips) { hand("1111") }.rest)
    }

    @Test fun pointingNearTheFaceDoesNotMute() {
        val none = emptyList<HandAction>()
        assertEquals(none, Player().show(1500) { hand("1000") }.rest) // no face
        assertEquals(none, Player().show(300, mouth = lips) { hand("1000") }.show(300) { null }.rest) // too short
        assertEquals(none, Player().show(1500, mouth = lips.copy(x = lips.x + 0.1f)) { hand("1000") }.rest) // beside the mouth
        assertEquals(none, Player().show(1500, mouth = lips.copy(face = 0.9f * L)) { hand("1000") }.rest) // held out to the camera
        assertEquals(none, Player().show(1500, mouth = lips.copy(lean = 1.5f)) { hand("1000") }.rest) // across the face
        val passing = Player().show(400, mouth = lips) { hand("1000", x = -1.5f) }.show(600, mouth = lips) { hand("1000", x = -1.5f + 3 * it) }.show(300, mouth = lips) { hand("1000", x = 1.5f) }
        assertEquals(none, passing.rest)
        assertTrue(passing.moves.sumOf { it.dx.toDouble() } > 1000)
        // other gestures in front of the mouth stay what they are
        assertEquals(listOf(HandAction.PlayPause), Player().show(1500, "Open_Palm", lips) { hand("1111") }.rest)
        assertTrue(Player().show(400, mouth = lips) { hand("1100") }.show(600, mouth = lips) { hand("1100", y = it) }.rest.all { it is HandAction.Scroll })
    }

    /** Real people with a finger on their lips; the other real hands with a mouth at the same place. The file isn't in the project (HaGRID, own licence). */
    @Test fun recordedHush() {
        val all = (javaClass.getResource("/hush.csv") ?: return).readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { l -> l.split(",").let { it[0] to FloatArray(42) { i -> 0.5f + it[i + 1].toFloat() * 0.2f } } }
        fun mutes(j: FloatArray): Boolean {
            val len = Math.hypot((j[0] - j[18]).toDouble(), (j[1] - j[19]).toDouble()).toFloat()
            // the lips are at the last joint of the index finger
            return Player().show(900, mouth = Mouth(j[14], j[15], len * 1.7f, 0f)) { j }.out.contains(HandAction.Mute)
        }
        all.groupBy({ it.first }, { mutes(it.second) }).forEach { (k, v) ->
            val share = v.count { it } * 100 / v.size
            println("finger on the lips, $k: $share% of ${v.size}")
            if (k == "mute") assertTrue("$share", share >= 95) else assertTrue("$k $share", share <= 5)
        }
    }

    @Test fun volumeWhileHeld() {
        val up = Player().show(1600, "Thumb_Up") { hand("0000", thumb = 90) }.out
        assertTrue("$up", up.size in 5..7 && up.all { it == HandAction.VolumeUp })
        assertEquals(HandAction.VolumeDown, Player().show(600, "Thumb_Down") { hand("0000", thumb = -90) }.out.first())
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
        assertEquals(1280 to 720, HandLogic.size(all, 1920, 1080))
        assertEquals(1280 to 720, HandLogic.size(emptyList(), 1280, 720))
    }
}

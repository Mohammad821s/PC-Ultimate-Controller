package com.mohammad.pcultimate

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class GesturesTest {
    private val models = Models(HandMesh.read(File("src/main/assets/hand3d.bin").readBytes()), FaceMesh.read(File("src/main/assets/face3d.bin").readBytes()))
    private val rig = models.rig
    /** real hands from photos, found by the same model as in the app */
    private val real = File("src/test/resources/space.csv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { l ->
        val p = l.split(","); p[0] to HandRig.read(List(21) { V3(p[1 + it * 3].toFloat(), p[2 + it * 3].toFloat(), p[3 + it * 3].toFloat()) })
    }
    private fun fits(p: HandPose, h: HandRead, s: Strict = Strict.NORMAL) = Match.hand(p, HandRig.read(rig.pose(p.shape).landmarks), h, s).max()

    @Test fun rigFollowsTheNumbers() {
        val r = java.util.Random(3)
        repeat(200) {
            val s = HandShape(FloatArray(15) { i -> val f = i / 3; val w = i % 3; HandShape.low(f, w) + r.nextFloat() * (HandShape.high(f, w) - HandShape.low(f, w)) })
            val back = HandRig.read(rig.pose(s).landmarks).shape
            for (i in 0..14) if (i != 2) assertEquals("$i of ${s.v.toList()}", s.v[i], back.v[i], 12f)
        }
    }

    @Test fun shapedByHandFitsRealHands() {
        val want = mapOf("fist" to "00000", "one" to "01000", "peace" to "01100", "rock" to "01001", "three" to "01110", "three2" to "11100", "palm" to "11111", "four" to "01111", "pinkie" to "00001",
            "call" to "10001", "three3" to "01101", "middle_finger" to "00100")
        for ((n, up) in want) {
            val p = HandPose(HandShape.of(up))
            val spread = if (n == "three" || n == "peace") 1.6f else 1.3f
            val own = fits(p, real.getValue(n))
            println("$n own ${"%.2f".format(own)} others " + real.filter { it.key != n }.mapValues { fits(p, it.value) }.entries.sortedBy { it.value }.take(4).joinToString { "${it.key} ${"%.2f".format(it.value)}" })
            assertTrue("$n $own", own < spread)
        }
    }

    @Test fun recordedOnesAreToldApart() {
        // the same pose seen from the back of the hand, or with the fingers together, may count as the same
        val alike = listOf(setOf("peace", "peace_inverted"), setOf("stop", "stop_inverted", "palm", "four", "grabbing"), setOf("two_up", "two_up_inverted", "peace_inverted"), setOf("three", "three3"),
            setOf("one", "mute"), setOf("fist", "point"), setOf("like", "dislike", "call"), setOf("grip", "ok"),
            setOf("like", "grip")) // that photo is from the side, its fingers look half open
        for ((n, h) in real) {
            val p = HandPose(h.shape.limited())
            assertTrue("$n itself ${fits(p, h)}", fits(p, h) < 1f)
            for ((o, x) in real) if (o != n && alike.none { n in it && o in it }) assertTrue("$n is not $o: ${fits(p, x)}", fits(p, x) > 1f)
        }
    }

    @Test fun directionMatters() {
        val like = real.getValue("like"); val p = HandPose(like.shape.limited())
        assertTrue(fits(p.copy(direction = like.direction), like) < 1f)
        assertTrue(fits(p.copy(direction = like.direction), real.getValue("dislike")) > 1f)
        assertTrue(real.getValue("palm").facing > 0 && real.getValue("peace_inverted").facing < 0)
    }

    @Test fun thumbTouchesEveryFinger() {
        for (f in 1..4) {
            val s = rig.touching(HandShape.OPEN, f)
            val r = HandRig.read(rig.pose(s).landmarks)
            println("touch $f ${s.v.map { it.toInt() }} ${r.touch.toList()}")
            assertTrue("$f ${r.touch[f - 1]}", r.touch[f - 1] < 0.24f)
        }
        assertTrue(fits(HandPose(rig.touching(HandShape.OPEN, 1)), real.getValue("ok")) < 1.25f)
        for (b in BuiltIn.all.filter { it.id == "click" || it.id == "right" }) println(b.id + HandRig.read(rig.pose(b.hand.shape).landmarks).touch.toList())
    }

    // ---- faces

    private fun raw(vararg v: Pair<String, Float>) = mapOf(*v)

    @Test fun faceFromHowItRests() {
        val r = FaceReader(); var t = 0L
        val calm = raw("browOuterUpLeft" to 0.3f, "eyeBlinkLeft" to 0.1f, "eyeBlinkRight" to 0.12f)
        repeat(40) { t += 33; r.next(t, calm, floatArrayOf(8f, -5f, 0f)) }
        val still = r.next(t + 33, calm, floatArrayOf(8f, -5f, 0f))
        assertTrue(still.values.all { it < 0.05f })
        val wink = r.next(t + 66, calm + raw("eyeBlinkLeft" to 0.7f, "eyeBlinkRight" to 0.3f, "eyeSquintLeft" to 0.5f), floatArrayOf(8f, -5f, 0f))
        assertEquals(setOf("eyeL"), FaceReader.meant(wink).keys)
        val turned = r.next(t + 99, calm, floatArrayOf(35f, -5f, 0f))
        assertTrue(turned.getValue("turnL") > 0.6f)
    }

    @Test fun headMatrix() {
        val t = Turn.view(20f, -10f, 15f)
        val m = floatArrayOf(t.a.x, t.a.y, t.a.z, 0f, t.b.x, t.b.y, t.b.z, 0f, t.c.x, t.c.y, t.c.z, 0f, 1f, 2f, -40f, 1f)
        val h = FaceReader.head(m)!!
        assertEquals(20f, h[0], 0.1f); assertEquals(-10f, h[1], 0.1f); assertEquals(15f, h[2], 0.1f)
        val rows = FloatArray(16) { m[it % 4 * 4 + it / 4] }
        assertArrayEquals(h, FaceReader.head(rows), 0.01f)
    }

    private val wink = Gesture("w", "Wink", face = mapOf("eyeL" to 0.9f), command = Command.media[0])

    private fun play(list: List<Gesture>, ms: Int, f: Map<String, Float>?, o: OwnGestures, from: Long, h: HandRead? = null): List<String> {
        val out = ArrayList<String>(); var t = from
        while (t < from + ms) { out += o.next(t, list, h, f).map { it.id }; t += 33 }
        return out
    }

    @Test fun winkButNotBlink() {
        val l = listOf(wink)
        fun run(ms: Int, f: Map<String, Float>) = OwnGestures(rig).let { play(l, ms, f, it, 1000) + play(l, 400, emptyMap(), it, 1000L + ms) }
        assertEquals(listOf("w"), run(700, mapOf("eyeL" to 0.8f, "eyeR" to 0.25f)))
        assertEquals("a blink", emptyList<String>(), run(200, mapOf("eyeL" to 0.9f, "eyeR" to 0.85f)))
        assertEquals("asleep", emptyList<String>(), run(3000, mapOf("eyeL" to 0.9f, "eyeR" to 0.85f)))
        assertEquals("too short", emptyList<String>(), run(250, mapOf("eyeL" to 0.9f, "eyeR" to 0.1f)))
    }

    @Test fun theMoreExactOneWins() {
        val both = Gesture("b", "Wink and smile", face = mapOf("eyeL" to 0.9f, "smileL" to 0.8f), command = Command.media[1])
        val f = mapOf("eyeL" to 0.8f, "eyeR" to 0.1f, "smileL" to 0.7f, "smileR" to 0.1f)
        assertEquals(listOf("b"), play(listOf(wink, both), 800, f, OwnGestures(rig), 1000))
        assertEquals(listOf("w"), play(listOf(wink, both), 800, f - "smileL", OwnGestures(rig), 1000))
    }

    @Test fun builtInOnesCanBeChanged() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        GestureStore.load(c)
        assertNull(GestureStore.instead(HandAction.VolumeUp))
        val page = Shortcut("", "Channel", "website", url = "https://www.youtube.com/@name", browser = "C:\\x\\chrome.exe", profile = "Work", opens = "app")
        val t = BuiltIn.of("volume").normal.copy(hold = 100, every = 0, strict = Strict.EXACT, does = listOf(Command.open(page), null))
        GestureStore.tune(c, "volume", t)
        assertEquals("Channel", GestureStore.instead(HandAction.VolumeUp)!!.label)
        assertNull(GestureStore.instead(HandAction.VolumeDown))
        // as it is written down and read again
        val back = Tune.fromJson(org.json.JSONObject(t.toJson().toString()), BuiltIn.of("volume").normal)
        assertEquals(t, back)
        val s = back.does[0]!!.target!!
        assertEquals(listOf("website", page.url, page.browser, "Work", "app"), listOf(s.type, s.url, s.browser, s.profile, s.opens))
        GestureStore.tune(c, "volume", BuiltIn.of("volume").normal)
        assertTrue(GestureStore.tunes.isEmpty())
        // every new gesture is held for half a second; a tenth is the least
        assertEquals(500, Gesture("", "").hold); assertEquals(100, Gesture.SHORTEST)
        assertTrue(BuiltIn.all.filter { it.hold > 0 && it.id != "click" && it.id != "right" }.all { it.hold == 500 })
        assertEquals("@name", TargetDraft(page.copy(name = "")).ownName)
        assertEquals("netflix.com", TargetDraft(Shortcut("", "", "website", url = "https://www.netflix.com/")).ownName)
    }

    @Test fun repeatsOnlyWhenAsked() {
        val rock = Gesture("r", "Rock", HandPose(real.getValue("rock").shape.limited()), command = Command.media[2])
        val o = OwnGestures(rig)
        assertEquals(1, play(listOf(rock), 2000, null, o, 1000, real.getValue("rock")).size)
        assertTrue(o.busy)
        play(listOf(rock), 300, null, o, 3000, real.getValue("palm")); assertFalse(o.busy)
        assertTrue(play(listOf(rock.copy(repeat = true)), 2000, null, OwnGestures(rig), 1000, real.getValue("rock")).size in 5..8)
        assertEquals(0, play(listOf(rock.copy(on = false)), 2000, null, OwnGestures(rig), 1000, real.getValue("rock")).size)
    }

    @Test fun savedAndReadAgain() {
        val g = Gesture("x", "Mine", HandPose(HandShape.of("01001"), listOf(false, true, true, true, true), -45f, -1), command = Command.ofKeys(listOf("ctrl", "shift", "a")), hold = 650, strict = Strict.EXACT, repeat = true)
        assertEquals(g, Gesture.fromJson(JSONObject(g.toJson().toString())))
        assertEquals(wink, Gesture.fromJson(JSONObject(wink.toJson().toString())))
        assertEquals("Ctrl + Shift + A", g.command!!.label)
        assertNull(Gesture.fromJson(JSONObject("{\"id\":\"a\",\"name\":\"b\"}")))
    }

    // ---- copying and dragging

    @Test fun copiesAStillHand() {
        val h = real.getValue("rock"); val c = Copier(false); var t = 1000L; var got: HandPose? = null
        val r = java.util.Random(5)
        fun shaky() = HandRead(HandShape(FloatArray(15) { h.shape.v[it] + r.nextGaussian().toFloat() * 3 }), h.touch, h.direction, h.facing, h.turn)
        while (got == null && t < 6000) { got = c.hand(t, shaky()); t += 33 }
        assertTrue("$t", t in 3300..4200)
        assertTrue(fits(got!!, h) < 0.6f)
        // a hand that keeps changing isn't copied
        val m = Copier(false); var n: HandPose? = null; val names = listOf("rock", "palm", "fist", "peace")
        for (k in 0 until 200) if (n == null) n = m.hand(1000L + k * 33, real.getValue(names[k / 12 % 4]))
        assertNull(n)
    }

    @Test fun copiesAnExpression() {
        val c = Copier(true); var t = 1000L; var got: Map<String, Float>? = null
        repeat(30) { t += 33; assertNull(c.face(t, mapOf("eyeL" to 0.05f), true)) }
        while (got == null && t < 9000) { t += 33; got = c.face(t, mapOf("eyeL" to 0.8f, "eyeR" to 0.3f, "squint" to 0.4f, "smileL" to 0.5f, "smileR" to 0.1f), true) }
        assertEquals(setOf("eyeL", "smileL"), got!!.keys)
        assertEquals(1f, Match.face(got, mapOf("eyeL" to 0.42f, "smileL" to 0.3f), Strict.NORMAL), 0.1f)
    }

    @Test fun draggedFingerFollows() {
        val e = Eye(Scene(hand = HandShape.OPEN, yaw = -16f, pitch = 6f, raise = 0.09f), 0.9f)
        // the tip of the index finger pulled down in front of the palm, then a middle joint
        val base = e.project(rig.pose(HandShape.OPEN).landmark(8))
        val to = androidx.compose.ui.geometry.Offset(base.x + 0.02f, base.y + 0.22f)
        var s = HandShape.OPEN
        for (k in 1..12) s = pullHand(rig, s, 10, androidx.compose.ui.geometry.Offset(base.x + 0.02f * k / 12, base.y + 0.22f * k / 12), e)
        val now = e.project(rig.pose(s).landmark(8))
        assertEquals(to.x, now.x, 0.02f); assertEquals(to.y, now.y, 0.02f)
        assertTrue("${s.fold(1)}", s.fold(1) > 50f)
        for (f in listOf(0, 2, 3, 4)) for (k in 0..2) assertEquals(HandShape.OPEN[f, k], s[f, k], 0.001f)
    }

    @Test fun draggedFaceFollows() {
        val m = models.face; val e = Eye(Scene(raise = 0.09f), 0.9f)
        fun pull(h: Int, dx: Float, dy: Float, from: Map<String, Float> = emptyMap()): Map<String, Float> {
            val p = e.project(m.hold(h, from)); FaceDrag.begin(h, from)
            return FaceDrag.pull(m, h, from, androidx.compose.ui.geometry.Offset(p.x + dx, p.y + dy), e).first
        }
        assertEquals(setOf("browL"), pull(0, 0f, -0.03f).keys)
        assertEquals(setOf("browD"), pull(1, 0f, 0.03f).keys)
        assertEquals(setOf("eyeR"), pull(3, 0f, 0.02f).keys)
        assertEquals(setOf("open"), pull(6, 0f, 0.05f).keys)
        assertEquals(setOf("smileL"), pull(4, -0.02f, -0.02f).keys) // own left is on the left, like in a mirror
        assertTrue("turnL" in pull(7, -0.08f, 0f)); assertTrue("headD" in pull(7, 0f, 0.08f))
        assertEquals(setOf("browR", "eyeL"), pull(1, 0f, -0.03f, mapOf("eyeL" to 1f)).keys)
    }

    // ---- models

    @Test fun modelsAreWhole() {
        val f = models.face
        f.set(emptyMap(), FloatArray(9)); val calm = f.at.copyOf()
        for (c in FaceControl.all.filter { it.moves.isNotEmpty() }) {
            f.set(mapOf(c.id to 1f), FloatArray(9) { i -> if (i in c.lights) 1f else 0f })
            assertTrue(c.id, f.at.indices.count { abs(f.at[it] - calm[it]) > 0.004f } > 20)
            assertTrue(c.id, f.glow.count { it > 0.5f } > 20)
        }
        // the lower lip goes down with an open mouth; the person's left brow is at +x
        assertTrue(f.holdBy(6, "open").y < -0.05f)
        assertTrue(f.hold(0, emptyMap()).x > 0 && f.holdBy(0, "browL").y > 0.01f)
        // what is on the screen and what the fingers touch are the same place
        val e = Eye(Scene(hand = HandShape.OPEN, yaw = 25f, pitch = -10f, roll = 30f, raise = 0.1f), 0.8f)
        val p = V3(0.3f, 1.4f, 0.2f); val m = e.matrix()
        val x = FloatArray(4) { r -> m[r] * p.x + m[4 + r] * p.y + m[8 + r] * p.z + m[12 + r] }
        val q = e.project(p)
        assertEquals(q.x, (x[0] / x[3] + 1) / 2, 1e-4f); assertEquals(q.y, (1 - x[1] / x[3]) / 2, 1e-4f)
    }
}

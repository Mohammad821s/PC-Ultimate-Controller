package com.mohammad.pcultimate

import org.junit.Assert.*
import org.junit.Test

class FaceLogicTest {
    private val wide = 16 / 9f

    private fun inside(a: Area, w: Int, h: Int) = a.x >= 0 && a.y >= 0 && a.x + a.w <= w && a.y + a.h <= h
    private fun box(l: Float, t: Float, r: Float, b: Float) = floatArrayOf(l, t, r, b, (l + r) / 2, (t + b) / 2)

    @Test fun searchCoversThePicture() {
        for ((w, h) in listOf(1280 to 720, 720 to 1280, 640 to 360, 640 to 480)) {
            val s = FaceLogic.search(w, h)
            assertTrue("$s", s.all { inside(it, w, h) })
            for (x in 5 until w step 20) for (y in 5 until h step 20)
                assertTrue(s.drop(4).any { x in it.x..it.x + it.w && y in it.y..it.y + it.h })
        }
    }

    @Test fun followsWithoutJumping() {
        val w = 1280; val h = 720
        var a = FaceLogic.follow(Area(0, 0, w, h), box(.5f, .4f, .56f, .52f), w, h)
        assertTrue("$a", inside(a, w, h) && a.w in 200..260)
        val first = a
        // small movements: the same part
        for (i in 0..10) a = FaceLogic.follow(a, box(.5f + i * .001f, .4f, .56f + i * .001f, .52f), w, h)
        assertEquals(first, a)
        // walking through the whole picture, coming closer until the face fills it
        for (i in 0..100) {
            val s = .06f + i * .004f; val x = i * .0053f
            a = FaceLogic.follow(a, box(x, 0f, x + s, s * wide), w, h)
            assertTrue("$i $a", inside(a, w, h))
            assertTrue("$i $a", a.x <= x * w + 1 && a.x + a.w >= (x + s) * w - 1 && a.y + a.h >= s * wide * h - 1)
        }
        assertEquals(Area(0, 0, w, h), a)
    }

    private fun run(f: Framing, from: Long, ms: Int, x: Float, y: Float, height: Float, aspect: Float): List<View> =
        (0 until ms / 33).map { f.next(from + it * 33, x, y, height, aspect) }
    private fun check(v: View, aspect: Float) {
        val h = v.w * aspect / wide
        assertTrue("$v", v.x - v.w / 2 > -1e-3 && v.x + v.w / 2 < 1.001 && v.y - h / 2 > -1e-3 && v.y + h / 2 < 1.001)
    }

    @Test fun framing() {
        for (aspect in listOf(wide, 1 / wide, 4 / 3f)) {
            val f = Framing()
            assertEquals(minOf(1f, wide / aspect), f.next(0, 0f, 0f, 0f, aspect).w, 1e-4f)
            val a = run(f, 33, 4000, 0.7f, 0.4f, 0.12f, aspect); a.forEach { check(it, aspect) }
            val v = a.last()
            // the face is in the view, near its middle
            assertTrue("$aspect $v", Math.abs(0.7f - v.x) < v.w * 0.35f)
            // no jumps on the way
            a.zipWithNext { p, q -> assertTrue(Math.abs(p.x - q.x) < 0.06f && Math.abs(p.y - q.y) < 0.06f && Math.abs(p.w - q.w) < 0.08f) }
            // a nodding head doesn't move the camera
            val still = (0..60).map { f.next(5000L + it * 33, 0.7f + 0.01f * Math.sin(it * 0.5).toFloat(), 0.4f, 0.12f, aspect) }
            assertEquals(1, still.takeLast(30).toSet().size)
            // gone: waits, then opens up
            val gone = run(f, 7100, 8000, 0f, 0f, 0f, aspect); gone.forEach { check(it, aspect) }
            assertEquals(gone[0], gone[50])
            assertTrue(gone.last().w > 0.95f * minOf(1f, wide / aspect))
        }
        // close to the camera: the widest view, no zoom
        assertEquals(1f, run(Framing(), 0, 4000, 0.5f, 0.5f, 0.6f, wide).last().w, 0.02f)
        // far away: never closer than the limit
        assertTrue(run(Framing(), 0, 6000, 0.5f, 0.5f, 0.03f, wide).last().w > 0.44f)
    }

    @Test fun faceMeasures() {
        val p = FloatArray(956) { 0.5f }
        fun put(i: Int, x: Float, y: Float) { p[i * 2] = x; p[i * 2 + 1] = y }
        put(10, 0.5f, 0.3f); put(152, 0.5f, 0.6f); put(13, 0.5f, 0.52f); put(14, 0.5f, 0.54f)
        val m = FaceSeen(p, 2f).mouth
        assertEquals(1f, m.x, 1e-4f); assertEquals(0.53f, m.y, 1e-4f); assertEquals(0.3f, m.face, 1e-4f); assertEquals(0f, m.lean, 1e-4f)
    }

    @Test fun netLines() {
        val (outline, net) = FaceLogic.lines(java.io.File("src/main/assets/face_lines.txt").readText())
        assertTrue(net.size > 2000 && outline.size > 200)
        assertTrue((net + outline).all { it in 0..477 })
    }
}

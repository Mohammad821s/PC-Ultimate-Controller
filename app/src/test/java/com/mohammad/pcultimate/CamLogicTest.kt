package com.mohammad.pcultimate

import org.junit.Assert.*
import org.junit.Test

class CamLogicTest {
    @Test fun upright() {
        // usual sensors: back 90, front 270
        assertEquals(90, CamLogic.rotation(90, false, 0, 0))
        assertEquals(270, CamLogic.rotation(270, true, 0, 0))
        // on its side, top to the left (270): both cameras are level
        assertEquals(0, CamLogic.rotation(90, false, 270, 0))
        assertEquals(0, CamLogic.rotation(270, true, 270, 0))
        assertEquals(180, CamLogic.rotation(90, false, 90, 0))
        assertEquals(180, CamLogic.rotation(270, true, 90, 0))
        assertEquals(90, CamLogic.rotation(270, true, 90, 270))
    }

    @Test fun snapping() {
        assertEquals(0, CamLogic.snap(50, 0))
        assertEquals(90, CamLogic.snap(70, 0))
        assertEquals(0, CamLogic.snap(340, 0))
        assertEquals(270, CamLogic.snap(290, 0))
        assertEquals(0, CamLogic.snap(350, 270))
        assertEquals(90, CamLogic.snap(-1, 90))
    }

    @Test fun sizes() {
        val all = listOf(4000 to 3000, 3840 to 2160, 1920 to 1080, 1440 to 1080, 1280 to 720, 960 to 720, 720 to 480, 640 to 480)
        assertEquals(1280 to 720, CamLogic.size(all, 720))
        assertEquals(1920 to 1080, CamLogic.size(all, 1080))
        assertEquals(720 to 480, CamLogic.size(all - (1280 to 720) - (1920 to 1080), 480))
        assertEquals(1280 to 720, CamLogic.size(emptyList(), 720))
    }

    @Test fun light() {
        val r = listOf(15 to 15, 15 to 30, 7 to 30, 24 to 24, 30 to 30, 60 to 60)
        assertEquals(15 to 30, CamLogic.fpsRange(r, 30))
        assertEquals(24 to 24, CamLogic.fpsRange(r, 24))
        assertNull(CamLogic.fpsRange(emptyList(), 30))
    }

    @Test fun cutting() {
        val f = ByteArray(40_000) { it.toByte() }
        val p = CamLogic.pieces(f, true, 16_383)
        assertEquals(listOf(3, 3, 1), p.map { it[0].toInt() })
        assertArrayEquals(f, p.fold(ByteArray(0)) { a, b -> a + b.copyOfRange(1, b.size) })
        assertTrue(p.all { it.size <= 16_384 })
    }

    /** A 6 Mbit camera on a 1.5 Mbit line: the delay stays short, and the quality returns when the line does. */
    @Test fun slowLine() {
        val pace = CamPace(6_000_000)
        var waiting = 0L; var worst = 0L; var sent = 0
        fun seconds(n: Int, line: Long) = repeat(n * 30) { i ->
            waiting = maxOf(0, waiting - line / 8 / 30)
            if (pace.wantsKey(waiting) || i % 120 == 0) { if (pace.allow(waiting, true)) { waiting += pace.bitrate / 8 / 30 * 4; sent++ } }
            else if (pace.allow(waiting, false)) { waiting += pace.bitrate / 8 / 30; sent++ }
            if (i % 15 == 0) pace.tick(waiting)
        }
        seconds(5, 1_500_000)
        sent = 0
        repeat(20) { seconds(1, 1_500_000); worst = maxOf(worst, waiting * 8000 / 1_500_000) }
        assertTrue("bitrate ${pace.bitrate}", pace.bitrate in 500_000..2_000_000)
        assertTrue("delay $worst ms", worst < 900)
        assertTrue("sent $sent of 600", sent > 420)
        seconds(30, 50_000_000)
        assertEquals(6_000_000, pace.bitrate)
        assertFalse(pace.skipping)
    }
}

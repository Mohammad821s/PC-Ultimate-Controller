package com.mohammad.pcultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayTest {
    @Test fun outsideAddresses() {
        assertTrue(PcPlay.outside("100.109.146.112")); assertTrue(PcPlay.outside("100.64.0.1"))
        assertFalse(PcPlay.outside("192.168.1.88")); assertFalse(PcPlay.outside("100.128.0.1")); assertFalse(PcPlay.outside("pc"))
    }

    @Test fun homeAddressWinsWhenBothAnswer() = ServerSocket(0).use { s ->
        assertEquals("127.0.0.1", PcPlay.reach(listOf("127.0.0.1", "localhost"), s.localPort, 500))
        // the first can't be reached: the next one is used
        assertEquals("localhost", PcPlay.reach(listOf("192.0.2.1", "localhost"), s.localPort, 500))
    }

    @Test fun nobodyAnswers() {
        val port = ServerSocket(0).use { it.localPort }
        assertNull(PcPlay.reach(listOf("127.0.0.1"), port, 500)); assertNull(PcPlay.reach(emptyList(), port))
    }

    @Test fun frameRatesTheScreenCanShow() {
        assertEquals(listOf(30, 60, 90, 120), StreamPrefs.fpsChoices(120.00001f))
        assertEquals(listOf(30, 60), StreamPrefs.fpsChoices(60f))
        assertEquals(listOf(30, 60, 90, 120), StreamPrefs.fpsChoices(119.88f))
    }

    @Test fun eachStepIsLighterAndItEnds() {
        var s = StreamSettings(height = "native", fps = 120); var size = 2960 to 1848; var mbps = 60; var n = 0
        while (true) {
            val next = PlayActivity.lowerStream(s, size, mbps) ?: break
            assertTrue(next.mbps < mbps); assertTrue(next.fps <= s.fps); assertTrue(next.height.toInt() <= size.second)
            s = next; size = s.height.toInt() * 16 / 9 to s.height.toInt(); mbps = s.mbps
            assertTrue(++n < 10)
        }
        assertEquals("720", s.height); assertEquals(60, s.fps)
    }
}

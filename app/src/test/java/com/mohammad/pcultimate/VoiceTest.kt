package com.mohammad.pcultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlin.random.Random

class VoiceTest {
    /** loudness of each part as (rms, ms); returns when it ended and how */
    private fun run(vararg parts: Pair<Float, Int>): Pair<Int, SpeechEnd.Is> {
        val e = SpeechEnd(); val r = Random(4); var t = 0
        for ((rms, ms) in parts) repeat(ms / 20) { t += 20; val s = e.add(rms * (0.8f + r.nextFloat() * 0.4f)); if (s != SpeechEnd.Is.LISTENING) return t to s }
        return t to SpeechEnd.Is.LISTENING
    }

    @Test fun endsAfterTheSentence() {
        val (t, s) = run(60f to 700, 2500f to 1400, 60f to 3000)
        assertEquals(SpeechEnd.Is.FINISHED, s); assertTrue("$t", t in 3100..3400)
    }

    @Test fun aShortPauseIsNotTheEnd() {
        val (t, s) = run(60f to 400, 2500f to 900, 70f to 700, 2200f to 900, 60f to 2000)
        assertEquals(SpeechEnd.Is.FINISHED, s); assertTrue("$t", t > 3900)
    }

    @Test fun silenceGivesUp() { assertEquals(6000 to SpeechEnd.Is.NOTHING, run(60f to 9000)) }
    @Test fun aFilmInTheRoomIsNotSpeech() { assertEquals(SpeechEnd.Is.NOTHING, run(500f to 9000).second) }
    @Test fun speechOverAFilm() { assertEquals(SpeechEnd.Is.FINISHED, run(400f to 600, 3500f to 1500, 400f to 2500).second) }
    @Test fun aKnockIsNotSpeech() { assertEquals(SpeechEnd.Is.NOTHING, run(60f to 1000, 6000f to 40, 60f to 8000).second) }
    @Test fun talkingRightAwayWorks() { assertEquals(SpeechEnd.Is.FINISHED, run(2500f to 1500, 60f to 2500).second) }
}

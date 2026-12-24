package com.mohammad.pcultimate

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** What Google's face model says about the virtual face itself, read back by the app. */
@RunWith(RobolectricTestRunner::class)
class ExpressionsTest {
    private val seen = JSONObject(File("src/test/resources/expressions.json").readText())
    private fun shapes(o: JSONObject) = o.keys().asSequence().associateWith { o.getDouble(it).toFloat() }

    private fun copy(n: String): Map<String, Float> {
        val r = FaceReader(); var t = 0L; val calm = shapes(seen.getJSONObject("calm"))
        repeat(60) { t += 33; r.next(t, calm, null) }
        return r.next(t + 33, shapes(seen.getJSONObject(n)), null)
    }

    @Test fun whatIsShownIsWhatIsRead() {
        val want = mapOf("wink" to setOf("eyeL"), "winkR" to setOf("eyeR"), "smile" to setOf("smileL", "smileR"), "smirk" to setOf("smileR"), "open" to setOf("open"), "kiss" to setOf("kiss"),
            "brows" to setOf("browL", "browR"), "lips" to setOf("lips"), "mouthL" to setOf("mouthL"))
        for ((n, w) in want) {
            val f = copy(n); println("$n ${f.filterValues { it > 0.1f }} meant ${FaceReader.meant(f)}")
            assertEquals(1f, minOf(1f, Match.face(w.associateWith { 0.9f }, f, Strict.EASY)), 0.001f)
            assertTrue("$n ${FaceReader.meant(f).keys}", FaceReader.meant(f).keys.containsAll(w))
        }
    }
}

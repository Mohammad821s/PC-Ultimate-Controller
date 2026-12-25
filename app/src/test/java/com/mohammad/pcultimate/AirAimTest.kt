package com.mohammad.pcultimate

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class AirAimTest {
    private val HZ = 200
    /** Turns the phone for [s] seconds; [rate] gives radians a second around its own x, y, z. Where the pointer is after each reading. */
    private fun play(a: AirAim, s: Double, from: Long = 0, rate: (Double) -> Triple<Double, Double, Double>): List<Pair<Int, Int>> {
        var x = 0; var y = 0
        return (0..(s * HZ).toInt()).map { i -> val t = i.toDouble() / HZ; val (p, q, r) = rate(t)
            val (dx, dy) = a.turn(p.toFloat(), q.toFloat(), r.toFloat(), from + 1_000_000_000L + (t * 1e9).toLong()); x += dx; y += dy; x to y }
    }
    private val rad = PI / 180

    @Test fun goesWhereTheTopPoints() {
        // flat in the hand, 30 degrees to the right in half a second: most of a full HD screen
        val right = play(AirAim(), 0.5) { Triple(0.0, 0.0, -60 * rad) }.last()
        assertTrue("$right", right.first in 1450..1680 && abs(right.second) < 5)
        val up = play(AirAim(), 0.5) { Triple(40 * rad, 0.0, 0.0) }.last()
        assertTrue("$up", up.second in -1130..-930 && abs(up.first) < 5)
        // twice the speed, twice the way
        val fast = play(AirAim().apply { speed = 2f }, 0.5) { Triple(0.0, 0.0, -60 * rad) }.last()
        assertEquals(right.first * 2.0, fast.first.toDouble(), 8.0)
    }

    /** Tilted up like a remote, rolled to the side, or upright: right stays right and up stays up. */
    @Test fun howeverItIsHeld() {
        for (tilt in listOf(0.0, 30.0, 60.0, 90.0)) for (roll in listOf(-60.0, 0.0, 40.0)) {
            if (tilt == 90.0 && roll != 0.0) continue
            // up, seen from the phone: first tilted around x, then rolled around its own long side
            val up = doubleArrayOf(0.0, sin(tilt * rad), cos(tilt * rad)).let { u -> doubleArrayOf(u[0] * cos(roll * rad) - u[2] * sin(roll * rad), u[1], u[0] * sin(roll * rad) + u[2] * cos(roll * rad)) }
            val a = AirAim().apply { gravity((up[0] * 9.81).toFloat(), (up[1] * 9.81).toFloat(), (up[2] * 9.81).toFloat()) }
            // turning right around the vertical
            val w = -50 * rad
            val r = play(a, 0.4) { Triple(up[0] * w, up[1] * w, up[2] * w) }.last()
            assertTrue("tilt $tilt roll $roll: $r", r.first > 850 && abs(r.second) < 0.12 * r.first)
        }
    }

    @Test fun tremblingIsCalm() {
        // a resting hand: 8 to 10 times a second, about two degrees a second, in all directions
        val p = play(AirAim(), 5.0) { t -> Triple(0.03 * sin(2 * PI * 9 * t), 0.02 * sin(2 * PI * 7 * t), 0.035 * sin(2 * PI * 8 * t + 1)) }
        val wide = p.maxOf { it.first } - p.minOf { it.first }; val high = p.maxOf { it.second } - p.minOf { it.second }
        println("trembling: $wide x $high pixels")
        assertTrue("$wide $high", wide <= 2 && high <= 2)
        // the sensor's own drift doesn't creep over the screen: 0.2 degrees a second for five seconds
        val d = play(AirAim(), 5.0) { Triple(0.0, 0.0, 0.2 * rad) }.last()
        assertTrue("$d", abs(d.first) <= 2)
    }

    @Test fun noDelay() {
        // starts turning at once: when does the pointer reach half of its pace, and how far behind does it stay
        val a = play(AirAim(), 0.3) { t -> Triple(0.0, 0.0, if (t < 0.05) 0.0 else -40 * rad) }
        val pace = 40 * rad * AirAim.PER_RADIAN / HZ
        val half = (1 until a.size).first { a[it].first - a[it - 1].first >= pace / 2 } * 1000 / HZ - 50
        val behind = (40 * rad * 0.25 * AirAim.PER_RADIAN - a.last().first) / (pace * HZ) * 1000
        println("half pace after $half ms, ${behind.toInt()} ms behind")
        assertTrue("$half $behind", half <= 10 && behind < 15)
        // small careful movements still arrive: 3 degrees in a second
        val slow = play(AirAim(), 1.0) { Triple(0.0, 0.0, -4 * rad) }.last()
        assertTrue("$slow", slow.first in 130..216)
    }
}

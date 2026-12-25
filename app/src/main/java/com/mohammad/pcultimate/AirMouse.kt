package com.mohammad.pcultimate

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Turns the phone's own turning into pointer movement, aimed with the top of the phone like a TV remote.
 * Left and right is the turn around the vertical, up and down the tilt, however the phone is rolled in the hand.
 */
class AirAim {
    /** 1 is a phone turned by about 35 degrees for the whole width of a full HD screen */
    var speed = 1f
    // gravity in the phone's own directions: x right, y top, z out of the screen
    private var gx = 0f; private var gy = 0f; private var gz = 1f
    private var last = 0L
    private var sx = 0f; private var sy = 0f
    private var restX = 0f; private var restY = 0f

    fun gravity(x: Float, y: Float, z: Float) {
        val n = sqrt(x * x + y * y + z * z)
        if (n > 1f) { gx = x / n; gy = y / n; gz = z / n }
    }

    /** Forgets the movement so far; the next one starts fresh. */
    fun reset() { last = 0L; sx = 0f; sy = 0f; restX = 0f; restY = 0f }

    /** One reading of the gyroscope in radians a second, [ns] when. Pixels to move, whole ones; what is left counts next time. */
    fun turn(x: Float, y: Float, z: Float, ns: Long): Pair<Int, Int> {
        val dt = if (last == 0L) 0f else ((ns - last) / 1e9f).coerceIn(0f, 0.05f)
        last = ns
        if (dt == 0f) return 0 to 0
        val around = x * gx + y * gy + z * gz
        // the horizontal direction to the right of where the top points; held straight up there is none, then it is the phone's own
        var rx = gz; var rz = -gx
        val n = sqrt(rx * rx + rz * rz); val k = ((n - 0.15f) / 0.3f).coerceIn(0f, 1f)
        if (n > 1e-3f) { rx /= n; rz /= n }
        // lying on its face: right would become left
        rx = rx * k + (1 - k); rz *= k
        val tilt = x * rx + z * rz
        val pace = sqrt(around * around + tilt * tilt)
        // a hand trembles slowly around one place: slow turning is smoothed, a real movement passes at once
        val cut = 4f + 60f * pace
        val a = 1f / (1f + 1f / (2f * PI.toFloat() * cut * dt))
        sx += (-around - sx) * a; sy += (-tilt - sy) * a
        val s = sqrt(sx * sx + sy * sy)
        // the last trembling: turning slower than a few degrees a second counts less and less, down to nothing
        val calm = s * s / (s * s + STILL * STILL)
        val px = sx * calm * dt * PER_RADIAN * speed + restX
        val py = sy * calm * dt * PER_RADIAN * speed + restY
        val ix = px.toInt(); val iy = py.toInt()
        restX = px - ix; restY = py - iy
        return ix to iy
    }

    companion object {
        const val PER_RADIAN = 3100f
        const val STILL = 0.035f
    }
}

/** The gyroscope while the remote is on the screen. It moves the PC's pointer only while [pointing], and rests for a moment when OK is pressed. */
class AirMouse(c: Context, private val move: (Int, Int) -> Unit) : SensorEventListener {
    private val sensors = c.getSystemService(SensorManager::class.java)
    private val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val available get() = gyro != null && gravity != null
    val aim = AirAim()
    private var thread: HandlerThread? = null
    @Volatile var pointing = false
        set(v) { if (v && !field) fresh = true; field = v }
    @Volatile private var fresh = false
    @Volatile private var restUntil = 0L
    /** how far it went since [pointing] began, to tell a tap from aiming */
    @Volatile var travelled = 0; private set
    private var waitX = 0; private var waitY = 0; private var sentAt = 0L

    fun start() {
        if (!available || thread != null) return
        val t = HandlerThread("air-mouse", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
        thread = t
        val h = Handler(t.looper)
        // 200 times a second, the most without a permission
        sensors.registerListener(this, gyro, 5000, 0, h)
        sensors.registerListener(this, gravity, 20000, 0, h)
    }

    fun stop() { pointing = false; sensors.unregisterListener(this); thread?.quitSafely(); thread = null }

    /** The finger presses OK: the push must not move the aim. */
    fun rest(ms: Long) { restUntil = SystemClock.uptimeMillis() + ms }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type != Sensor.TYPE_GYROSCOPE) { aim.gravity(e.values[0], e.values[1], e.values[2]); return }
        if (!pointing) return
        if (fresh) { fresh = false; aim.reset(); travelled = 0; waitX = 0; waitY = 0 }
        val now = SystemClock.uptimeMillis()
        if (now < restUntil) { aim.reset(); return }
        val (x, y) = aim.turn(e.values[0], e.values[1], e.values[2], e.timestamp)
        travelled += abs(x) + abs(y)
        waitX += x; waitY += y
        // about 120 messages a second are plenty, also over the internet
        if ((waitX != 0 || waitY != 0) && now - sentAt >= 8) { move(waitX, waitY); waitX = 0; waitY = 0; sentAt = now }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

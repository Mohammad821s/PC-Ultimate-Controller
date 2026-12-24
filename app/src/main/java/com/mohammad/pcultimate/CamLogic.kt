package com.mohammad.pcultimate

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How sharp the picture is. Outside home every step says roughly what it costs in data. */
data class CamQuality(val id: String, val label: String, val height: Int, val fps: Int, val bitrate: Int) {
    /** GB for an hour at full speed */
    val perHour get() = bitrate / 8f * 3600f / 1e9f
}

object CamLogic {
    val home = listOf(
        CamQuality("720", "720p", 720, 30, 6_000_000),
        CamQuality("1080", "1080p", 1080, 30, 12_000_000),
    )
    val outside = listOf(
        CamQuality("save", "Save data", 480, 24, 900_000),
        CamQuality("balanced", "Balanced", 720, 30, 2_200_000),
        CamQuality("sharp", "Sharp", 1080, 30, 4_400_000),
    )

    fun quality(outside: Boolean, id: String) = (if (outside) this.outside else home).let { l -> l.firstOrNull { it.id == id } ?: if (outside) l[1] else l[0] }

    /** Degrees (clockwise) the PC turns the pictures so they stand upright. [device]: how the phone is held. */
    fun rotation(sensor: Int, front: Boolean, device: Int, extra: Int): Int =
        ((if (front) sensor - device else sensor + device) + extra + 720) % 360

    /** The phone's position in steps of 90; keeps the last one near the diagonals, so it doesn't flicker. */
    fun snap(degrees: Int, last: Int): Int {
        if (degrees < 0) return last
        var off = Math.abs(degrees - last) % 360
        if (off > 180) off = 360 - off
        return if (off < 60) last else (degrees + 45) / 90 * 90 % 360
    }

    /** The camera size to use: 16:9 when there is one, as close to the wanted height as possible, never above 1080. */
    fun size(sizes: List<Pair<Int, Int>>, height: Int): Pair<Int, Int> =
        sizes.filter { it.second <= 1080 && it.first >= it.second && it.first % 2 == 0 && it.second % 2 == 0 }.minByOrNull { (w, h) ->
            val shape = Math.abs(w / h.toFloat() - 16 / 9f)
            Math.abs(h - height) + (if (shape < 0.03f) 0f else 200f + shape * 100f) + if (h < height) 1f else 0f
        } ?: (1280 to 720)

    /** 30 pictures a second, and longer light for a dark room when the camera allows it. */
    fun fpsRange(ranges: List<Pair<Int, Int>>, fps: Int): Pair<Int, Int>? {
        val at = ranges.filter { it.second == fps }.ifEmpty { ranges.filter { it.second == 30 } }
        return at.filter { it.first >= 15 }.minByOrNull { it.first } ?: at.maxByOrNull { it.first } ?: ranges.maxByOrNull { it.second }
    }

    const val KEY = 1
    const val MORE = 2

    /** Cuts one H.264 picture into messages: a flag byte, then the piece. */
    fun pieces(frame: ByteArray, key: Boolean, max: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>(frame.size / max + 1)
        var at = 0
        while (at < frame.size) {
            val n = minOf(max, frame.size - at)
            val b = ByteArray(n + 1)
            b[0] = ((if (key) KEY else 0) or (if (at + n < frame.size) MORE else 0)).toByte()
            frame.copyInto(b, 1, at, at + n)
            out.add(b)
            at += n
        }
        return out
    }

    fun size(bytes: Long): String = when {
        bytes < 1_000_000 -> "${bytes / 1000} KB"
        bytes < 1_000_000_000 -> "${bytes / 1_000_000} MB"
        else -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
    }
}

/**
 * Keeps the delay low: when pictures pile up on this phone the quality goes down, and when that isn't
 * enough they are skipped until the pile is gone. Then the quality slowly comes back.
 */
class CamPace(private val max: Int) {
    var bitrate = max; private set
    var skipping = false; private set
    private var calm = 0

    /** Twice a second. [waiting]: bytes not sent yet. True when the bitrate changed. */
    fun tick(waiting: Long): Boolean {
        val behind = waiting * 8000 / bitrate // ms
        val before = bitrate
        if (behind > 250) {
            calm = 0
            bitrate = maxOf((bitrate * if (behind > 600) 0.55 else 0.75).toInt(), minOf(max, 250_000))
        } else if (behind < 80) {
            if (++calm >= 4) bitrate = minOf(max, (bitrate * 1.08).toInt())
        } else calm = 0
        return bitrate != before
    }

    /** For each picture: false = don't send it. After skipping, sending starts again with a full picture. */
    fun allow(waiting: Long, key: Boolean): Boolean {
        val behind = waiting * 8000 / bitrate
        if (behind > 700) skipping = true
        if (skipping && key && behind < 200) skipping = false
        return !skipping
    }

    /** The pile is gone and a full picture should be made now. */
    fun wantsKey(waiting: Long) = skipping && waiting * 8000 / bitrate < 150
}

/** What the camera screen remembers. */
object CamPrefs {
    private fun p(c: Context) = c.getSharedPreferences("cam", Context.MODE_PRIVATE)
    fun load(c: Context) = p(c).run {
        CamSettings(
            front = getBoolean("front", true), mirror = getBoolean("mirror", false), fill = getBoolean("fill", false),
            faceLines = getBoolean("faceLines", true), follow = getBoolean("follow", true),
            turn = getInt("turn", 0), home = getString("home", "720")!!, outside = getString("outside", "balanced")!!
        )
    }

    fun save(c: Context, s: CamSettings) = p(c).edit().putBoolean("front", s.front).putBoolean("mirror", s.mirror)
        .putBoolean("fill", s.fill).putBoolean("faceLines", s.faceLines).putBoolean("follow", s.follow).putInt("turn", s.turn).putString("home", s.home).putString("outside", s.outside).apply()

    /** What happens to the camera when the app is left: "ask" (half a minute to say no), "off" or "keep". */
    fun leave(c: Context): String = p(c).getString("leave", "ask") ?: "ask"
    fun saveLeave(c: Context, v: String) = p(c).edit().putString("leave", v).apply()

    private fun month() = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())

    /** Bytes sent through the internet relay this month. */
    fun used(c: Context): Long = p(c).run { if (getString("month", "") == month()) getLong("bytes", 0) else 0 }
    fun addUsed(c: Context, bytes: Long) {
        if (bytes > 0) p(c).edit().putLong("bytes", used(c) + bytes).putString("month", month()).apply()
    }
}

data class CamSettings(
    val front: Boolean = true,
    val mirror: Boolean = false,
    /** cut the picture so it fills the frame when the phone is upright */
    val fill: Boolean = false,
    /** turned by hand, on top of the automatic direction */
    val turn: Int = 0,
    val home: String = "720",
    val outside: String = "balanced",
    /** draw the lines on the face on the phone's screen (the PC never sees them) */
    val faceLines: Boolean = true,
    /** while the face is tracked: the PC's picture stays on it */
    val follow: Boolean = true,
)

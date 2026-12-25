package com.mohammad.pcultimate

import android.content.Context
import android.hardware.display.DisplayManager
import android.preference.PreferenceManager
import android.view.Display
import com.limelight.preferences.PreferenceConfiguration

/** How the game stream looks and feels. Kept apart from the rest of the app's settings. */
data class StreamSettings(
    /** "720", "1080", "1440", "2160" or "native" (this screen's own size and shape) */
    val height: String = "1080",
    val fps: Int = 120,
    /** Mbps; 0 chooses it from the picture size and frame rate */
    val mbps: Int = 0,
    /** "auto", "h264", "hevc" or "av1" */
    val codec: String = "auto",
    /** "pad" moves the pointer like a touchpad, "touch" clicks where you touch */
    val touch: String = "pad",
    /** "off", "line" or "full" */
    val stats: String = "off",
    val buttons: Boolean = false,
    /** the phone vibrates when the controller can't */
    val rumblePhone: Boolean = false,
    val pcSound: Boolean = false,
    val smooth: Boolean = false,
    val hdr: Boolean = false,
    val swapAB: Boolean = false,
)

object StreamPrefs {
    private fun p(c: Context) = c.getSharedPreferences("play", Context.MODE_PRIVATE)

    fun load(c: Context): StreamSettings {
        val s = p(c); val d = StreamSettings(fps = fpsChoices(c).last { it <= 120 })
        return StreamSettings(
            s.getString("height", d.height)!!, s.getInt("fps", d.fps), s.getInt("mbps", d.mbps), s.getString("codec", d.codec)!!,
            s.getString("touch", d.touch)!!, s.getString("stats", d.stats)!!, s.getBoolean("buttons", d.buttons),
            s.getBoolean("rumblePhone", d.rumblePhone), s.getBoolean("pcSound", d.pcSound), s.getBoolean("smooth", d.smooth),
            s.getBoolean("hdr", d.hdr), s.getBoolean("swapAB", d.swapAB))
    }

    fun save(c: Context, v: StreamSettings) {
        p(c).edit().putString("height", v.height).putInt("fps", v.fps).putInt("mbps", v.mbps).putString("codec", v.codec)
            .putString("touch", v.touch).putString("stats", v.stats).putBoolean("buttons", v.buttons).putBoolean("rumblePhone", v.rumblePhone)
            .putBoolean("pcSound", v.pcSound).putBoolean("smooth", v.smooth).putBoolean("hdr", v.hdr).putBoolean("swapAB", v.swapAB).apply()
    }

    private fun display(c: Context): Display? = (c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)

    /** Frame rates this screen can show. */
    fun fpsChoices(c: Context): List<Int> = fpsChoices(display(c)?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f)
    internal fun fpsChoices(best: Float): List<Int> = listOf(30, 60, 90, 120, 144, 165).filter { it <= 60 || it <= best + 2 }

    /** The stream's size, always wider than tall. Encoders want even numbers. */
    fun size(c: Context, height: String): Pair<Int, Int> {
        if (height != "native") { val h = height.toIntOrNull() ?: 1080; return h * 16 / 9 to h }
        val m = display(c)?.mode ?: return 1920 to 1080
        return maxOf(m.physicalWidth, m.physicalHeight) / 2 * 2 to minOf(m.physicalWidth, m.physicalHeight) / 2 * 2
    }

    /** What "Automatic" means for these settings, in Mbps. */
    fun autoMbps(w: Int, h: Int, fps: Int): Int = PreferenceConfiguration.getDefaultBitrate("${w}x$h", "$fps") / 1000

    /** Hands the settings to the stream, which reads its own preference file. */
    fun apply(c: Context) {
        val v = load(c)
        val (w, h) = size(c, v.height)
        PreferenceManager.getDefaultSharedPreferences(c).edit()
            .putString("list_resolution", "${w}x$h").putString("list_fps", "${v.fps}")
            .putInt("seekbar_bitrate_kbps", (if (v.mbps > 0) v.mbps else autoMbps(w, h, v.fps)) * 1000)
            .putString("video_format", when (v.codec) { "h264" -> "neverh265"; "hevc" -> "forceh265"; "av1" -> "forceav1"; else -> "auto" })
            .putBoolean("checkbox_touchscreen_trackpad", v.touch == "pad")
            .putBoolean("checkbox_enable_perf_overlay", v.stats == "full")
            .putBoolean("checkbox_show_onscreen_controls", v.buttons)
            .putBoolean("checkbox_vibrate_fallback", v.rumblePhone)
            .putBoolean("checkbox_host_audio", v.pcSound)
            .putString("frame_pacing", if (v.smooth) "balanced" else "latency")
            .putBoolean("checkbox_enable_hdr", v.hdr)
            .putBoolean("checkbox_flip_face_buttons", v.swapAB)
            // the PC's own picture settings stay as they are
            .putBoolean("checkbox_enable_sops", false)
            .apply()
    }
}

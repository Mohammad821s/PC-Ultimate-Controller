package com.mohammad.pcultimate

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.preference.PreferenceManager
import android.view.Display
import com.limelight.binding.input.virtual_controller.VirtualControllerConfigurationLoader
import com.limelight.preferences.PreferenceConfiguration

/** How the game stream looks and feels: everything Moonlight's player can be told. Kept apart from the rest of the app's settings. */
data class StreamSettings(
    /** "360" to "2160", or "native" (this screen's own size and shape) */
    val height: String = "1080",
    val fps: Int = 120,
    /** offer frame rates above what this screen can show */
    val allFps: Boolean = false,
    /** Mbps; 0 chooses it from the picture size and frame rate */
    val mbps: Int = 0,
    /** "auto", "h264", "hevc" or "av1" */
    val codec: String = "auto",
    /** "latency", "balanced", "cap-fps" or "smoothness" */
    val pacing: String = "latency",
    /** fill the whole screen, even if the picture gets wider or taller */
    val stretch: Boolean = false,
    val hdr: Boolean = false,
    val fullRange: Boolean = false,
    val lowerRefresh: Boolean = false,
    /** speakers: "2", "51" or "71" */
    val audio: String = "2",
    val equalizer: Boolean = false,
    val pcSound: Boolean = false,
    /** percent of the stick's travel that is ignored */
    val deadzone: Int = 7,
    val autoPads: Boolean = true,
    val usbDriver: Boolean = true,
    val usbAll: Boolean = false,
    val padMouse: Boolean = true,
    /** which stick scrolls while the controller is a mouse: "right", "left" or "none" */
    val scrollStick: String = "right",
    /** the phone vibrates when the controller can't */
    val rumblePhone: Boolean = false,
    /** percent, up to 200 */
    val rumbleStrength: Int = 100,
    val swapAB: Boolean = false,
    val padTouchMouse: Boolean = false,
    // touching a controller's motion sensors can crash Android 12
    val motion: Boolean = Build.VERSION.SDK_INT != Build.VERSION_CODES.S,
    val motionPhone: Boolean = false,
    /** "pad" moves the pointer like a touchpad, "touch" clicks where you touch */
    val touch: String = "pad",
    val mouseNav: Boolean = false,
    val desktopMouse: Boolean = false,
    val buttons: Boolean = false,
    val buttonsVibrate: Boolean = true,
    val onlySticks: Boolean = false,
    val guide: Boolean = true,
    /** percent */
    val opacity: Int = 90,
    /** "off", "line" or "full" */
    val stats: String = "off",
    val gameSettings: Boolean = false,
    val pip: Boolean = false,
    val noWarnings: Boolean = false,
    val latencyAfter: Boolean = false,
)

object StreamPrefs {
    private fun p(c: Context) = c.getSharedPreferences("play", Context.MODE_PRIVATE)

    fun load(c: Context): StreamSettings {
        val s = p(c); val d = StreamSettings(fps = fpsChoices(c).last { it <= 120 })
        fun str(k: String, v: String) = s.getString(k, v)!!
        return StreamSettings(
            height = str("height", d.height), fps = s.getInt("fps", d.fps), allFps = s.getBoolean("allFps", d.allFps),
            mbps = s.getInt("mbps", d.mbps), codec = str("codec", d.codec),
            // builds up to 62 had one switch for this
            pacing = str("pacing", if (s.getBoolean("smooth", false)) "balanced" else d.pacing),
            stretch = s.getBoolean("stretch", d.stretch),
            hdr = s.getBoolean("hdr", d.hdr),
            fullRange = s.getBoolean("fullRange", d.fullRange),
            lowerRefresh = s.getBoolean("lowerRefresh", d.lowerRefresh),
            audio = str("audio", d.audio),
            equalizer = s.getBoolean("equalizer", d.equalizer),
            pcSound = s.getBoolean("pcSound", d.pcSound),
            deadzone = s.getInt("deadzone", d.deadzone),
            autoPads = s.getBoolean("autoPads", d.autoPads),
            usbDriver = s.getBoolean("usbDriver", d.usbDriver),
            usbAll = s.getBoolean("usbAll", d.usbAll),
            padMouse = s.getBoolean("padMouse", d.padMouse),
            scrollStick = str("scrollStick", d.scrollStick),
            rumblePhone = s.getBoolean("rumblePhone", d.rumblePhone),
            rumbleStrength = s.getInt("rumbleStrength", d.rumbleStrength),
            swapAB = s.getBoolean("swapAB", d.swapAB),
            padTouchMouse = s.getBoolean("padTouchMouse", d.padTouchMouse),
            motion = s.getBoolean("motion", d.motion),
            motionPhone = s.getBoolean("motionPhone", d.motionPhone),
            touch = str("touch", d.touch),
            mouseNav = s.getBoolean("mouseNav", d.mouseNav),
            desktopMouse = s.getBoolean("desktopMouse", d.desktopMouse),
            buttons = s.getBoolean("buttons", d.buttons),
            buttonsVibrate = s.getBoolean("buttonsVibrate", d.buttonsVibrate),
            onlySticks = s.getBoolean("onlySticks", d.onlySticks),
            guide = s.getBoolean("guide", d.guide),
            opacity = s.getInt("opacity", d.opacity),
            stats = str("stats", d.stats),
            gameSettings = s.getBoolean("gameSettings", d.gameSettings),
            pip = s.getBoolean("pip", d.pip),
            noWarnings = s.getBoolean("noWarnings", d.noWarnings),
            latencyAfter = s.getBoolean("latencyAfter", d.latencyAfter),
        )
    }

    fun save(c: Context, v: StreamSettings) = p(c).edit()
        .putString("height", v.height).putInt("fps", v.fps).putBoolean("allFps", v.allFps).putInt("mbps", v.mbps)
        .putString("codec", v.codec).putString("pacing", v.pacing)
        .putBoolean("stretch", v.stretch)
        .putBoolean("hdr", v.hdr)
        .putBoolean("fullRange", v.fullRange)
        .putBoolean("lowerRefresh", v.lowerRefresh)
        .putString("audio", v.audio)
        .putBoolean("equalizer", v.equalizer)
        .putBoolean("pcSound", v.pcSound)
        .putInt("deadzone", v.deadzone)
        .putBoolean("autoPads", v.autoPads)
        .putBoolean("usbDriver", v.usbDriver)
        .putBoolean("usbAll", v.usbAll)
        .putBoolean("padMouse", v.padMouse)
        .putString("scrollStick", v.scrollStick)
        .putBoolean("rumblePhone", v.rumblePhone)
        .putInt("rumbleStrength", v.rumbleStrength)
        .putBoolean("swapAB", v.swapAB)
        .putBoolean("padTouchMouse", v.padTouchMouse)
        .putBoolean("motion", v.motion)
        .putBoolean("motionPhone", v.motionPhone)
        .putString("touch", v.touch)
        .putBoolean("mouseNav", v.mouseNav)
        .putBoolean("desktopMouse", v.desktopMouse)
        .putBoolean("buttons", v.buttons)
        .putBoolean("buttonsVibrate", v.buttonsVibrate)
        .putBoolean("onlySticks", v.onlySticks)
        .putBoolean("guide", v.guide)
        .putInt("opacity", v.opacity)
        .putString("stats", v.stats)
        .putBoolean("gameSettings", v.gameSettings)
        .putBoolean("pip", v.pip)
        .putBoolean("noWarnings", v.noWarnings)
        .putBoolean("latencyAfter", v.latencyAfter)
        .apply()

    /** Puts the on-screen buttons back where they were at the start. */
    fun resetButtons(c: Context) = c.getSharedPreferences(VirtualControllerConfigurationLoader.OSC_PREFERENCE, Context.MODE_PRIVATE).edit().clear().apply()

    private fun display(c: Context): Display? = (c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)

    /** Frame rates this screen can show. */
    fun fpsChoices(c: Context): List<Int> = fpsChoices(display(c)?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f)
    internal fun fpsChoices(best: Float): List<Int> = ALL_FPS.filter { it <= 60 || it <= best + 2 }

    internal val ALL_FPS = listOf(30, 60, 90, 120, 144, 165)

    /** The stream's size, always wider than tall. Encoders want even numbers. */
    fun size(c: Context, height: String): Pair<Int, Int> {
        if (height != "native") { val h = height.toIntOrNull() ?: 1080; return (h * 16 / 9 + 1) / 2 * 2 to h }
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
            .putString("frame_pacing", v.pacing).putString("list_audio_config", v.audio).putString("analog_scrolling", v.scrollStick)
            .putInt("seekbar_deadzone", v.deadzone).putInt("seekbar_vibrate_fallback_strength", v.rumbleStrength).putInt("seekbar_osc_opacity", v.opacity)
            .putBoolean("checkbox_touchscreen_trackpad", v.touch == "pad")
            .putBoolean("checkbox_enable_perf_overlay", v.stats == "full")
            .putBoolean("checkbox_unlock_fps", v.allFps)
            .putBoolean("checkbox_stretch_video", v.stretch)
            .putBoolean("checkbox_enable_hdr", v.hdr)
            .putBoolean("checkbox_full_range", v.fullRange)
            .putBoolean("checkbox_reduce_refresh_rate", v.lowerRefresh)
            .putBoolean("checkbox_enable_audiofx", v.equalizer)
            .putBoolean("checkbox_host_audio", v.pcSound)
            .putBoolean("checkbox_multi_controller", v.autoPads)
            .putBoolean("checkbox_usb_driver", v.usbDriver)
            .putBoolean("checkbox_usb_bind_all", v.usbAll)
            .putBoolean("checkbox_mouse_emulation", v.padMouse)
            .putBoolean("checkbox_vibrate_fallback", v.rumblePhone)
            .putBoolean("checkbox_flip_face_buttons", v.swapAB)
            .putBoolean("checkbox_gamepad_touchpad_as_mouse", v.padTouchMouse)
            .putBoolean("checkbox_gamepad_motion_sensors", v.motion)
            .putBoolean("checkbox_gamepad_motion_fallback", v.motionPhone)
            .putBoolean("checkbox_mouse_nav_buttons", v.mouseNav)
            .putBoolean("checkbox_absolute_mouse_mode", v.desktopMouse)
            .putBoolean("checkbox_show_onscreen_controls", v.buttons)
            .putBoolean("checkbox_vibrate_osc", v.buttonsVibrate)
            .putBoolean("checkbox_only_show_L3R3", v.onlySticks)
            .putBoolean("checkbox_show_guide_button", v.guide)
            .putBoolean("checkbox_enable_sops", v.gameSettings)
            .putBoolean("checkbox_enable_pip", v.pip)
            .putBoolean("checkbox_disable_warnings", v.noWarnings)
            .putBoolean("checkbox_enable_post_stream_toast", v.latencyAfter)
            .apply()
    }
}

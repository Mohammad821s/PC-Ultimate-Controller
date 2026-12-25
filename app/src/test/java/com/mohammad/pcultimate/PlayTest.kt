package com.mohammad.pcultimate

import android.content.Context
import com.limelight.preferences.PreferenceConfiguration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    @Test fun aSmallPictureNeverGrows() {
        assertEquals("480", PlayActivity.lowerStream(StreamSettings(height = "480", fps = 120), 854 to 480, 20)!!.height)
        assertEquals("360", PlayActivity.lowerStream(StreamSettings(height = "360", fps = 60), 640 to 360, 6)!!.height)
    }

    /** Every setting is kept, and every one reaches the player. */
    @Test fun settingsReachThePlayer() {
        val c = RuntimeEnvironment.getApplication()
        val d = StreamSettings(fps = 60)
        val v = StreamSettings(
            height = "480", fps = 30, allFps = !d.allFps, mbps = 9, codec = "h264", pacing = "smoothness", stretch = !d.stretch, hdr = !d.hdr,
            fullRange = !d.fullRange, lowerRefresh = !d.lowerRefresh, audio = "51", equalizer = !d.equalizer, pcSound = !d.pcSound, deadzone = 12,
            autoPads = !d.autoPads, usbDriver = !d.usbDriver, usbAll = !d.usbAll, padMouse = !d.padMouse, scrollStick = "left", rumblePhone = !d.rumblePhone,
            rumbleStrength = 150, swapAB = !d.swapAB, padTouchMouse = !d.padTouchMouse, motion = !d.motion, motionPhone = !d.motionPhone, touch = "touch",
            mouseNav = !d.mouseNav, desktopMouse = !d.desktopMouse, buttons = !d.buttons, buttonsVibrate = !d.buttonsVibrate, onlySticks = !d.onlySticks,
            guide = !d.guide, opacity = 40, stats = "full", gameSettings = !d.gameSettings, pip = !d.pip, noWarnings = !d.noWarnings, latencyAfter = !d.latencyAfter)
        StreamPrefs.save(c, v); assertEquals(v, StreamPrefs.load(c))
        StreamPrefs.apply(c)
        @Suppress("DEPRECATION") val all = android.preference.PreferenceManager.getDefaultSharedPreferences(c).all
        val expected = mapOf<String, Any>(
            "list_resolution" to "854x480", "list_fps" to "30", "seekbar_bitrate_kbps" to 9000, "video_format" to "neverh265", "frame_pacing" to "smoothness",
            "list_audio_config" to "51", "analog_scrolling" to "left", "seekbar_deadzone" to 12, "seekbar_vibrate_fallback_strength" to 150, "seekbar_osc_opacity" to 40,
            "checkbox_unlock_fps" to true, "checkbox_stretch_video" to true, "checkbox_enable_hdr" to true, "checkbox_full_range" to true, "checkbox_reduce_refresh_rate" to true,
            "checkbox_enable_audiofx" to true, "checkbox_host_audio" to true, "checkbox_multi_controller" to false, "checkbox_usb_driver" to false, "checkbox_usb_bind_all" to true,
            "checkbox_mouse_emulation" to false, "checkbox_vibrate_fallback" to true, "checkbox_flip_face_buttons" to true, "checkbox_gamepad_touchpad_as_mouse" to true,
            "checkbox_gamepad_motion_sensors" to false, "checkbox_gamepad_motion_fallback" to true, "checkbox_touchscreen_trackpad" to false, "checkbox_mouse_nav_buttons" to true,
            "checkbox_absolute_mouse_mode" to true, "checkbox_show_onscreen_controls" to true, "checkbox_vibrate_osc" to false, "checkbox_only_show_L3R3" to true,
            "checkbox_show_guide_button" to false, "checkbox_enable_sops" to true, "checkbox_enable_pip" to true, "checkbox_disable_warnings" to true,
            "checkbox_enable_post_stream_toast" to true, "checkbox_enable_perf_overlay" to true)
        assertEquals(expected.toSortedMap(), all.toSortedMap())
        // the names are the player's own, and none of its settings is left out
        val names = PreferenceConfiguration::class.java.declaredFields.filter { it.type == String::class.java && (it.name.contains("PREF_S") || it.name.endsWith("_STRING")) }
            .filterNot { it.name.startsWith("LEGACY") || it.name.startsWith("BITRATE_PREF_OLD") }.map { it.isAccessible = true; it.get(null) as String }.toSet()
        assertEquals(names - setOf("list_languages", "checkbox_small_icon_mode"), expected.keys)
    }

    @Test fun theOldSmoothSwitchIsKept() {
        val c = RuntimeEnvironment.getApplication()
        c.getSharedPreferences("play", Context.MODE_PRIVATE).edit().clear().putBoolean("smooth", true).commit()
        assertEquals("balanced", StreamPrefs.load(c).pacing)
    }
}

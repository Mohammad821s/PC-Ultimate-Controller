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
        val r = PreferenceConfiguration.readPreferences(c)
        assertEquals(listOf(854, 480, 30, 9000, 12, 150, 40), listOf(r.width, r.height, r.fps, r.bitrate, r.deadzonePercentage, r.vibrateFallbackToDeviceStrength, r.oscOpacity))
        assertEquals(PreferenceConfiguration.FormatOption.FORCE_H264, r.videoFormat)
        assertEquals(PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS, r.framePacing)
        assertEquals(PreferenceConfiguration.AnalogStickForScrolling.LEFT, r.analogStickForScrolling)
        assertEquals(6, r.audioConfiguration.channelCount)
        assertEquals(
            listOf(v.allFps, v.stretch, v.hdr, v.fullRange, v.lowerRefresh, v.equalizer, v.pcSound, v.autoPads, v.usbDriver, v.usbAll, v.padMouse, v.rumblePhone,
                v.swapAB, v.padTouchMouse, v.motion, v.motionPhone, false, v.mouseNav, v.desktopMouse, v.buttons, v.buttonsVibrate, v.onlySticks, v.guide,
                v.gameSettings, v.pip, v.noWarnings, v.latencyAfter, true),
            listOf(r.unlockFps, r.stretchVideo, r.enableHdr, r.fullRange, r.reduceRefreshRate, r.enableAudioFx, r.playHostAudio, r.multiController, r.usbDriver, r.bindAllUsb,
                r.mouseEmulation, r.vibrateFallbackToDevice, r.flipFaceButtons, r.gamepadTouchpadAsMouse, r.gamepadMotionSensors, r.gamepadMotionSensorsFallbackToDevice,
                r.touchscreenTrackpad, r.mouseNavButtons, r.absoluteMouseMode, r.onscreenController, r.vibrateOsc, r.onlyL3R3, r.showGuideButton,
                r.enableSops, r.enablePip, r.disableWarnings, r.enableLatencyToast, r.enablePerfOverlay))
    }

    @Test fun theOldSmoothSwitchIsKept() {
        val c = RuntimeEnvironment.getApplication()
        c.getSharedPreferences("play", Context.MODE_PRIVATE).edit().clear().putBoolean("smooth", true).commit()
        assertEquals("balanced", StreamPrefs.load(c).pacing)
    }
}

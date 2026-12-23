package com.mohammad.pcultimate

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-night-xhdpi")
class ScreenShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setUp() {
        PcClient.init(rule.activity)
        PcPower.reset()
        PcState.connected = true; PcState.pcName = "DESKTOP-P6QL5RL"; PcState.status = "Connected"
        PcState.volume = 0.6f
        PcState.shortcuts = listOf("YouTube", "Netflix", "Crunchyroll", "Fortnite").map { Shortcut(it, it, "app") }
    }

    @Test fun shutDownAsksOnce() {
        setUp()
        rule.setContent { AppTheme { PowerButton() } }
        rule.onNodeWithContentDescription("Shut down the PC").performClick()
        rule.onNodeWithText("Shut down?").assertExists()
    }

    @Test fun content() {
        setUp()
        rule.setContent { AppTheme { ConfigScreen(WidgetStyle.defaultFor("WidgetLarge"), 345f, 390f, 2, { _, _ -> }, {}) } }
        shot("s1_content")
    }

    @Test fun look() {
        setUp()
        rule.setContent { AppTheme { ConfigScreen(WidgetStyle(theme = "gradient"), 345f, 185f, 2, { _, _ -> }, {}, startTab = 1) } }
        shot("s2_look")
    }

    @Test fun send() {
        setUp()
        SendState.result = null
        SendState.progress = SendProgress("video.mp4", 2, 3, 48_000_000, 120_000_000, 31_000_000)
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SendPanel() } } }
        shot("s5_send")
        SendState.progress = null
        SendState.result = SendResult(listOf("video.mp4"), clipboard = true, pasted = false)
        shot("s6_sent")
        SendState.result = null
    }

    @Test fun camera() {
        setUp()
        CamState.live = true; CamState.on = true; CamState.zoomRange = 0.6f to 10f; CamState.hasLight = true; CamState.used = true
        val full = androidx.compose.runtime.mutableStateOf(false)
        CamState.sent = 84_000_000; CamState.settings = CamSettings(mirror = true)
        rule.setContent { AppTheme { CameraScreen({}, {}, {}, {}, {}, full = full.value) { androidx.compose.foundation.layout.Box(it.then(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color(0xFF45505E)))) } } }
        shot("s7_camera")
        CamState.outside = true; CamState.used = false; CamState.month = 3_400_000_000
        shot("s8_camera_outside")
        CamState.outside = false; CamState.hands = true
        CamState.joints = floatArrayOf(.50f,.80f, .40f,.75f, .33f,.68f, .28f,.62f, .24f,.57f, .42f,.60f, .40f,.51f, .39f,.45f, .38f,.40f, .49f,.59f, .49f,.49f, .49f,.43f, .49f,.37f,
            .56f,.60f, .57f,.51f, .58f,.45f, .58f,.40f, .62f,.63f, .65f,.56f, .67f,.52f, .69f,.48f)
        shot("s9_hands")
        CamState.face = true; CamState.view = floatArrayOf(.2f, .12f, .95f, .36f)
        CamState.points = javaClass.getResource("/face.csv")?.readText()?.trim()?.split(",")?.map { it.toFloat() }?.toFloatArray()
        shot("s12_face")
        CamState.hands = false
        shot("s13_face_only")
        CamState.hands = true
        full.value = true
        rule.waitForIdle()
        CamState.command = "Volume up"; CamState.commandCount++
        rule.mainClock.autoAdvance = false
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); rule.mainClock.advanceTimeBy(300)
        shot("s10_hands_full")
        rule.mainClock.autoAdvance = true
        CamState.hands = false; CamState.joints = null; CamState.face = false; CamState.points = null; CamState.view = null
        CamState.live = false; CamState.on = false; CamState.outside = false; CamState.month = 0
    }

    @Test fun gestures() {
        setUp()
        rule.setContent { AppTheme { GestureGuide {} } }
        rule.onNodeWithText("Right click").assertExists()
    }

    /** His phone: a larger display size, 384 dp wide. */
    @Test @Config(sdk = [34], qualifiers = "w384dp-h787dp-night-xhdpi") fun homeNarrow() {
        setUp()
        rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }
        shot("s11_home_narrow")
    }

    @Test fun home() {
        setUp()
        rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }
        shot("s3_home")
        rule.onNodeWithContentDescription("Shut down the PC").performClick()
        rule.mainClock.advanceTimeBy(400)
        shot("s4_home_armed")
    }
}

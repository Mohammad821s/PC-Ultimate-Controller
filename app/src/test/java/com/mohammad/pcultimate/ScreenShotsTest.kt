package com.mohammad.pcultimate

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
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

    @Test fun home() {
        setUp()
        rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }
        shot("s3_home")
        rule.onNodeWithContentDescription("Shut down the PC").performClick()
        rule.mainClock.advanceTimeBy(400)
        shot("s4_home_armed")
    }
}

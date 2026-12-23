package com.mohammad.pcultimate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the widgets the way the home screen does, into build/shots, and the widget picker's pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-night-xxhdpi")
class WidgetShotsTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val out = File("build/shots").apply { mkdirs() }

    private val cover = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { b ->
        val cv = Canvas(b)
        cv.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 300f, 300f, intArrayOf(0xFFFF8A5B.toInt(), 0xFFB5386E.toInt(), 0xFF3A2A78.toInt()), null, Shader.TileMode.CLAMP) })
        cv.drawCircle(205f, 110f, 52f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFE2B8.toInt() })
    }
    private val names = listOf("YouTube", "Netflix", "Crunchyroll", "Fortnite", "Chrome", "Steam", "Files", "Discord")
    private val on = WidgetPcState(true, true, "DESKTOP-P6QL5RL", MediaState("Evening playlist", "Lo-fi Radio", "Spotify", true, cover),
        0.6f, false, shortcuts = names.map { Shortcut(it, it, "app") })
    private val off = on.copy(connected = false, media = null, volume = null)

    private fun draw(s: WidgetStyle, w: Float, h: Float, st: WidgetPcState): Bitmap {
        val d = c.resources.displayMetrics.density
        val frame = FrameLayout(c)
        val v = Widgets.preview(c, s, w, h, st).apply(c, frame)
        frame.addView(v, FrameLayout.LayoutParams((w * d).toInt(), (h * d).toInt()))
        frame.measure(View.MeasureSpec.makeMeasureSpec((w * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((h * d).toInt(), View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
        val b = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(b))
        return b
    }

    private fun save(b: Bitmap, f: File) = f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    @Test fun shots() {
        AppSettings.load(c)
        val full = WidgetStyle.defaultFor("WidgetLarge")
        val small = WidgetStyle.defaultFor("WidgetSmall")
        val power = WidgetStyle.defaultFor("WidgetPower")
        val t = WidgetTemplates.associateBy { it.name }
        fun tpl(n: String, s: WidgetStyle = WidgetStyle()) = t[n]!!.apply(s)
        val all = mapOf(
            "a1_large" to draw(full, 345f, 390f, on),
            "a2_medium" to draw(WidgetStyle(), 345f, 185f, on),
            "a3_small" to draw(small, 165f, 185f, on),
            "a4_bar" to draw(full, 345f, 80f, on),
            "a5_power_on" to draw(power, 80f, 92f, on),
            "a6_power_off" to draw(power, 80f, 92f, off),
            "a7_power_armed" to draw(power, 80f, 92f, on.copy(armed = "shutdown")),
            "b1_art" to draw(full.copy(theme = "art", buttons = "fill", shape = "round", accent = "#FF9A6B"), 345f, 300f, on),
            "b2_gradient" to draw(tpl("Movie night", WidgetStyle(theme = "gradient", accent = "#6F4BD8", shape = "round")), 345f, 260f, on),
            "b3_light" to draw(tpl("Control panel", WidgetStyle(theme = "light", buttons = "tint")), 345f, 185f, on.copy(micOn = true)),
            "b4_launcher" to draw(tpl("Launcher", WidgetStyle(theme = "black", buttons = "outline")), 345f, 185f, on),
            "b5_glass" to draw(WidgetStyle(theme = "glass", buttons = "plain"), 345f, 185f, on),
            "c1_off" to draw(WidgetStyle(), 345f, 185f, off),
            "c2_going" to draw(full, 345f, 300f, on.copy(going = "shutdown")),
            "c3_power_wide" to draw(power, 165f, 80f, on),
            "c4_narrow" to draw(full, 165f, 390f, on),
            "c5_light" to draw(full.copy(theme = "light"), 345f, 300f, on),
            "c6_square" to draw(full.copy(shape = "square", buttons = "tint", accent = "#0E8F86"), 280f, 280f, on),
        )
        all.forEach { (n, b) -> save(b, File(out, "$n.png")) }
        // the widget picker shows these
        val res = File("src/main/res/drawable-nodpi")
        if (System.getenv("WRITE_PREVIEWS") != null) {
            save(draw(full, 345f, 310f, on), File(res, "preview_large.png"))
            save(draw(WidgetStyle(), 345f, 185f, on), File(res, "preview_medium.png"))
            save(draw(small, 165f, 185f, on), File(res, "preview_small.png"))
            save(draw(power, 90f, 90f, on), File(res, "preview_power.png"))
        }
    }

    @Test fun styleSurvivesSaving() {
        val s = WidgetStyle(theme = "art", actions = listOf("power", "mic"), labels = true, confirm = false, shortcutIds = listOf("a"))
        assertEquals(s, WidgetStyle.fromJson(s.toJson()))
    }

    @Test fun olderCustomizationIsKept() {
        c.getSharedPreferences("widgets", 0).edit().putString("w5.theme", "glass").putString("w5.accent", "#123456")
            .putBoolean("w5.pad", false).putString("w5.ids", "x,y").commit()
        val s = WidgetStyle.load(c, 5)
        assertEquals("glass", s.theme)
        assertEquals(listOf("x", "y"), s.shortcutIds)
        assertEquals(listOf("player", "controls", "shortcuts", "volume"), s.blocks)
    }
}

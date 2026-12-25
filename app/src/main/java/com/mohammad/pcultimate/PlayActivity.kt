package com.mohammad.pcultimate

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.limelight.Game
import java.util.Locale

/**
 * The game stream on the whole screen: Moonlight's player with this app's menu, one-line numbers
 * and network warning. Plain views on purpose: nothing here may cost the picture a frame.
 */
class PlayActivity : Game(), PcClient.Listener {
    private lateinit var layer: FrameLayout
    private lateinit var line: TextView
    private lateinit var warning: LinearLayout
    private var menu: View? = null
    private var stats = "off"
    private var settings = StreamSettings()
    private var warnedAt = 0L
    private var ending = false
    private val ease = PathInterpolator(0.23f, 1f, 0.32f, 1f)

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        PcClient.init(this)
        settings = StreamPrefs.load(this)
        stats = settings.stats
        super.onCreate(savedInstanceState)
        if (isFinishing) return
        layer = FrameLayout(this)
        addContentView(layer, ViewGroup.LayoutParams(-1, -1))
        line = text("", 12f, Color.WHITE).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            background = round(0x99000000.toInt(), 8f); setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            visibility = if (stats == "line") View.VISIBLE else View.GONE
        }
        layer.addView(line, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(12f), dp(10f), 0, 0) })
        warning = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = round(0xF01B1F27.toInt(), 14f, 0x33FFFFFF)
            setPadding(dp(14f), dp(6f), dp(6f), dp(6f)); visibility = View.GONE
            addView(text("Weak connection", 14f, Color.WHITE), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12f) })
        }
        layer.addView(warning, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12f) })
        prefConfig.enablePerfOverlay = stats == "full"
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // the size change puts the on-screen buttons back on top
        if (menu != null) setOnScreenController(false)
        if (::layer.isInitialized) {
            layer.bringToFront()
            // the small floating picture has no room for anything of ours
            if (isInPictureInPictureMode) closeMenu(now = true)
            layer.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
            if (!isInPictureInPictureMode && menu == null) setOnScreenController(settings.buttons)
        }
    }

    override fun onStart() { super.onStart(); PcClient.listeners.add(this); if (!PcClient.connected) PcClient.connect() }
    override fun onStop() { PcClient.listeners.remove(this); super.onStop() }

    override fun connectionStarted() {
        super.connectionStarted()
        runOnUiThread {
            val seen = getSharedPreferences("play", Context.MODE_PRIVATE)
            val n = seen.getInt("hinted", 0)
            if (n < 3) { seen.edit().putInt("hinted", n + 1).apply(); hint("Go back for the menu") }
        }
    }

    // ------------------------------------------------------------ numbers and network

    override fun onPerfNumbers(fps: Float, lossPercent: Float, rttMs: Int, decodeMs: Float) {
        if (stats != "line") return
        val s = statsLine(fps, lossPercent, rttMs, decodeMs)
        runOnUiThread { line.text = s; line.setTextColor(if (lossPercent >= 2f || rttMs > 80) 0xFFFFB4A8.toInt() else Color.WHITE) }
    }

    override fun showsOwnNetworkWarning() = true

    /** Main thread. */
    override fun onNetworkQuality(poor: Boolean) {
        if (!poor) { fade(warning, false); return }
        val now = SystemClock.uptimeMillis()
        if (now - warnedAt < 20_000 && warning.visibility != View.VISIBLE) return   // it was just closed: don't nag
        val lower = lowerStream(settings, StreamPrefs.size(this, settings.height), currentMbps())
        while (warning.childCount > 1) warning.removeViewAt(1)
        if (lower != null) warning.addView(pill("Use ${lower.height}p, ${lower.fps} fps, ${lower.mbps} Mbps", 0xFF2F6BFF.toInt()) {
            StreamPrefs.save(this, lower)
            end(again = true)
        })
        warning.addView(pill("Close", 0x22FFFFFF) { warnedAt = SystemClock.uptimeMillis(); fade(warning, false) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6f) })
        fade(warning, true)
    }

    private fun currentMbps() = prefConfig.bitrate / 1000

    // ------------------------------------------------------------ menu

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (menu != null) closeMenu() else openMenu() }

    private fun openMenu() {
        setInputGrabState(false)
        setOnScreenController(false)      // its buttons would sit on top of the menu
        layer.bringToFront()
        val shade = FrameLayout(this).apply {
            setBackgroundColor(0x66000000); isClickable = true; setOnClickListener { closeMenu() }
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10f), dp(12f), dp(10f), dp(12f)) }
        list.addView(text(intent.getStringExtra(EXTRA_PC_NAME) ?: "PC", 17f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(dp(10f), 0, 0, dp(8f)) })
        fun redraw() { closeMenu(now = true); openMenu() }
        list.addView(item(R.drawable.ic_play, "Keep playing") { closeMenu() })
        list.addView(item(R.drawable.ic_keyboard, "Keyboard") { closeMenu(); layer.postDelayed({ toggleKeyboard() }, 220) })
        list.addView(item(R.drawable.ic_pad, "Touch", if (prefConfig.touchscreenTrackpad) "Moves the pointer" else "Clicks where you touch") {
            prefConfig.touchscreenTrackpad = !prefConfig.touchscreenTrackpad
            createTouchContexts()
            keep { it.copy(touch = if (prefConfig.touchscreenTrackpad) "pad" else "touch") }; redraw()
        })
        list.addView(item(R.drawable.ic_game, "Buttons on the screen", if (settings.buttons) "On" else "Off") {
            keep { it.copy(buttons = !it.buttons) }; redraw()
        })
        list.addView(item(R.drawable.ic_lines, "Numbers", when (stats) { "line" -> "One line"; "full" -> "Everything"; else -> "Off" }) {
            stats = when (stats) { "off" -> "line"; "line" -> "full"; else -> "off" }
            keep { it.copy(stats = stats) }; showStats(); redraw()
        })
        if (PcState.connected && PcState.canMonitor) {
            list.addView(item(R.drawable.ic_screen_off, "Monitor off", "Stays off until you turn it on") { PcMonitor.set(this, false); closeMenu() })
            list.addView(item(R.drawable.ic_screen, "Monitor on") { PcMonitor.set(this, true); closeMenu() })
        }
        list.addView(item(R.drawable.ic_close, "End", "Your games stay open on the PC", tint = 0xFFFF9D92.toInt()) { end() })
        val panel = ScrollView(this).apply { background = round(0xF514171D.toInt(), 22f, 0x26FFFFFF); isClickable = true; addView(list) }
        shade.addView(panel, FrameLayout.LayoutParams(dp(300f), -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { setMargins(0, dp(12f), dp(16f), dp(12f)) })
        layer.addView(shade, FrameLayout.LayoutParams(-1, -1))
        menu = shade
        shade.alpha = 0f; shade.animate().alpha(1f).setDuration(140).setInterpolator(ease).start()
        panel.translationX = dp(24f).toFloat(); panel.animate().translationX(0f).setDuration(200).setInterpolator(ease).start()
    }

    private fun closeMenu(now: Boolean = false) {
        val m = menu ?: return
        menu = null
        if (now) layer.removeView(m) else m.animate().alpha(0f).setDuration(110).withEndAction { layer.removeView(m) }.start()
        if (!now) { setOnScreenController(settings.buttons); layer.bringToFront() }
        streamView.requestFocus()
        if (connected) { setInputGrabState(true); hideSystemUi(200) }
    }

    private fun keep(change: (StreamSettings) -> StreamSettings) { settings = change(settings); StreamPrefs.save(this, settings) }

    private fun showStats() {
        line.visibility = if (stats == "line") View.VISIBLE else View.GONE
        prefConfig.enablePerfOverlay = stats == "full"
        performanceOverlayView.visibility = if (stats == "full") View.VISIBLE else View.GONE
    }

    private fun end(again: Boolean = false) {
        if (ending) return
        ending = true
        if (again) PcPlay.again = true else PcPlay.quit(this)
        finish()
    }

    // ------------------------------------------------------------ small views

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }

    private fun round(color: Int, radius: Float, edge: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); if (edge != 0) setStroke(dp(1f), edge)
    }

    private fun pressable(color: Int, radius: Float) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(color, radius), round(Color.WHITE, radius))

    private fun pill(label: String, color: Int, act: () -> Unit) = text(label, 14f, Color.WHITE).apply {
        gravity = Gravity.CENTER; minHeight = dp(44f); setPadding(dp(14f), 0, dp(14f), 0)
        background = pressable(color, 10f); setOnClickListener { act() }
    }

    private fun item(icon: Int, label: String, sub: String? = null, tint: Int = Color.WHITE, act: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52f); setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        background = pressable(Color.TRANSPARENT, 14f); setOnClickListener { act() }
        addView(ImageView(context).apply { setImageResource(icon); setColorFilter(tint) }, LinearLayout.LayoutParams(dp(21f), dp(21f)).apply { marginEnd = dp(14f) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(label, 15f, tint))
            if (sub != null) addView(text(sub, 12.5f, 0xFFA7B0BF.toInt()))
        })
    }

    private fun hint(s: String) {
        val v = text(s, 14f, Color.WHITE).apply { background = round(0xD914171D.toInt(), 12f); setPadding(dp(14f), dp(9f), dp(14f), dp(9f)) }
        layer.addView(v, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(28f) })
        v.postDelayed({ v.animate().alpha(0f).setDuration(200).withEndAction { layer.removeView(v) }.start() }, 3500)
    }

    private fun fade(v: View, on: Boolean) {
        if (on == (v.visibility == View.VISIBLE)) return
        if (on) { v.alpha = 0f; v.visibility = View.VISIBLE; v.animate().alpha(1f).setDuration(160).setInterpolator(ease).withEndAction(null).start() }
        else v.animate().alpha(0f).setDuration(120).withEndAction { v.visibility = View.GONE }.start()
    }

    companion object {
        internal fun statsLine(fps: Float, loss: Float, rtt: Int, decode: Float) =
            String.format(Locale.US, "%.0f fps   %d ms   lost %.1f%%   decode %.0f ms", fps, rtt, loss, decode)

        /** One step down for a weak network, or null when it is already as light as it gets. */
        internal fun lowerStream(s: StreamSettings, size: Pair<Int, Int>, mbps: Int): StreamSettings? {
            val h = size.second
            val small = if (h < 720) s.height else "720"
            return when {
                s.fps > 60 -> s.copy(height = if (h > 1080) "1080" else if (h >= 1080) "1080" else small, fps = 60, mbps = minOf(20, maxOf(8, mbps / 2)))
                h > 720 -> s.copy(height = "720", mbps = minOf(10, maxOf(5, mbps / 2)))
                mbps > 4 -> s.copy(height = small, mbps = maxOf(4, mbps / 2))
                else -> null
            }
        }
    }
}

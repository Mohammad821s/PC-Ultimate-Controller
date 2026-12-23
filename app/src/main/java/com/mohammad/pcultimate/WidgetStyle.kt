package com.mohammad.pcultimate

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * What one placed widget shows and how it looks. Saved per widget id, edited in WidgetConfigActivity.
 */
data class WidgetStyle(
    /** app | wallpaper | dark | black | light | glass | art | gradient */
    val theme: String = "app",
    /** "app", "wallpaper", or "#RRGGBB" */
    val accent: String = "app",
    /** background opacity 0..100 */
    val opacity: Int = 100,
    /** the parts that are on, top to bottom: player, controls, volume, shortcuts, actions */
    val blocks: List<String> = listOf("player", "controls", "shortcuts", "actions", "volume"),
    val controls: List<String> = listOf("back", "prev", "play", "next", "fwd"),
    val actions: List<String> = listOf("touchpad"),
    /** empty = your shortcuts in their app order */
    val shortcutIds: List<String> = emptyList(),
    /** round | soft | square */
    val shape: String = "soft",
    /** fill | tint | outline | plain */
    val buttons: String = "fill",
    val compact: Boolean = false,
    val labels: Boolean = false,
    /** shut down and restart need a second tap */
    val confirm: Boolean = true,
) {
    fun toJson(): String = JSONObject()
        .put("theme", theme).put("accent", accent).put("opacity", opacity)
        .put("blocks", JSONArray(blocks)).put("controls", JSONArray(controls)).put("actions", JSONArray(actions))
        .put("ids", JSONArray(shortcutIds)).put("shape", shape).put("buttons", buttons)
        .put("compact", compact).put("labels", labels).put("confirm", confirm).toString()

    /** The look of [o] on this widget's own content. */
    fun withLookOf(o: WidgetStyle) = copy(theme = o.theme, accent = o.accent, opacity = o.opacity,
        shape = o.shape, buttons = o.buttons, compact = o.compact, labels = o.labels)

    companion object {
        val ALL_BLOCKS = listOf("player", "controls", "volume", "shortcuts", "actions")

        private fun p(c: Context) = c.getSharedPreferences("widgets", Context.MODE_PRIVATE)

        fun fromJson(text: String): WidgetStyle {
            val j = JSONObject(text)
            val d = WidgetStyle()
            fun list(k: String, def: List<String>) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: def
            return WidgetStyle(
                j.optString("theme", d.theme), j.optString("accent", d.accent), j.optInt("opacity", d.opacity),
                list("blocks", d.blocks).filter { it in ALL_BLOCKS }, list("controls", d.controls),
                list("actions", d.actions).filter { WidgetActions[it] != null }, list("ids", d.shortcutIds),
                j.optString("shape", d.shape), j.optString("buttons", d.buttons),
                j.optBoolean("compact", d.compact), j.optBoolean("labels", d.labels), j.optBoolean("confirm", d.confirm),
            )
        }

        /** What a freshly placed widget looks like. */
        fun defaultFor(provider: String): WidgetStyle = when {
            provider.endsWith("WidgetPower") -> WidgetStyle(blocks = listOf("actions"), actions = listOf("power"))
            provider.endsWith("WidgetSmall") -> WidgetStyle(blocks = listOf("player", "controls"), controls = listOf("prev", "play", "next"))
            provider.endsWith("WidgetLarge") -> WidgetStyle(blocks = listOf("player", "controls", "volume", "shortcuts", "actions"),
                actions = listOf("touchpad", "screen", "power"))
            else -> WidgetStyle()
        }

        fun load(c: Context, id: Int): WidgetStyle {
            val s = p(c)
            s.getString("w$id.v2", null)?.let { t -> try { return fromJson(t) } catch (e: Exception) {} }
            val k = "w$id."
            if (!s.contains(k + "theme"))
                return defaultFor(AppWidgetManager.getInstance(c).getAppWidgetInfo(id)?.provider?.className ?: "")
            // customized before parts could be reordered: same content, same look
            val d = WidgetStyle()
            return d.copy(
                theme = s.getString(k + "theme", d.theme) ?: d.theme,
                accent = s.getString(k + "accent", d.accent) ?: d.accent,
                opacity = s.getInt(k + "opacity", d.opacity),
                blocks = listOfNotNull("player",
                    "controls".takeIf { s.getBoolean(k + "controls", true) },
                    "shortcuts".takeIf { s.getBoolean(k + "shortcuts", true) },
                    "actions".takeIf { s.getBoolean(k + "pad", true) },
                    "volume".takeIf { s.getBoolean(k + "volume", true) }),
                shortcutIds = (s.getString(k + "ids", "") ?: "").split(',').filter { it.isNotBlank() },
            )
        }

        fun save(c: Context, id: Int, w: WidgetStyle) = p(c).edit().putString("w$id.v2", w.toJson()).apply()

        fun delete(c: Context, id: Int) {
            val k = "w$id."
            val e = p(c).edit()
            p(c).all.keys.filter { it.startsWith(k) }.forEach { e.remove(it) }
            e.apply()
        }
    }
}

/** Ready-made contents to start from. They change what the widget shows, not its colors. */
data class WidgetTemplate(val name: String, val icon: Int, val apply: (WidgetStyle) -> WidgetStyle)

val WidgetTemplates = listOf(
    WidgetTemplate("Full remote", R.drawable.ic_tune) {
        it.copy(blocks = WidgetStyle.ALL_BLOCKS, controls = WidgetActions.media.map { a -> a.id }, actions = listOf("touchpad", "screen", "power"))
    },
    WidgetTemplate("Player", R.drawable.ic_music) {
        it.copy(blocks = listOf("player", "controls", "volume"), controls = WidgetActions.media.map { a -> a.id })
    },
    WidgetTemplate("Launcher", R.drawable.ic_open) { it.copy(blocks = listOf("shortcuts"), labels = true) },
    WidgetTemplate("Movie night", R.drawable.ic_sleep) {
        it.copy(blocks = listOf("player", "controls", "volume", "actions"), controls = listOf("back", "play", "fwd"),
            actions = listOf("touchpad", "fullscreen", "screen_off", "power"))
    },
    WidgetTemplate("Control panel", R.drawable.ic_screen) {
        it.copy(blocks = listOf("actions"), labels = true,
            actions = listOf("touchpad", "screen", "mic", "mute", "lock", "sleep", "screen_off", "power"))
    },
    WidgetTemplate("Power", R.drawable.ic_power) { it.copy(blocks = listOf("actions"), actions = listOf("power")) },
)

/** The concrete colors a style resolves to right now (system dark mode, wallpaper, app accent). */
data class WidgetColors(
    val bg: Int,
    val tile: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    /** background alpha 0..255 */
    val alpha: Int,
    /** drawn background: "art", "gradient" or "" */
    val picture: String,
    /** accent that is readable as an icon on the background */
    val accentText: Int,
    val dark: Boolean,
)

object WidgetPalette {
    const val DANGER = 0xFFE5484D.toInt()

    fun resolve(c: Context, s: WidgetStyle, hasArt: Boolean = false): WidgetColors {
        AppSettings.load(c)
        val systemDark = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val theme = if (s.theme == "app") when (AppSettings.themeMode) {
            "light" -> "light"; "dark" -> "dark"; "black" -> "black"; else -> if (systemDark) "dark" else "light"
        } else s.theme
        val dynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val dark = if (theme == "wallpaper") systemDark else theme != "light"
        val accent = accentColor(c, s.accent, dark)
        val base = when (theme) {
            "light" -> 0xFFF4F5F8.toInt()
            "black" -> 0xFF000000.toInt()
            "glass" -> 0xFF0E1014.toInt()
            "wallpaper" -> if (dynamic) c.getColor(if (dark) android.R.color.system_accent2_900 else android.R.color.system_accent2_50)
                else if (dark) 0xFF16181D.toInt() else 0xFFF4F5F8.toInt()
            else -> 0xFF16181D.toInt()
        }
        val alpha = s.opacity.coerceIn(0, 100) * 255 / 100
        return WidgetColors(
            bg = base,
            alpha = if (theme == "glass") minOf(alpha, 150) else alpha,
            picture = when { theme == "gradient" -> "gradient"; theme == "art" -> if (hasArt) "art" else "gradient"; else -> "" },
            tile = if (dark) 0x24FFFFFF else 0x12000000,
            text = if (dark) 0xFFF2F3F5.toInt() else 0xFF14161B.toInt(),
            muted = if (dark) 0xFFB4BAC5.toInt() else 0xFF555C69.toInt(),
            accent = accent,
            onAccent = if (luminance(accent) > 0.45) 0xFF0B0C0F.toInt() else Color.WHITE,
            accentText = readable(accent, dark),
            dark = dark,
        )
    }

    /** Moves a color toward white (or black) until it stands out on the background. */
    fun readable(color: Int, dark: Boolean): Int {
        var x = color
        repeat(8) {
            val l = luminance(x)
            if (if (dark) l > 0.24 else l < 0.18) return x
            x = blend(x, if (dark) Color.WHITE else Color.BLACK, 0.16f)
        }
        return x
    }

    fun blend(a: Int, b: Int, t: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return Color.rgb(m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }

    fun accentColor(c: Context, a: String, dark: Boolean): Int = when {
        a == "wallpaper" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            c.getColor(if (dark) android.R.color.system_accent1_300 else android.R.color.system_accent1_600)
        a.startsWith("#") -> try { Color.parseColor(a) } catch (e: Exception) { AppSettings.accent }
        else -> currentAccent(c)
    }

    fun luminance(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }
}

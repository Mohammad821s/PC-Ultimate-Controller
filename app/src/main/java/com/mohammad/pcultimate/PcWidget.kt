package com.mohammad.pcultimate

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * All widget entries share one builder. WidgetPlanner decides what fits at the widget's exact
 * size, this file turns that into views. The class names stay the same so widgets placed
 * earlier keep working.
 */
open class BaseWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        ids.forEach { Widgets.update(context, manager, it) }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) =
        Widgets.update(context, manager, id)

    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { WidgetStyle.delete(context, it) }
}

/** Medium (4 x 2) */
class PcWidget : BaseWidget()
class WidgetSmall : BaseWidget()
class WidgetLarge : BaseWidget()
/** One button: shut down, or turn on while the PC is off (1 x 1) */
class WidgetPower : BaseWidget()

/** What the PC is doing, as the widgets show it. The preview passes its own. */
data class WidgetPcState(
    val connected: Boolean,
    val canWake: Boolean,
    val pcName: String,
    val media: MediaState?,
    val volume: Float?,
    val micOn: Boolean,
    val armed: String = "",
    val going: String = "",
    val shortcuts: List<Shortcut>,
    /** Bluetooth alone still runs the player buttons */
    val bluetooth: Boolean = false,
) {
    val live get() = connected || bluetooth
}

object Widgets {
    val providers = listOf(PcWidget::class.java, WidgetSmall::class.java, WidgetLarge::class.java, WidgetPower::class.java)

    fun allIds(c: Context): List<Int> {
        val m = AppWidgetManager.getInstance(c)
        return providers.flatMap { m.getAppWidgetIds(ComponentName(c, it)).toList() }
    }

    fun nameOf(provider: String) = when {
        provider.endsWith("WidgetSmall") -> "Now playing"
        provider.endsWith("WidgetLarge") -> "Full remote"
        provider.endsWith("WidgetPower") -> "PC power"
        else -> "Player and shortcuts"
    }

    /** Size to preview a widget at before it is on the home screen. */
    fun defaultSize(provider: String) = when {
        provider.endsWith("WidgetSmall") -> SizeF(160f, 180f)
        provider.endsWith("WidgetLarge") -> SizeF(340f, 310f)
        provider.endsWith("WidgetPower") -> SizeF(80f, 90f)
        else -> SizeF(340f, 180f)
    }

    fun updateAll(c: Context) {
        PcClient.init(c)
        val m = AppWidgetManager.getInstance(c)
        allIds(c).forEach { update(c, m, it) }
    }

    private val main = Handler(Looper.getMainLooper())
    private var waiting = false

    /** Several changes in a row (volume, connection) become one update. */
    fun refreshSoon(c: Context) {
        val app = c.applicationContext
        main.post {
            if (waiting) return@post
            waiting = true
            main.postDelayed({ waiting = false; updateAll(app) }, 120)
        }
    }

    fun update(c: Context, m: AppWidgetManager, id: Int) {
        PcClient.init(c)
        try {
            val style = WidgetStyle.load(c, id)
            val state = live()
            val sizes = sizesOf(m.getAppWidgetOptions(id))
            val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                RemoteViews(sizes.associateWith { build(c, id, style, it.width, it.height, state) })
            else sizes.first().let { build(c, id, style, it.width, it.height, state) }
            m.updateAppWidget(id, views)
        } catch (e: Exception) {
            android.util.Log.e("PcWidget", "update $id", e)
        }
    }

    /** The exact sizes the launcher uses (portrait and landscape), so nothing is cut or left empty. */
    fun sizesOf(o: Bundle): List<SizeF> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val exact = o.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                ?.filter { it.width > 0 && it.height > 0 }?.distinct()?.take(4)
            if (!exact.isNullOrEmpty()) return exact
        }
        val minW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).toFloat()
        val maxW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).toFloat()
        val minH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).toFloat()
        val maxH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).toFloat()
        if (minW > 0 && maxH > 0) return listOf(SizeF(minW, maxH), SizeF(max(minW, maxW), if (minH > 0) minH else maxH)).distinct()
        // the launcher said nothing yet: a spread to pick from until it does
        return listOf(SizeF(70f, 80f), SizeF(150f, 60f), SizeF(150f, 150f), SizeF(300f, 60f), SizeF(300f, 150f), SizeF(300f, 220f), SizeF(300f, 300f))
    }

    fun live() = WidgetPcState(PcClient.connected, PcWaker.linked, PcState.pcName, PcClient.media, PcState.volume,
        MicState.on, PcPower.armed, PcPower.going, PcState.shortcuts, BtHid.active)

    /** For the customize screen and the widget picker: real data where there is some, a sample where not. */
    fun sample(c: Context): WidgetPcState {
        PcClient.init(c)
        val s = live()
        return s.copy(connected = true, armed = "", going = "", volume = s.volume ?: 0.6f,
            pcName = s.pcName.ifBlank { "Your PC" },
            media = s.media ?: MediaState("Evening playlist", "Spotify", "", true, null),
            shortcuts = s.shortcuts.ifEmpty { listOf("YouTube", "Netflix", "Games", "Files", "Browser").map { Shortcut(it, it, "app") } })
    }

    // ------------------------------------------------------------ what a tap does

    private fun service(c: Context, id: Int, action: String, extra: String?): PendingIntent {
        val i = PcService.intent(c, action, extra)
        // the address makes each button's intent its own
        i.data = Uri.parse("puc://widget/$id/$action/${Uri.encode(extra ?: "")}")
        return PendingIntent.getForegroundService(c, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun activity(c: Context, id: Int, cls: Class<*>, what: String): PendingIntent {
        val i = Intent(c, cls).setData(Uri.parse("puc://widget/$id/$what"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun intentFor(c: Context, id: Int, s: WidgetStyle, st: WidgetPcState, key: String): PendingIntent {
        if (key.startsWith("sc:")) return service(c, id, PcService.ACTION_SHORTCUT, key.drop(3))
        fun media(a: String) = service(c, id, PcService.ACTION_MEDIA, a)
        fun power(a: String) = service(c, id, PcService.ACTION_POWER, a + if (s.confirm) "" else "!")
        return when (key) {
            "back" -> media("left"); "prev" -> media("prev"); "play" -> media("playpause")
            "next" -> media("next"); "fwd" -> media("right")
            "mute", "voldown", "volup", "fullscreen" -> media(key)
            "touchpad" -> service(c, id, PcService.ACTION_TOUCHPAD, null)
            "screen" -> activity(c, id, StreamActivity::class.java, "screen")
            "voice" -> activity(c, id, VoiceActivity::class.java, "voice")
            "camera" -> activity(c, id, CameraActivity::class.java, "camera")
            "paste" -> activity(c, id, PasteActivity::class.java, "paste")
            "customize" -> activity(c, id, WidgetConfigActivity::class.java, "customize")
            "power" -> when {
                st.connected || st.going.isNotEmpty() || st.armed.isNotEmpty() -> power("shutdown")
                st.canWake -> service(c, id, PcService.ACTION_WAKE, null)
                else -> service(c, id, PcService.ACTION_START, null)
            }
            "game" -> PendingIntent.getActivity(c, 0, MainActivity.play(c).setData(Uri.parse("puc://widget/$id/game")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            "restart", "sleep", "lock", "screen_off", "monitor_off", "monitor_on" -> power(key)
            // Android lets a widget tap start the microphone only when it starts that service itself
            "mic" -> when {
                st.micOn -> service(c, id, PcService.ACTION_MIC_OFF, null)
                MicService.allowed(c) -> PendingIntent.getForegroundService(c, 7, Intent(c, MicService::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                else -> activity(c, id, MainActivity::class.java, "app")
            }
            else -> activity(c, id, MainActivity::class.java, "app")
        }
    }

    // ------------------------------------------------------------ build

    /** Same views the home screen gets, without the taps. */
    fun preview(c: Context, s: WidgetStyle, wDp: Float, hDp: Float, st: WidgetPcState = sample(c)): RemoteViews =
        build(c, 0, s, wDp, hDp, st, taps = false)

    fun plan(s: WidgetStyle, w: Float, h: Float, shortcuts: List<Shortcut>) = WidgetPlanner.plan(s, w, h, shortcuts.map { it.id })

    private class Ctx(val c: Context, val id: Int, val s: WidgetStyle, val st: WidgetPcState, val col: WidgetColors, val taps: Boolean) {
        val d = c.resources.displayMetrics.density
        fun click(v: RemoteViews, viewId: Int, key: String) {
            if (taps) v.setOnClickPendingIntent(viewId, intentFor(c, id, s, st, key))
        }
    }

    private fun build(c: Context, id: Int, s: WidgetStyle, w: Float, h: Float, st: WidgetPcState, taps: Boolean = true): RemoteViews {
        val art = st.media?.thumb
        val x = Ctx(c, id, s, st, WidgetPalette.resolve(c, s, art != null), taps)
        val plan = plan(s, w, h, st.shortcuts)
        val v = RemoteViews(c.packageName, R.layout.w_root)
        background(x, v, art, w, h)
        val p = (plan.pad * x.d).toInt()
        v.setViewPadding(R.id.w_col, p, p, p, p)
        v.removeAllViews(R.id.w_col)

        if (plan.bar) {
            val row = row(c, R.layout.w_row, plan.rows.first().height)
            plan.rows.forEach { r ->
                when (r) {
                    is PlanRow.Player -> {
                        val pv = player(x, r)
                        // beside the buttons it takes the width they leave
                        row.addView(R.id.w_row, RemoteViews(c.packageName, R.layout.w_side).apply {
                            removeAllViews(R.id.w_side); addView(R.id.w_side, pv)
                        })
                    }
                    is PlanRow.Cells -> {
                        val n = r.cells.size
                        val hasPlayer = plan.rows.size > 1
                        val cw = if (hasPlayer) 50f else plan.innerW / n
                        r.cells.forEach { row.addView(R.id.w_row, cell(x, it, cw, r.height, "line", fixed = hasPlayer)) }
                    }
                    else -> {}
                }
            }
            v.addView(R.id.w_col, row)
            return v
        }
        plan.rows.forEach { r ->
            when (r) {
                is PlanRow.Player -> v.addView(R.id.w_col, player(x, r))
                is PlanRow.Volume -> v.addView(R.id.w_col, volume(x, r, plan.innerW))
                is PlanRow.Cells -> {
                    val row = row(c, R.layout.w_row, r.height)
                    val spans = r.cells.sumOf { it.span.toDouble() }.toFloat()
                    r.cells.forEach { row.addView(R.id.w_row, cell(x, it, plan.innerW * it.span / spans, r.height, r.block)) }
                    v.addView(R.id.w_col, row)
                }
            }
        }
        return v
    }

    private fun row(c: Context, layout: Int, height: Float) = RemoteViews(c.packageName, layout).apply {
        removeAllViews(R.id.w_row)
        height(this, R.id.w_row, height)
    }

    private fun height(v: RemoteViews, viewId: Int, dp: Float) {
        // older Androids share the height by weight instead, which is close
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) v.setViewLayoutHeight(viewId, dp, TypedValue.COMPLEX_UNIT_DIP)
    }

    private fun tint(v: RemoteViews, viewId: Int, color: Int) {
        v.setInt(viewId, "setColorFilter", color or 0xFF000000.toInt())
        v.setInt(viewId, "setImageAlpha", Color.alpha(color))
    }

    // ---- now playing

    private fun player(x: Ctx, r: PlanRow.Player): RemoteViews {
        val m = x.st.media
        val off = !x.st.connected
        val v = RemoteViews(x.c.packageName, when {
            r.tall -> R.layout.w_player_tall
            r.art >= 96 -> R.layout.w_player_96
            r.art >= 72 -> R.layout.w_player_72
            r.art >= 56 -> R.layout.w_player_56
            r.art >= 44 -> R.layout.w_player_44
            else -> R.layout.w_player_36
        })
        height(v, R.id.w_player, r.height)
        v.setImageViewBitmap(R.id.w_art, artBitmap(x.c, x.col, if (off) null else m?.thumb, x.s.shape, off))
        val name = x.st.pcName.ifBlank { "Your PC" }
        v.setTextViewText(R.id.w_title, if (off || m == null) name else m.title.ifBlank { m.app })
        v.setTextViewText(R.id.w_artist, when {
            x.st.going == "shutdown" -> "Shutting down…"
            x.st.going == "restart" -> "Restarting…"
            off -> "Not connected"
            m == null -> "Nothing playing"
            else -> listOf(m.artist, m.app).filter { it.isNotBlank() }.distinct().joinToString(", ")
        })
        v.setTextColor(R.id.w_title, x.col.text)
        v.setTextColor(R.id.w_artist, x.col.muted)
        v.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, if (r.art >= 72) 18f else if (r.art >= 56) 16f else 14f)
        if (r.art >= 96) v.setInt(R.id.w_title, "setMaxLines", 2)
        x.click(v, R.id.w_art, "app")
        x.click(v, R.id.w_texts, "app")

        // while the PC is off, its place is the turn-on button
        val key = when { r.tall -> null; off && x.st.canWake && "power" !in shownActions(x) -> "power"; r.button -> "play"; else -> null }
        if (key != null) {
            val k = look(x, key)
            v.setViewVisibility(R.id.w_hbtn, View.VISIBLE)
            v.setImageViewResource(R.id.w_hshape, R.drawable.w_fill_round.takeIf { x.s.shape == "round" } ?: shape(x.s.shape, false))
            tint(v, R.id.w_hshape, x.col.accent)
            v.setImageViewResource(R.id.w_hicon, k.icon)
            tint(v, R.id.w_hicon, x.col.onAccent)
            v.setContentDescription(R.id.w_hbtn, k.label)
            x.click(v, R.id.w_hbtn, key)
        }
        return v
    }

    private fun shownActions(x: Ctx) = if ("actions" in x.s.blocks) x.s.actions else emptyList()

    // ---- volume: tap the bar where you want it

    private fun volume(x: Ctx, r: PlanRow.Volume, innerW: Float): RemoteViews {
        val row = row(x.c, R.layout.w_row_low, r.height)
        val vol = x.st.volume
        if (vol == null) {
            listOf("voldown", "mute", "volup").forEach { row.addView(R.id.w_row, cell(x, PlanCell(it), innerW / 3, r.height, "volume")) }
            return row
        }
        row.addView(R.id.w_row, cell(x, PlanCell("voldown"), 46f, r.height, "bare"))
        val lit = (vol * r.segments).roundToInt()
        for (i in 1..r.segments) {
            val seg = RemoteViews(x.c.packageName, R.layout.w_segment)
            tint(seg, R.id.w_shape, if (i <= lit) x.col.accentText else x.col.tile)
            val pct = i * 100 / r.segments
            seg.setContentDescription(R.id.w_cell, "Volume $pct%")
            if (x.taps) seg.setOnClickPendingIntent(R.id.w_cell, service(x.c, x.id, PcService.ACTION_VOLUME, pct.toString()))
            row.addView(R.id.w_row, seg)
        }
        row.addView(R.id.w_row, cell(x, PlanCell("volup"), 46f, r.height, "bare"))
        return row
    }

    // ---- buttons

    private class Look(val label: String, val icon: Int, val solid: Int? = null, val color: Int? = null, val dim: Boolean = false)

    /** Icon, name and color of a button right now: some change with what the PC is doing. */
    private fun look(x: Ctx, key: String): Look {
        val a = WidgetActions[key] ?: return Look("", R.drawable.ic_more)
        val st = x.st
        val red = WidgetPalette.DANGER
        return when (key) {
            "play" -> if (!st.live) Look("Play", R.drawable.ic_play, dim = true)
                else if (st.media?.playing == true) Look("Pause", R.drawable.ic_pause, x.col.accent) else Look("Play", R.drawable.ic_play, x.col.accent)
            "power" -> when {
                st.going.isNotEmpty() -> Look("Cancel", R.drawable.ic_close, red)
                st.armed == "shutdown" -> Look("Tap again", R.drawable.ic_power, red)
                st.connected -> Look(a.label, a.icon, color = WidgetPalette.readable(red, x.col.dark))
                st.canWake -> Look("Turn on", a.icon, x.col.accent)
                else -> Look("Connect", a.icon, dim = true)
            }
            "restart" -> when {
                st.going == "restart" -> Look("Cancel", R.drawable.ic_close, red)
                st.armed == "restart" -> Look("Tap again", a.icon, red)
                else -> Look(a.label, a.icon)
            }
            "mic" -> if (st.micOn) Look("Mic on", a.icon, red) else Look(a.label, a.icon)
            "camera" -> if (CamState.on) Look("Camera on", a.icon, red) else Look(a.label, a.icon)
            "touchpad" -> Look(a.label, a.icon, color = x.col.accentText, dim = !st.live)
            else -> Look(a.label, a.icon, dim = !st.live && key != "app" && key != "customize")
        }
    }

    private fun shape(name: String, outline: Boolean) = when (name) {
        "round" -> if (outline) R.drawable.w_line_round else R.drawable.w_fill_round
        "square" -> if (outline) R.drawable.w_line_square else R.drawable.w_fill_square
        else -> if (outline) R.drawable.w_line_soft else R.drawable.w_fill_soft
    }

    private fun cell(x: Ctx, p: PlanCell, w: Float, h: Float, block: String, fixed: Boolean = false): RemoteViews {
        val sc = if (p.key.startsWith("sc:")) x.st.shortcuts.firstOrNull { it.id == p.key.drop(3) } else null
        val look = if (sc == null) look(x, p.key) else Look(sc.name, 0)
        val labelled = block in listOf("actions", "shortcuts", "one")
        val wide = labelled && sc == null && w >= 118 && h < 84
        val under = !wide && labelled && w >= 54 && h >= (if (x.s.labels) 58 else 84) && (x.s.labels || block == "one" || look.solid != null)
        val room = min(w - 6, h - 6 - if (under) 14 else 0)
        val big = sc != null
        val size = when {
            wide -> if (h >= 56) 24 else 20
            p.span > 1f -> if (room >= 66) 30 else if (room >= 46) 24 else 20
            big -> listOf(48, 38, 30, 24, 20, 16).first { it <= room * 0.66f || it == 16 }
            else -> listOf(38, 30, 24, 20, 16).first { it <= room * 0.46f || it == 16 }
        }
        val v = RemoteViews(x.c.packageName, when {
            fixed -> R.layout.w_cell_fixed
            wide -> if (size == 24) R.layout.w_cell_24_wide else R.layout.w_cell_20_wide
            p.span > 1f -> when (size) { 30 -> R.layout.w_cell_30_big; 24 -> R.layout.w_cell_24_big; else -> R.layout.w_cell_20_big }
            else -> when (size) {
                48 -> R.layout.w_cell_48; 38 -> R.layout.w_cell_38; 30 -> R.layout.w_cell_30
                24 -> R.layout.w_cell_24; 20 -> R.layout.w_cell_20; else -> R.layout.w_cell_16
            }
        })

        // the tile behind it
        val style = x.s.buttons
        val shapeColor = when {
            look.solid != null -> look.solid
            block == "bare" || style == "plain" -> null
            style == "outline" -> if (x.col.dark) 0x5CFFFFFF else 0x47000000
            style == "tint" -> (x.col.accentText and 0xFFFFFF) or (if (x.col.dark) 0x30000000 else 0x26000000)
            else -> x.col.tile
        }
        if (shapeColor == null) v.setViewVisibility(R.id.w_shape, View.GONE)
        else {
            v.setImageViewResource(R.id.w_shape, shape(x.s.shape, outline = style == "outline" && look.solid == null))
            tint(v, R.id.w_shape, shapeColor)
        }

        // what's on it
        val fg = when {
            look.solid == x.col.accent -> x.col.onAccent
            look.solid != null -> Color.WHITE
            look.dim -> x.col.muted
            look.color != null -> look.color
            style == "tint" -> x.col.accentText
            else -> x.col.text
        }
        if (sc != null) {
            val icon = sc.icon
            if (icon != null) {
                v.setImageViewBitmap(R.id.w_icon, icon)
                if (!x.st.live) v.setInt(R.id.w_icon, "setImageAlpha", 120)
            }
            else {
                v.setViewVisibility(R.id.w_icon, View.GONE)
                v.setViewVisibility(R.id.w_letter, View.VISIBLE)
                v.setTextViewText(R.id.w_letter, sc.name.take(1).uppercase())
                v.setTextViewTextSize(R.id.w_letter, TypedValue.COMPLEX_UNIT_DIP, size * 0.8f)
                v.setTextColor(R.id.w_letter, if (!x.st.live) x.col.muted else
                    WidgetPalette.readable(tints[(sc.name.hashCode() and 0x7fffffff) % tints.size], x.col.dark))
            }
        } else {
            v.setImageViewResource(R.id.w_icon, look.icon)
            tint(v, R.id.w_icon, fg)
        }
        if (wide || under) {
            v.setViewVisibility(R.id.w_label, View.VISIBLE)
            v.setTextViewText(R.id.w_label, look.label)
            v.setTextColor(R.id.w_label, if (sc != null) (if (x.st.live) x.col.text else x.col.muted) else if (look.solid != null || look.dim) fg else x.col.text)
        }
        v.setContentDescription(R.id.w_cell, look.label)
        x.click(v, R.id.w_cell, p.key)
        return v
    }

    // ------------------------------------------------------------ drawing

    private fun background(x: Ctx, v: RemoteViews, art: Bitmap?, w: Float, h: Float) {
        val col = x.col
        if (col.picture.isEmpty()) {
            tint(v, R.id.w_bg, (col.bg and 0xFFFFFF) or (col.alpha shl 24))
            return
        }
        v.setViewVisibility(R.id.w_bg, View.GONE)
        v.setViewVisibility(R.id.w_bg_img, View.VISIBLE)
        v.setImageViewBitmap(R.id.w_bg_img, picture(x.c, col, art, w, h))
        v.setInt(R.id.w_bg_img, "setImageAlpha", col.alpha)
    }

    /** The cover, blurred, or a glow of the accent color. Small: widgets have a memory budget. */
    private fun picture(c: Context, col: WidgetColors, art: Bitmap?, wDp: Float, hDp: Float): Bitmap {
        val scale = min(c.resources.displayMetrics.density, 420f / max(wDp, hDp))
        val w = max(1, (wDp * scale).toInt())
        val h = max(1, (hDp * scale).toInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val r = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            c.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / c.resources.displayMetrics.density else 24f) * scale
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun fill(s: Shader?, color: Int = Color.BLACK) { p.color = color; p.shader = s; cv.drawRoundRect(rect, r, r, p) }
        if (col.picture == "art" && art != null) {
            // cheap blur: shrink a lot, then stretch back in steps
            val crop = squareCrop(art)
            val soft = listOf(40, 20, 10, 5, 10, 20, 40, 72).fold(crop) { b, n -> Bitmap.createScaledBitmap(b, n, n, true) }
            val k = max(w, h) / 72f
            fill(BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate((w - 72 * k) / 2, (h - 72 * k) / 2) })
            })
            fill(LinearGradient(0f, 0f, 0f, h.toFloat(), 0x73000000, 0xB3000000.toInt(), Shader.TileMode.CLAMP))
        } else {
            val deep = WidgetPalette.blend(col.accent, 0xFF0B0D12.toInt(), 0.72f)
            val mid = WidgetPalette.blend(col.accent, 0xFF0B0D12.toInt(), 0.38f)
            fill(LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), mid, deep, Shader.TileMode.CLAMP))
            val glow = (WidgetPalette.blend(col.accent, Color.WHITE, 0.15f) and 0xFFFFFF) or 0x59000000
            fill(RadialGradient(w * 0.1f, 0f, max(w, h) * 0.75f, glow, glow and 0xFFFFFF, Shader.TileMode.CLAMP))
        }
        return bmp
    }

    private val tints = intArrayOf(
        0xFFE5534B.toInt(), 0xFFF0883E.toInt(), 0xFFD29922.toInt(), 0xFF3FB950.toInt(),
        0xFF2EA6A6.toInt(), 0xFF4C8DFF.toInt(), 0xFF8B6CEF.toInt(), 0xFFDB61A2.toInt()
    )

    private fun squareCrop(b: Bitmap): Bitmap {
        val n = min(b.width, b.height)
        return Bitmap.createBitmap(b, (b.width - n) / 2, (b.height - n) / 2, n, n)
    }

    private fun artBitmap(c: Context, col: WidgetColors, art: Bitmap?, shape: String, off: Boolean): Bitmap {
        val size = 240
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val r = size * when (shape) { "round" -> 0.5f; "square" -> 0.1f; else -> 0.24f }
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        if (art != null) {
            val shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = max(size.toFloat() / art.width, size.toFloat() / art.height)
            shader.setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate((size - art.width * scale) / 2f, (size - art.height * scale) / 2f)
            })
            cv.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
        } else {
            val fg = if (off) col.muted else col.accentText
            cv.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (fg and 0xFFFFFF) or 0x2E000000 })
            ContextCompat.getDrawable(c, if (off) R.drawable.ic_screen_off else R.drawable.ic_music)?.mutate()?.let {
                it.setTint(fg)
                val pad = (size * 0.29f).toInt()
                it.setBounds(pad, pad, size - pad, size - pad)
                it.draw(cv)
            }
        }
        return bmp
    }
}

package com.mohammad.pcultimate

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Everything a widget button can do. */
data class WidgetAction(val id: String, val label: String, val icon: Int)

object WidgetActions {
    val media = listOf(
        WidgetAction("back", "Back 10 s", R.drawable.ic_back10),
        WidgetAction("prev", "Previous", R.drawable.ic_prev),
        WidgetAction("play", "Play", R.drawable.ic_play),
        WidgetAction("next", "Next", R.drawable.ic_next),
        WidgetAction("fwd", "Forward 10 s", R.drawable.ic_fwd10),
    )
    val quick = listOf(
        WidgetAction("touchpad", "Touchpad", R.drawable.ic_pad),
        WidgetAction("power", "Shut down", R.drawable.ic_power),
        WidgetAction("screen", "PC screen", R.drawable.ic_screen),
        WidgetAction("game", "Play games", R.drawable.ic_game),
        WidgetAction("voice", "Speak", R.drawable.ic_voice),
        WidgetAction("mic", "Mic", R.drawable.ic_mic),
        WidgetAction("camera", "Camera", R.drawable.ic_camera),
        WidgetAction("paste", "Paste to PC", R.drawable.ic_paste),
        WidgetAction("screen_off", "Screen off", R.drawable.ic_screen_off),
        WidgetAction("monitor_off", "Monitor off", R.drawable.ic_screen_off),
        WidgetAction("monitor_on", "Monitor on", R.drawable.ic_screen),
        WidgetAction("sleep", "Sleep", R.drawable.ic_sleep),
        WidgetAction("lock", "Lock", R.drawable.ic_lock),
        WidgetAction("restart", "Restart", R.drawable.ic_restart),
        WidgetAction("fullscreen", "Full screen", R.drawable.ic_fullscreen),
        WidgetAction("mute", "Mute", R.drawable.ic_vol_off),
        WidgetAction("app", "Open app", R.drawable.ic_open),
        WidgetAction("customize", "Customize", R.drawable.ic_tune),
    )
    private val all = (media + quick +
        listOf(WidgetAction("voldown", "Volume down", R.drawable.ic_vol_low), WidgetAction("volup", "Volume up", R.drawable.ic_vol_high)))
        .associateBy { it.id }
    operator fun get(id: String) = all[id]
}

/** One button: an action ("play") or a shortcut ("sc:<id>"). [span] = share of the row. */
data class PlanCell(val key: String, val span: Float = 1f)

sealed class PlanRow {
    abstract val height: Float
    data class Player(override val height: Float, val art: Int, val tall: Boolean, val button: Boolean) : PlanRow()
    data class Cells(override val height: Float, val block: String, val cells: List<PlanCell>) : PlanRow()
    data class Volume(override val height: Float, val segments: Int) : PlanRow()
}

data class WidgetPlan(
    val pad: Float,
    val innerW: Float,
    /** a single line: the player (or null) and then buttons */
    val bar: Boolean,
    val rows: List<PlanRow>,
    /** blocks that are switched on but don't fit at this size */
    val hidden: List<String>,
)

/**
 * Decides what a widget shows at one exact size. Blocks are taken in the user's order, so what is
 * on top stays when the widget gets small; what doesn't fit is left out, and spare room goes to
 * second rows of buttons first and to bigger buttons after that.
 */
object WidgetPlanner {
    private const val MIN_CELL = 46f

    fun plan(s: WidgetStyle, w: Float, h: Float, shortcutIds: List<String>): WidgetPlan {
        val shortcuts = (if (s.shortcutIds.isEmpty()) shortcutIds else s.shortcutIds.filter { it in shortcutIds }).map { PlanCell("sc:$it") }
        val actions = s.actions.map { PlanCell(it) }
        val on = s.blocks.filter {
            when (it) { "shortcuts" -> shortcuts.isNotEmpty(); "actions" -> actions.isNotEmpty(); "controls" -> s.controls.isNotEmpty(); else -> true }
        }
        val tiny = w < 100 && h < 125
        val pad = when { tiny -> 5f; w < 200 || h < 92 -> 8f; else -> if (s.compact) 8f else 12f }
        val iw = w - 2 * pad
        val ih = h - 2 * pad
        if (tiny || h < 92) return line(s, on, shortcuts, actions, pad, iw, ih, tiny)
        return column(s, on, shortcuts, actions, pad, iw, ih)
    }

    // ------------------------------------------------------------ one line

    private fun line(s: WidgetStyle, on: List<String>, shortcuts: List<PlanCell>, actions: List<PlanCell>,
                     pad: Float, iw: Float, ih: Float, tiny: Boolean): WidgetPlan {
        val buttons = on.flatMap { b ->
            when (b) {
                "controls" -> fitControls(s.controls, if (iw >= 380) 5 else 3)
                "shortcuts" -> shortcuts
                "actions" -> actions
                "volume" -> listOf("voldown", "volup").map { PlanCell(it) }
                else -> emptyList()
            }
        }.ifEmpty { listOf(PlanCell("play")) }
        if (tiny) {
            // room for one: the first thing that isn't text
            val one = buttons.firstOrNull { it.key == "play" && on.firstOrNull() in listOf("player", "controls") } ?: buttons.first()
            return WidgetPlan(pad, iw, false, listOf(PlanRow.Cells(ih, "one", listOf(one.copy(span = 1f)))), on.drop(1))
        }
        val player = "player" in on && iw >= 190
        val room = if (player) iw - max(120f, iw * 0.36f) else iw
        val n = max(1, (room / (MIN_CELL + 2)).toInt())
        // the play button is the one to keep when only a few fit
        val shown = if (n < 3) (buttons.filter { it.key == "play" } + buttons.filter { it.key != "play" }).take(n) else buttons.take(n)
        val rows = mutableListOf<PlanRow>()
        if (player) rows += PlanRow.Player(ih, if (ih >= 50) 44 else 36, tall = false, button = false)
        rows += PlanRow.Cells(ih, if (!player && shown.size == 1) "one" else "line", shown.map { it.copy(span = 1f) })
        val hidden = on.filter { b ->
            when (b) {
                "player" -> !player
                "shortcuts" -> shown.none { it.key.startsWith("sc:") }
                "actions" -> shown.none { it in actions }
                "volume" -> shown.none { it.key == "volup" }
                else -> shown.none { WidgetActions.media.any { m -> m.id == it.key } }
            }
        }
        return WidgetPlan(pad, iw, player || shown.size > 1, rows, hidden)
    }

    /** Which player buttons to keep when only [n] fit, in their own order. */
    private fun fitControls(chosen: List<String>, n: Int, play: Float = 1.7f): List<PlanCell> {
        val keep = listOf("play", "next", "prev", "fwd", "back").filter { it in chosen }.take(max(1, n))
        return chosen.filter { it in keep }.map { PlanCell(it, if (it == "play" && keep.size > 1) play else 1f) }
    }

    // ------------------------------------------------------------ rows

    private class Want(val block: String, val min: Float, val pref: Float, var rows: Int = 1, val maxRows: Int = 1)

    private fun column(s: WidgetStyle, on: List<String>, shortcuts: List<PlanCell>, actions: List<PlanCell>,
                       pad: Float, iw: Float, ih: Float): WidgetPlan {
        val label = if (s.labels) 14f else 0f
        val perRow = max(2, min(7, (iw / (if (s.labels) 58f else MIN_CELL + 6)).toInt()))
        fun rowsFor(n: Int) = min(4, ceil(n / perRow.toFloat()).toInt())

        val taken = mutableListOf<Want>()
        val hidden = mutableListOf<String>()
        var used = 0f
        for (b in on) {
            val want = when (b) {
                "player" -> Want(b, 48f, 66f)
                "controls" -> Want(b, 44f, 56f)
                "volume" -> Want(b, 38f, 46f)
                "shortcuts" -> Want(b, 46f + label, 62f + label, maxRows = rowsFor(shortcuts.size))
                else -> Want(b, 46f + label, 58f + label, maxRows = rowsFor(actions.size))
            }
            if (used + want.min <= ih + 2) { taken += want; used += want.min } else hidden += b
        }
        if (taken.isEmpty()) return line(s, on, shortcuts, actions, pad, iw, ih, false)

        // no room for both rows of buttons: they share one, so nothing you put on the widget disappears
        val kinds = listOf("shortcuts", "actions")
        val alone = taken.firstOrNull { it.block in kinds }
        val left = kinds.firstOrNull { it in hidden && it != alone?.block }
        var shared: List<PlanCell>? = null
        if (alone != null && left != null) {
            val own = if (alone.block == "shortcuts") shortcuts else actions
            val guest = if (left == "shortcuts") shortcuts else actions
            val k = min(guest.size, max(1, if (left == "actions") perRow / 2 else perRow - own.size))
            shared = own.take(perRow - k) + guest.take(k)
            hidden -= left
        }

        // second and third rows of buttons, while everything still has a comfortable height
        var changed = true
        while (changed) {
            changed = false
            for (t in taken) {
                val total = taken.sumOf { (it.pref * it.rows).toDouble() }.toFloat()
                if (shared == null && t.rows < t.maxRows && total + t.pref * 0.92f <= ih) { t.rows++; changed = true }
            }
        }

        // heights: between min and pref when tight, spare room shared by what can use it
        val minSum = taken.sumOf { (it.min * it.rows).toDouble() }.toFloat()
        val prefSum = taken.sumOf { (it.pref * it.rows).toDouble() }.toFloat()
        val tight = ((ih - minSum) / max(1f, prefSum - minSum)).coerceIn(0f, 1f)
        val spare = max(0f, ih - prefSum)
        val narrow = iw < 190
        fun grow(t: Want) = when (t.block) { "player" -> if (narrow) 3f else 1.3f; "volume" -> 0.35f; else -> 1f } * t.rows
        val growSum = taken.sumOf { grow(it).toDouble() }.toFloat()

        val rows = mutableListOf<PlanRow>()
        for (t in taken) {
            val height = (t.min + (t.pref - t.min) * tight) + spare * grow(t) / growSum / t.rows
            when (t.block) {
                "player" -> {
                    val tall = narrow && height >= 92
                    val art = listOf(96, 72, 56, 44, 36).first { it <= height - 6 || it == 36 }
                        .let { if (narrow) min(it, 44) else it }
                    val hasControls = taken.any { it.block == "controls" && "play" in s.controls }
                    rows += PlanRow.Player(height, art, tall, !hasControls && !tall && iw >= 170)
                }
                "controls" -> rows += PlanRow.Cells(height, t.block, fitControls(s.controls, (iw / MIN_CELL - 0.2f).toInt(), if (narrow) 1.3f else 1.7f))
                "volume" -> rows += PlanRow.Volume(height, if (iw >= 230) 10 else 5)
                else -> {
                    val items = shared?.takeIf { t === alone } ?: (if (t.block == "shortcuts") shortcuts else actions).take(perRow * t.rows)
                    // even rows: 7 in two rows is 4 + 3, not 6 + 1
                    val size = ceil(items.size / t.rows.toFloat()).toInt()
                    items.chunked(max(1, size)).forEach { rows += PlanRow.Cells(height, t.block, it) }
                }
            }
        }
        return WidgetPlan(pad, iw, false, rows, hidden)
    }
}

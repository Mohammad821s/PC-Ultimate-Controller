package com.mohammad.pcultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whatever the size and the choices, a widget fills its height, overflows nothing and shows something. */
class WidgetPlanTest {
    private val ids = (1..9).map { "s$it" }

    @Test fun everySizeIsFilledExactly() {
        for (t in WidgetTemplates.map { it.apply(WidgetStyle()) } + WidgetStyle())
            for (labels in listOf(false, true)) for (n in listOf(0, 1, 5, 9))
                for (w in 60..420 step 17) for (h in 40..640 step 13) {
                    val s = t.copy(labels = labels)
                    val p = WidgetPlanner.plan(s, w.toFloat(), h.toFloat(), ids.take(n))
                    val at = "$w x $h n=$n $s -> $p"
                    val inner = h - 2 * p.pad
                    if (p.bar) p.rows.forEach { assertEquals(at, inner, it.height, 0.5f) }
                    else if (p.rows.isNotEmpty()) assertEquals(at, inner, p.rows.sumOf { it.height.toDouble() }.toFloat(), 2.6f)
                    if (n > 0 || s.blocks != listOf("shortcuts")) assertTrue(at, p.rows.isNotEmpty())
                    p.rows.filterIsInstance<PlanRow.Cells>().forEach { r ->
                        assertTrue(at, r.cells.isNotEmpty())
                        if (w >= 100 && !p.bar) assertTrue("narrow $at", p.innerW / r.cells.sumOf { it.span.toDouble() } >= 40)
                    }
                }
    }

    @Test fun topPartsStayWhenItShrinks() {
        val s = WidgetStyle(blocks = listOf("shortcuts", "player", "volume"))
        val small = WidgetPlanner.plan(s, 340f, 125f, ids)
        assertTrue("shortcuts" !in small.hidden && "volume" in small.hidden)
        assertTrue(WidgetPlanner.plan(s, 340f, 300f, ids).hidden.isEmpty())
    }

    @Test fun buttonsShareARowWhenThereIsNoRoomForTwo() {
        val p = WidgetPlanner.plan(WidgetStyle(actions = listOf("touchpad", "power")), 345f, 185f, ids)
        val keys = p.rows.filterIsInstance<PlanRow.Cells>().flatMap { r -> r.cells.map { it.key } }
        assertTrue("$keys", "touchpad" in keys && "power" in keys && "sc:s1" in keys)
    }
}

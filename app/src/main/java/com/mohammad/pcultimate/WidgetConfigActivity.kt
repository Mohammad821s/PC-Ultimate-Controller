package com.mohammad.pcultimate

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Opens from Settings > Widgets or a widget's own Customize button.
 * Every change shows on the live preview, which is built by the same code as the real widget.
 */
class WidgetConfigActivity : ComponentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // leaving with back keeps the widget with its current (or default) look
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        AppSettings.load(this)
        PcClient.init(this)
        enableEdgeToEdge()

        val m = AppWidgetManager.getInstance(this)
        val o = m.getAppWidgetOptions(widgetId)
        val provider = m.getAppWidgetInfo(widgetId)?.provider?.className ?: ""
        val known = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) > 0
        val size = if (known) Widgets.sizesOf(o).first() else Widgets.defaultSize(provider)
        val others = Widgets.allIds(this) - widgetId

        setContent {
            AppTheme {
                ConfigScreen(WidgetStyle.load(this, widgetId), size.width, size.height, others.size,
                    onSave = { s, everywhere ->
                        WidgetStyle.save(this, widgetId, s)
                        if (everywhere) others.forEach { WidgetStyle.save(this, it, WidgetStyle.load(this, it).withLookOf(s)) }
                        Widgets.updateAll(this)
                        finish()
                    },
                    onCancel = { finish() })
            }
        }
    }
}

private data class PreviewSize(val name: String, val w: Float, val h: Float)

private val blockNames = mapOf("player" to "Now playing", "controls" to "Player buttons", "volume" to "Volume",
    "shortcuts" to "Shortcuts", "actions" to "Quick buttons")

@Composable
internal fun ConfigScreen(initial: WidgetStyle, wDp: Float, hDp: Float, others: Int,
                          onSave: (WidgetStyle, Boolean) -> Unit, onCancel: () -> Unit, startTab: Int = 0) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(initial) }
    // every part in one list, the ones that are off keep their place at the end
    var order by remember { mutableStateOf(initial.blocks + (WidgetStyle.ALL_BLOCKS - initial.blocks.toSet())) }
    var tab by remember { mutableIntStateOf(startTab) }
    var everywhere by remember { mutableStateOf(false) }
    val sizes = remember {
        listOf(PreviewSize("Yours", wDp, hDp), PreviewSize("1 × 1", 80f, 90f), PreviewSize("2 × 2", 165f, 185f),
            PreviewSize("4 × 1", 345f, 80f), PreviewSize("4 × 2", 345f, 185f), PreviewSize("4 × 4", 345f, 390f))
    }
    var size by remember { mutableStateOf(sizes[0]) }
    val state = remember(PcState.shortcuts, PcState.media) { Widgets.sample(ctx) }
    val plan = Widgets.plan(s, size.w, size.h, state.shortcuts)

    fun put(n: WidgetStyle) { s = n }

    Scaffold(
        containerColor = cs.background,
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(cs.surface).navigationBarsPadding().padding(16.dp, 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (others > 0 && tab == 1) Toggle("Use this look on my other widgets", null, everywhere) { everywhere = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Cancel") }
                    Button(onClick = { onSave(s, everywhere) }, modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(16.dp)) { Text("Save") }
                }
            }
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Preview(s, size, state)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sizes.forEach { z -> FilterChip(selected = size == z, onClick = { size = z }, label = { Text(z.name) }) }
            }
            TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, modifier = Modifier.padding(top = 4.dp)) {
                listOf("Content", "Look").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, style = MaterialTheme.typography.labelLarge) })
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (tab == 0) {
                    Group("Start from") {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WidgetTemplates.forEach { t ->
                                AssistChip(onClick = {
                                    put(t.apply(s)); order = s.blocks + (WidgetStyle.ALL_BLOCKS - s.blocks.toSet())
                                }, label = { Text(t.name) }, leadingIcon = { Icon(painterResource(t.icon), null, Modifier.size(18.dp)) })
                            }
                        }
                    }
                    Group("Parts") {
                        Text("What is on top stays when the widget gets smaller.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        order.forEachIndexed { i, b ->
                            key(b) {
                                fun move(by: Int) {
                                    order = order.toMutableList().also { val x = it.removeAt(i); it.add(i + by, x) }
                                    put(s.copy(blocks = order.filter { it in s.blocks }))
                                }
                                Part(blockNames[b] ?: b, on = b in s.blocks, hidden = b in plan.hidden,
                                    onUp = if (i > 0) ({ move(-1) }) else null,
                                    onDown = if (i < order.size - 1) ({ move(1) }) else null,
                                    onToggle = { on ->
                                        val n = if (on) s.blocks + b else s.blocks - b
                                        // a widget with nothing on it would be a blank box
                                        if (n.isNotEmpty()) put(s.copy(blocks = order.filter { it in n }))
                                    }) {
                                    when (b) {
                                        "controls" -> PickOrdered(WidgetActions.media, s.controls, fixedOrder = true) { put(s.copy(controls = it)) }
                                        "actions" -> {
                                            PickOrdered(WidgetActions.quick, s.actions) { put(s.copy(actions = it)) }
                                            if ("power" in s.actions || "restart" in s.actions)
                                                Toggle("Ask for a second tap", "Before shutting down or restarting", s.confirm) { put(s.copy(confirm = it)) }
                                        }
                                        "shortcuts" -> ShortcutPicker(s) { put(it) }
                                    }
                                }
                            }
                        }
                    }
                } else LookTab(s) { put(it) }
            }
        }
    }
}

/** The widget as it will be, on a wallpaper-like backdrop so glass and opacity read right. */
@Composable
private fun Preview(s: WidgetStyle, size: PreviewSize, state: WidgetPcState) {
    val ctx = LocalContext.current
    BoxWithConstraints(
        Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp).height(236.dp).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF3A4A6B), Color(0xFF8A5A7A), Color(0xFFC08A5A)))),
        contentAlignment = Alignment.Center
    ) {
        // the big sizes are shown smaller so the options stay on screen
        val k = minOf(1f, (maxWidth.value - 24f) / size.w, (maxHeight.value - 24f) / size.h)
        val key = Triple(s, size, state)
        AndroidView(
            factory = { FrameLayout(it) },
            update = { frame ->
                frame.removeAllViews()
                val v = Widgets.preview(ctx, key.first, key.second.w, key.second.h, key.third).apply(ctx, frame)
                val d = ctx.resources.displayMetrics.density
                frame.addView(v, FrameLayout.LayoutParams((key.second.w * d).toInt(), (key.second.h * d).toInt()))
            },
            modifier = Modifier.requiredSize(size.w.dp, size.h.dp).graphicsLayer { scaleX = k; scaleY = k }
        )
    }
}

@Composable
private fun Part(name: String, on: Boolean, hidden: Boolean, onUp: (() -> Unit)?, onDown: (() -> Unit)?,
                 onToggle: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cs.surface).padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Arrow(R.drawable.ic_chevron_up, "Move $name up", onUp)
            Arrow(R.drawable.ic_chevron_down, "Move $name down", onDown)
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, color = if (on) cs.onSurface else cs.onSurfaceVariant)
                if (on && hidden) Text("Doesn't fit at this size", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Switch(checked = on, onCheckedChange = onToggle)
        }
        if (on) Column(Modifier.padding(start = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun Arrow(icon: Int, label: String, onClick: (() -> Unit)?) {
    IconButton(onClick = { onClick?.invoke() }, enabled = onClick != null, modifier = Modifier.size(40.dp)) {
        Icon(painterResource(icon), label, Modifier.size(20.dp))
    }
}

/** Chips to turn on and off. The number is the place on the widget: the order they were tapped in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickOrdered(all: List<WidgetAction>, chosen: List<String>, fixedOrder: Boolean = false, onChange: (List<String>) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { a ->
            val i = chosen.indexOf(a.id)
            FilterChip(selected = i >= 0,
                onClick = {
                    val n = if (i >= 0) chosen - a.id else chosen + a.id
                    if (n.isNotEmpty()) onChange(if (fixedOrder) all.map { it.id }.filter { it in n } else n)
                },
                label = { Text(if (i >= 0 && !fixedOrder) "${i + 1}. ${a.label}" else a.label) },
                leadingIcon = { Icon(painterResource(a.icon), null, Modifier.size(18.dp)) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutPicker(s: WidgetStyle, onChange: (WidgetStyle) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val all = PcState.shortcuts
    if (all.isEmpty()) {
        Text("Connect to your PC once to pick shortcuts. Until then the widget shows all of them.",
            style = MaterialTheme.typography.bodySmall, color = muted)
        return
    }
    Text(if (s.shortcutIds.isEmpty()) "All of them, in your app order. Tap to choose your own." else "In the order you tap them.",
        style = MaterialTheme.typography.bodySmall, color = muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { sc ->
            val i = s.shortcutIds.indexOf(sc.id)
            FilterChip(selected = i >= 0,
                onClick = { onChange(s.copy(shortcutIds = if (i >= 0) s.shortcutIds - sc.id else s.shortcutIds + sc.id)) },
                label = { Text(if (i >= 0) "${i + 1}. ${sc.name}" else sc.name) })
        }
        if (s.shortcutIds.isNotEmpty()) TextButton(onClick = { onChange(s.copy(shortcutIds = emptyList())) }) { Text("Show all") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (k, label) -> FilterChip(selected = value == k, onClick = { onPick(k) }, label = { Text(label) }) }
    }
}

@Composable
private fun LookTab(s: WidgetStyle, onChange: (WidgetStyle) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val wall = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Group("Background") {
        Choice(listOfNotNull("app" to "Match app", if (wall) "wallpaper" to "Wallpaper colors" else null, "dark" to "Dark", "black" to "Black",
            "light" to "Light", "glass" to "Glass", "art" to "Cover art", "gradient" to "Gradient"), s.theme) { onChange(s.copy(theme = it)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Opacity", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(72.dp))
            Slider(value = s.opacity.toFloat(), valueRange = 0f..100f, onValueChange = { onChange(s.copy(opacity = it.toInt())) },
                modifier = Modifier.weight(1f))
            Text("${s.opacity}%", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                modifier = Modifier.width(48.dp).padding(start = 10.dp))
        }
    }
    Group("Buttons") {
        Choice(listOf("fill" to "Filled", "tint" to "Tinted", "outline" to "Outline", "plain" to "No tile"), s.buttons) { onChange(s.copy(buttons = it)) }
        Choice(listOf("round" to "Round", "soft" to "Soft corners", "square" to "Square"), s.shape) { onChange(s.copy(shape = it)) }
        Toggle("Names under buttons", "Shortcuts and quick buttons", s.labels) { onChange(s.copy(labels = it)) }
        Toggle("Narrow edges", "More room for the buttons", s.compact) { onChange(s.copy(compact = it)) }
    }
    Group("Accent color") {
        Choice(listOfNotNull("app" to "Match app", if (wall) "wallpaper" to "Wallpaper" else null), s.accent) { onChange(s.copy(accent = it)) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentPresets.forEach { (c, _) ->
                val hex = String.format("#%06X", c and 0xFFFFFF)
                Swatch(Color(c), s.accent.equals(hex, true)) { onChange(s.copy(accent = hex)) }
            }
        }
        var hue by remember { mutableFloatStateOf(200f) }
        Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))
            .background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.75f, 0.85f) })))
        Slider(value = hue, valueRange = 0f..359f, onValueChange = {
            hue = it
            onChange(s.copy(accent = String.format("#%06X", Color.hsv(it, 0.72f, 0.85f).toArgb() and 0xFFFFFF)))
        })
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun Toggle(title: String, sub: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun Swatch(c: Color, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape)
            .border(if (on) 2.dp else 0.dp, if (on) c else Color.Transparent, CircleShape)
            .padding(if (on) 4.dp else 0.dp).clip(CircleShape).background(c)
            .combinedClickableCompat(onClick)
    )
}

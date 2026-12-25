package com.mohammad.pcultimate

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

private const val REPO = "Mohammad821s/PC-Ultimate-Controller"

@Composable
fun SettingsScreen(onBack: () -> Unit, onVoice: () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun persist() = AppSettings.save(ctx)
    var ownerOn by remember { mutableStateOf(PcWaker.owner(ctx)) }

    Column(
        Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding().imePadding()
            .padding(horizontal = 18.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back", onClick = onBack)
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        val looks: @Composable ColumnScope.() -> Unit = {
            ConnectionSection()

            BluetoothSection()

            Section("Theme") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "System", "light" to "Light", "dark" to "Dark", "black" to "Black").forEach { (key, label) ->
                        val on = AppSettings.themeMode == key
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(if (on) cs.primary.copy(alpha = 0.10f) else Color.Transparent)
                                .border(if (on) 2.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, RoundedCornerShape(14.dp))
                                .combinedClickableCompat { AppSettings.themeMode = key; persist() }
                                .padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val swatch = Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                            when (key) {
                                "system" -> Box(swatch.background(Brush.horizontalGradient(0.5f to Color(0xFFEEF1F5), 0.5f to Color(0xFF1A1F28))))
                                "light" -> Box(swatch.background(Color(0xFFEEF1F5)).border(1.dp, Color(0xFFD9DEE6), RoundedCornerShape(12.dp)))
                                "dark" -> Box(swatch.background(Color(0xFF171B22)))
                                else -> Box(swatch.background(Color(0xFF000000)).border(1.dp, Color(0xFF2A3242), RoundedCornerShape(12.dp)))
                            }
                            Text(label, style = if (on) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            Section("Accent color") {
                val canDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ToggleRow("Match my wallpaper",
                    if (canDynamic) "Material You colors from your wallpaper" else "Needs Android 12 or newer",
                    AppSettings.dynamicColor && canDynamic, canDynamic) { AppSettings.dynamicColor = it; persist() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AccentPresets.forEach { (c, label) ->
                        val on = !AppSettings.dynamicColor && AppSettings.accent == c
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .border(if (on) 2.dp else 0.dp, if (on) Color(c) else Color.Transparent, CircleShape)
                                .padding(if (on) 4.dp else 0.dp).clip(CircleShape).background(Color(c))
                                .combinedClickableCompat { AppSettings.accent = c; AppSettings.dynamicColor = false; persist() }
                                .semantics { contentDescription = label }
                        )
                    }
                }
                CustomColor { AppSettings.accent = it; AppSettings.dynamicColor = false; persist() }
            }

            WidgetsSection()
        }
        val works: @Composable ColumnScope.() -> Unit = {
            Section("Voice commands") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Language, spoken answers, your own phrases and the AI on your PC.", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    TextButton(onClick = onVoice) { Text("Open") }
                }
            }

            Section("Camera when you leave the app") {
                var leave by remember { mutableStateOf(CamPrefs.leave(ctx)) }
                Choices(listOf("ask" to "Ask", "off" to "Turn off", "keep" to "Keep on"), leave) { leave = it; CamPrefs.saveLeave(ctx, it) }
                Text(when (leave) { "off" -> "The PC camera turns off as soon as you leave."; "keep" -> "The PC camera stays on until you turn it off."
                    else -> "A notification asks, and the camera turns off after 30 seconds unless you choose Keep on." },
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }

            Section("Hand and face gestures") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Make your own with a virtual hand and face, and choose what each one does.", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    TextButton(onClick = { ctx.startActivity(Intent(ctx, StudioActivity::class.java)) }) { Text("Open") }
                }
            }

            TouchpadLookSection()

            Section("Touchpad") {
                Row(Modifier.fillMaxWidth()) {
                    Text("Pointer speed", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(String.format("%.1fx", AppSettings.sensitivity), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Slider(
                    value = AppSettings.sensitivity, valueRange = 0.5f..5.5f,
                    onValueChange = { AppSettings.sensitivity = it },
                    onValueChangeFinished = { persist(); Prefs.saveSens(ctx, AppSettings.sensitivity) }
                )
                ToggleRow("Natural scrolling", "Content follows your fingers", AppSettings.naturalScroll) { AppSettings.naturalScroll = it; persist() }
                ToggleRow("Haptic feedback", "A light tap when you click", AppSettings.haptics) { AppSettings.haptics = it; persist() }
            }

            if (ownerOn) WakerSection()

            Section("About") {
                val pkg = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    var taps by remember { mutableStateOf(0) }
                    Column(Modifier.weight(1f).combinedClickableCompat {
                        taps++
                        if (taps >= 7 && !PcWaker.owner(ctx)) {
                            PcWaker.setOwner(ctx, true); ownerOn = true
                            android.widget.Toast.makeText(ctx, "Owner tools on", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("App version ${pkg.versionName}", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (PcState.pcVersion.isNotBlank()) "PC app build ${PcState.pcVersion}" else "PC app version shows once connected",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { Updater.check(ctx, force = true) },
                        enabled = Updater.progress == null,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary.copy(alpha = 0.12f), contentColor = cs.primary)
                    ) { Text("Check for updates") }
                }
                UpdatePanel()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Game streaming is built on Moonlight, free software under the GNU GPL v3. So is this app.",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO"))) }) { Text("Source code") }
                }
            }
        }
        if (wide()) Row(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), content = looks)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), content = works)
        } else Column(
            Modifier.weight(1f).page().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) { looks(); works() }
    }
}

/** Status, progress and the Update button. Shared by Settings and the update dialog. */
@Composable
fun UpdatePanel() {
    // the dialog lays its text slot out as a box, so stack the parts explicitly
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val cs = MaterialTheme.colorScheme
        val ctx = LocalContext.current
        val r = Updater.available
        val pr = Updater.progress
        if (r != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Build ${r.build} is ready", style = MaterialTheme.typography.bodyMedium)
                    Text(String.format("%.1f MB", r.size / 1_000_000.0), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Button(onClick = { Updater.install(ctx) }, enabled = pr == null, shape = RoundedCornerShape(12.dp)) {
                    Text("Download")
                }
            }
        }
        if (pr != null) {
            androidx.compose.material3.LinearProgressIndicator(progress = { pr }, modifier = Modifier.fillMaxWidth())
        }
        if (Updater.status.isNotEmpty()) {
            Text(Updater.status, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun CustomColor(onPick: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    var hue by remember { mutableStateOf(220f) }
    var hex by remember { mutableStateOf(String.format("#%06X", AppSettings.accent and 0xFFFFFF)) }
    Row(
        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh)
            .combinedClickableCompat { open = !open }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Custom color", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(String.format("#%06X", AppSettings.accent and 0xFFFFFF), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.size(8.dp))
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(Color(AppSettings.accent)))
    }
    if (open) {
        val hues = (0..6).map { Color.hsv(it * 60f % 360f, 0.75f, 0.85f) }
        Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(Brush.horizontalGradient(hues)))
        Slider(value = hue, valueRange = 0f..359f, onValueChange = {
            hue = it
            val c = Color.hsv(it, 0.72f, 0.82f).toArgb()
            hex = String.format("#%06X", c and 0xFFFFFF)
            onPick(c)
        })
        OutlinedTextField(
            value = hex, onValueChange = {
                hex = it
                val clean = it.trim().removePrefix("#")
                if (clean.length == 6) clean.toLongOrNull(16)?.let { v -> onPick((0xFF000000 or v).toInt()) }
            },
            label = { Text("Hex color") }, singleLine = true, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ConnectionSection() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(Prefs.host(ctx)) }
    var port by remember { mutableStateOf(Prefs.port(ctx).toString()) }
    var note by remember { mutableStateOf("") }
    Section("Connection") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (PcState.connected) Color(0xFF3FCF8E) else Color(0xFFE5534B)))
            Text(if (PcState.connected) "Connected to ${PcState.pcName}" else PcState.status, style = MaterialTheme.typography.bodyMedium)
        }
        Button(
            onClick = {
                note = "Looking for your PC…"
                scope.launch {
                    val r = withContext(Dispatchers.IO) { PcClient.discover() }
                    if (r == null) note = "No PC found. Check the PC app is running and allowed through the firewall."
                    else if (r.second == 0) note = "Found ${r.third}, but its PC app is too old for the encrypted connection. Update it, then try again."
                    else {
                        host = r.first; port = r.second.toString()
                        Prefs.save(ctx, host, r.second)
                        PcClient.reconnect()
                        note = "Found ${r.third}. If this phone is new, compare the code with the one on your PC."
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface)
        ) { Text("Find my PC") }
        if (note.isNotEmpty() && !PcState.otherPc) Text(note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        if (PcState.otherPc) {
            Text("The PC at this address isn't the one this phone was paired with. That is normal after reinstalling the PC app or getting a new PC. " +
                "If you did neither, don't pair: something else on this network may be answering.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Button(onClick = { note = ""; PcClient.pairAgain() }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface)) { Text("Pair with this PC") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(host, { host = it }, label = { Text("PC address") }, singleLine = true,
                shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(2f))
            OutlinedTextField(port, { port = it }, label = { Text("Port") }, singleLine = true,
                shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Button(
            onClick = {
                Prefs.save(ctx, host.trim(), port.toIntOrNull() ?: Prefs.SECURE_PORT)
                PcClient.reconnect()
                note = "Connecting… If this phone is new, compare the code with the one on your PC."
            },
            modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)
        ) { Text("Connect") }
    }
}

@Composable
private fun WidgetsSection() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val m = android.appwidget.AppWidgetManager.getInstance(ctx)
    var ids by remember { mutableStateOf(Widgets.allIds(ctx)) }
    // back from the home screen or the customize screen: show what is there now
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) ids = Widgets.allIds(ctx)
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    Section("Widgets") {
        ids.forEach { id ->
            val name = Widgets.nameOf(m.getAppWidgetInfo(id)?.provider?.className ?: "")
            val size = Widgets.sizesOf(m.getAppWidgetOptions(id)).first()
            WidgetLine(name, "${size.width.toInt()} × ${size.height.toInt()}", "Customize") {
                ctx.startActivity(Intent(ctx, WidgetConfigActivity::class.java)
                    .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        if (m.isRequestPinAppWidgetSupported) {
            Text(if (ids.isEmpty()) "Add one to your home screen, then come back here to customize it." else "Add another",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Widgets.providers.forEach { cls ->
                WidgetLine(Widgets.nameOf(cls.name), null, "Add") {
                    val size = Widgets.defaultSize(cls.name)
                    val extras = android.os.Bundle().apply {
                        putParcelable(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,
                            Widgets.preview(ctx, WidgetStyle.defaultFor(cls.name), size.width, size.height))
                    }
                    m.requestPinAppWidget(android.content.ComponentName(ctx, cls), extras, null)
                }
            }
        } else if (ids.isEmpty()) {
            Text("Add a widget from your home screen, then customize it here.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun WidgetLine(name: String, sub: String?, action: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh)
            .combinedClickableCompat(onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        Text(action, style = MaterialTheme.typography.labelLarge, color = cs.primary)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TouchpadLookSection() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    TouchpadFx.load(ctx)
    var editing by remember { mutableStateOf<Pair<String, (String) -> Unit>?>(null) }
    Section("Touchpad background") {
        // live preview: touch it to see the effect and the click spark (does not move the PC pointer)
        TouchpadFxView(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(18.dp)),
            radius = 18.dp, live = false, hint = "Try it here")
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TouchpadFx.backgrounds.forEach { (k, label) ->
                androidx.compose.material3.FilterChip(selected = TouchpadFx.bg == k,
                    onClick = { TouchpadFx.bg = k; TouchpadFx.save(ctx) }, label = { Text(label) })
            }
        }
        val rows: List<Triple<String, String, (String) -> Unit>> = when (TouchpadFx.bg) {
            "liquid" -> TouchpadFx.liquid.mapIndexed { i, c ->
                Triple("Color ${i + 1}", c, { v: String -> TouchpadFx.liquid = TouchpadFx.liquid.toMutableList().also { it[i] = v }; TouchpadFx.save(ctx) })
            }
            "dots" -> listOf(
                Triple("Dots", TouchpadFx.dotsBase, { v: String -> TouchpadFx.dotsBase = v; TouchpadFx.save(ctx) }),
                Triple("Dots near your finger", TouchpadFx.dotsActive, { v: String -> TouchpadFx.dotsActive = v; TouchpadFx.save(ctx) }),
            )
            "ripple" -> listOf(Triple("Grid", TouchpadFx.ripple, { v: String -> TouchpadFx.ripple = v; TouchpadFx.save(ctx) }))
            else -> emptyList()
        }
        rows.forEach { (label, hex, set) ->
            Row(
                Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh)
                    .combinedClickableCompat { editing = hex to set }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(hex.uppercase(), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Spacer(Modifier.size(8.dp))
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(Color(android.graphics.Color.parseColor(hex))))
            }
        }
        if (rows.isNotEmpty()) androidx.compose.material3.TextButton(onClick = { TouchpadFx.resetColors(ctx) }) {
            Text("Reset colors")
        }
        Text("A tap always shows the spark. The floating touchpad uses the same look.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
    editing?.let { (start, set) -> ColorPickerDialog(start, onDismiss = { editing = null }) { set(it); editing = null } }
}

/** Hue, brightness, hex and a few presets. Returns "#RRGGBB". */
@Composable
internal fun ColorPickerDialog(start: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val hsv = remember {
        FloatArray(3).also { android.graphics.Color.colorToHSV(try { android.graphics.Color.parseColor(start) } catch (e: Exception) { -1 }, it) }
    }
    var hue by remember { mutableStateOf(hsv[0]) }
    var sat by remember { mutableStateOf(hsv[1]) }
    var value by remember { mutableStateOf(hsv[2]) }
    val current = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
    var hex by remember { mutableStateOf(start.uppercase()) }
    fun fromHsv() { hex = String.format("#%06X", android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)) and 0xFFFFFF) }
    fun fromInt(c: Int) {
        val t = FloatArray(3); android.graphics.Color.colorToHSV(c, t)
        hue = t[0]; sat = t[1]; value = t[2]; hex = String.format("#%06X", c and 0xFFFFFF)
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick a color") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(current)))
                Text("Hue", style = MaterialTheme.typography.labelMedium)
                Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))
                    .background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.8f, 0.9f) })))
                Slider(value = hue, valueRange = 0f..359f, onValueChange = { hue = it; fromHsv() })
                Text("Strength", style = MaterialTheme.typography.labelMedium)
                Slider(value = sat, valueRange = 0f..1f, onValueChange = { sat = it; fromHsv() })
                Text("Brightness", style = MaterialTheme.typography.labelMedium)
                Slider(value = value, valueRange = 0f..1f, onValueChange = { value = it; fromHsv() })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(0xFF5227FF.toInt(), 0xFFFF9FFC.toInt(), 0xFFB497CF.toInt(), 0xFFFFFFFF.toInt()) + AccentPresets.take(4).map { it.first })
                        .forEach { c ->
                            Box(Modifier.size(26.dp).clip(CircleShape).background(Color(c)).combinedClickableCompat { fromInt(c) })
                        }
                }
                OutlinedTextField(
                    value = hex, onValueChange = {
                        hex = it
                        val clean = it.trim().removePrefix("#")
                        if (clean.length == 6) clean.toLongOrNull(16)?.let { v -> fromInt((0xFF000000 or v).toInt()) }
                    },
                    label = { Text("Hex") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onPick(String.format("#%06X", current and 0xFFFFFF)) }) { Text("Done") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Owner tools: link the PC Waker (ESP32) that turns this PC on from anywhere. */
@Composable
private fun WakerSection() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Section("PC Waker") {
        Text(
            when {
                !PcWaker.linked -> "Not linked. Plug the PC Waker in at home, then tap Link while connected to your PC."
                PcWaker.online == false -> "Linked, but offline right now (unplugged or no Wi-Fi)."
                else -> "Linked. A Turn on button shows on the home screen while your PC is off."
            },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { PcWaker.link() }, enabled = PcState.connected && !PcWaker.linkBusy,
                shape = RoundedCornerShape(12.dp)) { Text(if (PcWaker.linked) "Link again" else "Link") }
            if (PcWaker.linked) androidx.compose.material3.OutlinedButton(onClick = { PcWaker.unlink() },
                enabled = PcState.connected && !PcWaker.linkBusy, shape = RoundedCornerShape(12.dp)) { Text("Remove") }
        }
        if (PcWaker.linkMessage.isNotEmpty()) Text(PcWaker.linkMessage, style = MaterialTheme.typography.bodySmall)
        androidx.compose.material3.TextButton(onClick = {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${Prefs.relay(ctx).replace("wss://", "https://").ifBlank { "https://puc-relay.erenjeager078.workers.dev" }}/flash")))
        }) { Text("Install the PC Waker firmware (open on a computer)") }
    }
}

package com.mohammad.pcultimate

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

val FINGERS = listOf("Thumb", "Index", "Middle", "Ring", "Little")

// ---------------------------------------------------------------- the list

@Composable
fun GestureList(onBack: () -> Unit, onOpen: (Gesture) -> Unit, onBuiltIn: (BuiltIn) -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val c = LocalContext.current
    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding().page().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back", onClick = onBack)
            Text("Gestures", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                New("New hand gesture", Scene(hand = HandShape.of("01001"), lit = listOf(0f, 1f, 0f, 0f, 1f), yaw = -22f, pitch = 6f), Modifier.weight(1f)) {
                    onOpen(Gesture("", "", HandPose(HandShape.OPEN)))
                }
                New("New face gesture", Scene(face = mapOf("eyeL" to 1f, "smileL" to 0.6f), lit = Thumbs.lights(mapOf("eyeL" to 1f)), yaw = 16f, pitch = 3f), Modifier.weight(1f)) {
                    onOpen(Gesture("", ""))
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Yours", style = MaterialTheme.typography.titleSmall)
                if (GestureStore.list.isEmpty()) Text(
                    "Nothing here yet. Make a gesture with your hand or face, and choose what it does on your PC.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                else Group {
                    GestureStore.list.forEach { g ->
                        Line(Thumbs.of(g), if (g.hand != null) R.drawable.ic_hand else R.drawable.ic_face, g.name, g.command?.label.orEmpty().takeIf { it != g.name } ?: if (g.hand != null) "Hand" else "Face", g.on,
                            { GestureStore.put(c, g.copy(on = it)) }) { onOpen(g) }
                    }
                }
                if (GestureStore.list.isNotEmpty()) Text("They work while Hands or Face is on in the camera.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Built in", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (GestureStore.off.isNotEmpty()) Text("Turn all on", Modifier.clip(CircleShape).combinedClickableCompat { GestureStore.builtInBack(c) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge, color = cs.primary)
                }
                Group {
                    BuiltIn.all.forEach { b -> Line(StageLook.scene(Thumbs.hand(b.hand)), R.drawable.ic_hand, b.name, builtInLine(b), b.id !in GestureStore.off, { GestureStore.switch(c, b.id, it) }) { onBuiltIn(b) } }
                }
            }
        }
    }
}

@Composable
private fun New(label: String, scene: Scene, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(StageLook.back).combinedClickableCompat(onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Thumb(StageLook.scene(scene), if (scene.hand != null) R.drawable.ic_hand else R.drawable.ic_face, Modifier.padding(top = 10.dp).size(132.dp))
        Row(Modifier.padding(bottom = 14.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(16.dp), tint = Color.White)
            Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
        }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(22.dp)) { Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), content = content) }

@Composable
private fun Line(scene: Scene, icon: Int, name: String, sub: String, on: Boolean, onSwitch: (Boolean) -> Unit, onOpen: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onOpen != null) Modifier.combinedClickableCompat(onOpen) else Modifier).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(StageLook.back)) { Thumb(scene, icon, Modifier.fillMaxSize()) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onSwitch, Modifier.semantics { contentDescription = name })
    }
}

// ---------------------------------------------------------------- the editor

/** What is being edited. Changes of one kind only, so the screen redraws little. */
class Draft(private val from: Gesture) {
    val isHand = from.hand != null
    val isNew = from.id.isEmpty()
    var name by mutableStateOf(from.name)
    var hand by mutableStateOf(from.hand ?: HandPose(HandShape.OPEN))
    var face by mutableStateOf(from.face)
    var command by mutableStateOf(from.command)
    var hold by mutableStateOf(from.hold)
    var strict by mutableStateOf(from.strict)
    var repeat by mutableStateOf(from.repeat)
    /** something was shaped or copied */
    val shaped get() = if (isHand) !isNew || hand != from.hand || from.command != null else face.isNotEmpty()

    fun gesture() = Gesture(from.id, name.trim().ifEmpty { command?.label.orEmpty() }, hand.takeIf { isHand }, if (isHand) emptyMap() else face, command, hold, strict, repeat, from.on)
    val changed get() = gesture() != from && (shaped || command != null)

    /** Another gesture that would answer to the same pose. */
    fun twin(rig: HandRig?): String? {
        val g = gesture()
        if (isHand) {
            if (rig == null || !shaped) return null
            val mine = HandRig.read(rig.pose(hand.shape).landmarks)
            fun same(o: HandPose) = Match.hand(o, HandRig.read(rig.pose(o.shape).landmarks), mine, Strict.NORMAL).take(5).max() < 1f &&
                (o.direction == null || hand.direction == null || HandRig.between(o.direction, hand.direction!!) < 60f) && (o.facing == 0 || hand.facing == 0 || o.facing == hand.facing)
            GestureStore.list.firstOrNull { it.id != from.id && it.on && it.hand != null && same(it.hand) }?.let { return "Looks like “${it.name}”. Change one of them so they can be told apart." }
            return BuiltIn.all.firstOrNull { it.id !in GestureStore.off && same(it.hand.copy(direction = null)) }?.let { "Same as the built-in “${it.name}”. Yours comes first while it is on." }
        }
        GestureStore.list.firstOrNull { it.id != from.id && it.on && it.face.isNotEmpty() && it.face.keys == g.face.keys }?.let { return "Same movements as “${it.name}”. Add or remove one so they can be told apart." }
        if (face.isNotEmpty() && face.keys.all { FaceControl.of(it)?.part == FacePart.MOUTH } && hold < 700) return "Talking can set this off. A longer hold helps."
        if (face.containsKey("eyeL") && face.containsKey("eyeR")) return "Every blink closes both eyes, so this needs 0.8 s."
        return null
    }
}

private enum class Live { OFF, COPY, TRY }

@Composable
fun GestureEditor(from: Gesture, camera: (() -> Unit) -> Unit, visible: Boolean = true, /** the built-in gesture this one takes over from */ instead: BuiltIn? = null, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val c = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val d = remember { Draft(from) }
    val models by produceState(Models.ready) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Models.get(c) } }
    var tab by remember { mutableStateOf("shape") }
    var finger by remember { mutableStateOf(1) }
    var part by remember { mutableStateOf(d.face.keys.firstOrNull()?.let { FaceControl.of(it)?.part } ?: FacePart.EYES) }
    var control by remember { mutableStateOf<String?>(null) }
    var yaw by remember { mutableFloatStateOf(if (d.isHand) -16f else 0f) }
    var pitch by remember { mutableFloatStateOf(if (d.isHand) 6f else 2f) }
    var live by remember { mutableStateOf(Live.OFF) }
    var seen by remember { mutableStateOf<LiveView?>(null) }
    var asking by remember { mutableStateOf("") }

    fun leave() { if (d.changed) asking = "leave" else onDone() }
    BackHandler { if (live != Live.OFF) live = Live.OFF else leave() }

    // the camera is only used while this is on the screen
    LaunchedEffect(visible) { if (!visible) live = Live.OFF }
    // ---- the camera, while copying or trying
    if (live != Live.OFF) {
        val mode = live
        DisposableEffect(mode) {
            seen = LiveView(if (d.isHand) "Show your hand to the front camera" else "Look at the front camera")
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            val eyes = LiveEyes(c, d.isHand, if (mode == Live.TRY) d.gesture().copy(id = "try", on = true, command = d.command ?: Command.media[0]) else null)
            var open = true
            lateinit var cam: StudyCamera
            cam = StudyCamera(c, !d.isHand, { s ->
                val v = eyes.next(s, cam.front)
                main.post {
                    if (!open) return@post
                    seen = v
                    if (v.fired) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (v.hand != null) {
                        // direction and side are taken over but only count when chosen
                        d.hand = v.hand.copy(counts = List(5) { true }, direction = if (d.hand.direction != null) v.hand.direction else null, facing = if (d.hand.facing != 0) v.hand.facing else 0)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress); live = Live.OFF; tab = "shape"
                    }
                    if (v.face != null) {
                        d.face = v.face; part = FaceControl.of(v.face.maxBy { it.value }.key)!!.part; control = null
                        if (v.face.keys.all { FaceControl.of(it)?.part == FacePart.MOUTH }) d.hold = maxOf(d.hold, 700)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress); live = Live.OFF; tab = "shape"
                    }
                }
            }, { why -> if (open) { live = Live.OFF; android.widget.Toast.makeText(c, why, android.widget.Toast.LENGTH_LONG).show() } })
            cam.open()
            onDispose { open = false; cam.close(); seen = null }
        }
    }

    // presets glide to their place, so it shows what changed; a dragged finger follows at once
    var glide by remember { mutableStateOf(false) }
    val shape = gliding(d.hand.shape.v, glide)
    val v = seen
    val rig = models?.rig
    val scene = StageLook.scene(when {
        d.isHand && v != null -> Scene(hand = v.shape ?: HandShape.OPEN, lit = v.lit, mirror = v.mirror, turn = v.turn, yaw = 0f, pitch = 0f)
        d.isHand -> Scene(hand = HandShape(shape), lit = List(5) { if (tab == "shape" && it == finger && d.hand.counts[it]) 1f else 0f },
            yaw = yaw, pitch = pitch, turn = Turn.around(V3(0f, 0f, 1f), -(d.hand.direction ?: 0f)) * Turn.around(V3(0f, 1f, 0f), if (d.hand.facing < 0) 180f else 0f))
        v != null -> Scene(face = v.moving, lit = v.lit)
        else -> Scene(face = d.face, lit = Thumbs.lights(d.face, control.takeIf { it in d.face }), yaw = yaw, pitch = pitch)
    }.copy(raise = 0.09f))

    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back") { leave() }
            Text(if (instead != null) "Your own “${instead.name}”" else if (d.isNew) (if (d.isHand) "New hand gesture" else "New face gesture") else from.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!d.isNew) TextButton({ asking = "delete" }) { Text("Delete", color = Color(0xFFE5534B)) }
        }

        val stage: @Composable (Modifier) -> Unit = { room ->
        // ---- the stage
        Box(room.clip(RoundedCornerShape(24.dp)).background(StageLook.back)) {
            val holds = if (live != Live.OFF || tab != "shape") emptyList() else if (d.isHand) rig?.let { handHolds(it, HandShape(shape), d.hand.counts, finger) }.orEmpty()
                else models?.let { m -> List(8) { Hold(it, m.face.hold(it, d.face), FaceDrag.part(it) == part) } }.orEmpty()
            Stage(scene, holds, Modifier.fillMaxSize(),
                onTurn = { x, y -> if (live == Live.OFF) { yaw -= x; pitch = (pitch + y).coerceIn(-60f, 60f) } },
                onGrab = { h ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (d.isHand) { finger = h / 10; if (!d.hand.counts[finger]) d.hand = d.hand.copy(counts = d.hand.counts.mapIndexed { i, x -> x || i == finger }) } else { part = FaceDrag.part(h); FaceDrag.begin(h, d.face) }
                },
                onPull = { h, to, eye ->
                    glide = false
                    if (d.isHand) rig?.let { d.hand = d.hand.copy(shape = pullHand(it, d.hand.shape, h, to, eye)) }
                    else models?.let { m -> val (f, id) = FaceDrag.pull(m.face, h, d.face, to, eye); d.face = f; control = id }
                })
            if (v != null) LiveStatus(v, live == Live.TRY, d.command?.label.orEmpty(), Modifier.align(Alignment.TopCenter).padding(12.dp))
            else if (!d.shaped) Text("Copy it with the camera, or drag the dots", Modifier.align(Alignment.TopCenter).padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = StageLook.soft)
            Row(Modifier.align(Alignment.BottomCenter).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (live != Live.OFF) StageButton(R.drawable.ic_close, if (live == Live.COPY) "Cancel" else "Done", false) { live = Live.OFF }
                else {
                    StageButton(R.drawable.ic_camera, "Copy me", true) { camera { live = Live.COPY } }
                    if (d.shaped) StageButton(R.drawable.ic_play, "Try it", false) { camera { live = Live.TRY } }
                    val front = d.isHand && yaw == -16f && pitch == 6f || !d.isHand && yaw == 0f && pitch == 2f
                    if (!front) Box(Modifier.size(48.dp).clip(CircleShape).background(StageLook.chip).combinedClickableCompat { yaw = if (d.isHand) -16f else 0f; pitch = if (d.isHand) 6f else 2f }
                        .semantics { contentDescription = "Turn back to the front" }, contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(18.dp), tint = Color.White) }
                }
            }
        }
        }
        val sheet: @Composable ColumnScope.(Modifier) -> Unit = { options ->
        // ---- what is set below it
        Segmented(listOf("shape" to "Shape", "does" to "What it does", "feel" to "Feel"), tab) { live = Live.OFF; tab = it }
        Column(options.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (tab) {
                "shape" -> {
                    val note = remember(d.hand, d.face, d.hold, d.strict, rig) { d.twin(rig) }
                    if (note != null) Note(note)
                    if (d.isHand) HandPanel(d, rig, finger, { finger = it }) { glide = it }
                    else FacePanel(d, part, { part = it; control = null }) { control = it }
                }
                "does" -> DoesPanel(d.command) { d.command = it }
                else -> FeelPanel(d)
            }
        }
        val ready = d.shaped && d.command != null
        Button(
            onClick = {
                if (ready) { GestureStore.put(c, d.gesture().let { if (it.id.isEmpty()) it.copy(id = GestureStore.newId()) else it }); if (instead != null) GestureStore.switch(c, instead.id, false); onDone() }
                else tab = "does"
            },
            enabled = d.shaped, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp)
        ) { Text(if (!d.shaped) "Make the gesture first" else if (d.command == null) "Choose what it does" else "Save gesture") }
        }
        if (wide()) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            stage(Modifier.weight(1.2f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) { sheet(Modifier.weight(1f).fillMaxWidth()) }
        } else {
            stage(Modifier.weight(1f).fillMaxWidth())
            sheet(Modifier.fillMaxWidth().height(268.dp))
        }
    }

    if (asking.isNotEmpty()) {
        val delete = asking == "delete"
        AlertDialog(onDismissRequest = { asking = "" },
            title = { Text(if (delete) "Delete “${from.name}”?" else "Leave without saving?") },
            text = { Text(if (delete) "It stops working right away." else "Your changes to this gesture will be lost.") },
            confirmButton = { TextButton({ if (delete) GestureStore.remove(c, from.id); asking = ""; onDone() }) { Text(if (delete) "Delete gesture" else "Leave", color = Color(0xFFE5534B)) } },
            dismissButton = { TextButton({ asking = "" }) { Text(if (delete) "Keep it" else "Keep editing") } })
    }
}

@Composable
private fun gliding(to: FloatArray, glide: Boolean): FloatArray {
    val at = remember { Animatable(1f) }
    val move = remember { arrayOf(to, to) } // from, to
    if (!move[1].contentEquals(to)) {
        val k = at.value
        move[0] = if (glide) FloatArray(to.size) { move[0][it] + (move[1][it] - move[0][it]) * k } else to
        move[1] = to
    }
    LaunchedEffect(to) { if (glide && !move[0].contentEquals(to)) { at.snapTo(0f); at.animateTo(1f, tween(220)) } }
    val k = if (glide) at.value else 1f
    return if (k >= 1f) to else FloatArray(to.size) { move[0][it] + (to[it] - move[0][it]) * k }
}

@Composable
private fun StageButton(icon: Int, label: String, main: Boolean, onClick: () -> Unit) {
    val bg = if (main) StageLook.glow else StageLook.chip; val fg = if (main) Color(0xFF04121C) else Color.White
    Row(Modifier.clip(CircleShape).background(bg).combinedClickableCompat(onClick).height(48.dp).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = fg)
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
    }
}

@Composable
private fun LiveStatus(v: LiveView, trying: Boolean, does: String, modifier: Modifier) {
    val glow = StageLook.glow
    var hit by remember { mutableStateOf(false) }
    LaunchedEffect(v.hits) { if (v.hits > 0) { hit = true; kotlinx.coroutines.delay(1100); hit = false } }
    Row(modifier.clip(CircleShape).background(StageLook.chip).padding(start = 12.dp, end = 16.dp).heightIn(min = 40.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Canvas(Modifier.size(18.dp)) {
            val w = 3.dp.toPx()
            drawCircle(Color.White.copy(alpha = 0.18f), size.minDimension / 2 - w / 2, style = Stroke(w))
            drawArc(glow, -90f, 360f * (if (hit) 1f else v.progress), false, Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
        }
        Text(if (trying && hit) (if (does.isEmpty()) "That’s it" else "That’s it: $does") else v.say, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Note(text: String) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 14.dp, vertical = 10.dp)
) { Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }

/** One choice among several. */
@Composable
private fun Pick(label: String, on: Boolean, modifier: Modifier = Modifier, dim: Boolean = false, edge: Int = 13, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.clip(RoundedCornerShape(13.dp)).background(if (on) cs.primary else cs.surface)
            .selectable(on, role = Role.RadioButton, onClick = onClick).height(44.dp).padding(horizontal = edge.dp), contentAlignment = Alignment.Center
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimary else if (dim) cs.onSurfaceVariant else cs.onSurface, maxLines = 1) }
}

@Composable
private fun PickRow(title: String, content: @Composable RowScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Amount(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onChange: (Float) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        Slider(value, onChange, Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = label; stateDescription = shown }, valueRange = range,
            colors = SliderDefaults.colors(inactiveTrackColor = cs.surfaceContainerHighest))
    }
}

@Composable
private fun HandPanel(d: Draft, rig: HandRig?, finger: Int, onFinger: (Int) -> Unit, onGlide: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val h = d.hand
    fun shape(s: HandShape, glide: Boolean) { onGlide(glide); d.hand = d.hand.copy(shape = s) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FINGERS.forEachIndexed { i, n -> Pick(n, i == finger, Modifier.weight(if (n.length > 4) 1.15f else 1f), !h.counts[i], 2) { onFinger(i) } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun set(v: FloatArray) { var s = h.shape; for (k in 0..2) s = s.with(finger, k, v[k]); shape(s, true) }
        Small(if (finger == 0) "Out" else "Straight") { set(HandShape.straight(finger)) }
        Small(if (finger == 0) "Folded in" else "Closed") { set(HandShape.closed(finger)) }
        val counts = h.counts[finger]
        Row(Modifier.clip(CircleShape).border(1.dp, if (counts) cs.outlineVariant else cs.primary, CircleShape)
            .toggleable(!counts, role = Role.Switch) { d.hand = h.copy(counts = h.counts.mapIndexed { i, x -> if (i == finger) !x else x }.let { l -> if (l.any { it }) l else h.counts }) }
            .height(40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (counts) "Any position" else "Any position is fine", style = MaterialTheme.typography.labelMedium, color = if (counts) cs.onSurface else cs.primary)
        }
    }
    if (h.counts[finger]) {
        val names = if (finger == 0) listOf("Away from the hand", "In front of the palm", "Bend") else listOf("Knuckle", "Side to side", "Middle joint")
        for (k in if (finger == 0) listOf(0, 1, 2) else listOf(0, 2, 1)) {
            val a = HandShape.low(finger, k); val b = HandShape.high(finger, k); val x = h.shape[finger, k].coerceIn(a, b)
            Amount(names[k], x, a..b, "${x.roundToInt()}°") { shape(h.shape.with(finger, k, it), false) }
        }
    }
    PickRow("Thumb touches") {
        val now = rig?.let { r -> HandRig.read(r.pose(h.shape).landmarks).touch }
        val on = now?.let { t -> t.indices.minBy { t[it] }.takeIf { t[it] < 0.3f }?.plus(1) } ?: 0
        listOf("Nothing", "Index", "Middle", "Ring", "Little").forEachIndexed { i, n -> Pick(n, on == i) { rig?.let { shape(it.touching(if (i == 0) h.shape else opened(h.shape, on, i), i), true) } } }
    }
    PickRow("Fingers point") {
        Pick("Anywhere", h.direction == null) { d.hand = h.copy(direction = null) }
        for ((n, a) in listOf("Up" to 0f, "Down" to 180f, "Inward" to 90f, "Outward" to -90f))
            Pick(n, h.direction?.let { HandRig.between(it, a) <= 45f } == true) { d.hand = h.copy(direction = a) }
    }
    PickRow("The camera sees") {
        for ((n, f) in listOf("Either side" to 0, "Palm" to 1, "Back of the hand" to -1)) Pick(n, h.facing == f) { d.hand = h.copy(facing = f) }
    }
}

/** The finger the thumb leaves goes straight again. */
private fun opened(s: HandShape, was: Int, next: Int): HandShape {
    if (was == 0 || was == next) return s
    var o = s; val v = HandShape.straight(was); for (k in 0..2) o = o.with(was, k, v[k])
    return o
}

@Composable
private fun Small(label: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.clip(CircleShape).border(1.dp, cs.outlineVariant, CircleShape).combinedClickableCompat(onClick).height(40.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
    }
}

@Composable
private fun FacePanel(d: Draft, part: FacePart, onPart: (FacePart) -> Unit, onControl: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FacePart.entries.forEach { p ->
            val n = d.face.keys.count { FaceControl.of(it)?.part == p }
            Pick(if (n > 0) "${p.label} ($n)" else p.label, p == part, Modifier.weight(1f), edge = 2) { onPart(p) }
        }
    }
    if (d.face.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(d.face.keys.joinToString(", ") { FaceControl.of(it)!!.label }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Small("Relax face") { d.face = emptyMap() }
    }
    FaceControl.all.filter { it.part == part }.forEach { c ->
        val x = d.face[c.id] ?: 0f
        Amount(c.label, x, 0f..1f, if (x == 0f) "Not used" else "${(x * 100).roundToInt()}%") { d.face = FaceControl.with(d.face, c.id, it); onControl(c.id) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DoesPanel(now: Command?, onPick: (Command) -> Unit) {
    val cs = MaterialTheme.colorScheme
    @Composable fun group(title: String, list: List<Command>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { c -> Pick(c.label, now?.type == c.type && now.value == c.value) { onPick(c) } }
        }
    }
    group("Playing", Command.media)
    // something of its own: any page, app or command, not only the shortcuts
    var opening by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Open on your PC", style = MaterialTheme.typography.labelLarge)
        val target = now?.target
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("website" to "A website or channel", "app" to "An app", "command" to "A command").forEach { (k, n) -> Pick(n, target?.type == k) { opening = k } }
        }
        if (target != null) Text("Opens ${target.name}" + (if (target.profile.isNotEmpty()) " as ${target.profile}" else ""), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
    if (opening.isNotEmpty()) TargetDialog(now?.target?.takeIf { it.type == opening }, opening, { opening = "" }) { onPick(Command.open(it)); opening = "" }
    if (PcState.canVoice || now?.type == "say") Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("In your own words", style = MaterialTheme.typography.labelLarge)
        var words by remember { mutableStateOf(now?.takeIf { it.type == "say" }?.value.orEmpty()) }
        Field("What should your PC do?", words, placeholder = "open YouTube and full screen") { words = it; if (it.isNotBlank()) onPick(Command.say(it.trim())) }
        Text("Works like a voice command, with one step or several.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
    group("Speaking", Command.phone)
    if (PcState.shortcuts.isNotEmpty()) group("Your shortcuts", PcState.shortcuts.map { Command("shortcut", it.id, it.name) })
    group("Mouse", Command.mouse)
    group("Your PC", Command.power)
    group("Keyboard", Command.keys)

    // any other key
    val own = now?.takeIf { it.type == "keys" }?.value?.split("+").orEmpty()
    val mods = listOf("ctrl", "shift", "alt", "meta")
    var held by remember { mutableStateOf(own.filter { it in mods }) }
    val key = own.lastOrNull { it !in mods }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Any other keys", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            mods.forEach { m ->
                val on = m in held
                Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(if (on) cs.primary else cs.surface)
                    .toggleable(on, role = Role.Checkbox) { held = mods.filter { x -> if (x == m) !on else x in held }; key?.let { k -> onPick(Command.ofKeys(held + k)) } }.height(44.dp), contentAlignment = Alignment.Center) {
                    Text(Command.keyName(m), style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimary else cs.onSurface)
                }
            }
        }
        for (row in listOf(('a'..'z').map { it.toString() }, ('0'..'9').map { it.toString() } + (1..12).map { "f$it" },
            listOf("esc", "tab", "enter", "space", "backspace", "delete", "left", "up", "down", "right", "home", "end", "pageup", "pagedown", "printscreen")))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { k -> Pick(Command.keyName(k), key == k) { onPick(Command.ofKeys(held + k)) } }
            }
        if (now?.type == "keys") Text("Presses ${now.value.split("+").joinToString(" + ") { Command.keyName(it) }}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

/** 0.1 s to 2 s, in steps of 0.05. */
@Composable
private fun HoldFor(ms: Int, label: String = "Hold it for", onChange: (Int) -> Unit) =
    Amount(label, ms / 1000f, Gesture.SHORTEST / 1000f..2f, String.format(Locale.US, if (ms % 100 == 0) "%.1f s" else "%.2f s", ms / 1000f)) { onChange((it * 20).roundToInt() * 50) }

@Composable
private fun Exactness(now: Strict, about: String, onChange: (Strict) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("How exact it has to be", style = MaterialTheme.typography.labelLarge)
    Segmented(Strict.entries.map { it.name to it.label }, now.name) { onChange(Strict.valueOf(it)) }
    Text(when (now) {
        Strict.EASY -> "Works with a rough version. It may also start by accident."
        Strict.NORMAL -> "Works when it clearly looks like this."
        Strict.EXACT -> "Only this exact $about, not more and not less."
    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun FeelPanel(d: Draft) {
    Field("Name", d.name, d.command?.label.orEmpty()) { d.name = it }
    Exactness(d.strict, if (d.isHand) "pose" else "expression") { d.strict = it }
    HoldFor(d.hold) { d.hold = it }
    ToggleRow("Repeat while I hold it", "Good for volume, scrolling or skipping", d.repeat) { d.repeat = it }
}

// ---------------------------------------------------------------- a built-in gesture

/** What it does now, in a line, with what was changed. */
private fun builtInLine(b: BuiltIn): String {
    val t = GestureStore.tune(b.id)
    val own = t.does.mapNotNull { it?.label }
    return if (own.isEmpty()) b.how else b.how.substringBefore(". ").trimEnd('.') + ". Yours: ${own.joinToString(", ")}"
}

/** Everything about a gesture that came with the app: what it does, how long, how exact, how fast, and trying it. */
@Composable
fun BuiltInEditor(b: BuiltIn, camera: (() -> Unit) -> Unit, visible: Boolean = true, onOwnShape: (Gesture) -> Unit, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val c = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val t = GestureStore.tune(b.id)
    fun set(x: Tune) = GestureStore.tune(c, b.id, x)
    var tab by remember { mutableStateOf(if (b.parts.isEmpty()) "feel" else "does") }
    var part by remember { mutableIntStateOf(0) }
    var trying by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf<LiveView?>(null) }
    var yaw by remember { mutableFloatStateOf(-16f) }
    var pitch by remember { mutableFloatStateOf(6f) }
    BackHandler { if (trying) trying = false else onDone() }
    LaunchedEffect(visible) { if (!visible) trying = false }
    if (trying) DisposableEffect(Unit) {
        seen = LiveView("Show your hand to the front camera")
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val eyes = BuiltInEyes(c, b)
        var open = true
        lateinit var cam: StudyCamera
        cam = StudyCamera(c, false, { s ->
            val v = eyes.next(s, cam.front)
            main.post { if (open) { seen = v; if (v.fired) haptic.performHapticFeedback(HapticFeedbackType.LongPress) } }
        }, { why -> if (open) { trying = false; android.widget.Toast.makeText(c, why, android.widget.Toast.LENGTH_LONG).show() } })
        cam.open()
        onDispose { open = false; cam.close(); seen = null }
    }
    val v = seen
    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back") { onDone() }
            Text(b.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Switch(b.id !in GestureStore.off, { GestureStore.switch(c, b.id, it) }, Modifier.semantics { contentDescription = b.name })
        }
        val stage: @Composable (Modifier) -> Unit = { room ->
            Box(room.clip(RoundedCornerShape(24.dp)).background(StageLook.back)) {
                Stage(StageLook.scene(if (v != null) Scene(hand = v.shape ?: HandShape.OPEN, lit = v.lit, mirror = v.mirror, turn = v.turn, yaw = 0f, pitch = 0f)
                    else Thumbs.hand(b.hand).copy(yaw = yaw, pitch = pitch)).copy(raise = 0.09f), emptyList(), Modifier.fillMaxSize(),
                    onTurn = { x, y -> if (!trying) { yaw -= x; pitch = (pitch + y).coerceIn(-60f, 60f) } }, onGrab = {}, onPull = { _, _, _ -> })
                if (v != null) LiveStatus(v, true, "", Modifier.align(Alignment.TopCenter).padding(12.dp))
                Row(Modifier.align(Alignment.BottomCenter).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (trying) StageButton(R.drawable.ic_close, "Done", false) { trying = false }
                    else {
                        StageButton(R.drawable.ic_play, "Try it", true) { camera { trying = true } }
                        if (b.parts.size == 1 && b.id != "mute" && b.id != "full") StageButton(R.drawable.ic_hand, "Change its shape", false) {
                            onOwnShape(Gesture("", t.does[0]?.label ?: b.name, b.hand.copy(direction = null), command = t.does[0] ?: b.parts[0].second, hold = t.hold, strict = t.strict))
                        }
                    }
                }
            }
        }
        val sheet: @Composable ColumnScope.(Modifier) -> Unit = { room ->
            Text(b.how, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            if (b.parts.isNotEmpty()) Segmented(listOf("does" to "What it does", "feel" to "Feel"), tab) { tab = it }
            Column(room.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (tab == "does") {
                    if (b.parts.size > 1) Segmented(b.parts.indices.map { "$it" to b.parts[it].first }, "$part") { part = it.toInt() }
                    val usual = b.parts[part].second
                    val now = t.does.getOrNull(part)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Now: ${(now ?: usual).label}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (now != null) Small("Use the original") { set(t.copy(does = t.does.mapIndexed { i, x -> if (i == part) null else x })) }
                    }
                    if (b.id == "click" && now != null) Text("With another action it no longer drags.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    key(part) { DoesPanel(now ?: usual) { x -> set(t.copy(does = t.does.mapIndexed { i, o -> if (i == part) x.takeIf { it != usual } else o })) } }
                } else {
                    if (b.hold > 0) HoldFor(t.hold, if (b.id == "full") "Hold the fist for" else "Hold it for") { set(t.copy(hold = it)) }
                    if (b.every > 0) {
                        ToggleRow("Repeat while I hold it", "It goes on until you let go", t.every > 0) { set(t.copy(every = if (it) b.every else 0)) }
                        if (t.every > 0) Amount("Again every", t.every / 1000f, 0.1f..2f, String.format(Locale.US, "%.2f s", t.every / 1000f)) { set(t.copy(every = (it * 20).roundToInt() * 50)) }
                    }
                    if (b.speeds) Amount(if (b.id == "scroll") "Scrolling speed" else if (b.id == "click") "Speed while dragging" else "Pointer speed", t.speed, 0.25f..3f, String.format(Locale.US, "%.2fx", t.speed)) { set(t.copy(speed = (it * 20).roundToInt() / 20f)) }
                    if (b.id != "mute") Exactness(t.strict, "pose") { set(t.copy(strict = it)) }
                    if (t != b.normal) Small("Back to how it came") { set(b.normal) }
                }
            }
        }
        if (wide()) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            stage(Modifier.weight(1.2f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) { sheet(Modifier.weight(1f).fillMaxWidth()) }
        } else {
            stage(Modifier.weight(1f).fillMaxWidth())
            sheet(Modifier.fillMaxWidth().height(330.dp))
        }
    }
}

// ---------------------------------------------------------------- moving the model with a finger

/** Handles: finger * 10, plus 1 for its middle joint. */
private fun handHolds(rig: HandRig, s: HandShape, counts: List<Boolean>, finger: Int): List<Hold> {
    val p = rig.pose(s)
    return (0..4).flatMap { f -> if (f == finger) listOf(Hold(f * 10 + 1, p.landmark(2 + f * 4)), Hold(f * 10, p.landmark(4 + f * 4))) else if (counts[f]) listOf(Hold(f * 10, p.landmark(4 + f * 4), false)) else emptyList() }
}

/** Bends the finger so its handle comes under the person's finger. */
internal fun pullHand(rig: HandRig, s: HandShape, hold: Int, to: Offset, eye: Eye): HandShape {
    val f = hold / 10; val joint = if (hold % 10 == 1) 2 + f * 4 else 4 + f * 4
    val which = if (hold % 10 == 1) intArrayOf(f * 3, f * 3 + 1) else intArrayOf(f * 3, f * 3 + 1, f * 3 + 2)
    return rig.solve(s, which, 0.02f, 8) { p -> val q = eye.project(p.landmark(joint)); floatArrayOf(q.x - to.x, (q.y - to.y) / eye.aspect) }
}

/** Dragging a brow, an eyelid, a corner of the mouth, the lower lip or the nose. */
internal object FaceDrag {
    private val can = listOf(listOf("browL", "browD"), listOf("browR", "browD"), listOf("eyeL", "wide"), listOf("eyeR", "wide"),
        listOf("smileL", "mouthL", "mouthR"), listOf("smileR", "mouthR", "mouthL"), listOf("open", "pout"), emptyList())
    private var start = emptyMap<String, Float>()
    fun part(h: Int) = when (h) { 0, 1 -> FacePart.BROWS; 2, 3 -> FacePart.EYES; 7 -> FacePart.HEAD; else -> FacePart.MOUTH }
    fun begin(h: Int, f: Map<String, Float>) { start = f }

    fun pull(m: FaceMesh, h: Int, now: Map<String, Float>, to: Offset, eye: Eye): Pair<Map<String, Float>, String?> {
        if (h == 7) { // the nose turns the head
            val rest = Eye(eye.scene.copy(face = start - HEAD), eye.aspect).project(m.hold(h, emptyMap()))
            val x = (to.x - rest.x) * 5.2f * (if (eye.scene.mirror) -1 else 1); val y = (to.y - rest.y) / eye.aspect * 5.2f
            var f = now - HEAD
            f = FaceControl.with(f, if (x > 0) "turnL" else "turnR", abs(x)); f = FaceControl.with(f, if (y > 0) "headD" else "headU", abs(y))
            return f to (if (abs(x) > abs(y)) (if (x > 0) "turnL" else "turnR") else if (y > 0) "headD" else "headU").takeIf { it in f }
        }
        val list = can[h]; val base = now - list.toSet()
        val from = m.hold(h, base); val p0 = eye.project(from)
        val dx = to.x - p0.x; val dy = (to.y - p0.y) / eye.aspect
        // the movement that goes that way most
        val best = list.map { id ->
            val q = eye.project(from + m.holdBy(h, id)); val ux = q.x - p0.x; val uy = (q.y - p0.y) / eye.aspect
            val n = ux * ux + uy * uy + 1e-9f
            Triple(id, (dx * ux + dy * uy) / n, (dx * ux + dy * uy) / kotlin.math.sqrt(n) * (if (id == list[0]) 1.35f else 1f)) // the usual one a little sooner
        }.maxBy { it.third }
        if (best.second <= 0.05f) return base to null
        return FaceControl.with(base, best.first, best.second.coerceIn(0f, 1f)) to best.first
    }
    private val HEAD = setOf("turnL", "turnR", "headU", "headD")
}

// ---------------------------------------------------------------- what the camera sees, on the model

/** One moment while copying or trying. [hand] or [face]: finished copying. */
class LiveView(val say: String, val progress: Float = 0f, val shape: HandShape? = null, val turn: Turn? = null, val mirror: Boolean = true, val lit: List<Float> = emptyList(),
               val moving: Map<String, Float> = emptyMap(), val hand: HandPose? = null, val face: Map<String, Float>? = null, val fired: Boolean = false, val hits: Int = 0)

/** Turns what the camera sees into a [LiveView]; on the tracker's thread. [test]: the gesture that is tried, or null to copy one. */
internal class LiveEyes(c: android.content.Context, private val isHand: Boolean, private val test: Gesture?) {
    private val rig = Models.get(c).rig
    private val home = HandRig.read(rig.pose(HandShape.OPEN).landmarks).turn
    private val copier = Copier(!isHand)
    private val reader = FaceReader()
    private val own = OwnGestures(rig)
    private var shape: FloatArray? = null
    private var up = V3(0f, 1f, 0f); private var palm = V3(0f, 0f, 1f)
    private var moving = HashMap<String, Float>()
    private var lost = 0L
    private var began = 0L
    private var hits = 0
    private var last: LiveView? = null

    fun next(s: Seen, front: Boolean): LiveView {
        val v = if (isHand) hand(s, front) else face(s)
        last = v
        return v
    }

    /** How far into its holding time a matching gesture is. */
    private fun since(now: Long, fits: Boolean): Float {
        if (!fits) { began = 0; return 0f }
        if (began == 0L) began = now
        return ((now - began) / test!!.holds.toFloat()).coerceAtMost(1f)
    }

    private fun hand(s: Seen, front: Boolean): LiveView {
        val h = s.hand?.read
        val done = if (test == null) copier.hand(s.at, h) else null
        if (h == null) {
            if (lost == 0L) lost = s.at
            own.next(s.at, listOfNotNull(test), null, null)
            // one missed picture doesn't make the virtual hand jump
            last?.takeIf { s.at - lost < 250 }?.let { return LiveView(it.say, it.progress, it.shape, it.turn, it.mirror, it.lit, hits = hits) }
            shape = null; began = 0
            return LiveView("Show your hand to the ${if (front) "front" else "back"} camera", hits = hits)
        }
        lost = 0
        val to = h.shape.limited().v
        shape = shape?.let { o -> FloatArray(15) { o[it] + (to[it] - o[it]) * 0.55f } } ?: to.also { up = h.turn.b; palm = h.turn.c }
        up = (up + (h.turn.b - up) * 0.55f).unit(); palm = (palm + (h.turn.c - palm) * 0.55f)
        palm = (palm - up * (palm dot up)).unit()
        val turn = Turn(up cross palm, up, palm) * home.back
        // a left hand is drawn as a left one
        val mirror = front != s.hand!!.left
        if (test == null) {
            val p = copier.progress
            return LiveView(if (p > 0.15f) "Hold still…" else "Make your gesture and hold still", p, HandShape(shape!!), turn, mirror, List(5) { p }, hand = done)
        }
        val fits = Match.hand(test.hand!!, own.target(test.hand.shape), h, test.strict)
        val fired = own.next(s.at, listOf(test), h, null).isNotEmpty()
        if (fired) hits++
        val worst = fits.indices.maxBy { fits[it] }
        val good = own.busy
        return LiveView(if (good) "Matches" else advice(worst, test.hand, h), since(s.at, good), HandShape(shape!!), turn, mirror,
            List(5) { if (!test.hand.counts[it]) 0f else if (good) 1f else if (fits[it] < 1f) 0.35f else 0f }, fired = fired, hits = hits)
    }

    private fun advice(worst: Int, want: HandPose, h: HandRead): String = when (worst) {
        5 -> "Point your fingers the other way"
        6 -> if (want.facing > 0) "Turn your palm to the camera" else "Turn the back of your hand to the camera"
        0 -> if (h.shape.fold(0) < own.target(want.shape).shape.fold(0)) "Fold your thumb in more" else "Move your thumb out more"
        else -> {
            val a = own.target(want.shape).shape.fold(worst); val b = h.shape.fold(worst); val n = FINGERS[worst].lowercase()
            if (a - b > 18) "Bend your $n finger more" else if (b - a > 18) "Straighten your $n finger" else "Move your $n finger a little"
        }
    }

    private fun face(s: Seen): LiveView {
        val f = s.face?.let { reader.next(s.at, it.shapes, it.head) }
        val done = if (test == null) copier.face(s.at, f, reader.ready) else null
        val fired = test != null && own.next(s.at, listOf(test), null, f).isNotEmpty()
        if (fired) hits++
        if (f == null) {
            if (lost == 0L) lost = s.at
            last?.takeIf { s.at - lost < 250 }?.let { return LiveView(it.say, it.progress, lit = it.lit, moving = it.moving, hits = hits) }
            began = 0
            return LiveView("Look at the camera", hits = hits)
        }
        lost = 0
        for ((k, v) in f) { val o = moving[k] ?: 0f; moving[k] = o + (v - o) * 0.6f }
        val shown = moving.filterValues { it > 0.06f }
        if (test == null) {
            val p = copier.progress
            val lit = Thumbs.lights(FaceReader.meant(f))
            return LiveView(if (!reader.ready) "Relax your face for a moment" else if (p > 0.15f) "Hold it…" else "Now make the expression", p, lit = lit, moving = shown, face = done)
        }
        val how = Match.face(test.face, f, test.strict); val good = how >= 1f
        val say = if (!reader.ready) "Relax your face for a moment" else if (good) "Matches" else {
            val k = test.face.keys.minBy { (f[it] ?: 0f) / test.face.getValue(it) }; val c = FaceControl.of(k)!!
            if ((f[k] ?: 0f) >= test.face.getValue(k) * test.strict.part && c.other != null) "Keep the other side relaxed" else "More: ${c.label.replaceFirstChar { it.lowercase() }}"
        }
        return LiveView(say, since(s.at, good), lit = Thumbs.lights(test.face.mapValues { (k, _) -> f[k] ?: 0f }.filterValues { it > 0.1f }), moving = shown, fired = fired, hits = hits)
    }
}

/** Trying a built-in gesture: the same logic the camera uses, on the virtual hand, with nothing sent to the PC. */
internal class BuiltInEyes(c: android.content.Context, private val b: BuiltIn) {
    private val home = HandRig.read(Models.get(c).rig.pose(HandShape.OPEN).landmarks).turn
    private val logic = HandCommands { GestureStore.tune(it) }
    private var hits = 0
    private var last: LiveView? = null
    private var lost = 0L
    private var say = ""
    private var until = 0L

    fun next(s: Seen, front: Boolean): LiveView {
        val h = s.hand?.read
        val did = logic.next(s.at, s.hand?.joints, s.aspect, s.hand?.gesture.orEmpty(), s.hand?.score ?: 0f, front, s.hand?.world, s.face?.mouth).filter { BuiltIn.of(it) == b.id }
        // letting the button go is the end of the same click
        val fired = did.any { it != HandAction.Release && it != HandAction.Drag }
        if (fired && did.none { it is HandAction.Move || it is HandAction.Scroll }) hits++
        if (did.isNotEmpty()) {
            val part = b.parts.getOrNull(BuiltIn.part(did.last()))
            say = when (did.last()) {
                is HandAction.Move -> "Moving"; is HandAction.Scroll -> "Scrolling"; HandAction.Drag -> "Dragging"
                else -> GestureStore.tune(b.id).does.getOrNull(BuiltIn.part(did.last()))?.label ?: part?.second?.label ?: b.name
            }
            until = s.at + 700
        }
        val text = if (s.at < until) say else b.how
        val v = if (h == null) {
            if (lost == 0L) lost = s.at
            last?.takeIf { s.at - lost < 250 }?.let { LiveView(text, 0f, it.shape, it.turn, it.mirror, it.lit, hits = hits) } ?: LiveView("Show your hand to the ${if (front) "front" else "back"} camera", hits = hits)
        } else {
            lost = 0
            LiveView(text, 0f, h.shape.limited(), h.turn * home.back, front != s.hand!!.left, List(5) { if (s.at < until) 1f else 0.25f },
                fired = fired && did.none { it is HandAction.Move || it is HandAction.Scroll }, hits = hits)
        }
        last = v
        return v
    }
}

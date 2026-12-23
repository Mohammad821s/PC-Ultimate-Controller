package com.mohammad.pcultimate

import android.Manifest
import android.content.Intent
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.TextureView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.util.Locale

/** This phone as the PC's camera: opening it turns the camera on; leaving it keeps the camera on until "Turn off". */
class CameraActivity : ComponentActivity() {
    private var texture: SurfaceTexture? = null
    private var full by mutableStateOf(false)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else {
            Toast.makeText(this, "Allow the camera for PC Ultimate Controller to use it on your PC", Toast.LENGTH_LONG).show()
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PcClient.init(this)
        AppSettings.load(this)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            AppTheme {
                BackHandler(enabled = full) { fill(false) }
                CameraScreen(
                    onBack = { finish() },
                    onStop = { if (CamState.on) { CameraService.stop(this); finish() } else begin() },
                    onChange = { CameraService.instance?.change(it) },
                    onZoom = { CameraService.instance?.zoom(it) },
                    onLight = { CameraService.instance?.light(it) },
                    onHands = { CameraService.instance?.hands(it) },
                    onFace = { CameraService.instance?.face(it) },
                    full = full, onFull = { fill(it) },
                ) { Preview(it) }
            }
        }
        if (Prefs.host(this).isBlank() && Prefs.roomId(this).isBlank()) {
            Toast.makeText(this, "Set up your PC first", Toast.LENGTH_LONG).show()
            finish()
        } else if (CameraService.allowed(this)) begin() else ask.launch(Manifest.permission.CAMERA)
    }

    /** The picture alone on the whole screen, or the normal screen with every control. */
    private fun fill(on: Boolean) {
        full = on
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun begin() {
        CameraService.start(this)
        attach()
    }

    /** The service starts a moment after it is asked to. */
    private fun attach(tries: Int = 0) {
        val t = texture ?: return
        val s = CameraService.instance
        if (s != null) s.preview(t)
        else if (tries < 50 && !isDestroyed) window.decorView.postDelayed({ if (texture === t) attach(tries + 1) }, 100)
    }

    @Composable
    private fun Preview(modifier: Modifier) {
        AndroidView(modifier = modifier, factory = { c ->
            TextureView(c).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { texture = t; attach() }
                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
                        if (texture === t) texture = null
                        // the service lets go of it once the camera has stopped drawing into it
                        val s = CameraService.instance ?: return true
                        s.preview(null)
                        return false
                    }
                }
            }
        })
    }
}

private val Ink = Color(0xFF0B0A10)
private val Panel = Color(0xFF1B1924)
private val Soft = Color(0xFFB7B2C6)

@Composable
internal fun CameraScreen(
    onBack: () -> Unit,
    onStop: () -> Unit,
    onChange: (CamSettings) -> Unit,
    onZoom: (Float) -> Unit,
    onLight: (Boolean) -> Unit,
    onHands: (Boolean) -> Unit = {},
    onFace: (Boolean) -> Unit = {},
    full: Boolean = false,
    onFull: (Boolean) -> Unit = {},
    preview: @Composable (Modifier) -> Unit,
) {
    val s = CamState.settings
    Column(
        Modifier.fillMaxSize().background(Ink).then(
            if (full) Modifier else Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!full) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).combinedClickableCompat(onBack).semantics { contentDescription = "Back, the camera stays on" },
                contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_arrow_back), null, Modifier.size(22.dp), tint = Color.White) }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (CamState.live) MicRed else Soft))
                    Text(if (CamState.live && CamState.note.isEmpty()) "Live on your PC" else CamState.note.ifEmpty { "Camera off" },
                        style = MaterialTheme.typography.titleMedium, color = Color.White)
                }
                if (CamState.live) Text(
                    if (CamState.used) "An app on your PC is using it" else "Choose \"Phone Camera\" in the app on your PC",
                    style = MaterialTheme.typography.bodySmall, color = Soft
                )
            }
            Box(Modifier.size(44.dp).clip(CircleShape).background(Panel).combinedClickableCompat { onFull(true) }.semantics { contentDescription = "Full screen" },
                contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_fullscreen), null, Modifier.size(20.dp), tint = Color.White) }
        }

        // the same place in both modes, so the picture goes on while switching
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
            val shape = CamState.height / CamState.width.toFloat()
            // normal: the whole picture; full screen: no black edges
            val byHeight = (maxWidth / maxHeight > shape) != full
            val w = if (byHeight) maxHeight * shape else maxWidth
            Box(Modifier.requiredSize(w, w / shape).clip(RoundedCornerShape(if (full) 0.dp else 22.dp))) {
                preview(Modifier.fillMaxSize())
                if (CamState.face) FaceLines(Modifier.fillMaxSize())
                HandLines(Modifier.fillMaxSize())
            }
            CommandShown(Modifier.align(Alignment.TopCenter).padding(top = if (full) 72.dp else 14.dp))
            if (full) FullControls(s, onChange, onLight, onHands, onFace, onFull)
        }
        if (full) return@Column

        val (near, far) = CamState.zoomRange
        if (far > near) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Zoom", style = MaterialTheme.typography.labelLarge, color = Soft)
            // equal steps feel equal: the slider moves on a logarithm
            val span = Math.log((far / near).toDouble())
            Slider(
                value = (Math.log((CamState.zoom / near).toDouble()) / span).toFloat().coerceIn(0f, 1f),
                onValueChange = { v ->
                    val z = (near * Math.exp(span * v)).toFloat()
                    onZoom(if (Math.abs(z - 1f) < 0.04f) 1f else z)
                },
                modifier = Modifier.weight(1f).height(32.dp).semantics { contentDescription = "Zoom" },
                colors = SliderDefaults.colors(inactiveTrackColor = Panel)
            )
            Text(String.format(Locale.US, "%.1f×", CamState.zoom), Modifier.width(42.dp), textAlign = TextAlign.End,
                style = MaterialTheme.typography.labelLarge, color = Color.White)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val m = Modifier.weight(1f)
            Tool(R.drawable.ic_flip_cam, if (s.front) "Front" else "Back", null, m) { onChange(s.copy(front = !s.front)) }
            Tool(R.drawable.ic_mirror, "Mirror", s.mirror, m) { onChange(s.copy(mirror = !s.mirror)) }
            Tool(R.drawable.ic_turn, if (s.turn == 0) "Turn" else "${s.turn}°", null, m) { onChange(s.copy(turn = (s.turn + 90) % 360)) }
            Tool(R.drawable.ic_fill, "Fill", s.fill, m) { onChange(s.copy(fill = !s.fill)) }
            Tool(R.drawable.ic_light, "Light", CamState.light, m, enabled = CamState.hasLight) { onLight(!CamState.light) }
        }

        var guide by remember { mutableStateOf(false) }
        if (guide) GestureGuide { guide = false }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Track(R.drawable.ic_hand, "Hands", CamState.hands, Modifier.weight(1f)) { onHands(!CamState.hands) }
            Track(R.drawable.ic_face, "Face", CamState.face, Modifier.weight(1f)) { onFace(!CamState.face) }
        }
        if (CamState.hands || CamState.face) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (CamState.hands) {
                Chip("Commands", CamState.commands) { CamState.commands = !CamState.commands }
                Chip("Gestures", null) { guide = true }
            }
            if (CamState.face) {
                Chip("Face lines", s.faceLines) { onChange(s.copy(faceLines = !s.faceLines)) }
                Chip("Follow me", s.follow) { onChange(s.copy(follow = !s.follow)) }
            }
        }

        val list = if (CamState.outside) CamLogic.outside else CamLogic.home
        val chosen = CamLogic.quality(CamState.outside, if (CamState.outside) s.outside else s.home)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(4.dp)) {
                list.forEach { q ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (q == chosen) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .selectable(q == chosen, role = Role.RadioButton) {
                                onChange(if (CamState.outside) s.copy(outside = q.id) else s.copy(home = q.id))
                            }.heightIn(min = 44.dp).padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                    ) {
                        val fg = if (q == chosen) MaterialTheme.colorScheme.onPrimary else Color.White
                        Text(q.label, style = MaterialTheme.typography.labelLarge, color = fg)
                        if (CamState.outside) Text(String.format(Locale.US, "%.1f GB an hour", q.perHour), style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.8f))
                    }
                }
            }
            Text(
                "Sent now ${CamLogic.size(CamState.sent)}" + if (CamState.outside || CamState.month > 0) ", through the internet relay this month ${CamLogic.size(CamState.month)}" else ", on your home network",
                Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = Soft
            )
        }

        Button(
            onClick = onStop, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MicRed, contentColor = Color.White)
        ) { Text(if (CamState.on) "Turn off camera" else "Turn on camera") }
    }
}

private val gestureList = listOf(
    "Move the pointer" to "Index finger up, the others closed. Move your hand.",
    "Click" to "Touch thumb and index finger together. Twice for a double click.",
    "Drag" to "Keep them together and move your hand.",
    "Right click" to "Touch thumb and middle finger together.",
    "Scroll" to "Index and middle finger up. Move them up or down.",
    "Play or pause" to "Open palm, still for a moment.",
    "Forward or back" to "Fist with the thumb out, pointing right or left. Keep it for more.",
    "Full screen" to "Make a fist for a moment, then open it.",
    "Volume" to "Fist with the thumb up or down, as long as you hold it.",
    "Mute or sound on" to "Index finger on your lips for a moment, like \"shh\".",
)

@Composable
internal fun GestureGuide(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Gestures") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                gestureList.forEach { (name, how) ->
                    Column {
                        Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(how, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    )
}

/** The lines on the fingers and the dots on the joints. */
@Composable
private fun HandLines(modifier: Modifier) {
    val line = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val j = CamState.joints ?: return@Canvas
        fun at(i: Int) = Offset(j[i * 2] * size.width, j[i * 2 + 1] * size.height)
        HandLogic.lines.forEach { (a, b) -> drawLine(line, at(a), at(b), 3.dp.toPx(), StrokeCap.Round) }
        for (i in 0..20) {
            drawCircle(Color.White, (if (i % 4 == 0) 5.5.dp else 4.dp).toPx(), at(i))
            drawCircle(line, (if (i % 4 == 0) 3.dp else 2.dp).toPx(), at(i))
        }
    }
}

/** The net over the face, and the part of the picture the PC shows while it follows the face. */
@Composable
private fun FaceLines(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeCap = android.graphics.Paint.Cap.ROUND } }
    val show = CamState.settings.faceLines
    val c = LocalContext.current
    val (outline, net) = remember { FaceLogic.lines(c.assets.open("face_lines.txt").bufferedReader().use { it.readText() }) }
    Canvas(modifier) {
        if (!show) return@Canvas
        CamState.view?.let { v ->
            val l = minOf(v[0], v[2]) * size.width; val r = maxOf(v[0], v[2]) * size.width
            val t = minOf(v[1], v[3]) * size.height; val b = maxOf(v[1], v[3]) * size.height
            val edge = 1.5.dp.toPx()
            drawRoundRect(Color.White.copy(alpha = 0.7f), Offset(l + edge, t + edge), Size(r - l - 2 * edge, b - t - 2 * edge),
                CornerRadius(10.dp.toPx()), style = Stroke(edge))
        }
        val p = CamState.points ?: return@Canvas
        fun segments(of: IntArray): FloatArray {
            val out = FloatArray(of.size * 2)
            for (i in of.indices) {
                val at = of[i] * 2
                if (at + 1 >= p.size) continue
                out[i * 2] = p[at] * size.width; out[i * 2 + 1] = p[at + 1] * size.height
            }
            return out
        }
        // hundreds of lines at once: one call each, not one per line
        drawIntoCanvas {
            paint.color = Color.White.copy(alpha = 0.22f).toArgb(); paint.strokeWidth = 0.6.dp.toPx()
            it.nativeCanvas.drawLines(segments(net), paint)
            paint.color = color.toArgb(); paint.strokeWidth = 1.8.dp.toPx()
            it.nativeCanvas.drawLines(segments(outline), paint)
        }
    }
}

/** A small switch, or a button when [on] is null. */
@Composable
private fun Chip(label: String, on: Boolean?, onClick: () -> Unit) {
    val lit = on == true
    Box(
        Modifier.clip(CircleShape).background(if (lit) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f) else Panel)
            .then(if (lit) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
            .then(if (on == null) Modifier.combinedClickableCompat(onClick) else Modifier.toggleable(on, role = Role.Switch) { onClick() })
            .height(40.dp).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (lit || on == null) Color.White else Soft, maxLines = 1) }
}

/** A wide switch with its picture beside the name. */
@Composable
private fun Track(icon: Int, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fg = (if (on) MaterialTheme.colorScheme.onPrimary else Color.White).copy(alpha = if (CamState.on) 1f else 0.35f)
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(if (on) MaterialTheme.colorScheme.primary else Panel)
            .toggleable(on, CamState.on, Role.Switch) { onClick() }.height(48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = fg)
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg)
    }
}

/** Says for a moment which command the hand just gave. */
@Composable
private fun CommandShown(modifier: Modifier) {
    var shown by remember { mutableStateOf(false) }
    val count = CamState.commandCount
    val first = remember { count }
    LaunchedEffect(count) { if (count != first) { shown = true; delay(1000); shown = false } }
    val what = CamState.command
    if (shown && what.isNotEmpty()) Text(what, modifier.clip(CircleShape).background(Ink.copy(alpha = 0.8f)).padding(horizontal = 18.dp, vertical = 9.dp),
        style = MaterialTheme.typography.titleSmall, color = Color.White)
}

/** Full screen: a tap on the picture hides or shows these. */
@Composable
private fun BoxScope.FullControls(
    s: CamSettings, onChange: (CamSettings) -> Unit, onLight: (Boolean) -> Unit, onHands: (Boolean) -> Unit,
    onFace: (Boolean) -> Unit, onFull: (Boolean) -> Unit
) {
    var visible by remember { mutableStateOf(true) }
    Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Show or hide the controls") { visible = !visible })
    if (!visible) return
    Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp).clip(RoundedCornerShape(22.dp)).background(Ink.copy(alpha = 0.72f)).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val m = Modifier.width(if (CamState.face) 52.dp else 60.dp)
        Tool(R.drawable.ic_flip_cam, if (s.front) "Front" else "Back", null, m) { onChange(s.copy(front = !s.front)) }
        Tool(R.drawable.ic_light, "Light", CamState.light, m, enabled = CamState.hasLight) { onLight(!CamState.light) }
        Tool(R.drawable.ic_hand, "Hands", CamState.hands, m, enabled = CamState.on) { onHands(!CamState.hands) }
        Tool(R.drawable.ic_face, "Face", CamState.face, m, enabled = CamState.on) { onFace(!CamState.face) }
        if (CamState.face) Tool(R.drawable.ic_lines, "Lines", s.faceLines, m) { onChange(s.copy(faceLines = !s.faceLines)) }
        Tool(R.drawable.ic_fullscreen_exit, "Exit", null, m) { onFull(false) }
    }
}

/** [on] null: a plain button, otherwise a switch. */
@Composable
private fun Tool(icon: Int, label: String, on: Boolean?, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val lit = on == true
    val fg = (if (lit) MaterialTheme.colorScheme.onPrimary else Color.White).copy(alpha = if (enabled) 1f else 0.35f)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(if (lit) MaterialTheme.colorScheme.primary else Panel)
            .then(if (on == null) Modifier.combinedClickableCompat(onClick) else Modifier.toggleable(on, enabled, Role.Switch) { onClick() })
            .height(62.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = fg)
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

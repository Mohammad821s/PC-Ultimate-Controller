package com.mohammad.pcultimate

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** The stage is dark in every theme, like the camera screen. The net and its light follow the accent colour. */
object StageLook {
    val back = Color(0xFF0B1622)
    val chip = Color(0xFF1A2938)
    val soft = Color(0xFFA9BACB)

    private fun hue(): FloatArray = FloatArray(3).also { android.graphics.Color.colorToHSV(AppSettings.accent, it) }
    /** Blue accents get the bright cyan; the others their own light. */
    val glow: Color get() {
        val h = hue()
        if (h[1] < 0.3f || h[0] in 185f..245f) return Color(0xFF00E0FF)
        return Color(android.graphics.Color.HSVToColor(floatArrayOf(h[0], minOf(h[1], 0.75f), 1f)))
    }
    val line: Color get() {
        val h = hue()
        if (h[1] < 0.3f || h[0] in 185f..245f) return Color(0xFF3D8CCC)
        return Color(android.graphics.Color.HSVToColor(floatArrayOf(h[0], 0.55f, 0.78f)))
    }
    fun scene(s: Scene) = s.copy(line = line.toArgb(), glow = glow.toArgb(), back = back.toArgb())
}

/** Draws a scene; the tests, which have no graphics chip, put pictures here instead. */
val LocalStage = staticCompositionLocalOf<@Composable (Scene, Modifier) -> Unit> { { s, m -> Stage3D(s, m) } }

@Composable
private fun Stage3D(scene: Scene, modifier: Modifier) {
    val c = LocalContext.current
    val density = LocalDensity.current.density
    var broken by remember { mutableStateOf(false) }
    val canvas = remember { Painter.Canvas3D(c, density) { broken = true } }
    if (broken) Box(modifier, contentAlignment = Alignment.Center) {
        Icon(painterResource(if (scene.hand != null) R.drawable.ic_hand else R.drawable.ic_face), null, tint = StageLook.soft)
    } else AndroidView(modifier = modifier, factory = {
        TextureView(it).apply {
            isOpaque = false
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { canvas.open(t, w, h) }
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) { canvas.size(w, h) }
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { canvas.close(t); return false }
            }
        }
    }, update = { canvas.show(scene) })
}

/** A place on the model to take hold of. [id]: which one, [at]: where it is. */
class Hold(val id: Int, val at: V3, val strong: Boolean = true)

/**
 * The model with its handles. Dragging a handle moves it; dragging anywhere else turns the model.
 * [onPull]: handle, and where the finger is, from 0 to 1.
 */
@Composable
fun Stage(scene: Scene, holds: List<Hold>, modifier: Modifier = Modifier, onTurn: (Float, Float) -> Unit = { _, _ -> }, onGrab: (Int) -> Unit = {},
          onPull: (Int, Offset, Eye) -> Unit = { _, _, _ -> }) {
    val now by rememberUpdatedState(scene); val places by rememberUpdatedState(holds)
    val turn by rememberUpdatedState(onTurn); val pull by rememberUpdatedState(onPull); val grab by rememberUpdatedState(onGrab)
    var held by remember { mutableStateOf<Int?>(null) }
    Box(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun eye() = Eye(now, size.width / size.height.toFloat())
            fun place(h: Hold) = eye().project(h.at).let { Offset(it.x * size.width, it.y * size.height) }
            // two at about the same place: the one in front
            val near = places.map { it to (place(it) - down.position).getDistance() }.filter { it.second < 30.dp.toPx() }
                .minByOrNull { it.second - eye().project(it.first.at).z * 14.dp.toPx() }?.first
            val off = near?.let { place(it) - down.position } ?: Offset.Zero
            var moved = false
            near?.let { held = it.id; grab(it.id) }
            down.consume()
            while (true) {
                val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!e.pressed) break
                val d = e.positionChange()
                if (d == Offset.Zero) continue
                e.consume()
                if (!moved && (e.position - down.position).getDistance() < viewConfiguration.touchSlop / 2) continue
                moved = true
                if (near != null) { val to = e.position + off; pull(near.id, Offset(to.x / size.width, to.y / size.height), eye()) }
                else turn(d.x / density * 0.45f, d.y / density * 0.35f)
            }
            held = null
        }
    }) {
        LocalStage.current(scene, Modifier.fillMaxSize())
        val glow = StageLook.glow
        if (holds.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
            val eye = Eye(scene, size.width / size.height)
            for (h in holds) {
                val p = eye.project(h.at); val at = Offset(p.x * size.width, p.y * size.height)
                val on = held == h.id
                if (on) drawCircle(glow.copy(alpha = 0.3f), 22.dp.toPx(), at)
                drawCircle(StageLook.back.copy(alpha = 0.55f), (if (h.strong) 7.5.dp else 6.dp).toPx(), at)
                drawCircle(if (h.strong || on) Color.White else Color.White.copy(alpha = 0.75f), (if (h.strong) 5.5.dp else 4.dp).toPx(), at)
                if (h.strong) drawCircle(glow, 7.5.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

/** Small pictures of gestures, made once. */
object Thumbs {
    val pictures = mutableStateMapOf<Scene, Bitmap?>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun of(g: Gesture) = StageLook.scene(when {
        g.hand != null -> hand(g.hand)
        else -> Scene(face = g.face, lit = lights(g.face), yaw = -14f, pitch = 4f)
    })
    fun hand(h: HandPose) = Scene(hand = h.shape, lit = List(5) { if (h.counts[it] && h.shape.fold(it) < (if (it == 0) 0f else 60f)) 1f else 0f },
        yaw = if (h.facing < 0) 160f else -18f, pitch = 6f, roll = -(h.direction ?: 0f))

    /** Which parts of the face light up for what it does. */
    fun lights(f: Map<String, Float>, only: String? = null) = FloatArray(9).also { out ->
        for ((k, v) in f) FaceControl.of(k)?.lights?.forEach { i -> out[i] = maxOf(out[i], if (only == null || only == k) 0.45f + 0.55f * v else 0.35f) }
        out[8] *= 0.6f
    }.toList()

    fun want(c: android.content.Context, s: Scene) {
        if (pictures.containsKey(s)) return
        if (pictures.size > 120) pictures.clear()
        pictures[s] = null
        Painter.picture(c, s, 224) { b -> main.post { pictures[s] = b } }
    }
}

@Composable
fun Thumb(scene: Scene, fallback: Int, modifier: Modifier) {
    if (androidx.compose.ui.platform.LocalInspectionMode.current || LocalFakeThumbs.current) { LocalStage.current(scene, modifier); return }
    val c = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(scene) { Thumbs.want(c, scene) }
    val b = Thumbs.pictures[scene]
    if (b != null) Image(b.asImageBitmap(), null, modifier)
    else Box(modifier, contentAlignment = Alignment.Center) { Icon(painterResource(fallback), null, tint = StageLook.soft) }
}
val LocalFakeThumbs = staticCompositionLocalOf { false }

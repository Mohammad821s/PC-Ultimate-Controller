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
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

/** This phone as the PC's camera: opening it turns the camera on; leaving it keeps the camera on until "Turn off". */
class CameraActivity : ComponentActivity() {
    private var texture: SurfaceTexture? = null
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
                CameraScreen(
                    onBack = { finish() },
                    onStop = { if (CamState.on) { CameraService.stop(this); finish() } else begin() },
                    onChange = { CameraService.instance?.change(it) },
                    onZoom = { CameraService.instance?.zoom(it) },
                    onLight = { CameraService.instance?.light(it) },
                ) { Preview(it) }
            }
        }
        if (Prefs.host(this).isBlank() && Prefs.roomId(this).isBlank()) {
            Toast.makeText(this, "Set up your PC first", Toast.LENGTH_LONG).show()
            finish()
        } else if (CameraService.allowed(this)) begin() else ask.launch(Manifest.permission.CAMERA)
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
    preview: @Composable (Modifier) -> Unit,
) {
    val s = CamState.settings
    Column(
        Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            preview(Modifier.aspectRatio(CamState.height / CamState.width.toFloat(), matchHeightConstraintsFirst = true).clip(RoundedCornerShape(22.dp)))
        }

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

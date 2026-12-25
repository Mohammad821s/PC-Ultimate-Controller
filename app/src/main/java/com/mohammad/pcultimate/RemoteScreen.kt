package com.mohammad.pcultimate

import android.content.Context
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

object RemotePrefs {
    private fun p(c: Context) = c.getSharedPreferences("remote", Context.MODE_PRIVATE)
    fun speed(c: Context) = p(c).getFloat("speed", 1f)
    fun saveSpeed(c: Context, v: Float) = p(c).edit().putFloat("speed", v).apply()
}

/** The phone as a TV remote: the pointer goes where its top points while the button below is held. */
@Composable
fun RemoteScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val view = LocalView.current
    var speed by remember { mutableFloatStateOf(RemotePrefs.speed(ctx)) }
    val air = remember { AirMouse(ctx) { x, y -> PcClient.move(x, y) } }
    LaunchedEffect(speed) { air.aim.speed = speed }
    fun tick(strong: Boolean = false) { if (AppSettings.haptics) view.performHapticFeedback(if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.KEYBOARD_TAP) }

    // the gyroscope runs only while this can be seen, and the display stays on
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) air.start() else if (e == Lifecycle.Event.ON_PAUSE) air.stop() }
        owner.lifecycle.addObserver(o)
        view.keepScreenOn = true
        onDispose { owner.lifecycle.removeObserver(o); air.stop(); view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back", onClick = onBack)
            Column(Modifier.weight(1f)) {
                Text("Remote", style = MaterialTheme.typography.titleLarge)
                Text(if (PcState.connected) PcState.pcName else PcState.status, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
        }
        Column(Modifier.weight(1f).widthIn(max = 460.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.Bottom)) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                OkButton(
                    onDown = { air.rest(60_000); tick() },
                    onUp = { air.rest(140) },
                    onClick = { PcClient.click("left") },
                    onHold = { tick(true); PcClient.click("right") })
            }
            if (air.available) PointButton(
                onDown = { air.pointing = true; tick() },
                onUp = { ms ->
                    air.pointing = false
                    // a tap, not aiming: back to the middle of the screen
                    if (ms < TAP_MS && air.travelled < 60) { tick(); PcClient.sendRaw(JSONObject().put("t", "center")) }
                })
            else Text("This phone has no gyroscope, so it can't aim. Use the touchpad instead.", textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            if (air.available) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cs.surface).padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row { Text("Aiming speed", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(String.format(Locale.US, "%.1fx", speed), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
                Slider(speed, { speed = (it * 10).roundToInt() / 10f }, Modifier.height(40.dp).semantics { contentDescription = "Aiming speed" }, valueRange = 0.3f..3f,
                    onValueChangeFinished = { RemotePrefs.saveSpeed(ctx, speed) }, colors = SliderDefaults.colors(inactiveTrackColor = cs.surfaceContainerHighest))
            }
        }
    }
}

private const val TAP_MS = 220L
private const val LONG_MS = 450L

/** Click on release, right click when held. The pointer rests from the first touch, so the push doesn't move it. */
@Composable
private fun OkButton(onDown: () -> Unit, onUp: () -> Unit, onClick: () -> Unit, onHold: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier.size(172.dp).clip(CircleShape).background(if (pressed) cs.primary else cs.primaryContainer)
            .semantics { role = Role.Button; contentDescription = "OK, click. Hold for right click"; onClick { onClick(); true }; onLongClick { onHold(); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true; onDown()
                    try {
                        val up = try { withTimeout(LONG_MS) { waitForUpOrCancellation() } } catch (_: PointerEventTimeoutCancellationException) {
                            onHold(); waitForUpOrCancellation(); null
                        }
                        if (up != null) { up.consume(); onClick() }
                    } finally { pressed = false; onUp() }
                }
            }, contentAlignment = Alignment.Center
    ) { Text("OK", style = MaterialTheme.typography.displaySmall, color = if (pressed) cs.onPrimary else cs.onSurface) }
}

/** Held: the pointer follows the phone. [onUp] gets how long it was held. */
@Composable
private fun PointButton(onDown: () -> Unit, onUp: (Long) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var held by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(34.dp)).background(if (held) cs.primary else cs.surfaceContainerHighest)
            .semantics { role = Role.Button; contentDescription = "Hold to point. Tap to bring the pointer to the middle" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(); d.consume()
                    held = true; onDown()
                    var last = d.uptimeMillis
                    try {
                        // the thumb may slide while aiming; only lifting it ends this
                        do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; last = e.changes.maxOf { it.uptimeMillis } } while (e.changes.any { it.id == d.id && it.pressed })
                    } finally { held = false; onUp(last - d.uptimeMillis) }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
    ) {
        val on = if (held) cs.onPrimary else cs.onSurface
        Icon(painterResource(R.drawable.ic_remote), null, Modifier.size(26.dp), tint = on)
        Text(if (held) "Aim with the top of the phone" else "Hold to point", style = MaterialTheme.typography.titleMedium, color = on)
        if (!held) Text("Tap to bring the pointer to the middle", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

package com.mohammad.pcultimate

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Shuts the PC down from the home screen. The first tap turns it into a red "Shut down?", the
 * second one does it, and it stays a "Cancel" until the PC goes. Hold it for the other choices.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PowerButton() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val going = PcPower.going
    val armed = PcPower.armed
    val hot = going.isNotEmpty() || armed.isNotEmpty()
    val label = when {
        going.isNotEmpty() -> "Cancel"
        armed == "restart" -> "Restart?"
        armed.isNotEmpty() -> "Shut down?"
        else -> null
    }
    val ease = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    val bg by animateColorAsState(if (hot) Color(WidgetPalette.DANGER) else cs.surface, tween(160, easing = ease), label = "power")
    Box {
        Row(
            Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(bg)
                .combinedClickable(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        PcPower.tap(ctx, armed.ifEmpty { "shutdown" })
                    },
                    onLongClick = { menu = true }, onLongClickLabel = "Restart, sleep and more")
                .animateContentSize(tween(180, easing = ease))
                .padding(horizontal = 12.dp)
                .semantics { contentDescription = label ?: "Shut down the PC" },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(if (going.isNotEmpty()) R.drawable.ic_close else R.drawable.ic_power), null,
                Modifier.size(20.dp), tint = if (hot) Color.White else Color(WidgetPalette.readable(WidgetPalette.DANGER, cs.surface.luminanceIsDark())))
            if (label != null) {
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1, softWrap = false)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ((if (PcState.canMonitor) listOf("monitor_off", "monitor_on") else listOf("screen_off")) + listOf("lock", "sleep", "restart")).forEach { id ->
                val a = WidgetActions[id]!!
                DropdownMenuItem(
                    text = { Text(a.label) },
                    leadingIcon = { Icon(painterResource(a.icon), null, Modifier.size(20.dp)) },
                    // choosing it from a menu is already two deliberate steps
                    onClick = { menu = false; PcPower.tap(ctx, id, confirm = false) }
                )
            }
        }
    }
}

private fun Color.luminanceIsDark() = red * 0.299f + green * 0.587f + blue * 0.114f < 0.5f

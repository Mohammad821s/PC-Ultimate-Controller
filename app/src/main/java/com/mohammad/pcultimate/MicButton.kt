package com.mohammad.pcultimate

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

internal val MicRed = Color(0xFFD93A3F)

internal val MicState.label get() = if (on) "Turn the PC microphone off" else "Use this phone as the PC microphone"

/** Turns the mic on or off, asking for the permission the first time. */
@Composable
internal fun rememberMicToggle(): () -> Unit {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) MicService.toggle(ctx)
    }
    return {
        if (MicState.on || MicService.allowed(ctx)) MicService.toggle(ctx)
        else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}

/** Opens the camera screen; red while the PC can see this phone's camera. */
@Composable
internal fun CameraButton() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Button(
        onClick = { ctx.startActivity(android.content.Intent(ctx, CameraActivity::class.java)) },
        modifier = Modifier.size(52.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (CamState.on) MicRed else cs.surface,
            contentColor = if (CamState.on) Color.White else cs.onSurface
        )
    ) {
        Icon(painterResource(R.drawable.ic_camera), if (CamState.on) "PC camera, on" else "Use this phone as the PC camera", Modifier.size(20.dp))
    }
}

/** Red while the phone's voice is going to the PC. */
@Composable
internal fun MicButton() {
    val cs = MaterialTheme.colorScheme
    Button(
        onClick = rememberMicToggle(),
        modifier = Modifier.size(52.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (MicState.on) MicRed else cs.surface,
            contentColor = if (MicState.on) Color.White else cs.onSurface
        )
    ) {
        Icon(painterResource(R.drawable.ic_mic), MicState.label, Modifier.size(20.dp))
    }
}

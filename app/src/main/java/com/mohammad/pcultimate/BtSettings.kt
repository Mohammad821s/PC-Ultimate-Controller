package com.mohammad.pcultimate

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Bluetooth mode: the phone becomes a real keyboard and mouse for a Mac, a PC, an iPad or a TV,
 * with nothing installed on it. Used when there's no network or no PC app, and at the login screen.
 */
@Composable
internal fun BluetoothSection() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val askPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) BtHid.setEnabled(ctx, true)
    }
    val makeVisible = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    Section("Bluetooth keyboard and mouse") {
        ToggleRow(
            "Bluetooth mode",
            "Your phone becomes a real keyboard and touchpad. Works on a Mac, PC, iPad or TV with nothing to install, even at the login screen.",
            BtHid.enabled
        ) { on ->
            if (!on) BtHid.setEnabled(ctx, false)
            else if (BtHid.hasPermissions(ctx)) BtHid.setEnabled(ctx, true)
            else askPerms.launch(BtHid.permissions())
        }
        if (!BtHid.enabled) return@Section

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (BtHid.connected) Color(0xFF3FCF8E) else Color(0xFFE5A23B)))
            Text(BtHid.status, style = MaterialTheme.typography.bodyMedium)
        }

        if (BtHid.connected) {
            Button(
                onClick = { BtHid.disconnect() }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface)
            ) { Text("Disconnect ${BtHid.hostName}") }
            return@Section
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { BtHid.search() }, enabled = BtHid.ready && !BtHid.searching,
                modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)
            ) { Text(if (BtHid.searching) "Searching…" else "Find computers") }
            Button(
                onClick = {
                    makeVisible.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
                },
                enabled = BtHid.ready, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface)
            ) { Text("Make phone visible") }
        }
        Text(
            "On a Mac: open System Settings, then Bluetooth, and keep it open while you search. " +
                "Or tap Make phone visible and pick this phone in the computer's Bluetooth list.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )

        for (p in BtHid.peers) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh)
                    .combinedClickableCompat { BtHid.connectTo(p.address) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOfNotNull(if (p.computer) "Computer" else null, if (p.paired) "Paired" else null).joinToString(" · ")
                            .ifBlank { "Device" },
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                    )
                }
                Text("Connect", style = MaterialTheme.typography.labelLarge, color = cs.primary)
            }
        }
    }
}

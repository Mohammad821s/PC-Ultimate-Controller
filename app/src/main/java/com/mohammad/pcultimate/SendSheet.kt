package com.mohammad.pcultimate

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Opens "Send to PC"; a ring shows how far a sending has got. */
@Composable
internal fun SendButton() {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val p = SendState.progress
    Button(
        onClick = { open = true },
        modifier = Modifier.size(52.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(containerColor = cs.surface, contentColor = cs.onSurface)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_send), "Send to PC", Modifier.size(if (p != null) 15.dp else 20.dp))
            if (p != null) {
                if (p.total > 0 && !p.waiting) CircularProgressIndicator({ p.fraction }, Modifier.size(34.dp), strokeWidth = 3.dp)
                else CircularProgressIndicator(Modifier.size(34.dp), strokeWidth = 3.dp)
            }
        }
    }
    if (open) SendSheet { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SendSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) { SendPanel() }
}

@Composable
internal fun SendPanel() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("pc", Context.MODE_PRIVATE) }
    var paste by remember { mutableStateOf(prefs.getBoolean("send_paste", true)) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { SendService.send(ctx, it, paste) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { SendService.send(ctx, it, paste) }
    val kind = PhoneClip.kind(ctx)

    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Send to PC", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
        Status()
        Choice(R.drawable.ic_paste, "Paste what's copied", if (kind.isEmpty()) "Copy something on this phone first" else "$kind copied on this phone", main = true) { PhoneClip.paste(ctx) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Choice(R.drawable.ic_photo, "Photos", "And videos", Modifier.weight(1f)) {
                photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            }
            Choice(R.drawable.ic_file, "Files", "Any type or size", Modifier.weight(1f)) { files.launch(arrayOf("*/*")) }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .toggleable(paste, role = Role.Switch) { paste = it; prefs.edit().putBoolean("send_paste", it).apply() }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Paste when they arrive", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                Text("Goes where the cursor is on your PC, if sending takes under a minute. Files are always saved in Downloads.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Switch(checked = paste, onCheckedChange = null)
        }
    }
}

/** What is being sent, or how the last one ended. */
@Composable
private fun Status() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val p = SendState.progress
    val r = SendState.result
    if (p == null && r == null) return
    val bad = p == null && r?.error?.isNotEmpty() == true
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (bad) cs.errorContainer else cs.surfaceContainerHigh)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val fg = if (bad) cs.onErrorContainer else cs.onSurface
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (p != null) (if (p.waiting) "Waiting for your PC" else if (p.count > 1) "Sending ${p.index} of ${p.count}" else "Sending ${p.name.ifBlank { "to your PC" }}")
                    else SendService.resultTitle(r!!),
                    style = MaterialTheme.typography.titleSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (p != null) (if (p.waiting) "It continues by itself when the PC is back" else SendService.progressText(p)) else SendService.resultText(r!!),
                    style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f)
                )
            }
            if (p != null) TextButton(onClick = { SendService.cancel(ctx) }) { Text("Cancel") }
            else if (r!!.clipboard && !r.pasted) TextButton(onClick = { PcClient.pasteNow() }) { Text("Paste now") }
        }
        if (p != null) {
            if (p.total > 0 && !p.waiting) LinearProgressIndicator({ p.fraction }, Modifier.fillMaxWidth().padding(end = 8.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp))
        }
    }
}

@Composable
private fun Choice(icon: Int, title: String, note: String, modifier: Modifier = Modifier, main: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val fg = if (main) cs.onPrimaryContainer else cs.onSurface
    Row(
        modifier.fillMaxWidth().heightIn(min = 68.dp).clip(RoundedCornerShape(18.dp))
            .background(if (main) cs.primaryContainer else cs.surfaceContainerHigh)
            .combinedClickableCompat(onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = fg)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = fg)
            Text(note, style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f))
        }
    }
}

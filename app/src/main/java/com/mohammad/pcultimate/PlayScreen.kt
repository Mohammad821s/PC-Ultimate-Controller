package com.mohammad.pcultimate

import android.app.Activity
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Play the PC's games here: one button, what to open, and how the picture should be. */
@Composable
fun PlayScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(StreamPrefs.load(ctx)) }
    fun set(v: StreamSettings) { s = v; StreamPrefs.save(ctx, v) }
    LaunchedEffect(Unit) { PcPlay.load(ctx) }

    Column(
        Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back", onClick = onBack)
            Text("Play", style = MaterialTheme.typography.titleLarge)
        }
        val start: @Composable ColumnScope.() -> Unit = {
            StartCard { (ctx as? Activity)?.let { PcPlay.start(it) } }
            if (PcState.connected && PcState.canMonitor) MonitorCard()
        }
        val options: @Composable ColumnScope.() -> Unit = { PictureSection(s, ::set); SoundSection(s, ::set); ControlSection(s, ::set)
            TouchSection(s, ::set); ButtonsSection(s, ::set); MoreSection(s, ::set) }
        if (wide()) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = start)
            Column(Modifier.weight(1.15f).verticalScroll(rememberScrollState()).padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = options)
        } else Column(Modifier.weight(1f).widthIn(max = PAGE_MAX).verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) { start(); options() }
    }
}

@Composable
private fun StartCard(onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Surface(color = cs.primaryContainer, shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.fillMaxWidth().animateContentSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(Prefs.pcName(ctx).ifBlank { "Your PC" }, style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                Text(
                    when {
                        PcState.connected -> if (PcClient.viaRemote) "On, and you're away from home" else "On, same network"
                        PcWaker.linked -> "Not connected. Play turns it on first"
                        else -> "Not connected"
                    }, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            if (PcPlay.apps.size > 1) Choices(PcPlay.apps.take(4).map { it to it }, PcPlay.app) { PcPlay.choose(ctx, it) }
            if (PcPlay.busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text(PcPlay.note, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                    TextButton(onClick = { PcPlay.cancel() }) { Text("Cancel") }
                }
                if (PcPlay.pin.isNotEmpty()) Text(PcPlay.pin, fontSize = 44.sp, letterSpacing = 8.sp, fontFamily = Manrope,
                    fontWeight = FontWeight.ExtraBold, color = cs.onSurface)
            } else {
                Button(onClick = onPlay, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(18.dp)) {
                    Icon(painterResource(R.drawable.ic_game), null, Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Play", style = MaterialTheme.typography.titleMedium)
                }
                if (PcPlay.step == PcPlay.Step.FAILED) Text(PcPlay.note, style = MaterialTheme.typography.bodyMedium, color = cs.error)
                else if (!PcPlay.paired(ctx)) Text("The first time, your PC asks for your Sunshine user name and password.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MonitorCard() = Section("PC monitor") {
    val ctx = LocalContext.current
    Text("Off keeps the PC running with a dark monitor. Moving the mouse doesn't turn it back on.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(false to "Turn off", true to "Turn on").forEach { (on, label) ->
            FilledTonalButton(onClick = { PcMonitor.set(ctx, on) }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(painterResource(if (on) R.drawable.ic_screen else R.drawable.ic_screen_off), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp)); Text(label)
            }
        }
    }
}

@Composable
private fun PictureSection(s: StreamSettings, set: (StreamSettings) -> Unit) = Section("Picture") {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val (w, h) = StreamPrefs.size(ctx, s.height)
    Label("Resolution", "$w × $h")
    Choices(listOf("360" to "360p", "480" to "480p", "720" to "720p", "1080" to "1080p"), s.height) { set(s.copy(height = it)) }
    Choices(listOf("1440" to "1440p", "2160" to "4K", "native" to "This screen"), s.height) { set(s.copy(height = it)) }
    ToggleRow("Fill the screen", "Stretches the picture to the edges", s.stretch) { set(s.copy(stretch = it)) }
    Label("Frames per second", "${s.fps}")
    val rates = if (s.allFps) StreamPrefs.ALL_FPS else (StreamPrefs.fpsChoices(ctx) + s.fps).distinct().sorted()
    Choices(rates.map { "$it" to "$it" }, "${s.fps}") { set(s.copy(fps = it.toInt())) }
    ToggleRow("Show every frame rate", "Also the ones this screen can't show. Can stutter", s.allFps) { set(s.copy(allFps = it)) }
    val auto = StreamPrefs.autoMbps(w, h, s.fps)
    val now = if (s.mbps > 0) s.mbps else auto
    Label("Bitrate", if (s.mbps > 0) "$now Mbps" else "Automatic, $now Mbps")
    Slider(value = now.toFloat().coerceIn(1f, 150f), valueRange = 1f..150f, onValueChange = { set(s.copy(mbps = it.roundToInt())) })
    Text(String.format(java.util.Locale.US, "Uses about %.1f GB an hour. Away from home, 1080p at 60 with 15 Mbps is a good start.", now * 0.45f),
        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    if (s.mbps > 0) TextButton(onClick = { set(s.copy(mbps = 0)) }) { Text("Set automatically") }
    Label("Delay or smoothness", "")
    Choices(listOf("latency" to "Fastest", "balanced" to "Balanced", "cap-fps" to "Even", "smoothness" to "Smoothest"), s.pacing) { set(s.copy(pacing = it)) }
    Text(when (s.pacing) {
        "balanced" -> "Evens out the frames and adds a little delay."
        "cap-fps" -> "Balanced, with the frame rate held just under the screen's."
        "smoothness" -> "The smoothest picture, with the most delay."
        else -> "The least delay. Best for games."
    }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    Label("Video format", "")
    Choices(listOf("auto" to "Auto", "h264" to "H.264", "hevc" to "HEVC", "av1" to "AV1"), s.codec) { set(s.copy(codec = it)) }
    ToggleRow("HDR", "Only when the PC's monitor and this screen both have it", s.hdr) { set(s.copy(hdr = it)) }
    ToggleRow("Full color range", "Turn off if dark or bright areas lose detail", s.fullRange) { set(s.copy(fullRange = it)) }
    ToggleRow("Let the screen slow down", "Saves battery and adds a little delay", s.lowerRefresh) { set(s.copy(lowerRefresh = it)) }
}

@Composable
private fun SoundSection(s: StreamSettings, set: (StreamSettings) -> Unit) = Section("Sound") {
    Label("Speakers", "")
    Choices(listOf("2" to "Stereo", "51" to "5.1", "71" to "7.1"), s.audio) { set(s.copy(audio = it)) }
    ToggleRow("Sound on the PC too", "Keeps the PC's own speakers on", s.pcSound) { set(s.copy(pcSound = it)) }
    ToggleRow("Use this device's equalizer", "Can delay the sound a little", s.equalizer) { set(s.copy(equalizer = it)) }
}

@Composable
private fun ControlSection(s: StreamSettings, set: (StreamSettings) -> Unit) = Section("Controller") {
    Text("A controller connected by Bluetooth or USB works by itself, vibration included.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Percent("Stick dead zone", s.deadzone, 20) { set(s.copy(deadzone = it)) }
    ToggleRow("Swap A and B, X and Y", "For controllers with Nintendo's layout", s.swapAB) { set(s.copy(swapAB = it)) }
    ToggleRow("Vibrate this device", "When the controller can't vibrate itself", s.rumblePhone) { set(s.copy(rumblePhone = it)) }
    if (s.rumblePhone) Percent("Vibration strength", s.rumbleStrength, 200) { set(s.copy(rumbleStrength = it)) }
    ToggleRow("Controller as a mouse", "Hold Start to switch to it and back", s.padMouse) { set(s.copy(padMouse = it)) }
    if (s.padMouse) {
        Label("Stick that scrolls", "")
        Choices(listOf("right" to "Right", "left" to "Left", "none" to "None"), s.scrollStick) { set(s.copy(scrollStick = it)) }
    }
    ToggleRow("Controller touchpad moves the mouse", "Even when the game could use the touchpad", s.padTouchMouse) { set(s.copy(padTouchMouse = it)) }
    ToggleRow("Motion sensors", "For games that use the controller's tilt", s.motion) { set(s.copy(motion = it)) }
    ToggleRow("Use this device's motion", "When the controller has no sensors. The PC may see a PlayStation controller", s.motionPhone) { set(s.copy(motionPhone = it)) }
    ToggleRow("Find controllers by itself", "Off tells the PC one is always connected", s.autoPads) { set(s.copy(autoPads = it)) }
    ToggleRow("Built-in driver for USB controllers", "For Xbox controllers this device doesn't know", s.usbDriver) { set(s.copy(usbDriver = it)) }
    if (s.usbDriver) ToggleRow("Use it for every USB controller", "Even those this device knows", s.usbAll) { set(s.copy(usbAll = it)) }
}

@Composable
private fun TouchSection(s: StreamSettings, set: (StreamSettings) -> Unit) = Section("Touch and mouse") {
    Label("Touching the screen", "")
    Choices(listOf("pad" to "Moves the pointer", "touch" to "Clicks there"), s.touch) { set(s.copy(touch = it)) }
    ToggleRow("Mouse for desktop work", "Feels more natural outside games. Many games don't work with it", s.desktopMouse) { set(s.copy(desktopMouse = it)) }
    ToggleRow("Back and forward mouse buttons", "Can break right click on some devices", s.mouseNav) { set(s.copy(mouseNav = it)) }
}

@Composable
private fun ButtonsSection(s: StreamSettings, set: (StreamSettings) -> Unit) = Section("Buttons on the screen") {
    val ctx = LocalContext.current
    ToggleRow("Show them", "A controller drawn over the game", s.buttons) { set(s.copy(buttons = it)) }
    if (s.buttons) {
        Percent("Opacity", s.opacity, 100) { set(s.copy(opacity = it)) }
        ToggleRow("Vibrate", "When the game vibrates the controller", s.buttonsVibrate) { set(s.copy(buttonsVibrate = it)) }
        ToggleRow("Only L3 and R3", "For controllers without them", s.onlySticks) { set(s.copy(onlySticks = it)) }
        ToggleRow("Guide button", "The Xbox button in the middle", s.guide) { set(s.copy(guide = it)) }
        Text("While playing, tap the gear in the corner to move the buttons, and again to resize them.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        var done by remember { mutableStateOf(false) }
        TextButton(onClick = { StreamPrefs.resetButtons(ctx); done = true }, enabled = !done) { Text(if (done) "Buttons are back in place" else "Put the buttons back in place") }
    }
}

@Composable
private fun MoreSection(s: StreamSettings, set: (StreamSettings) -> Unit) = Section("More") {
    val ctx = LocalContext.current
    Label("Numbers while playing", "")
    Choices(listOf("off" to "Off", "line" to "One line", "full" to "Everything"), s.stats) { set(s.copy(stats = it)) }
    ToggleRow("Delay after playing", "Shows the average when you end", s.latencyAfter) { set(s.copy(latencyAfter = it)) }
    ToggleRow("Keep a small picture", "The game stays in a corner when you open another app", s.pip) { set(s.copy(pip = it)) }
    ToggleRow("Hide connection warnings", "No message when the network gets weak", s.noWarnings) { set(s.copy(noWarnings = it)) }
    ToggleRow("PC may change game settings", "Lets the PC adjust games for streaming", s.gameSettings) { set(s.copy(gameSettings = it)) }
    if (PcPlay.paired(ctx)) {
        var asked by remember { mutableStateOf(false) }
        TextButton(onClick = { if (asked) { PcPlay.forget(ctx); asked = false } else asked = true }) {
            Text(if (asked) "Tap again to link with Sunshine from the start" else "Link with Sunshine again")
        }
    }
}

@Composable
private fun Percent(name: String, value: Int, max: Int, onChange: (Int) -> Unit) = Column {
    Label(name, "$value%")
    Slider(value = value.toFloat(), valueRange = 0f..max.toFloat(), onValueChange = { onChange(it.roundToInt()) })
}

@Composable
private fun Label(name: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

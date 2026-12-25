package com.mohammad.pcultimate

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Ease = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/** Arabic and English each run their own way, whatever the phone's language is. */
private val TextStyle.free get() = copy(textDirection = TextDirection.Content)

/** On the home screen: tap, then say what the PC should do. */
@Composable
internal fun VoiceButton() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(cs.primaryContainer)
            .combinedClickableCompat { VoiceTalk.open(ctx) }.padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(painterResource(R.drawable.ic_voice), null, Modifier.size(22.dp), tint = cs.onPrimaryContainer)
        Text("Say a command", style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer)
    }
}

/** One of a few, side by side. */
@Composable
internal fun Choices(list: List<Pair<String, String>>, now: String, onPick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh).padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        list.forEach { (key, label) ->
            val on = key == now
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(11.dp)).background(if (on) cs.primary else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onPick(key) }, contentAlignment = Alignment.Center
            ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimary else cs.onSurface, maxLines = 1) }
        }
    }
}

// ================================================================ the listening sheet

@Composable
internal fun VoiceSheet(onAgain: () -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val up by produceState(false) { value = true }
    val shade by animateFloatAsState(if (up) 1f else 0f, tween(200, easing = Ease), label = "shade")
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f * shade))
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onClose),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().offset(y = ((1f - shade) * 40).dp).clickable(remember { MutableInteractionSource() }, null) {},
            color = cs.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) { VoicePanel(onAgain, onClose) }
    }
}

@Composable
internal fun VoicePanel(onAgain: () -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val p = VoiceTalk.phase
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().animateContentSize(tween(220, easing = Ease)).padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when (p) {
                        VoiceTalk.Phase.IDLE, VoiceTalk.Phase.LISTENING -> "Listening"
                        VoiceTalk.Phase.CONNECTING -> "Connecting to your PC"
                        VoiceTalk.Phase.WORKING -> "One moment"
                        VoiceTalk.Phase.THINKING -> "Working it out"
                        VoiceTalk.Phase.ASKING -> "Are you sure?"
                        VoiceTalk.Phase.DONE -> if (VoiceTalk.steps.isEmpty()) "Cancelled" else "Done"
                        VoiceTalk.Phase.FAILED -> when (VoiceTalk.why) { "game" -> "The AI is resting"; "nothing" -> "Nothing heard"; "missing" -> "Not found on your PC"; "unknown" -> "Not understood"; else -> "It didn't work" }
                    }, style = MaterialTheme.typography.titleLarge, color = cs.onSurface
                )
                val note = when (p) {
                    VoiceTalk.Phase.LISTENING, VoiceTalk.Phase.IDLE -> if (VoiceTalk.byPhone) (if (VoicePc.game.isNotEmpty()) "This phone listens while ${VoicePc.game} runs" else "This phone listens") else "Your PC listens"
                    VoiceTalk.Phase.THINKING -> if (VoiceTalk.waking) "Waking the AI on your PC. The next one is quicker" else "The AI on your PC is reading it"
                    VoiceTalk.Phase.DONE -> if (VoiceTalk.byAi) "Understood by the AI on your PC" else ""
                    VoiceTalk.Phase.FAILED -> when (VoiceTalk.why) {
                        "phone" -> VoiceTalk.answer
                        "game" -> "It stays off while ${VoicePc.game.ifBlank { "a game" }} runs. Simple commands still work."
                        "unknown" -> "Try it in other words"
                        "error" -> "Something went wrong on your PC"
                        else -> ""
                    }
                    else -> ""
                }
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            IconTile(R.drawable.ic_close, "Close", onClick = onClose)
        }

        if (VoiceTalk.heard.isNotBlank()) Text(VoiceTalk.heard, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall.free, color = cs.onSurface, maxLines = 4, overflow = TextOverflow.Ellipsis)

        if (VoiceTalk.steps.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VoiceTalk.steps.forEach { s ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (p == VoiceTalk.Phase.DONE) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = cs.primary)
                    else Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(7.dp).clip(CircleShape).background(cs.onSurfaceVariant)) }
                    Text(s, style = MaterialTheme.typography.bodyLarge.free, color = cs.onSurface)
                }
            }
        }

        when (p) {
            VoiceTalk.Phase.IDLE, VoiceTalk.Phase.LISTENING, VoiceTalk.Phase.CONNECTING -> {
                Bars(if (p == VoiceTalk.Phase.LISTENING) VoiceTalk.level else 0f)
                if (p == VoiceTalk.Phase.LISTENING) Wide("Finished talking", main = false) { VoiceTalk.finish() }
            }
            VoiceTalk.Phase.WORKING, VoiceTalk.Phase.THINKING -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            VoiceTalk.Phase.ASKING -> {
                Text("Say yes or no, or tap.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Wide("No", Modifier.weight(1f), main = false) { VoiceTalk.yes(false) }
                    Wide("Yes", Modifier.weight(1f), danger = true) { VoiceTalk.yes(true) }
                }
            }
            VoiceTalk.Phase.DONE, VoiceTalk.Phase.FAILED -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p == VoiceTalk.Phase.DONE && VoiceTalk.byAi)
                    Wide(if (VoiceTalk.saved) "Remembered" else "Remember this", Modifier.weight(1f), main = false, enabled = !VoiceTalk.saved) { VoiceTalk.remember() }
                if (p == VoiceTalk.Phase.FAILED && VoiceTalk.why == "game")
                    Wide("Use the AI once", Modifier.weight(1f), main = false) { VoiceTalk.useAi() }
                Wide(if (p == VoiceTalk.Phase.DONE) "Say another" else "Try again", Modifier.weight(1f)) { onAgain() }
            }
        }
        if (p == VoiceTalk.Phase.FAILED && VoiceTalk.why in listOf("unknown", "nothing")) Examples { VoiceTalk.type(ctx, it) }
    }
}

/** Nine bars that move with the voice. Still when nobody speaks: the title says what is going on. */
@Composable
private fun Bars(level: Float) {
    val cs = MaterialTheme.colorScheme
    val shape = remember { listOf(0.35f, 0.55f, 0.75f, 0.9f, 1f, 0.85f, 0.7f, 0.5f, 0.3f) }
    Row(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = "Microphone on" }, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        shape.forEachIndexed { i, s ->
            val h by animateFloatAsState(0.12f + 0.88f * (level * 1.5f).coerceAtMost(1f) * s, tween(90 + 12 * kotlin.math.abs(4 - i)), label = "bar")
            Box(Modifier.width(8.dp).fillMaxHeight(h).clip(CircleShape).background(cs.primary))
        }
    }
}

@Composable
private fun Wide(label: String, modifier: Modifier = Modifier, main: Boolean = true, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 10.dp),
        colors = if (danger) ButtonDefaults.buttonColors(containerColor = MicRed, contentColor = Color.White)
        else if (main) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface)
    ) { Text(label, maxLines = 1, softWrap = false) }
}

private val SAY_AR = listOf("افتح يوتيوب وكبّر الشاشة", "علّي الصوت", "رجّع عشر ثواني", "دوّر على ... بيوتيوب", "اكتب ...", "طفّي الشاشة")
private val SAY_EN = listOf("Open YouTube, then full screen", "Turn the volume up", "Go back 30 seconds", "Search YouTube for ...", "Type ...", "Turn off the screen")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Examples(onPick: ((String) -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Things you can say", style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (VoicePrefs.lang == "en") SAY_EN else SAY_AR).forEach { s ->
                val whole = "..." !in s
                Chip(s, dim = !whole || onPick == null, onClick = if (whole && onPick != null) ({ onPick(s) }) else null)
            }
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean = false, dim: Boolean = false, onClick: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.heightIn(min = 44.dp).clip(shape).background(if (on) cs.primary else if (dim) Color.Transparent else cs.surfaceContainerHigh)
            .then(if (dim) Modifier.border(1.dp, cs.outlineVariant, shape) else Modifier)
            .then(if (onClick != null) Modifier.combinedClickableCompat(onClick) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, style = MaterialTheme.typography.labelLarge.free, color = if (on) cs.onPrimary else if (dim) cs.onSurfaceVariant else cs.onSurface) }
}

// ================================================================ settings

@Composable
internal fun VoiceScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<VoicePhrase?>(null) }
    LaunchedEffect(PcState.connected, PcState.canVoice) { VoicePrefs.load(ctx); if (PcState.connected && PcState.canVoice) VoicePc.ask() }
    val e = editing
    if (e != null) { PhraseEditor(e) { editing = null }; return }
    Page("Voice commands", onBack) {
        if (!PcState.connected || !PcState.canVoice) Section("Your PC") {
            Text(if (!PcState.connected) "Connect to your PC to see its part of the voice commands." else "Update the app on your PC to use voice commands.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        Section("Language you speak") {
            Choices(listOf("ar" to "Arabic", "en" to "English", "auto" to "Both"), VoicePrefs.lang) { VoicePrefs.lang = it; VoicePrefs.save(ctx) }
            if (VoicePrefs.lang == "auto") Text("One language alone is heard more exactly. English names inside Arabic work with Arabic too.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Section("Answer") {
            Choices(listOf("voice" to "Voice", "buzz" to "Vibrate", "silent" to "Silent"), VoicePrefs.answer) { VoicePrefs.answer = it; VoicePrefs.save(ctx) }
            Text("The voice is this phone's own. Change it in the phone's text-to-speech settings.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        if (PcState.connected && PcState.canVoice) {
            AiSection()
            PhrasesSection { editing = it }
        }
        Section("Who listens") {
            Choices(listOf("auto" to "Best one", "phone" to "This phone"), VoicePrefs.by) { VoicePrefs.by = it; VoicePrefs.save(ctx) }
            Text(if (VoicePrefs.by == "auto") "Your PC when its AI is ready and no game is running, else this phone." else "The phone's own speech recognition. It may need the internet.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Surface(color = cs.surface, shape = RoundedCornerShape(22.dp)) { Box(Modifier.fillMaxWidth().padding(16.dp)) { Examples(null) } }
    }
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding().page().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_arrow_back, "Back", onClick = onBack)
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiSection() = Section("AI on your PC") {
    val cs = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    val working = VoicePc.setup
    when {
        working != null -> {
            Text(working, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator({ VoicePc.setupDone }, Modifier.fillMaxWidth())
            Text("${(VoicePc.setupDone * 100).toInt()}%. You can leave this page; it goes on by itself.", style = small, color = cs.onSurfaceVariant)
        }
        VoicePc.ready -> {
            ToggleRow("Understand free sentences", "Hears you with Whisper and works out what your words alone don't say. Everything stays on your PC.", VoicePc.ai) { VoicePc.turn(it) }
            if (VoicePc.ai) {
                Text(if (VoicePc.game.isNotEmpty()) "Resting while ${VoicePc.game} runs. The whole graphics card is free." else "Leaves the graphics card after 2 minutes without a command, and at once when a game starts.",
                    style = small, color = cs.onSurfaceVariant)
                HeavyPrograms()
            }
        }
        VoicePc.why == null -> Text("Checking your PC", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        VoicePc.why!!.isNotEmpty() -> Text("${VoicePc.why}. Simple commands work without it.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        else -> {
            Text("Lets you speak freely and hears Arabic better. It downloads about 8 GB once, costs nothing, and needs ${VoicePc.need.toInt()} GB free while it is set up.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            val fits = VoicePc.drives.filter { it.second >= VoicePc.need }
            var drive by remember(fits) { mutableStateOf(fits.maxByOrNull { it.second }?.first) }
            if (fits.isEmpty()) Text("No drive on your PC has enough free space.", style = MaterialTheme.typography.bodyMedium, color = cs.error)
            else {
                Text("Where to put it", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fits.forEach { (d, free) -> Chip("${d.trimEnd('\\')} ${free.toInt()} GB free", on = d == drive) { drive = d } }
                }
                Wide("Set up") { drive?.let { VoicePc.setUp(it) } }
            }
        }
    }
    if (VoicePc.setupError.isNotEmpty()) Text(VoicePc.setupError, style = small, color = cs.error)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeavyPrograms() {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val picked = VoicePc.heavy + VoicePc.light
    TextButton(onClick = { open = !open; if (open) VoicePc.ask() }, contentPadding = PaddingValues(0.dp)) { Text(if (open) "Close the list" else "Choose which programs count as heavy") }
    if (!open) return
    Text("Games are found by themselves. Tap a program once to make the AI leave for it too, twice to never leave for it.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (picked + VoicePc.openNow.filter { it !in picked }).forEach { n ->
            val name = n.removeSuffix(".exe")
            when (n) {
                in VoicePc.heavy -> Chip("$name: leave", on = true) { VoicePc.setLight(n, true) }
                in VoicePc.light -> Chip("$name: never leave", dim = true) { VoicePc.setLight(n, false) }
                else -> Chip(name) { VoicePc.setHeavy(n, true) }
            }
        }
    }
}

@Composable
private fun PhrasesSection(onEdit: (VoicePhrase) -> Unit) = Section("Your phrases") {
    val cs = MaterialTheme.colorScheme
    if (VoicePc.phrases.isEmpty()) Text("Say one sentence and let it do several things. \"Movie mode\" could open Netflix, go full screen and set the volume.",
        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    VoicePc.phrases.forEach { p ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh).combinedClickableCompat { onEdit(p) }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(p.say.joinToString(" / "), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall.free, color = cs.onSurface)
            Text(p.labels.joinToString(", "), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall.free, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    Wide("New phrase", main = false) { onEdit(VoicePhrase(UUID.randomUUID().toString().take(12), emptyList(), JSONArray())) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhraseEditor(p: VoicePhrase, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var say by remember { mutableStateOf(p.say.joinToString("\n")) }
    var steps by remember { mutableStateOf((0 until p.steps.length()).map { p.steps.getJSONObject(it) }) }
    var more by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler(onBack = onDone)
    LaunchedEffect(Unit) { VoicePc.read = null }
    LaunchedEffect(VoicePc.read) {
        val r = VoicePc.read ?: return@LaunchedEffect
        val a = r.optJSONArray("steps") ?: JSONArray()
        if (a.length() == 0) note = r.optString("lost").let { if (it.isBlank()) "Not a command I know. Try simpler words." else "$it isn't on your PC" }
        else { steps = steps + (0 until a.length()).map { a.getJSONObject(it) }; if (r.optString("s") == more) more = ""; note = "" }
        VoicePc.read = null
    }
    fun add(s: String) { note = ""; VoicePc.wouldDo(s) }
    val known = VoicePc.phrases.any { it.id == p.id }
    Page(if (known) "Edit phrase" else "New phrase", onDone) {
        Section("When I say") {
            OutlinedTextField(say, { say = it }, Modifier.fillMaxWidth(), placeholder = { Text("Movie mode") }, minLines = 1, maxLines = 5, textStyle = MaterialTheme.typography.bodyLarge.free,
                supportingText = { Text("One way of saying it on each line") }, shape = RoundedCornerShape(14.dp))
        }
        Section("Do this, in this order") {
            if (steps.isEmpty()) Text("Nothing yet. Tap something below or write it.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            steps.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${i + 1}", style = MaterialTheme.typography.titleSmall, color = cs.primary, modifier = Modifier.widthIn(min = 16.dp), textAlign = TextAlign.Center)
                    Text(s.optString("label"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.free)
                    IconTile(R.drawable.ic_close, "Remove ${s.optString("label")}") { steps = steps.filterIndexed { n, _ -> n != i } }
                }
            }
            OutlinedTextField(more, { more = it; note = "" }, Modifier.fillMaxWidth(), label = { Text("Write a command") }, placeholder = { Text("open Netflix") }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.free, isError = note.isNotEmpty(), supportingText = if (note.isNotEmpty()) ({ Text(note) }) else null, shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (more.isNotBlank()) add(more) }),
                trailingIcon = { TextButton(onClick = { add(more) }, enabled = more.isNotBlank()) { Text("Add") } })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (PcState.shortcuts.take(6).map { "Open ${it.name}" } + listOf("Full screen", "Play", "Pause", "Volume 50", "Mute", "Go back 30 seconds", "Show desktop", "Turn off the screen", "Lock the computer")).forEach { s ->
                    Chip(s) { add(s) }
                }
            }
        }
        val says = say.lines().map { it.trim() }.filter { it.isNotEmpty() }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Wide("Try it", Modifier.weight(1f), main = false, enabled = steps.isNotEmpty()) { VoicePc.tryOut(JSONArray(steps)) }
            Wide("Save", Modifier.weight(1f), enabled = says.isNotEmpty() && steps.isNotEmpty()) {
                val done = VoicePhrase(p.id, says, JSONArray(steps.map { JSONObject(it.toString()) }))
                VoicePc.savePhrases(if (known) VoicePc.phrases.map { if (it.id == p.id) done else it } else VoicePc.phrases + done)
                onDone()
            }
        }
        if (known) TextButton(onClick = { VoicePc.savePhrases(VoicePc.phrases.filter { it.id != p.id }); onDone() }, Modifier.align(Alignment.CenterHorizontally)) { Text("Delete phrase", color = cs.error) }
    }
}

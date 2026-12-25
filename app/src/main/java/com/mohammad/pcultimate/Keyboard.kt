package com.mohammad.pcultimate

import android.content.Context
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// ==================================================================== key names and characters

/** What a key sends, and what its cap shows: normal, with Shift, and the Arabic letter printed on Arabic keyboards. */
private class KeyDef(val name: String, val label: String, val shifted: String? = null, val arabic: String? = null)

private fun k(name: String, label: String, shifted: String? = null, arabic: String? = null) = KeyDef(name, label, shifted, arabic)
private fun letter(c: Char, arabic: String) = KeyDef(c.toString(), c.toString(), c.uppercase(), arabic)

private val KeyRow1 = listOf(
    k("grave", "`", "~", "ذ"), k("1", "1", "!"), k("2", "2", "@"), k("3", "3", "#"), k("4", "4", "$"),
    k("5", "5", "%"), k("6", "6", "^"), k("7", "7", "&"), k("8", "8", "*"), k("9", "9", "("), k("0", "0", ")"),
    k("minus", "-", "_"), k("equal", "=", "+"),
)
private val KeyRow2 = listOf(
    letter('q', "ض"), letter('w', "ص"), letter('e', "ث"), letter('r', "ق"), letter('t', "ف"), letter('y', "غ"),
    letter('u', "ع"), letter('i', "ه"), letter('o', "خ"), letter('p', "ح"),
    k("lbracket", "[", "{", "ج"), k("rbracket", "]", "}", "د"), k("backslash", "\\", "|"),
)
private val KeyRow3 = listOf(
    letter('a', "ش"), letter('s', "س"), letter('d', "ي"), letter('f', "ب"), letter('g', "ل"), letter('h', "ا"),
    letter('j', "ت"), letter('k', "ن"), letter('l', "م"), k("semicolon", ";", ":", "ك"), k("quote", "'", "\"", "ط"),
)
private val KeyRow4 = listOf(
    letter('z', "ئ"), letter('x', "ء"), letter('c', "ؤ"), letter('v', "ر"), letter('b', "لا"), letter('n', "ى"),
    letter('m', "ة"), k("comma", ",", "<", "و"), k("period", ".", ">", "ز"), k("slash", "/", "?", "ظ"),
)

/** Keys reachable from the strip under the typing field. */
private val NavKeys = listOf(
    k("esc", "Esc"), k("tab", "Tab"), k("left", "←"), k("up", "↑"), k("down", "↓"), k("right", "→"),
    k("home", "Home"), k("end", "End"), k("pageup", "PgUp"), k("pagedown", "PgDn"),
    k("delete", "Del"), k("insert", "Ins"),
) + (1..12).map { k("f$it", "F$it") }

private val FnRow = listOf(k("esc", "Esc")) + (1..12).map { k("f$it", "F$it") } +
    listOf(k("printscreen", "PrtSc"), k("insert", "Ins"), k("delete", "Del"), k("home", "Home"), k("end", "End"),
        k("pageup", "PgUp"), k("pagedown", "PgDn"))

/** Every key name the PC understands, for custom shortcuts. */
private val AllKeyNames: Set<String> =
    (KeyRow1 + KeyRow2 + KeyRow3 + KeyRow4 + FnRow + NavKeys).map { it.name }.toSet() +
        setOf("space", "enter", "backspace", "caps", "menu", "ctrl", "alt", "shift", "meta")

/** Which key types a character, for shortcuts typed with a held modifier (Ctrl+ب is Ctrl+F). */
private object CharKeys {
    private val map = HashMap<Char, List<String>>()

    init {
        for (c in 'a'..'z') { map[c] = listOf(c.toString()); map[c.uppercaseChar()] = listOf("shift", c.toString()) }
        for (c in '0'..'9') map[c] = listOf(c.toString())
        for (d in KeyRow1 + KeyRow2 + KeyRow3 + KeyRow4) {
            if (d.label.length == 1 && d.label[0] !in map) map[d.label[0]] = listOf(d.name)
            d.shifted?.let { if (it.length == 1 && it[0] !in map) map[it[0]] = listOf("shift", d.name) }
            d.arabic?.let { if (it.length == 1) map[it[0]] = listOf(d.name) }
        }
        map['أ'] = listOf("shift", "h"); map['إ'] = listOf("shift", "y"); map['آ'] = listOf("shift", "n")
        "٠١٢٣٤٥٦٧٨٩".forEachIndexed { i, c -> map[c] = listOf(i.toString()) }
        "۰۱۲۳۴۵۶۷۸۹".forEachIndexed { i, c -> map[c] = listOf(i.toString()) }
        map[' '] = listOf("space"); map['\n'] = listOf("enter"); map['\t'] = listOf("tab")
    }

    fun forChar(c: Char): List<String>? = map[c] ?: map[c.lowercaseChar()]
}

/** The keys that type a character, for typing over Bluetooth. */
internal fun keysForChar(c: Char): List<String>? = CharKeys.forChar(c)

/**
 * Which keyboard the app shows: Windows keys (Ctrl, Win, Alt) or Mac keys (control, option, command).
 * "auto" follows the computer the app is connected to.
 */
internal object KbLayout {
    var choice by mutableStateOf("auto")
        private set
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        choice = c.getSharedPreferences("pc", Context.MODE_PRIVATE).getString("kb_layout", "auto") ?: "auto"
    }

    fun set(c: Context, v: String) {
        choice = v
        c.getSharedPreferences("pc", Context.MODE_PRIVATE).edit().putString("kb_layout", v).apply()
    }

    fun mac(): Boolean = when (choice) {
        "mac" -> true
        "windows" -> false
        else -> PcState.pcOs == "mac"
    }
}

// ==================================================================== modifiers

private enum class ModState { Off, Held, Once, Locked }

/**
 * Ctrl, Alt, Shift and Win/Command:
 * - hold one while pressing another key (with a second finger), like a real keyboard;
 * - tap it once and it applies to the next key only; tap twice to lock it on, once more to unlock.
 * A modifier is pressed on the PC only together with the next key, so tapping one alone does nothing
 * there (a lone Alt would otherwise jump to the menu bar). On Windows a single tap of Win opens the Start menu as on a real keyboard;
 * tap it twice to lock it for the next keys.
 */
private object Mods {
    val names = listOf("ctrl", "alt", "shift", "meta")
    private val state = mutableStateMapOf<String, ModState>()
    private val used = mutableSetOf<String>()
    private val unlocking = mutableSetOf<String>()
    private val onPc = mutableSetOf<String>()
    private var lastWinTap = 0L

    fun get(n: String): ModState = state[n] ?: ModState.Off
    fun anyOn() = names.any { get(it) != ModState.Off }

    private fun down(n: String) { if (onPc.add(n)) PcClient.keyDown(n) }
    private fun up(n: String) { if (onPc.remove(n)) PcClient.keyUp(n) }

    fun press(n: String) {
        when (get(n)) {
            ModState.Off -> { state[n] = ModState.Held; used.remove(n) }
            ModState.Once -> state[n] = ModState.Locked
            ModState.Locked -> unlocking.add(n)
            ModState.Held -> {}
        }
    }

    fun release(n: String) {
        when (get(n)) {
            ModState.Held -> {
                up(n)
                state[n] = when {
                    n in used -> ModState.Off
                    n == "meta" && !isMac() -> {
                        // a lone tap opens the Start menu; a second quick tap closes it again and locks Win
                        PcClient.keyDown(n); PcClient.keyUp(n)
                        val now = System.currentTimeMillis()
                        val double = now - lastWinTap < 400
                        lastWinTap = if (double) 0L else now
                        if (double) ModState.Locked else ModState.Off
                    }
                    else -> ModState.Once
                }
                used.remove(n)
            }
            ModState.Locked -> if (unlocking.remove(n)) { up(n); state[n] = ModState.Off }
            else -> {}
        }
    }

    /** A normal key is about to go down: press the held, tapped and locked modifiers with it. */
    fun beforeKey() {
        for (n in names) if (get(n) != ModState.Off) down(n)
    }

    /** A normal key went down and up: one-shot modifiers end here. */
    fun afterKey() {
        for (n in names) when (get(n)) {
            ModState.Held -> used.add(n)
            ModState.Once -> { up(n); state[n] = ModState.Off }
            else -> {}
        }
    }

    fun reset() {
        for (n in names) { up(n); state[n] = ModState.Off }
        used.clear(); unlocking.clear()
        PcClient.releaseAll()
    }
}

private fun pressKey(name: String) { Mods.beforeKey(); PcClient.keyDown(name) }
private fun releaseKey(name: String) { PcClient.keyUp(name); Mods.afterKey() }

// ==================================================================== shortcuts

private class Combo(val label: String, val keys: List<String>, val custom: Boolean = false)

private val WindowsCombos = listOf(
    Combo("Copy", listOf("ctrl", "c")), Combo("Paste", listOf("ctrl", "v")), Combo("Cut", listOf("ctrl", "x")),
    Combo("Undo", listOf("ctrl", "z")), Combo("Redo", listOf("ctrl", "y")), Combo("Select all", listOf("ctrl", "a")),
    Combo("Find", listOf("ctrl", "f")), Combo("Save", listOf("ctrl", "s")),
    Combo("Switch app", listOf("alt", "tab")), Combo("New tab", listOf("ctrl", "t")),
    Combo("Close tab", listOf("ctrl", "w")), Combo("Reopen tab", listOf("ctrl", "shift", "t")),
    Combo("Close window", listOf("alt", "f4")), Combo("Desktop", listOf("meta", "d")),
    Combo("Task view", listOf("meta", "tab")), Combo("Files", listOf("meta", "e")),
    Combo("Screenshot", listOf("meta", "shift", "s")), Combo("Rename", listOf("f2")), Combo("Refresh", listOf("f5")),
)

private val MacCombos = listOf(
    Combo("Copy", listOf("meta", "c")), Combo("Paste", listOf("meta", "v")), Combo("Cut", listOf("meta", "x")),
    Combo("Undo", listOf("meta", "z")), Combo("Redo", listOf("meta", "shift", "z")), Combo("Select all", listOf("meta", "a")),
    Combo("Find", listOf("meta", "f")), Combo("Save", listOf("meta", "s")),
    Combo("Switch app", listOf("meta", "tab")), Combo("New tab", listOf("meta", "t")),
    Combo("Close tab", listOf("meta", "w")), Combo("Reopen tab", listOf("meta", "shift", "t")),
    Combo("Quit app", listOf("meta", "q")), Combo("Spotlight", listOf("meta", "space")),
    Combo("Mission Control", listOf("ctrl", "up")), Combo("Screenshot", listOf("meta", "shift", "4")),
    Combo("Refresh", listOf("meta", "r")),
)

/** Shortcuts the user made, kept on the phone. */
private object CustomCombos {
    val items = mutableStateListOf<Combo>()
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val raw = c.getSharedPreferences("pc", Context.MODE_PRIVATE).getString("combos", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ks = o.getJSONArray("keys")
                items.add(Combo(o.getString("label"), (0 until ks.length()).map { ks.getString(it) }, custom = true))
            }
        } catch (e: Exception) {}
    }

    private fun store(c: Context) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("label", it.label).put("keys", JSONArray(it.keys))) }
        c.getSharedPreferences("pc", Context.MODE_PRIVATE).edit().putString("combos", arr.toString()).apply()
    }

    fun add(c: Context, combo: Combo) { items.add(combo); store(c) }
    fun remove(c: Context, combo: Combo) { items.remove(combo); store(c) }
}

private fun isMac() = KbLayout.mac()

/** The PC's keyboard language after the last switch, e.g. "EN", or a plain label before the first one. */
private fun langLabel(short: Boolean = false): String {
    val l = PcState.pcLang
    return when {
        l.isNotBlank() -> if (short) l else "Language: $l"
        short -> "Lang"
        else -> "Language"
    }
}

private fun modLabel(n: String): String = if (isMac()) when (n) {
    "ctrl" -> "control"; "alt" -> "option"; "shift" -> "shift"; else -> "⌘ cmd"
} else when (n) {
    "ctrl" -> "Ctrl"; "alt" -> "Alt"; "shift" -> "Shift"; else -> "Win"
}

private fun comboText(keys: List<String>): String = keys.joinToString("+") { n ->
    when (n) {
        "ctrl", "alt", "shift", "meta" -> modLabel(n).removePrefix("⌘ ")
        else -> AllDefs[n]?.label?.uppercase() ?: n.uppercase()
    }
}

private val AllDefs: Map<String, KeyDef> = (KeyRow1 + KeyRow2 + KeyRow3 + KeyRow4 + FnRow + NavKeys).associateBy { it.name }

// ==================================================================== look

/** Colours of one keycap: the top, the darker lip under it that makes it look physical, and its legend. */
private class CapColors(val top: Color, val lip: Color, val text: Color, val sub: Color)

@Composable
private fun capColors(lit: Boolean = false, accent: Boolean = false): CapColors {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.lum() < 0.5f
    val base = when {
        accent -> cs.primary
        lit -> cs.primaryContainer
        dark -> cs.surfaceContainerHighest
        else -> cs.surface
    }
    val lip = if (dark) lerp(base, Color.Black, 0.45f) else lerp(base, cs.outline, if (accent) 0.55f else 0.6f)
    val text = when {
        accent -> cs.onPrimary
        lit -> cs.onPrimaryContainer
        else -> cs.onSurface
    }
    return CapColors(base, lip, text, text.copy(alpha = 0.5f))
}

private fun Color.lum(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** The light on a modifier cap: dim when it applies to the next key, bright when locked. */
private enum class Led { None, Off, Once, On }

/**
 * One keycap. Down and up are sent separately, so holding a key holds it on the PC; several fingers can
 * hold several keys at once. [repeat] makes a held key repeat, like a real keyboard.
 * [tapOnly] is for keys in a scrolling strip: the key is sent when the finger lifts, so a swipe
 * that scrolls the strip doesn't press anything.
 */
@Composable
private fun Keycap(
    label: String,
    modifier: Modifier = Modifier,
    height: Dp = 46.dp,
    sub: String? = null,
    led: Led = Led.None,
    accent: Boolean = false,
    repeat: Boolean = false,
    tapOnly: Boolean = false,
    textSize: Float = 15f,
    description: String = label,
    onDown: () -> Unit,
    onUp: () -> Unit,
    onRepeat: () -> Unit = onDown,
) {
    var pressed by remember { mutableStateOf(false) }
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    val again by rememberUpdatedState(onRepeat)
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val colors = capColors(lit = led == Led.On, accent = accent)
    val lipH by animateDpAsState(if (pressed) 1.dp else 3.5.dp, tween(55), label = "lip")
    val top by animateColorAsState(
        if (pressed) lerp(colors.top, colors.lip, 0.35f) else colors.top, tween(70), label = "cap"
    )
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .height(height)
            .semantics { role = Role.Button; contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    var fired = !tapOnly
                    if (!tapOnly) {
                        if (AppSettings.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        down()
                    }
                    var job: Job? = null
                    if (repeat) job = scope.launch {
                        delay(420)
                        if (!fired) { fired = true; down() }
                        while (true) { again(); delay(45) }
                    }
                    val lifted = waitForUpOrCancellation()
                    job?.cancel()
                    pressed = false
                    if (!fired && lifted != null) {
                        fired = true
                        if (AppSettings.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        down()
                    }
                    if (fired) up()
                }
            }
    ) {
        Box(Modifier.fillMaxSize().padding(top = 3.5.dp - lipH).clip(RoundedCornerShape(9.dp)).background(colors.lip))
        Box(
            Modifier.fillMaxSize().padding(top = 3.5.dp - lipH, bottom = lipH).clip(RoundedCornerShape(9.dp)).background(top),
            contentAlignment = Alignment.Center
        ) {
            if (led != Led.None) {
                val ledColor = when (led) {
                    Led.On -> cs.primary
                    Led.Once -> cs.primary.copy(alpha = 0.55f)
                    else -> colors.text.copy(alpha = 0.14f)
                }
                Box(
                    Modifier.align(Alignment.TopStart).padding(start = 7.dp, top = 6.dp)
                        .size(width = 12.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(ledColor)
                )
            }
            Text(
                label, color = colors.text, maxLines = 1, textAlign = TextAlign.Center,
                style = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = textSize.sp),
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            if (sub != null) {
                Text(
                    sub, color = colors.sub, maxLines = 1,
                    style = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Medium, fontSize = 9.5.sp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 2.dp)
                )
            }
        }
    }
}

private fun ledFor(n: String) = when (Mods.get(n)) {
    ModState.Off -> Led.Off
    ModState.Held, ModState.Once -> Led.Once
    ModState.Locked -> Led.On
}

/** A normal key: down, up, and repeat while held. */
@Composable
private fun RowScope.NormalKey(def: KeyDef, weight: Float = 1f, showArabic: Boolean = false, height: Dp = 46.dp,
                               textSize: Float = 15f, label: String? = null, accent: Boolean = false) {
    val shift = Mods.get("shift") != ModState.Off
    val shown = label ?: if (shift && def.shifted != null) def.shifted else def.label
    Keycap(
        shown, Modifier.weight(weight), height = height, sub = if (showArabic) def.arabic else null,
        accent = accent, repeat = true, textSize = textSize, description = def.name,
        onDown = { pressKey(def.name) }, onUp = { releaseKey(def.name) }
    )
}

@Composable
private fun RowScope.ModKey(name: String, weight: Float, height: Dp = 46.dp, textSize: Float = 13f,
                            label: String = modLabel(name), sub: String? = null) {
    Keycap(
        label, Modifier.weight(weight), height = height, led = ledFor(name), textSize = textSize, sub = sub,
        description = modLabel(name), onDown = { Mods.press(name) }, onUp = { Mods.release(name) }
    )
}

/** Mac keycaps: the symbol big, the name small, as printed on Apple keyboards. */
private fun macSymbol(n: String) = when (n) { "ctrl" -> "⌃"; "alt" -> "⌥"; "shift" -> "⇧"; else -> "⌘" }
private fun macName(n: String) = when (n) { "ctrl" -> "control"; "alt" -> "option"; "shift" -> "shift"; else -> "command" }

// ==================================================================== the sheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeyboardSheet(onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("pc", Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf(prefs.getString("kb_mode", "type") ?: "type") }
    var arabic by remember { mutableStateOf(prefs.getBoolean("kb_arabic", false)) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CustomCombos.load(ctx)
    KbLayout.load(ctx)
    // nothing may stay held on the PC once the keyboard is gone
    DisposableEffect(Unit) { onDispose { Mods.reset() } }

    // full-size keys need the width of a tablet; the phone sheet stops at 640
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = cs.surface, sheetMaxWidth = if (tablet()) 1080.dp else 640.dp) {
        Column(
            Modifier.fillMaxWidth().imePadding().padding(start = 12.dp, end = 12.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeSwitch(listOf("type" to "Type", "keys" to "Keys"), mode) { mode = it; prefs.edit().putString("kb_mode", it).apply() }
                Spacer(Modifier.weight(1f))
                if (mode == "keys") {
                    ModeSwitch(listOf("windows" to "Windows", "mac" to "macOS"), if (isMac()) "mac" else "windows", small = true) {
                        Mods.reset(); KbLayout.set(ctx, it)
                    }
                    Spacer(Modifier.width(8.dp))
                    Pill(if (arabic) "عربي" else "ع", selected = arabic, description = "Show Arabic letters on keys") {
                        arabic = !arabic; prefs.edit().putBoolean("kb_arabic", arabic).apply()
                    }
                }
            }
            ShortcutStrip()
            if (mode == "keys") FullKeyboard(arabic) else TypePanel()
        }
    }
}

@Composable
private fun ModeSwitch(options: List<Pair<String, String>>, mode: String, small: Boolean = false, onChange: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for ((id, label) in options) {
            val on = id == mode
            Box(
                Modifier.clip(RoundedCornerShape(11.dp))
                    .background(if (on) cs.surface else Color.Transparent)
                    .combinedClickableCompat { onChange(id) }
                    .semantics { role = Role.Tab }
                    .padding(horizontal = if (small) 10.dp else 18.dp, vertical = 8.dp)
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Medium),
                    color = if (on) cs.onSurface else cs.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pill(text: String, selected: Boolean = false, description: String = text, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current
    Box(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) cs.primaryContainer else cs.surfaceContainerHigh)
            .combinedClickable(
                onClick = {
                    if (AppSettings.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick()
                },
                onLongClick = onLongClick
            )
            .semantics { contentDescription = description }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge,
            color = if (selected) cs.onPrimaryContainer else cs.onSurface, maxLines = 1)
    }
}

/** One-tap shortcuts for the PC's system (Windows or Mac), then the ones the user added. */
@Composable
private fun ShortcutStrip() {
    val ctx = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Combo?>(null) }
    val list = (if (isMac()) MacCombos else WindowsCombos) + CustomCombos.items
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Pill("Paste from phone", selected = true, description = "Paste what's copied on this phone") { PhoneClip.paste(ctx) }
        Pill(langLabel(), selected = false, description = "Switch the PC's keyboard language") { PcClient.switchLanguage() }
        for (c in list) {
            Pill(
                c.label, description = "${c.label}, ${comboText(c.keys)}",
                onLongClick = if (c.custom) ({ removing = c }) else null
            ) { PcClient.combo(c.keys) }
        }
        Pill("+ Add", description = "Add a shortcut") { adding = true }
    }
    if (adding) AddComboDialog(onDismiss = { adding = false }) { CustomCombos.add(ctx, it); adding = false }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${c.label}?") },
            text = { Text(comboText(c.keys)) },
            confirmButton = { TextButton(onClick = { CustomCombos.remove(ctx, c); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep") } }
        )
    }
}

@Composable
private fun AddComboDialog(onDismiss: () -> Unit, onSave: (Combo) -> Unit) {
    var name by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    val mods = remember { mutableStateMapOf<String, Boolean>() }
    val keyName = key.trim().lowercase().let { t ->
        when {
            t.length == 1 -> CharKeys.forChar(t[0])?.lastOrNull()
            t in AllKeyNames -> t
            else -> null
        }
    }
    val keys = Mods.names.filter { mods[it] == true } + listOfNotNull(keyName)
    val ok = name.isNotBlank() && keyName != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New shortcut") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in Mods.names) Pill(modLabel(m), selected = mods[m] == true) { mods[m] = mods[m] != true }
                }
                OutlinedTextField(
                    key, { key = it }, label = { Text("Key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    isError = key.isNotBlank() && keyName == null,
                    supportingText = {
                        Text(if (key.isNotBlank() && keyName == null) "Use one letter or a key name like f5, tab, left, delete"
                        else if (keyName != null) comboText(keys) else "One letter, or a key name like f5, tab, left")
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(Combo(name.trim(), keys, custom = true)) }, enabled = ok) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// ==================================================================== type mode

/**
 * Typing goes to the PC as you type: each new letter is sent, and deleting here deletes on the PC.
 * With a modifier on, a letter becomes a shortcut instead (Ctrl then "c" copies).
 */
@Composable
private fun TypePanel() {
    val cs = MaterialTheme.colorScheme
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var sent by remember { mutableStateOf("") }

    fun onChange(v: TextFieldValue) {
        val now = v.text
        var p = 0
        while (p < sent.length && p < now.length && sent[p] == now[p]) p++
        val removed = sent.length - p
        val added = now.substring(p)
        if (Mods.anyOn() && added.isNotEmpty()) {
            for (c in added) {
                val ks = CharKeys.forChar(c) ?: continue
                Mods.beforeKey()
                PcClient.combo(ks)
                Mods.afterKey()
            }
            field = TextFieldValue(sent, TextRange(sent.length)) // shortcuts don't stay in the field
            return
        }
        repeat(removed) { PcClient.key("backspace") }
        if (added.isNotEmpty()) PcClient.text(added)
        if (now.length > 300) {
            sent = ""; field = TextFieldValue("")
        } else {
            sent = now
            // the caret stays at the end, where the PC's caret is
            field = TextFieldValue(now, TextRange(now.length), v.composition)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 56.dp)
                .clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHigh)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            if (field.text.isEmpty()) {
                Text(
                    if (Mods.anyOn()) "Press a letter for the shortcut" else "Type here and it appears on your PC",
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant
                )
            }
            BasicTextField(
                value = field,
                onValueChange = { onChange(it) },
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                    // the phone keyboard's delete key on an empty field still deletes on the PC
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Backspace && field.text.isEmpty()) {
                        PcClient.key("backspace"); true
                    } else false
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                maxLines = 4,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in Mods.names) ModKey(m, 1f, height = 48.dp, textSize = 14f)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (d in NavKeys) {
                Keycap(
                    d.label, Modifier.widthIn(min = 52.dp), height = 42.dp, repeat = true, tapOnly = true, textSize = 13.5f,
                    description = d.name, onDown = { pressKey(d.name) }, onUp = { releaseKey(d.name) }
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NormalKey(k("backspace", "⌫"), weight = 1f, height = 52.dp, textSize = 18f)
            NormalKey(k("space", "space"), weight = 1.6f, height = 52.dp, textSize = 13f)
            NormalKey(k("enter", "Enter"), weight = 1.2f, height = 52.dp, textSize = 14f, accent = true)
        }
    }
}

// ==================================================================== keys mode

/** A compact PC keyboard: every key, held as long as your finger is on it. */
@Composable
private fun FullKeyboard(arabic: Boolean) {
    val gap = if (tablet()) 6.dp else 4.dp
    val h = if (tablet()) 58.dp else 46.dp
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            for (d in if (isMac()) FnRow.filter { it.name != "printscreen" && it.name != "insert" } else FnRow) {
                Keycap(
                    d.label, Modifier.width(if (d.label.length > 3) 52.dp else 44.dp), height = 36.dp, repeat = true, tapOnly = true,
                    textSize = 12f, description = d.name, onDown = { pressKey(d.name) }, onUp = { releaseKey(d.name) }
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (d in KeyRow1) NormalKey(d, showArabic = arabic, height = h)
            NormalKey(k("backspace", if (isMac()) "delete" else "⌫"), weight = 1.6f, height = h, textSize = if (isMac()) 11.5f else 16f)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            NormalKey(k("tab", if (isMac()) "tab" else "Tab"), weight = 1.4f, height = h, textSize = 12f)
            for (d in KeyRow2) NormalKey(d, showArabic = arabic, height = h)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            Keycap(
                if (isMac()) "caps" else "Caps", Modifier.weight(1.7f), height = h, textSize = 12f, description = "caps lock",
                onDown = { pressKey("caps") }, onUp = { releaseKey("caps") }
            )
            for (d in KeyRow3) NormalKey(d, showArabic = arabic, height = h)
            NormalKey(k("enter", if (isMac()) "return" else "Enter"), weight = 1.9f, height = h, textSize = 12f, accent = true)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            val shiftLabel = if (isMac()) "⇧ shift" else modLabel("shift")
            ModKey("shift", 2.2f, height = h, textSize = 12f, label = shiftLabel)
            for (d in KeyRow4) NormalKey(d, showArabic = arabic, height = h)
            ModKey("shift", 2.2f, height = h, textSize = 12f, label = shiftLabel)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
            if (isMac()) {
                // Apple order: globe (language), control, option, command, space, command, option
                Keycap(
                    "🌐", Modifier.weight(1f), height = h, textSize = 14f, sub = PcState.pcLang.ifBlank { null },
                    description = "Switch the keyboard language",
                    onDown = { PcClient.switchLanguage() }, onUp = {}
                )
                for (n in listOf("ctrl", "alt", "meta")) {
                    ModKey(n, if (n == "meta") 1.4f else 1.1f, height = h, textSize = 16f, label = macSymbol(n), sub = macName(n))
                }
                NormalKey(k("space", ""), weight = 2.6f, height = h)
                ModKey("meta", 1.4f, height = h, textSize = 16f, label = macSymbol("meta"), sub = macName("meta"))
                ModKey("alt", 1.1f, height = h, textSize = 16f, label = macSymbol("alt"), sub = macName("alt"))
            } else {
                ModKey("ctrl", 1.3f, height = h, textSize = 11.5f)
                ModKey("meta", 1.3f, height = h, textSize = 11.5f)
                ModKey("alt", 1.3f, height = h, textSize = 11.5f)
                Keycap(
                    langLabel(short = true), Modifier.weight(1.2f), height = h, textSize = 11.5f,
                    description = "Switch the PC's keyboard language",
                    onDown = { PcClient.switchLanguage() }, onUp = {}
                )
                NormalKey(k("space", ""), weight = 3.4f, height = h)
            }
            NormalKey(k("left", "←"), height = h)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth()) { NormalKey(k("up", "↑"), height = (h - 2.dp) / 2, textSize = 11f) }
                Row(Modifier.fillMaxWidth()) { NormalKey(k("down", "↓"), height = (h - 2.dp) / 2, textSize = 11f) }
            }
            NormalKey(k("right", "→"), height = h)
        }
    }
}

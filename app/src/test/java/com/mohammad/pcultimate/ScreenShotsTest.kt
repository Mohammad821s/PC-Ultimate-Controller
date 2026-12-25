package com.mohammad.pcultimate

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.nativeCanvas
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-night-xhdpi")
class ScreenShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setUp() {
        PcClient.init(rule.activity)
        PcPower.reset()
        PcState.connected = true; PcState.pcName = "DESKTOP-P6QL5RL"; PcState.status = "Connected"
        PcState.volume = 0.6f
        PcState.shortcuts = listOf("YouTube", "Netflix", "Crunchyroll", "Fortnite").map { Shortcut(it, it, "app") }
    }

    @Test fun shutDownAsksOnce() {
        setUp()
        rule.setContent { AppTheme { PowerButton() } }
        rule.onNodeWithContentDescription("Shut down the PC").performClick()
        rule.onNodeWithText("Shut down?").assertExists()
    }

    @Test fun content() {
        setUp()
        rule.setContent { AppTheme { ConfigScreen(WidgetStyle.defaultFor("WidgetLarge"), 345f, 390f, 2, { _, _ -> }, {}) } }
        shot("s1_content")
    }

    @Test fun look() {
        setUp()
        rule.setContent { AppTheme { ConfigScreen(WidgetStyle(theme = "gradient"), 345f, 185f, 2, { _, _ -> }, {}, startTab = 1) } }
        shot("s2_look")
    }

    @Test fun send() {
        setUp()
        SendState.result = null
        SendState.progress = SendProgress("video.mp4", 2, 3, 48_000_000, 120_000_000, 31_000_000)
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SendPanel() } } }
        shot("s5_send")
        SendState.progress = null
        SendState.result = SendResult(listOf("video.mp4"), clipboard = true, pasted = false)
        shot("s6_sent")
        SendState.result = null
    }

    @Test fun camera() {
        setUp()
        CamState.live = true; CamState.on = true; CamState.zoomRange = 0.6f to 10f; CamState.hasLight = true; CamState.used = true
        val full = androidx.compose.runtime.mutableStateOf(false)
        CamState.sent = 84_000_000; CamState.settings = CamSettings(mirror = true)
        rule.setContent { AppTheme { CameraScreen({}, {}, {}, {}, {}, full = full.value) { androidx.compose.foundation.layout.Box(it.then(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color(0xFF45505E)))) } } }
        shot("s7_camera")
        CamState.outside = true; CamState.used = false; CamState.month = 3_400_000_000
        shot("s8_camera_outside")
        CamState.outside = false; CamState.hands = true
        CamState.joints = floatArrayOf(.50f,.80f, .40f,.75f, .33f,.68f, .28f,.62f, .24f,.57f, .42f,.60f, .40f,.51f, .39f,.45f, .38f,.40f, .49f,.59f, .49f,.49f, .49f,.43f, .49f,.37f,
            .56f,.60f, .57f,.51f, .58f,.45f, .58f,.40f, .62f,.63f, .65f,.56f, .67f,.52f, .69f,.48f)
        shot("s9_hands")
        CamState.face = true; CamState.view = floatArrayOf(.2f, .12f, .95f, .36f)
        CamState.points = javaClass.getResource("/face.csv")?.readText()?.trim()?.split(",")?.map { it.toFloat() }?.toFloatArray()
        shot("s12_face")
        CamState.hands = false
        shot("s13_face_only")
        CamState.hands = true
        full.value = true
        rule.waitForIdle()
        CamState.command = "Volume up"; CamState.commandCount++
        rule.mainClock.autoAdvance = false
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); rule.mainClock.advanceTimeBy(300)
        shot("s10_hands_full")
        rule.mainClock.autoAdvance = true
        CamState.hands = false; CamState.joints = null; CamState.face = false; CamState.points = null; CamState.view = null
        CamState.live = false; CamState.on = false; CamState.outside = false; CamState.month = 0
    }

    // ---- the gesture studio. There is no graphics chip here: the scenes are written out, and pictures of them
    // made with the app's own shaders (tools/stage.py) are used when they are there.

    private fun picture(s: Scene, w: Int, h: Int): Bitmap? {
        val dir = File("build/stage").apply { mkdirs() }
        val name = Integer.toHexString(s.hashCode() * 31 + w * 7 + h) + if (s.hand != null) "h" else "f"
        File(dir, "$name.png").takeIf { it.exists() }?.let { return android.graphics.BitmapFactory.decodeFile(it.path) }
        val m = Models(HandMesh.read(File("src/main/assets/hand3d.bin").readBytes()), FaceMesh.read(File("src/main/assets/face3d.bin").readBytes()))
        val mesh = if (s.hand != null) m.hand.also { it.set(m.rig.pose(s.hand!!), FloatArray(5) { i -> s.lit.getOrElse(i) { 0f } }) } else m.face.also { it.set(s.face, FloatArray(9) { i -> s.lit.getOrElse(i) { 0f } }) }
        val e = Eye(s, w / h.toFloat())
        val b = java.nio.ByteBuffer.allocate(4 * (7 + 16 + 9 + mesh.points * 9) + mesh.squares.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putInt(w).putInt(h).putInt(mesh.points).putInt(mesh.squares.size / 4).putInt(s.line).putInt(s.glow).putInt(s.back)
        e.matrix().forEach { b.putFloat(it) }; e.normals().forEach { b.putFloat(it) }
        mesh.at.forEach { b.putFloat(it) }; mesh.normal.forEach { b.putFloat(it) }; mesh.glow.forEach { b.putFloat(it) }
        for (i in 0 until mesh.points) { b.putFloat(mesh.material(i)); b.putFloat(mesh.iris(i)) }
        mesh.squares.forEach { b.putShort(it) }
        File(dir, "$name.bin").writeBytes(b.array())
        return null
    }

    private fun studio(content: @androidx.compose.runtime.Composable () -> Unit) {
        setUp()
        Models.get(rule.activity)
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalFakeThumbs provides true, LocalStage provides { s, m ->
                androidx.compose.foundation.Canvas(m) {
                    picture(s, size.width.toInt(), size.height.toInt())?.let { drawContext.canvas.nativeCanvas.drawBitmap(it, 0f, 0f, null) }
                }
            }) { AppTheme { content() } }
        }
    }

    private val rock = Gesture("a", "Next episode", HandPose(HandShape.of("01001")), command = Command.media.first { it.value == "next" })
    private val wink = Gesture("b", "Play or pause", face = mapOf("eyeL" to 0.9f), command = Command.media[0])

    @Test fun gestureList() {
        GestureStore.put(rule.activity, rock); GestureStore.put(rule.activity, wink)
        GestureStore.put(rule.activity, Gesture("c", "Close tab", face = mapOf("browL" to 0.9f, "browR" to 0.9f), command = Command.keys[8], on = false))
        studio { GestureList({}, {}) }
        rule.onNodeWithText("Right click").assertExists()
        shot("s14_gestures")
        listOf("a", "b", "c").forEach { GestureStore.remove(rule.activity, it) }
    }

    @Test fun handEditor() {
        studio { GestureEditor(rock, { it() }) {} }
        shot("s15_hand")
        rule.onAllNodes(androidx.compose.ui.test.hasText("Little"))[0].performClick()
        rule.onNodeWithText("Any position").performClick()
        rule.onNodeWithText("Any position is fine").assertExists()
    }

    @Test fun leavingAsksFirst() {
        var left = false
        studio { GestureEditor(rock, { it() }) { left = true } }
        rule.onNodeWithText("Closed").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Leave without saving?").assertExists()
        rule.onNodeWithText("Leave").performClick()
        rule.runOnIdle { org.junit.Assert.assertTrue(left) }
    }

    @Test fun handEditorNew() {
        studio { GestureEditor(Gesture("", "", HandPose(HandShape.OPEN)), { it() }) {} }
        rule.onNodeWithText("Make the gesture first").assertExists()
        rule.onNodeWithText("Closed").performClick()
        rule.mainClock.advanceTimeBy(1000)
        shot("s16_hand_new")
        rule.onNodeWithText("Choose what it does").performClick()
        shot("s17_does")
        rule.onNodeWithText("Mute or sound on").performClick()
        rule.onNodeWithText("Feel").performClick()
        shot("s18_feel")
        rule.onNodeWithText("Save gesture").performClick()
        rule.runOnIdle { org.junit.Assert.assertEquals(listOf("Mute or sound on"), GestureStore.list.map { it.name }); GestureStore.remove(rule.activity, GestureStore.list[0].id) }
    }

    @Test fun builtInEditor() {
        studio { BuiltInEditor(BuiltIn.of("click"), { it() }, onOwnShape = {}) {} }
        shot("s22_builtin_does")
        rule.onNodeWithText("Feel").performClick()
        shot("s23_builtin_feel")
        rule.onNodeWithText("Exact").performClick()
        rule.runOnIdle { org.junit.Assert.assertEquals(Strict.EXACT, GestureStore.tune("click").strict) }
        rule.onNodeWithText("Back to how it came").performScrollTo().performClick()
        rule.runOnIdle { org.junit.Assert.assertTrue(GestureStore.tunes.isEmpty()) }
    }

    @Test fun builtInTwoWays() {
        studio { BuiltInEditor(BuiltIn.of("skip"), { it() }, onOwnShape = {}) {} }
        rule.onNodeWithText("Thumb to the left").performClick()
        rule.onNodeWithText("Next").performScrollTo().performClick()
        rule.runOnIdle { org.junit.Assert.assertEquals(listOf(null, "Next"), GestureStore.tune("skip").does.map { it?.label }) }
        shot("s24_builtin_two")
        rule.runOnIdle { GestureStore.tune(rule.activity, "skip", BuiltIn.of("skip").normal) }
    }

    @Test fun openAnything() {
        setUp()
        PcState.browsers = listOf(BrowserEntry("Google Chrome", "C:\\chrome.exe", listOf("Home", "Work"), listOf("me@example.com", "")), BrowserEntry("Microsoft Edge", "C:\\msedge.exe", listOf("Profile 1"), listOf("")))
        rule.setContent { AppTheme { Column(Modifier.fillMaxSize().padding(18.dp)) { TargetFields(remember { TargetDraft(Shortcut("", "", "website", url = "youtube.com/@channel", profile = "Home", browser = "C:\\chrome.exe")) }, Modifier.weight(1f)) } } }
        shot("s25_open")
        PcState.browsers = emptyList()
    }

    @Test fun remote() {
        setUp()
        val sensors = org.robolectric.Shadows.shadowOf(rule.activity.getSystemService(android.hardware.SensorManager::class.java))
        for (t in listOf(android.hardware.Sensor.TYPE_GYROSCOPE, android.hardware.Sensor.TYPE_GRAVITY)) sensors.addSensor(org.robolectric.shadows.ShadowSensor.newInstance(t))
        rule.setContent { AppTheme { RemoteScreen {} } }
        rule.onNodeWithText("Hold to point").assertExists()
        shot("s26_remote")
    }

    @Test fun pairingCode() {
        setUp()
        var said: Boolean? = null
        rule.setContent { AppTheme { PairDialog(remember { PairQuestion("482 915") { said = it } }) } }
        rule.onNodeWithText("482 915").assertExists()
        rule.onNodeWithText("Yes, the same").performClick()
        rule.runOnIdle { org.junit.Assert.assertEquals(true, said) }
        rule.onNodeWithText("Now choose Yes on your PC.").assertExists()
    }

    @Test fun faceEditor() {
        studio { GestureEditor(wink, { it() }) {} }
        shot("s19_face")
        rule.onNodeWithText("Brows").performClick()
        shot("s20_brows")
    }

    @Test @Config(sdk = [34], qualifiers = "w360dp-h720dp-notnight-xhdpi") fun faceEditorSmallLight() {
        studio { GestureEditor(Gesture("d", "Volume up", face = mapOf("browL" to 0.8f, "browR" to 0.8f, "open" to 0.6f), command = Command.media[2]), { it() }) {} }
        shot("s21_face_small_light")
    }

    /** His phone: a larger display size, 384 dp wide. */
    @Test @Config(sdk = [34], qualifiers = "w384dp-h787dp-night-xhdpi") fun homeNarrow() {
        setUp()
        rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }
        shot("s11_home_narrow")
    }

    @Test fun home() {
        setUp()
        rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }
        shot("s3_home")
        rule.onNodeWithContentDescription("Shut down the PC").performClick()
        rule.mainClock.advanceTimeBy(400)
        shot("s4_home_armed")
    }

    private fun voicePc() {
        PcState.canVoice = true
        fun step(l: String) = org.json.JSONObject().put("do", "lang").put("label", l)
        VoicePc.onPc(org.json.JSONObject("""{"ready":true,"ai":true,"game":"","why":"","need":10.5,"drives":[{"drive":"B:\\\\","free":18.6},{"drive":"D:\\\\","free":138.6}],"open":["chrome.exe","Discord.exe","blender.exe"],"heavy":["blender.exe"],"light":[]}"""))
        VoicePc.phrases = listOf(VoicePhrase("1", listOf("وضع الفلم", "movie mode"), org.json.JSONArray(listOf(step("Open Netflix"), step("Full screen"), step("Volume 40%")))))
    }

    @Test fun voiceSheet() {
        setUp(); voicePc()
        val P = VoiceTalk.Phase.entries.associateBy { it.name }
        VoiceTalk.pose(P["LISTENING"]!!, loud = 0.6f)
        rule.setContent { AppTheme { VoiceSheet({}, {}) } }
        rule.mainClock.advanceTimeBy(1000)
        shot("v1_listening")
        VoiceTalk.pose(P["ASKING"]!!, "طفي الحاسبة", "", listOf("Shut down")); shot("v2_asking")
        VoiceTalk.pose(P["DONE"]!!, "اريد اشوف مراجعة ايفون على شاشة كاملة", "", listOf("Search YouTube: مراجعة ايفون", "Full screen"), ai = true); shot("v3_done")
        VoiceTalk.pose(P["FAILED"]!!, "شلونك اليوم", because = "unknown"); shot("v4_unknown")
        VoicePc.game = "Fortnite"; VoiceTalk.pose(P["FAILED"]!!, "الصوت ناصي سوي شي", because = "game"); shot("v5_game")
        VoicePc.game = ""; VoiceTalk.pose(P["THINKING"]!!, "الصوت ناصي سوي شي")
    }

    @Test @Config(qualifiers = "w412dp-h1700dp-night-xhdpi") fun voiceSettings() {
        setUp(); voicePc()
        rule.setContent { AppTheme { VoiceScreen {} } }
        rule.waitForIdle(); PcState.connected = true
        shot("v6_settings")
        VoicePc.ready = false; shot("v7_setup")
        VoicePc.setup = "Downloading the AI model"; VoicePc.setupDone = .62f; shot("v8_progress")
        VoicePc.setup = null
    }

    @Test @Config(qualifiers = "w412dp-h1200dp-notnight-xhdpi") fun voicePhrase() {
        setUp(); voicePc()
        rule.setContent { AppTheme { PhraseEditor(VoicePc.phrases[0]) {} } }
        shot("v9_phrase")
    }

    @Test fun homeWithVoice() {
        setUp()
        rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }
        shot("v0_home")
    }

    private fun tab() { setUp(); PcState.canMonitor = true; PcState.shortcuts = listOf("YouTube", "Netflix", "Crunchyroll", "Fortnite", "Steam", "Discord").map { Shortcut(it, it, "app") } }

    @Test fun playPhone() { tab(); rule.setContent { AppTheme { PlayScreen {} } }; shot("p1_play_phone") }
    @Test @Config(qualifiers = "w412dp-h4600dp-night-xhdpi") fun playPhoneAll() { tab(); rule.setContent { AppTheme { PlayScreen {} } }; shot("p2_play_all") }
    @Test @Config(qualifiers = "w1280dp-h800dp-night-hdpi") fun tabPlay() { tab(); rule.setContent { AppTheme { PlayScreen {} } }; shot("t1_play") }
    @Test @Config(qualifiers = "w1280dp-h800dp-night-hdpi") fun tabHome() { tab(); rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }; shot("t2_home") }
    @Test @Config(qualifiers = "w800dp-h1280dp-night-hdpi") fun tabHomeUpright() { tab(); rule.setContent { AppTheme { HomeScreen({}, {}, {}, {}, {}) } }; shot("t3_home_upright") }
    @Test @Config(qualifiers = "w1280dp-h800dp-night-hdpi") fun tabSettings() { tab(); rule.setContent { AppTheme { SettingsScreen({}) } }; shot("t4_settings") }
    @Test @Config(qualifiers = "w1280dp-h800dp-night-hdpi") fun tabVoice() { tab(); rule.setContent { AppTheme { VoiceScreen {} } }; shot("t6_voice") }
}

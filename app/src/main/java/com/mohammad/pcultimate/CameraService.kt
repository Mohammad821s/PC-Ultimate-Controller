package com.mohammad.pcultimate

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.graphics.ImageFormat
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Range
import android.view.OrientationEventListener
import android.view.Surface
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** What the camera screen, the home screen and the widgets show. Changed on the main thread. */
object CamState {
    var on by mutableStateOf(false)
    /** the PC is receiving */
    var live by mutableStateOf(false)
    var note by mutableStateOf("")
    var outside by mutableStateOf(false)
    /** a program on the PC has the camera open */
    var used by mutableStateOf(false)
    var settings by mutableStateOf(CamSettings())
    var width by mutableStateOf(1280)
    var height by mutableStateOf(720)
    var zoom by mutableFloatStateOf(1f)
    var zoomRange by mutableStateOf(1f to 1f)
    var light by mutableStateOf(false)
    var hasLight by mutableStateOf(false)
    /** bytes sent since it was turned on */
    var sent by mutableLongStateOf(0L)
    /** bytes through the internet relay this month */
    var month by mutableLongStateOf(0L)
    /** the hand is being followed; off again each time the camera is turned on */
    var hands by mutableStateOf(false)
    /** the face is being followed; off again each time too */
    var face by mutableStateOf(false)
    /** the 478 points of the face in the preview, x and y from 0 to 1 */
    var points by mutableStateOf<FloatArray?>(null)
    /** what the PC shows while it follows the face: left, top, right, bottom in the preview */
    var view by mutableStateOf<FloatArray?>(null)
    /** what the hand does also controls the PC */
    var commands by mutableStateOf(true)
    /** joints of the hand in the preview, x and y from 0 to 1 */
    var joints by mutableStateOf<FloatArray?>(null)
    var command by mutableStateOf("")
    /** counts commands, so the same one twice is shown twice */
    var commandCount by mutableStateOf(0)
}

/**
 * This phone as the PC's camera: camera -> H.264 made by the phone's video chip -> the PC, over the home
 * network or, from anywhere else, over the same introduced connection as the rest of the remote control.
 * A foreground service, so it goes on while another app is open or the screen is off.
 */
class CameraService : Service() {
    /** Where the pictures go; used on the camera thread only. */
    private interface Pipe {
        val max: Int
        fun text(s: String)
        fun bytes(b: ByteArray)
        fun waiting(): Long
    }

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("phone-camera").apply { start() }
    private val cam = Handler(thread.looper)
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(5, TimeUnit.SECONDS)
        .build()

    // main thread only
    private var ws: WebSocket? = null
    private var link: RemoteLink? = null
    private var retries = 0
    private var started = false
    private var turning: OrientationEventListener? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val startedAt = System.currentTimeMillis()

    // camera thread only
    private var stopped = false
    private var pipe: Pipe? = null
    private var outside = false
    private var relayed = false
    @Volatile private var settings = CamSettings()
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var cameraId = ""
    @Volatile private var sensor = 0
    @Volatile private var front = true
    private var held = 0
    private var zoom = 1f
    private var light = false
    private var range: Range<Int>? = null
    private var encoder: MediaCodec? = null
    private var input: Surface? = null
    private var width = 0
    private var height = 0
    private var quality = CamLogic.home[0]
    private var pace = CamPace(quality.bitrate)
    private var header = ByteArray(0)
    private var preview: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private val retired = ArrayList<SurfaceTexture>()
    /** counts restarts, so late answers of a closed camera are ignored */
    private var run = 0
    private var lost = false
    private var sent = 0L
    private var uncounted = 0L
    private var ticks = 0
    @Volatile private var tracker: Tracker? = null
    private var view: View? = null
    private var viewAt = 0L
    private var reader: ImageReader? = null
    private var lookedAt = 0L

    // tracker thread only
    private var gestures = HandCommands()
    private var own: OwnGestures? = null
    private val expression = FaceReader()
    private var framing: Framing? = null
    private var lastPoints: FloatArray? = null
    private var pointsAt = 0L

    private val manager by lazy { getSystemService(CameraManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_KEEP) {
            if (started) { keep = true; cameBack() } else stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        else startForeground(NOTIFICATION_ID, notification())
        if (started) return START_NOT_STICKY
        started = true
        instance = this
        AppSettings.load(this)
        GestureStore.load(this)
        val s = CamPrefs.load(this)
        val away = PcClient.viaRemote || Prefs.host(this).isBlank()
        CamState.apply {
            on = true; live = false; used = false; note = CONNECTING; settings = s; outside = away
            hands = false; joints = null; command = ""; face = false; points = null; view = null
            zoom = 1f; light = false; sent = 0; month = CamPrefs.used(this@CameraService)
        }
        Widgets.refreshSoon(this)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pcu:camera").apply { acquire() }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "pcu:camera").apply { acquire() }
        turning = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                cam.post {
                    val now = CamLogic.snap(degrees, held)
                    if (now != held) { held = now; look() }
                }
            }
        }.also { if (it.canDetectOrientation()) it.enable() }
        manager.registerAvailabilityCallback(available, cam)
        cam.post { settings = s; outside = away; restart() }
        cam.postDelayed(tick, 500)
        connect()
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------ the PC

    private fun canGoRemote() = Prefs.relay(this).isNotBlank() && Prefs.roomId(this).isNotBlank()

    private fun connect() {
        if (!CamState.on) return
        if (Prefs.host(this).isBlank() || (PcClient.viaRemote && canGoRemote())) connectRemote() else connectHome()
    }

    private fun connectHome() {
        val req = Request.Builder().url("ws://${Prefs.host(this)}:${Prefs.port(this)}").build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val auth = JSONObject().put("t", "auth").put("token", Prefs.token(this@CameraService))
                    .put("device", Prefs.deviceName(this@CameraService)).put("mode", "cam")
                Prefs.pin(this@CameraService).takeIf { it.isNotBlank() }?.let { auth.put("pin", it) }
                webSocket.send(auth.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = onPc(text, false) {
                object : Pipe {
                    override val max = 2_000_000
                    override fun text(s: String) { webSocket.send(s) }
                    override fun bytes(b: ByteArray) { webSocket.send(b.toByteString()) }
                    override fun waiting() = webSocket.queueSize()
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                main.post { if (ws === webSocket) { ws = null; retry() } }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                main.post {
                    if (ws !== webSocket || !CamState.on) return@post
                    ws = null
                    offline()
                    // not at home (or just left it): go through the internet
                    if (canGoRemote()) connectRemote() else retry()
                }
            }
        })
    }

    private fun connectRemote() {
        lateinit var l: RemoteLink
        l = RemoteLink(this, Prefs.relay(this), Prefs.roomId(this),
            onOpen = {},
            onText = { text ->
                onPc(text, true) {
                    object : Pipe {
                        override val max = 16 * 1024 - 1
                        override fun text(s: String) { l.sendCtl(s) }
                        override fun bytes(b: ByteArray) { l.sendBytes(b, b.size) }
                        override fun waiting() = l.waiting()
                    }
                }
            },
            onClosed = closed@{ why, fatal ->
                if (link !== l) return@closed
                link = null
                if (fatal) fail(why) else retry()
            },
            camera = true)
        link = l
        l.start()
    }

    private fun onPc(text: String, away: Boolean, open: () -> Pipe) {
        val j = try { JSONObject(text) } catch (e: Exception) { return }
        when (j.optString("t")) {
            "cam_ready" -> {
                cam.post {
                    if (stopped) return@post
                    pipe = open()
                    look()
                    if (outside != away) { outside = away; main.post { CamState.outside = away } }
                    if (CamLogic.quality(away, id(away)) != quality) restart() else { pace = CamPace(quality.bitrate); setRate(); fullPicture() }
                }
                main.post { retries = 0; CamState.live = true; CamState.note = ""; showNotification() }
            }
            "cam_key" -> cam.post { fullPicture() }
            "cam_stat" -> {
                val used = j.optBoolean("used")
                val relay = away && j.optString("route") == "relay"
                cam.post { relayed = relay }
                main.post { if (CamState.live) CamState.used = used }
            }
            "cam_off" -> fail("Another phone is the PC's camera now")
            "cam_error" -> fail(when (j.optString("reason")) {
                "mac" -> "The camera works with Windows PCs for now"
                "no_driver" -> "Your PC couldn't add the camera. Restart the PC app as administrator"
                else -> OLD_PC
            })
            "auth_fail" -> fail("Your PC didn't accept this phone")
            "pair_wait" -> main.post { CamState.note = "Approve this phone on your PC" }
            "hello" -> fail(OLD_PC)
        }
    }

    private fun offline() {
        cam.post { pipe = null }
        CamState.live = false; CamState.used = false
        CamState.note = if (started && retries > 0) RECONNECTING else CONNECTING
    }

    /** The network changed or dropped: keep trying until the camera is turned off. */
    private fun retry() {
        if (!CamState.on) return
        retries++
        offline()
        showNotification()
        main.postDelayed({ if (ws == null && link == null) connect() }, minOf(2000L * retries, 15000L))
    }

    // ------------------------------------------------------------ changes from the camera screen (main thread)

    fun change(s: CamSettings) {
        val old = CamState.settings
        CamState.settings = s
        CamPrefs.save(this, s)
        if (s.front != old.front) { CamState.light = false; CamState.zoom = 1f }
        cam.post {
            val again = s.front != settings.front || CamLogic.quality(outside, if (outside) s.outside else s.home) != quality
            if (s.front != settings.front) { zoom = 1f; light = false }
            settings = s
            if (!s.follow) view = null
            if (again) restart() else look()
        }
    }

    fun zoom(v: Float) { CamState.zoom = v; cam.post { zoom = v; repeat() } }
    fun light(v: Boolean) { CamState.light = v; cam.post { light = v; repeat() } }

    /** Starts or stops following the hand. */
    fun hands(on: Boolean) {
        if (CamState.hands == on) return
        CamState.hands = on
        CamState.joints = null
        letGo()
        track()
    }

    /** Starts or stops following the face. */
    fun face(on: Boolean) {
        if (CamState.face == on) return
        CamState.face = on
        CamState.points = null; CamState.view = null
        track()
    }

    /** The gesture editor looks through this camera while it is on; commands wait meanwhile. [face]: or a hand. */
    fun study(face: Boolean, to: ((Seen) -> Unit)?) {
        study = to; studyFace = face
        if (to != null) letGo()
        track()
    }
    @Volatile private var study: ((Seen) -> Unit)? = null
    private var studyFace = false
    @Volatile private var showFace = false
    val isFront get() = front

    private fun track() {
        val hands = CamState.hands || (study != null && !studyFace); val face = CamState.face || (study != null && studyFace)
        showFace = CamState.face
        cam.post {
            if (stopped) return@post
            val was = tracker
            if (!showFace && view != null) { view = null; look() }
            if (hands || face) {
                val t = was ?: Tracker(this, { face -> main.post { trackingFailed(face) } }, ::onSeen).also { tracker = it }
                t.hands = hands; t.face = face
                if (was == null) restart() // the camera has to make pictures for it too
            } else if (was != null) {
                was.close()
                tracker = null
                restart()
            }
        }
    }

    /** [face]: only the face or only the hands don't work; null: neither. */
    private fun trackingFailed(face: Boolean?) {
        if (!CamState.hands && !CamState.face && study == null) return
        val what = when (face) { true -> "Face tracking doesn't"; false -> "Hand tracking doesn't"; null -> "Tracking doesn't" }
        Toast.makeText(applicationContext, "$what work on this phone", Toast.LENGTH_LONG).show()
        if (face != true) hands(false)
        if (face != false) face(false)
    }

    /** From the tracker's thread, for every picture that was looked at. */
    private fun onSeen(s: Seen) {
        study?.let { it(s); return }
        val withHands = tracker?.hands == true
        val hand = s.hand
        val mine = if (CamState.commands && GestureStore.list.isNotEmpty()) {
            val o = own ?: OwnGestures(Models.get(this).rig).also { own = it }
            o.next(s.at, GestureStore.list, hand?.read?.takeIf { withHands }, s.face?.takeIf { showFace }?.let { expression.next(s.at, it.shapes, it.head) })
        } else emptyList()
        val what = if (!withHands) emptyList() else gestures.next(s.at, hand?.joints, s.aspect, hand?.gesture.orEmpty(), hand?.score ?: 0f,
            mirror = front, world = hand?.world, mouth = s.face?.mouth, wait = CamState.commands && own?.busy == true)
            .filter { BuiltIn.of(it) !in GestureStore.off }
        tracker?.mouth = withHands && gestures.fingerUp && CamState.commands

        val shown = CamLogic.rotation(sensor, front, 0, 0)
        fun toPreview(p: FloatArray, turned: Int = s.turned) = HandLogic.toPreview(p, turned, shown, front)
        val joints = hand?.let { toPreview(it.joints) }
        val lines = settings.faceLines; val follow = settings.follow
        val withFace = showFace
        var box: FloatArray? = null
        if (withFace && follow) {
            // the PC turns the picture further when asked to by hand
            val turned = (s.turned + settings.turn) % 360
            val side = settings.turn % 180 != 0
            val aspect = if (side) 1 / s.aspect else s.aspect
            val at = s.face?.let { HandLogic.toPreview(floatArrayOf(it.centerX, it.centerY), s.turned, turned, false) }
            val height = s.face?.let { if (side) it.height / s.aspect else it.height } ?: 0f
            val v = (framing ?: Framing().also { framing = it }).next(s.at, at?.get(0) ?: 0f, at?.get(1) ?: 0f, height, aspect)
            cam.post { show(v) }
            val h = v.w * aspect / Framing.WIDE
            box = toPreview(floatArrayOf(v.x - v.w / 2, v.y - h / 2, v.x + v.w / 2, v.y + h / 2), turned)
        } else framing = null
        // while the face moves about, a picture is missed now and then: the lines shouldn't blink
        if (s.face != null) { lastPoints = if (withFace && lines) toPreview(s.face.points) else null; pointsAt = s.at }
        else if (s.at - pointsAt > 150) lastPoints = null
        val points = lastPoints.takeIf { withFace && lines }
        main.post {
            if (CamState.face) { CamState.points = points; CamState.view = box }
            if (CamState.commands && study == null) mine.forEach { g -> g.command?.let { run(it) } }
            if (!CamState.hands || !withHands) return@post
            CamState.joints = joints
            if (CamState.commands) what.forEach { obey(it) } else letGo()
        }
    }

    /** Camera thread: tells the PC which part to show, when it changed enough to be seen. */
    private fun show(v: View) {
        if (!showFace || !settings.follow) return
        val old = view
        val now = SystemClock.uptimeMillis()
        if (old != null && Math.abs(v.x - old.x) + Math.abs(v.y - old.y) + Math.abs(v.w - old.w) < 0.0008f) return
        if (now - viewAt < 30) return
        view = v; viewAt = now
        look()
    }

    // main thread: the pointer still has to go this far, and is the left button down
    private var goX = 0f
    private var goY = 0f
    private var gliding = false
    private var holding = false
    private var dragged = false

    /** Hands are seen 30 times a second; the pointer moves in smaller steps in between. */
    private val glide = object : Runnable {
        override fun run() {
            val last = goX * goX + goY * goY < 16f // below this a step would round to nothing
            val x = (if (last) goX else goX * 0.35f).toInt()
            val y = (if (last) goY else goY * 0.35f).toInt()
            goX -= x; goY -= y
            if (x != 0 || y != 0) PcClient.move(x, y)
            gliding = !last
            if (gliding) main.postDelayed(this, 8)
        }
    }

    private fun letGo() {
        goX = 0f; goY = 0f
        if (holding) { holding = false; PcClient.button("left", false) }
    }

    private fun obey(what: HandAction) {
        if (what == HandAction.Release) {
            val click = holding && !dragged
            letGo()
            if (click) say("Click")
            return
        }
        // a command that waits for the connection would surprise later
        if (!PcClient.connected && !BtHid.active) { PcClient.connect(); return }
        when (what) {
            is HandAction.Move -> {
                goX += what.dx * AppSettings.sensitivity / 2f
                goY += what.dy * AppSettings.sensitivity / 2f
                if (!gliding) { gliding = true; glide.run() }
            }
            is HandAction.Scroll -> PcClient.scroll(if (AppSettings.naturalScroll) what.steps else -what.steps)
            HandAction.Press -> { goX = 0f; goY = 0f; holding = true; dragged = false; PcClient.button("left", true) }
            HandAction.Drag -> { dragged = true; say("Drag") }
            HandAction.RightClick -> { PcClient.click("right"); say("Right click") }
            HandAction.PlayPause -> { PcClient.media("playpause"); say("Play or pause") }
            HandAction.VolumeUp -> { PcClient.media("volup"); say("Volume up") }
            HandAction.VolumeDown -> { PcClient.media("voldown"); say("Volume down") }
            HandAction.Forward -> { PcClient.media("right"); say("Forward") }
            HandAction.Back -> { PcClient.media("left"); say("Back") }
            HandAction.FullScreen -> { PcClient.media("fullscreen"); say("Full screen") }
            HandAction.Mute -> { PcClient.media("mute"); say(when (PcState.muted) { true -> "Sound on"; false -> "Muted"; null -> "Mute" }) }
            HandAction.Release -> {}
        }
    }

    /** One of the person's own gestures. */
    private fun run(c: Command) {
        if (!PcClient.connected && !BtHid.active) { PcClient.connect(); return }
        CommandRunner.run(c)
        say(if (c.type == "media" && c.value == "mute") when (PcState.muted) { true -> "Sound on"; false -> "Muted"; null -> "Mute" } else c.label)
    }

    private fun say(what: String) { CamState.command = what; CamState.commandCount++ }

    /** The picture on the phone's own screen, or null when that screen closes. [t] is released here afterwards. */
    fun preview(t: SurfaceTexture?) {
        cam.post {
            if (stopped) return@post
            preview?.let { retired.add(it) }
            previewSurface?.release()
            previewSurface = null
            preview = t
            if (device != null) begin()
        }
    }

    // ------------------------------------------------------------ camera (its own thread from here on)

    private fun id(away: Boolean) = if (away) settings.outside else settings.home

    private fun look() {
        val rot = CamLogic.rotation(sensor, front, held, settings.turn)
        val o = JSONObject().put("t", "cam").put("rot", rot).put("mirror", settings.mirror).put("fill", settings.fill)
        view?.let { o.put("view", JSONArray().put(it.x.toDouble()).put(it.y.toDouble()).put(it.w.toDouble())) }
        pipe?.text(o.toString())
    }

    private val available = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) { if (lost && !stopped && id == cameraId) restart() }
    }

    @SuppressLint("MissingPermission")
    private fun restart() {
        closeCamera()
        if (stopped) return
        lost = false
        val mine = ++run
        try {
            val want = if (settings.front) CameraMetadata.LENS_FACING_FRONT else CameraMetadata.LENS_FACING_BACK
            val ids = manager.cameraIdList
            cameraId = ids.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want }
                ?: ids.firstOrNull() ?: return fail("This phone has no camera")
            val about = manager.getCameraCharacteristics(cameraId)
            front = about.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
            sensor = about.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            quality = CamLogic.quality(outside, id(outside))
            val sizes = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)?.map { it.width to it.height }.orEmpty()
            CamLogic.size(sizes, quality.height).let { width = it.first; height = it.second }
            range = CamLogic.fpsRange(about.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                .orEmpty().map { it.lower to it.upper }, quality.fps)?.let { Range(it.first, it.second) }
            val zooms = if (Build.VERSION.SDK_INT >= 30) about.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
            val flash = about.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val w = width; val h = height
            main.post {
                CamState.width = w; CamState.height = h; CamState.hasLight = flash
                CamState.zoomRange = if (zooms == null) 1f to 1f else zooms.lower to minOf(zooms.upper, 10f)
            }
            startEncoder()
            if (tracker != null) {
                val small = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(ImageFormat.YUV_420_888)?.map { it.width to it.height }.orEmpty()
                val (hw, hh) = HandLogic.size(small, width, height)
                reader = ImageReader.newInstance(hw, hh, ImageFormat.YUV_420_888, 3).apply { setOnImageAvailableListener(pictures, cam) }
            }
            look()
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (mine != run || stopped) { d.close(); return }
                    device = d
                    begin()
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); if (mine == run) taken() }
                override fun onError(d: CameraDevice, error: Int) { d.close(); if (mine == run) taken() }
            }, cam)
        } catch (e: Exception) {
            taken()
        }
    }

    /** Another app is using the camera; it is opened again as soon as it is free. */
    private fun taken() {
        closeCamera()
        lost = true
        main.post { if (CamState.on) CamState.note = "Another app is using the camera" }
    }

    private val pictures = ImageReader.OnImageAvailableListener { r ->
        if (r !== reader) return@OnImageAvailableListener
        val image = try { r.acquireLatestImage() } catch (_: IllegalStateException) { null } ?: return@OnImageAvailableListener
        image.use {
            val now = SystemClock.uptimeMillis()
            // nobody sees the lines: fewer pictures are enough
            if (preview == null && study == null && now - lookedAt < 60) return@use
            lookedAt = now
            tracker?.look(it, CamLogic.rotation(sensor, front, held, 0), now)
        }
    }

    /** Starts (or restarts) the pictures of the open camera, with or without the phone's own screen. */
    private fun begin() {
        val d = device ?: return
        val to = input ?: return
        val mine = run
        try {
            val out = arrayListOf(to)
            reader?.let { out.add(it.surface) }
            preview?.let {
                it.setDefaultBufferSize(width, height)
                out.add(previewSurface ?: Surface(it).also { s -> previewSurface = s })
            }
            d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, out.map { OutputConfiguration(it) },
                { r -> cam.post(r) }, object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (mine != run || device !== d) { s.close(); return }
                        session = s
                        dropRetired()
                        repeat()
                        main.post { if (CamState.live || CamState.note == "Another app is using the camera") CamState.note = if (CamState.live) "" else CONNECTING }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (mine != run) return
                        // some phones can't make a third picture at the same time
                        if (reader != null) main.post { trackingFailed(null) } else fail("Couldn't start the camera")
                    }
                }))
        } catch (e: Exception) {
            taken()
        }
    }

    private fun repeat() {
        val s = session ?: return
        try {
            val b = s.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            input?.let { b.addTarget(it) }
            previewSurface?.let { b.addTarget(it) }
            reader?.let { b.addTarget(it.surface) }
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            range?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            if (Build.VERSION.SDK_INT >= 30 && zoom != 1f) b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
            b.set(CaptureRequest.FLASH_MODE, if (light) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF)
            s.setRepeatingRequest(b.build(), null, cam)
        } catch (e: Exception) {
            // the camera is just being closed or replaced; that path reports itself
        }
    }

    private fun closeCamera() {
        run++
        main.post { letGo() } // no more pictures: nobody would see the fingers open
        try { session?.close() } catch (_: Exception) {}
        session = null
        device?.close()
        device = null
        reader?.close()
        reader = null
        val e = encoder
        encoder = null
        try { e?.stop() } catch (_: Exception) {}
        e?.release()
        input?.release()
        input = null
        dropRetired()
    }

    private fun dropRetired() { retired.forEach { it.release() }; retired.clear() }

    // ------------------------------------------------------------ video

    private fun startEncoder() {
        header = ByteArray(0)
        pace = CamPace(quality.bitrate)
        fun format(full: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, quality.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, quality.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 4)
            if (!full) return@apply
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_LATENCY, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            // the camera may run at 30 when 24 was asked for
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, quality.fps.toFloat())
        }
        for (full in listOf(true, false)) {
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                e.setCallback(video, cam)
                e.configure(format(full), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                input = e.createInputSurface()
                e.start()
                encoder = e
                return
            } catch (x: Exception) {
                e.release()
                input?.release(); input = null
                if (!full) throw x
            }
        }
    }

    private val video = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, i: Int) {}
        override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {}
        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            if (c === encoder) { closeCamera(); cam.postDelayed({ if (device == null) restart() }, 500) }
        }

        override fun onOutputBufferAvailable(c: MediaCodec, i: Int, info: MediaCodec.BufferInfo) {
            if (c !== encoder) return
            try {
                val b = c.getOutputBuffer(i)
                if (b != null && info.size > 0) {
                    b.position(info.offset); b.limit(info.offset + info.size)
                    val data = ByteArray(info.size).also { b.get(it) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) header = data
                    else send(data, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
                c.releaseOutputBuffer(i, false)
            } catch (_: IllegalStateException) {
                // stopped meanwhile
            }
        }
    }

    private fun send(data: ByteArray, key: Boolean) {
        val to = pipe ?: return
        if (!pace.allow(to.waiting(), key)) return
        val whole = if (key) header + data else data
        CamLogic.pieces(whole, key, to.max).forEach { to.bytes(it) }
        sent += whole.size
        if (relayed) uncounted += whole.size
    }

    private fun fullPicture() = parameter(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    private fun setRate() = parameter(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, pace.bitrate)
    private fun parameter(key: String, v: Int) {
        try { encoder?.setParameters(Bundle().apply { putInt(key, v) }) } catch (_: IllegalStateException) {}
    }

    private val tick = object : Runnable {
        override fun run() {
            if (stopped) return
            cam.postDelayed(this, 500)
            pipe?.let {
                val waiting = it.waiting()
                if (pace.tick(waiting)) setRate()
                if (pace.wantsKey(waiting)) fullPicture()
            }
            if (++ticks % 2 != 0) return
            if (ticks % 10 == 0) count()
            val total = sent
            val month = CamPrefs.used(this@CameraService) + uncounted
            main.post { CamState.sent = total; CamState.month = month }
        }
    }

    private fun count() { CamPrefs.addUsed(this, uncounted); uncounted = 0 }

    // ------------------------------------------------------------ the end

    private fun fail(text: String) {
        main.post {
            if (CamState.on) {
                CamState.on = false
                CamState.live = false
                Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        CamState.on = false; CamState.live = false; CamState.used = false; CamState.light = false
        CamState.hands = false; CamState.joints = null; CamState.face = false; CamState.points = null; CamState.view = null
        Widgets.refreshSoon(this)
        main.removeCallbacksAndMessages(null)
        getSystemService(NotificationManager::class.java).cancel(ASK_ID)
        letGo()
        turning?.disable()
        manager.unregisterAvailabilityCallback(available)
        ws?.close(1000, null)
        ws = null
        link?.close()
        link = null
        cam.post {
            stopped = true
            pipe = null
            closeCamera()
            tracker?.close()
            tracker = null
            previewSurface?.release()
            preview = null // still on screen: its view lets go of it
            count()
            thread.quitSafely()
        }
        try { wake?.release(); wifi?.release() } catch (_: RuntimeException) {}
        super.onDestroy()
    }

    // ------------------------------------------------------------ left on by mistake

    /** "Keep on" was chosen; asked again only after the camera has been off */
    private var keep = false
    private val forgotten = Runnable {
        Toast.makeText(applicationContext, "PC camera turned off", Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    /** No screen of the app can be seen any more. */
    fun leftApp() {
        if (!CamState.on || keep) return
        when (CamPrefs.leave(this)) {
            "keep" -> return
            "off" -> { stopSelf(); return }
        }
        main.removeCallbacks(forgotten)
        main.postDelayed(forgotten, LEAVE_MS)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ASK_CHANNEL, "Camera left on", NotificationManager.IMPORTANCE_HIGH)
            .apply { setSound(null, null); enableVibration(true); vibrationPattern = longArrayOf(0, 60) })
        fun does(action: String, code: Int) = PendingIntent.getService(this, code, Intent(this, CameraService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(ASK_ID, Notification.Builder(this, ASK_CHANNEL)
            .setSmallIcon(R.drawable.ic_camera)
            .setContentTitle("Your PC camera is still on")
            .setContentText("It turns off by itself in 30 seconds")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, CameraActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setWhen(System.currentTimeMillis() + LEAVE_MS).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(LEAVE_MS)
            .addAction(Notification.Action.Builder(null, "Turn off now", does(ACTION_STOP, 1)).build())
            .addAction(Notification.Action.Builder(null, "Keep on", does(ACTION_KEEP, 2)).build())
            .build())
    }

    fun cameBack() {
        main.removeCallbacks(forgotten)
        getSystemService(NotificationManager::class.java).cancel(ASK_ID)
    }

    private fun showNotification() {
        if (CamState.on) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Camera", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setSound(null, null); enableVibration(false) }
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, CameraActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 0, Intent(this, CameraService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_camera)
            .setContentTitle(if (CamState.live) "Your camera is live on the PC" else "Camera on, connecting to your PC")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setWhen(startedAt)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    companion object {
        private const val CHANNEL = "camera_on"
        private const val NOTIFICATION_ID = 11
        private const val ACTION_STOP = "stop"
        private const val ACTION_KEEP = "keep"
        private const val ASK_CHANNEL = "camera_left"
        private const val ASK_ID = 12
        private const val LEAVE_MS = 30_000L
        private const val CONNECTING = "Connecting to your PC"
        private const val RECONNECTING = "Reconnecting to your PC"
        private const val OLD_PC = "Update the PC app to use the camera"

        /** Main thread only. */
        var instance: CameraService? = null
            private set

        fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        fun start(c: Context) {
            if (!CamState.on) c.startForegroundService(Intent(c, CameraService::class.java))
        }

        fun stop(c: Context) { c.stopService(Intent(c, CameraService::class.java)) }
    }
}

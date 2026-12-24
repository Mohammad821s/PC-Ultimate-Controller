package com.mohammad.pcultimate

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import android.view.OrientationEventListener

/**
 * Looks at a hand or a face for the gesture editor. While this phone is the PC's camera it looks through that;
 * otherwise it opens the front camera itself, and nothing is sent anywhere.
 */
class StudyCamera(private val c: Context, private val face: Boolean, private val onSeen: (Seen) -> Unit, private val onFail: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var service: CameraService? = null
    private var thread: HandlerThread? = null
    private var tracker: Tracker? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var turning: OrientationEventListener? = null
    @Volatile private var held = 0
    @Volatile private var closed = false
    /** the picture is of the person holding the phone */
    var front = true; private set

    fun open() {
        val s = CameraService.instance
        if (s != null && CamState.on) { service = s; front = s.isFront; s.study(face) { seen -> if (!closed) onSeen(seen) }; return }
        val t = HandlerThread("study").apply { start() }.also { thread = it }
        val h = Handler(t.looper)
        turning = object : OrientationEventListener(c) {
            override fun onOrientationChanged(degrees: Int) { held = CamLogic.snap(degrees, held) }
        }.also { if (it.canDetectOrientation()) it.enable() }
        tracker = Tracker(c, { fail("${if (it) "Face" else "Hand"} tracking doesn’t work on this phone") }, { if (!closed) onSeen(it) }).also { it.hands = !face; it.face = face }
        h.post { start(h) }
    }

    private fun fail(why: String) { main.post { if (!closed) onFail(why) } }

    @SuppressLint("MissingPermission")
    private fun start(h: Handler) {
        try {
            val m = c.getSystemService(CameraManager::class.java)
            val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT }
                ?: return fail("This phone has no front camera")
            val about = m.getCameraCharacteristics(id)
            val sensor = about.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
            val sizes = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)?.map { it.width to it.height }.orEmpty()
            val (w, hh) = CamLogic.size(sizes, 720)
            val fps = CamLogic.fpsRange(about.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map { it.lower to it.upper }, 30)
            val r = ImageReader.newInstance(w, hh, ImageFormat.YUV_420_888, 3).also { reader = it }
            r.setOnImageAvailableListener({ from ->
                try { from.acquireLatestImage() } catch (_: IllegalStateException) { null }?.use {
                    if (!closed) tracker?.look(it, CamLogic.rotation(sensor, true, held, 0), SystemClock.uptimeMillis())
                }
            }, h)
            if (closed) return
            m.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (closed) { d.close(); return }
                    device = d
                    try {
                        d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(r.surface)), { x -> h.post(x) },
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) {
                                    if (closed) return
                                    session = s
                                    try {
                                        val b = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                        b.addTarget(r.surface)
                                        fps?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.first, it.second)) }
                                        s.setRepeatingRequest(b.build(), null, h)
                                    } catch (_: Exception) { fail(BUSY) }
                                }
                                override fun onConfigureFailed(s: CameraCaptureSession) = fail("Couldn’t start the camera")
                            }))
                    } catch (_: Exception) { fail(BUSY) }
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); fail(BUSY) }
                override fun onError(d: CameraDevice, error: Int) { d.close(); fail(BUSY) }
            }, h)
        } catch (e: Exception) { fail(BUSY) }
    }

    fun close() {
        if (closed) return
        closed = true
        service?.let { if (CameraService.instance === it) it.study(face, null) }
        turning?.disable()
        val t = thread ?: return
        Handler(t.looper).post {
            try { session?.close() } catch (_: Exception) {}
            device?.close(); reader?.close(); tracker?.close()
            t.quitSafely()
        }
    }

    private companion object { const val BUSY = "Another app is using the camera. Close it and try again" }
}

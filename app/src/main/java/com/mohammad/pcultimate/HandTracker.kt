package com.mohammad.pcultimate

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.os.Handler
import android.os.HandlerThread
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/** One hand: 21 joints as x, y from 0 to 1 in the upright picture, and as x, y, z in space. */
class HandSeen(val joints: FloatArray, val world: FloatArray?, val aspect: Float, val gesture: String, val score: Float)

/**
 * Finds a hand in the camera's pictures with MediaPipe, on the phone itself (nothing is sent anywhere).
 * Works on its own thread; pictures that come while it is busy are skipped, so the camera never waits.
 */
class HandTracker(private val c: Context, private val onFail: () -> Unit, private val onHand: (Long, HandSeen?, Int) -> Unit) {
    private val thread = HandlerThread("hands").apply { start() }
    private val work = Handler(thread.looper)
    private val busy = AtomicBoolean(true) // until the model is loaded
    @Volatile private var closed = false
    private var finder: GestureRecognizer? = null
    private var last = 0L
    /** milliseconds a picture takes, on average */
    private var slow = 20f

    private var ys = ByteArray(0)
    private var us = ByteArray(0)
    private var vs = ByteArray(0)
    private var pixels = IntArray(0)
    private var picture: Bitmap? = null

    init {
        work.post {
            try {
                finder = GestureRecognizer.createFromOptions(c, GestureRecognizer.GestureRecognizerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("gesture_recognizer.task").build())
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.6f)
                    .build())
                busy.set(false)
            } catch (e: Throwable) { // also a missing native library
                android.util.Log.e("Hands", "can't start", e)
                if (!closed) onFail()
            }
        }
    }

    /** Copies [image] and looks at it; the caller closes it. [turn]: degrees clockwise until it stands upright. */
    fun look(image: Image, turn: Int, now: Long) {
        if (closed || !busy.compareAndSet(false, true)) return
        val (y, u, v) = image.planes
        ys = copy(y.buffer, ys); us = copy(u.buffer, us); vs = copy(v.buffer, vs)
        val w = image.width; val h = image.height
        val yRow = y.rowStride; val yPixel = y.pixelStride; val uvRow = u.rowStride; val uvPixel = u.pixelStride
        work.post {
            try {
                val f = finder
                if (f != null && !closed) {
                    val began = android.os.SystemClock.uptimeMillis()
                    val step = if (h > 720 || (h == 720 && slow > 45f)) 2 else 1 // a slower phone looks at a smaller picture
                    val sw = w / step; val sh = h / step
                    if (pixels.size != sw * sh) pixels = IntArray(sw * sh)
                    HandLogic.upright(ys, us, vs, w, h, yRow, yPixel, uvRow, uvPixel, turn, step, pixels)
                    val bw = if (turn % 180 == 0) sw else sh
                    val bh = if (turn % 180 == 0) sh else sw
                    val b = picture?.takeIf { it.width == bw && it.height == bh }
                        ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { picture = it }
                    b.setPixels(pixels, 0, bw, 0, 0, bw, bh)
                    last = maxOf(now, last + 1)
                    val r = f.recognizeForVideo(BitmapImageBuilder(b).build(), last)
                    val joints = r.landmarks().firstOrNull()?.takeIf { it.size == 21 }
                    val top = r.gestures().firstOrNull()?.firstOrNull()
                    val hand = joints?.let { l ->
                        HandSeen(FloatArray(42) { if (it % 2 == 0) l[it / 2].x() else l[it / 2].y() },
                            r.worldLandmarks().firstOrNull()?.takeIf { it.size == 21 }?.let { w ->
                                FloatArray(63) { val p = w[it / 3]; when (it % 3) { 0 -> p.x(); 1 -> p.y(); else -> p.z() } }
                            },
                            bw / bh.toFloat(), top?.categoryName().orEmpty(), top?.score() ?: 0f)
                    }
                    if (step == 1) slow += (android.os.SystemClock.uptimeMillis() - began - slow) * 0.05f
                    if (!closed) onHand(now, hand, turn)
                }
            } catch (e: Exception) {
                android.util.Log.e("Hands", "picture skipped", e)
            } finally {
                busy.set(false)
            }
        }
    }

    fun close() {
        closed = true
        work.post { finder?.close(); finder = null; thread.quitSafely() }
    }

    private fun copy(b: ByteBuffer, old: ByteArray): ByteArray {
        val n = b.remaining()
        return (if (old.size == n) old else ByteArray(n)).also { b.get(it) }
    }
}

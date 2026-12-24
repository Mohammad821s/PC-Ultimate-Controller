package com.mohammad.pcultimate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.Image
import android.os.Handler
import android.os.HandlerThread
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

/** One hand: 21 joints as x, y from 0 to 1 in the upright picture, and as x, y, z in space. */
class HandSeen(val joints: FloatArray, val world: FloatArray?, val aspect: Float, val gesture: String, val score: Float, val left: Boolean = false) {
    /** where its joints stand, whichever hand it is */
    val read by lazy { world?.let { HandRig.read(it, left) } }
}

/** What one picture showed. [turned]: degrees the picture was turned to stand upright. */
class Seen(val at: Long, val hand: HandSeen?, val face: FaceSeen?, val turned: Int, val aspect: Float)

/**
 * Finds a hand and a face in the camera's pictures with MediaPipe, on the phone itself (nothing is sent anywhere).
 * Works on its own thread; pictures that come while it is busy are skipped, so the camera never waits.
 */
class Tracker(private val c: Context, private val onFail: (face: Boolean) -> Unit, private val onSeen: (Seen) -> Unit) {
    @Volatile var hands = false
    @Volatile var face = false
    /** A finger is up that may be going to the mouth: the face is needed for a moment even when [face] is off. */
    @Volatile var mouth = false

    private val thread = HandlerThread("tracker").apply { start() }
    private val work = Handler(thread.looper)
    private val busy = AtomicBoolean(false)
    @Volatile private var closed = false
    private var finder: GestureRecognizer? = null
    private var faces: FaceLandmarker? = null
    private var handsBroken = false
    private var facesBroken = false
    private var last = 0L
    /** milliseconds a picture takes, on average */
    private var slow = 20f

    private var ys = ByteArray(0)
    private var us = ByteArray(0)
    private var vs = ByteArray(0)
    private var pixels = IntArray(0)
    private var picture: Bitmap? = null

    // where the face was looked for last, and how many pictures ago it was seen there
    private var part: Area? = null
    private var missed = 0
    private var closeUp: Bitmap? = null
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Models are loaded when they are first needed. */
    private fun handFinder(): GestureRecognizer? {
        if (finder == null && !handsBroken) try {
            finder = GestureRecognizer.createFromOptions(c, GestureRecognizer.GestureRecognizerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("gesture_recognizer.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.6f)
                .build())
        } catch (e: Throwable) { // also a missing native library
            android.util.Log.e("Tracker", "no hands", e)
            handsBroken = true
            if (!closed) onFail(false)
        }
        return finder
    }

    private fun faceFinder(): FaceLandmarker? {
        if (faces == null && !facesBroken) try {
            faces = FaceLandmarker.createFromOptions(c, FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setOutputFaceBlendshapes(true)
                .setOutputFacialTransformationMatrixes(true)
                .build())
        } catch (e: Throwable) {
            android.util.Log.e("Tracker", "no faces", e)
            facesBroken = true
            if (!closed && face) onFail(true)
        }
        return faces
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
                val withHands = hands; val withFace = face || (withHands && mouth)
                val f = if (withHands) handFinder() else null
                val g = if (withFace) faceFinder() else null
                if ((f != null || g != null) && !closed) {
                    val began = android.os.SystemClock.uptimeMillis()
                    val step = if (h > 720 || (h == 720 && slow > 45f)) 2 else 1 // a slower phone looks at a smaller picture
                    val sw = w / step; val sh = h / step
                    if (pixels.size != sw * sh) pixels = IntArray(sw * sh)
                    HandLogic.upright(ys, us, vs, w, h, yRow, yPixel, uvRow, uvPixel, turn, step, pixels)
                    val bw = if (turn % 180 == 0) sw else sh
                    val bh = if (turn % 180 == 0) sh else sw
                    val b = picture?.takeIf { it.width == bw && it.height == bh }
                        ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { picture = it; part = null; missed = 0 }
                    b.setPixels(pixels, 0, bw, 0, 0, bw, bh)
                    last = maxOf(now, last + 1)
                    val hand = f?.let { findHand(it, b) }
                    val seen = if (g != null) findFace(g, b, hand) else { part = null; missed = 0; null }
                    if (step == 1) slow += (android.os.SystemClock.uptimeMillis() - began - slow) * 0.05f
                    if (!closed) onSeen(Seen(now, hand, seen, turn, bw / bh.toFloat()))
                }
            } catch (e: Exception) {
                android.util.Log.e("Tracker", "picture skipped", e)
            } finally {
                busy.set(false)
            }
        }
    }

    private fun findHand(f: GestureRecognizer, b: Bitmap): HandSeen? {
        val r = f.recognizeForVideo(BitmapImageBuilder(b).build(), last)
        val l = r.landmarks().firstOrNull()?.takeIf { it.size == 21 } ?: return null
        val top = r.gestures().firstOrNull()?.firstOrNull()
        return HandSeen(FloatArray(42) { if (it % 2 == 0) l[it / 2].x() else l[it / 2].y() },
            r.worldLandmarks().firstOrNull()?.takeIf { it.size == 21 }?.let { w ->
                FloatArray(63) { val p = w[it / 3]; when (it % 3) { 0 -> p.x(); 1 -> p.y(); else -> p.z() } }
            },
            b.width / b.height.toFloat(), top?.categoryName().orEmpty(), top?.score() ?: 0f,
            r.handedness().firstOrNull()?.firstOrNull()?.categoryName() == "Left")
    }

    /**
     * A face that is far away is too small for the model in the whole picture, so it looks at the part around
     * the last place, and when the face isn't there, at one part after the other.
     */
    private fun findFace(g: FaceLandmarker, b: Bitmap, hand: HandSeen?): FaceSeen? {
        val w = b.width; val h = b.height
        val all = FaceLogic.search(w, h)
        val a = part?.takeIf { missed <= 3 } ?: hand?.takeIf { mouth && missed % 2 == 0 }?.joints?.let { j ->
            // the finger may already be on the lips
            FaceLogic.around(j[16] * w, j[17] * h, hypot((j[0] - j[18]) * w, (j[1] - j[19]) * h) * 5, w, h)
        } ?: all[missed / (if (mouth) 2 else 1) % all.size]
        val scale = minOf(1f, 512f / maxOf(a.w, a.h))
        val tw = (a.w * scale).toInt(); val th = (a.h * scale).toInt()
        val t = closeUp?.takeIf { it.width == tw && it.height == th } ?: Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888).also { closeUp = it }
        Canvas(t).drawBitmap(b, Rect(a.x, a.y, a.x + a.w, a.y + a.h), Rect(0, 0, tw, th), smooth)
        val r = g.detectForVideo(BitmapImageBuilder(t).build(), last)
        val l = r.faceLandmarks().firstOrNull()
        if (l == null || l.size < 468) { missed++; return null }
        val points = FloatArray(l.size * 2) { val p = l[it / 2]; if (it % 2 == 0) (a.x + p.x() * a.w) / w else (a.y + p.y() * a.h) / h }
        missed = 0
        part = FaceLogic.follow(a, points, w, h)
        return FaceSeen(points, w / h.toFloat(),
            r.faceBlendshapes().orElse(null)?.firstOrNull()?.associate { it.categoryName() to it.score() }.orEmpty(),
            r.facialTransformationMatrixes().orElse(null)?.firstOrNull()?.let { FaceReader.head(it) })
    }

    fun close() {
        closed = true
        work.post { finder?.close(); finder = null; faces?.close(); faces = null; thread.quitSafely() }
    }

    private fun copy(b: ByteBuffer, old: ByteArray): ByteArray {
        val n = b.remaining()
        return (if (old.size == n) old else ByteArray(n)).also { b.get(it) }
    }
}

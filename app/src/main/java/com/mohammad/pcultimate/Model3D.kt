package com.mohammad.pcultimate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.tan

/** The points and squares of a model. [grid]: this many squares, the first ones, show the net. */
abstract class Mesh(val points: Int, val squares: ShortArray, val grid: Int) {
    val at = FloatArray(points * 3)
    val normal = FloatArray(points * 3)
    val glow = FloatArray(points)
    /** material and iris for each point */
    abstract fun material(i: Int): Float
    abstract fun iris(i: Int): Float

    protected fun light() {
        java.util.Arrays.fill(normal, 0f)
        val q = squares; val p = at; val n = normal
        var i = 0
        while (i < q.size) {
            val a = (q[i].toInt() and 0xFFFF) * 3; val b = (q[i + 1].toInt() and 0xFFFF) * 3
            val c = (q[i + 2].toInt() and 0xFFFF) * 3; val d = (q[i + 3].toInt() and 0xFFFF) * 3
            val ux = p[c] - p[a]; val uy = p[c + 1] - p[a + 1]; val uz = p[c + 2] - p[a + 2]
            val vx = p[d] - p[b]; val vy = p[d + 1] - p[b + 1]; val vz = p[d + 2] - p[b + 2]
            val x = uy * vz - uz * vy; val y = uz * vx - ux * vz; val z = ux * vy - uy * vx
            n[a] += x; n[a + 1] += y; n[a + 2] += z; n[b] += x; n[b + 1] += y; n[b + 2] += z
            n[c] += x; n[c + 1] += y; n[c + 2] += z; n[d] += x; n[d + 1] += y; n[d + 2] += z
            i += 4
        }
    }
}

private fun ByteBuffer.shorts(n: Int) = ShortArray(n) { short }

/** The ready-made face (ICT FaceKit, MIT). */
class FaceMesh private constructor(points: Int, squares: ShortArray, grid: Int, private val rest: FloatArray, private val kinds: ByteArray,
                                   private val moves: Map<String, Move>, /** brows, lids, corners of the mouth (own left first), lower lip, nose */ val holds: IntArray) : Mesh(points, squares, grid) {
    private class Move(val which: ShortArray, val by: FloatArray)

    override fun material(i: Int) = kinds[i * 4].toFloat()
    override fun iris(i: Int) = (kinds[i * 4 + 3].toInt() and 0xFF) / 255f

    fun set(face: Map<String, Float>, lit: FloatArray) {
        rest.copyInto(at)
        val sum = HashMap<String, Float>()
        for ((k, v) in face) FaceControl.of(k)?.moves?.forEach { (m, w) -> sum[m] = minOf((sum[m] ?: 0f) + v * w, 1f) }
        for ((k, w) in sum) {
            val m = moves[k] ?: continue
            for (i in m.which.indices) {
                val p = (m.which[i].toInt() and 0xFFFF) * 3
                at[p] += m.by[i * 3] * w; at[p + 1] += m.by[i * 3 + 1] * w; at[p + 2] += m.by[i * 3 + 2] * w
            }
        }
        for (i in 0 until points) glow[i] = lit[kinds[i * 4 + 1].toInt()] * (kinds[i * 4 + 2].toInt() and 0xFF) / 255f
        light()
    }

    private val holdMoves: Map<String, Array<V3>> by lazy {
        moves.mapValues { (_, m) -> Array(holds.size) { h -> val i = m.which.indexOf(holds[h].toShort()); if (i < 0) V3(0f, 0f, 0f) else V3(m.by[i * 3], m.by[i * 3 + 1], m.by[i * 3 + 2]) } }
    }

    /** Where the [h]th place to take hold of is now. */
    fun hold(h: Int, face: Map<String, Float>): V3 {
        val i = holds[h] * 3
        var p = V3(rest[i], rest[i + 1], rest[i + 2])
        for ((k, v) in face) p += holdBy(h, k) * v
        return p
    }

    /** How far that place goes when a control goes all the way. */
    fun holdBy(h: Int, control: String): V3 {
        var p = V3(0f, 0f, 0f)
        FaceControl.of(control)?.moves?.forEach { (m, w) -> holdMoves[m]?.let { p += it[h] * w } }
        return p
    }

    companion object {
        fun read(bytes: ByteArray): FaceMesh {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            check(b.int == 0x31464D50) { "not a face" } // PMF1
            val n = b.short.toInt() and 0xFFFF; val q = b.short.toInt() and 0xFFFF; val grid = b.short.toInt() and 0xFFFF; val m = b.short.toInt()
            val s = b.float
            val holds = IntArray(8) { b.short.toInt() and 0xFFFF }
            val rest = FloatArray(n * 3) { b.short * s }
            val kinds = ByteArray(n * 4).also { b.get(it) }
            val squares = b.shorts(q * 4)
            val moves = HashMap<String, Move>()
            repeat(m) {
                val name = String(ByteArray(b.get().toInt()).also { b.get(it) })
                val k = b.short.toInt() and 0xFFFF
                val which = b.shorts(k)
                moves[name] = Move(which, FloatArray(k * 3) { b.short * s })
            }
            return FaceMesh(n, squares, grid, rest, kinds, moves, holds)
        }
    }
}

/** The ready-made hand (WebXR Input Profiles, MIT). */
class HandMesh private constructor(points: Int, squares: ShortArray, private val rest: FloatArray, private val joints: ByteArray, private val weights: ByteArray,
                                   val restJoints: List<V3>) : Mesh(points, squares, squares.size / 4) {
    override fun material(i: Int) = 0f
    override fun iris(i: Int) = 0f

    /** [lit]: how much each finger lights up, thumb first */
    fun set(pose: HandRig.Pose, lit: FloatArray) {
        for (i in 0 until points) {
            val p = V3(rest[i * 3], rest[i * 3 + 1], rest[i * 3 + 2])
            var o = V3(0f, 0f, 0f); var g = 0f
            for (k in 0..3) {
                val w = (weights[i * 4 + k].toInt() and 0xFF) / 255f
                if (w == 0f) continue
                val j = joints[i * 4 + k].toInt()
                o += (pose.turns[j] * (p - restJoints[j]) + pose.joints[j]) * w
                // the finger itself, not the part inside the palm
                val finger = if (j in 1..4) 0 else if (j == 0) -1 else (j - 5) / 5 + 1
                if (finger == 0 && j >= 2 || finger > 0 && (j - 5) % 5 >= 1) g += w * lit[finger]
            }
            at[i * 3] = o.x; at[i * 3 + 1] = o.y; at[i * 3 + 2] = o.z
            glow[i] = g
        }
        light()
    }

    companion object {
        fun read(bytes: ByteArray): HandMesh {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            check(b.int == 0x31484D50) { "not a hand" } // PMH1
            val n = b.short.toInt() and 0xFFFF; val q = b.short.toInt() and 0xFFFF; val s = b.float
            val rest = FloatArray(n * 3) { b.short * s }
            val joints = ByteArray(n * 4).also { b.get(it) }; val weights = ByteArray(n * 4).also { b.get(it) }
            val squares = b.shorts(q * 4)
            return HandMesh(n, squares, rest, joints, weights, List(25) { V3(b.float, b.float, b.float) })
        }
    }
}

/** What the stage shows and from where. Colours are red, green, blue from 0 to 1. */
data class Scene(
    val hand: HandShape? = null, val face: Map<String, Float> = emptyMap(),
    /** fingers (thumb first) or parts of the face that light up */
    val lit: List<Float> = emptyList(),
    val yaw: Float = 0f, val pitch: Float = 0f, val roll: Float = 0f,
    /** like a mirror */
    val mirror: Boolean = true,
    /** the real hand's turn, while it is being copied */
    val turn: Turn? = null,
    /** moved up by this part of the stage, away from the buttons */
    val raise: Float = 0f,
    val line: Int = 0xFF3D8CCC.toInt(), val glow: Int = 0xFF00E0FF.toInt(), val back: Int = 0xFF0A1A28.toInt(),
)

/** The camera in front of the virtual hand or face; the same sums on the graphics chip and for the fingers on the screen. */
class Eye(val scene: Scene, val aspect: Float) {
    private val far = if (scene.hand != null) 6.1f else 4.5f
    private val middle = if (scene.hand != null) V3(0f, 0.98f, 0.05f) else V3(0f, 0.02f, -0.1f)
    private val open = 1 / tan(Math.toRadians(13.0)).toFloat()
    val turn = Turn.view(scene.yaw, scene.pitch) * (scene.turn ?: Turn.around(V3(0f, 0f, 1f), scene.roll))
        .let { if (scene.hand == null) Turn.view(FaceControl.head(scene.face)[0], FaceControl.head(scene.face)[1], FaceControl.head(scene.face)[2]) else it }
    private val side = if (scene.mirror) -1f else 1f
    private val sx = if (aspect > 1) open / aspect else open
    private val sy = if (aspect > 1) open else open * aspect

    /** 0 to 1 across and down the stage; and how near it is. */
    fun project(p: V3): V3 {
        val q = turn * (p - middle)
        val w = far - q.z
        return V3((q.x * side * sx / w + 1) / 2, (1 - q.y * sy / w) / 2 - scene.raise, q.z)
    }

    fun matrix(): FloatArray {
        val near = 0.5f; val end = 20f
        val c = turn * middle
        // columns; x is flipped for the mirror
        val m = arrayOf(floatArrayOf(turn.a.x * side, turn.a.y, turn.a.z), floatArrayOf(turn.b.x * side, turn.b.y, turn.b.z),
            floatArrayOf(turn.c.x * side, turn.c.y, turn.c.z), floatArrayOf(-c.x * side, -c.y, -c.z - far))
        val out = FloatArray(16)
        for (k in 0..3) {
            out[k * 4] = m[k][0] * sx; out[k * 4 + 1] = m[k][1] * sy - m[k][2] * 2 * scene.raise
            out[k * 4 + 2] = m[k][2] * -(end + near) / (end - near) + if (k == 3) -2 * end * near / (end - near) else 0f
            out[k * 4 + 3] = -m[k][2]
        }
        return out
    }

    fun normals() = floatArrayOf(turn.a.x * side, turn.a.y, turn.a.z, turn.b.x * side, turn.b.y, turn.b.z, turn.c.x * side, turn.c.y, turn.c.z)
}

/** Both models, read once. */
class Models(val hand: HandMesh, val face: FaceMesh) {
    val rig = HandRig(hand.restJoints)

    companion object {
        @Volatile private var one: Models? = null
        fun get(c: Context): Models = one ?: synchronized(this) {
            one ?: Models(HandMesh.read(c.assets.open("hand3d.bin").use { it.readBytes() }), FaceMesh.read(c.assets.open("face3d.bin").use { it.readBytes() })).also { one = it }
        }
        val ready get() = one
    }
}

/** Draws scenes on its own thread, on a view or into a picture. One for the whole app; it sleeps while nothing changes. */
object Painter {
    private val thread by lazy { HandlerThread("stage").apply { start() } }
    private val work by lazy { Handler(thread.looper) }
    private lateinit var app: Context

    private var display = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var broken = false
    private var program = 0
    private var spots = HashMap<String, Int>()

    private class Buffers(val mesh: Mesh) {
        // the net needs its own four corners for each square; the rest shares its points
        val alone = mesh.grid * 4
        val count = alone + mesh.points
        val moving: ByteBuffer = ByteBuffer.allocateDirect(count * STRIDE).order(ByteOrder.nativeOrder())
        val ids = IntArray(4).also { GLES30.glGenBuffers(3, it, 0) }
        val triangles: Int
        val row = ByteArray(count * STRIDE)
        val into: ByteBuffer = ByteBuffer.wrap(row).order(ByteOrder.nativeOrder())
        var last: Any? = null

        init {
            val still = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count) {
                val p = if (i < alone) mesh.squares[i].toInt() and 0xFFFF else i - alone
                val k = i % 4
                still.put((if (k == 1 || k == 2) 1 else 0).toByte()); still.put((if (k >= 2) 1 else 0).toByte())
                still.put(mesh.material(p).toInt().toByte()); still.put((mesh.iris(p) * 255).toInt().toByte())
            }
            still.position(0)
            val q = mesh.squares; triangles = q.size / 4 * 6
            val index = ByteBuffer.allocateDirect(triangles * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until q.size / 4) for (k in ORDER) index.putInt(if (i < mesh.grid) i * 4 + k else alone + (q[i * 4 + k].toInt() and 0xFFFF))
            index.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[1])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 4, still, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[2])
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, triangles * 4, index, GLES30.GL_STATIC_DRAW)
        }

        fun load() {
            val m = mesh; val o = into
            o.clear()
            for (i in 0 until count) {
                val p = if (i < alone) m.squares[i].toInt() and 0xFFFF else i - alone
                val a = p * 3
                o.putFloat(m.at[a]); o.putFloat(m.at[a + 1]); o.putFloat(m.at[a + 2])
                o.putFloat(m.normal[a]); o.putFloat(m.normal[a + 1]); o.putFloat(m.normal[a + 2])
                o.putFloat(m.glow[p])
            }
            moving.clear(); moving.put(row); moving.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, row.size, moving, GLES30.GL_DYNAMIC_DRAW)
        }
    }

    private var hand: Buffers? = null
    private var face: Buffers? = null

    private fun begin(): Boolean {
        if (context != EGL14.EGL_NO_CONTEXT) return true
        if (broken) return false
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0))
            for (samples in intArrayOf(4, 0)) {
                val c = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
                EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES 3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples, EGL14.EGL_NONE), 0, c, 0, 1, n, 0)
                if (n[0] > 0) { config = c[0]; break }
            }
            context = EGL14.eglCreateContext(display, checkNotNull(config), EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT)
            return true
        } catch (e: Throwable) {
            android.util.Log.e("Painter", "no 3D", e)
            context = EGL14.EGL_NO_CONTEXT; broken = true
            return false
        }
    }

    private fun shader(type: Int, file: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, app.assets.open(file).bufferedReader().use { it.readText() })
        GLES30.glCompileShader(s)
        val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "$file: " + GLES30.glGetShaderInfoLog(s) }
        return s
    }

    private fun prepare() {
        if (program != 0) return
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, "stage.vert"))
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, "stage.frag"))
        listOf("aPos", "aNormal", "aGlow", "aStill").forEachIndexed { i, n -> GLES30.glBindAttribLocation(p, i, n) }
        GLES30.glLinkProgram(p)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES30.glGetProgramInfoLog(p) }
        for (n in listOf("uView", "uTurn", "uSkin", "uLine", "uGlow", "uDot")) spots[n] = GLES30.glGetUniformLocation(p, n)
        program = p
    }

    private fun spot(n: String) = spots[n] ?: -1
    private fun colour(n: String, c: Int) = GLES30.glUniform3f(spot(n), (c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)

    private fun draw(s: Scene, w: Int, h: Int, dot: Float) {
        prepare()
        val models = Models.get(app)
        val b = if (s.hand != null) hand ?: Buffers(models.hand).also { hand = it } else face ?: Buffers(models.face).also { face = it }
        val look = listOf(s.hand, s.face, s.lit)
        if (b.last != look) {
            if (s.hand != null) models.hand.set(models.rig.pose(s.hand), FloatArray(5) { s.lit.getOrElse(it) { 0f } })
            else models.face.set(s.face, FloatArray(9) { s.lit.getOrElse(it) { 0f } })
            b.load(); b.last = look
        }
        val eye = Eye(s, w / h.toFloat())
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor((s.back shr 16 and 255) / 255f, (s.back shr 8 and 255) / 255f, (s.back and 255) / 255f, (s.back ushr 24) / 255f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(spot("uView"), 1, false, eye.matrix(), 0)
        GLES30.glUniformMatrix3fv(spot("uTurn"), 1, false, eye.normals(), 0)
        colour("uSkin", 0xEDF2F7); colour("uLine", s.line); colour("uGlow", s.glow)
        GLES30.glUniform1f(spot("uDot"), dot)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b.ids[0])
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, STRIDE, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, STRIDE, 12)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, STRIDE, 24)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b.ids[1])
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_UNSIGNED_BYTE, false, 4, 0)
        for (i in 0..3) GLES30.glEnableVertexAttribArray(i)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, b.ids[2])
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, b.triangles, GLES30.GL_UNSIGNED_INT, 0)
    }

    /** A view's place to draw on. [failed]: this phone can't show 3D. */
    class Canvas3D(c: Context, private val density: Float, private val failed: () -> Unit) {
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var w = 0
        private var h = 0
        @Volatile private var scene: Scene? = null
        @Volatile private var waiting = false

        init { app = c.applicationContext }

        fun open(t: SurfaceTexture, width: Int, height: Int) = work.post {
            w = width; h = height
            if (!begin()) { failed(); return@post }
            surface = EGL14.eglCreateWindowSurface(display, config, t, intArrayOf(EGL14.EGL_NONE), 0)
            paint()
        }

        fun size(width: Int, height: Int) = work.post { w = width; h = height; paint() }

        /** Only the newest one is drawn when they come faster than the phone can draw. */
        fun show(s: Scene) {
            if (s == scene) return
            scene = s
            if (!waiting) { waiting = true; work.post { waiting = false; paint() } }
        }

        private fun paint() {
            val s = scene ?: return
            if (surface == EGL14.EGL_NO_SURFACE || w == 0 || h == 0) return
            try {
                if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return
                draw(s, w, h, density * 0.42f)
                EGL14.eglSwapBuffers(display, surface)
            } catch (e: Throwable) { android.util.Log.e("Painter", "not drawn", e); failed() }
        }

        fun close(t: SurfaceTexture) = work.post {
            if (surface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface); surface = EGL14.EGL_NO_SURFACE
            }
            t.release()
        }
    }

    /** A small picture with a clear background; [done] comes on the painter's thread, with null when it can't. */
    fun picture(c: Context, s: Scene, size: Int, done: (Bitmap?) -> Unit) {
        app = c.applicationContext
        work.post {
            if (!begin()) { done(null); return@post }
            var to = EGL14.EGL_NO_SURFACE
            try {
                to = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, size, EGL14.EGL_HEIGHT, size, EGL14.EGL_NONE), 0)
                check(EGL14.eglMakeCurrent(display, to, to, context))
                draw(s.copy(back = 0), size, size, 0.8f)
                val b = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
                GLES30.glReadPixels(0, 0, size, size, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, b)
                b.position(0)
                val up = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(b) }
                done(Bitmap.createBitmap(up, 0, 0, size, size, android.graphics.Matrix().apply { postScale(1f, -1f) }, false))
            } catch (e: Throwable) {
                android.util.Log.e("Painter", "no picture", e)
                done(null)
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (to != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, to)
            }
        }
    }

    private const val STRIDE = 28
    private val ORDER = intArrayOf(0, 1, 2, 0, 2, 3)
}

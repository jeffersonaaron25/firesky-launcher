package com.firesky.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader as GShader
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Half
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "FireSkyLive"

/** The baked pictures the landscape shader samples. Same seeds as the paintings. */
private object Bake {
    private const val W = 1280
    private const val H = 720

    private fun rgba(r: Int, g: Int, b: Int, a: Float) = Color.argb((a * 255).roundToInt(), r, g, b)

    /** Stars and aurora share one stream of random numbers in the painting, so they're baked together. */
    fun night(): Pair<Bitmap, Bitmap> {
        val r = Rng(11)
        val hz = H * .74f
        val stars = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val p = Paint()
        Canvas(stars).let { cv ->
            repeat(320) {
                val x = r.next() * W; val y = r.next() * hz * .85; val s = r.next() * 1.4 + .3
                p.color = Color.argb(((r.next() * .7 + .15) * 255).roundToInt(), 255, 255, 255)
                cv.drawRect(x.toFloat(), y.toFloat(), (x + s).toFloat(), (y + s).toFloat(), p)
            }
        }
        val aurora = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        Canvas(aurora).let { cv ->
            cv.drawColor(Color.BLACK)
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
            for (b in 0 until 3) {
                val base = H * (.14f + b * .07f); val ph = r.next() * 6; val f = .004 + r.next() * .003
                var x = 0
                while (x < W) {
                    val y = (base + sin(x * f + ph) * 38 + sin(x * f * 2.3 + ph) * 14).toFloat()
                    val len = (90 + sin(x * .01 + ph) * 40).toFloat()
                    p.shader = LinearGradient(
                        0f, y, 0f, y + len,
                        intArrayOf(rgba(90, 255, 190, 0f), rgba(90, 255, 190, .05f + b * .012f), rgba(60, 140, 255, 0f)),
                        floatArrayOf(0f, .3f, 1f), GShader.TileMode.CLAMP,
                    )
                    cv.drawRect(x.toFloat(), y, x + 3f, y + len, p)
                    x += 3
                }
            }
        }
        return stars to aurora
    }

    fun shimmer(): Bitmap {
        val b = Bitmap.createBitmap(W, 200, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); val p = Paint(); val r = Rng(23)
        repeat(170) {
            p.color = Color.argb(((r.next() * .06 + .02) * 255).roundToInt(), 255, 255, 255)
            val x = r.next() * W; val y = r.next() * 200; val w = 40 + r.next() * 180
            // Wrapped round at the sides too, as the clouds are, since a place's water slides it along.
            for (dx in listOf(0, -W)) cv.drawRect((x + dx).toFloat(), y.toFloat(), (x + dx + w).toFloat(), (y + 1).toFloat(), p)
        }
        return b
    }

    /** Soft puffs that wrap at the sides, so clouds can scroll forever. */
    fun clouds(): Bitmap {
        val w = 1024; val h = 256
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = Rng(5)
        repeat(46) {
            val x = (r.next() * w).toFloat(); val y = (60 + r.next() * 130).toFloat(); val rad = (34 + r.next() * 56).toFloat()
            for (dx in listOf(-w, 0, w)) {
                p.shader = RadialGradient(x + dx, y, rad, rgba(255, 255, 255, .13f), rgba(255, 255, 255, 0f), GShader.TileMode.CLAMP)
                cv.drawCircle(x + dx, y, rad, p)
            }
        }
        return b
    }

    fun rain(): Bitmap {
        val s = 512
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); val r = Rng(9)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 1.4f; strokeCap = Paint.Cap.ROUND }
        repeat(110) {
            val x = (r.next() * s).toFloat(); val y = (r.next() * s).toFloat(); val l = (14 + r.next() * 12).toFloat()
            for (dy in listOf(-s, 0, s)) cv.drawLine(x, y + dy, x, y + dy + l, p)
        }
        return b
    }

    /** Where each name sits in [names]' picture: left, top, right, bottom in its pixels. */
    class Atlas(val bitmap: Bitmap, val rects: FloatArray)

    /** The constellations' names in small capitals, spaced out, white on clear, all on one picture. */
    fun names(names: List<String>, font: android.graphics.Typeface?): Atlas {
        val w = 1024
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = NAME_PX; typeface = font; letterSpacing = .2f
        }
        val cell = (NAME_PX * 1.5f).toInt()
        val rects = FloatArray(names.size * 4)
        var x = 0f; var y = 0f
        val widths = names.map { p.measureText(it.uppercase()) + 8f }
        for (i in names.indices) {
            if (x + widths[i] > w) { x = 0f; y += cell }
            rects[i * 4] = x; rects[i * 4 + 1] = y; rects[i * 4 + 2] = x + widths[i]; rects[i * 4 + 3] = y + cell
            x += widths[i] + 4f
        }
        var h = 1; while (h < y + cell) h *= 2
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        for (i in names.indices) cv.drawText(names[i].uppercase(), rects[i * 4] + 4f, rects[i * 4 + 1] + cell * .72f, p)
        for (i in names.indices) { rects[i * 4] /= w; rects[i * 4 + 2] /= w; rects[i * 4 + 1] /= h; rects[i * 4 + 3] /= h }
        return Atlas(b, rects)
    }

    /** How tall the names are drawn on their picture, in its pixels. */
    const val NAME_PX = 28f

    fun snow(): Bitmap {
        val s = 512
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); val r = Rng(9)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        repeat(70) {
            val x = (r.next() * s).toFloat(); val y = (r.next() * s).toFloat(); val rad = (1 + r.next() * 1.8).toFloat()
            cv.drawCircle(x, y, rad, p)
        }
        return b
    }
}

/** Compiles the shaders and holds the pictures. Works on any GL thread. */
class Painter {
    private var prog = 0
    private var blend = 0
    private val tex = IntArray(16)
    private val fbo = IntArray(9)
    /** Where each of the scene shader's settings is, in the version of it in use (see [setUp]). */
    private var loc = HashMap<String, Int>()
    private val locs = HashMap<Int, HashMap<String, Int>>()
    /**
     * The scene shader's versions for the home screen's motion (see Shader.FRAG): everything but the water's
     * waves, stars and clouds from the baked picture, or only what the water reflects. Made the first time
     * they're wanted; -1 if one couldn't be.
     */
    private var progAll = 0; private var progWater = 0
    /** The version that makes the baked picture, made with the others. */
    private var progBake = 0
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }
    private val halves = ByteBuffer.allocateDirect(POINTS * 4 * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
    /** Another place's heights, buildings and walls, and which one the texture holds now. */
    private val landBuf = ByteBuffer.allocateDirect(Places.DETAIL * 4 * 4 * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
    private var landShown: Places.Land? = null
    private var uploadedRidges = -1
    private var boundsLand: Places.Land? = null
    private val lowest = FloatArray(4)
    private val highest = FloatArray(4)
    private var kind = -1
    private var fxKind = -1
    /** Still picture size and display size. Motion pictures have their own sizes below. */
    private var w = 0; private var h = 0
    private var sw = 0; private var sh = 0
    private var uA = 0; private var uB = 0; private var uMix = 0; private var uFocus = 0; private var uFocusY = 0; private var uTexel = 0
    private var uStill = 0; private var uStillWeight = 0
    /** Whether the land is softened behind the cards in the pictures drawn now: 1, or 0 on the idle screen. */
    var focus = 1f
    /** How much, for the place being drawn: a city's lit windows are fine detail, which softening smears, so it gets less. */
    private var focusK = 1f
    /** Where the land begins, in screen fractions from the top, as the last scene drew it. */
    private var landTop = .6f
    private val sky = FloatArray(9); private val lay = FloatArray(12)
    private val top = FloatArray(4); private val bot = FloatArray(4)

    private var skyProg = 0; private var dotProg = 0; private var curtProg = 0; private var curtT = -1
    private var labelProg = 0
    private val vao = IntArray(7); private val vbo = IntArray(7)
    private var nStars = 0; private var nMilky = 0; private var nLines = 0; private var nDeep = 0
    /** Where each constellation's name is in the picture of them all, and its width and height on screen. */
    private var nameRects = FloatArray(0)
    private val labelBuf = ByteBuffer.allocateDirect(MAX_LABELS * 6 * 5 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    /** The typeface the constellations' names are set in. */
    var font: android.graphics.Typeface? = null
    private val sl = HashMap<String, Int>(); private val dl = HashMap<String, Int>()
    private val dotBuf = ByteBuffer.allocateDirect(Heavens.MAX_DOTS * 8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val sparkBuf = ByteBuffer.allocateDirect(Fireworks.MAX * 8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val curtBuf = ByteBuffer.allocateDirect(Heavens.MAX_CURTAIN * Heavens.CURTAIN_STRIDE * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    /** The real sky to put behind the next scene; null keeps the painted one. */
    var heaven: Heavens.Frame? = null
    /** Which way the clouds drift: 1 leftwards, -1 rightwards, from where the wind at cloud height comes from. */
    var wind = 1f
    private val drift = CloudDrift()
    /** The water's waves, which like the clouds move only while the picture does: stills redrawn later don't jump. */
    private val waves = CloudDrift(CloudDrift.WAVES)
    /** A thunderstorm: darker cloud than rain alone, and on the idle screen, lightning. */
    var storm = false
    /** How bright the lightning is in the next moving frame, where it struck, its shape, and whether the bolt shows. */
    var flash = 0f; var boltX = 640f; var boltShape = 0f; var bolt = false
    /** How hard the wind blows, from [Wind.factor]: 1 is a light breeze. */
    var speed = 1f
    /** A balloon as x, y, radius and how much it shows. */
    val balloon = FloatArray(4)
    /** For measuring, from adb: pieces switched off (see the shader's uOff; 4 the stars redrawn each frame, 8 the focus). */
    @Volatile var off = 0
    /** Music's two colours as r, g, b each, and how strongly the sky takes them. */
    val music = FloatArray(6)
    var musicK = 0f
    private var curtLow = -1; private var curtHigh = -1; private var curtTint = -1
    /** One of the balloon's companions: which ([Sightings]), and where, as the shader takes it. */
    var sightK = Sightings.NONE
    val sight = FloatArray(4)

    private fun shader(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
        val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES30.glGetShaderInfoLog(s) }
        return s
    }

    /** Where made shaders are kept between starts, set before [init]. */
    var shaderDir: File? = null

    /**
     * A shader program, kept once made: the scene's takes the chip about five seconds to make, and the
     * sky can't show until it's made, so every fresh start after the first takes it from where it was kept.
     */
    private fun program(frag: String, vert: String = Shader.VERT): Int {
        val file = shaderDir?.let { File(it, shaderKey(vert, frag) + ".bin") }
        if (file != null) kept(file)?.let { return it }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vert))
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, frag))
        GLES30.glBindAttribLocation(p, 0, "aPos")
        GLES30.glProgramParameteri(p, GLES30.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GLES30.GL_TRUE)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES30.glGetProgramInfoLog(p) }
        if (file != null) runCatching { keep(p, file) }.onFailure { Log.w("FireSkyLive", "couldn't keep a shader", it) }
        return p
    }

    /** Which shader, for which chip and driver: a new FireSky or a TV update makes a new one. */
    private fun shaderKey(vert: String, frag: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-1")
        for (s in listOf(vert, frag, GLES30.glGetString(GLES30.GL_RENDERER).orEmpty(), GLES30.glGetString(GLES30.GL_VERSION).orEmpty())) {
            d.update(s.toByteArray()); d.update(0)
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** The program kept in [file], if the driver still takes it. */
    private fun kept(file: File): Int? {
        if (!file.exists()) return null
        val p = runCatching {
            val bytes = file.readBytes()
            if (bytes.size < 8) return@runCatching 0
            val format = ByteBuffer.wrap(bytes, 0, 4).int
            val buf = ByteBuffer.allocateDirect(bytes.size - 4).order(ByteOrder.nativeOrder())
            buf.put(bytes, 4, bytes.size - 4); buf.position(0)
            val p = GLES30.glCreateProgram()
            GLES30.glProgramBinary(p, format, buf, bytes.size - 4)
            val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] != 0) p else { GLES30.glDeleteProgram(p); 0 }
        }.getOrDefault(0)
        if (p > 0) { file.setLastModified(System.currentTimeMillis()); return p }
        // Not taken, perhaps after a TV update: it's made again and kept anew.
        file.delete()
        return null
    }

    /** Keeps program [p] in [file], written off the drawing thread; only the newest few are kept. */
    private fun keep(p: Int, file: File) {
        val len = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_PROGRAM_BINARY_LENGTH, len, 0)
        if (len[0] <= 0) return
        val buf = ByteBuffer.allocateDirect(len[0]).order(ByteOrder.nativeOrder())
        val got = IntArray(1); val format = IntArray(1)
        GLES30.glGetProgramBinary(p, len[0], got, 0, format, 0, buf)
        if (got[0] <= 0) return
        val bytes = ByteArray(4 + got[0])
        ByteBuffer.wrap(bytes, 0, 4).putInt(format[0])
        buf.position(0); buf.get(bytes, 4, got[0])
        thread(name = "keep-shader", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            runCatching {
                val dir = file.parentFile ?: return@runCatching
                dir.mkdirs()
                val tmp = File(dir, file.name + ".tmp")
                tmp.writeBytes(bytes)
                tmp.renameTo(file)
                dir.listFiles { f -> f.name.endsWith(".bin") }?.sortedByDescending { it.lastModified() }?.drop(KEPT_SHADERS)?.forEach { it.delete() }
            }
        }
    }

    private fun texture(unit: Int, b: Bitmap?, repeatX: Boolean, repeatY: Boolean) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[unit])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, if (repeatX) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, if (repeatY) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE)
        if (b != null) { GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0); b.recycle() }
    }

    /** A picture the scene can be drawn into. */
    private fun target(i: Int, unit: Int, tw: Int, th: Int) {
        texture(unit, null, false, false)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, tw, th, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[i])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[unit], 0)
        check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "no frame buffer" }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    fun init(width: Int, height: Int, cat: Heavens.Catalog?) {
        // A replacement EGL context has no textures or compiled programs from the old one.
        trimmed = false; motionReady = false; idleReady = false
        invalidateBake()
        progBake = 0; progAll = 0; progWater = 0
        hasSky = false; skyProg = 0; dotProg = 0
        locs.clear()
        kind = -1; fxKind = -1; landShown = null; uploadedRidges = -1; boundsLand = null
        sw = width; sh = height
        // The stills are drawn at the screen's own size: at the design's 1280x720, stretched, the land's
        // edges, the city's windows and the stars went soft.
        w = width; h = height
        blend = program(Shader.BLEND)
        GLES30.glUseProgram(blend)
        uA = GLES30.glGetUniformLocation(blend, "uA")
        uB = GLES30.glGetUniformLocation(blend, "uB")
        uMix = GLES30.glGetUniformLocation(blend, "uMix")
        uStill = GLES30.glGetUniformLocation(blend, "uStill")
        uStillWeight = GLES30.glGetUniformLocation(blend, "uStillWeight")
        uFocus = GLES30.glGetUniformLocation(blend, "uFocus")
        uFocusY = GLES30.glGetUniformLocation(blend, "uFocusY")
        uTexel = GLES30.glGetUniformLocation(blend, "uTexel")
        val t0 = SystemClock.uptimeMillis()
        prog = program(Shader.FRAG)
        Log.i("FireSkyLive", "shader made in ${SystemClock.uptimeMillis() - t0} ms")
        GLES30.glUseProgram(prog)
        GLES30.glGenTextures(16, tex, 0)
        GLES30.glGenFramebuffers(9, fbo, 0)

        // Ridge rows are 514 bytes. At the default of 4 each row would start two bytes late.
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2)
        texture(0, null, false, false)
        // Mirrored, so the land can slide sideways as the camera turns without a seam.
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_MIRRORED_REPEAT)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R16F, POINTS, 4, 0, GLES30.GL_RED, GLES30.GL_HALF_FLOAT, null)
        // The other places: a column for every pixel, mirrored at the ends like the ridges.
        texture(9, null, false, false)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_MIRRORED_REPEAT)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, Places.DETAIL, 4, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        if (cat != null) {
            // The real sky is drawn into a picture of its own and brings its own aurora, so the painted
            // stars and aurora would be made and never shown.
            hasSky = true
            target(3, 1, w, h)
            target(4, 11, w / MILKY_DIV, h / MILKY_DIV)
            texture(2, Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), false, false)
        } else {
            val (stars, aurora) = Bake.night()
            texture(1, stars, false, false)
            texture(2, aurora, false, false)
            texture(11, Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), false, false)
        }
        texture(3, Bake.shimmer(), true, false)
        texture(4, Bake.clouds(), true, false)
        texture(5, null, true, true)
        target(0, 6, w, h)
        target(1, 7, w, h)
        // Where a picture is drawn before the land behind the cards is softened into its place.
        target(7, 14, w, h)
        setUp(prog)
        loc = locs.getValue(prog)
        // The baked picture is read on a unit of its own, by the motion's shaders only: the scene's own never
        // reads it, so drawing into it while it's on that unit is safe.
        val units = IntArray(1); GLES30.glGetIntegerv(GLES30.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, units, 0)
        canBake = units[0] > BAKED_UNIT
        if (canBake) { GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + BAKED_UNIT); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[14]) }
        if (cat != null) sky(cat)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quad)
    }

    /** The sky's own programs, and the catalogue on the chip, where it stays. */
    private fun sky(cat: Heavens.Catalog) {
        skyProg = program(Shader.SKY_FRAG, Shader.SKY_VERT)
        dotProg = program(Shader.DOT_FRAG, Shader.DOT_VERT)
        curtProg = program(Shader.CURTAIN_FRAG, Shader.CURTAIN_VERT)
        curtT = GLES30.glGetUniformLocation(curtProg, "uT")
        curtLow = GLES30.glGetUniformLocation(curtProg, "uLow"); curtHigh = GLES30.glGetUniformLocation(curtProg, "uHigh"); curtTint = GLES30.glGetUniformLocation(curtProg, "uTint")
        labelProg = program(Shader.LABEL_FRAG, Shader.LABEL_VERT)
        for (n in listOf("uMode", "uLst", "uSinLat", "uCosLat", "uViewAz", "uSinP", "uCosP", "uR", "uCx", "uCy", "uLim", "uScale", "uClear", "uMilky", "uLines", "uT", "uSpace")) sl[n] = GLES30.glGetUniformLocation(skyProg, n)
        for (n in listOf("uScale", "uMoonL")) dl[n] = GLES30.glGetUniformLocation(dotProg, n)
        GLES30.glGenVertexArrays(7, vao, 0); GLES30.glGenBuffers(7, vbo, 0)
        fun upload(i: Int, data: FloatArray, vararg attrs: Pair<Int, Int>) {
            GLES30.glBindVertexArray(vao[i]); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[i])
            if (data.isNotEmpty()) {
                val b = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(data); b.position(0)
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, b, GLES30.GL_STATIC_DRAW)
            }
            val stride = attrs.sumOf { it.second } * 4; var off = 0
            for ((loc, n) in attrs) { GLES30.glEnableVertexAttribArray(loc); GLES30.glVertexAttribPointer(loc, n, GLES30.GL_FLOAT, false, stride, off); off += n * 4 }
        }
        upload(0, cat.stars, 0 to 2, 1 to 1, 2 to 3); nStars = cat.stars.size / 6
        upload(1, cat.milky, 0 to 2, 1 to 1, 2 to 3); nMilky = cat.milky.size / Heavens.STAR_STRIDE
        upload(2, cat.lines, 0 to 2); nLines = cat.lines.size / 2
        upload(3, FloatArray(0), 0 to 2, 1 to 1, 2 to 4, 3 to 1)
        upload(4, FloatArray(0), 0 to 2, 1 to 1, 2 to 1, 3 to 1)
        upload(5, cat.deep, 0 to 2, 1 to 1, 2 to 3, 3 to 4); nDeep = cat.deep.size / Heavens.DEEP_STRIDE
        upload(6, FloatArray(0), 0 to 2, 1 to 3)
        GLES30.glBindVertexArray(0); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        // The constellations' names, for space.
        val atlas = Bake.names(cat.names, font)
        nameRects = atlas.rects
        nameSize = FloatArray(cat.names.size * 2) { k ->
            val i = k / 2
            if (k % 2 == 0) (atlas.rects[i * 4 + 2] - atlas.rects[i * 4]) * atlas.bitmap.width * NAME_SCALE
            else (atlas.rects[i * 4 + 3] - atlas.rects[i * 4 + 1]) * atlas.bitmap.height * NAME_SCALE
        }
        texture(10, atlas.bitmap, false, false)
        GLES30.glUseProgram(labelProg)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(labelProg, "uNames"), 10)
    }

    private var nameSize = FloatArray(0)

    /** Draws the real sky into its own picture, which the scene then shows behind the land. */
    fun heavens(f: Heavens.Frame, t: Float) {
        if (skyProg == 0) return
        GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(skyProg)
        fun u(n: String, v: Float) = GLES30.glUniform1f(sl.getValue(n), v)
        u("uLst", f.lst); u("uSinLat", f.sinLat); u("uCosLat", f.cosLat); u("uViewAz", (f.viewAz * Math.PI / 180).toFloat())
        u("uSinP", f.sinP); u("uCosP", f.cosP); u("uR", f.r); u("uCx", f.cx); u("uCy", f.cy); u("uLim", f.lim)
        u("uClear", f.clear); u("uMilky", f.milky); u("uLines", f.dark); u("uT", t)
        u("uSpace", if (f.space) 1f else 0f)
        val mode = sl.getValue("uMode")
        // The Milky Way into its own small picture.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[4])
        GLES30.glViewport(0, 0, w / MILKY_DIV, h / MILKY_DIV)
        GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        u("uScale", w / MILKY_DIV / 1280f)
        if (f.milky > .02f) { GLES30.glUniform1i(mode, 1); GLES30.glBindVertexArray(vao[1]); GLES30.glDrawArrays(GLES30.GL_POINTS, 0, nMilky) }
        // Everything else at full size.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[3])
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        u("uScale", w / 1280f)
        if (f.dark > .2f) { GLES30.glUniform1i(mode, 2); GLES30.glBindVertexArray(vao[2]); GLES30.glDrawArrays(GLES30.GL_LINES, 0, nLines) }
        if (f.space && nDeep > 0) { GLES30.glUniform1i(mode, 3); GLES30.glBindVertexArray(vao[5]); GLES30.glDrawArrays(GLES30.GL_POINTS, 0, nDeep) }
        GLES30.glUniform1i(mode, 0); GLES30.glBindVertexArray(vao[0]); GLES30.glDrawArrays(GLES30.GL_POINTS, 0, nStars)
        if (f.space) labels(f)
        if (f.curtainCount > 0) {
            GLES30.glUseProgram(curtProg)
            GLES30.glUniform1f(curtT, t)
            GLES30.glUniform3f(curtLow, music[0], music[1], music[2]); GLES30.glUniform3f(curtHigh, music[3], music[4], music[5])
            GLES30.glUniform1f(curtTint, if (f.musicCurtain) 1f else 0f)
            curtBuf.position(0); curtBuf.put(f.curtain, 0, f.curtainCount * Heavens.CURTAIN_STRIDE); curtBuf.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[4])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, f.curtainCount * Heavens.CURTAIN_STRIDE * 4, curtBuf, GLES30.GL_DYNAMIC_DRAW)
            GLES30.glBindVertexArray(vao[4]); GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, f.curtainCount)
        }
        if (f.dotCount > 0) {
            GLES30.glUseProgram(dotProg)
            GLES30.glUniform1f(dl.getValue("uScale"), w / 1280f)
            GLES30.glUniform3f(dl.getValue("uMoonL"), f.moonLight[0], f.moonLight[1], f.moonLight[2])
            dotBuf.position(0); dotBuf.put(f.dots, 0, f.dotCount * 8); dotBuf.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[3])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, f.dotCount * 32, dotBuf, GLES30.GL_DYNAMIC_DRAW)
            GLES30.glBindVertexArray(vao[3]); GLES30.glDrawArrays(GLES30.GL_POINTS, 0, f.dotCount)
        }
        GLES30.glBindVertexArray(0); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** The constellations' names where they are now, faint, each a quad cut from the picture of them all. */
    private fun labels(f: Heavens.Frame) {
        val n = min(f.labels.size / 3, nameRects.size / 4)
        if (n == 0) return
        labelBuf.position(0)
        var quads = 0
        for (i in 0 until n) {
            val a = f.labels[i * 3 + 2] * NAME_ALPHA
            if (a < .01f || quads >= MAX_LABELS) continue
            val x = f.labels[i * 3]; val y = f.labels[i * 3 + 1]
            val hw = nameSize[i * 2] / 2; val hh = nameSize[i * 2 + 1] / 2
            val u0 = nameRects[i * 4]; val v0 = nameRects[i * 4 + 1]; val u1 = nameRects[i * 4 + 2]; val v1 = nameRects[i * 4 + 3]
            fun v(px: Float, py: Float, u: Float, vv: Float) { labelBuf.put(px); labelBuf.put(py); labelBuf.put(u); labelBuf.put(vv); labelBuf.put(a) }
            v(x - hw, y - hh, u0, v0); v(x + hw, y - hh, u1, v0); v(x - hw, y + hh, u0, v1)
            v(x - hw, y + hh, u0, v1); v(x + hw, y - hh, u1, v0); v(x + hw, y + hh, u1, v1)
            quads++
        }
        if (quads == 0) return
        labelBuf.position(0)
        GLES30.glUseProgram(labelProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE10)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[10])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[6])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quads * 6 * 5 * 4, labelBuf, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindVertexArray(vao[6]); GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, quads * 6)
    }

    fun weather(k: Int) {
        if (k == kind) return
        kind = k
        val b = when (k) { Sky.RAIN -> Bake.rain(); Sky.SNOW -> Bake.snow(); else -> null } ?: return
        if (k == fxKind) { b.recycle(); return }
        fxKind = k
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[5])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0)
        b.recycle()
    }

    /** A version of the scene's shader ready to use: its pictures on their units, and where its settings are. */
    private fun setUp(p: Int) {
        GLES30.glUseProgram(p)
        listOf("uRidge", "uStars", "uAurora", "uShim", "uCloud", "uFx").forEachIndexed { i, n ->
            GLES30.glUniform1i(GLES30.glGetUniformLocation(p, n), i)
        }
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uLand"), 9)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uMilkyW"), 11)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uBaked"), BAKED_UNIT)
        locs[p] = HashMap<String, Int>().also { m -> for (n in UNIFORMS) m[n] = GLES30.glGetUniformLocation(p, n) }
    }

    /** The scene's settings for drawing [f] now, [tw] pixels wide, into version [p] of its shader. */
    private fun scene(f: Flow, tw: Int, t: Float, falling: Boolean, late: Boolean, p: Int = prog, movingMs: Long = -1) {
        GLES30.glUseProgram(p)
        loc = locs.getValue(p)
        // Moving water, clouds and stars all use the same ridge texture between changes of scene.
        val changed = uploadedRidges != f.ridgeVersion
        if (changed) {
            halves.position(0)
            for (i in 0 until 4) { val r = f.ridge[i]; for (j in 0 until POINTS) halves.put(Half.toHalf(r[j])) }
            halves.position(0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, POINTS, 4, GLES30.GL_RED, GLES30.GL_HALF_FLOAT, halves)
            uploadedRidges = f.ridgeVersion
        }
        // Another place's land goes up only when it changes: it stays put while the sky moves.
        val land = f.land
        if (land != null && land !== landShown) {
            landBuf.position(0)
            for (i in 0 until 4) for (j in 0 until Places.DETAIL) {
                landBuf.put(Half.toHalf(land.height[i][j])); landBuf.put(Half.toHalf(land.seed[i][j]))
                landBuf.put(Half.toHalf(land.wall[i][j])); landBuf.put(0.toShort())
            }
            landBuf.position(0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE9)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[9])
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, Places.DETAIL, 4, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, landBuf)
            landShown = land
        }

        val v = f.col
        for (i in 0 until 9) sky[i] = v[i] / 255f
        for (i in 0 until 12) lay[i] = v[9 + i] / 255f
        // Where each ridge begins and ends on screen, with a pixel or two to spare for its soft edge.
        val hv = heaven
        val hz = 720f * v[Sky.HZ] + (hv?.lift ?: 0f)
        // The horizon moves with the camera, but these height ranges belong to the land.
        if (boundsLand !== land || (land == null && changed)) {
            for (i in 0 until 4) {
                val r = land?.height?.get(i) ?: f.ridge[i]
                var lo = r[0]; var hi = r[0]
                for (j in 1 until r.size) { if (r[j] < lo) lo = r[j]; if (r[j] > hi) hi = r[j] }
                lowest[i] = lo; highest[i] = hi
            }
            boundsLand = land
        }
        for (i in 0 until 4) {
            val base = if (land != null) hz + land.base[i] else hz - (3 - i) * 30f
            top[i] = base - highest[i] - 3f; bot[i] = base - lowest[i] + 3f
        }
        GLES30.glUniform1i(loc.getValue("uSpace"), if (land?.kind == Places.SPACE) 1 else 0)
        GLES30.glUniform1i(loc.getValue("uOff"), off)
        // Music's colours only in the moving picture of the idle screen.
        GLES30.glUniform4f(loc.getValue("uMusic"), music[0], music[1], music[2], if (falling) musicK else 0f)
        GLES30.glUniform3f(loc.getValue("uMusicB"), music[3], music[4], music[5])
        // The softening behind the cards starts where the land does, roughly: a little below its highest
        // peak, so a lone peak stays mostly sharp and the body of the land goes soft. Space has none.
        landTop = if (land?.kind == Places.SPACE) 2f else ((top.min() + 40f) / 720f).coerceIn(.2f, .95f)
        focusK = if (land?.kind == Places.CITY) .35f else 1f
        // Rain and snow frozen in a still would look like scratches, so a still shows just their clouds.
        // Space has no weather at all: it shows only in the corner of the screen.
        val space = land?.kind == Places.SPACE
        val k = if (space) Sky.CLEAR else kind.coerceAtLeast(0)
        val shown = if (!falling && (k == Sky.RAIN || k == Sky.SNOW)) Sky.CLOUDY else k
        GLES30.glUniform1fv(loc.getValue("uTop"), 4, top, 0)
        GLES30.glUniform1fv(loc.getValue("uBot"), 4, bot, 0)
        GLES30.glUniform3fv(loc.getValue("uSky"), 3, sky, 0)
        GLES30.glUniform3fv(loc.getValue("uLay"), 4, lay, 0)
        GLES30.glUniform4f(loc.getValue("uHaze"), v[21] / 255f, v[22] / 255f, v[23] / 255f, v[24])
        GLES30.glUniform3f(loc.getValue("uCore"), v[Sky.CORE] / 255f, v[Sky.CORE + 1] / 255f, v[Sky.CORE + 2] / 255f)
        GLES30.glUniform3f(loc.getValue("uGlow"), v[Sky.GLOW] / 255f, v[Sky.GLOW + 1] / 255f, v[Sky.GLOW + 2] / 255f)
        GLES30.glUniform3f(loc.getValue("uCloudC"), v[Sky.CLOUD] / 255f, v[Sky.CLOUD + 1] / 255f, v[Sky.CLOUD + 2] / 255f)
        // The sun where it really is, when the real sky is drawn.
        // The painted sun keeps its height above the place's own horizon, as the real sky does.
        val sunY = hv?.sunY ?: (v[Sky.SUN_Y] + Places.HORIZON / 720f)
        GLES30.glUniform2f(loc.getValue("uSunP"), hv?.sunX ?: v[Sky.SUN_X], sunY)
        // Whether the sun stands clear of the land: the highest ground under it, against its disc.
        run {
            val sx = (hv?.sunX ?: v[Sky.SUN_X]) * 1280f; val sy = sunY * 720f; val r = v[Sky.SUN_R]
            var ground = 9999f
            if (sx in 0f..1280f) for (i in 0 until 4) {
                val base = if (land != null) hz + land.base[i] else hz - (3 - i) * 30f
                val hgt = if (land != null) land.height[i][(sx + (hv?.pan ?: 0f)).toInt().coerceIn(0, Places.DETAIL - 1)]
                    else f.ridge[i][(sx / 1280f * (POINTS - 1)).toInt().coerceIn(0, POINTS - 1)]
                ground = minOf(ground, base - hgt)
            }
            GLES30.glUniform1f(loc.getValue("uSunVis"), ((ground - (sy - r)) / (2 * r)).coerceIn(0f, 1f))
        }
        GLES30.glUniform1f(loc.getValue("uHz"), v[Sky.HZ])
        // Mountains have water below them only in some lights; other places have it or don't.
        GLES30.glUniform1f(loc.getValue("uWater"), if (land != null) (if (land.water != null) 1f else 0f) else v[Sky.WATER])
        GLES30.glUniform1i(loc.getValue("uPlace"), if (land != null) 1 else 0)
        if (land != null) {
            GLES30.glUniform1fv(loc.getValue("uBase"), 4, land.base, 0)
            GLES30.glUniform1fv(loc.getValue("uHazeH"), 4, land.haze, 0)
            GLES30.glUniform1fv(loc.getValue("uWin"), 4, land.windows, 0)
        }
        GLES30.glUniform1f(loc.getValue("uLit"), f.lit)
        GLES30.glUniform1f(loc.getValue("uWl"), land?.water ?: 0f)
        GLES30.glUniform1i(loc.getValue("uFront"), land?.front ?: 4)
        GLES30.glUniform1f(loc.getValue("uRipple"), if (land?.water != null) 1f else 0f)
        // Plains have the wind in the grass and the trees, leaning the way the clouds drift, further the harder it blows.
        val plains = land?.kind == Places.PLAINS
        val forest = land?.kind == Places.FOREST
        // The wind's gusts show on the plains' grass, and in a moving picture on the desert's sand too.
        GLES30.glUniform1f(loc.getValue("uGrass"), if (plains) 1f else if (land?.kind == Places.DESERT) .7f else 0f)
        // The forest's nearest trees move less than the plains' lone ones: they stand close and shelter each other.
        GLES30.glUniform1f(loc.getValue("uSway"), (if (plains) 1.7f else if (forest) 1.1f else 0f) * speed.coerceAtMost(2f) * wind)
        GLES30.glUniform1i(loc.getValue("uSwayL"), if (forest) 3 else 2)
        GLES30.glUniform1i(loc.getValue("uDesert"), if (land?.kind == Places.DESERT) 1 else 0)
        // Sand off the crests, in the stills as well as the motion, so the motion starting or stopping changes nothing.
        GLES30.glUniform1f(loc.getValue("uSand"), if (land?.kind == Places.DESERT) (.5f + .25f * speed).coerceAtMost(1.2f) else 0f)
        // The light a place's water catches: the sun when it's up, laying a path the lower it is, else the moon in its phase.
        var lx = 0f; var ly = 0f; var la = 0f; var lr = .86f; var lg = .9f; var lb = 1f
        if (land?.water != null) {
            val sunA = if (hv != null && !hv.sunIn) 0f else v[Sky.SUN_A]
            if (sunA > .05f) {
                lx = (hv?.sunX ?: v[Sky.SUN_X]) * 1280f; ly = sunY * 720f
                la = sunA * (.25f + .75f * (ly / 720f / .6f).coerceIn(0f, 1f))
                lr = v[Sky.CORE] / 255f; lg = v[Sky.CORE + 1] / 255f; lb = v[Sky.CORE + 2] / 255f
            } else if (hv != null) {
                for (k in 0 until hv.dotCount) if (hv.dots[k * 8 + 7] == 1f) {
                    lx = hv.dots[k * 8]; ly = hv.dots[k * 8 + 1]
                    la = hv.dots[k * 8 + 6] * (.3f + .7f * (hv.moonLight[2] + 1f) / 2f)
                }
            } else if (v[Sky.MOON] > .05f) { lx = .8f * 1280f; ly = .18f * 720f; la = v[Sky.MOON] * .8f }
        }
        GLES30.glUniform3f(loc.getValue("uLight"), lx, ly, la)
        GLES30.glUniform3f(loc.getValue("uLightC"), lr, lg, lb)
        // The real sky carries its own brightness for dusk, moonlight and cloud; the painted one fades by time of day.
        GLES30.glUniform1f(loc.getValue("uStarA"), if (hv != null) 1f else v[Sky.STARS])
        GLES30.glUniform1f(loc.getValue("uAuroraA"), if (hv != null) 0f else v[Sky.AURORA])
        GLES30.glUniform1f(loc.getValue("uMoon"), if (hv != null) 0f else v[Sky.MOON])
        GLES30.glUniform1f(loc.getValue("uSunA"), if (hv != null && !hv.sunIn) 0f else v[Sky.SUN_A])
        GLES30.glUniform1f(loc.getValue("uPan"), hv?.pan ?: 0f)
        GLES30.glUniform1f(loc.getValue("uLift"), hv?.lift ?: 0f)
        // Preparing a band of static land must not advance the clouds or water between pictures.
        val now = SystemClock.uptimeMillis()
        GLES30.glUniform1f(loc.getValue("uDrift"), if (p == progBake) drift.at else drift.step(now, wind * speed, movingMs))
        GLES30.glUniform1f(loc.getValue("uWave"), if (p == progBake) waves.at else waves.step(now, 1f, movingMs))
        GLES30.glUniform1f(loc.getValue("uSlant"), Wind.slant(wind, speed))
        // The balloon only drifts across the moving picture: caught in a still, it would hang there.
        GLES30.glUniform4f(loc.getValue("uBalloon"), balloon[0], balloon[1], balloon[2], if (falling && !space) balloon[3] else 0f)
        // The same for the others: only in the moving picture.
        GLES30.glUniform1i(loc.getValue("uSightK"), if (falling && !space) sightK else Sightings.NONE)
        GLES30.glUniform4f(loc.getValue("uSight"), sight[0], sight[1], sight[2], sight[3])
        GLES30.glUniform1f(loc.getValue("uSunR"), v[Sky.SUN_R])
        GLES30.glUniform1f(loc.getValue("uAa"), 1280f / tw)
        GLES30.glUniform1f(loc.getValue("uT"), t)
        GLES30.glUniform1f(loc.getValue("uDim"), if (storm && k == Sky.RAIN) STORM_DIM else Sky.dimOf(k))
        // Lightning is only in the moving picture: caught in a still, it would stay on screen.
        val lit = if (falling && storm && !space) flash else 0f
        GLES30.glUniform1f(loc.getValue("uFlash"), lit)
        GLES30.glUniform3f(loc.getValue("uBolt"), boltX, boltShape, if (bolt) lit else 0f)
        GLES30.glUniform1f(loc.getValue("uLate"), if (late) .8f else 1f)
        GLES30.glUniform1i(loc.getValue("uKind"), shown)
    }

    /** Draws the scene once, into one of the two still pictures. */
    fun still(f: Flow, slot: Int, t: Float, late: Boolean) {
        stillBegin(f, t, late)
        stillBand(0, 1)
        stillEnd(slot)
    }

    /**
     * A still drawn a band at a time, a band a frame, so the chip is never busy for long enough to hold
     * up the cards. The scene's settings are made once, here, so every band matches.
     */
    fun stillBegin(f: Flow, t: Float, late: Boolean) {
        // Stills overwrite the same scratch texture used for the motion background.
        invalidateBake()
        scene(f, w, t, false, late)
    }

    /** Band [i] of [n], from the bottom of the picture, sent to the chip now rather than saved up. */
    fun stillBand(i: Int, n: Int) {
        GLES30.glUseProgram(prog)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[7])
        GLES30.glViewport(0, 0, w, h)
        val y0 = h * i / n; val y1 = h * (i + 1) / n
        if (n > 1) { GLES30.glEnable(GLES30.GL_SCISSOR_TEST); GLES30.glScissor(0, y0, w, y1 - y0) }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        if (n > 1) GLES30.glFlush()
    }

    /** The bands drawn, the picture softened behind the cards into still [slot]. */
    fun stillEnd(slot: Int) {
        soften(14, w, h, fbo[slot])
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /**
     * Most of the scene stands still between frames of the home screen's motion: the land, and the sky but
     * for its stars. So it's drawn once into a picture of its own, in the still pictures' spare one, and
     * each frame takes it from there, working out only the water's waves, the clouds and the stars.
     */
    private var baked = false
    private var canBake = false
    /** The next band of the picture being drawn, or -1 when none is. */
    private var bakeBand = -1

    /** The picture of the scene is no use: something else was drawn in its place, or the scene has changed. */
    fun invalidateBake() { baked = false; bakeBand = -1 }

    /** The light has moved on a little: the picture is drawn again a band at a time, used meanwhile as it is. */
    fun refreshBake() { if (baked && bakeBand < 0) bakeBand = 0 }

    /**
     * Draws the next band of the picture of the scene, if one is due, and says whether there's a picture to
     * use. Drawn whole at the screen's size it keeps the chip busy for a tenth of a second or more, long
     * enough to hold up the motion, so it's drawn a band a frame.
     */
    fun bakeStep(f: Flow, t: Float, late: Boolean): Boolean {
        val mode = bakeMode(f.land)
        if (mode == 0 || motionProgram(mode) <= 0) return true
        if (baked && bakeBand < 0) return true
        if (bakeBand < 0) bakeBand = 0
        scene(f, w, t, false, late, progBake)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[7])
        GLES30.glViewport(0, 0, w, h)
        val y0 = h * bakeBand / BAKE_BANDS; val y1 = h * (bakeBand + 1) / BAKE_BANDS
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST); GLES30.glScissor(0, y0, w, y1 - y0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glFlush()
        // Leave a fresh frame for the first motion part, even after the final startup band.
        val hadPicture = baked
        if (++bakeBand == BAKE_BANDS) { bakeBand = -1; baked = true }
        return hadPicture
    }

    /** For measuring, from adb: the motion drawn this wide, rather than as its place suits; 0 for that. */
    @Volatile var motionWidth = 0

    /**
     * The motion is drawn at the screen's own size where the picture of the scene holds the land and the
     * sky, so it's as sharp as a still; where the land is drawn afresh each frame, like the plains' grass
     * in the wind, at the design's 1280x720, which the chip can keep up with.
     */
    fun fitMotion(land: Places.Land?) {
        val want = if (motionWidth > 0) min(sw, motionWidth) else if (bakeMode(land) == 2) sw else min(sw, AMBIENT_W)
        if (!motionReady || want != aw) ambientSize(want)
    }

    /**
     * How a frame of motion is drawn for [land]: 0 all of it as a still is, 1 what the water reflects from
     * the picture and the rest as a still, 2 everything but the water's waves, the stars and clouds from
     * it. Land that moves itself, like the plains' grass, can't come from a picture; nor can space, which
     * doesn't move, and water with rocks in front of it is reflected without them.
     */
    private fun bakeMode(land: Places.Land?): Int {
        if (!canBake || off and 16 != 0) return 0
        return when (land?.kind) {
            null -> 2
            Places.DESERT, Places.SPACE -> 0
            Places.PLAINS, Places.FOREST -> if (land.water != null) 1 else 0
            else -> if (land.front < 4) 1 else 2
        }
    }

    /**
     * The motion's version of the shader for [mode] (see [bakeMode]), with the one that makes its picture,
     * made the first time; 0 or less if they can't be.
     */
    private fun motionProgram(mode: Int): Int {
        if (progBake == 0) progBake = variant("#define BAKE\n")
        if (progBake < 0) return -1
        var p = if (mode == 2) progAll else progWater
        if (p == 0) {
            p = variant("#define MOTION\n" + if (mode == 2) "#define MOTION_ABOVE\n" else "")
            if (mode == 2) progAll = p else progWater = p
        }
        return p
    }

    /** The scene's shader with [defs] at its top, ready to use; -1 if it couldn't be made. */
    private fun variant(defs: String): Int {
        val t0 = SystemClock.uptimeMillis()
        val p = runCatching { program(Shader.FRAG.replaceFirst("#version 300 es\n", "#version 300 es\n$defs")) }
            .onFailure { Log.w("FireSkyLive", "a version of the scene's shader couldn't be made", it) }.getOrDefault(-1)
        if (p > 0) setUp(p)
        Log.i("FireSkyLive", "shader ${defs.lines().filter { it.isNotBlank() }.joinToString(" ") { it.removePrefix("#define ") }} made in ${SystemClock.uptimeMillis() - t0} ms")
        return p
    }

    /**
     * The motion's shaders made ahead of time, one a call, while nothing is moving: made the moment the
     * motion first starts, the chip is busy for long enough that the cards could stutter. False once all are.
     */
    fun prewarm(): Boolean {
        if (!canBake || progBake < 0) return false
        return when {
            progBake == 0 -> { progBake = variant("#define BAKE\n"); progBake > 0 }
            progAll == 0 -> { motionProgram(2); true }
            progWater == 0 -> { motionProgram(1); true }
            else -> false
        }
    }

    /** The pictures given back while another app is in front, which are made again on the way back. */
    private var trimmed = false
    private var hasSky = false
    private var motionReady = false
    private var idleReady = false

    /**
     * Another app is in front: every picture but the two stills goes, which on a 1080p TV is about 20 MB the
     * app in front can have. The stills stay, so coming back puts the home screen up at once.
     */
    fun trim() {
        if (trimmed || w == 0) return
        trimmed = true
        motionReady = false; idleReady = false
        invalidateBake()
        val units = if (hasSky) intArrayOf(1, 11, 8, 12, 13, 15, 14) else intArrayOf(8, 12, 13, 15, 14)
        for (u in units) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + u)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[u])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 1, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        }
    }

    /** Restore just the sky and still scratch space. Motion and idle targets wait for first use. */
    fun untrim() {
        if (!trimmed) return
        trimmed = false
        if (hasSky) { target(3, 1, w, h); target(4, 11, w / MILKY_DIV, h / MILKY_DIV) }
        target(7, 14, w, h)
    }

    /** What's on screen, picture [from] giving way to [to] by [mix], kept as still [slot] without drawing the scene again. */
    fun keep(from: Int, to: Int, mix: Float, stillWeight: Float, slot: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[slot])
        present(from, to, mix, w, h, 6 + (1 - slot), stillWeight)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun present(a: Int, b: Int, mix: Float, vw: Int = sw, vh: Int = sh, still: Int = a, stillWeight: Float = 0f) {
        GLES30.glUseProgram(blend)
        GLES30.glUniform1i(uA, a)
        GLES30.glUniform1i(uB, b)
        GLES30.glUniform1f(uMix, mix)
        GLES30.glUniform1i(uStill, still)
        GLES30.glUniform1f(uStillWeight, stillWeight)
        // The pictures are already softened where they should be.
        GLES30.glUniform1f(uFocus, 0f)
        // A step of the picture shown: the half-size one, stretched, has steps twice as big.
        val tw = when (a) { 8 -> DRIFT_W; 12, 13 -> aw; else -> w }; val th = when (a) { 8 -> DRIFT_H; 12, 13 -> ah; else -> h }
        GLES30.glUniform2f(uTexel, 1f / tw, 1f / th)
        GLES30.glViewport(0, 0, vw, vh)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** One of the still pictures, black: what the very first picture fades in from. */
    fun black(slot: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[slot])
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 1f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Puts a still on the screen, or a fade between the two. */
    fun show(from: Int, to: Int, mix: Float) = present(6 + from, 6 + to, mix)

    /**
     * The idle screen's picture as last drawn, kept as still [slot]: leaving the idle screen starts from
     * exactly what's on screen, music's colours and all, rather than a fresh picture without them.
     */
    fun keepIdle(slot: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[slot])
        present(8, 8, 0f, w, h)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** The idle picture again, as last drawn, for a frame in which only the fireworks move. */
    fun again() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        present(8, 8, 0f)
    }

    /** Fireworks straight over the picture on screen, as light added to it. */
    fun sparks(d: FloatArray, n: Int) {
        if (n <= 0 || dotProg == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, sw, sh)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_ONE, GLES30.GL_ONE, GLES30.GL_ZERO, GLES30.GL_ONE)
        GLES30.glUseProgram(dotProg)
        GLES30.glUniform1f(dl.getValue("uScale"), sw / 1280f)
        sparkBuf.position(0); sparkBuf.put(d, 0, n * 8); sparkBuf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[3])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 32, sparkBuf, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindVertexArray(vao[3]); GLES30.glDrawArrays(GLES30.GL_POINTS, 0, n)
        GLES30.glBindVertexArray(0); GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** The size of the three Home motion targets, selected by [fitMotion]. */
    private var aw = AMBIENT_W; private var ah = AMBIENT_H

    private fun ambientSize(width: Int) {
        aw = min(w, width); ah = aw * h / w
        target(5, 12, aw, ah)
        target(6, 13, aw, ah)
        target(8, 15, aw, ah)
        motionReady = true
    }

    /** How many parts a frame of motion is drawn in (see [ambientBegin]). */
    val motionParts get() = MOTION_PARTS

    /** The version of the shader the frame of motion under way is drawn with. */
    private var motionUse = 0

    /**
     * Starts a frame of motion: its settings, and the first of its [MOTION_PARTS] parts, from the bottom.
     * Drawn whole, a frame takes the chip longer than the twentieth of a second between the fades on
     * screen; a part on each of the frames running, each has time to spare. Nothing else is drawn with
     * its shader in between.
     */
    fun ambientBegin(f: Flow, t: Float, late: Boolean, movingMs: Long) {
        val mode = bakeMode(f.land)
        val mp = if (mode > 0) motionProgram(mode) else 0
        // The picture comes first (see [bakeStep]); without it, the frame is drawn as a still is.
        motionUse = if (mp > 0 && baked) mp else prog
        scene(f, aw, t, false, late, motionUse, movingMs)
        ambientPart(0)
    }

    /** Part [i] of the frame of motion under way. */
    fun ambientPart(i: Int) {
        GLES30.glUseProgram(motionUse)
        motionRows(ah * i / MOTION_PARTS, ah * (i + 1) / MOTION_PARTS)
    }

    /** The frame of motion's last part, and the whole softened into motion picture [slot] (0 or 1). */
    fun ambientEnd(slot: Int) {
        ambientPart(MOTION_PARTS - 1)
        soften(15, aw, ah, fbo[5 + slot])
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun motionRows(y0: Int, y1: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[8])
        GLES30.glViewport(0, 0, aw, ah)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST); GLES30.glScissor(0, y0, aw, y1 - y0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /**
     * Copies the picture on texture unit [src] into [dst], softening the land behind the cards as it
     * goes when [focus] is up. Done once per picture, so putting it on screen costs next to nothing.
     */
    private fun soften(src: Int, sw: Int, sh: Int, dst: Int) {
        GLES30.glUseProgram(blend)
        GLES30.glUniform1i(uA, src); GLES30.glUniform1i(uB, src); GLES30.glUniform1f(uMix, 0f)
        GLES30.glUniform1i(uStill, src); GLES30.glUniform1f(uStillWeight, 0f)
        GLES30.glUniform1f(uFocus, if (off and 8 != 0) 0f else focus * focusK)
        GLES30.glUniform1f(uFocusY, landTop)
        GLES30.glUniform2f(uTexel, 1f / sw, 1f / sh)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dst)
        GLES30.glViewport(0, 0, sw, sh)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** The first fade needs the original still as well as both motion pictures. */
    fun ambientShow(from: Int, to: Int, mix: Float, still: Int, stillWeight: Float) =
        present(from, to, mix, still = 6 + still, stillWeight = stillWeight)

    /** The old way, for measuring from adb: each frame drawn straight onto the screen at its full size. */
    fun ambient(f: Flow, t: Float, late: Boolean) {
        run {
            scene(f, sw, t, false, late)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, sw, sh)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    /** The moving scene for the idle screen: a smaller picture, stretched. */
    fun moving(f: Flow, t: Float, late: Boolean) {
        if (!idleReady) {
            target(2, 8, DRIFT_W, DRIFT_H)
            idleReady = true
        }
        scene(f, DRIFT_W, t, true, late)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[2])
        GLES30.glViewport(0, 0, DRIFT_W, DRIFT_H)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        present(8, 8, 0f)
    }

    private companion object {
        /** How much smaller the Milky Way's own picture is than the screen, each way. */
        const val MILKY_DIV = 4
        /** Names on screen at once, at most, and how strongly they show. */
        const val MAX_LABELS = 64
        const val NAME_ALPHA = .42f
        /** The backdrop's units per pixel of the names' picture: they stand about 9 tall on the 720-high screen. */
        const val NAME_SCALE = .45f
        /** How many made shaders are kept: the scene's four versions and the sky's few, with room for one update. */
        const val KEPT_SHADERS = 16
        /** How many parts a frame of motion is drawn in, one a frame on screen. */
        const val MOTION_PARTS = 3
        /** How many bands the picture of the scene is drawn in, one a frame of motion. */
        const val BAKE_BANDS = 8
        /** The unit the baked picture is read on: past the sixteen the rest use. */
        const val BAKED_UNIT = 16
        /** The scene shader's settings, looked up in each version of it. */
        val UNIFORMS = listOf(
            "uTop", "uBot", "uSky", "uLay", "uHaze", "uCore", "uGlow", "uCloudC", "uSunP", "uHz", "uWater", "uStarA",
            "uAuroraA", "uMoon", "uSunA", "uSunR", "uAa", "uT", "uDim", "uLate", "uKind", "uPan", "uLift", "uDrift", "uWave", "uFlash", "uBolt",
            "uSlant", "uBalloon", "uPlace", "uBase", "uHazeH", "uWin", "uLit", "uWl", "uFront", "uRipple", "uLight", "uLightC", "uGrass", "uSway",
            "uSwayL", "uDesert", "uSand", "uSunVis", "uSightK", "uSight", "uSpace", "uMusic", "uMusicB", "uOff",
        )
        const val DRIFT_W = 960
        const val DRIFT_H = 540
        /** The home screen's motion is drawn at the design's own size: half size showed as a blur on water and city lights. */
        const val AMBIENT_W = 1280
        const val AMBIENT_H = 720
        /** A storm greys the scene more than rain does. */
        const val STORM_DIM = .36f
    }
}

/**
 * The home screen's backdrop. It's a still picture, so the graphics chip is free for the tiles.
 * Changing tile draws the new scene once and fades to it. Only the idle screen, with no tiles to
 * draw, moves: the land drifts and rain and snow fall. Everything happens on its own thread.
 */
class LiveView(ctx: Context, private val onFail: () -> Unit, private val onDrawn: () -> Unit) : TextureView(ctx), TextureView.SurfaceTextureListener {
    private val thread = HandlerThread("live").apply { start() }
    private val h = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())

    private val flow = Flow()
    // Confine the preview to the renderer. The clock, weather, and other viewers of Heavens.now()
    // still see the real time. Reuse the same sky, land, textures and banded still drawing.
    private var previewAt: Long? = null
    private fun skyTime() = previewAt ?: Heavens.now()
    private fun minuteNow(): Float {
        val c = Calendar.getInstance().apply { timeInMillis = skyTime() }
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) + c.get(Calendar.SECOND) / 60f
    }

    private fun lateNow() = Calendar.getInstance().apply { timeInMillis = skyTime() }.get(Calendar.HOUR_OF_DAY).let { it >= 23 || it < 5 }

    fun preview(at: Long?) = h.post {
        if (at == previewAt || !active || idle) return@post
        previewAt = at
        scene(if (Prefs.motion) FADE_S else 0f)
    }
    private val painter = Painter()
    private var sun = Sky.DEFAULT_SUN
    /** The tile settled on, whose place is shown. */
    private var focusId: String? = null
    private var kind = Sky.CLEAR

    private var dpy: EGLDisplay? = null
    private var ctxGl: EGLContext? = null
    private var surf: EGLSurface? = null
    private var ready = false
    private var active = true
    private var parked = true
    private var dirty = false
    private var lastNs = 0L
    private var odd = false
    /** Coming back, the picture is empty until a new frame has reached the screen. */
    private var waiting = true

    private var cur = 0
    private var fade = -1f
    private var fadeS = FADE_S
    private var queued = -1f
    private var idle = false

    /** The real sky: the catalogue, the camera, and this moment of it. */
    private var cat: Heavens.Catalog? = null
    private val view = Heavens.View()
    private val skyF = Heavens.Frame()
    private var cloud = 0
    private var windFrom: Int? = null
    /** How far the real sky's camera has moved the land down the screen, in the backdrop's 720 units. */
    @Volatile var lift = 0f
        private set
    private var windKmh = 10f
    /** Wind asked for over ADB, in place of the forecast's. */
    private var windTest: Float? = null
    /** How long the idle screen has been up, and whether a balloon is out this morning. */
    private var idleS = 0f
    private var balloonOut = false
    /** What else might cross the idle screen this time, and a number of this idle screen's own. */
    private var sightCan: List<Int> = emptyList()
    private var sightRun = 0
    /** New Year's fireworks are due, looked at once a second; and they're being drawn over the home screen. */
    private var fwOn = false
    private var sparkling = false
    private val sparkDots = FloatArray(Fireworks.MAX * 8)
    private var sparkN = 0
    private var fwFrom = 0L; private var fwDrawn = 0; private var fwWorkNs = 0L; private var fwWorstNs = 0L
    private val fireworks get() = fwOn || Fireworks.busy

    /** Moves the fireworks on and gathers their sparks, dimmed by cloud and by the shade the backdrop paints in. */
    private fun stepFireworks(dt: Float) {
        sparkN = 0
        val clear = 1f - .75f * (Heavens.cloudTest ?: cloud) / 100f
        Fireworks.step(dt, fwOn) { x, y, size, r, g, b, a ->
            if (sparkN < Fireworks.MAX) {
                val o = sparkN * 8
                sparkDots[o] = x; sparkDots[o + 1] = y; sparkDots[o + 2] = size
                sparkDots[o + 3] = r; sparkDots[o + 4] = g; sparkDots[o + 5] = b
                sparkDots[o + 6] = a * clear * Fireworks.shade(x, y); sparkDots[o + 7] = 0f
                sparkN++
            }
        }
    }

    private var storm = false
    /** A storm asked for over ADB, to see one without waiting for the weather. */
    private var stormTest = false
    private val lightning = Storm()
    /** Something in the sky is moving, so the backdrop is drawing frames until it stops. */
    private var animating = false
    private var skyAcc = 0f
    private var frameN = 0
    private var lastSkyDraw = 0L
    /** How the last stretch of movement went: frames drawn, and the time they took. */
    private var animFrom = 0L
    private var animDrawn = 0
    private var animWorkNs = 0L
    private var animWorstNs = 0L

    /*
     * The home screen's gentle motion. Left alone for a few seconds with nothing open over it, the
     * picture moves at a low frame rate where something in it naturally would: water, a city's lights,
     * real clouds, the stars and the mountains' lake; and where there's no water, the view swings slowly.
     * Any key stills it at once, so moving between tiles has the chip to itself, and the frame on
     * screen stays put.
     */
    /** Nothing is open over the home screen. */
    private var calm = false
    private var lastPoke = 0L
    /** Frames of motion are being drawn. */
    private var ambient = false
    /** What's on screen is a frame of motion, which the still behind it no longer matches. */
    private var shownAmbient = false
    private var refreshHz = 60f
    private lateinit var timing: MotionTiming
    private lateinit var blend: MotionBlend
    private var ambientSnap = 0L
    private var ambientFrom = 0L; private var ambientDrawn = 0; private var ambientWorkNs = 0L; private var ambientWorstNs = 0L
    /** For measuring: the frames of motion drawn afresh, rather than faded between, and how long each took. */
    private var sharpN = 0; private var sharpNs = 0L; private var sharpWorstNs = 0L
    /** Count late presentation intervals separately from the time spent submitting GPU work. */
    private var lateTicks = 0; private var laterNs = 0L
    /** From adb, for measuring: frames a second, half size or full, and waiting for the chip to finish each frame. */
    @Volatile private var ambientFps = AMBIENT_FPS
    @Volatile private var ambientHalf = true
    @Volatile private var ambientFinish = false
    @Volatile private var ambientAfter = AMBIENT_AFTER_MS
    private var ambientRunHalf = true
    private val settle = Runnable { startAmbient() }

    private lateinit var choreo: Choreographer
    private val tick = Choreographer.FrameCallback { frame(it) }

    /** The sun moves slowly, so the still only needs redrawing now and then. */
    private val refresh = object : Runnable {
        override fun run() {
            // While the home screen moves, it keeps up with the hour itself; redrawing would stop it and start it again.
            if (ready && active && !idle && !ambient) scene(SLOW_FADE_S)
            h.postDelayed(this, REFRESH_MS)
        }
    }

    init {
        surfaceTextureListener = this
        isOpaque = false
        h.post { choreo = Choreographer.getInstance() }
    }

    private fun clock() = (SystemClock.uptimeMillis() / 1000.0 % 3600).toFloat()

    /** How far the idle screen has turned the view in space, in degrees: the sky wheels slowly past. */
    private var turn = 0.0

    /** The motion's shaders are still to be made ahead of time (see [Painter.prewarm]). */
    private var warming = true
    /** The idle screen has drawn a picture of its own since it began. */
    private var idleDrawn = false
    /** The idle screen's last picture is the still on screen, kept there when another app came in front. */
    private var idleKept = false

    /** The music playing, whose colours the idle screen takes; how far it has taken them, 0 to 1. */
    private var musicOn = false
    private var musicFade = 0f
    /** The cover's colour, which the idle screen washes everything with as a selected tile's colour does. */
    private var musicHue: FloatArray? = null
    /** The song's colours the sky is on its way to, the cover's then the second: a new song's come in over a second or two. */
    private val musicHueTo = FloatArray(3)
    private val musicTo = FloatArray(6)
    private val washed = FloatArray(3)

    /** Moves the music's colours [k] of the way to the song's own. */
    private fun easeMusic(k: Float) {
        val hue = musicHue ?: FloatArray(3).also { musicHue = it; System.arraycopy(musicHueTo, 0, it, 0, 3) }
        for (i in 0 until 3) hue[i] += (musicHueTo[i] - hue[i]) * k
        for (i in 0 until 6) painter.music[i] += (musicTo[i] - painter.music[i]) * k
    }

    /** Music started, changed or stopped. Its colours stay while the sky lets them go. */
    fun music(t: Music.Track?) = h.post {
        musicOn = t != null
        if (t != null) {
            for (k in 0 until 2) {
                val c = t.colours[k]
                musicTo[k * 3] = (c shr 16 and 255) / 255f; musicTo[k * 3 + 1] = (c shr 8 and 255) / 255f; musicTo[k * 3 + 2] = (c and 255) / 255f
            }
            for (k in 0 until 3) musicHueTo[k] = musicTo[k] * 255f
            // Nothing of the last song's colours shows, so there's nothing to ease from.
            if (musicHue == null || musicFade <= 0f) easeMusic(1f)
        }
    }

    /** Out among the stars, where there's no ground and no weather. */
    private val space get() = flow.land?.kind == Places.SPACE

    /** Works out the sky for now, moving the camera by [dt] seconds, and draws it if asked. */
    private fun sky(dt: Float, draw: Boolean) {
        val c = cat ?: return
        val here = Place.get(context)
        // The sun, moon and stars rise and set on the place's own horizon: over water that's well above the mountains'.
        val hz = 720.0 * flow.col[Sky.HZ] + Places.HORIZON
        if (idle && space) turn = (turn + dt * TURN_DEG_S) % 360
        val facing = (flow.land?.facing ?: 180.0) + turn
        Heavens.frame(skyF, skyTime(), here.lat, here.lon, hz, Heavens.cloudTest ?: cloud, view, dt, space, facing, c, if (idle) musicFade else 0f)
        // Clouds drift away from where the wind at cloud height comes from, as seen through this window.
        painter.wind = windFrom?.let { from ->
            val s = sin((from - skyF.viewAz) * PI / 180).toFloat()
            if (abs(s) < .3f) (if (s < 0) -.3f else .3f) else s
        } ?: 1f
        painter.heaven = skyF
        lift = skyF.lift
        if (draw) { painter.heavens(skyF, clock()); lastSkyDraw = SystemClock.uptimeMillis() }
    }

    /** A key was pressed: the motion stops where it is, and comes back after a few quiet seconds. */
    fun poke() = h.postAtFrontOfQueue {
        lastPoke = SystemClock.uptimeMillis()
        stopAmbient()
        // Another key can arrive after a focus change but before its sky is drawn.
        if (focusWaiting) {
            h.removeCallbacks(focusSettled)
            h.postDelayed(focusSettled, FOCUS_SETTLE_MS)
        }
        maybeAmbient()
    }

    /** Whether the home screen is showing with nothing open over it. */
    fun calm(on: Boolean) = h.post {
        calm = on
        if (on) maybeAmbient() else stopAmbient()
    }

    /** Starts the motion once the home screen has been left alone long enough, or plans to. */
    private fun maybeAmbient() {
        h.removeCallbacks(settle)
        if (!calm || ambient || !Prefs.motion) return
        val wait = lastPoke + ambientAfter - SystemClock.uptimeMillis()
        if (wait > 0) h.postDelayed(settle, wait) else startAmbient()
    }

    /** Whether anything in the picture would move now: water, a city's lit windows, real clouds or fog, or stars. */
    private fun moves(): Boolean {
        val land = flow.land
        // Space has nothing that moves on its own: no air to make the stars twinkle, no water, no weather.
        if (space) return false
        // Sand blowing off the dunes, the forest's near trees in the wind.
        if (land?.kind == Places.DESERT || land?.kind == Places.FOREST) return true
        // The mountains' lake ripples, at the hours it's there.
        if (land == null && flow.col[Sky.WATER] > .99f) return true
        return land?.water != null || (land != null && land.windows.any { it > 0f } && flow.lit > .001f) ||
            shownKind() != Sky.CLEAR || (cat != null && (skyF.dark > .05f || skyF.moving))
    }

    private fun startAmbient() {
        // A fade, the station or fireworks have the screen; the motion starts again when they're done.
        if (!ready || !active || idle || !calm || ambient || !Prefs.motion || fade >= 0f || band >= 0 || animating || sparkling || !moves()) return
        // A tap that left the landscape alone can reuse it. Save the exact last blend before
        // either motion texture is reused, including any part of the opening fade still visible.
        matchStill()
        painter.fitMotion(flow.land)
        val now = SystemClock.uptimeMillis()
        if (now - ambientSnap > AMBIENT_SNAP_MS) {
            flow.snap(minuteNow(), sun)
            ambientSnap = now
            painter.refreshBake()
        }
        ambient = true
        timing = MotionTiming(if (ambientHalf) refreshHz else 20f, ambientFps)
        blend = MotionBlend()
        ambientFrom = now; ambientDrawn = 0; ambientWorkNs = 0; ambientWorstNs = 0
        sharpN = 0; sharpNs = 0; sharpWorstNs = 0; lateTicks = 0; laterNs = 0
        ambPart = 0
        ambientRunHalf = ambientHalf
        choreo.postFrameCallback(ambientTick)
    }

    private fun stopAmbient() {
        h.removeCallbacks(settle)
        if (!ambient) return
        ambient = false
        choreo.removeFrameCallback(ambientTick)
        if (ambientDrawn > 0) Log.i(TAG, "motion %.0f s: %d frames, %.1f ms each, worst %.1f, target %d fps, %d late, longest interval %.1f ms".format(
            (SystemClock.uptimeMillis() - ambientFrom) / 1000.0, ambientDrawn, ambientWorkNs / 1e6 / ambientDrawn, ambientWorstNs / 1e6,
            timing.fps, lateTicks, laterNs / 1e6))
        if (sharpN > 0) Log.i(TAG, "motion drawn %d times, %.1f ms each, worst %.1f".format(
            sharpN, sharpNs / 1e6 / sharpN, sharpWorstNs / 1e6))
    }

    /**
     * Before a still is shown again, it's made to match the frame of motion on screen, so nothing jumps:
     * that frame itself, kept as a still, which costs the chip next to nothing.
     */
    private fun matchStill() {
        if (!shownAmbient) return
        shownAmbient = false
        // Measuring draws straight onto the screen, with no picture of its own to keep.
        if (shownFrom < 0) { painter.still(flow, cur, clock(), lateNow()); return }
        // Into the other picture, since the one on screen may be what the motion was fading from.
        painter.keep(shownFrom, shownTo, shownMix, shownStill, 1 - cur)
        cur = 1 - cur
    }

    /** What the motion last put on screen: picture [shownFrom] giving way to [shownTo], by [shownMix]. */
    private var shownFrom = 6; private var shownTo = 6; private var shownMix = 0f; private var shownStill = 0f

    /** Timing for the presentation log and optional GPU measurements. */
    private var lastShowNs = 0L
    private var pictureWorkNs = 0L
    /** Parts completed in the scratch texture. Zero means no picture underway. */
    private var ambPart = 0

    /** Prepare at most one band or one part of a motion picture per presentation, even at startup. */
    private fun motionPicture(ns: Long) {
        val now = ns / 1_000_000L
        if (ambPart == 0) {
            if (!blend.ready && !painter.bakeStep(flow, clock(), lateNow())) return
            if (!timing.picture(ns)) {
                painter.bakeStep(flow, clock(), lateNow())
                return
            }
            if (now - ambientSnap > AMBIENT_SNAP_MS) {
                flow.snap(minuteNow(), sun)
                ambientSnap = now
                painter.refreshBake()
            }
        }
        val start = System.nanoTime()
        when (ambPart) {
            0 -> {
                sky(timing.elapsedMs / 1000f, painter.off and 4 == 0)
                painter.ambientBegin(flow, clock(), lateNow(), timing.elapsedMs)
                pictureWorkNs = 0
            }
            painter.motionParts - 1 -> {
                painter.ambientEnd(blend.next)
                blend.complete(ns)
            }
            else -> painter.ambientPart(ambPart)
        }
        ambPart = (ambPart + 1) % painter.motionParts
        if (ambientFinish) {
            GLES30.glFinish()
            pictureWorkNs += System.nanoTime() - start
            if (ambPart == 0) {
                sharpN++; sharpNs += pictureWorkNs
                sharpWorstNs = maxOf(sharpWorstNs, pictureWorkNs)
            }
        }
    }

    /** Choreographer runs on the GL thread. A missed refresh never queues a burst of renders. */
    private val ambientTick = object : Choreographer.FrameCallback {
        override fun doFrame(ns: Long) {
            if (!ambient) return
            if (!ready || !active || idle || !calm || fade >= 0f || band >= 0 || animating || sparkling || !moves()) {
                stopAmbient()
                return
            }
            choreo.postFrameCallback(this)
            if (!timing.tick(ns)) return
            val start = System.nanoTime()
            if (ambientRunHalf) {
                motionPicture(ns)
                if (!blend.ready) return
                shownFrom = 12 + blend.from
                shownTo = 12 + blend.to
                shownMix = blend.mix(ns, ambientFps)
                shownStill = blend.still(ns)
                painter.ambientShow(shownFrom, shownTo, shownMix, cur, shownStill)
            } else {
                // For measuring only: every frame drawn straight onto the screen.
                sky(if (ambientDrawn == 0) 0f else ((ns - lastShowNs) / 1e9f).coerceIn(0f, .25f), true)
                painter.ambient(flow, clock(), lateNow())
                shownFrom = -1
            }
            if (ambientFinish) GLES30.glFinish()
            swap()
            shownAmbient = true
            val end = System.nanoTime()
            val work = end - start
            if (ambientDrawn > 0) {
                val gap = ns - lastShowNs
                if (gap > 1_000_000_000L / timing.fps + 12_000_000L) lateTicks++
                laterNs = maxOf(laterNs, gap)
            }
            lastShowNs = ns
            ambientDrawn++; ambientWorkNs += work; ambientWorstNs = maxOf(ambientWorstNs, work)
            timing.presented(ns, end - ns)
        }
    }

    /**
     * Once a second, a cheap look at the sky with nothing drawn. The stars turn, so at night the
     * picture is redrawn every half minute as a single frame. When the station rises or a meteor
     * falls, frames run until it's over.
     */
    private val skyClock = object : Runnable {
        override fun run() {
            if (ready) fwOn = !space && Fireworks.on(Calendar.getInstance().apply { timeInMillis = Heavens.now() })
            if (ready && active && !idle && fireworks && !sparkling) {
                sparkling = true; fwFrom = SystemClock.uptimeMillis(); fwDrawn = 0; fwWorkNs = 0; fwWorstNs = 0
                wakeLoop()
            }
            if (ready && active && calm && !ambient && SystemClock.uptimeMillis() - lastPoke > ambientAfter) maybeAmbient()
            // A still screen, a while after the last press: a good moment to make the motion's shaders, if they aren't yet.
            if (warming && ready && active && calm && Prefs.motion && !idle && !ambient && fade < 0f && band < 0 && SystemClock.uptimeMillis() - lastPoke > PREWARM_AFTER_MS) warming = painter.prewarm()
            if (ready && active && !idle && cat != null && fade < 0f && band < 0 && !animating && !ambient) {
                sky(1f, false)
                val every = if (skyF.dark > 0f || skyF.dotCount > 0) 30_000L else 300_000L
                // Something moving in the sky, like the station or a meteor, moves with the home screen's
                // gentle motion, which draws lightly; without it, the picture catches up now and then.
                if (skyF.moving && calm && Prefs.motion) maybeAmbient()
                else if (SystemClock.uptimeMillis() - lastSkyDraw > if (skyF.moving) 5_000L else every) quick()
            }
            h.postDelayed(this, 1000)
        }
    }

    /** The scene as it is now, swapped in without a fade: the stars have moved a pixel. */
    private fun quick() {
        matchStill()
        apply()
        flow.snap(minuteNow(), sun)
        sky(0f, true)
        painter.stillBegin(flow, clock(), lateNow())
        band = 0; bandFade = 0f
        wakeLoop()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        val rate = display?.refreshRate ?: 60f
        h.post {
            runCatching {
                refreshHz = rate
                egl(st)
                cat = runCatching { Heavens.catalog(context) }.onFailure { Log.w(TAG, "no star catalogue", it) }.getOrNull()
                painter.font = runCatching { context.resources.getFont(R.font.outfit) }.getOrNull()
                painter.shaderDir = File(context.cacheDir, "shaders")
                painter.init(width, height, cat)
                apply()
                painter.weather(shownKind())
                glUp = true
                // The selected tile, and so the colour, is usually known within a moment of starting.
                if (focusId != null) firstLight() else h.postDelayed(firstLightLate, FIRST_WAIT_MS)
            }.onFailure {
                Log.e(TAG, "backdrop couldn't start", it)
                main.post(onFail)
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        h.post {
            stopAmbient()
            shownAmbient = false
            idleDrawn = false; idleKept = false
            band = -1; fade = -1f; queued = -1f
            warming = true
            ready = false
            glUp = false
            h.removeCallbacks(firstLightLate)
            h.removeCallbacks(refresh)
            h.removeCallbacks(skyClock)
            dpy?.let { d ->
                EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(d, surf)
                EGL14.eglDestroyContext(d, ctxGl)
                EGL14.eglTerminate(d)
            }
            dpy = null
            st.release()
        }
        return false
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        if (!isOpaque) isOpaque = true
        if (waiting) { waiting = false; main.post(onDrawn) }
    }

    /** The graphics are set up, though the first picture may still be waiting for the selected tile. */
    private var glUp = false
    private val firstLightLate = Runnable { firstLight() }

    /**
     * The first picture after starting, faded in from black in the selected tile's own colours,
     * rather than appearing at once in others that change a moment later.
     */
    private fun firstLight() {
        if (ready || !glUp) return
        h.removeCallbacks(firstLightLate)
        flow.target(flow.shape, flow.tint, landFor(focusId))
        flow.snap(minuteNow(), sun)
        sky(0f, true)
        painter.still(flow, 1 - cur, clock(), lateNow())
        painter.black(cur)
        ready = true
        fade = 0f; fadeS = FIRST_FADE_S
        wakeLoop()
        h.postDelayed(refresh, REFRESH_MS)
        h.postDelayed(skyClock, 1000)
    }

    private fun egl(st: SurfaceTexture) {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        dpy = d
        val v = IntArray(2); check(EGL14.eglInitialize(d, v, 0, v, 1)) { "no EGL" }
        val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(d, attrs, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "no GL config" }
        ctxGl = EGL14.eglCreateContext(d, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        surf = EGL14.eglCreateWindowSurface(d, cfgs[0], st, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(d, surf, surf, ctxGl)) { "couldn't start GL" }
    }

    private fun wakeLoop() {
        if (!parked || !ready || !active) return
        parked = false
        lastNs = 0L
        choreo.postFrameCallback(tick)
    }

    /**
     * Draws the scene as it should be now and fades to it over [seconds], or with none swaps it in. It's
     * drawn a band a frame (see [frame]), so the cards keep moving while it is; a newer scene asked for
     * meanwhile starts it again.
     */
    private fun scene(seconds: Float) {
        if (!ready) return
        if (!active || fade >= 0f) { queued = seconds; return }
        stopAmbient()
        matchStill()
        apply()
        // Looked at again each time, so a daily place changes with the morning and a new setting shows.
        flow.target(flow.shape, flow.tint, landFor(focusId))
        flow.snap(minuteNow(), sun)
        sky(0f, true)
        painter.stillBegin(flow, clock(), lateNow())
        band = 0; bandFade = seconds
        wakeLoop()
    }

    /** The next band of the still being drawn, or -1 when none is; and the fade to it once it's done. */
    private var band = -1
    private var bandFade = 0f
    /** How many bands a still is drawn in; from adb, for measuring. */
    @Volatile private var bands = BANDS

    private fun swap() { EGL14.eglSwapBuffers(dpy, surf) }

    private fun smooth(v: Float): Float { val t = v.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    private fun frame(ns: Long) {
        if (!ready || !active) { parked = true; return }
        val dt = if (lastNs == 0L) 1 / 60f else ((ns - lastNs) / 1e9f).coerceIn(.001f, .05f)
        lastNs = ns
        // The land is soft behind the cards; the idle screen has none, so it's sharp.
        painter.focus = if (idle) 0f else 1f
        when {
            idle -> {
                flow.drift(dt)
                odd = !odd
                skyAcc += dt
                idleS += dt
                if (balloonOut) Balloon.at(idleS, painter.wind, painter.balloon) else painter.balloon[3] = 0f
                // Music's colours come in over a few seconds, breathe slowly while it plays, and go when it stops.
                val was = musicFade
                musicFade = (musicFade + (if (musicOn) dt else -dt) / MUSIC_FADE_S).coerceIn(0f, 1f)
                easeMusic(1f - exp(-dt / MUSIC_EASE_S))
                painter.musicK = musicFade * (.3f + .1f * sin(idleS * 2 * PI.toFloat() / 9f))
                // Let the cover colour the whole scene as it fades in.
                val hue = musicHue
                if (hue != null && (musicFade > 0f || was > 0f)) {
                    val tile = flow.tint
                    for (k in 0 until 3) washed[k] = if (tile == null) hue[k] else tile[k] + (hue[k] - tile[k]) * musicFade
                    flow.colour(minuteNow(), sun, washed, musicFade)
                }
                // A companion only while no balloon is in view: one thing at a time.
                painter.sightK = if (painter.balloon[3] > 0f) Sightings.NONE else Sightings.at(idleS, sightCan, sightRun, painter.wind, painter.sight)
                if (painter.storm) {
                    painter.flash = lightning.step(dt)
                    painter.boltX = lightning.x; painter.boltShape = lightning.shape; painter.bolt = lightning.bolt
                }
                if (fireworks) stepFireworks(dt) else sparkN = 0
                // The land moves every other frame; fireworks, which need every frame, go over the last one in between.
                if (odd) { sky(skyAcc, true); skyAcc = 0f; painter.moving(flow, clock(), lateNow()); idleDrawn = true; painter.sparks(sparkDots, sparkN); swap() }
                else if (sparkN > 0) { painter.again(); painter.sparks(sparkDots, sparkN); swap() }
                choreo.postFrameCallback(tick)
            }
            band >= 0 -> {
                if (sparkling) stepFireworks(dt)
                // Back on screen with a still half drawn: the one there was goes up again meanwhile.
                if (dirty) { painter.show(cur, cur, 0f); swap(); dirty = false }
                painter.stillBand(band, bands)
                if (++band == bands) {
                    band = -1
                    painter.stillEnd(1 - cur)
                    if (bandFade > 0f) { fade = 0f; fadeS = bandFade }
                    else { cur = 1 - cur; painter.show(cur, cur, 0f); swap(); maybeAmbient() }
                }
                if (sparkling) { painter.show(cur, cur, 0f); painter.sparks(sparkDots, sparkN); swap() }
                choreo.postFrameCallback(tick)
            }
            fade >= 0f -> {
                fade += dt / fadeS
                val done = fade >= 1f
                if (sparkling) stepFireworks(dt)
                painter.show(cur, 1 - cur, if (done) 1f else smooth(fade))
                if (sparkling) painter.sparks(sparkDots, sparkN)
                swap()
                if (done) {
                    cur = 1 - cur
                    fade = -1f
                    if (queued >= 0f) { val q = queued; queued = -1f; scene(q) } else maybeAmbient()
                }
                // A scene asked for during the fade has just begun its bands, and needs the frames: stopping
                // here left it half drawn, and the home screen still, until a key started them again.
                if (fade >= 0f || band >= 0 || animating || sparkling) choreo.postFrameCallback(tick) else { parked = true; lastNs = 0L }
            }
            animating || sparkling -> {
                frameN++
                val t0 = System.nanoTime()
                if (sparkling) stepFireworks(dt)
                // Meteors need smooth frames; the station moves slowly enough for one in four.
                var drew = false
                if (animating) {
                    skyAcc += dt
                    if (Heavens.meteors.isNotEmpty() || frameN % 4 == 0) {
                        flow.snap(minuteNow(), sun)
                        sky(skyAcc, true); skyAcc = 0f
                        painter.still(flow, cur, clock(), lateNow())
                        drew = true
                    }
                }
                if (drew || sparkling) {
                    painter.show(cur, cur, 0f)
                    if (sparkling) painter.sparks(sparkDots, sparkN)
                    swap()
                    val w = System.nanoTime() - t0
                    if (drew) { animDrawn++; animWorkNs += w; if (w > animWorstNs) animWorstNs = w }
                    if (sparkling) { fwDrawn++; fwWorkNs += w; if (w > fwWorstNs) fwWorstNs = w }
                }
                if (animating && !skyF.moving) {
                    animating = false
                    maybeAmbient()
                    if (animDrawn > 0) Log.i(TAG, "sky moved %.0f s: %d frames, %.1f ms each, worst %.1f".format(
                        (SystemClock.uptimeMillis() - animFrom) / 1000.0, animDrawn, animWorkNs / 1e6 / animDrawn, animWorstNs / 1e6))
                }
                if (sparkling && !fireworks) {
                    sparkling = false
                    maybeAmbient()
                    painter.show(cur, cur, 0f); swap()
                    if (fwDrawn > 0) Log.i(TAG, "fireworks %.0f s: %d frames, %.1f ms each, worst %.1f".format(
                        (SystemClock.uptimeMillis() - fwFrom) / 1000.0, fwDrawn, fwWorkNs / 1e6 / fwDrawn, fwWorstNs / 1e6))
                }
                if (animating || sparkling || band >= 0 || fade >= 0f) choreo.postFrameCallback(tick) else { parked = true; lastNs = 0L }
            }
            else -> {
                if (dirty) { matchStill(); painter.show(cur, cur, 0f); swap(); dirty = false }
                parked = true
                lastNs = 0L
            }
        }
    }

    /** The tile you've settled on: its land, and the colour to wash it with. */
    fun focus(id: String?, hue: FloatArray?) = h.post {
        // The same tile with a new colour, its picture's own just worked out: no reason to hurry.
        val same = id == focusId
        val land = landFor(id)
        if (ready && same && flow.tint.contentEquals(hue) && flow.land === land) return@post
        focusId = id
        flow.target(id?.let(Sky::shape), hue, land)
        if (!ready) { firstLight(); return@post }
        if (idle) return@post
        // Passing over tiles draws nothing: the sky follows once the selection rests.
        focusFade = if (same && !focusWaiting) SLOW_FADE_S else FADE_S
        focusWaiting = true
        h.removeCallbacks(focusSettled)
        h.postDelayed(focusSettled, FOCUS_SETTLE_MS)
    }

    private var focusWaiting = false
    private var focusFade = FADE_S
    private val focusSettled = Runnable {
        focusWaiting = false
        if (ready && !idle) scene(focusFade)
    }

    /** The place chosen in the settings, for [id]: its own when shuffled, today's when it changes daily. */
    private fun landFor(id: String?): Places.Land? = Places.current(id, sun)

    /** The place setting changed: the land under the sky again. */
    fun place() = h.post { if (!idle) scene(FADE_S) }

    fun weather(kind: Int, sun: Sun, cloud: Int = 0, windFrom: Int? = null, storm: Boolean = false, windKmh: Float = 10f) = h.post {
        this.kind = kind; this.sun = sun; this.cloud = cloud; this.windFrom = windFrom; this.storm = storm
        this.windKmh = windKmh
        if (ready) { apply(); painter.weather(shownKind()); if (!idle) scene(SLOW_FADE_S) }
    }

    /** What the weather means for the painter, with anything asked for over ADB in place of the real thing. */
    private fun apply() {
        painter.storm = storm || stormTest
        painter.speed = Wind.factor(windTest ?: windKmh)
    }

    private fun shownKind() = if (stormTest) Sky.RAIN else if (Heavens.cloudTest == 0) Sky.CLEAR else kind

    /**
     * From adb only (the sender needs the DUMP permission), to look at the sky as it isn't right now:
     *   am broadcast -a com.firesky.launcher.SKY --ei cloud 0 --el ahead 90   a clear sky, 90 minutes on
     *   am broadcast -a com.firesky.launcher.SKY --ei cloud 0 --ez pass true  a minute before the station's next pass
     *   am broadcast -a com.firesky.launcher.SKY --ef kp 8                    a geomagnetic storm
     *   am broadcast -a com.firesky.launcher.SKY --ez storm true              a thunderstorm
     *   am broadcast -a com.firesky.launcher.SKY --ef wind 45                 a 45 km/h wind
     *   am broadcast -a com.firesky.launcher.SKY --ez balloon true            a balloon on the idle screen
     *   am broadcast -a com.firesky.launcher.SKY --es sight birds             birds (or kite, boat, train) on the idle screen
     *   am broadcast -a com.firesky.launcher.SKY --es music 'A song'          music playing, in two colours (--ei a, --ei b); '' stops it
     *   am broadcast -a com.firesky.launcher.SKY --ez brief true              the morning brief, now
     *   am broadcast -a com.firesky.launcher.SKY --ez asleep true             the forecast hours old and the brief due, as after a night asleep
     *   am broadcast -a com.firesky.launcher.SKY --es place desert            every app in the desert (or any place), until the next broadcast
     *   am broadcast -a com.firesky.launcher.SKY --ez private true            what you're watching left out of the row, for pictures
     *   am broadcast -a com.firesky.launcher.SKY --ez fireworks true          New Year's fireworks
     *   am broadcast -a com.firesky.launcher.SKY                              back to the real sky
     */
    private val test = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val now = System.currentTimeMillis()
            Heavens.cloudTest = i.getIntExtra("cloud", -1).takeIf { it >= 0 }
            Heavens.kpTest = i.getFloatExtra("kp", -1f).takeIf { it >= 0 }?.toDouble()
            val next = Heavens.passes.firstOrNull { it.start > now }
            Heavens.ahead = if (i.getBooleanExtra("pass", false) && next != null) next.start - 60_000 - now else i.getLongExtra("ahead", 0) * 60_000
            Log.i(TAG, "sky test: cloud ${Heavens.cloudTest} kp ${Heavens.kpTest} ahead ${Heavens.ahead / 60_000} min, next pass ${next?.let { java.util.Date(it.start) }}")
            stormTest = i.getBooleanExtra("storm", false)
            windTest = i.getFloatExtra("wind", -1f).takeIf { it >= 0 }
            Balloon.test = i.getBooleanExtra("balloon", false)
            // The brief, as on the day's first wake, or the first after sunset.
            if (i.getBooleanExtra("brief", false)) { Brief.again(context); main.post { Brief.wake?.invoke() } }
            // As after a night asleep, for the next real wake: the forecast hours old, the brief due.
            if (i.getBooleanExtra("asleep", false)) { Weather.age(context, true); Brief.again(context) }
            // Music as if it were playing, in a cover's two colours (--ei a, --ei b), without a sound.
            if (i.hasExtra("music")) Music.test(
                i.getStringExtra("music")?.ifBlank { null }, i.getIntExtra("a", 0xFFE0457B.toInt()), i.getIntExtra("b", 0xFF3FB6C9.toInt()),
                i.getStringExtra("artist") ?: "Test artist", i.getStringExtra("app") ?: "test",
            )
            // A place for every app instead of the setting, for pictures; kept nowhere, and cleared with the rest.
            Places.test = i.getStringExtra("place")?.takeIf { it in Places.CHOICES }
            // What you're watching, out of the row while pictures are taken.
            val hide = i.getBooleanExtra("private", false)
            if (hide != Watching.hidden) { Watching.hidden = hide; Watching.changed?.invoke() }
            Sightings.test = when (i.getStringExtra("sight")) { "birds" -> Sightings.BIRDS; "kite" -> Sightings.KITE; "boat" -> Sightings.BOAT; "train" -> Sightings.TRAIN; else -> Sightings.NONE }
            Fireworks.test = i.getBooleanExtra("fireworks", false)
            if (ready) { apply(); painter.weather(shownKind()); animating = false; if (!idle) scene(SLOW_FADE_S) }
        }
    }

    /**
     * From adb only, to measure the home screen's motion:
     *   am broadcast -a com.firesky.launcher.MOTION --ei fps 12 --ez half false --ez finish true --el after 0
     * frames a second, drawn at half size, waiting for each frame to finish so its time is all of it,
     * and how long after a key it starts again. With no extras, back to normal.
     */
    private val motionTest = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            Log.i(TAG, "motion state: ready $ready active $active calm $calm idle $idle ambient $ambient parked $parked fade $fade band $band " +
                "queued $queued animating $animating sparkling $sparkling moves ${moves()} motion ${Prefs.motion} quiet ${SystemClock.uptimeMillis() - lastPoke} ms")
            ambientFps = i.getIntExtra("fps", AMBIENT_FPS).coerceIn(1, 60)
            ambientHalf = i.getBooleanExtra("half", true)
            ambientFinish = i.getBooleanExtra("finish", false)
            ambientAfter = i.getLongExtra("after", AMBIENT_AFTER_MS).coerceAtLeast(0)
            painter.off = i.getIntExtra("off", 0)
            painter.invalidateBake()
            painter.motionWidth = i.getIntExtra("width", 0)
            bands = i.getIntExtra("bands", BANDS).coerceIn(1, 60)
            Log.i(TAG, "motion test: $ambientFps fps, half $ambientHalf, finish $ambientFinish, after $ambientAfter ms")
            stopAmbient(); maybeAmbient()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.registerReceiver(test, IntentFilter("com.firesky.launcher.SKY"), android.Manifest.permission.DUMP, h)
        context.registerReceiver(motionTest, IntentFilter("com.firesky.launcher.MOTION"), android.Manifest.permission.DUMP, h)
    }

    /** Only the idle screen has the chip to itself, so only it moves. */
    fun idle(on: Boolean) = h.post {
        if (on) previewAt = null
        if (!ready || on == idle) return@post
        idle = on
        if (on) {
            stopAmbient()
            // The idle screen draws its own pictures, with its own settings: a still half drawn is dropped.
            band = -1
            idleDrawn = false
            idleKept = false
            idleS = 0f
            balloonOut = Balloon.morning(Calendar.getInstance(), minuteNow(), sun, shownKind(), cloud, windTest ?: windKmh)
            sightCan = Sightings.possible(minuteNow(), sun, shownKind(), windTest ?: windKmh, flow.land?.kind)
            sightRun = (System.currentTimeMillis() / 60_000).toInt()
            flow.startDrift()
            wakeLoop()
        } else {
            painter.balloon[3] = 0f
            painter.sightK = Sightings.NONE
            turn = 0.0
            // Leave from the frame on screen, so nothing jumps, then slowly to the home screen's softened land,
            // as the cards come back: music's colours and its curtain go as they came, not all at once.
            if (idleDrawn) painter.keepIdle(cur)
            else if (!idleKept) {
                painter.focus = 0f
                painter.still(flow, cur, clock(), lateNow())
                painter.focus = 1f
            }
            idleKept = false
            shownAmbient = false
            lastPoke = SystemClock.uptimeMillis()
            flow.stopDrift()
            fade = -1f
            scene(LEAVE_IDLE_S)
        }
    }

    /** Waking: start from the scene you left, and fade to now. */
    fun dawn() = h.post {
        previewAt = null
        if (!ready) return@post
        val m = minuteNow()
        val old = if (Sky.isNight(m, sun)) sun.set.toFloat() else sun.rise - 120f
        val s = flow.shape; val t = flow.tint
        stopAmbient(); shownAmbient = false
        flow.target(null, null)
        flow.snap(old, sun)
        painter.still(flow, cur, clock(), lateNow())
        flow.target(s, t)
        fade = -1f
        idle = false
        animating = false
        flow.stopDrift()
        scene(DAWN_FADE_S)
    }

    fun pause() = h.post {
        if (previewAt != null) { previewAt = null; queued = 0f }
        active = false; animating = false; sparkling = false; stopAmbient()
        if (!ready) return@post
        // What's on screen is kept as a still first, since the pictures it came from are about to go.
        matchStill()
        if (idle && idleDrawn) { painter.keepIdle(cur); idleDrawn = false; idleKept = true }
        // A still half drawn needs the scratch picture: it's drawn again on the way back.
        if (band >= 0) { band = -1; queued = if (bandFade > 0f) bandFade else SLOW_FADE_S }
        painter.trim()
    }

    fun resume() {
        waiting = true
        h.post {
            // The two stills survived trim. Submit the paused blend before restoring the sky
            // and scratch space. A queued scene (including a preview reset) must go first.
            val restored = ready && !active && !idle && queued < 0f
            if (restored) {
                if (fade >= 0f) painter.show(cur, 1 - cur, smooth(fade)) else painter.show(cur, cur, 0f)
                swap()
            }
            if (ready) { painter.untrim(); sky(0f, true) }
            active = true; dirty = !restored; animating = false; lastPoke = SystemClock.uptimeMillis(); wakeLoop(); maybeAmbient()
            if (ready && queued >= 0f && fade < 0f) { val q = queued; queued = -1f; scene(q) }
        }
    }

    /** The backdrop as it is now, on its own. */
    fun frame(): Bitmap? = runCatching { getBitmap(960, 540) }.getOrNull()

    /** A tiny copy of the scene. Stretched back up, it's the frosted background behind the panel. */
    fun glass(): Bitmap? = runCatching { getBitmap(160, 90) }.getOrNull()

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        runCatching { context.unregisterReceiver(test) }
        runCatching { context.unregisterReceiver(motionTest) }
        h.post { thread.quitSafely() }
    }

    private companion object {
        const val FADE_S = .45f
        /**
         * How many bands a still is drawn in, one a frame. At the screen's own size, any fewer and a band
         * with the interface's own drawing no longer fits in a frame, and moving along the row stutters.
         */
        const val BANDS = 32
        /** How long the selection has to rest on a tile before its sky is drawn: moving on before then draws nothing. */
        const val FOCUS_SETTLE_MS = 150L
        /** How long after the last press the motion's shaders may be made ahead of time. */
        const val PREWARM_AFTER_MS = 1_500L
        /** Leaving the idle screen: slow enough to follow, as the cards fade back in. */
        const val LEAVE_IDLE_S = 1.2f
        /** The very first picture: how long it waits for the selected tile, and how slowly it fades in. */
        const val FIRST_WAIT_MS = 700L
        const val FIRST_FADE_S = 1.2f
        /**
         * The home screen's motion: how long after a key it starts, and how smoothly. Measured on a Fire TV
         * (Mali-G52): a full-size frame of water takes the chip about 108 ms, a half-size one 31 ms. Moving
         * while you browse doubled the slow frames of the tiles, so it waits for a pause.
         */
        const val AMBIENT_AFTER_MS = 3_000L
        /** New pictures of the home screen each second. Blends follow the display separately. */
        const val AMBIENT_FPS = 5
        const val AMBIENT_SNAP_MS = 15_000L
        const val SLOW_FADE_S = 1.5f
        const val DAWN_FADE_S = 1.6f
        const val REFRESH_MS = 5 * 60_000L
        /** How long music takes to colour the idle screen's sky, and to let it go. */
        const val MUSIC_FADE_S = 3f
        /** How quickly the sky goes from one song's colours to the next's: most of the way in two seconds. */
        const val MUSIC_EASE_S = .7f
        /** How fast the idle screen turns the view in space: once round in about fifteen minutes. */
        const val TURN_DEG_S = .4
    }
}

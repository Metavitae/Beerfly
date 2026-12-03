package com.metavitae.beerfly

import android.app.Activity
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import android.graphics.Bitmap
import com.google.ar.core.Anchor
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.exceptions.ImageInsufficientQualityException
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.LightEstimate
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/** the four personalities (founder Dec 2: "Yes! Great idea!"), simple versions for Lab 0.1 */
enum class Pers(val en: String, val es: String) { SHY("Shy", "Tímido"), SHOWOFF("Show-off", "Presumido"), TEASER("Teaser", "Burlón"), TIPSY("Tipsy", "Mareado") }

/** one beerfly. Every position is in the room's own frame (the pin dropped where the scan began; y is up, metres). */
class Fly(val id: Int, val pers: Pers, val speed: Float, val agility: Float, val fast: Boolean) {
    enum class St { HIDDEN, APPEAR, FLY, VANISH, SALUTE, DIVE, GONE, LEAVE }
    var st = St.HIDDEN; var t = 0f; var wait = 0f
    val pos = FloatArray(3); val vel = FloatArray(3); val tgt = FloatArray(3); val prev = FloatArray(3)
    val off = FloatArray(3)           // the show-off's loop, drawn on top of its path
    var tgtT = 0f
    var yaw = 0f; var pitch = 0f; var roll = 0f; var yawRate = 0f
    var wingPh = Random.nextFloat() * 6f; var beat = 6f; var wingAmp = 42f; var saluteWing = 0f
    var tiltX = 0f; var tiltZ = 0f; var tvX = 0f; var tvZ = 0f; var twirl = 0f; var twirlV = 0f; var splashT = 0f
    var scale = 1f; var fade = 0f
    var nextVanish = 8f + Random.nextFloat() * 14f
    var loopT = -1f; var nextLoop = 4f + Random.nextFloat() * 5f
    var tease = 0; var teaseT = 0f; var teaseSide = 1f
    var shyFleeT = 0f
    var dodged = false
    var caught = false
    var outS = 0f                     // seconds spent outside the play area (should stay near 0)
    var cameAt = 0f                   // round time it first showed up
    var aimSecs = 0f; var misses = 0; var dodges = 0
    val catchAt = FloatArray(3)
    var showSlot = 0
    var wingIdx = -1                  // the shows: this beerfly's own wings (-1 = this round's)
    var noWings = false; var gold = false   // the Cup
}

/**
 * Beerfly Lab's AR picture (Google AR, OpenGL ES 2.0; the way Six Suns GP, Rumble and Camufauna draw): the room scan,
 * ten beerflies flying inside the scanned area above waist height, the aim, the catch, and the curtain call.
 */
class FlyGL(private val a: Activity, private val ui: Ui, private val snd: Sound) : GLSurfaceView.Renderer {
    interface Ui {
        fun scan(areaM2: Float, walkedM: Float, floorFound: Boolean)
        fun tracking(ok: Boolean, why: String)
        /** one caught: where it was on screen (for the name and the foam) */
        fun caught(count: Int, total: Int, x: Float, y: Float)
        fun showLine()
        fun showDone()
        /** a stunt between rounds is over */
        fun stuntDone()
        /** the picture marker: "bad" (not enough detail), "learning", "learned", "found" (room put back) */
        fun marker(state: String)
    }
    enum class Mode { IDLE, SCAN, WAIT, ROUND, OVER, SHOW }

    companion object {
        const val COUNT = 10
        const val SIZE = 0.17f            // a mug about 17 cm tall
        const val RANGE_M = 3.5f          // close enough to catch
        const val DRAIN_PER_S = 0.35f     // slipping out drains it slowly
        const val WAIST = 1.0f            // never below 1 m above the floor
        const val STUNT_S = 8.5f          // one stunt after a round
        const val CUP_N = 20              // beerflies in the Cup finale (each mug is a detailed model: raise if the diary's SPEED allows)
        val STUNTS = listOf("conga line", "toast", "loops", "pyramid", "carousel", "dive-bomb fly-past", "star", "stadium wave", "tower")
        const val TROPHY_S = 15.5f        // the trophy turns while the finale plays (Music.finale is ~15.3 s)
        const val REACH_M = 1.0f          // the play area = where you walked, and 1 m around it
    }

    val view: GLSurfaceView = GLSurfaceView(a).apply {
        preserveEGLContextOnPause = true; setEGLContextClientVersion(2); setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(this@FlyGL); renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }

    private var session: Session? = null
    var failed: String? = null; private set
    @Volatile var shaderError: String? = null
    private var depthOn = false
    @Volatile var mode = Mode.IDLE; private set
    @Volatile var playerName = "You"
    /** called on the drawing thread after each frame (the TV picture for Nightlife) */
    @Volatile var afterDraw: ((Int, Int) -> Unit)? = null

    // ---- what the overlay reads every frame
    @Volatile var aimFill = 0f; private set
    /** 0 = nothing in the circle, 1 = a beerfly in the circle and in reach, 2 = in the circle but too far */
    @Volatile var aimState = 0; private set
    @Volatile var caughtCount = 0; private set

    // ---- the room
    private var anchor: Anchor? = null
    private val anchorM = FloatArray(16); private var anchorPose: Pose? = null
    private val path = ArrayList<FloatArray>()          // where the player walked (x, z)
    private val floorPts = HashMap<Long, FloatArray>()  // floor seen, one point per 20 cm cell (x, z)
    private var floorY = Float.NaN; private var ceilY = Float.NaN
    private var hull: List<FloatArray> = emptyList()    // the play area's outline
    private var zone: List<FloatArray> = emptyList()    // the outline pulled in a little: where they fly
    private var walked = 0f
    /** where the player walked during the scan: the beerflies stay within REACH_M of it (any room shape, nothing through doorways) */
    private var walkedZone: List<FloatArray> = emptyList()
    private var bandLo = 0f; private var bandHi = 0f
    val areaM2 get() = area(hull)

    // ---- the round (rounds 1-10: fewer, faster, a new wing type each round)
    val flies = ArrayList<Fly>()
    @Volatile var roundNo = 1; private set
    /** how many beerflies this round: 11 - round (one player = one group of five) */
    val roundCount get() = (11 - roundNo).coerceAtLeast(1)
    private val wt get() = Mesh.WINGS[(roundNo - 1).coerceIn(0, 9)]
    /** about 0.6 s to fill the ring in round 1, up to about 1.5 s in round 10 */
    private var fillS = 0.6f
    private var trophy = false
    private var roundT = 0f
    private var aimId = -1; private var lastAimReport = 0f
    var misses = 0; private set
    var dodges = 0; private set
    private var lastBabble = 0f

    // ---- GL
    private var camTex = 0; private var depthTex = 0
    private var shadowProg = 0; private var envTex = 0; private var camProg = 0; private var beerProg = 0; private var foamProg = 0; private var glassProg = 0; private var wingProg = 0; private var ptsProg = 0
    private val loc = HashMap<Int, HashMap<String, Int>>()
    private class Part(val data: FloatArray) { var vbo = 0; val verts get() = data.size / Mesh.STRIDE }
    private val glass = Part(Mesh.load(a, "glass")); private val beer = Part(Mesh.load(a, "beer")); private val foam = Part(Mesh.load(a, "foam")); private val wings = List(10) { Part(Mesh.load(a, "wing$it")) }
    // the soft shadow under each one: a flat square on the floor (the shader rounds and blurs it)
    private val shadowQuad = Part(floatArrayOf(-1f, 0f, -1f, 0f, 1f, 0f, 0f,  1f, 0f, -1f, 0f, 1f, 0f, 0f,  1f, 0f, 1f, 0f, 1f, 0f, 0f,  -1f, 0f, -1f, 0f, 1f, 0f, 0f,  1f, 0f, 1f, 0f, 1f, 0f, 0f,  -1f, 0f, 1f, 0f, 1f, 0f, 0f))
    private var w = 1; private var h = 1; @Volatile private var geoSet = false
    private val quad = buf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); private val camUvBuf = buf(FloatArray(8)); private val camUv = FloatArray(8)
    private val viewM = FloatArray(16); private val proj = FloatArray(16); private val vp = FloatArray(16); private val vpA = FloatArray(16)
    private val light = floatArrayOf(1f, 1f, 1f)
    private val eyeL = FloatArray(3); private val fwdL = FloatArray(3)
    private var lastTrackOk = true
    private var lastNs = 0L

    // ---- requests from the screen (handled on the drawing thread)
    @Volatile private var ask: String? = null
    fun startScan() { ask = "scan" }
    fun startWait() { ask = "wait" }
    fun startRound(r: Int) { roundNo = r.coerceIn(1, 10); ask = "round" }
    fun startTrophy() { ask = "trophy" }
    /** after a rescan (founder Dec 2: leaving the app loses the room): a new round in the new room frame */
    fun startRoundAfterScan(r: Int) { roundNo = r.coerceIn(1, 10); ask = "scanround" }
    /** after a rescan mid-round: the beerflies not yet caught come back into the new room frame */
    fun resumeAfterScan() { ask = "scanresume" }

    // ---- the PICTURE MARKER (founder Dec 2: "find a way to keep the memory of the place" -> "Build the photo marker version")
    // A flat, detailed picture already in the room (poster, painting, rug) is photographed once after the scan.
    // Google AR learns it; when the app is reopened (Google AR's map of the room is lost), seeing the picture puts the room back.
    /** where the room's pin sits, seen from the picture (null = no picture learned) */
    @Volatile var markerRel: Pose? = null; private set
    val hasMarker get() = markerRel != null
    /** true while waiting to see the picture again; the beerflies are hidden meanwhile */
    @Volatile var relocating = false; private set
    private var learning = false; private var seenFrames = 0
    fun markPicture() { ask = "mark" }
    fun relocate() { seenFrames = 0; relocating = true }
    fun cancelRelocate() { relocating = false }
    fun forgetMarker() { markerRel = null; learning = false; relocating = false }
    fun endRound() { ask = "over" }
    fun startShow() { ask = "show" }
    /** fireworks all over the play area: false = after a round (~5 s), true = the game's finale (~15 s) */
    fun celebrate(finale: Boolean) { fwAsk = if (finale) 2 else 1 }
    @Volatile private var fwAsk = 0
    private val fw = Fireworks().also { f ->
        f.ear = object : Fireworks.Ear {
            override fun launch(x: Float, y: Float, z: Float) { val p = panAt(x, y, z); snd.fwLaunch(p.first, p.second) }
            override fun boom(x: Float, y: Float, z: Float, big: Boolean) { val p = panAt(x, y, z); snd.fwBoom(p.first, (p.second * 1.4f).coerceAtMost(1f), big) }
            override fun crackle(x: Float, y: Float, z: Float) { val p = panAt(x, y, z); snd.fwCrackle(p.first, p.second) }
        }
        f.spot = { inView -> fwSpot(inView) }
    }
    fun idle() { ask = "idle" }

    fun resume(): Boolean {
        if (session == null) {
            try {
                session = Session(a).also { s ->
                    val c = Config(s)
                    c.focusMode = Config.FocusMode.AUTO
                    c.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
                    c.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    c.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR
                    depthOn = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
                    c.depthMode = if (depthOn) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
                    s.configure(c)
                    Diary.note("Google AR started · depth ${if (depthOn) "ON (real things can hide them)" else "not supported"}")
                }
            } catch (e: Exception) { failed = e.javaClass.simpleName; Diary.note("Google AR failed to start: $failed"); return false }
            geoSet = false
        }
        try { session?.resume() } catch (e: Exception) { failed = e.javaClass.simpleName; Diary.note("Google AR failed to resume: $failed"); return false }
        view.onResume(); lastNs = 0L
        return true
    }
    fun pause() { view.onPause(); session?.pause() }
    fun close() { session?.close(); session = null }

    // ------------------------------------------------------------------ GL setup
    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        val t = IntArray(2); GLES20.glGenTextures(2, t, 0); camTex = t[0]; depthTex = t[1]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTex)
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        camProg = program(
            "attribute vec2 p; attribute vec2 t; varying vec2 v; void main(){ v=t; gl_Position=vec4(p,0.0,1.0); }",
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES s; void main(){ gl_FragColor=vec4(texture2D(s,v).rgb,1.0); }", "camera")
        val common = asset("shaders/common.glsl"); val vert = asset("shaders/fly.vert")
        beerProg = program(vert, common + asset("shaders/beer.frag"), "beer")
        foamProg = program(vert, common + asset("shaders/foam.frag"), "foam")
        glassProg = program(vert, common + asset("shaders/glass.frag"), "glass")
        wingProg = program(vert, common + asset("shaders/wing.frag"), "wing")
        shadowProg = program(vert, common + asset("shaders/shadow.frag"), "shadow")
        // the room all around (for reflections), filled from Google AR's light estimate
        val et = IntArray(1); GLES20.glGenTextures(1, et, 0); envTex = et[0]; envOn = false
        GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, envTex)
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, p, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
        ptsProg = program(asset("shaders/pts.vert"), asset("shaders/pts.frag"), "points")
        loc.clear()
        for (p in listOf(glass, beer, foam, shadowQuad) + wings) {
            val ids = IntArray(1); GLES20.glGenBuffers(1, ids, 0); p.vbo = ids[0]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, p.vbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, p.data.size * 4, buf(p.data), GLES20.GL_STATIC_DRAW)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        Diary.note("beerfly body: glass ${glass.verts / 3} · beer ${beer.verts / 3} · foam ${foam.verts / 3} · 10 wing types, ${wings.sumOf { it.verts } / 3} triangles")
    }

    override fun onSurfaceChanged(g: GL10?, width: Int, height: Int) { w = width; h = height; GLES20.glViewport(0, 0, w, h); geoSet = false }

    // ------------------------------------------------------------------ every frame
    private var spT0 = 0L; private var spFrames = 0; private var spLast = 0L; private var spWorst = 0L
    private fun speedMeter() {
        val now = SystemClock.uptimeMillis()
        if (mode != Mode.ROUND && mode != Mode.SHOW) { spT0 = 0L; return }
        if (spT0 == 0L) { spT0 = now; spFrames = 0; spWorst = 0L; spLast = now; return }
        spFrames++; spWorst = max(spWorst, now - spLast); spLast = now
        if (now - spT0 >= 10_000) {
            Diary.note("SPEED %s · %.0f fps · slowest frame %d ms · %d flying".format(mode, spFrames * 1000f / (now - spT0), spWorst, flies.count { it.st == Fly.St.FLY }))
            spT0 = now; spFrames = 0; spWorst = 0L
        }
    }

    override fun onDrawFrame(g: GL10?) {
        speedMeter()
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return
        try {
            if (!geoSet) { @Suppress("DEPRECATION") s.setDisplayGeometry(a.windowManager.defaultDisplay.rotation, w, h); geoSet = true }
            s.setCameraTextureName(camTex)
            val frame = s.update()
            if (frame.hasDisplayGeometryChanged()) {
                quad.position(0); camUvBuf.position(0)
                frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, camUvBuf)
                camUvBuf.position(0); camUvBuf.get(camUv); camUvBuf.position(0)
            }
            if (frame.timestamp == 0L) return
            drawCamera()
            val cam = frame.camera
            val ns = frame.timestamp
            val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs) / 1e9f).coerceIn(0.001f, 0.1f); lastNs = ns

            val ok = cam.trackingState == TrackingState.TRACKING
            if (ok != lastTrackOk) {
                lastTrackOk = ok
                val why = if (ok) "" else cam.trackingFailureReason.name
                Diary.note(if (ok) "tracking back" else "tracking lost: $why · mode $mode")
                ui.tracking(ok, why)
            }
            readLight(frame)
            val haveDepth = depthOn && (mode == Mode.ROUND || mode == Mode.SHOW || mode == Mode.OVER) && uploadDepth(frame)
            cam.getViewMatrix(viewM, 0); cam.getProjectionMatrix(proj, 0, 0.05f, 60f)
            Matrix.multiplyMM(vp, 0, proj, 0, viewM, 0)

            // founder Dec 2 (0.2.2 rescan never started): a scan asked for while the phone is still finding its bearings
            // (right after coming back to the app) waits until tracking is back, instead of failing and being lost
            ask?.let { r -> if ((r != "scan" && r != "mark") || ok) { ask = null; if (r == "mark") markNow(s, frame) else handle(r, cam.pose) } }
            if (ok && (learning || relocating)) markerStep(s, frame)
            val ap = anchor?.pose
            if (ap != null) {
                anchorPose = ap; ap.toMatrix(anchorM, 0)
                val inv = ap.inverse()
                inv.transformPoint(cam.pose.translation).copyInto(eyeL)
                val z = cam.pose.zAxis; inv.rotateVector(floatArrayOf(-z[0], -z[1], -z[2])).copyInto(fwdL)
                Matrix.multiplyMM(vpA, 0, vp, 0, anchorM, 0)
            }
            when (mode) {
                Mode.SCAN -> if (ok && ap != null) { scanStep(s); drawScan() }
                Mode.ROUND, Mode.OVER -> if (ap != null && !relocating) { roundStep(dt); aimStep(dt); drawFlies(cam.pose, haveDepth); drawPoints(dt) }
                Mode.SHOW -> if (ap != null) { showStep(dt); drawFlies(cam.pose, haveDepth); drawPoints(dt) }
                else -> { aimFill = 0f; aimState = 0 }
            }
            if (ap != null && !relocating) {
                val k = fwAsk
                if (k != 0) {
                    fwAsk = 0
                    fw.floorY = floorY; fw.topY = if (ceilY.isNaN()) floorY + 2.45f else ceilY - 0.15f
                    if (k == 2) fw.finale() else fw.round()
                    Diary.note(if (k == 2) "FINALE fireworks started" else "CELEBRATION fireworks started")
                }
                if (fw.busy) { fw.step(dt); drawFireworks() }
            }
            buzzStep()
            afterDraw?.invoke(w, h)   // Nightlife: this phone's own view for the bar's TVs, only while on air
        } catch (e: Exception) {
            Diary.note("frame error: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    /** photograph the middle of the camera picture and teach it to Google AR */
    private fun markNow(s: Session, frame: Frame) {
        val img = try { frame.acquireCameraImage() } catch (e: Exception) { Diary.note("marker: no camera image (${e.javaClass.simpleName})"); ui.marker("bad"); return }
        val bmp: Bitmap
        try {
            val w0 = img.width; val h0 = img.height
            val side = (min(w0, h0) * 0.75f).toInt(); val x0 = (w0 - side) / 2; val y0 = (h0 - side) / 2
            val pl = img.planes[0]; val buf = pl.buffer; val rs = pl.rowStride; val ps = pl.pixelStride
            val px = IntArray(side * side)
            for (y in 0 until side) for (x in 0 until side) {
                val v = buf.get((y0 + y) * rs + (x0 + x) * ps).toInt() and 0xFF
                px[y * side + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            bmp = Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888)
        } finally { img.close() }
        try {
            val db = AugmentedImageDatabase(s)
            db.addImage("marker", bmp)
            val c = s.config; c.augmentedImageDatabase = db; s.configure(c)
            markerRel = null; learning = true; seenFrames = 0
            Diary.note("MARKER photographed (${bmp.width} px), learning it")
            ui.marker("learning")
        } catch (e: ImageInsufficientQualityException) {
            Diary.note("MARKER refused: not enough detail"); ui.marker("bad")
        } catch (e: Exception) {
            Diary.note("MARKER failed: ${e.javaClass.simpleName} ${e.message}"); ui.marker("bad")
        }
    }

    /** learning: once the picture is seen steadily, remember where the room's pin is from it.
     *  relocating: once it is seen steadily again (after coming back), put the room's pin back from it. */
    private fun markerStep(s: Session, frame: Frame) {
        val im = frame.getUpdatedTrackables(AugmentedImage::class.java).firstOrNull {
            it.trackingState == TrackingState.TRACKING && it.trackingMethod == AugmentedImage.TrackingMethod.FULL_TRACKING
        }
        if (im == null) { seenFrames = 0; return }
        if (++seenFrames < 12) return
        val p = im.centerPose
        if (learning) {
            val ap = anchor?.pose ?: return
            markerRel = p.inverse().compose(ap); learning = false
            Diary.note("MARKER learned · %.2f m wide · %.1f m from the room's pin".format(im.extentX, hyp(markerRel!!.tx(), markerRel!!.tz())))
            ui.marker("learned")
        } else if (relocating) {
            val rel = markerRel ?: return
            val np = p.compose(rel)
            // keep the room upright: only its turn (yaw) comes from the picture
            val xa = np.xAxis; val yaw = atan2(-xa[2], xa[0])
            val up = Pose(np.translation, floatArrayOf(0f, sin(yaw / 2f), 0f, cos(yaw / 2f)))
            anchor?.detach(); anchor = s.createAnchor(up)
            relocating = false
            Diary.note("MARKER seen: room put back")
            ui.marker("found")
        }
    }

    private fun handle(r: String, eye: Pose) {
        val s = session ?: return
        when (r) {
            "scan" -> {
                anchor?.detach()
                anchor = s.createAnchor(Pose.makeTranslation(eye.tx(), eye.ty(), eye.tz()))
                path.clear(); floorPts.clear(); floorY = Float.NaN; ceilY = Float.NaN; hull = emptyList(); zone = emptyList(); walked = 0f
                mode = Mode.SCAN; Diary.note("scan started")
            }
            "wait" -> { finishZone(); flies.clear(); parts.clear(); fw.stop(); mode = Mode.WAIT; Diary.note("waiting for the round (nothing on screen)") }
            "round" -> { newRound(); mode = Mode.ROUND }
            "scanround" -> { finishZone(); parts.clear(); newRound(); mode = Mode.ROUND }
            "scanresume" -> {
                finishZone(); parts.clear(); aimId = -1; aimFill = 0f; aimState = 0
                var back = 0
                for (f in flies) {
                    if (f.caught || f.st == Fly.St.GONE) { f.st = Fly.St.GONE; continue }
                    f.st = Fly.St.HIDDEN; f.wait = 0.3f + Random.nextFloat() * 1.5f; f.fade = 0f
                    randomPoint(f.pos); pickTarget(f); back++
                }
                mode = Mode.ROUND; Diary.note("ROOM found again mid-round: $back beerflies back in it")
            }
            "over" -> {
                for (f in flies) { if (f.st == Fly.St.HIDDEN) f.st = Fly.St.GONE; if (f.st == Fly.St.FLY || f.st == Fly.St.APPEAR || f.st == Fly.St.VANISH) { f.st = Fly.St.LEAVE; f.t = 0f } }
                aimId = -1; aimFill = 0f; aimState = 0; mode = Mode.OVER
                roundReport()
            }
            "show" -> { trophy = false; stunt = false; newShow(); mode = Mode.SHOW }
            "trophy" -> { trophy = true; stunt = false; newTrophy(); mode = Mode.SHOW }
            "stunt" -> { trophy = false; stunt = true; newStunt(); mode = Mode.SHOW }
            "idle" -> { mode = Mode.IDLE; flies.clear(); parts.clear(); fw.stop() }
        }
    }

    // the room's real light (Google AR "environmental HDR"): where the main light is and its colour, the soft light
    // from all around (spherical harmonics, 9 numbers per colour) and, now and then, a small picture of the room
    // all around (a cube map) for the glass to reflect. Until it has a reading: a soft light from above.
    private val sunDir = floatArrayOf(0.30f, 0.90f, 0.30f); private val sunCol = floatArrayOf(0.45f, 0.43f, 0.40f)
    private val sh = FloatArray(27).also { it[0] = 0.62f; it[1] = 0.60f; it[2] = 0.56f; it[3] = 0.12f; it[4] = 0.12f; it[5] = 0.11f }
    private var envOn = false; private var envGain = 1f; private var envFrame = 0; private var lightLogged = false; private var lightReads = 0
    private val SH_K = floatArrayOf(0.282095f, -0.325735f, 0.325735f, -0.325735f, 0.273137f, -0.273137f, 0.078848f, -0.273137f, 0.136569f)
    private fun readLight(frame: Frame) {
        val le = frame.lightEstimate
        if (le.state != LightEstimate.State.VALID) return
        val k = 0.15f
        val d = le.environmentalHdrMainLightDirection; val ci = le.environmentalHdrMainLightIntensity
        for (i in 0..2) { sunDir[i] += (d[i] - sunDir[i]) * k; sunCol[i] += (ci[i] - sunCol[i]) * k }
        val c = le.environmentalHdrAmbientSphericalHarmonics
        for (i in 0 until 27) sh[i] += (c[i] * SH_K[i / 3] - sh[i]) * k
        // one colour for the wings' film: the soft light from above, kept in a sensible range
        for (i in 0..2) light[i] += ((sh[i] + sh[3 + i] * -1f + sunCol[i] * 0.3f).coerceIn(0.5f, 1.3f) - light[i]) * 0.1f
        if (envFrame++ % 30 == 0) try {
            val faces = le.acquireEnvironmentalHdrCubeMap()
            try { uploadEnv(faces) } finally { faces.forEach { it.close() } }
        } catch (e: Exception) { if (!lightLogged) Diary.note("LIGHT room picture failed: ${e.javaClass.simpleName}") }
        // the first readings are blank while Google AR is still looking: log after ~10 s of readings, then every 3 minutes
        lightReads++
        if (lightReads == 300 || lightReads % 10800 == 0) { lightLogged = true
            Diary.note("LIGHT room's real light ON · main light from (%.2f, %.2f, %.2f) strength (%.2f, %.2f, %.2f) · all-around (%.2f, %.2f, %.2f) · room picture %s".format(
                d[0], d[1], d[2], ci[0], ci[1], ci[2], c[0], c[1], c[2], if (envOn) "yes" else "no"))
        }
    }
    /** the six faces of the room picture (half-floats, linear light) -> one cube texture (squared-root, scaled) */
    private fun uploadEnv(faces: Array<out android.media.Image>) {
        if (faces.size < 6) return
        val n = faces[0].width
        val vals = Array(6) { FloatArray(n * n * 3) }; var peak = 0.01f
        for (f in 0 until 6) {
            val pl = faces[f].planes[0]; val b = pl.buffer.order(ByteOrder.nativeOrder()); val ps = pl.pixelStride; val rs = pl.rowStride
            for (y in 0 until n) for (x in 0 until n) for (ch in 0..2) {
                val v = android.util.Half.toFloat(b.getShort(y * rs + x * ps + ch * 2)).coerceAtLeast(0f)
                vals[f][(y * n + x) * 3 + ch] = v; if (v > peak) peak = v
            }
        }
        envGain = peak.coerceIn(0.05f, 16f)
        val px = ByteBuffer.allocateDirect(n * n * 4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, envTex)
        for (f in 0 until 6) {
            px.position(0)
            for (i in 0 until n * n) { for (ch in 0..2) px.put((sqrt(vals[f][i * 3 + ch] / envGain) * 255f).toInt().coerceIn(0, 255).toByte()); px.put(255.toByte()) }
            px.position(0)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + f, 0, GLES20.GL_RGBA, n, n, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
        envOn = true
    }

    private var depthCopy: ByteArray? = null; private var depthW = 0; private var depthH = 0; private var depthStride = 0; private var depthFrame = 0
    private fun uploadDepth(frame: Frame): Boolean = try {
        frame.acquireDepthImage16Bits().use { img ->
            val p = img.planes[0]
            if (depthFrame++ % 6 == 0) {   // a copy now and then: where the shy ones can hide
                val b = p.buffer.duplicate(); b.position(0)
                val n = b.remaining(); val c = depthCopy?.takeIf { it.size == n } ?: ByteArray(n).also { depthCopy = it }
                b.get(c); depthW = img.width; depthH = img.height; depthStride = p.rowStride
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE_ALPHA, img.width, img.height, 0, GLES20.GL_LUMINANCE_ALPHA, GLES20.GL_UNSIGNED_BYTE, p.buffer)
        }
        true
    } catch (e: Exception) { false }

    // ------------------------------------------------------------------ the scan: the play area = where you walked + the floor seen
    private var scanFrame = 0; private var lastScanUi = 0L
    private fun scanStep(s: Session) {
        if (++scanFrame % 6 != 0) return
        val ap = anchorPose ?: return
        val inv = ap.inverse()
        // where the player stands now
        val last = path.lastOrNull()
        if (last == null || hyp(eyeL[0] - last[0], eyeL[2] - last[1]) > 0.2f) {
            if (last != null) walked += hyp(eyeL[0] - last[0], eyeL[2] - last[1])
            path.add(floatArrayOf(eyeL[0], eyeL[2]))
        }
        // the floor: the lowest real upward surface clearly below the phone; and a ceiling if Google AR sees one
        for (pl in s.getAllTrackables(Plane::class.java)) {
            if (pl.trackingState != TrackingState.TRACKING || pl.subsumedBy != null) continue
            val c = inv.transformPoint(pl.centerPose.translation)
            if (pl.type == Plane.Type.HORIZONTAL_DOWNWARD_FACING) { if (c[1] > eyeL[1] + 0.2f && (ceilY.isNaN() || c[1] < ceilY)) ceilY = c[1]; continue }
            if (pl.type != Plane.Type.HORIZONTAL_UPWARD_FACING || c[1] > eyeL[1] - 0.6f || pl.extentX * pl.extentZ < 0.15f) continue
            if (floorY.isNaN() || c[1] < floorY - 0.1f) { floorY = c[1] }
            if (abs(c[1] - floorY) > 0.15f) continue
            val poly = pl.polygon; poly.rewind()
            val cp = pl.centerPose
            while (poly.remaining() >= 2) {
                val x = poly.get(); val z = poly.get()
                val wp = cp.transformPoint(floatArrayOf(x, 0f, z)); val l = inv.transformPoint(wp)
                val key = (Math.floor(l[0] / 0.2).toLong() shl 32) xor (Math.floor(l[2] / 0.2).toLong() and 0xffffffffL)
                // founder test b1: floor seen through a doorway made the next room part of the play area -> only floor within REACH of where he walked
                if (floorPts.size < 3000 && nearPath(l[0], l[2], REACH_M)) floorPts[key] = floatArrayOf(l[0], l[2])
            }
        }
        hull = convexHull(path + floorPts.values)
        val now = SystemClock.uptimeMillis()
        if (now - lastScanUi > 400) { lastScanUi = now; ui.scan(area(hull), walked, !floorY.isNaN()) }
    }

    /** the flying space: the outline pulled in 25 cm (or 15%), from 1 m above the floor up to under the ceiling (2.1 m at most) */
    private fun finishZone() {
        if (floorY.isNaN()) floorY = eyeL[1] - 1.35f
        val cx = hull.map { it[0] }.average().toFloat(); val cz = hull.map { it[1] }.average().toFloat()
        walkedZone = path.toList()
        zone = hull.map { p -> val dx = p[0] - cx; val dz = p[1] - cz; val d = hyp(dx, dz); val k = if (d < 1e-3f) 0f else min(0.25f, d * 0.15f) / d
            floatArrayOf(p[0] - dx * k, p[1] - dz * k) }
        if (zone.size < 3) zone = listOf(floatArrayOf(eyeL[0] - 1f, eyeL[2] - 1f), floatArrayOf(eyeL[0] + 1f, eyeL[2] - 1f), floatArrayOf(eyeL[0] + 1f, eyeL[2] + 1f), floatArrayOf(eyeL[0] - 1f, eyeL[2] + 1f))
        bandLo = floorY + WAIST
        bandHi = max(bandLo + 0.5f, min(floorY + 2.1f, if (ceilY.isNaN()) 99f else ceilY - 0.25f))
        val xs = zone.map { it[0] }; val zs = zone.map { it[1] }
        Diary.note("ROOM play area %.1f m² (%.1f x %.1f m) · walked %.1f m · floor %s · ceiling %s · they fly %.2f-%.2f m above the floor · %d floor points · %d walked points".format(
            area(hull), xs.max() - xs.min(), zs.max() - zs.min(), walked, if (floorPts.isEmpty()) "guessed (none seen)" else "seen",
            if (ceilY.isNaN()) "not seen" else "%.2f m up".format(ceilY - floorY), bandLo - floorY, bandHi - floorY, floorPts.size, walkedZone.size))
    }

    // ------------------------------------------------------------------ the round
    private fun newRound() {
        flies.clear(); parts.clear(); caughtCount = 0; roundT = 0f; aimId = -1; aimFill = 0f; misses = 0; dodges = 0
        val ps = Pers.values()
        val r = roundNo - 1
        fillS = 0.6f + 0.1f * r
        for (i in 0 until roundCount) {
            // round 1 = the slowest (0.5-0.9 m/s) ... round 10 = the fastest (1.6-2.0 m/s) and most agile
            val sp = 0.5f + 0.12f * r + 0.4f * Random.nextFloat()
            val f = Fly(i + 1, ps[(i + r) % ps.size], sp, 1.4f + 0.35f * r + 1.2f * Random.nextFloat(), false)
            f.st = Fly.St.HIDDEN; f.wait = 0.2f + i * 0.35f + Random.nextFloat() * 0.3f
            randomPoint(f.pos); pickTarget(f)
            flies.add(f)
        }
        // founder test b1: no fast ones by chance, 0 dodges -> the fastest 3 of every 10 always dodge
        // more of them dodge each round: 3 of 10 in round 1 ... all of them by round 10
        val fastIds = flies.sortedByDescending { it.speed }.take(max(1, (flies.size * min(1f, 0.3f + 0.08f * r) + 0.5f).toInt())).map { it.id }.toSet()
        flies.replaceAll { f -> if (f.id in fastIds) Fly(f.id, f.pers, f.speed, f.agility, true).also { n -> f.pos.copyInto(n.pos); f.tgt.copyInto(n.tgt); n.wait = f.wait } else f }
        Diary.note("ROUND ${roundNo} started · wings ${wt.name} · ring %.1f s · ${flies.size} beerflies: ".format(fillS) + flies.joinToString { "#${it.id} ${it.pers.en}${if (it.fast) " (fast)" else ""} %.2f m/s".format(it.speed) })
        Diary.battery("round start")
    }

    private fun roundStep(dt: Float) {
        roundT += dt
        for (f in flies) stepFly(f, dt)
        if (mode == Mode.ROUND && (roundT % 30f) < dt) Diary.battery("round %.0f s".format(roundT))
    }

    private fun stepFly(f: Fly, dt: Float) {
        f.t += dt
        f.prev[0] = f.vel[0]; f.prev[1] = f.vel[1]; f.prev[2] = f.vel[2]
        when (f.st) {
            Fly.St.HIDDEN -> {
                f.fade = 0f
                f.wait -= dt
                if (f.wait <= 0f && mode == Mode.ROUND) {
                    randomPoint(f.pos); f.vel.fill(0f); pickTarget(f)
                    f.st = Fly.St.APPEAR; f.t = 0f; if (f.cameAt == 0f) f.cameAt = roundT
                    popSound(f, true)
                    sparkle(f.pos, 14)
                }
            }
            Fly.St.APPEAR -> { f.fade = (f.t / 0.35f).coerceAtMost(1f); f.scale = 0.3f + 0.7f * ease(f.fade); fly(f, dt, 0.4f); if (f.t >= 0.35f) { f.st = Fly.St.FLY; f.t = 0f } }
            Fly.St.FLY -> {
                fly(f, dt, 1f)
                f.nextVanish -= dt
                if (f.nextVanish <= 0f) {
                    // now and then one vanishes and pops up somewhere else (not while you are aiming at it)
                    if (aimId != f.id && Random.nextFloat() < 0.5f) { f.st = Fly.St.VANISH; f.t = 0f; popSound(f, false); sparkle(f.pos, 10) }
                    f.nextVanish = 10f + Random.nextFloat() * 15f
                }
            }
            Fly.St.VANISH -> { f.fade = 1f - (f.t / 0.3f).coerceAtMost(1f); f.scale = 0.4f + 0.6f * f.fade; fly(f, dt, 0.4f)
                if (f.t >= 0.3f) { f.st = Fly.St.HIDDEN; f.t = 0f; f.wait = 1f + Random.nextFloat() * 2f } }
            Fly.St.SALUTE -> {
                // it stops, turns to the catcher, raises a wing and bows twice
                damp(f, dt, 6f); f.fade = 1f; f.scale = 1f
                f.yaw = turnTo(f.yaw, facing(f.pos, eyeL), dt * 8f)
                f.pitch = -28f * sin((f.t / 0.35f * PI).toFloat()).let { if (f.t < 0.7f) abs(it) else 0f }
                f.roll *= 0.9f
                f.saluteWing = min(1f, f.t / 0.15f)
                if (f.t >= 0.75f) { f.st = Fly.St.DIVE; f.t = 0f; f.pos.copyInto(f.catchAt) }
            }
            Fly.St.DIVE -> {
                // it flies into the phone, spinning, getting smaller
                val k = (f.t / 0.55f).coerceAtMost(1f); val e = k * k
                val tx = eyeL[0] + fwdL[0] * 0.12f; val ty = eyeL[1] + fwdL[1] * 0.12f - 0.03f; val tz = eyeL[2] + fwdL[2] * 0.12f
                for (i in 0..2) f.pos[i] = f.catchAt[i] + ((if (i == 0) tx else if (i == 1) ty else tz) - f.catchAt[i]) * e
                f.scale = 1f - 0.65f * k; f.yaw += dt * 720f; f.pitch = 40f * k; f.saluteWing = 0f
                if (k >= 1f) {
                    f.st = Fly.St.GONE; f.fade = 0f; f.caught = true; caughtCount++
                    snd.clink()
                    val sp = toScreen(f.catchAt) ?: floatArrayOf(w / 2f, h / 2f)
                    Diary.note("CAUGHT #${f.id} ${f.pers.en}${if (f.fast) " (fast)" else ""} at %.1f s into the round (it came %.1f s in) · aimed %.2f s · %d misses on it · %d dodges · %.1f m away · %d of %d".format(
                        roundT, f.cameAt, f.aimSecs, f.misses, f.dodges, dist(f.catchAt, eyeL), caughtCount, flies.size))
                    ui.caught(caughtCount, flies.size, sp[0], sp[1])
                }
            }
            Fly.St.GONE -> { f.fade = 0f }
            Fly.St.LEAVE -> {
                // the round is over: the ones left fly up and away
                f.vel[1] += dt * 2.5f; for (i in 0..2) f.pos[i] += f.vel[i] * dt
                f.fade = (1f - f.t / 1.5f).coerceAtLeast(0f); if (f.t > 1.5f) f.st = Fly.St.GONE
            }
        }
        if (f.st != Fly.St.GONE && f.st != Fly.St.HIDDEN) body(f, dt)
    }

    /** the flying itself: towards its target, in its own way */
    private fun fly(f: Fly, dt: Float, power: Float) {
        f.tgtT -= dt
        var spd = f.speed; var acc = f.agility
        val dEye = dist(f.pos, eyeL)
        val aimed = aimId == f.id && aimFill > 0f
        when (f.pers) {
            Pers.SHY -> {
                // stays far; when you come near or aim at it, it runs to the far side of the room (and hides behind things if it can)
                f.shyFleeT -= dt
                if ((dEye < 1.8f || (aimed && aimFill > 0.25f)) && f.shyFleeT <= 0f) {
                    f.shyFleeT = 2.5f; farTarget(f, true); babble(f, Sound.Mood.SCARED)
                }
                if (f.shyFleeT > 0f) { spd *= 1.45f; acc *= 1.6f }
            }
            Pers.SHOWOFF -> {
                // loops the loop now and then, right where you can see it
                if (f.loopT < 0f) { f.nextLoop -= dt; if (f.nextLoop <= 0f && f.st == Fly.St.FLY) { f.loopT = 0f; f.nextLoop = 5f + Random.nextFloat() * 5f } }
                else { f.loopT += dt; if (f.loopT >= 1.6f) { f.loopT = -1f; f.off.fill(0f) } }
            }
            Pers.TEASER -> {
                // comes close in front of you, wiggles, babbles... then escapes when you aim
                f.teaseT -= dt
                when (f.tease) {
                    0 -> if (f.teaseT <= 0f && f.st == Fly.St.FLY) { f.tease = 1; f.teaseT = 6f; f.teaseSide = if (Random.nextBoolean()) 1f else -1f }
                    1 -> { teaseSpot(f); spd *= 1.25f; if (dist(f.pos, f.tgt) < 0.25f) { f.tease = 2; f.teaseT = 1.6f + Random.nextFloat(); babble(f, Sound.Mood.TEASE) }
                           if (f.teaseT <= 0f) f.tease = 3 }
                    2 -> { teaseSpot(f); if (f.teaseT <= 0f) { f.tease = 3; f.teaseT = 2f; farTarget(f, false) } }
                    3 -> { spd *= 1.7f; acc *= 1.8f; if (f.teaseT <= 0f) { f.tease = 0; f.teaseT = 6f + Random.nextFloat() * 5f } }
                }
                if (aimed && aimFill > 0.3f && (f.tease == 1 || f.tease == 2)) { f.tease = 3; f.teaseT = 2f; farTarget(f, false); babble(f, Sound.Mood.TEASE) }
            }
            Pers.TIPSY -> {}
        }
        val wander = !(f.pers == Pers.TEASER && (f.tease == 1 || f.tease == 2))
        if (wander && (f.tgtT <= 0f || dist(f.pos, f.tgt) < 0.25f)) pickTarget(f)
        // steer: the speed it wants, towards the target, slowing as it arrives
        val dx = f.tgt[0] - f.pos[0]; val dy = f.tgt[1] - f.pos[1]; val dz = f.tgt[2] - f.pos[2]
        val d = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
        val want = min(spd, d * 1.6f) * power
        val sx = dx / d * want - f.vel[0]; val sy = dy / d * want - f.vel[1]; val sz = dz / d * want - f.vel[2]
        val sl = sqrt(sx * sx + sy * sy + sz * sz); val k = if (sl > acc * dt) acc * dt / sl else 1f
        f.vel[0] += sx * k; f.vel[1] += sy * k; f.vel[2] += sz * k
        // never into the player (except a teaser showing off up close)
        if (dEye < 0.5f && !(f.pers == Pers.TEASER && f.tease == 2)) for (i in 0..2) f.vel[i] += (f.pos[i] - eyeL[i]) / dEye * 3f * dt
        var lx = 0f; var ly = 0f; var lz = 0f
        if (f.pers == Pers.TIPSY) {
            // zig-zag sideways and bob, like it had one too many
            val hs = hyp(f.vel[0], f.vel[2]).coerceAtLeast(0.05f)
            val zig = sin(f.t * 2f * PI.toFloat() * 1.1f) * 0.45f
            lx = -f.vel[2] / hs * zig; lz = f.vel[0] / hs * zig; ly = sin(f.t * 3.7f) * 0.15f
        }
        f.pos[0] += (f.vel[0] + lx) * dt; f.pos[1] += (f.vel[1] + ly) * dt; f.pos[2] += (f.vel[2] + lz) * dt
        keepInside(f)
        if (f.pers == Pers.SHOWOFF && f.loopT >= 0f) {
            val ph = f.loopT / 1.6f * 2f * PI.toFloat(); val r = 0.32f
            val hs = hyp(f.vel[0], f.vel[2]).coerceAtLeast(0.05f); val fx = f.vel[0] / hs; val fz = f.vel[2] / hs
            f.off[0] = fx * r * sin(ph); f.off[1] = r * (1f - cos(ph)); f.off[2] = fz * r * sin(ph)
        }
    }

    /** the teaser's spot: 0.9 m in front of the player, a little to one side */
    private fun teaseSpot(f: Fly) {
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f); val fx = fwdL[0] / hs; val fz = fwdL[2] / hs
        f.tgt[0] = eyeL[0] + fx * 0.9f - fz * 0.25f * f.teaseSide
        f.tgt[1] = max(eyeL[1] - 0.05f, bandLo)
        f.tgt[2] = eyeL[2] + fz * 0.9f + fx * 0.25f * f.teaseSide
    }

    private fun keepInside(f: Fly) {
        if (f.pos[1] < bandLo) { f.pos[1] = bandLo; if (f.vel[1] < 0f) f.vel[1] *= -0.3f }
        if (f.pos[1] > bandHi) { f.pos[1] = bandHi; if (f.vel[1] > 0f) f.vel[1] *= -0.3f }
        if (!inside(f.pos[0], f.pos[2])) {
            val c = nearestWalked(f.pos[0], f.pos[2]) ?: centre(); val dx = c[0] - f.pos[0]; val dz = c[1] - f.pos[2]; val d = hyp(dx, dz).coerceAtLeast(1e-3f)
            f.vel[0] += dx / d * 0.08f; f.vel[2] += dz / d * 0.08f
            if (!inside(f.pos[0] + dx / d * 0.02f, f.pos[2] + dz / d * 0.02f)) { f.pos[0] += dx / d * 0.03f; f.pos[2] += dz / d * 0.03f }
            if (f.st == Fly.St.FLY) { f.outS += 1f / 60f; f.tgtT = 0f }
        }
    }

    private fun damp(f: Fly, dt: Float, k: Float) { val m = exp(-k * dt); for (i in 0..2) { f.vel[i] *= m; f.pos[i] += f.vel[i] * dt } }

    /** the attitude: facing, banking into turns, nose down when fast; the wings, the slosh, the foam's twirl, the splashes */
    private fun body(f: Fly, dt: Float) {
        val hs = hyp(f.vel[0], f.vel[2]); val spd = sqrt(hs * hs + f.vel[1] * f.vel[1])
        val oldYaw = f.yaw
        if (f.st == Fly.St.FLY || f.st == Fly.St.APPEAR || f.st == Fly.St.VANISH || f.st == Fly.St.LEAVE || mode == Mode.SHOW) {
            if (f.pers == Pers.TEASER && f.tease == 2) f.yaw = turnTo(f.yaw, facing(f.pos, eyeL), dt * 6f)
            else if (hs > 0.08f && mode != Mode.SHOW) f.yaw = turnTo(f.yaw, Math.toDegrees(atan2(-f.vel[0], -f.vel[2]).toDouble()).toFloat(), dt * 5f)
            var rollT = (-f.yawRate * 0.12f).coerceIn(-35f, 35f)
            var pitchT = -spd * 14f
            when (f.pers) {
                Pers.TIPSY -> { rollT += 18f * sin(f.t * 2.3f); pitchT += 8f * sin(f.t * 1.7f) }
                Pers.TEASER -> if (f.tease == 2) rollT = 22f * sin(f.t * 2f * PI.toFloat() * 2.6f)   // the taunting wiggle
                Pers.SHY -> if (f.shyFleeT > 0f) pitchT -= 12f
                Pers.SHOWOFF -> {}
            }
            if (mode != Mode.SHOW) {
                f.roll += (rollT - f.roll) * min(1f, dt * 4f)
                f.pitch += (pitchT - f.pitch) * min(1f, dt * 4f)
            }
        }
        var dy = f.yaw - oldYaw; if (dy > 180f) dy -= 360f; if (dy < -180f) dy += 360f
        f.yawRate += (dy / dt.coerceAtLeast(1e-3f) - f.yawRate) * min(1f, dt * 6f)
        // wings: the beat follows speed and agility (type 1 "Moth": slow, wide strokes)
        val nervous = if (f.pers == Pers.SHY && f.shyFleeT > 0f) 1.35f else 1f
        // each round's wing type has its own stroke and beat (founder round 5: ten wings, each its own speed and agility)
        f.beat = (wt.beat + spd * 4f + f.agility * 0.6f) * nervous
        f.wingAmp = wt.amp * (if (f.pers == Pers.SHOWOFF) 1.2f else if (f.pers == Pers.SHY) 0.8f else 1f)
        f.wingPh += dt * f.beat * 2f * PI.toFloat()
        // the beer: a spring that lags behind the mug's moves (it tilts against the push, then sways back and forth)
        val ax = (f.vel[0] - f.prev[0]) / dt.coerceAtLeast(1e-3f); val az = (f.vel[2] - f.prev[2]) / dt.coerceAtLeast(1e-3f)
        val yr = Math.toRadians(f.yaw.toDouble()); val cy = cos(yr).toFloat(); val sy = sin(yr).toFloat()
        val axM = ax * cy - az * sy; val azM = ax * sy + az * cy
        val pitchAll = f.pitch + (if (f.loopT >= 0f) -f.loopT / 1.6f * 360f else 0f)
        val tX = (-axM / 9.8f * 2.5f - tan(Math.toRadians(f.roll.toDouble().coerceIn(-60.0, 60.0))).toFloat()).coerceIn(-0.4f, 0.4f)
        val tZ = (-azM / 9.8f * 2.5f + tan(Math.toRadians(pitchAll.toDouble().coerceIn(-60.0, 60.0))).toFloat()).coerceIn(-0.4f, 0.4f)
        f.tvX += ((tX - f.tiltX) * 70f - f.tvX * 4.5f) * dt; f.tvZ += ((tZ - f.tiltZ) * 70f - f.tvZ * 4.5f) * dt
        f.tiltX = (f.tiltX + f.tvX * dt).coerceIn(-0.38f, 0.38f); f.tiltZ = (f.tiltZ + f.tvZ * dt).coerceIn(-0.38f, 0.38f)
        // the foam twirls with the turns
        f.twirlV += (Math.toRadians(f.yawRate.toDouble()).toFloat() * 1.4f - f.twirlV) * min(1f, dt * 2f); f.twirl += f.twirlV * dt
        // splashes: a hard push or a big slosh throws drops of beer and foam over the rim
        f.splashT -= dt
        val push = hyp(ax, az) + abs(f.tvX) * 0.6f + abs(f.tvZ) * 0.6f + (if (f.loopT >= 0f) 3f else 0f)
        if (push > 2.2f && f.splashT <= 0f && f.fade > 0.5f) { f.splashT = 0.06f; splash(f, ((push - 2.2f) * 2f).toInt().coerceIn(1, 5)) }
    }

    private fun pickTarget(f: Fly) {
        when (f.pers) {
            Pers.SHY -> farTarget(f, true)
            Pers.SHOWOFF -> if (Random.nextFloat() < 0.6f) inView(f) else randomPoint(f.tgt)
            else -> randomPoint(f.tgt)
        }
        f.tgtT = 2.5f + Random.nextFloat() * 3.5f
    }
    /** the farthest of a few random spots, a hidden one (behind something real) if the shy one can find one */
    private fun farTarget(f: Fly, shy: Boolean) {
        var best = -1f; val p = FloatArray(3)
        repeat(8) {
            randomPoint(p)
            val score = dist(p, eyeL) + (if (shy && hiddenFromEye(p)) 2f else 0f)
            if (score > best) { best = score; p.copyInto(f.tgt) }
        }
        f.tgtT = 3f + Random.nextFloat() * 3f
    }
    /** the show-off likes the spotlight: a spot 1.5-3 m in front of you */
    private fun inView(f: Fly) {
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f); val fx = fwdL[0] / hs; val fz = fwdL[2] / hs
        repeat(6) {
            val d = 1.5f + 1.5f * Random.nextFloat(); val side = (Random.nextFloat() - 0.5f) * 1.6f
            val x = eyeL[0] + fx * d - fz * side; val z = eyeL[2] + fz * d + fx * side
            if (inside(x, z)) { f.tgt[0] = x; f.tgt[2] = z; f.tgt[1] = bandLo + Random.nextFloat() * (bandHi - bandLo); return }
        }
        randomPoint(f.tgt)
    }
    /** is something real between the player and this spot? (the room's depth, within 3 m) */
    private fun hiddenFromEye(p: FloatArray): Boolean {
        val d = depthCopy ?: return false
        if (depthW == 0) return false
        val wv = floatArrayOf(p[0], p[1], p[2], 1f); val c = FloatArray(4); Matrix.multiplyMV(c, 0, vpA, 0, wv, 0)
        if (c[3] <= 0.05f) return false
        val nx = c[0] / c[3]; val ny = c[1] / c[3]; if (abs(nx) > 0.95f || abs(ny) > 0.95f) return false
        val sx = nx * 0.5f + 0.5f; val sy = ny * 0.5f + 0.5f
        val u = (camUv[0] + (camUv[2] - camUv[0]) * sx) * (1 - sy) + (camUv[4] + (camUv[6] - camUv[4]) * sx) * sy
        val v = (camUv[1] + (camUv[3] - camUv[1]) * sx) * (1 - sy) + (camUv[5] + (camUv[7] - camUv[5]) * sx) * sy
        val px = (u * depthW).toInt().coerceIn(0, depthW - 1); val py = (v * depthH).toInt().coerceIn(0, depthH - 1)
        val i = py * depthStride + px * 2; if (i + 1 >= d.size) return false
        val realM = ((d[i].toInt() and 255) or ((d[i + 1].toInt() and 255) shl 8)) / 1000f
        return realM > 0.1f && realM < 3f && realM < c[3] - 0.3f
    }

    // ------------------------------------------------------------------ the aim
    private fun aimStep(dt: Float) {
        if (mode != Mode.ROUND) { aimFill = 0f; aimState = 0; return }
        val aimR = 0.13f * w
        val focal = proj[5] * h / 2f
        var best: Fly? = null; var bestD = Float.MAX_VALUE; var bestFar = false
        for (f in flies) {
            if (f.st != Fly.St.FLY) continue
            val wp = world(f)
            val c = FloatArray(4); Matrix.multiplyMV(c, 0, vp, 0, floatArrayOf(wp[0], wp[1], wp[2], 1f), 0)
            if (c[3] <= 0.1f) continue
            val sx = (c[0] / c[3] + 1f) / 2f * w; val sy = (1f - c[1] / c[3]) / 2f * h
            val d = hyp(sx - w / 2f, sy - h / 2f)
            val rPx = SIZE * 0.7f / c[3] * focal
            if (d > max(aimR, rPx * 1.1f)) continue
            // founder test b1 (29 resets): the one you are already filling keeps the ring while it stays in the circle
            val score = if (f.id == aimId) d - aimR else d
            if (score < bestD) { bestD = score; best = f; bestFar = dist(f.pos, eyeL) > RANGE_M }
        }
        val b = best
        val prevFill = aimFill
        if (b != null && !bestFar) {
            if (b.id != aimId) {
                // a different beerfly: the ring starts again
                if (aimFill >= 0.3f) { misses++; flies.firstOrNull { it.id == aimId }?.let { it.misses++ }; Diary.note("aim switched from #$aimId (ring %.0f%%) to #${b.id}: ring reset".format(aimFill * 100)) }
                aimId = b.id; aimFill = 0f; b.dodged = false
            }
            aimFill += dt / fillS; b.aimSecs += dt
            // past half, a fast one tries to dodge
            if (b.fast && !b.dodged && prevFill < 0.5f && aimFill >= 0.5f) {
                b.dodged = true
                if (Random.nextFloat() < 0.7f) dodge(b)
            }
            aimState = 1
            if (aimFill >= 1f) { catchIt(b); aimFill = 0f; aimId = -1 }
        } else {
            aimState = if (b != null) 2 else 0
            if (aimFill > 0f) {
                aimFill = max(0f, aimFill - DRAIN_PER_S * dt)
                if (aimFill == 0f && prevFill > 0f) {
                    val f = flies.firstOrNull { it.id == aimId }
                    if (f != null && f.aimSecs > 0.18f) { misses++; f.misses++; Diary.note("aim lost on #${f.id} ${f.pers.en}: ring drained") }
                    aimId = -1
                }
            }
        }
    }

    private fun dodge(f: Fly) {
        dodges++; f.dodges++
        val side = if (Random.nextBoolean()) 1f else -1f
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f)
        f.vel[0] += -fwdL[2] / hs * 2.4f * side; f.vel[2] += fwdL[0] / hs * 2.4f * side; f.vel[1] += 0.6f
        f.tgtT = 0f
        val p = pan(f); snd.zip(p.first, p.second)
        Diary.note("DODGE #${f.id} ${f.pers.en} jinked away at half ring")
    }

    private fun catchIt(f: Fly) {
        f.st = Fly.St.SALUTE; f.t = 0f; f.loopT = -1f; f.off.fill(0f); f.tease = 0
        babble(f, Sound.Mood.HAPPY, force = true)
    }

    // ------------------------------------------------------------------ the curtain call (placeholder end show, 14.5 s, timed to the tune)
    private var showT = 0f; private var lineSaid = false
    private val showC = FloatArray(3); private val showR = FloatArray(3); private val showF = FloatArray(3)
    private fun newShow() {
        flies.clear(); parts.clear(); showT = 0f; lineSaid = false
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f)
        showF[0] = fwdL[0] / hs; showF[2] = fwdL[2] / hs; showR[0] = -showF[2]; showR[2] = showF[0]
        showC[0] = eyeL[0] + showF[0] * 2f; showC[1] = eyeL[1] + 0.05f; showC[2] = eyeL[2] + showF[2] * 2f
        val ps = Pers.values()
        for (i in 0 until COUNT) {
            val f = Fly(100 + i, ps[i % ps.size], 1f, 2f, false); f.showSlot = i; f.st = Fly.St.FLY; f.fade = 0f
            slot(i, f.tgt)
            f.pos[0] = f.tgt[0] + showF[0] * 1.5f + (Random.nextFloat() - 0.5f); f.pos[1] = f.tgt[1] + 1.6f; f.pos[2] = f.tgt[2] + showF[2] * 1.5f
            f.pos.copyInto(f.catchAt)
            flies.add(f)
        }
        Diary.note("SHOW curtain call started")
    }
    // ------------------------------------------------------------------ the shows (founder 12-02: "1 and 2")
    // After every round the beerflies come back for a stunt in front of the player: a different one each round and
    // more of them each time (3 after round 1 ... 10 after round 8 and 9). The game ends with THE CUP, the biggest show.
    @Volatile private var stuntRound = 0
    private var stunt = false
    /** one stunt after round [r] (1-9); ui.stuntDone() when it's over */
    fun startStunt(r: Int) { stuntRound = r.coerceIn(1, 9); ask = "stunt" }
    private val stuntPrev = HashMap<Int, FloatArray>()
    private var clinks = 0
    private fun newStunt() {
        flies.clear(); parts.clear(); showT = 0f; lineSaid = false; stuntPrev.clear(); clinks = 0
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f)
        showF[0] = fwdL[0] / hs; showF[2] = fwdL[2] / hs; showR[0] = -showF[2]; showR[2] = showF[0]
        showC[0] = eyeL[0] + showF[0] * 1.9f; showC[1] = eyeL[1] - 0.05f; showC[2] = eyeL[2] + showF[2] * 1.9f
        val n = (2 + stuntRound).coerceAtMost(COUNT)
        val ps = Pers.values()
        for (i in 0 until n) {
            val f = Fly(400 + i, ps[i % ps.size], 1f, 2f, false); f.showSlot = i; f.st = Fly.St.FLY; f.fade = 0f
            flies.add(f)
        }
        Diary.note("STUNT ${STUNTS[stuntRound - 1]} after round $stuntRound · $n beerflies")
    }
    /** a point in front of the player: x to the right, y up, z away from him (metres) */
    private fun at(x: Float, y: Float, z: Float, out: FloatArray) {
        out[0] = showC[0] + showR[0] * x + showF[0] * z; out[1] = showC[1] + y; out[2] = showC[2] + showR[2] * x + showF[2] * z
    }
    private fun foamBurst(p: FloatArray, n: Int) {
        repeat(n) {
            val v = floatArrayOf((Random.nextFloat() - 0.5f) * 1.2f, 0.6f + Random.nextFloat() * 1.1f, (Random.nextFloat() - 0.5f) * 1.2f)
            val foamy = Random.nextFloat() < 0.6f
            val c = if (foamy) floatArrayOf(1f, 0.97f, 0.9f, 0.95f) else floatArrayOf(1f, 0.72f, 0.15f, 0.9f)
            if (parts.size < 700) parts.add(Pt(p.copyOf(), v, 0f, 0.7f + 0.5f * Random.nextFloat(), c, if (foamy) 0.014f else 0.009f, true))
        }
    }
    private fun stuntStep(dt: Float) {
        showT += dt
        val u = showT; val n = flies.size; val tau = (2 * PI).toFloat()
        val kind = stuntRound
        val tgt = FloatArray(3)
        val beat = Music.BEAT.toFloat()
        for (f in flies) {
            f.t += dt
            val i = f.showSlot; val c = i - (n - 1) / 2f
            var yawMove = false; var pitch = 0f; var roll = 0f; var fade = 1f
            when (kind) {
                1 -> { // the conga line: a figure-eight, hips wiggling
                    val s = u * 0.16f - i * 0.07f
                    at(1.0f * sin(s * tau), 0.06f * sin(u * 8f + i), 0.45f * sin(2f * s * tau), tgt); yawMove = true; roll = 22f * sin(u * 7f + i)
                }
                2 -> { // the toast: pairs swing apart and clink together, foam flies
                    val pair = i / 2; val side = if (i % 2 == 0) -1f else 1f; val pairs = (n + 1) / 2
                    val sw = abs(sin(u * PI.toFloat() / 1.6f))
                    val xc = (pair - (pairs - 1) / 2f) * 0.6f
                    if (n % 2 == 1 && i == n - 1) at(0f, 0.45f + 0.05f * sin(u * 4f), 0.1f, tgt)
                    else at(xc + side * (0.1f + 0.22f * sw), 0.03f * sin(u * 5f), (pair % 2) * 0.25f, tgt)
                    roll = -side * 28f * (1f - sw)
                }
                3 -> { // loops side by side, all together
                    val a = u * 2.2f - i * 0.25f
                    at(c * 0.3f + 0.16f * cos(a), 0.16f * sin(a), 0f, tgt); roll = Math.toDegrees(a.toDouble()).toFloat() % 360f
                }
                4 -> { // the pyramid: rows of 4, 3, 2, 1 stack up, the top one flips
                    var row = 0; var col = i; var size = 4
                    while (col >= size && size > 1) { col -= size; row++; size-- }
                    val rows = mutableListOf<Int>(); var left = n; var sz = 4; while (left > 0) { rows += minOf(sz, left); left -= sz; sz = (sz - 1).coerceAtLeast(1) }
                    val inRow = rows.getOrElse(row) { 1 }
                    val rise = ease(((u - 0.6f - row * 0.5f) / 0.9f).coerceIn(0f, 1f))
                    at((col - (inRow - 1) / 2f) * 0.26f, -0.4f + row * 0.25f * rise + 0.015f * sin(u * 6f + i), 0f, tgt)
                    val top = row == rows.size - 1
                    if (top && u in 5f..5.7f) roll = (u - 5f) / 0.7f * 360f
                }
                5 -> { // the carousel: round and round, rising and dipping
                    val a = u * 1.3f + i * tau / n
                    at(0.75f * cos(a), 0.22f * sin(a * 2f + u * 2f), 0.4f + 0.45f * sin(a), tgt); yawMove = true; roll = -25f
                }
                6 -> { // the dive-bomb fly-past, one after another
                    val k = (u - 0.8f - i * (5.2f / n)) / 1.4f
                    val kk = k.coerceIn(0f, 1f)
                    at(-1.7f + 3.4f * kk, 1.0f - 4.6f * kk * (1f - kk) + 0.0f, 0.5f - 1.2f * kk * (1f - kk), tgt); yawMove = true
                    pitch = 45f * (1f - 2f * kk); fade = if (k < 0f || k > 1f) 0f else (minOf(kk, 1f - kk) * 8f).coerceAtMost(1f)
                    if (k in 0.45f..0.55f && Random.nextFloat() < 0.5f) sparkle(f.pos, 2)
                }
                7 -> { // the star: a ring that bursts open and pulls in on the beat
                    val r = 0.12f + 0.6f * (0.5f - 0.5f * cos(u * PI.toFloat() / (beat * 4f)))
                    val a = i * tau / n + u * 0.7f
                    at(r * cos(a), r * sin(a), 0f, tgt); roll = Math.toDegrees(a.toDouble()).toFloat() - 90f
                }
                8 -> { // the stadium wave, each one twirling at the top
                    val w = sin(u * 3f - i * 0.55f)
                    at(c * 0.25f, 0.38f * maxOf(0f, w), 0f, tgt)
                    f.yaw = facing(f.pos, eyeL) + if (w > 0.8f) (w - 0.8f) / 0.2f * 360f else 0f
                }
                else -> { // round 9: the tower, a spinning helix that bursts into sparkles
                    val a = u * 2.6f + i * tau / n
                    at(0.45f * cos(a), -0.5f + (i.toFloat() / n) * 1.1f + 0.08f * sin(u * 3f), 0.3f + 0.45f * sin(a), tgt); yawMove = true
                    if (u in 5.5f..5.55f) foamBurst(f.pos, 6)
                }
            }
            // fly in from above, and up and away at the end
            val kin = ease(((u - i * 0.07f) / 1.2f).coerceIn(0f, 1f))
            val kout = ((u - (STUNT_S - 1.3f)) / 1.3f).coerceIn(0f, 1f)
            val prev = stuntPrev.getOrPut(f.id) { tgt.copyOf() }
            f.pos[0] = tgt[0]; f.pos[1] = tgt[1] + 1.5f * (1f - kin) + 1.8f * kout * kout; f.pos[2] = tgt[2]
            if (kind != 8) f.yaw = if (yawMove && dist(prev, f.pos) > 1e-4f) facing(prev, f.pos) else facing(f.pos, eyeL)
            f.pos.copyInto(prev)
            f.pitch = pitch; f.roll = roll; f.fade = fade * minOf(kin * 2f, 1f) * (1f - kout)
            f.vel[0] = 0f; f.vel[1] = 0f; f.vel[2] = 0f
            body(f, dt)
        }
        if (kind == 2) { // the clinks: foam over the pairs
            val k = (u / 1.6f).toInt()
            if (k > clinks && u < STUNT_S - 1.3f) { clinks = k; for (p in 0 until n / 2) { val m = FloatArray(3); val a = flies[p * 2].pos; val b = flies[p * 2 + 1].pos; for (j in 0..2) m[j] = (a[j] + b[j]) / 2f; m[1] += 0.07f; foamBurst(m, 10) }; snd.clink() }
        }
        if (!lineSaid && u > 1.2f) { lineSaid = true; flies.firstOrNull()?.let { babble(it, Sound.Mood.HAPPY, force = true) } }
        if (u > STUNT_S) { mode = Mode.IDLE; flies.clear(); stunt = false; Diary.note("STUNT ended"); ui.stuntDone() }
    }

    // ---- THE CUP: the game's end, the biggest show (founder 12-02: "the big finale with the Cup should have the
    // biggest show of them all!"). A giant golden mug, the Cup; CUP_N beerflies with every round's wings spiral in,
    // lift it up, four of them pour beer into it until the foam overflows, then all of them toast it on the beat
    // while the finale's fireworks go off. Then the curtain call.
    private var cupY0 = 0f
    private fun newTrophy() {
        flies.clear(); parts.clear(); showT = 0f; lineSaid = false; clinks = 0
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f)
        showF[0] = fwdL[0] / hs; showF[2] = fwdL[2] / hs; showR[0] = -showF[2]; showR[2] = showF[0]
        showC[0] = eyeL[0] + showF[0] * 1.7f; showC[1] = eyeL[1]; showC[2] = eyeL[2] + showF[2] * 1.7f
        val cup = Fly(200, Pers.SHOWOFF, 1f, 2f, false); cup.st = Fly.St.FLY; cup.fade = 0f; cup.scale = 3.0f; cup.gold = true; cup.noWings = true
        cup.showSlot = -1; flies.add(cup)
        val ps = Pers.values()
        for (i in 0 until CUP_N) {
            val f = Fly(300 + i, ps[i % ps.size], 1f, 2f, false); f.st = Fly.St.FLY; f.fade = 0f; f.showSlot = i
            f.wingIdx = i % 10; f.scale = 0.85f; flies.add(f)
        }
        cupY0 = -0.75f
        Diary.note("CUP finale started · $CUP_N beerflies with all ten wings")
    }
    private fun trophyStep(dt: Float) {
        showT += dt
        val u = showT; val tau = (2 * PI).toFloat()
        val cup = flies.firstOrNull { it.gold } ?: return
        // the Cup: rises from low in front of the player to eye height (3.5-6 s), turning slowly
        val lift = ease(((u - 3.5f) / 2.5f).coerceIn(0f, 1f))
        val cy = cupY0 + 0.65f * lift + 0.03f * sin(u * 2f)
        at(0f, cy, 0f, cup.pos)
        cup.t += dt; cup.yaw += dt * 30f; cup.pitch = 0f; cup.roll = 3f * sin(u * 1.1f)
        cup.fade = (u / 1.0f).coerceAtMost(1f) * (if (u > TROPHY_S - 0.8f) ((TROPHY_S - u) / 0.8f).coerceAtLeast(0f) else 1f)
        cup.vel.fill(0f); body(cup, dt)
        val cupH = 0.55f * SIZE * cup.scale; val rim = Mesh.RIM_R * SIZE * cup.scale
        val top = floatArrayOf(cup.pos[0], cup.pos[1] + cupH, cup.pos[2])
        val tgt = FloatArray(3)
        val beat = Music.BEAT.toFloat()
        for (f in flies) {
            if (f.gold) continue
            f.t += dt
            val i = f.showSlot; val a0 = i * tau / CUP_N
            val pourer = i < 4
            var pitch = 0f; var face = top
            when {
                u < 3.5f -> { // spiral in from high above
                    val e = ease(((u - i * 0.05f) / 3.2f).coerceIn(0f, 1f))
                    val a = a0 + u * 1.6f; val r = 0.6f + 2.0f * (1f - e)
                    at(r * cos(a), cy + 0.25f + (i % 2) * 0.25f + 1.6f * (1f - e), r * sin(a), tgt)
                }
                u < 7f || (!pourer && u < 10f) -> { // the lift: two rings carrying it up, wings going hard
                    val a = a0 + u * 1.2f; val r = if (i % 2 == 0) 0.62f else 0.78f
                    at(r * cos(a), cy + (if (i % 2 == 0) 0.2f else 0.45f), r * sin(a), tgt)
                }
                pourer && u < 10f -> { // the pour: four over the rim, tipped right over
                    val a = i * tau / 4 + u * 0.4f
                    tgt[0] = top[0] + showR[0] * 0.24f * cos(a) + showF[0] * 0.24f * sin(a); tgt[1] = top[1] + 0.22f; tgt[2] = top[2] + showR[2] * 0.24f * cos(a) + showF[2] * 0.24f * sin(a)
                    pitch = -75f * ease(((u - 7f) / 0.6f).coerceIn(0f, 1f))
                    if (Random.nextFloat() < 0.6f && parts.size < 700) { // the beer pouring in
                        val v = floatArrayOf((top[0] - f.pos[0]) * 2f, -0.4f, (top[2] - f.pos[2]) * 2f)
                        parts.add(Pt(f.pos.copyOf(), v, 0f, 0.35f, floatArrayOf(1f, 0.7f, 0.12f, 0.95f), 0.010f, true))
                    }
                }
                else -> { // the toast: everyone round the Cup, tipping to it on the beat
                    val a = a0 + u * 0.5f; val r = 0.7f + 0.1f * (i % 3)
                    at(r * cos(a), cy + 0.25f + 0.35f * ((i % 4) / 3f), r * sin(a), tgt)
                    pitch = -35f * maxOf(0f, sin(u * PI.toFloat() / beat))
                }
            }
            val kin = ((u - i * 0.05f) / 0.8f).coerceIn(0f, 1f)
            val kout = ((u - (TROPHY_S - 1.4f)) / 1.4f).coerceIn(0f, 1f)
            f.pos[0] = tgt[0]; f.pos[1] = tgt[1] + 2.2f * kout * kout; f.pos[2] = tgt[2]
            f.yaw = facing(f.pos, face); f.pitch = pitch; f.roll = 8f * sin(u * 4f + i)
            f.fade = kin * (1f - kout)
            f.vel.fill(0f); body(f, dt)
        }
        // the foam overflows (9 s), the name comes up, and sparkles on every toast
        if (u > 9f && clinks == 0) {
            clinks = 1
            repeat(24) { k -> val a = k * tau / 24; foamBurst(floatArrayOf(top[0] + showR[0] * rim * cos(a) + showF[0] * rim * sin(a), top[1], top[2] + showR[2] * rim * cos(a) + showF[2] * rim * sin(a)), 4) }
            snd.clink()
        }
        if (u > 10f) { val k = ((u - 10f) / (beat * 2f)).toInt() + 2; if (k > clinks && u < TROPHY_S - 1.4f) { clinks = k; sparkle(top, 14); if (k % 2 == 0) snd.clink() } }
        if (!lineSaid && u > 9.3f) { lineSaid = true; ui.showLine(); flies.filter { it.showSlot % 5 == 0 && !it.gold }.forEach { babble(it, Sound.Mood.HAPPY, force = true) } }
        if (u > TROPHY_S) { mode = Mode.IDLE; flies.clear(); Diary.note("CUP ended"); ui.showDone() }
    }

    private fun slot(i: Int, out: FloatArray) {
        val x = -1.35f + i * 0.3f; val bow = 0.25f * (x / 1.35f) * (x / 1.35f)
        out[0] = showC[0] + showR[0] * x - showF[0] * bow; out[1] = showC[1]; out[2] = showC[2] + showR[2] * x - showF[2] * bow
    }
    private fun showStep(dt: Float) {
        if (stunt) { stuntStep(dt); return }
        if (trophy) { trophyStep(dt); return }
        showT += dt
        val beat = Music.BEAT.toFloat()
        for (f in flies) {
            f.t += dt
            f.prev[0] = f.vel[0]; f.prev[1] = f.vel[1]; f.prev[2] = f.vel[2]
            val i = f.showSlot
            val home = FloatArray(3); slot(i, home)
            val inStart = i * 0.18f
            when {
                showT < 2.7f -> {   // they fly in from above, one after another
                    val k = ((showT - inStart) / 1.6f).coerceIn(0f, 1f); val e = ease(k)
                    for (j in 0..2) f.pos[j] = f.catchAt[j] + (home[j] - f.catchAt[j]) * e
                    f.fade = (k * 3f).coerceAtMost(1f); f.pitch = 0f; f.roll = 15f * sin(showT * 5f + i)
                }
                showT < 10f -> {    // the bows, one by one, bobbing on the beat
                    home.copyInto(f.pos); f.pos[1] += 0.03f * sin((showT / beat) * PI.toFloat())
                    val bt = showT - (2.7f + i * 0.7f)
                    f.pitch = if (bt in 0f..0.6f) -38f * sin(bt / 0.6f * PI.toFloat()) else 0f
                    f.saluteWing = if (bt in 0f..0.6f) 1f else 0f
                    f.roll = 5f * sin(showT * 3f + i); f.fade = 1f
                }
                showT < 12.7f -> {  // all wave goodbye together, swaying to the music
                    home.copyInto(f.pos); f.pos[1] += 0.04f * sin((showT / beat) * PI.toFloat())
                    f.roll = 16f * sin((showT / beat) * PI.toFloat()); f.pitch = 0f; f.saluteWing = 0.6f + 0.4f * sin(showT * 14f + i); f.fade = 1f
                    if (!lineSaid) { lineSaid = true; ui.showLine(); flies.filter { it.showSlot % 3 == 0 }.forEach { babble(it, Sound.Mood.BYE, force = true) } }
                }
                else -> {           // and fly up and away
                    val k = ((showT - 12.7f - i * 0.08f) / 1.4f).coerceIn(0f, 1f)
                    home.copyInto(f.pos); f.pos[1] += 1.8f * k * k; for (j in intArrayOf(0, 2)) f.pos[j] += showF[j] * 1.2f * k
                    f.fade = 1f - k; f.saluteWing = 0f; f.pitch = 20f * k
                }
            }
            f.yaw = facing(f.pos, eyeL)
            f.vel[0] = 0f; f.vel[1] = 0f; f.vel[2] = 0f
            body(f, dt)
        }
        if (showT > Music.LENGTH_S.toFloat() + 0.3f) { mode = Mode.IDLE; flies.clear(); Diary.note("SHOW ended"); ui.showDone() }
    }

    private fun roundReport() {
        val got = flies.count { it.caught || it.st == Fly.St.SALUTE || it.st == Fly.St.DIVE }
        Diary.note("play area: beerflies spent %.1f s outside it in total (0 = they stayed in the room)".format(flies.sumOf { it.outS.toDouble() }))
        Diary.note("ROUND over at %.1f s · caught %d of %d · misses %d · dodges %d".format(roundT, got, flies.size, misses, dodges))
        for (p in Pers.values()) {
            val fl = flies.filter { it.pers == p }
            Diary.note("  ${p.en}: ${fl.count { it.caught || it.st == Fly.St.SALUTE || it.st == Fly.St.DIVE }} caught of ${fl.size} · aimed %.1f s · misses %d".format(fl.sumOf { it.aimSecs.toDouble() }, fl.sumOf { it.misses }))
        }
        Diary.battery("round end")
    }

    // ------------------------------------------------------------------ sounds that come from where they are
    private fun pan(f: Fly): Pair<Float, Float> {
        val wp = world(f); val v = FloatArray(4); Matrix.multiplyMV(v, 0, viewM, 0, floatArrayOf(wp[0], wp[1], wp[2], 1f), 0)
        val d = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).coerceAtLeast(0.2f)
        return (v[0] / d).coerceIn(-1f, 1f) to (1.2f / d).coerceIn(0.15f, 1f)
    }
    private fun popSound(f: Fly, up: Boolean) { val p = pan(f); snd.pop(up, p.first, p.second * 0.7f) }
    private fun babble(f: Fly, m: Sound.Mood, force: Boolean = false) {
        val now = SystemClock.uptimeMillis() / 1000f
        if (!force && now - lastBabble < 2.5f) return
        lastBabble = now; val p = pan(f); snd.babble(m, p.first, p.second)
    }
    private fun buzzStep() {
        val on = (mode == Mode.ROUND || mode == Mode.OVER || mode == Mode.SHOW) && anchor != null
        snd.buzzOn = on
        if (!on) return
        val near = flies.filter { it.fade > 0.05f && it.st != Fly.St.GONE }.sortedBy { dist(it.pos, eyeL) }.take(4)
        for (i in 0 until 4) {
            val b = snd.buzz[i]; val f = near.getOrNull(i)
            if (f == null) { b.gain = 0f; continue }
            val p = pan(f)
            b.freq = 120f + f.beat * 7f + (if (f.pers == Pers.SHY) 25f else 0f); b.pan = p.first
            b.gain = (p.second * p.second * 0.35f * f.fade).coerceAtMost(0.35f) * (if (mode == Mode.SHOW) 0.35f else 1f)
        }
    }

    // ------------------------------------------------------------------ little things in the air: drops, foam, sparkles
    private class Pt(val p: FloatArray, val v: FloatArray, var life: Float, val max: Float, val c: FloatArray, val s: Float, val grav: Boolean)
    private val parts = ArrayList<Pt>()
    private fun splash(f: Fly, n: Int) {
        val m = FloatArray(16); model(f, m, local = true)
        repeat(n) {
            val a = Random.nextFloat() * 2f * PI.toFloat()
            // from the rim, on the side the beer is sloshing toward
            val dir = atan2(-f.tiltZ, -f.tiltX); val aa = if (abs(f.tiltX) + abs(f.tiltZ) > 0.08f) dir + (Random.nextFloat() - 0.5f) * 1.6f else a
            val rim = floatArrayOf(Mesh.RIM_R * cos(aa), 0.55f, Mesh.RIM_R * sin(aa), 1f); val wp = FloatArray(4); Matrix.multiplyMV(wp, 0, m, 0, rim, 0)
            val out = floatArrayOf(wp[0] - f.pos[0], 0f, wp[2] - f.pos[2]); val ol = hyp(out[0], out[2]).coerceAtLeast(1e-3f)
            val foamy = Random.nextFloat() < 0.4f
            val v = floatArrayOf(f.vel[0] * 0.6f + out[0] / ol * (0.3f + 0.4f * Random.nextFloat()), 0.5f + 0.7f * Random.nextFloat(), f.vel[2] * 0.6f + out[2] / ol * (0.3f + 0.4f * Random.nextFloat()))
            val c = if (foamy) floatArrayOf(1f, 0.97f, 0.9f, 0.95f) else floatArrayOf(1f, 0.72f, 0.15f, 0.9f)
            if (parts.size < 600) parts.add(Pt(floatArrayOf(wp[0], wp[1], wp[2]), v, 0f, 0.5f + 0.4f * Random.nextFloat(), c, if (foamy) 0.012f else 0.008f, true))
        }
    }
    private fun sparkle(p: FloatArray, n: Int) {
        repeat(n) {
            val v = floatArrayOf(Random.nextFloat() - 0.5f, Random.nextFloat() - 0.3f, Random.nextFloat() - 0.5f)
            if (parts.size < 600) parts.add(Pt(p.copyOf(), v, 0f, 0.4f + 0.3f * Random.nextFloat(), floatArrayOf(1f, 0.9f, 0.55f, 1f), 0.01f, false))
        }
    }

    private var ptsBuf: FloatBuffer = ByteBuffer.allocateDirect(800 * 8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private fun drawPoints(dt: Float) {
        val it = parts.iterator()
        while (it.hasNext()) {
            val p = it.next(); p.life += dt
            if (p.life >= p.max) { it.remove(); continue }
            if (p.grav) p.v[1] -= 9.8f * dt
            for (i in 0..2) p.p[i] += p.v[i] * dt
            if (p.grav && p.p[1] < floorY) { it.remove() }
        }
        val list = parts.map { p -> floatArrayOf(p.p[0], p.p[1], p.p[2], p.c[0], p.c[1], p.c[2], p.c[3] * (1f - p.life / p.max), p.s) }
        drawPointList(list)
    }
    private fun drawScan() {
        // the play area's edge as golden dots on the floor, and where you walked as faint ones
        val y = if (floorY.isNaN()) eyeL[1] - 1.35f else floorY
        val list = ArrayList<FloatArray>()
        for (i in hull.indices) {
            val a0 = hull[i]; val a1 = hull[(i + 1) % hull.size]; val n = (hyp(a1[0] - a0[0], a1[1] - a0[1]) / 0.15f).toInt().coerceAtLeast(1)
            for (k in 0 until n) { val t = k.toFloat() / n; list.add(floatArrayOf(a0[0] + (a1[0] - a0[0]) * t, y, a0[1] + (a1[1] - a0[1]) * t, 1f, 0.75f, 0.2f, 0.95f, 0.035f)) }
        }
        for (p in path) list.add(floatArrayOf(p[0], y, p[1], 1f, 1f, 1f, 0.35f, 0.02f))
        drawPointList(list.take(790))
    }
    private fun drawPointList(list: List<FloatArray>) {
        if (list.isEmpty()) return
        ptsBuf.clear(); for (q in list.take(800)) ptsBuf.put(q); ptsBuf.flip()
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(ptsProg)
        GLES20.glUniformMatrix4fv(u(ptsProg, "uVP"), 1, false, vpA, 0)
        GLES20.glUniform1f(u(ptsProg, "uPx"), proj[5] * h / 2f)
        val ap = GLES20.glGetAttribLocation(ptsProg, "p"); val ac = GLES20.glGetAttribLocation(ptsProg, "c"); val asz = GLES20.glGetAttribLocation(ptsProg, "s")
        ptsBuf.position(0); GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, 32, ptsBuf); GLES20.glEnableVertexAttribArray(ap)
        ptsBuf.position(3); GLES20.glVertexAttribPointer(ac, 4, GLES20.GL_FLOAT, false, 32, ptsBuf); GLES20.glEnableVertexAttribArray(ac)
        ptsBuf.position(7); GLES20.glVertexAttribPointer(asz, 1, GLES20.GL_FLOAT, false, 32, ptsBuf); GLES20.glEnableVertexAttribArray(asz)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, min(list.size, 800))
        GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(ac); GLES20.glDisableVertexAttribArray(asz)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    // ------------------------------------------------------------------ drawing the beerflies
    private val mTmp = FloatArray(16)
    /** the mug's matrix: where it is, facing, pitch, roll, size (local = in the room's own frame, else in the world) */
    private fun model(f: Fly, out: FloatArray, local: Boolean = false) {
        Matrix.setIdentityM(mTmp, 0)
        Matrix.translateM(mTmp, 0, f.pos[0] + f.off[0], f.pos[1] + f.off[1], f.pos[2] + f.off[2])
        Matrix.rotateM(mTmp, 0, f.yaw, 0f, 1f, 0f)
        val loopPitch = if (f.loopT >= 0f) -f.loopT / 1.6f * 360f else 0f
        Matrix.rotateM(mTmp, 0, f.pitch + loopPitch, 1f, 0f, 0f)
        Matrix.rotateM(mTmp, 0, f.roll, 0f, 0f, 1f)
        val s = SIZE * f.scale; Matrix.scaleM(mTmp, 0, s, s, s)
        if (local) mTmp.copyInto(out) else Matrix.multiplyMM(out, 0, anchorM, 0, mTmp, 0)
    }
    private fun world(f: Fly): FloatArray {
        val r = FloatArray(4); Matrix.multiplyMV(r, 0, anchorM, 0, floatArrayOf(f.pos[0] + f.off[0], f.pos[1] + f.off[1], f.pos[2] + f.off[2], 1f), 0); return r
    }
    private fun toScreen(local: FloatArray): FloatArray? {
        val c = FloatArray(4); Matrix.multiplyMV(c, 0, vpA, 0, floatArrayOf(local[0], local[1], local[2], 1f), 0)
        if (c[3] <= 0.01f) return null
        return floatArrayOf((c[0] / c[3] + 1f) / 2f * w, (1f - c[1] / c[3]) / 2f * h)
    }

    private val mM = FloatArray(16); private val wM = FloatArray(16)
    private fun drawFlies(eye: Pose, haveDepth: Boolean) {
        val live = flies.filter { it.fade > 0.02f && it.st != Fly.St.GONE && it.st != Fly.St.HIDDEN }.sortedByDescending { dist(it.pos, eyeL) }
        if (live.isEmpty()) return
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT); GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        val time = SystemClock.uptimeMillis() % 600_000 / 1000f
        for (prog in intArrayOf(beerProg, foamProg, glassProg, wingProg, shadowProg)) common(prog, eye, haveDepth, time)
        drawShadows(live)
        for (f in live) {
            model(f, mM)
            val glow = if (f.gold) 0.8f + 0.2f * sin(showT * 3f) else if (trophy && mode == Mode.SHOW) 0f else if (f.id == aimId && mode == Mode.ROUND) aimFill else 0f
            // 1 · beer and foam (solid)
            GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_CULL_FACE)
            part(beerProg, beer, mM, f, glow, slosh = true)
            GLES20.glUseProgram(foamProg); GLES20.glUniform1f(u(foamProg, "uTwirl"), f.twirl)
            part(foamProg, foam, mM, f, glow, slosh = true)
            // 2 · the wings (see-through), flapping from hinges at the mug's upper sides
            GLES20.glDepthMask(false)
            val w0 = if (f.wingIdx >= 0) Mesh.WINGS[f.wingIdx] else wt
            val wPart = wings[if (f.wingIdx >= 0) f.wingIdx else (roundNo - 1).coerceIn(0, 9)]
            GLES20.glUseProgram(wingProg); GLES20.glUniform3f(u(wingProg, "uVein"), w0.vein[0], w0.vein[1], w0.vein[2])
            GLES20.glUniform3f(u(wingProg, "uFilm"), w0.film[0], w0.film[1], w0.film[2])
            GLES20.glUniform1f(u(wingProg, "uBlur"), ((f.beat - 9f) / 10f).coerceIn(0f, 1f))
            for (side in if (f.noWings) intArrayOf() else intArrayOf(1, -1)) {
                val sal = if (side == 1) f.saluteWing else 0f
                val flap = 12f + f.wingAmp * sin(f.wingPh)
                val ang = flap * (1f - sal) + 78f * sal
                Matrix.setIdentityM(mTmp, 0)
                Matrix.scaleM(mTmp, 0, side.toFloat(), 1f, 1f)
                Matrix.translateM(mTmp, 0, 0.36f, 0.2f, 0.02f)
                Matrix.rotateM(mTmp, 0, ang, 0f, 0f, 1f)
                Matrix.rotateM(mTmp, 0, -8f * cos(f.wingPh), 0f, 1f, 0f)   // a little figure-eight in the stroke
                Matrix.scaleM(mTmp, 0, w0.size, w0.size, w0.size)
                Matrix.multiplyMM(wM, 0, mM, 0, mTmp, 0)
                GLES20.glUniform1f(u(wingProg, "uBend"), -0.12f * cos(f.wingPh - 0.6f) * (1f - sal))
                part(wingProg, wPart, wM, f, glow, slosh = false)
            }
            GLES20.glUniform1f(u(wingProg, "uBend"), 0f)
            // 3 · the glass: its far side first, then its near side
            GLES20.glEnable(GLES20.GL_CULL_FACE); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(glassProg); GLES20.glUniform1f(u(glassProg, "uCold"), 0.7f + 0.3f * ((f.id * 0.618f) % 1f))
            GLES20.glUniform1f(u(glassProg, "uPx"), proj[5] * h / 2f * SIZE * f.scale)
            GLES20.glCullFace(GLES20.GL_FRONT); part(glassProg, glass, mM, f, glow, slosh = false)
            GLES20.glCullFace(GLES20.GL_BACK); part(glassProg, glass, mM, f, glow, slosh = false)
            GLES20.glDisable(GLES20.GL_CULL_FACE); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** each beerfly's soft shadow on the floor, where the room's main light throws it; fainter and wider the higher it is */
    private val sM = FloatArray(16); private val sT = FloatArray(16)
    private fun drawShadows(live: List<Fly>) {
        if (floorY.isNaN()) return
        // the main light's direction in the room's own frame (the anchor's turn undone)
        val r = anchorM; val ld = floatArrayOf(r[0] * sunDir[0] + r[1] * sunDir[1] + r[2] * sunDir[2], r[4] * sunDir[0] + r[5] * sunDir[1] + r[6] * sunDir[2], r[8] * sunDir[0] + r[9] * sunDir[1] + r[10] * sunDir[2])
        val up = ld[1].coerceAtLeast(0.35f)
        val sunShare = ((sunCol[0] + sunCol[1] + sunCol[2]) / (sunCol[0] + sunCol[1] + sunCol[2] + 3f * (sh[0] + sh[1] + sh[2]) / 3f + 0.01f)).coerceIn(0.2f, 0.9f)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glUseProgram(shadowProg)
        for (f in live) {
            val px = f.pos[0] + f.off[0]; val py = f.pos[1] + f.off[1]; val pz = f.pos[2] + f.off[2]
            val hgt = (py - floorY).coerceAtLeast(0.05f); val t = hgt / up
            val size = SIZE * f.scale * (0.55f + 0.35f * hgt)
            Matrix.setIdentityM(sT, 0); Matrix.translateM(sT, 0, px - ld[0] * t * (if (ld[1] > 0.35f) 1f else 0f), floorY + 0.004f, pz - ld[2] * t * (if (ld[1] > 0.35f) 1f else 0f))
            Matrix.scaleM(sT, 0, size, 1f, size)
            Matrix.multiplyMM(sM, 0, anchorM, 0, sT, 0)
            GLES20.glUniform1f(u(shadowProg, "uShadow"), (0.55f * sunShare * exp(-hgt * 0.8f)).coerceIn(0.05f, 0.45f))
            part(shadowProg, shadowQuad, sM, f, 0f, slosh = false)
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(true)
    }

    private fun common(prog: Int, eye: Pose, haveDepth: Boolean, time: Float) {
        GLES20.glUseProgram(prog)
        GLES20.glUniformMatrix4fv(u(prog, "uVP"), 1, false, vp, 0)
        GLES20.glUniformMatrix4fv(u(prog, "uView"), 1, false, viewM, 0)
        GLES20.glUniform3f(u(prog, "uEyePos"), eye.tx(), eye.ty(), eye.tz())
        GLES20.glUniform2f(u(prog, "uC0"), camUv[0], camUv[1]); GLES20.glUniform2f(u(prog, "uC1"), camUv[2], camUv[3])
        GLES20.glUniform2f(u(prog, "uC2"), camUv[4], camUv[5]); GLES20.glUniform2f(u(prog, "uC3"), camUv[6], camUv[7])
        GLES20.glUniform3f(u(prog, "uLight"), light[0], light[1], light[2])
        GLES20.glUniform1f(u(prog, "uDepthOn"), if (haveDepth && mode != Mode.SHOW) 1f else 0f)
        GLES20.glUniform1f(u(prog, "uTime"), time)
        val sl = sqrt(sunDir[0] * sunDir[0] + sunDir[1] * sunDir[1] + sunDir[2] * sunDir[2]).coerceAtLeast(1e-4f)
        GLES20.glUniform3f(u(prog, "uSunDir"), sunDir[0] / sl, sunDir[1] / sl, sunDir[2] / sl)
        GLES20.glUniform3f(u(prog, "uSunCol"), sunCol[0], sunCol[1], sunCol[2])
        GLES20.glUniform3fv(u(prog, "uSH"), 9, sh, 0)
        GLES20.glUniform1f(u(prog, "uEnvOn"), if (envOn) 1f else 0f); GLES20.glUniform1f(u(prog, "uEnvGain"), envGain)
        // the camera's turn (world -> camera directions), column by column as GL wants it
        GLES20.glUniformMatrix3fv(u(prog, "uViewR"), 1, false, floatArrayOf(viewM[0], viewM[1], viewM[2], viewM[4], viewM[5], viewM[6], viewM[8], viewM[9], viewM[10]), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4); GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, envTex); GLES20.glUniform1i(u(prog, "uEnv"), 4)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex); GLES20.glUniform1i(u(prog, "uCam"), 2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTex); GLES20.glUniform1i(u(prog, "uDepth"), 3)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    private fun part(prog: Int, pt: Part, m: FloatArray, f: Fly, glow: Float, slosh: Boolean) {
        GLES20.glUseProgram(prog)
        GLES20.glUniformMatrix4fv(u(prog, "uModel"), 1, false, m, 0)
        GLES20.glUniform2f(u(prog, "uTilt"), f.tiltX, f.tiltZ)
        GLES20.glUniform1f(u(prog, "uSlosh"), if (slosh) 1f else 0f)
        GLES20.glUniform1f(u(prog, "uWaveT"), f.t + f.id)
        GLES20.glUniform1f(u(prog, "uFade"), f.fade)
        GLES20.glUniform1f(u(prog, "uGlow"), glow)
        GLES20.glUniform1f(u(prog, "uSeed"), (f.id % 97).toFloat())
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, pt.vbo)
        val ap = GLES20.glGetAttribLocation(prog, "p"); val an = GLES20.glGetAttribLocation(prog, "n"); val ae = GLES20.glGetAttribLocation(prog, "e")
        GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, Mesh.STRIDE * 4, 0); GLES20.glEnableVertexAttribArray(ap)
        if (an >= 0) { GLES20.glVertexAttribPointer(an, 3, GLES20.GL_FLOAT, false, Mesh.STRIDE * 4, 12); GLES20.glEnableVertexAttribArray(an) }
        if (ae >= 0) { GLES20.glVertexAttribPointer(ae, 1, GLES20.GL_FLOAT, false, Mesh.STRIDE * 4, 24); GLES20.glEnableVertexAttribArray(ae) }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, pt.verts)
        GLES20.glDisableVertexAttribArray(ap); if (an >= 0) GLES20.glDisableVertexAttribArray(an); if (ae >= 0) GLES20.glDisableVertexAttribArray(ae)
    }

    private fun u(prog: Int, n: String) = loc.getOrPut(prog) { HashMap() }.getOrPut(n) { GLES20.glGetUniformLocation(prog, n) }

    private fun drawCamera() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glUseProgram(camProg)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glUniform1i(u(camProg, "s"), 0)
        val ap = GLES20.glGetAttribLocation(camProg, "p"); val at = GLES20.glGetAttribLocation(camProg, "t")
        quad.position(0); camUvBuf.position(0)
        GLES20.glVertexAttribPointer(ap, 2, GLES20.GL_FLOAT, false, 0, quad); GLES20.glEnableVertexAttribArray(ap)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, camUvBuf); GLES20.glEnableVertexAttribArray(at)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(at)
        GLES20.glDepthMask(true)
    }

    // ------------------------------------------------------------------ geometry helpers
    // ------------------------------------------------------------------ fireworks
    /** where a rocket goes up from: a walked spot (in front of the player when inView), 0.4 m or more away from the player */
    private fun fwSpot(inView: Boolean): FloatArray {
        val hs = hyp(fwdL[0], fwdL[2]).coerceAtLeast(0.05f); val fx = fwdL[0] / hs; val fz = fwdL[2] / hs
        val pts = if (walkedZone.isNotEmpty()) walkedZone else listOf(centre())
        repeat(30) {
            val wp = pts.random()
            val x = wp[0] + (Random.nextFloat() * 2f - 1f) * REACH_M * 0.8f; val z = wp[1] + (Random.nextFloat() * 2f - 1f) * REACH_M * 0.8f
            val dx = x - eyeL[0]; val dz = z - eyeL[2]; val d = hyp(dx, dz)
            if (d < 0.6f) return@repeat
            if (!inView || (dx * fx + dz * fz) / d > 0.55f) return floatArrayOf(x, z)
        }
        // nothing walked in front: put it 1.5-3 m ahead anyway
        val d = 1.5f + Random.nextFloat() * 1.5f; val side = (Random.nextFloat() - 0.5f) * 1.6f
        return floatArrayOf(eyeL[0] + fx * d - fz * side, eyeL[2] + fz * d + fx * side)
    }
    /** left/right and loudness of a sound at a point of the room (anchor space) */
    private fun panAt(x: Float, y: Float, z: Float): Pair<Float, Float> {
        val w = FloatArray(4); Matrix.multiplyMV(w, 0, anchorM, 0, floatArrayOf(x, y, z, 1f), 0)
        val v = FloatArray(4); Matrix.multiplyMV(v, 0, viewM, 0, w, 0)
        val d = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).coerceAtLeast(0.3f)
        return (v[0] / d).coerceIn(-1f, 1f) to (1.6f / d).coerceIn(0.25f, 1f)
    }
    private fun drawFireworks() {
        val count = fw.fill(); if (count == 0) return
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)   // light adds up: a glow
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(ptsProg)
        GLES20.glUniformMatrix4fv(u(ptsProg, "uVP"), 1, false, vpA, 0)
        GLES20.glUniform1f(u(ptsProg, "uPx"), proj[5] * h / 2f)
        val b = fw.buf
        val ap = GLES20.glGetAttribLocation(ptsProg, "p"); val ac = GLES20.glGetAttribLocation(ptsProg, "c"); val asz = GLES20.glGetAttribLocation(ptsProg, "s")
        b.position(0); GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, 32, b); GLES20.glEnableVertexAttribArray(ap)
        b.position(3); GLES20.glVertexAttribPointer(ac, 4, GLES20.GL_FLOAT, false, 32, b); GLES20.glEnableVertexAttribArray(ac)
        b.position(7); GLES20.glVertexAttribPointer(asz, 1, GLES20.GL_FLOAT, false, 32, b); GLES20.glEnableVertexAttribArray(asz)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)
        GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(ac); GLES20.glDisableVertexAttribArray(asz)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun randomPoint(out: FloatArray) {
        val xs = zone.map { it[0] }; val zs = zone.map { it[1] }
        if (xs.isEmpty()) { out[0] = eyeL[0]; out[1] = eyeL[1]; out[2] = eyeL[2]; return }
        repeat(40) {
            val wp = walkedZone.randomOrNull()
            val x = if (wp != null) wp[0] + (Random.nextFloat() * 2f - 1f) * REACH_M else xs.min() + Random.nextFloat() * (xs.max() - xs.min())
            val z = if (wp != null) wp[1] + (Random.nextFloat() * 2f - 1f) * REACH_M else zs.min() + Random.nextFloat() * (zs.max() - zs.min())
            if (inside(x, z)) { out[0] = x; out[2] = z; out[1] = bandLo + Random.nextFloat() * (bandHi - bandLo); return }
        }
        val c = centre(); out[0] = c[0]; out[2] = c[1]; out[1] = (bandLo + bandHi) / 2f
    }
    private fun near(pts: List<FloatArray>, x: Float, z: Float, r: Float) = pts.any { hyp(it[0] - x, it[1] - z) <= r }
    private fun nearPath(x: Float, z: Float, r: Float) = path.isEmpty() || near(path, x, z, r)
    /** the nearest place the player walked (to steer a stray one back) */
    private fun nearestWalked(x: Float, z: Float): FloatArray? = walkedZone.minByOrNull { hyp(it[0] - x, it[1] - z) }
    private fun centre() = floatArrayOf(zone.map { it[0] }.average().toFloat(), zone.map { it[1] }.average().toFloat())
    private fun inside(x: Float, z: Float): Boolean {
        if (walkedZone.isNotEmpty() && !near(walkedZone, x, z, REACH_M)) return false
        if (zone.size < 3) return true
        for (i in zone.indices) {
            val a0 = zone[i]; val a1 = zone[(i + 1) % zone.size]
            if ((a1[0] - a0[0]) * (z - a0[1]) - (a1[1] - a0[1]) * (x - a0[0]) < 0f) return false
        }
        return true
    }
    /** the outline around all the points (counter-clockwise) */
    private fun convexHull(pts: List<FloatArray>): List<FloatArray> {
        if (pts.size < 3) return pts.toList()
        val s = pts.sortedWith(compareBy<FloatArray>({ it[0] }, { it[1] }))
        fun cr(o: FloatArray, a: FloatArray, b: FloatArray) = (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
        val lo = ArrayList<FloatArray>(); for (p in s) { while (lo.size >= 2 && cr(lo[lo.size - 2], lo[lo.size - 1], p) <= 0) lo.removeAt(lo.size - 1); lo.add(p) }
        val up = ArrayList<FloatArray>(); for (p in s.reversed()) { while (up.size >= 2 && cr(up[up.size - 2], up[up.size - 1], p) <= 0) up.removeAt(up.size - 1); up.add(p) }
        lo.removeAt(lo.size - 1); up.removeAt(up.size - 1)
        return lo + up
    }
    private fun area(poly: List<FloatArray>): Float {
        if (poly.size < 3) return 0f
        var s = 0f; for (i in poly.indices) { val a0 = poly[i]; val a1 = poly[(i + 1) % poly.size]; s += a0[0] * a1[1] - a1[0] * a0[1] }
        return abs(s) / 2f
    }
    private fun facing(from: FloatArray, to: FloatArray) = Math.toDegrees(atan2(-(to[0] - from[0]).toDouble(), -(to[2] - from[2]).toDouble())).toFloat()
    private fun turnTo(cur: Float, want: Float, k: Float): Float {
        var d = want - cur; while (d > 180f) d -= 360f; while (d < -180f) d += 360f
        return cur + d * min(1f, k)
    }
    private fun ease(k: Float) = k * k * (3f - 2f * k)
    private fun hyp(x: Float, z: Float) = sqrt(x * x + z * z)
    private fun dist(a: FloatArray, b: FloatArray) = sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]))
    private fun asset(name: String) = a.assets.open(name).bufferedReader().use { it.readText() }
    private fun buf(f: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(f.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(f); position(0) }
    private fun program(vs: String, fs: String, name: String): Int {
        fun sh(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
            val okv = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, okv, 0)
            if (okv[0] == 0) { val log = GLES20.glGetShaderInfoLog(s); Diary.note("shader error ($name): $log"); shaderError = "$name: $log" }
            return s
        }
        return GLES20.glCreateProgram().also { GLES20.glAttachShader(it, sh(GLES20.GL_VERTEX_SHADER, vs)); GLES20.glAttachShader(it, sh(GLES20.GL_FRAGMENT_SHADER, fs)); GLES20.glLinkProgram(it) }
    }
}

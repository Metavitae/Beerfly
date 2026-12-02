package com.metavitae.beerfly

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * What is drawn over the camera picture:
 * - the AIM: a thin circle at the centre; a golden ring fills around it while a beerfly stays inside
 * - the WARNING glow: the screen's edges pulse amber before a round
 * - the CATCH: a burst of foam over the screen, and the catcher's name flashing where the beerfly was
 */
class Hud(c: Context) : View(c) {
    var gl: FlyGL? = null
    var showAim = false
    /** the square to fill with the marker picture (75% of the width: what the photo takes) */
    var showFrame = false
    /** 0 = off; > 0 = the warning glow is on (pulsing) */
    var glow = 0f
    var warnText = ""

    private val dp = resources.displayMetrics.density
    private val gold = 0xFFF2A81D.toInt(); private val cream = 0xFFFFF6E3.toInt()
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * dp; color = Color.WHITE }
    private val far = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * dp; color = 0xAAFFFFFF.toInt(); pathEffect = DashPathEffect(floatArrayOf(8f * dp, 6f * dp), 0f) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 7f * dp; color = gold; strokeCap = Paint.Cap.ROUND }
    private val ringBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 7f * dp; color = 0x33000000 }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt() }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f * dp; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; setShadowLayer(6f, 0f, 1f, Color.BLACK) }
    private val edge = Paint()
    private val foamP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); setShadowLayer(10f, 0f, 2f, 0xFF3A2208.toInt()) }
    private val warn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f * dp; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; setShadowLayer(8f, 0f, 2f, 0xFF5A3000.toInt()) }

    private class Blob(var x: Float, var y: Float, val vx: Float, val vy: Float, val r: Float, val born: Long)
    private val blobs = ArrayList<Blob>()
    private var flashAt = 0L
    private class Flash(val text: String, val x: Float, val y: Float, val born: Long)
    private val flashes = ArrayList<Flash>()

    /** the foam bursts over the screen from the middle, and the name flashes at (x, y) */
    fun caught(who: String, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis(); flashAt = now
        val cx = width / 2f; val cy = height / 2f
        repeat(34) {
            val a = Random.nextFloat() * 2f * PI.toFloat(); val sp = (0.5f + Random.nextFloat()) * width * 0.9f
            blobs.add(Blob(cx, cy, cos(a) * sp, sin(a) * sp, (14f + 34f * Random.nextFloat()) * dp, now))
        }
        flashes.add(Flash(who, x.coerceIn(80f * dp, width - 80f * dp), y.coerceIn(120f * dp, height - 160f * dp), now))
        invalidate()
    }

    override fun onDraw(cv: Canvas) {
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat(); val h = height.toFloat()
        var busy = false
        // the warning glow
        if (glow > 0f) {
            busy = true
            val pulse = (0.55f + 0.45f * sin(now / 1000f * 2f * PI.toFloat() * 1.2f)) * glow
            val a = (pulse * 200).toInt().coerceIn(0, 255); val g = 90f * dp
            val col = Color.argb(a, 0xFF, 0xA8, 0x1D); val clear = Color.argb(0, 0xFF, 0xA8, 0x1D)
            edge.shader = LinearGradient(0f, 0f, 0f, g, col, clear, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, g, edge)
            edge.shader = LinearGradient(0f, h, 0f, h - g, col, clear, Shader.TileMode.CLAMP); cv.drawRect(0f, h - g, w, h, edge)
            edge.shader = LinearGradient(0f, 0f, g, 0f, col, clear, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, g, h, edge)
            edge.shader = LinearGradient(w, 0f, w - g, 0f, col, clear, Shader.TileMode.CLAMP); cv.drawRect(w - g, 0f, w, h, edge)
            if (warnText.isNotEmpty()) cv.drawText(warnText, w / 2f, 110f * dp, warn)
        }
        // the aim
        val g = gl
        if (showAim && g != null) {
            busy = true
            val r = 0.13f * w; val cx = w / 2f; val cy = h / 2f
            val st = g.aimState; val fill = g.aimFill
            cv.drawCircle(cx, cy, r, if (st == 2) far else circle)
            cv.drawCircle(cx, cy, 3f * dp, dot)
            val box = RectF(cx - r - 9f * dp, cy - r - 9f * dp, cx + r + 9f * dp, cy + r + 9f * dp)
            if (fill > 0f) {
                cv.drawArc(box, 0f, 360f, false, ringBack)
                ring.alpha = if (st == 1) 255 else 150
                cv.drawArc(box, -90f, 360f * fill.coerceAtMost(1f), false, ring)
            }
            if (st == 2) cv.drawText(if (resources.configuration.locales[0].language == "es") "Acércate" else "Get closer", cx, cy + r + 34f * dp, small)
        }
        // the picture square: four golden corners
        if (showFrame) {
            val half = 0.375f * w; val cx = w / 2f; val cy = h / 2f; val k = half * 0.28f
            for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                val x = cx + sx * half; val y = cy + sy * half
                cv.drawLine(x, y, x - sx * k, y, ring); cv.drawLine(x, y, x, y - sy * k, ring)
            }
        }
        // the foam burst
        if (blobs.isNotEmpty()) {
            busy = true
            val it = blobs.iterator()
            while (it.hasNext()) {
                val b = it.next(); val t = (now - b.born) / 1000f
                if (t > 0.9f) { it.remove(); continue }
                val e = 1f - (1f - t / 0.9f).let { k -> k * k }
                foamP.color = cream; foamP.alpha = ((1f - t / 0.9f) * 230).toInt()
                cv.drawCircle(b.x + b.vx * e * 0.5f, b.y + b.vy * e * 0.5f, b.r * (0.6f + 0.8f * e), foamP)
            }
            val ft = (now - flashAt) / 1000f
            if (ft < 0.25f) { foamP.color = cream; foamP.alpha = ((1f - ft / 0.25f) * 90).toInt(); cv.drawRect(0f, 0f, w, h, foamP) }
        }
        // the name where it was
        if (flashes.isNotEmpty()) {
            busy = true
            val it = flashes.iterator()
            while (it.hasNext()) {
                val f = it.next(); val t = (now - f.born) / 1000f
                if (t > 1.6f) { it.remove(); continue }
                val k = (t / 0.25f).coerceAtMost(1f)
                name.textSize = (22f + 16f * k) * dp
                name.color = gold; name.alpha = (if (t < 1.1f) 255f else (1f - (t - 1.1f) / 0.5f) * 255f).toInt().coerceIn(0, 255)
                cv.drawText(f.text, f.x, f.y - t * 30f * dp, name)
            }
        }
        if (busy) postInvalidateOnAnimation()
    }

    fun poke() = invalidate()
}

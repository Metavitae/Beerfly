package com.metavitae.beerfly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.view.View

/**
 * The Beerfly logo as a real tilting hologram (founder 12-02 picked route 1: "a real hologram" inside the app; the Home
 * widget can't read the motion sensor). Silver pearl foil like a mirage sticker: as the phone tilts, a band of light
 * slides across it, pastel colours run through the band, fine diffraction rings shift and tiny sparkles glint on and off.
 * Drawn live by a small graphics program (AGSL, Android 13+); older phones get the plain logo.
 * The tilt is measured from how the phone was held when the logo appeared, and slowly drifts back to that, so it always
 * starts centred whatever way he holds the phone.
 */
class HoloLogoView(c: Context, private val logo: Bitmap) : View(c), SensorEventListener {
    private val sm = c.getSystemService(SensorManager::class.java)
    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)
    private var shader: Any? = null          // RuntimeShader on 13+
    private val paint = Paint()
    private var tx = 0f; private var ty = 0f              // the tilt now (radians, smoothed)
    private var bx = Float.NaN; private var by = 0f       // the resting tilt
    private val t0 = SystemClock.uptimeMillis()

    init {
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            val s = RuntimeShader(SRC)
            s.setInputShader("logo", BitmapShader(logo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            s.setFloatUniform("size", logo.width.toFloat(), logo.height.toFloat())
            shader = s; paint.shader = s
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bx = Float.NaN
        if (shader != null) sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }
    override fun onDetachedFromWindow() { sm?.unregisterListener(this); super.onDetachedFromWindow() }

    private val rot = FloatArray(9); private val ori = FloatArray(3)
    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        SensorManager.getOrientation(rot, ori)
        val p = ori[1]; val r = ori[2]                          // forward/back and side to side
        if (bx.isNaN()) { bx = r; by = p }
        bx += (r - bx) * 0.01f; by += (p - by) * 0.01f          // slowly re-centre
        tx += ((r - bx) - tx) * 0.3f; ty += ((p - by) - ty) * 0.3f
        invalidate()
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val sc = minOf(w / logo.width, h / logo.height)
        val dw = logo.width * sc; val dh = logo.height * sc
        cv.save(); cv.translate((w - dw) / 2f, (h - dh) / 2f); cv.scale(sc, sc)
        val s = shader
        if (Build.VERSION.SDK_INT >= 33 && s is RuntimeShader) {
            s.setFloatUniform("tilt", tx.coerceIn(-0.8f, 0.8f), ty.coerceIn(-0.8f, 0.8f))
            s.setFloatUniform("time", ((SystemClock.uptimeMillis() - t0) % 600_000L) / 1000f)
            cv.drawRect(RectF(0f, 0f, logo.width.toFloat(), logo.height.toFloat()), paint)
            postInvalidateOnAnimation()     // a slow breathing shimmer even when held still
        } else cv.drawBitmap(logo, 0f, 0f, plain)
        cv.restore()
    }

    companion object {
        private const val SRC = """
uniform shader logo;
uniform float2 size;
uniform float2 tilt;
uniform float time;
float h21(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
half3 pastel(float ph) { return half3(0.5 + 0.5 * cos(ph), 0.5 + 0.5 * cos(ph + 2.094), 0.5 + 0.5 * cos(ph + 4.189)); }
half4 main(float2 fc) {
    half3 a = logo.eval(fc).rgb;
    float2 uv = fc / size;
    float mx = max(a.r, max(a.g, a.b));
    float m = clamp((mx - 0.16) / 0.55, 0.0, 1.0);                         // how much is logo line
    float lum = dot(float3(a), float3(0.3, 0.55, 0.15));
    float3 bg = float3(11.0, 15.0, 26.0) / 255.0;
    // where the light band sits follows the tilt (side to side moves it across, forward/back along)
    float d = uv.x * 0.75 - uv.y * 0.45;
    float c = 0.35 + tilt.x * 1.1 - tilt.y * 0.6 + 0.05 * sin(time * 0.7);
    float q = (d - c) / 0.13;
    float g = exp(-q * q);
    float silver = 0.42 + 0.62 * pow(clamp(lum / 0.8, 0.0, 1.0), 0.8);
    float3 pearl = float3(pastel((uv.x * 0.9 + uv.y * 0.7) * 6.3 + 0.8 + tilt.x * 3.0 + tilt.y * 2.0));
    float3 foil = silver * (0.86 + 0.22 * pearl);
    float3 flash = float3(pastel((d - c) * 26.0 + uv.y * 3.0 + tilt.y * 4.0));
    float3 lines = foil * (1.0 - 0.55 * g) + g * (0.55 * flash + 0.6);
    // fine diffraction rings, their centre moves against the tilt (that's what makes it look deep)
    float2 rc = float2(0.62 - tilt.x * 0.5, 0.30 - tilt.y * 0.5);
    float ring = 0.5 + 0.5 * cos(length(uv - rc) * 260.0);
    // sparkles: each one lights up only at its own tilt
    float2 cell = floor(fc / 3.0);
    float sp = step(0.9965, h21(cell));
    float sa = h21(cell + 7.0) * 6.283;
    float glint = sp * pow(max(0.0, cos(sa + tilt.x * 9.0 + tilt.y * 7.0)), 8.0);
    float3 back = bg + g * (0.10 * ring * flash + 0.04) + glint * 0.9 + sp * 0.08;
    float3 o = back * (1.0 - m) + lines * m;
    return half4(half3(clamp(o, 0.0, 1.0)), 1.0);
}
"""
    }
}

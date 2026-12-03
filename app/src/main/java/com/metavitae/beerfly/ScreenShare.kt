package com.metavitae.beerfly

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.opengl.GLES20
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * This phone's own screen for the bar's TVs (founder 2026-12-02: the TVs show the players' and spectators' own views,
 * nothing drawn for the TV). Call [after] on the GL thread right after a frame is drawn: while Nightlife has this
 * phone on air it reads the picture (camera + game), shrinks it to fit 1280x720 and hands a JPEG to the door,
 * about 10 a second. Nothing is ever saved.
 */
class ScreenShare(private val door: NightlifeDoor) {
    private var buf: ByteBuffer? = null
    private var raw: Bitmap? = null
    private var out: Bitmap? = null
    private var lastAt = 0L
    private val busy = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun after(w: Int, h: Int) {
        if (!door.onAir || w < 2 || h < 2) return
        val now = System.currentTimeMillis()
        if (now - lastAt < 100 || busy.get()) return
        lastAt = now
        if (raw?.width != w || raw?.height != h) {
            buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val sc = minOf(1280f / w, 720f / h, 1f)
            out = Bitmap.createBitmap((w * sc).toInt().coerceAtLeast(2), (h * sc).toInt().coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        }
        val b = buf!!; val r = raw!!; val o = out!!
        busy.set(true)
        b.rewind()
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
        worker.execute {
            try {
                b.rewind(); r.copyPixelsFromBuffer(b)
                val c = Canvas(o)
                c.translate(0f, o.height.toFloat()); c.scale(o.width / w.toFloat(), -o.height / h.toFloat())   // GL rows are bottom-up
                c.drawBitmap(r, 0f, 0f, paint)
                val bytes = ByteArrayOutputStream(100_000); o.compress(Bitmap.CompressFormat.JPEG, 72, bytes)
                door.frame(bytes.toByteArray())
            } catch (_: Exception) { } finally { busy.set(false) }
        }
    }

    fun close() { worker.shutdownNow() }
}

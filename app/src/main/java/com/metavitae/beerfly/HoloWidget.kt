package com.metavitae.beerfly

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.widget.RemoteViews
import kotlin.math.cos
import kotlin.math.sin

/**
 * The holographic Beerfly widget on the Home screen (founder 12-02: "The widget works as part of the warning for next
 * rounds"). It shows the approved holo logo and one line:
 * - no game: "Tap to play" (opens the app with its opening)
 * - between rounds: "Round N is coming…"
 * - the warning (10 s or 1 min before the round): the logo's foil shimmers through the rainbow and counts down
 * - they're out and you're away: it shimmers fast, "They're out! Tap"
 * - playing: "Round N · catch them!"
 * A widget can't run smooth animation, so the shimmer is the logo turned through six colour steps, sent a few times a second
 * by the game while it is waiting or warning. Tapping it during a game goes straight back to the game.
 */
class HoloWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { push(c) }

    companion object {
        @Volatile private var state = "idle"; @Volatile private var round = 1; @Volatile private var secs = 0; private var step = 0
        private var frames: List<Bitmap>? = null

        /** the logo turned through the rainbow (the holo foil shimmering): six steps */
        private fun frames(c: Context): List<Bitmap>? {
            frames?.let { return it }
            val src = runCatching { c.assets.open("intro/logo.png").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) } }.getOrNull() ?: return null
            val out = (0 until 6).map { k ->
                val b = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                Canvas(b).drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(hue(k * 60f)) })
                b
            }
            frames = out; return out
        }
        /** a colour turn of [deg] degrees that keeps brightness (the usual hue-rotation matrix) */
        private fun hue(deg: Float): ColorMatrix {
            val a = Math.toRadians(deg.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
            val lr = 0.213f; val lg = 0.715f; val lb = 0.072f
            return ColorMatrix(floatArrayOf(
                lr + c * (1 - lr) + s * (-lr), lg + c * (-lg) + s * (-lg), lb + c * (-lb) + s * (1 - lb), 0f, 0f,
                lr + c * (-lr) + s * 0.143f, lg + c * (1 - lg) + s * 0.140f, lb + c * (-lb) + s * (-0.283f), 0f, 0f,
                lr + c * (-lr) + s * (-(1 - lr)), lg + c * (-lg) + s * lg, lb + c * (1 - lb) + s * lb, 0f, 0f,
                0f, 0f, 0f, 1f, 0f))
        }

        /** the game tells the widget what is happening; each call during the warning moves the shimmer one step */
        private var lastPush = 0L
        fun set(c: Context, st: String, roundNo: Int = round, s: Int = 0) {
            val now = android.os.SystemClock.uptimeMillis()
            val same = st == state && roundNo == round
            state = st; round = roundNo; secs = s
            if (same && now - lastPush < 400) return     // a few steps a second is enough (each step sends a picture)
            lastPush = now; push(c)
        }

        fun push(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, HoloWidget::class.java))
            if (ids.isEmpty()) return
            val es = c.resources.configuration.locales[0].language == "es"
            fun say(en: String, sp: String) = if (es) sp else en
            val v = RemoteViews(c.packageName, R.layout.widget_holo)
            val shimmer = state == "warn" || state == "out"
            val fr = frames(c)
            if (fr != null) { if (shimmer) step = (step + 1) % fr.size else step = 0; v.setImageViewBitmap(R.id.w_logo, fr[step]) }
            v.setTextViewText(R.id.w_text, when (state) {
                "wait" -> say("Round $round is coming…", "La ronda $round viene…")
                "warn" -> say("Round $round in %d:%02d", "Ronda $round en %d:%02d").format(secs / 60, secs % 60)
                "out" -> say("They're out! Tap", "¡Ya salieron! Toca")
                "play" -> say("Round $round · catch them!", "Ronda $round · ¡atrápalas!")
                "score" -> say("Round $round done", "Ronda $round lista")
                else -> say("Tap to play", "Toca para jugar")
            })
            // during a game: straight back to it; otherwise open the app (with its opening)
            val inGame = state != "idle"
            val i = if (inGame) Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    else Intent(c, IntroActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, if (inGame) 7 else 8, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            runCatching { m.updateAppWidget(ids, v) }
        }
    }
}

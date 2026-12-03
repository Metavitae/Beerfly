package com.metavitae.beerfly

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * The holographic Beerfly widget on the Home screen (founder 12-02: "The widget works as part of the warning for next
 * rounds"). It shows the approved holo logo and one line:
 * - no game: "Tap to play" (opens the app with its opening)
 * - between rounds: "Round N is coming…"
 * - the warning (10 s or 1 min before the round): the logo's foil shimmers through the rainbow and counts down
 * - they're out and you're away: it shimmers fast, "They're out! Tap"
 * - playing: "Round N · catch them!"
 * The look: a silver "mirage" holographic sticker (founder 12-02, not rainbow): res/drawable-nodpi/mirage_00..12 made by
 * tools/mirage_frames.py, a band of light sweeping across the foil, then a rest; the Home screen flips them on its own,
 * even with the app closed; the game only changes the speed. Tapping it during a game goes straight back to the game.
 */
class HoloWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { push(c) }

    companion object {
        @Volatile private var state = "idle"; @Volatile private var round = 1; @Volatile private var secs = 0
        /** the game tells the widget what is happening (and, during the warning, the countdown) */
        private var lastPush = 0L
        fun set(c: Context, st: String, roundNo: Int = round, s: Int = 0) {
            val now = android.os.SystemClock.uptimeMillis()
            val same = st == state && roundNo == round
            state = st; round = roundNo; secs = s
            if (same && now - lastPush < 900) return     // only the countdown changes within a state
            lastPush = now; push(c)
        }

        fun push(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, HoloWidget::class.java))
            if (ids.isEmpty()) return
            val es = c.resources.configuration.locales[0].language == "es"
            fun say(en: String, sp: String) = if (es) sp else en
            val v = RemoteViews(c.packageName, R.layout.widget_holo)
            // the light sweeps across the foil every 2 s; during the warning faster, and fastest when they're out and you're away
            v.setInt(R.id.w_flip, "setFlipInterval", when (state) { "warn" -> 60; "out" -> 40; else -> 110 })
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

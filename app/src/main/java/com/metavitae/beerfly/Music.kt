package com.metavitae.beerfly

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.pow

/**
 * The "Curtain call" tune: an original, upbeat 8-bar vaudeville bow in C, played on REAL recorded instruments
 * (CC0 upright bass, tenor sax and drum kit from The Sound Portrait; see assets/music/LICENSES-sounds.md).
 * About 14.5 s at 132 beats a minute; the show's moves are timed to it.
 */
class Music(c: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(10)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
    private val h = Handler(Looper.getMainLooper())
    private class Sample(val id: Int, val midi: Int)
    private fun load(c: Context, name: String, midi: Int) = Sample(pool.load(c.assets.openFd("music/$name.ogg"), 1), midi)
    private val bass = listOf(load(c, "upbass_E1", 28), load(c, "upbass_As1", 34), load(c, "upbass_C2", 36), load(c, "upbass_E2", 40))
    private val sax = listOf(load(c, "sax_E3", 52), load(c, "sax_C4", 60), load(c, "sax_Fs4", 66))
    private val kick = load(c, "kick_2", 0); private val snare = load(c, "snare_1", 0); private val hat = load(c, "hat_1", 0)
    private val ride = load(c, "ride_1", 0); private val clap = load(c, "clap_1", 0)

    companion object { const val BEAT = 60.0 / 132.0; const val LENGTH_S = 32 * BEAT + 1.0 }

    /** the melody: beat, note (MIDI), length in beats */
    private val tune = listOf(
        0.0 to 67, 1.5 to 64, 2.0 to 67, 3.0 to 69,           // bar 1
        4.0 to 67, 5.0 to 64,                                  // bar 2
        8.0 to 65, 9.5 to 62, 10.0 to 65, 11.0 to 67,          // bar 3
        12.0 to 65, 13.0 to 62,                                // bar 4
        16.0 to 64, 17.0 to 67, 18.0 to 72,                    // bar 5
        20.0 to 71, 21.0 to 69, 22.0 to 67,                    // bar 6
        24.0 to 69, 25.0 to 71, 26.0 to 72, 27.0 to 74,        // bar 7
        28.0 to 72, 29.5 to 67, 30.0 to 72)                    // bar 8: the bow
    private val lens = doubleArrayOf(1.5, 0.5, 1.0, 1.0, 1.0, 3.0, 1.5, 0.5, 1.0, 1.0, 1.0, 3.0, 1.0, 1.0, 2.0, 1.0, 1.0, 2.0, 1.0, 1.0, 1.0, 1.0, 1.5, 0.5, 2.0)
    /** walking bass, one note a beat (C, C, Dm, G, C, G, F-G, C) */
    private val walk = intArrayOf(36, 40, 43, 40, 36, 43, 45, 43, 38, 41, 45, 41, 43, 47, 38, 43,
        36, 40, 43, 45, 43, 38, 41, 43, 41, 45, 43, 47, 36, 43, 36, 36)

    private var playing = false
    fun play() {
        if (playing) return
        playing = true
        val ms = { beats: Double -> (beats * BEAT * 1000).toLong() }
        tune.forEachIndexed { i, (b, n) -> at(ms(b)) { note(sax, n, 0.85f, ms(lens[i]) + 60) } }
        walk.forEachIndexed { i, n -> at(ms(i.toDouble())) { note(bass, n, 0.95f, ms(0.95)) } }
        for (beat in 0 until 32) {
            at(ms(beat.toDouble())) { hit(if (beat % 2 == 0) kick else snare, if (beat % 2 == 0) 0.8f else 0.55f) }
            at(ms(beat + 0.66)) { hit(hat, 0.35f) }   // the swing
            if (beat % 4 == 0) at(ms(beat.toDouble())) { hit(ride, 0.3f) }
        }
        // the bow: three claps and a ride crash on the last bar
        for (b in doubleArrayOf(28.0, 29.0, 30.0)) at(ms(b)) { hit(clap, 0.7f) }
        at(ms(30.0)) { hit(ride, 0.7f) }
        at(ms(LENGTH_S / BEAT)) { playing = false }
    }
    fun stop() { h.removeCallbacksAndMessages(null); playing = false; pool.autoPause() }
    fun release() { stop(); pool.release() }

    private fun at(ms: Long, f: () -> Unit) { h.postDelayed(f, ms) }
    private fun hit(s: Sample, vol: Float) { pool.play(s.id, vol, vol, 1, 0, 1f) }
    /** the nearest real sample, re-pitched (SoundPool allows half to double speed = an octave either way) */
    private fun note(set: List<Sample>, midi: Int, vol: Float, lenMs: Long) {
        val s = set.minByOrNull { abs(it.midi - midi) } ?: return
        val rate = 2.0.pow((midi - s.midi) / 12.0).toFloat().coerceIn(0.5f, 2f)
        val id = pool.play(s.id, vol, vol, 1, 0, rate)
        if (id != 0) h.postDelayed({ pool.stop(id) }, lenMs)
    }
}

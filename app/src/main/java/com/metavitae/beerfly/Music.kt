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
class Music(private val c: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(24)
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
    // ------------------------------------------------------------------ celebrations (founder 2026-12-02: music, cheers, fireworks)
    // real recorded brass and percussion (CC0, the same files the opening uses, in assets/intro/snd) and two real crowds
    // cheering (CC0, Freesound 182571 and 221567); both tunes are original.
    private fun snd(name: String, midi: Int) = Sample(pool.load(c.assets.openFd("intro/snd/$name.ogg"), 1), midi)
    private val trumpet by lazy { listOf(snd("trumpet_a3", 57), snd("trumpet_c4", 60), snd("trumpet_ds4", 63), snd("trumpet_g4", 67), snd("trumpet_as4", 70), snd("trumpet_d5", 74), snd("trumpet_f5", 77)) }
    private val trombone by lazy { listOf(snd("trombone_f2", 41), snd("trombone_as2", 46), snd("trombone_f3", 53), snd("trombone_as3", 58), snd("trombone_d4", 62)) }
    private val tuba by lazy { listOf(snd("tuba_a1", 33), snd("tuba_ds2", 39), snd("tuba_d3", 50)) }
    private val crash by lazy { snd("crash_1", 0) }; private val timp by lazy { snd("timpani_1", 0) }; private val roll by lazy { snd("roll_1", 0) }
    private val tamb by lazy { snd("tambourine_1", 0) }; private val march by lazy { snd("snare_1", 0) }
    private val crowdRound by lazy { load(c, "crowd_round", 0) }; private val crowdBig by lazy { load(c, "crowd_big", 0) }
    /** load everything now, so the first celebration is not silent (SoundPool loads in the background) */
    fun warmUp() { trumpet; trombone; tuba; crash; timp; roll; tamb; march; crowdRound; crowdBig }

    /** after each round: a 3-second brass fanfare that climbs a semitone every round (C in round 1 ... A in round 10), and a crowd cheering */
    fun fanfare(round: Int) {
        stopCheer()
        val k = 60 + (round - 1).coerceIn(0, 9)
        at(0) { hit(crowdRound, 0.8f) }
        // the pickup: three quick notes, a leap, a climb, the top note held over a full chord
        listOf(0 to 7, 120 to 7, 240 to 7).forEach { (ms, i) -> at(ms.toLong()) { note(trumpet, k + i - 12, 0.7f, 110) } }
        at(400) { note(trumpet, k, 0.8f, 480); note(trombone, k - 12, 0.5f, 480); note(tuba, k - 24, 0.7f, 480) }
        at(950) { note(trumpet, k - 3, 0.7f, 140) }; at(1100) { note(trumpet, k - 1, 0.7f, 140) }; at(1250) { note(trumpet, k, 0.75f, 140) }
        at(1400) { note(trumpet, k + 2, 0.8f, 420); hit(roll, 0.45f) }
        at(1900) { note(trumpet, k + 4, 0.85f, 1300); note(trumpet, k, 0.6f, 1300); note(trombone, k - 5, 0.55f, 1300); note(trombone, k - 12, 0.5f, 1300); note(tuba, k - 24, 0.8f, 1300); hit(crash, 0.7f); hit(timp, 0.6f) }
        for (b in 0 until 4) at(2000L + b * 220) { hit(tamb, 0.35f) }
    }

    /** the game's end: a 15-second grand march under the fireworks (C major, 112 a minute), with a big crowd */
    fun finale() {
        stopCheer()
        val beat = 60_000.0 / 112
        val ms = { b: Double -> (b * beat).toLong() }
        at(0) { hit(crowdBig, 0.85f) }; at(ms(14.0)) { hit(crowdBig, 0.8f) }; at(ms(26.0)) { hit(crowdRound, 0.9f) }
        // the tune: beat, note, length in beats
        val mel = listOf(0.0 to 67, 1.0 to 72, 2.0 to 76, 3.5 to 74, 4.0 to 72, 5.0 to 67, 6.0 to 69, 7.0 to 71,
            8.0 to 72, 9.0 to 76, 10.0 to 79, 11.5 to 77, 12.0 to 76, 14.0 to 74,
            16.0 to 77, 17.0 to 76, 18.0 to 74, 19.0 to 72, 20.0 to 71, 21.0 to 74, 22.0 to 79, 23.0 to 77, 23.5 to 74, 24.0 to 72)
        val lens = doubleArrayOf(1.0, 1.0, 1.5, 0.5, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.5, 0.5, 2.0, 2.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 0.5, 0.5, 4.0)
        mel.forEachIndexed { i, (b, n) -> at(ms(b)) { note(trumpet, n, 0.75f, ms(lens[i]) + 40) } }
        // bass on 1 and 3, brass chords on 2 and 4 (C C | C G | C C | G G | F F | G G | C)
        val roots = intArrayOf(36, 36, 36, 31, 36, 36, 31, 31, 41, 41, 31, 31, 36)
        val chords = mapOf(36 to intArrayOf(52, 55, 60), 31 to intArrayOf(50, 55, 59), 41 to intArrayOf(53, 57, 60))
        for (h in 0 until 13) {
            val r = roots[h]; val b0 = h * 2.0
            at(ms(b0)) { note(tuba, r, 0.8f, ms(0.9)) }
            if (h < 12) at(ms(b0 + 1)) { chords[r]!!.forEach { note(trombone, it, 0.32f, ms(0.8)) } }
        }
        // a marching snare, a crash at every phrase, timpani under the last bars
        for (e in 0 until 48) at(ms(e * 0.5)) { hit(march, if (e % 2 == 0) 0.35f else 0.18f) }
        for (b in doubleArrayOf(0.0, 8.0, 16.0)) at(ms(b)) { hit(crash, 0.55f) }
        for (b in 20 until 24) at(ms(b.toDouble())) { hit(timp, 0.45f) }
        at(ms(23.0)) { hit(roll, 0.6f) }
        // the end: everything on C, a big crash
        at(ms(24.0)) { hit(crash, 0.8f); hit(timp, 0.7f); note(tuba, 36, 0.9f, 2200); note(trombone, 48, 0.55f, 2200); note(trombone, 55, 0.5f, 2200); note(trumpet, 64, 0.6f, 2200); note(trumpet, 67, 0.6f, 2200) }
    }
    private fun stopCheer() { h.removeCallbacksAndMessages(null) }
    val FINALE_S get() = 24 * 60.0 / 112 + 2.4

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

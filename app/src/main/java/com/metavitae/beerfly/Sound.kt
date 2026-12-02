package com.metavitae.beerfly

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * All of Beerfly Lab's own sounds, made in code (nothing recorded, nothing copied):
 * - the wing BUZZ of the four nearest beerflies, from where each one really is (left/right ear, louder when near)
 * - one-shots: glass clink + foam fizz, the warning chime, the launch whoosh, pops, the dodge zip
 * - "Frothish": the beerflies' own invented babble (no known language, no film voice): little pitched syllables
 *   with our own vowel colours, made fresh every time.
 */
class Sound {
    private val sr = 22050

    /** one buzzing beerfly, set from the drawing thread */
    class Buzz {
        @Volatile var freq = 0f; @Volatile var gain = 0f; @Volatile var pan = 0f
        var f = 0f; var g = 0f; var p = 0f; var ph = 0.0; var am = 0.0
    }
    val buzz = Array(4) { Buzz() }

    private class Shot(val data: FloatArray, val pan: Float, val gain: Float) { var pos = 0 }
    private val shots = CopyOnWriteArrayList<Shot>()
    @Volatile private var running = true
    /** the buzz is quiet between rounds */
    @Volatile var buzzOn = false

    // the buzz waveform: a bee-like tone (strong low harmonics, a little rasp)
    private val table = FloatArray(1024) { i ->
        val x = i / 1024.0 * 2 * PI
        (sin(x) + 0.55 * sin(2 * x) + 0.35 * sin(3 * x) + 0.2 * sin(4 * x) + 0.12 * sin(5 * x)).toFloat() / 2.2f
    }

    private val thread = Thread {
        val frames = 512
        val minB = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(maxOf(minB, frames * 4 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrNull() ?: return@Thread
        track.play()
        val out = ShortArray(frames * 2)
        while (running) {
            val now = shots.toTypedArray()
            for (i in 0 until frames) {
                var l = 0f; var r = 0f
                if (buzzOn) for (b in buzz) {
                    b.f += (b.freq - b.f) * 0.002f; b.g += (b.gain - b.g) * 0.002f; b.p += (b.pan - b.p) * 0.002f
                    if (b.g < 0.0005f) continue
                    b.ph += b.f / sr; if (b.ph >= 1.0) b.ph -= 1.0
                    // the wing strokes: the buzz swells with each beat (about a twelfth of the tone)
                    b.am += b.f / 12.0 / sr; if (b.am >= 1.0) b.am -= 1.0
                    val s = table[(b.ph * 1024).toInt() and 1023] * b.g * (0.7f + 0.3f * table[(b.am * 1024).toInt() and 1023])
                    val a = (b.p + 1f) * 0.25f * PI.toFloat()
                    l += s * cos(a); r += s * sin(a)
                }
                for (sh in now) {
                    if (sh.pos >= sh.data.size) continue
                    val s = sh.data[sh.pos++] * sh.gain
                    val a = (sh.pan + 1f) * 0.25f * PI.toFloat()
                    l += s * cos(a) * 1.41f; r += s * sin(a) * 1.41f
                }
                out[i * 2] = (soft(l) * 32000).toInt().toShort(); out[i * 2 + 1] = (soft(r) * 32000).toInt().toShort()
            }
            for (sh in now) if (sh.pos >= sh.data.size) shots.remove(sh)
            track.write(out, 0, out.size)
        }
        track.stop(); track.release()
    }.apply { isDaemon = true; name = "beerfly-sound"; start() }

    private fun soft(x: Float) = if (abs(x) < 0.6f) x else (if (x > 0) 1f else -1f) * (0.6f + 0.4f * kotlin.math.tanh((abs(x) - 0.6f) / 0.4f))

    fun close() { running = false }
    private fun play(d: FloatArray, pan: Float = 0f, gain: Float = 1f) { if (shots.size < 24) shots.add(Shot(d, pan.coerceIn(-1f, 1f), gain)) }

    // ------------------------------------------------------------------ one-shots
    /** glass against glass (inharmonic bell partials), then the foam's fizz */
    fun clink() {
        val n = (sr * 1.1).toInt(); val d = FloatArray(n)
        val parts = floatArrayOf(2340f, 3710f, 5190f, 6820f, 8650f); val amps = floatArrayOf(0.5f, 0.35f, 0.22f, 0.14f, 0.08f)
        val decay = floatArrayOf(5f, 7f, 9f, 12f, 16f)
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            var s = 0f
            for (k in parts.indices) s += amps[k] * sin(2 * PI * parts[k] * t).toFloat() * exp(-decay[k] * t)
            if (t < 0.004f) s += (Random.nextFloat() - 0.5f) * 0.6f * (1 - t / 0.004f)
            // the fizz: soft noise crackle that rises a little after the clink, then dies
            val fz = (if (Random.nextFloat() < 0.12f) (Random.nextFloat() - 0.5f) else 0f) * 0.35f * exp(-3.5f * t) * (1 - exp(-25f * t))
            d[i] = s * 0.8f + fz
        }
        play(d, 0f, 0.9f)
    }

    /** the one-minute warning: three rising bell notes (said again every 10 s while the warning lasts) */
    fun chime() {
        val notes = floatArrayOf(659.3f, 830.6f, 987.8f)
        val n = (sr * 1.5).toInt(); val d = FloatArray(n)
        notes.forEachIndexed { k, f ->
            val off = (k * 0.16f * sr).toInt()
            for (i in 0 until n - off) {
                val t = i.toFloat() / sr
                d[off + i] += (sin(2 * PI * f * t) * 0.5 + sin(2 * PI * f * 2.76 * t) * 0.15 * exp(-6.0 * t)).toFloat() * exp(-2.6f * t) * 0.6f
            }
        }
        play(d, 0f, 1f)
    }

    /** the round starts: a rising whoosh with a flutter of many wings */
    fun launch() {
        val n = (sr * 1.2).toInt(); val d = FloatArray(n); var lp = 0f; var ph = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / sr; val k = t / 1.2f
            val cut = 0.02f + 0.35f * k
            lp += (Random.nextFloat() * 2 - 1 - lp) * cut
            ph += (90 + 160 * k) / sr
            val flutter = 0.6f + 0.4f * sin(2 * PI * ph).toFloat()
            d[i] = lp * flutter * sin(PI * k).toFloat() * 0.9f
        }
        play(d, 0f, 1f)
    }

    /** a beerfly appears (up) or vanishes (down): a little bottle-top pop */
    fun pop(up: Boolean, pan: Float, gain: Float) {
        val n = (sr * 0.12).toInt(); val d = FloatArray(n); var ph = 0.0
        for (i in 0 until n) {
            val k = i.toFloat() / n
            val f = if (up) 380 + 900 * k else 1100 - 800 * k
            ph += f / sr
            d[i] = sin(2 * PI * ph).toFloat() * (1 - k) * (1 - k) * 0.6f
        }
        play(d, pan, gain)
    }

    /** a fast one jinks away from the aim */
    fun zip(pan: Float, gain: Float) {
        val n = (sr * 0.22).toInt(); val d = FloatArray(n); var ph = 0.0
        for (i in 0 until n) {
            val k = i.toFloat() / n
            ph += (300 + 2200 * k * k) / sr
            d[i] = (sin(2 * PI * ph).toFloat() * 0.5f + (Random.nextFloat() - 0.5f) * 0.2f) * sin(PI * k).toFloat()
        }
        play(d, pan, gain)
    }

    // ------------------------------------------------------------------ fireworks (made in code, like every other effect here)
    /** a rocket going up: a rising whistle over a soft hiss */
    private val whistle: FloatArray by lazy {
        val n = (sr * 0.65).toInt(); val d = FloatArray(n); var ph = 0.0; var lp = 0f
        for (i in 0 until n) {
            val k = i.toFloat() / n
            ph += (1100 + 1700 * k + 40 * sin(2 * PI * 17 * k)) / sr
            lp += (Random.nextFloat() * 2 - 1 - lp) * 0.3f
            d[i] = (sin(2 * PI * ph).toFloat() * 0.22f + lp * 0.18f) * (if (k < 0.1f) k / 0.1f else 1f) * (1 - k * 0.6f)
        }
        d
    }
    /** the burst: a deep thump, a noisy blast, then a little crackle as it rains down (two sizes) */
    private val booms: Array<FloatArray> by lazy { Array(2) { big ->
        val len = if (big == 1) 2.2f else 1.5f
        val n = (sr * len).toInt(); val d = FloatArray(n); var lp = 0f; var lp2 = 0f
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val cut = 0.02f + 0.5f * exp(-t * 9f)
            lp += (Random.nextFloat() * 2 - 1 - lp) * cut
            lp2 += (lp - lp2) * 0.25f
            var s = lp2 * 2.2f * exp(-t * (if (big == 1) 2.6f else 3.6f))
            s += sin(2 * PI * (52 + 30 * exp(-t * 8)) * t).toFloat() * 0.75f * exp(-t * 5f)
            if (t > 0.25f && Random.nextFloat() < 0.004f * exp(-(t - 0.25f) * 1.5f) * (if (big == 1) 2f else 1f)) s += (Random.nextFloat() - 0.5f) * 1.2f
            d[i] = s * (if (t < 0.003f) t / 0.003f else 1f)
        }
        d
    } }
    /** a burst of crackles (the white crackling stars) */
    private val crack: FloatArray by lazy {
        val n = (sr * 0.9).toInt(); val d = FloatArray(n)
        repeat(60) { val at = (Random.nextFloat() * Random.nextFloat() * (n - 300)).toInt(); val a = 0.4f + 0.6f * Random.nextFloat(); for (j in 0 until 120) d[at + j] += (Random.nextFloat() - 0.5f) * a * (1 - j / 120f) }
        d
    }
    fun fwLaunch(pan: Float, gain: Float) = play(whistle, pan, gain * 0.55f)
    fun fwBoom(pan: Float, gain: Float, big: Boolean) = play(booms[if (big) 1 else 0], pan, gain * (if (big) 1f else 0.8f))
    fun fwCrackle(pan: Float, gain: Float) = play(crack, pan, gain * 0.6f)

    // ------------------------------------------------------------------ Frothish: the beerflies' own babble
    enum class Mood { TEASE, HAPPY, SCARED, BYE }
    // our own vowel colours (two resonances each, Hz) — chosen for a small, bubbly creature
    private val vowels = arrayOf(floatArrayOf(820f, 1350f), floatArrayOf(420f, 2300f), floatArrayOf(330f, 2700f),
        floatArrayOf(560f, 950f), floatArrayOf(380f, 1000f), floatArrayOf(650f, 1750f))

    fun babble(mood: Mood, pan: Float, gain: Float) {
        val syl = when (mood) { Mood.TEASE -> 3 + Random.nextInt(3); Mood.HAPPY -> 2 + Random.nextInt(2); Mood.SCARED -> 2; Mood.BYE -> 4 + Random.nextInt(2) }
        val base = when (mood) { Mood.TEASE -> 470f; Mood.HAPPY -> 560f; Mood.SCARED -> 640f; Mood.BYE -> 430f } * (0.9f + 0.2f * Random.nextFloat())
        val parts = ArrayList<FloatArray>()
        for (s in 0 until syl) {
            val dur = when (mood) { Mood.SCARED -> 0.07f; Mood.TEASE -> 0.09f + 0.05f * Random.nextFloat(); else -> 0.1f + 0.06f * Random.nextFloat() }
            val last = s == syl - 1
            // the melody: teasing goes up-down-up ("nyah"), happy climbs, scared squeaks, goodbye falls gently
            val p0 = base * when (mood) {
                Mood.TEASE -> if (s % 2 == 0) 1.25f else 0.95f
                Mood.HAPPY -> 1f + 0.15f * s
                Mood.SCARED -> 1.3f
                Mood.BYE -> 1.1f - 0.07f * s
            }
            val p1 = p0 * (if (last && mood == Mood.HAPPY) 1.45f else if (last && mood == Mood.BYE) 0.8f else 1f + 0.1f * (Random.nextFloat() - 0.5f))
            parts.add(syllable(dur * (if (last) 1.6f else 1f), p0, p1, vowels[Random.nextInt(vowels.size)], Random.nextInt(4)))
            parts.add(FloatArray((sr * 0.025f).toInt()))
        }
        val d = FloatArray(parts.sumOf { it.size }); var o = 0
        for (p in parts) { p.copyInto(d, o); o += p.size }
        play(d, pan, gain)
    }

    /** one syllable: a consonant (0 none, 1 "b"-click, 2 "z"-hiss, 3 "bl"-flutter) then a pitched vowel */
    private fun syllable(dur: Float, p0: Float, p1: Float, v: FloatArray, cons: Int): FloatArray {
        val n = (sr * dur).toInt(); val d = FloatArray(n); var ph = 0.0
        for (i in 0 until n) {
            val k = i.toFloat() / n; val t = i.toFloat() / sr
            val f = p0 + (p1 - p0) * k
            ph += f / sr
            var s = 0f
            var h = 1
            while (h * f < 4500f && h < 14) {
                val hf = h * f
                // each harmonic is as loud as it is near one of the vowel's two resonances
                val w = exp(-((hf - v[0]) / 260f).let { it * it }) + 0.7f * exp(-((hf - v[1]) / 380f).let { it * it }) + 0.08f / h
                s += w * sin(2 * PI * ph * h).toFloat()
                h++
            }
            val env = (if (k < 0.12f) k / 0.12f else 1f) * (if (k > 0.7f) (1 - k) / 0.3f else 1f)
            s *= env * 0.28f
            when (cons) {
                1 -> if (t < 0.012f) s += (Random.nextFloat() - 0.5f) * 0.5f * (1 - t / 0.012f)
                2 -> if (t < 0.045f) s = s * (t / 0.045f) + (Random.nextFloat() - 0.5f) * 0.25f * (1 - t / 0.045f)
                3 -> if (t < 0.05f) s *= 0.5f + 0.5f * sin(2 * PI * 38 * t).toFloat()
            }
            d[i] = s
        }
        return d
    }
}

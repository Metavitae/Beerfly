package com.metavitae.beerfly

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlin.math.abs
import kotlin.math.pow

/**
 * "Kithe presents Beerfly": the opening in assets/intro/intro.html (three.js 3D), every time the app opens; a tap skips
 * it; then the game. Its notes and sounds are real recordings (assets/intro/snd, CC0) played here through SoundPool when
 * the page asks for them. Phone on silent or vibrate = no sound. Android "Remove animations" = the logo for a moment.
 * The founder chose "the drunk pilot" (2026-12-02) over "the jailbreak", which was removed.
 */
class IntroActivity : Activity() {
    private var web: WebView? = null
    private lateinit var pool: SoundPool
    private val streams = ArrayList<Int>()
    private val inst = HashMap<String, List<Pair<Int, Float>>>()
    private val hits = HashMap<String, Int>()
    @Volatile private var gone = false
    private val main = Handler(Looper.getMainLooper())

    private fun load(name: String) = pool.load(assets.openFd("intro/snd/$name.ogg"), 1)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Diary.init(this)
        pool = SoundPool.Builder().setMaxStreams(20)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
        inst["trumpet"] = listOf("trumpet_a3" to 57.04f, "trumpet_c4" to 60.16f, "trumpet_ds4" to 62.97f, "trumpet_g4" to 67.08f, "trumpet_as4" to 69.93f, "trumpet_d5" to 74.02f, "trumpet_f5" to 77.04f).map { load(it.first) to it.second }
        inst["tuba"] = listOf("tuba_a1" to 33f, "tuba_ds2" to 39f, "tuba_d3" to 50f).map { load(it.first) to it.second }
        inst["trombone"] = listOf("trombone_f2" to 41f, "trombone_as2" to 46f, "trombone_f3" to 53f, "trombone_as3" to 58f, "trombone_d4" to 62f).map { load(it.first) to it.second }
        for ((k, f) in listOf("snare" to "snare_1", "kick" to "kick_1", "tamb" to "tambourine_1", "crash" to "crash_1", "roll" to "roll_1",
                "timp" to "timpani_1", "tri" to "bell_triangle", "cork" to "cork", "whoosh" to "whoosh", "buzz" to "buzz")) hits[k] = load(f)

        val calm = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val mute = getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL
        val es = resources.configuration.locales[0].language == "es"
        val w = WebView(this)
        w.setBackgroundColor(0xFF0B0F1A.toInt())
        w.settings.javaScriptEnabled = true
        w.settings.allowFileAccess = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.addJavascriptInterface(object {
            /** one note (an instrument at a MIDI pitch) or one hit/sound (midi = semitones up or down) */
            @JavascriptInterface fun note(name: String, midi: Float, vol: Float) {
                if (gone) return
                val hit = hits[name]
                val id: Int; val rate: Float
                if (hit != null) { id = hit; rate = 2.0.pow(midi / 12.0).toFloat() }
                else { val set = inst[name] ?: return; val best = set.minByOrNull { abs(it.second - midi) } ?: return; id = best.first; rate = 2.0.pow((midi - best.second) / 12.0).toFloat() }
                val s = pool.play(id, vol, vol, 1, 0, rate.coerceIn(0.5f, 2f))
                if (s != 0) synchronized(streams) { streams += s; if (streams.size > 40) streams.removeAt(0) }
            }
            /** the music stops dead (the splat) */
            @JavascriptInterface fun hush() { synchronized(streams) { for (s in streams) pool.stop(s); streams.clear() } }
            /** a tap skips: the sound fades with the picture (0.3 s) */
            @JavascriptInterface fun skip() {
                Thread { for (k in 5 downTo 0) { val v = k / 5f; synchronized(streams) { for (s in streams) pool.setVolume(s, v, v) }; try { Thread.sleep(60) } catch (_: Exception) {} } }.start()
            }
            @JavascriptInterface fun stats(json: String) { Diary.note("OPENING $json") }
            /** a picture from the app's files as base64 text (a picture file can't be drawn in 3D in the web view) */
            @JavascriptInterface fun asset64(name: String): String = try { android.util.Base64.encodeToString(assets.open(name).use { it.readBytes() }, android.util.Base64.NO_WRAP) } catch (e: Exception) { "" }
            /** the game's own beerfly shaders, so the opening's mug looks exactly like the game's */
            @JavascriptInterface fun shader(name: String): String = try { assets.open("shaders/$name").bufferedReader().use { it.readText() } } catch (e: Exception) { "" }
            @JavascriptInterface fun done() { main.post { next() } }
        }, "Kithe")
        web = w
        setContentView(w)
        w.loadUrl("file:///android_asset/intro/intro.html?es=${if (es) 1 else 0}&mute=${if (mute) 1 else 0}&calm=${if (calm) 1 else 0}")
        // never stuck here: the game opens after 20 s whatever happens to the page
        main.postDelayed({ next() }, 20_000)
    }

    private fun next() {
        if (gone) return
        gone = true
        startActivity(Intent(this, MainActivity::class.java))
        finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
    override fun onPause() { super.onPause(); if (isFinishing) web?.loadUrl("about:blank") }
    // the last chord rings on for a moment after the picture fades
    override fun onDestroy() { main.removeCallbacksAndMessages(null); web?.destroy(); web = null; val p = pool; Handler(Looper.getMainLooper()).postDelayed({ p.release() }, 1500); super.onDestroy() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { next() }
}

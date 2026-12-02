package com.metavitae.beerfly

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Fireworks in the room (founder 2026-12-02: "Music, Cheers, Fireworks and let's make it big like covering the game
 * grounds"). Rockets go up from all over the play area (where the player walked), burst under the ceiling and rain
 * sparks down. All in the anchor's space (metres), drawn as glowing points with additive light.
 * - round(): about 5 s of fireworks after every round
 * - finale(): the big one at the end of the game, about 15 s, getting bigger, with a last volley everywhere at once
 */
class Fireworks {
    interface Ear { fun launch(x: Float, y: Float, z: Float); fun boom(x: Float, y: Float, z: Float, big: Boolean); fun crackle(x: Float, y: Float, z: Float) }

    companion object { const val CAP = 2600 }
    // sparks: position, velocity, colour, size, life, max life, drag, gravity, kind (0 plain, 1 twinkle, 2 crackler, 3 trail ember)
    private val px = FloatArray(CAP); private val py = FloatArray(CAP); private val pz = FloatArray(CAP)
    private val vx = FloatArray(CAP); private val vy = FloatArray(CAP); private val vz = FloatArray(CAP)
    private val cr = FloatArray(CAP); private val cg = FloatArray(CAP); private val cb = FloatArray(CAP)
    private val sz = FloatArray(CAP); private val life = FloatArray(CAP); private val max = FloatArray(CAP)
    private val drag = FloatArray(CAP); private val grav = FloatArray(CAP); private val kind = IntArray(CAP)
    private var n = 0

    private class Rocket(val sx: Float, val sz: Float, val y0: Float, val tx: Float, val ty: Float, val tz: Float, val type: Int, val col: Int, val col2: Int, val dur: Float) { var t = 0f }
    private val rockets = ArrayList<Rocket>()
    private class Plan(val at: Float, val type: Int, val inView: Boolean, val big: Boolean)
    private val plan = ArrayList<Plan>()
    private var clock = 0f
    var busy = false; private set

    // the palette: beer gold, foam cream, and party colours
    private val pal = arrayOf(
        floatArrayOf(1f, 0.72f, 0.16f), floatArrayOf(1f, 0.95f, 0.82f), floatArrayOf(1f, 0.35f, 0.62f), floatArrayOf(0.35f, 0.85f, 1f),
        floatArrayOf(0.55f, 1f, 0.45f), floatArrayOf(0.78f, 0.5f, 1f), floatArrayOf(1f, 0.45f, 0.2f))

    /** where to launch from: a spot of the play area (x, z), in view of the player or anywhere */
    var spot: (inView: Boolean) -> FloatArray = { floatArrayOf(0f, 0f) }
    var floorY = 0f; var topY = 2.3f
    var ear: Ear? = null

    /** after a round: ~5 s, a dozen rockets, the first ones where the player is looking */
    fun round() {
        plan.clear(); clock = 0f; busy = true
        val times = floatArrayOf(0f, 0.25f, 0.6f, 0.9f, 1.3f, 1.55f, 1.9f, 2.3f, 2.6f, 3.0f, 3.2f, 3.5f)
        times.forEachIndexed { i, t -> plan.add(Plan(t, if (i == times.size - 1) 4 else i % 4, i % 3 != 2, i == times.size - 1)) }
    }

    /** the game's end: ~15 s, all over the play area, growing, then everything at once */
    fun finale() {
        plan.clear(); clock = 0f; busy = true
        var t = 0f; var i = 0
        while (t < 11f) { plan.add(Plan(t, i % 5, i % 3 != 2, i % 7 == 6)); t += 0.55f - 0.035f * t.coerceAtMost(9f); i++ }   // faster and faster
        for (k in 0 until 14) plan.add(Plan(11.4f + k * 0.07f, k % 5, k % 2 == 0, true))                                   // the last volley
        plan.add(Plan(12.6f, 4, true, true))                                                                                  // one golden beer shower on top
    }

    fun stop() { plan.clear(); rockets.clear(); n = 0; busy = false }

    fun step(dt: Float) {
        clock += dt
        val it = plan.iterator()
        while (it.hasNext()) { val p = it.next(); if (p.at <= clock) { fire(p); it.remove() } }
        val rit = rockets.iterator()
        while (rit.hasNext()) {
            val r = rit.next(); r.t += dt
            val k = (r.t / r.dur).coerceAtMost(1f); val e = 1f - (1f - k) * (1f - k)   // slows as it climbs
            val x = r.sx + (r.tx - r.sx) * k; val y = r.y0 + (r.ty - r.y0) * e; val z = r.sz + (r.tz - r.sz) * k
            // the trail: embers left behind
            repeat(2) { add(x, y, z, (rnd() - 0.5f) * 0.25f, -0.3f * rnd(), (rnd() - 0.5f) * 0.25f, 1f, 0.75f, 0.35f, 0.016f, 0.25f + 0.2f * rnd(), 2f, 1f, 3) }
            if (k >= 1f) { burst(r, x, y, z); rit.remove() }
        }
        var i = 0
        while (i < n) {
            life[i] += dt
            if (life[i] >= max[i]) { kill(i); continue }
            val m = exp(-drag[i] * dt)
            vx[i] *= m; vy[i] = vy[i] * m - grav[i] * dt; vz[i] *= m
            px[i] += vx[i] * dt; py[i] += vy[i] * dt; pz[i] += vz[i] * dt
            // cracklers split into little white flashes once, halfway
            if (kind[i] == 2 && life[i] > max[i] * 0.5f) {
                kind[i] = 0
                repeat(3) { add(px[i], py[i], pz[i], (rnd() - 0.5f) * 1.2f, (rnd() - 0.5f) * 1.2f, (rnd() - 0.5f) * 1.2f, 1f, 1f, 0.9f, 0.018f, 0.18f, 3f, 0.5f, 0) }
                if (rnd() < 0.04f) ear?.crackle(px[i], py[i], pz[i])
            }
            if (py[i] < floorY) { kill(i); continue }
            i++
        }
        busy = plan.isNotEmpty() || rockets.isNotEmpty() || n > 0
    }

    private fun fire(p: Plan) {
        val s = spot(p.inView)
        val x0 = s[0] + (rnd() - 0.5f) * 0.6f; val z0 = s[1] + (rnd() - 0.5f) * 0.6f
        val top = (topY - floorY).coerceAtLeast(1.4f)
        val h = floorY + top * (if (p.big) 0.92f else 0.72f + 0.2f * rnd())
        val c = Random.nextInt(pal.size); var c2 = Random.nextInt(pal.size); if (c2 == c) c2 = (c + 3) % pal.size
        rockets.add(Rocket(x0, z0, floorY + 0.05f, x0 + (rnd() - 0.5f) * 0.4f, h, z0 + (rnd() - 0.5f) * 0.4f, if (p.big && p.type != 4) 5 else p.type, c, c2, 0.55f + 0.2f * rnd()))
        ear?.launch(x0, floorY + 0.3f, z0)
    }

    /** 0 peony (a ball of one colour), 1 ring + core, 2 golden willow (droops), 3 crackle, 4 beer shower (gold and foam), 5 big two-colour chrysanthemum */
    private fun burst(r: Rocket, x: Float, y: Float, z: Float) {
        val a = pal[r.col]; val b = pal[r.col2]
        ear?.boom(x, y, z, r.type == 5 || r.type == 4)
        when (r.type) {
            0 -> sphere(x, y, z, 110, 2.2f, a, 0.028f, 1.2f, 2.3f, 0.9f, 1)
            1 -> { ring(x, y, z, 72, 2.3f, a); sphere(x, y, z, 40, 1.0f, b, 0.024f, 0.9f, 2.5f, 0.8f, 0) }
            2 -> sphere(x, y, z, 95, 1.7f, floatArrayOf(1f, 0.74f, 0.25f), 0.024f, 2.2f, 1.1f, 1.7f, 1)
            3 -> sphere(x, y, z, 70, 2.0f, floatArrayOf(1f, 0.97f, 0.85f), 0.022f, 1.0f, 2.2f, 1.0f, 2)
            4 -> { sphere(x, y, z, 120, 1.9f, floatArrayOf(1f, 0.7f, 0.12f), 0.03f, 2.0f, 1.3f, 2.2f, 1); sphere(x, y, z, 50, 1.3f, floatArrayOf(1f, 0.96f, 0.86f), 0.045f, 1.6f, 1.6f, 1.6f, 0) }
            else -> { sphere(x, y, z, 150, 2.8f, a, 0.03f, 1.5f, 2.0f, 1.0f, 1); sphere(x, y, z, 70, 1.6f, b, 0.026f, 1.3f, 2.2f, 0.9f, 1) }
        }
        // the flash of the burst
        add(x, y, z, 0f, 0f, 0f, 1f, 0.95f, 0.85f, 0.32f, 0.12f, 0f, 0f, 0)
    }
    private fun sphere(x: Float, y: Float, z: Float, count: Int, speed: Float, c: FloatArray, size: Float, lifeS: Float, dr: Float, g: Float, k: Int) {
        repeat(count) {
            // even directions on a ball
            val u = rnd() * 2f - 1f; val th = rnd() * 2f * PI.toFloat(); val s = sqrt(1f - u * u)
            val sp = speed * (0.85f + 0.3f * rnd())
            add(x, y, z, s * cos(th) * sp, u * sp, s * sin(th) * sp, c[0], c[1], c[2], size, lifeS * (0.75f + 0.5f * rnd()), dr, g, k)
        }
    }
    private fun ring(x: Float, y: Float, z: Float, count: Int, speed: Float, c: FloatArray) {
        val tilt = rnd() * 1.2f - 0.6f; val turn = rnd() * PI.toFloat()
        repeat(count) { i ->
            val a = i * 2f * PI.toFloat() / count
            val rx = cos(a); val ry = sin(a) * sin(tilt); val rz = sin(a) * cos(tilt)
            val ox = rx * cos(turn) - rz * sin(turn); val oz = rx * sin(turn) + rz * cos(turn)
            add(x, y, z, ox * speed, ry * speed, oz * speed, c[0], c[1], c[2], 0.03f, 1.1f + 0.3f * rnd(), 2.4f, 0.7f, 1)
        }
    }

    private fun add(x: Float, y: Float, z: Float, ux: Float, uy: Float, uz: Float, r: Float, g: Float, b: Float, s: Float, l: Float, dr: Float, gr: Float, k: Int) {
        if (n >= CAP) return
        px[n] = x; py[n] = y; pz[n] = z; vx[n] = ux; vy[n] = uy; vz[n] = uz; cr[n] = r; cg[n] = g; cb[n] = b
        sz[n] = s; life[n] = 0f; max[n] = l; drag[n] = dr; grav[n] = gr; kind[n] = k; n++
    }
    private fun kill(i: Int) {
        val j = n - 1
        if (i != j) { px[i] = px[j]; py[i] = py[j]; pz[i] = pz[j]; vx[i] = vx[j]; vy[i] = vy[j]; vz[i] = vz[j]; cr[i] = cr[j]; cg[i] = cg[j]; cb[i] = cb[j]; sz[i] = sz[j]; life[i] = life[j]; max[i] = max[j]; drag[i] = drag[j]; grav[i] = grav[j]; kind[i] = kind[j] }
        n--
    }
    private fun rnd() = Random.nextFloat()

    /** writes the sparks as points (x y z r g b a size) for the points shader; returns how many */
    val buf: FloatBuffer = ByteBuffer.allocateDirect(CAP * 8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    fun fill(): Int {
        buf.clear()
        for (i in 0 until n) {
            val k = life[i] / max[i]
            var a = if (kind[i] == 3) (1f - k) * 0.8f else (1f - k * k)
            if (kind[i] == 1 && k > 0.45f) a *= 0.55f + 0.45f * sin(life[i] * 38f + i)   // twinkle as they fade
            val s = if (kind[i] == 3) sz[i] else sz[i] * (1f - 0.4f * k)
            buf.put(px[i]); buf.put(py[i]); buf.put(pz[i]); buf.put(cr[i]); buf.put(cg[i]); buf.put(cb[i]); buf.put(a.coerceIn(0f, 1f)); buf.put(s)
        }
        buf.flip(); return n
    }
}

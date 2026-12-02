package com.metavitae.beerfly

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The beerfly's body, made in code (free, no outside model): a glass beer mug 1 unit tall (drawn about 17 cm),
 * its golden beer, its foam head, and its wings. Every vertex: x y z, normal x y z, and one extra number:
 * - beer and foam: how much it follows the slosh (0 = still, 1 = the surface)
 * - wings: how far out from the hinge (0 = hinge, 1 = the wing's edge), for the bend and the edge vein
 * Forward is -z, up is +y, the handle trails behind (+z), the wings come out of the sides (+x / -x).
 */
object Mesh {
    const val STRIDE = 7
    const val RIM_R = 0.40f          // glass top radius
    const val BOTTOM_R = 0.36f
    const val WALL = 0.035f
    const val INNER_FLOOR = -0.41f
    const val LEVEL = 0.27f          // the beer's surface
    const val SEG = 28

    private class B { val f = ArrayList<Float>(4096)
        fun v(p: FloatArray, n: FloatArray, e: Float) { f.add(p[0]); f.add(p[1]); f.add(p[2]); f.add(n[0]); f.add(n[1]); f.add(n[2]); f.add(e) }
        /** one triangle, turned so its front faces along the normals given */
        fun tri(a: FloatArray, b: FloatArray, c: FloatArray, na: FloatArray, nb: FloatArray, nc: FloatArray, ea: Float, eb: Float, ec: Float) {
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
            val wx = c[0] - a[0]; val wy = c[1] - a[1]; val wz = c[2] - a[2]
            val cx = uy * wz - uz * wy; val cy = uz * wx - ux * wz; val cz = ux * wy - uy * wx
            val nx = na[0] + nb[0] + nc[0]; val ny = na[1] + nb[1] + nc[1]; val nz = na[2] + nb[2] + nc[2]
            if (cx * nx + cy * ny + cz * nz >= 0) { v(a, na, ea); v(b, nb, eb); v(c, nc, ec) } else { v(a, na, ea); v(c, nc, ec); v(b, nb, eb) }
        }
        fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, na: FloatArray, nb: FloatArray, nc: FloatArray, nd: FloatArray, ea: Float = 0f, eb: Float = 0f, ec: Float = 0f, ed: Float = 0f) {
            tri(a, b, c, na, nb, nc, ea, eb, ec); tri(a, c, d, na, nc, nd, ea, ec, ed)
        }
        fun out() = f.toFloatArray()
    }
    private fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
    private fun nrm(x: Float, y: Float, z: Float): FloatArray { val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f); return floatArrayOf(x / l, y / l, z / l) }
    private fun ang(i: Int) = (i.toFloat() / SEG * 2 * PI).toFloat()

    /** the glass: outer wall, inner wall, rim, thick base, and the handle */
    fun glass(): FloatArray {
        val b = B()
        val rIn = RIM_R - WALL; val rInB = BOTTOM_R - WALL
        val slope = (RIM_R - BOTTOM_R)
        for (i in 0 until SEG) {
            val a0 = ang(i); val a1 = ang(i + 1)
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            // outer wall (faces out, leaning a little down because it widens upward)
            b.quad(p(BOTTOM_R * c0, -0.5f, BOTTOM_R * s0), p(BOTTOM_R * c1, -0.5f, BOTTOM_R * s1), p(RIM_R * c1, 0.5f, RIM_R * s1), p(RIM_R * c0, 0.5f, RIM_R * s0),
                nrm(c0, -slope, s0), nrm(c1, -slope, s1), nrm(c1, -slope, s1), nrm(c0, -slope, s0))
            // inner wall (faces in)
            b.quad(p(rInB * c0, INNER_FLOOR, rInB * s0), p(rInB * c1, INNER_FLOOR, rInB * s1), p(rIn * c1, 0.5f, rIn * s1), p(rIn * c0, 0.5f, rIn * s0),
                nrm(-c0, slope, -s0), nrm(-c1, slope, -s1), nrm(-c1, slope, -s1), nrm(-c0, slope, -s0))
            // rim (faces up)
            val up = p(0f, 1f, 0f); val dn = p(0f, -1f, 0f)
            b.quad(p(rIn * c0, 0.5f, rIn * s0), p(rIn * c1, 0.5f, rIn * s1), p(RIM_R * c1, 0.5f, RIM_R * s1), p(RIM_R * c0, 0.5f, RIM_R * s0), up, up, up, up)
            // underside (faces down) and the inside floor (faces up): a thick glass base
            b.tri(p(0f, -0.5f, 0f), p(BOTTOM_R * c0, -0.5f, BOTTOM_R * s0), p(BOTTOM_R * c1, -0.5f, BOTTOM_R * s1), dn, dn, dn, 0f, 0f, 0f)
            b.tri(p(0f, INNER_FLOOR, 0f), p(rInB * c0, INNER_FLOOR, rInB * s0), p(rInB * c1, INNER_FLOOR, rInB * s1), up, up, up, 0f, 0f, 0f)
        }
        // the handle: a thick glass loop behind the mug (+z), from near the rim down to near the base
        val steps = 18; val sides = 10; val tube = 0.055f
        fun centre(t: Float) = p(0f, 0.03f + 0.29f * cos(t), 0.36f + 0.25f * sin(t))
        fun ring(t: Float): List<Pair<FloatArray, FloatArray>> {
            val c = centre(t); val dt = 0.01f; val c2 = centre(t + dt)
            val tg = nrm(c2[0] - c[0], c2[1] - c[1], c2[2] - c[2])
            val n1 = floatArrayOf(1f, 0f, 0f)
            val n2 = nrm(tg[1] * n1[2] - tg[2] * n1[1], tg[2] * n1[0] - tg[0] * n1[2], tg[0] * n1[1] - tg[1] * n1[0])
            return (0..sides).map { k ->
                val ph = (k.toFloat() / sides * 2 * PI).toFloat()
                val nx = cos(ph) * n1[0] + sin(ph) * n2[0]; val ny = cos(ph) * n1[1] + sin(ph) * n2[1]; val nz = cos(ph) * n1[2] + sin(ph) * n2[2]
                p(c[0] + tube * nx, c[1] + tube * ny, c[2] + tube * nz) to p(nx, ny, nz)
            }
        }
        for (i in 0 until steps) {
            val r0 = ring((i.toFloat() / steps * PI).toFloat()); val r1 = ring(((i + 1).toFloat() / steps * PI).toFloat())
            for (k in 0 until sides) b.quad(r0[k].first, r0[k + 1].first, r1[k + 1].first, r1[k].first, r0[k].second, r0[k + 1].second, r1[k + 1].second, r1[k].second)
        }
        return b.out()
    }

    /** the golden beer inside: its side (bottom still, top sloshing) and its surface */
    fun beer(): FloatArray {
        val b = B()
        val rT = RIM_R - WALL - 0.004f; val rB = BOTTOM_R - WALL - 0.004f
        val rL = rB + (rT - rB) * ((LEVEL - INNER_FLOOR) / (0.5f - INNER_FLOOR))
        val up = p(0f, 1f, 0f)
        for (i in 0 until SEG) {
            val a0 = ang(i); val a1 = ang(i + 1)
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            b.quad(p(rB * c0, INNER_FLOOR + 0.002f, rB * s0), p(rB * c1, INNER_FLOOR + 0.002f, rB * s1), p(rL * c1, LEVEL, rL * s1), p(rL * c0, LEVEL, rL * s0),
                p(c0, 0f, s0), p(c1, 0f, s1), p(c1, 0f, s1), p(c0, 0f, s0), 0f, 0f, 1f, 1f)
            b.tri(p(0f, LEVEL, 0f), p(rL * c0, LEVEL, rL * s0), p(rL * c1, LEVEL, rL * s1), up, up, up, 1f, 1f, 1f)
        }
        return b.out()
    }

    /** a lumpy head of foam that rises over the rim and spills a little over the edge */
    fun foam(): FloatArray {
        val b = B()
        val rings = 7; val rOut = RIM_R + 0.035f
        fun lump(r: Float, a: Float) = 0.022f * sin(5f * a + 1.3f) * sin(r * 17f) + 0.014f * sin(9f * a + r * 23f) + 0.01f * cos(13f * a)
        fun top(j: Int, a: Float): FloatArray {
            val r = rOut * j / rings
            val dome = 0.06f * (1f - (r / rOut) * (r / rOut))
            return p(r * cos(a), 0.535f + dome + lump(r, a) * (j.toFloat() / rings), r * sin(a))
        }
        val segA = SEG
        for (i in 0 until segA) {
            val a0 = ang(i); val a1 = ang(i + 1)
            for (j in 0 until rings) {
                val q0 = top(j, a0); val q1 = top(j, a1); val q2 = top(j + 1, a1); val q3 = top(j + 1, a0)
                // a normal that follows the dome and the lumps a little
                fun nn(q: FloatArray) = nrm(q[0] * 0.9f, 1f, q[2] * 0.9f)
                b.quad(q0, q1, q2, q3, nn(q0), nn(q1), nn(q2), nn(q3), 0.5f, 0.5f, 0.5f, 0.5f)
            }
            // the skirt: over the rim's edge, then down inside the glass to the beer
            val e0 = top(rings, a0); val e1 = top(rings, a1)
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            val lip0 = p(rOut * c0, 0.47f, rOut * s0); val lip1 = p(rOut * c1, 0.47f, rOut * s1)
            b.quad(e0, e1, lip1, lip0, nrm(c0, 0.4f, s0), nrm(c1, 0.4f, s1), nrm(c1, -0.2f, s1), nrm(c0, -0.2f, s0), 0.5f, 0.5f, 0.3f, 0.3f)
            val rIn = RIM_R - WALL - 0.006f
            val in0 = p(rIn * c0, LEVEL + 0.01f, rIn * s0); val in1 = p(rIn * c1, LEVEL + 0.01f, rIn * s1)
            val tip0 = p(rIn * c0, 0.49f, rIn * s0); val tip1 = p(rIn * c1, 0.49f, rIn * s1)
            b.quad(tip0, tip1, in1, in0, nrm(c0, 0f, s0), nrm(c1, 0f, s1), nrm(c1, 0f, s1), nrm(c0, 0f, s0), 0.5f, 0.5f, 1f, 1f)
        }
        return b.out()
    }

    /**
     * The ten wing types, one per round (founder round 5: "Each wing gives them a different speed or agility. So ten different
     * wings are needed."). Round 1 = the slowest (Moth) ... round 10 = the fastest and most agile (Hornet-jet).
     * Each: a forewing lobe and a hindwing lobe (reach, width in degrees, angle: 0 = straight out, + = toward the tail),
     * the stroke (degrees), the beats a second at rest, vein and film colours, size.
     */
    class WingType(val name: String, val fore: Float, val foreS: Float, val foreAt: Float, val hind: Float, val hindS: Float, val hindAt: Float,
                   val amp: Float, val beat: Float, val vein: FloatArray, val film: FloatArray, val size: Float)
    val WINGS = listOf(
        WingType("Moth", 1.00f, 36f, -18f, 0.66f, 26f, 48f, 42f, 4.5f, floatArrayOf(0.42f, 0.27f, 0.10f), floatArrayOf(0.92f, 0.96f, 1.0f), 0.85f),
        WingType("Butterfly", 1.10f, 34f, -25f, 0.90f, 30f, 40f, 50f, 3.5f, floatArrayOf(0.15f, 0.08f, 0.05f), floatArrayOf(1.0f, 0.78f, 0.45f), 0.9f),
        WingType("Lacewing", 1.15f, 14f, -10f, 1.00f, 12f, 14f, 40f, 6f, floatArrayOf(0.20f, 0.45f, 0.20f), floatArrayOf(0.85f, 1.0f, 0.85f), 0.85f),
        WingType("Bee", 0.75f, 16f, -12f, 0.50f, 14f, 22f, 35f, 9f, floatArrayOf(0.35f, 0.20f, 0.05f), floatArrayOf(1.0f, 0.88f, 0.6f), 0.8f),
        WingType("Cicada", 1.05f, 15f, -8f, 0.60f, 16f, 20f, 32f, 10f, floatArrayOf(0.05f, 0.05f, 0.04f), floatArrayOf(0.9f, 0.95f, 0.9f), 0.85f),
        WingType("Mayfly", 1.00f, 22f, -35f, 0.35f, 18f, 30f, 45f, 7f, floatArrayOf(0.30f, 0.30f, 0.32f), floatArrayOf(0.96f, 0.96f, 1.0f), 0.85f),
        WingType("Hummingbird", 1.00f, 10f, 5f, 0.0f, 10f, 40f, 60f, 14f, floatArrayOf(0.05f, 0.35f, 0.25f), floatArrayOf(0.55f, 1.0f, 0.75f), 0.8f),
        WingType("Swallow", 1.10f, 12f, 25f, 0.50f, 14f, 60f, 38f, 9f, floatArrayOf(0.10f, 0.12f, 0.30f), floatArrayOf(0.75f, 0.82f, 1.0f), 0.85f),
        WingType("Dragonfly", 1.20f, 8f, -6f, 1.15f, 8f, 12f, 30f, 12f, floatArrayOf(0.10f, 0.20f, 0.45f), floatArrayOf(0.7f, 0.88f, 1.0f), 0.9f),
        WingType("Hornet-jet", 0.55f, 12f, 20f, 0.40f, 10f, 40f, 25f, 20f, floatArrayOf(0.45f, 0.12f, 0.05f), floatArrayOf(1.0f, 0.7f, 0.55f), 0.8f))

    /** wing type [t] (0..9), flat in its own x-z plane: x = out from the hinge, z = toward the tail */
    fun wing(t: Int = 0): FloatArray {
        val wt = WINGS[t.coerceIn(0, WINGS.size - 1)]
        val b = B()
        val n = 48; val rings = 4
        fun g(x: Float, s: Float) = exp(-(x / s) * (x / s))
        fun reach(phi: Float) = max(wt.fore * g(phi - wt.foreAt, wt.foreS), wt.hind * g(phi - wt.hindAt, wt.hindS)) * 0.95f + 0.06f
        val up = p(0f, 1f, 0f)
        for (i in 0 until n) {
            val f0 = -85f + 170f * i / n; val f1 = -85f + 170f * (i + 1) / n
            val r0 = reach(f0); val r1 = reach(f1)
            val d0 = Math.toRadians(f0.toDouble()); val d1 = Math.toRadians(f1.toDouble())
            for (k in 0 until rings) {
                val a = k.toFloat() / rings; val bb = (k + 1).toFloat() / rings
                fun pt(r: Float, d: Double, t2: Float) = p((r * t2 * cos(d)).toFloat(), 0f, (r * t2 * sin(d)).toFloat())
                b.quad(pt(r0, d0, a), pt(r1, d1, a), pt(r1, d1, bb), pt(r0, d0, bb), up, up, up, up, a, a, bb, bb)
            }
        }
        return b.out()
    }
}

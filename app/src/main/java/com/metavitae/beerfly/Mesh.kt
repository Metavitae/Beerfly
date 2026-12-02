package com.metavitae.beerfly

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The beerfly's body: a classic dimpled glass beer mug 1 unit tall (drawn about 17 cm) with a thick base, a rounded rim
 * and a handle with a thumb rest; its golden beer; its foam head; and its ten kinds of wings. Made by assets/intro/mesh.js
 * (free, no outside model) into assets/mesh/ (one .bin file per part), which the app and the preview page both read.
 * Every vertex: x y z, normal x y z, and one extra number:
 * - glass: 1 = the outside (where it sweats), 0.6 = the handle, 0.2 = the underside, 0 = the inside
 * - beer and foam: how much it follows the slosh (0 = still, 1 = the surface)
 * - wings: how far out from the hinge (0 = hinge, 1 = the wing's edge), for the bend and the edge vein
 * Forward is -z, up is +y, the handle trails behind (+z), the wings come out of the sides (+x / -x).
 */
object Mesh {
    const val STRIDE = 7
    const val RIM_R = 0.40f          // glass top radius
    const val LEVEL = 0.27f          // the beer's surface

    fun load(c: Context, name: String): FloatArray {
        val bytes = c.assets.open("mesh/$name.bin").use { it.readBytes() }
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(fb.remaining()).also { fb.get(it) }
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
}

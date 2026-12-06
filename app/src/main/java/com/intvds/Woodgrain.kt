package com.intvds

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.floor

/**
 * A dark walnut woodgrain, drawn in code (no image files), for menu backgrounds. The grain runs
 * sideways like the wood strip on a 1980 console. Kept low in contrast so text stays easy to read.
 */
object Woodgrain {
    private val cached = HashMap<Long, Bitmap>()

    /** The menu panel's size on the Thor's top screen. */
    const val MENU_W = 560
    const val MENU_H = 1080

    /** A board of the given size (made once per size, then reused). */
    @Synchronized fun bitmap(w: Int = MENU_W, h: Int = MENU_H): Bitmap =
        cached.getOrPut(w.toLong() shl 32 or h.toLong()) { make(w, h) }

    /** Builds one in the background, so it's ready when first shown. */
    fun warmUp(w: Int = MENU_W, h: Int = MENU_H, then: (Bitmap) -> Unit = {}) {
        Thread { then(bitmap(w, h)) }.start()
    }

    /**
     * Models a flat-sawn walnut board: a slice through a log whose growth rings are cylinders
     * around an axis running sideways. Where the slice dips towards the axis the rings show as
     * long arches (cathedral figure). Each ring is light early wood fading into a dark band of
     * late wood; ring widths vary year to year. Pores show as short dark streaks along the grain.
     */
    private fun make(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        val early = floatArrayOf(0x3B.toFloat(), 0x27.toFloat(), 0x17.toFloat())
        val late = floatArrayOf(0x17.toFloat(), 0x0E.toFloat(), 0x08.toFloat())
        val axisY = h * 0.62f
        for (y in 0 until h) for (x in 0 until w) {
            val fx = x.toFloat(); val fy = y.toFloat()
            // Wobble the wood a little so rings never run perfectly straight.
            val dy = fy - axisY + 40f * fbm(fx * 0.0016f, fy * 0.002f) - 20f
            // Depth of the cut below the board surface, drifting along the length.
            val depth = 120f + 0.11f * fx + 70f * fbm(fx * 0.0012f + 9f, fy * 0.0009f)
            val r = kotlin.math.sqrt(dy * dy + depth * depth)
            // Ring position, with uneven years (a function of radius only, so rings stay whole).
            val ring = r / 11f + 1.6f * fbm(r * 0.025f, 3.7f) + 0.25f * noise(fx * 0.03f, fy * 0.05f)
            val p = ring - floor(ring)
            val lateWood = smooth(0.45f, 0.88f, p) * (1f - smooth(0.93f, 1f, p))
            // Pores and fibres: fine streaks stretched along the grain.
            val pore = noise(fx * 0.06f, fy * 0.85f + 17f)
            val pores = ((pore - 0.62f) * 2.6f).coerceIn(0f, 1f)
            val fibre = noise(fx * 0.012f + 5f, fy * 0.45f)
            val broad = fbm(fx * 0.0018f + 21f, fy * 0.0022f)   // slow tone changes across the board
            var t = 0.78f - 0.5f * lateWood - 0.28f * pores - 0.12f * fibre + 0.35f * (broad - 0.5f)
            t = t.coerceIn(0f, 1f)
            val warm = 1f + 0.06f * (broad - 0.5f)               // a touch redder in the lighter areas
            px[y * w + x] = Color.rgb(
                ((late[0] + (early[0] - late[0]) * t) * warm).toInt().coerceIn(0, 255),
                (late[1] + (early[1] - late[1]) * t).toInt(),
                (late[2] + (early[2] - late[2]) * t).toInt(),
            )
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t)
    }

    private fun fbm(x: Float, y: Float): Float =
        (noise(x, y) * 0.57f + noise(x * 2.03f + 1.7f, y * 2.03f + 9.2f) * 0.29f + noise(x * 4.1f + 3.1f, y * 4.1f + 2.3f) * 0.14f)

    /** Smooth value noise in 0..1. */
    private fun noise(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val fx = x - xi; val fy = y - yi
        val u = fx * fx * (3 - 2 * fx); val v = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi); val b = hash(xi + 1, yi); val c = hash(xi, yi + 1); val d = hash(xi + 1, yi + 1)
        return (a + (b - a) * u) + ((c + (d - c) * u) - (a + (b - a) * u)) * v
    }

    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }
}

package com.intvds

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.floor
import kotlin.math.sin

/**
 * A dark walnut woodgrain, drawn in code (no image files), for menu backgrounds. The grain runs
 * sideways like the wood strip on a 1980 console. Kept low in contrast so text stays easy to read.
 */
object Woodgrain {
    private var cached: Bitmap? = null

    /** A 280x540 tile; shown stretched to the panel size (filtered, so it stays smooth). */
    @Synchronized fun bitmap(): Bitmap = cached ?: make(280, 540).also { cached = it }

    /** Builds it in the background at startup, so the first menu opens without a pause. */
    fun warmUp() { Thread { bitmap() }.start() }

    private fun make(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        val dark = floatArrayOf(0x1E.toFloat(), 0x14.toFloat(), 0x0C.toFloat())
        val light = floatArrayOf(0x34.toFloat(), 0x23.toFloat(), 0x15.toFloat())
        for (y in 0 until h) for (x in 0 until w) {
            // Grain lines along x, bent gently by slow noise and unevenly spaced, like walnut.
            val warp = 22f * noise(x * 0.0025f, y * 0.012f) + 3f * noise(x * 0.012f, y * 0.05f + 7f)
            val phase = (y + warp) * 0.23f + 5f * noise(x * 0.0015f + 3f, y * 0.03f)
            val ring = 0.5f + 0.5f * sin(phase)
            val band = ring * ring * ring * ring              // thin lighter streaks, wide dark spans
            val fibre = noise(x * 0.025f, y * 1.1f + 31f)     // long fine streaks running sideways
            val pore = noise(x * 0.06f + 5f, y * 2.3f)        // finer texture inside the streaks
            val broad = noise(x * 0.003f + 11f, y * 0.008f)    // slow light/dark variation
            val t = (0.1f + 0.3f * band + 0.3f * fibre * fibre + 0.12f * pore + 0.25f * broad).coerceIn(0f, 1f)
            px[y * w + x] = Color.rgb(
                (dark[0] + (light[0] - dark[0]) * t).toInt(),
                (dark[1] + (light[1] - dark[1]) * t).toInt(),
                (dark[2] + (light[2] - dark[2]) * t).toInt(),
            )
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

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

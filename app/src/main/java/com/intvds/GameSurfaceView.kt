package com.intvds

import android.content.Context
import android.view.SurfaceView

/**
 * The game picture, centred in its parent, sized by [mode]:
 *  - FILL: the core's 352x224 frame with square pixels (about 1.57:1), as big as fits.
 *  - TV: 4:3, the shape the picture had on a television, as big as fits.
 *  - INTEGER: the largest whole-number multiple of 352x224 that fits, so every pixel is
 *    the same size.
 */
class GameSurfaceView(context: Context) : SurfaceView(context) {
    enum class Mode(val label: String) { FILL("Fill"), TV("4:3"), INTEGER("Integer") }

    var mode = Mode.FILL
        set(m) { if (field != m) { field = m; requestLayout() } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (mode == Mode.INTEGER) {
            val s = minOf(w / FRAME_W, h / FRAME_H).coerceAtLeast(1)
            setMeasuredDimension(FRAME_W * s, FRAME_H * s)
            return
        }
        val aspect = if (mode == Mode.TV) 4f / 3f else FRAME_W.toFloat() / FRAME_H
        var outW = w
        var outH = (w / aspect).toInt()
        if (outH > h) { outH = h; outW = (h * aspect).toInt() }
        setMeasuredDimension(outW, outH)
    }

    companion object {
        const val FRAME_W = 352
        const val FRAME_H = 224
    }
}

package com.intvds

import android.content.Context
import android.view.SurfaceView

/** SurfaceView that keeps the core's 352x224 aspect ratio, centred in its parent. */
class GameSurfaceView(context: Context) : SurfaceView(context) {
    var aspect = 352f / 224f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        var outW = w
        var outH = (w / aspect).toInt()
        if (outH > h) { outH = h; outW = (h * aspect).toInt() }
        setMeasuredDimension(outW, outH)
    }
}

package com.intvds

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * The highlight ring around the selected cover: gold at the top, white across the middle and
 * gold again at the bottom, tilted a little, so it reads as a shine on a gold frame.
 */
object Shine {
    val GOLD = Color.rgb(0xD9, 0xB4, 0x5A)

    /** A shader for a ring around [r]. */
    fun shader(r: RectF): Shader = LinearGradient(
        r.left + r.width() * 0.3f, r.top, r.left + r.width() * 0.7f, r.bottom,
        intArrayOf(GOLD, GOLD, Color.WHITE, GOLD, GOLD), floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f),
        Shader.TileMode.CLAMP
    )
}

/** [Shine] as a drawable: a rounded ring of [width] pixels inside its bounds, or nothing when off. */
class ShineRing(private val corner: Float, private val width: Float) : Drawable() {
    var on = false
        set(v) { if (field != v) { field = v; invalidateSelf() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width }
    private val r = RectF()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        r.set(bounds); r.inset(width / 2, width / 2)
        paint.shader = Shine.shader(r)
    }

    override fun draw(canvas: Canvas) {
        if (on) canvas.drawRoundRect(r, corner - width / 2, corner - width / 2, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

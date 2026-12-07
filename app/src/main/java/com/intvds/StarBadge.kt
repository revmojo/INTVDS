package com.intvds

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The favourite badge: a five-pointed star drawn as a shape (not a text glyph, so it sits exactly
 * in the middle) on a dark circle. [filled] false draws just the star's outline, for "not a favourite".
 */
class StarBadge(var filled: Boolean = true) : Drawable() {
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 0x1A, 0x12, 0x0B) }
    private val star = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        draw(canvas, b.exactCenterX(), b.exactCenterY(), min(b.width(), b.height()) / 2f)
    }

    /** Draws a badge of radius [r] centred on ([cx], [cy]) (for views that draw their own). */
    fun draw(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r, circle)
        val outer = r * 0.62f
        val inner = outer * 0.45f
        // The star's points reach higher than its dents go low; centre its height, not its middle.
        val top = -outer
        val bottom = outer * cos(Math.PI / 5).toFloat()
        val dy = -(top + bottom) / 2
        path.reset()
        for (i in 0 until 10) {
            val rr = if (i % 2 == 0) outer else inner
            val a = -Math.PI / 2 + i * Math.PI / 5
            val x = cx + rr * cos(a).toFloat()
            val y = cy + dy + rr * sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        if (filled) {
            star.style = Paint.Style.FILL_AND_STROKE; star.strokeWidth = r * 0.06f; star.color = Shine.GOLD
        } else {
            star.style = Paint.Style.STROKE; star.strokeWidth = r * 0.08f; star.color = Color.rgb(0xB5, 0xA4, 0x8E)
        }
        canvas.drawPath(path, star)
    }

    override fun setAlpha(alpha: Int) { circle.alpha = alpha; star.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { star.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

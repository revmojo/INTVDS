package com.intvds

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * The favourite badge: a heart drawn as a shape (not a text glyph, so it sits exactly in the
 * middle) on a dark circle. [filled] false draws just the heart's outline, for "not a favourite".
 */
class HeartBadge(var filled: Boolean = true) : Drawable() {
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 0x1A, 0x12, 0x0B) }
    private val heart = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val m = Matrix()
    private val box = RectF()

    /** A heart about 2 units wide, centred on its own bounding box. */
    private val unit = Path().apply {
        moveTo(0f, 0.85f)
        cubicTo(-0.55f, 0.45f, -1f, 0.1f, -1f, -0.35f)
        cubicTo(-1f, -0.78f, -0.38f, -1f, 0f, -0.55f)
        cubicTo(0.38f, -1f, 1f, -0.78f, 1f, -0.35f)
        cubicTo(1f, 0.1f, 0.55f, 0.45f, 0f, 0.85f)
        close()
        computeBounds(box, true)
        offset(-box.centerX(), -box.centerY())
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        draw(canvas, b.exactCenterX(), b.exactCenterY(), min(b.width(), b.height()) / 2f)
    }

    /** Draws a badge of radius [r] centred on ([cx], [cy]) (for views that draw their own). */
    fun draw(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r, circle)
        val s = r * 0.52f
        m.setScale(s, s); m.postTranslate(cx, cy)
        unit.transform(m, path)
        if (filled) {
            heart.style = Paint.Style.FILL; heart.color = Shine.GOLD
        } else {
            heart.style = Paint.Style.STROKE; heart.strokeWidth = r * 0.09f; heart.color = Color.rgb(0xB5, 0xA4, 0x8E)
        }
        canvas.drawPath(path, heart)
    }

    override fun setAlpha(alpha: Int) { circle.alpha = alpha; heart.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { heart.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

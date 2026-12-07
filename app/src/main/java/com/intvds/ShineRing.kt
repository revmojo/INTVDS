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

    /**
     * A shader for a ring around [r]. Normally the shine runs top to bottom; [horizontal] runs it
     * left to right instead, for wide rows and buttons. Either way it is tilted a little.
     */
    fun shader(r: RectF, horizontal: Boolean = false, flipped: Boolean = false): Shader = if (flipped) LinearGradient(
        // The opposite of the horizontal shine: white at the ends, gold in the middle, tilted the other way.
        r.left, r.centerY() + r.height() * 0.6f, r.right, r.centerY() - r.height() * 0.6f,
        intArrayOf(Color.WHITE, GOLD, GOLD, GOLD, Color.WHITE), floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f),
        Shader.TileMode.CLAMP
    ) else if (horizontal) LinearGradient(
        r.left, r.centerY() - r.height() * 0.6f, r.right, r.centerY() + r.height() * 0.6f,
        intArrayOf(GOLD, GOLD, Color.WHITE, GOLD, GOLD), floatArrayOf(0f, 0.12f, 0.5f, 0.88f, 1f),
        Shader.TileMode.CLAMP
    ) else LinearGradient(
        r.left + r.width() * 0.3f, r.top, r.left + r.width() * 0.7f, r.bottom,
        intArrayOf(GOLD, GOLD, Color.WHITE, GOLD, GOLD), floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f),
        Shader.TileMode.CLAMP
    )
}

/**
 * [Shine] as a drawable: a rounded ring of [width] pixels inside its bounds, filled with [fill],
 * or (when not [on]) just [offFill].
 */
class ShineRing(
    private val corner: Float,
    private val width: Float,
    private val horizontal: Boolean = false,
    fill: Int = Color.TRANSPARENT,
    offFill: Int = Color.TRANSPARENT,
) : Drawable() {
    var on = false
        set(v) { if (field != v) { field = v; invalidateSelf() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val offPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = offFill }
    private val r = RectF()
    private val outer = RectF()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        outer.set(bounds)
        r.set(bounds); r.inset(width / 2, width / 2)
        paint.shader = Shine.shader(r, horizontal)
    }

    override fun draw(canvas: Canvas) {
        val fp = if (on) fillPaint else offPaint
        if (fp.alpha > 0) canvas.drawRoundRect(outer, corner, corner, fp)
        if (on) canvas.drawRoundRect(r, corner - width / 2, corner - width / 2, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun onStateChange(state: IntArray): Boolean = false
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * A solid gold button face with [Shine] across it, left to right, and an optional [ring] pixels
 * wide (for focus) whose shine is tilted the other way, so the two cross.
 */
class ShineFill(private val corner: Float, private val ring: Float = 0f) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ring }
    private val r = RectF()
    private val inner = RectF()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        r.set(bounds)
        inner.set(bounds); inner.inset(ring / 2, ring / 2)
        paint.shader = Shine.shader(r, horizontal = true)
        ringPaint.shader = Shine.shader(inner, horizontal = true, flipped = true)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(r, corner, corner, paint)
        if (ring > 0f) canvas.drawRoundRect(inner, corner - ring / 2, corner - ring / 2, ringPaint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; ringPaint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

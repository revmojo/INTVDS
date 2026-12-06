package com.intvds

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView

/**
 * An ImageView whose picture has rounded corners. The corners follow the picture itself, not
 * the view, so a cover shown smaller than its view (FIT_CENTER) is still rounded.
 */
class RoundedImageView(context: Context) : ImageView(context) {
    /** Corner radius in pixels. */
    var radius = 0f
        set(r) { field = r; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shaderMatrix = Matrix()
    private val dst = RectF()

    override fun onDraw(canvas: Canvas) {
        val bmp = (drawable as? BitmapDrawable)?.bitmap
        if (bmp == null || radius <= 0f) { super.onDraw(canvas); return }
        // Where ImageView would draw the bitmap: its matrix, after the padding.
        shaderMatrix.set(imageMatrix)
        shaderMatrix.preScale(
            drawable.bounds.width().toFloat() / bmp.width,
            drawable.bounds.height().toFloat() / bmp.height
        )
        shaderMatrix.postTranslate(paddingLeft.toFloat(), paddingTop.toFloat())
        dst.set(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
        shaderMatrix.mapRect(dst)
        val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(shaderMatrix)
        paint.shader = shader
        canvas.drawRoundRect(dst, radius, radius, paint)
    }
}

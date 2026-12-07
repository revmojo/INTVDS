package com.intvds

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.animation.LinearInterpolator
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The bottom screen during setup: the app icon's disc, animated. The ring draws itself in, the
 * sixteen studs light up one by one and the two screens rise into place; after that the shine
 * sweeps across the gold and a light circles the studs, like a finger going round the disc.
 */
class IntroView(context: Context) : View(context) {
    private val u = Ui.sKeypad(context)

    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x08, 0x06, 0x05) }
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x14, 0x11, 0x0D) }
    private val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val goldFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = HeaderFont.get(context)
        color = Color.rgb(0xF1, 0xE7, 0xD6)
    }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.rgb(0xB5, 0xA4, 0x8E)
    }
    private val oval = RectF()
    private val rect = RectF()
    private val shineMatrix = Matrix()
    private var shader: Shader? = null

    /** Seconds since the view appeared. */
    private var t = 0f
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        var last = -1L
        addUpdateListener {
            val now = System.nanoTime()
            if (last >= 0) t += (now - last) / 1e9f
            last = now
            invalidate()
        }
    }

    init { setBackgroundColor(Color.BLACK) }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); t = 0f; clock.start() }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) * (1 - it) }
    private fun phase(start: Float, length: Float) = ease((t - start) / length)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height * 0.43f
        val r = min(width, height) * 0.3f
        val k = r / 118f   // the icon was drawn on a 118-unit disc

        // The shine: a gold-white-gold band that sweeps across every few seconds once the disc is in.
        if (shader == null) shader = LinearGradient(
            -r, -r, r, r,
            intArrayOf(Shine.GOLD, Shine.GOLD, Color.WHITE, Shine.GOLD, Shine.GOLD),
            floatArrayOf(0f, 0.38f, 0.5f, 0.62f, 1f), Shader.TileMode.CLAMP
        )
        val sweep = if (t < 2.2f) 0f else ((t - 2.2f) % 4f) / 4f       // 0..1 every 4 s
        val p = (sweep / 0.45f).coerceIn(0f, 1f)
        val off = (-2.2f + 4.4f * p * p * (3 - 2 * p)) * r              // glides past, then waits
        shineMatrix.setTranslate(cx + off * 0.7f, cy + off * 0.7f)
        shader!!.setLocalMatrix(shineMatrix)
        gold.shader = shader; goldFill.shader = shader

        // Disc and ring: the ring draws itself round in the first second.
        val ringIn = phase(0f, 1.1f)
        c.drawCircle(cx, cy, r * ease(t / 0.5f), dark)
        gold.strokeWidth = 12 * k
        oval.set(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(oval, -90f, 360f * ringIn, false, gold)
        gold.strokeWidth = 4 * k
        val ir = 84 * k
        oval.set(cx - ir, cy - ir, cx + ir, cy + ir)
        c.drawArc(oval, 90f, 360f * phase(0.3f, 1.1f), false, gold)

        // Studs: pop in one after another, then a light runs round them.
        val runner = if (t > 2.2f) ((t - 2.2f) * 6f) % 16f else -10f
        for (i in 0 until 16) {
            val a = Math.toRadians(i * 22.5 - 90)
            val x = cx + (101 * k * cos(a)).toFloat()
            val y = cy + (101 * k * sin(a)).toFloat()
            val s = phase(0.5f + i * 0.05f, 0.3f)
            val base = (if (i % 4 == 0) 6f else 3.5f) * k
            var d = kotlin.math.abs(i - runner); d = min(d, 16 - d)
            val lit = (1f - d / 2f).coerceIn(0f, 1f)
            if (lit > 0f) {
                glow.color = Color.argb((120 * lit).toInt(), 0xFF, 0xF2, 0xC8)
                c.drawCircle(x, y, base * 2.6f * s, glow)
            }
            c.drawCircle(x, y, base * s * (1f + 0.35f * lit), goldFill)
        }

        // The two screens rise into place.
        val rise = phase(1.0f, 0.8f)
        val lift = (1 - rise) * 30 * k
        gold.strokeWidth = 5 * k
        if (rise > 0f) {
            val a = (255 * rise).toInt()
            glass.alpha = a; gold.alpha = a
            rect.set(cx - 50 * k, cy - 58 * k + lift, cx + 50 * k, cy + lift)
            c.drawRoundRect(rect, 8 * k, 8 * k, glass); c.drawRoundRect(rect, 8 * k, 8 * k, gold)
            rect.set(cx - 40 * k, cy + 10 * k + lift * 1.6f, cx + 40 * k, cy + 60 * k + lift * 1.6f)
            c.drawRoundRect(rect, 8 * k, 8 * k, glass); c.drawRoundRect(rect, 8 * k, 8 * k, gold)
            glass.alpha = 255; gold.alpha = 255
        }

        // Name and a line underneath, fading in last.
        val words = phase(1.6f, 0.8f)
        title.textSize = 64 * u; title.alpha = (255 * words).toInt()
        c.drawText("INTVDS", cx, cy + r + 120 * u, title)
        sub.textSize = 30 * u; sub.alpha = (255 * words).toInt()
        c.drawText("Follow the steps on the top screen to get set up", cx, cy + r + 180 * u, sub)
    }
}

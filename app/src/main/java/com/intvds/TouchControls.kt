package com.intvds

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * The keypad, with an on-screen disc and action buttons either side of it when [touch] is on,
 * for single-screen devices without a game controller (see [SplitLayout]).
 *
 * In a wide area: disc | keypad | action buttons, in one row. In a tall one (a phone held
 * upright, a foldable's cover screen): the keypad on top and the disc and buttons in a row
 * below it, where the thumbs are.
 */
class ControlsPane(context: Context) : ViewGroup(context) {
    val keypad = KeypadView(context)
    private val disc = DiscView(context)
    private val actions = ActionButtonsView(context)

    var touch = false
        set(v) {
            if (field == v) return
            field = v
            disc.visibility = if (v) VISIBLE else GONE
            actions.visibility = if (v) VISIBLE else GONE
            if (!v) { Controller.setTouchDisc(null, null); Controller.setTouchActions(0) }
            requestLayout()
        }

    init {
        setBackgroundColor(Color.BLACK)
        addView(keypad); addView(disc); addView(actions)
        disc.visibility = GONE; actions.visibility = GONE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        if (!touch) { place(keypad, 0, 0, w, h); return }
        // Each side control is a square as tall as the area (wide layout); the keypad needs
        // about 1.1 times the height to stay usable.
        val side = min(h, (w * 0.27f).toInt())
        val keypadW = w - 2 * side
        if (keypadW >= h * 1.1f) {
            place(disc, 0, 0, side, h)
            place(keypad, side, 0, side + keypadW, h)
            place(actions, w - side, 0, w, h)
        } else {
            // Tall: keypad on top, controls below.
            val rowH = min((h * 0.42f).toInt(), w / 2)
            place(keypad, 0, 0, w, h - rowH)
            place(disc, 0, h - rowH, w / 2, h)
            place(actions, w / 2, h - rowH, w, h)
        }
    }

    private fun place(v: View, l: Int, t: Int, r: Int, b: Int) {
        if (v.visibility == GONE) return
        v.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
        v.layout(l, t, r, b)
    }
}

private val GOLD = Shine.GOLD
private val KEY_FILL = Color.rgb(0x2A, 0x1D, 0x12)
private val KEY_DOWN = Color.rgb(0x7A, 0x5A, 0x1E)
private val TEXT = Color.rgb(0xF1, 0xE2, 0xBF)

/**
 * The Intellivision's disc, on screen: press anywhere in it and the direction from the centre
 * is sent, like the real disc's 16 directions. The touch can slide round without lifting.
 * Touches that start outside the disc but inside this view count too, so it is easy to hit.
 */
class DiscView(context: Context) : View(context) {
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KEY_FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val stud = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x8A, 0x72, 0x45) }
    private val lit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GOLD }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0xFF, 0xD8, 0x6A) }
    private val oval = RectF()
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var pointer = -1
    private var tx = 0f
    private var ty = 0f
    /** Which of the 16 directions is pressed (0 = north, clockwise), or -1. */
    private var sector = -1

    init { isHapticFeedbackEnabled = true; contentDescription = "Disc" }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cx = w / 2f; cy = h / 2f
        radius = min(w, h) * 0.42f
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
        ring.strokeWidth = radius * 0.06f
        ring.shader = Shine.shader(oval)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(cx, cy, radius, face)
        canvas.drawCircle(cx, cy, radius - ring.strokeWidth / 2, ring)
        // Sixteen studs round the edge, as on the controller; the pressed one lights up.
        for (i in 0 until 16) {
            val a = Math.toRadians(i * 22.5 - 90).toFloat()
            val r = radius * 0.78f
            canvas.drawCircle(cx + r * cos(a), cy + r * sin(a), radius * if (i % 4 == 0) 0.07f else 0.045f, if (i == sector) lit else stud)
        }
        canvas.drawCircle(cx, cy, radius * 0.12f, stud)
        if (pointer >= 0) canvas.drawCircle(tx, ty, radius * 0.2f, thumb)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (pointer < 0) { pointer = e.getPointerId(e.actionIndex); move(e.getX(e.actionIndex), e.getY(e.actionIndex)) }
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(pointer)
                if (i >= 0) move(e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == pointer) release()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private fun move(x: Float, y: Float) {
        tx = x; ty = y
        val dx = x - cx
        val dy = y - cy
        val d = hypot(dx, dy)
        if (d < radius * 0.18f) {
            // The middle of the disc is a dead spot.
            if (sector >= 0) { sector = -1; Controller.setTouchDisc(null, null) }
        } else {
            Controller.setTouchDisc(dx / d, dy / d)
            val s = Math.floorMod(Math.round((Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())) / 22.5).toFloat()), 16)
            if (s != sector) { sector = s; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        }
        invalidate()
    }

    private fun release() {
        pointer = -1; sector = -1
        Controller.setTouchDisc(null, null)
        invalidate()
    }
}

/**
 * The controller's three action buttons, on screen: the top button above, the left and right
 * ones below. Several can be held at once.
 */
class ActionButtonsView(context: Context) : View(context) {
    private class Button(val label: String, val bit: Int) { val r = RectF(); val hit = RectF(); var shine: android.graphics.Shader? = null }
    private val buttons = listOf(
        Button("TOP", Controller.ACTION_TOP),
        Button("LEFT", Controller.ACTION_LEFT),
        Button("RIGHT", Controller.ACTION_RIGHT),
    )
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KEY_FILL }
    private val down = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KEY_DOWN }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 0xFF, 0xD8, 0x6A) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT; textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val pointers = HashMap<Int, Button>()
    private var bits = 0

    init { isHapticFeedbackEnabled = true; contentDescription = "Action buttons" }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // A triangle of round buttons, as big as fit.
        val d = min(w / 2.2f, h / 2.3f)
        val r = d / 2f
        val cx = w / 2f
        val cy = h / 2f
        val gap = d * 0.1f
        fun set(b: Button, x: Float, y: Float) {
            b.r.set(x - r, y - r, x + r, y + r)
        }
        set(buttons[0], cx, cy - r - gap / 2)
        set(buttons[1], cx - r - gap / 2, cy + r + gap / 2 - d * 0.1f)
        set(buttons[2], cx + r + gap / 2, cy + r + gap / 2 - d * 0.1f)
        // Touch areas split the view between the three, so a thumb can't fall between them.
        val split = buttons[0].r.bottom - d * 0.1f
        buttons[0].hit.set(0f, 0f, w.toFloat(), split)
        buttons[1].hit.set(0f, split, cx, h.toFloat())
        buttons[2].hit.set(cx, split, w.toFloat(), h.toFloat())
        ring.strokeWidth = d * 0.035f
        text.textSize = d * 0.17f
        for (b in buttons) b.shine = Shine.shader(b.r)
    }

    override fun onDraw(canvas: Canvas) {
        for (b in buttons) {
            val on = bits and b.bit != 0
            val r = b.r.width() / 2
            canvas.drawCircle(b.r.centerX(), b.r.centerY(), r, if (on) down else fill)
            if (on) canvas.drawCircle(b.r.centerX(), b.r.centerY(), r, glow)
            ring.shader = b.shine
            canvas.drawCircle(b.r.centerX(), b.r.centerY(), r - ring.strokeWidth / 2, ring)
            canvas.drawText(b.label, b.r.centerX(), b.r.centerY() - (text.descent() + text.ascent()) / 2, text)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                buttonAt(e.getX(i), e.getY(i))?.let { pointers[e.getPointerId(i)] = it }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i)
                if (pointers.containsKey(id)) buttonAt(e.getX(i), e.getY(i))?.let { pointers[id] = it }
            }
            MotionEvent.ACTION_POINTER_UP -> pointers.remove(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pointers.clear()
        }
        val now = pointers.values.fold(0) { acc, b -> acc or b.bit }
        if (now != bits) {
            if (now and bits.inv() != 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            bits = now
            Controller.setTouchActions(now)
            invalidate()
        }
        return true
    }

    private fun buttonAt(x: Float, y: Float) = buttons.firstOrNull { it.hit.contains(x, y) }
}

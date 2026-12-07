package com.intvds

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The settings menu: a panel that slides in from the left over the top screen, opened with
 * the handheld's Back button. Works by touch and by gamepad from either screen: the d-pad
 * moves the highlight, A picks, B or Back closes. Key handling is done here rather than by
 * view focus, because keys can arrive forwarded from the bottom screen's window.
 */
class SettingsDrawer(context: Context) : FrameLayout(context) {

    class Item(val label: String, val action: () -> Unit)

    /** Thor-sized pixels scaled to this screen (see [Ui]). */
    private val u = Ui.s(context)
    private fun d(px: Int) = Math.round(px * u)
    private val PANEL_W = d(560)
    private val ROW_H = d(80)
    private val CORNER = d(36)

    var isOpen = false
        private set
    var onClosed: () -> Unit = {}

    private val scrim = View(context).apply {
        setBackgroundColor(Color.argb(215, 0, 0, 0))   // dark over any picture, bright or not
        setOnClickListener { close() }
        // Being clickable made it focusable, and once a key moved focus onto it Android drew its
        // light focus highlight over the whole shade, turning it grey instead of dark.
        isFocusable = false
        defaultFocusHighlightEnabled = false
    }
    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = android.graphics.drawable.BitmapDrawable(resources, Woodgrain.bitmap()).apply { isFilterBitmap = true }
        setPadding(d(36), d(48), d(36), d(36))
        isClickable = true   // touches on the panel don't fall through to the scrim
        // Same as the scrim: clickable made it focusable, and with focus Android washed the
        // whole wood panel grey. Keys reach the drawer through onKey, not view focus.
        isFocusable = false
        defaultFocusHighlightEnabled = false
        elevation = 24f
        // Rounded top-right and bottom-right corners (the outline runs past the left edge so
        // those corners stay square); the shadow follows the same shape.
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(-CORNER, 0, view.width, view.height, CORNER.toFloat())
            }
        }
        clipToOutline = true
    }
    private val rows = ArrayList<TextView>()
    private var items: List<Item> = emptyList()
    private var index = 0

    init {
        visibility = GONE
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(panel, LayoutParams(PANEL_W, LayoutParams.MATCH_PARENT, Gravity.START))
    }

    fun open(title: String, subtitle: String?, items: List<Item>) {
        this.items = items
        index = 0
        panel.removeAllViews()
        rows.clear()
        panel.addView(TextView(context).apply {
            text = title
            textSize = 22f
            typeface = HeaderFont.get(context)
            setTextColor(CREAM)
        })
        if (subtitle != null) panel.addView(TextView(context).apply {
            text = subtitle
            textSize = 16f
            setTextColor(MUTED)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, d(6), 0, 0)
        })
        panel.addView(View(context), LinearLayout.LayoutParams(1, 36))
        items.forEachIndexed { i, item ->
            val row = TextView(context).apply {
                text = item.label
                textSize = 22f
                setTextColor(CREAM)
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(d(28), 0, d(28), 0)
                setOnClickListener { pick(i) }
                isFocusable = false
                defaultFocusHighlightEnabled = false
            }
            rows += row
            panel.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ROW_H).apply { bottomMargin = d(6) })
        }
        highlight()

        isOpen = true
        visibility = VISIBLE
        bringToFront()
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(ANIM_MS).start()
        panel.translationX = -PANEL_W.toFloat()
        panel.animate().translationX(0f).setDuration(ANIM_MS).start()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        scrim.animate().alpha(0f).setDuration(ANIM_MS).start()
        panel.animate().translationX(-PANEL_W.toFloat()).setDuration(ANIM_MS)
            .withEndAction { if (!isOpen) visibility = GONE }.start()
        onClosed()
    }

    /** Hides it at once, without animating or calling [onClosed]. */
    fun dismissNow() {
        isOpen = false
        visibility = GONE
    }

    /** Gamepad / keyboard while open. Every key is consumed so none reaches the game. */
    fun handleKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP
        // The d-pad moves on key down (and repeats). Some windows on the Thor never see the
        // down of a d-pad press (it is eaten before it reaches us), so an up with no matching
        // down moves too.
        val dpadMove = (down) || (up && event.keyCode != lastDown)
        if (down) lastDown = event.keyCode else if (up && lastDown == event.keyCode) lastDown = 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (dpadMove) move(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (dpadMove) move(1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (up) pick(index)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (up) close()
        }
        return true
    }
    private var lastDown = 0

    private fun move(d: Int) {
        if (items.isEmpty()) return
        index = (index + d).coerceIn(0, items.size - 1)
        highlight()
    }

    private fun pick(i: Int) {
        val item = items.getOrNull(i) ?: return
        index = i
        highlight()
        item.action()
    }

    private fun highlight() {
        rows.forEachIndexed { i, row ->
            row.background = ShineRing(14f, 5f, horizontal = true, fill = SELECTED).also { it.on = i == index }
        }
    }

    companion object {

        private const val ANIM_MS = 180L
        private val PANEL = Color.rgb(0x26, 0x1A, 0x11)
        private val SELECTED = Color.rgb(0x3A, 0x26, 0x16)
        private val GOLD = Color.rgb(0xD9, 0xB4, 0x5A)
        private val CREAM = Color.rgb(0xF1, 0xE7, 0xD6)
        private val MUTED = Color.rgb(0xB5, 0xA4, 0x8E)
    }
}

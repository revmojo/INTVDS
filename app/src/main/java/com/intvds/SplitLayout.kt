package com.intvds

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.util.Size
import android.view.View
import android.view.ViewGroup
import androidx.window.layout.FoldingFeature

/**
 * One window split in two, for single-screen devices: the game in [main], the keypad in [pane].
 *
 * On a foldable half-open in tabletop posture (the hinge across the screen) the game takes the
 * top half and the keypad the bottom one, like the AYN Thor's two screens. Half-open like a
 * book (the hinge down the middle), the game is on the left and the keypad on the right. Flat,
 * folded to the cover screen, or on any other single-screen device, the split follows the
 * window's shape: the game above the keypad unless the window is very wide, then beside it.
 * The split moves live as the device is folded, unfolded or turned.
 */
class SplitLayout(context: Context, val main: View, val pane: View) : ViewGroup(context) {

    /** The hinge, from Jetpack WindowManager, or null when there isn't one in this window. */
    var fold: FoldingFeature? = null
        set(f) { field = f; requestLayout() }

    /** Called after the game and keypad areas change size. */
    var onAreasChanged: (() -> Unit)? = null

    private val mainRect = Rect()
    private val paneRect = Rect()
    private val where = IntArray(2)

    /** How the window is split right now, for the log. */
    var mode = ""
        private set

    init {
        setBackgroundColor(Color.BLACK)
        addView(main); addView(pane)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        split(w, h)
        main.measure(exactly(mainRect.width()), exactly(mainRect.height()))
        pane.measure(exactly(paneRect.width()), exactly(paneRect.height()))
    }

    private fun exactly(n: Int) = MeasureSpec.makeMeasureSpec(n.coerceAtLeast(0), MeasureSpec.EXACTLY)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        main.layout(mainRect.left, mainRect.top, mainRect.right, mainRect.bottom)
        pane.layout(paneRect.left, paneRect.top, paneRect.right, paneRect.bottom)
        val game = Size(mainRect.width(), mainRect.height())
        val keys = Size(paneRect.width(), paneRect.height())
        if (game != Ui.gameArea || keys != Ui.keypadArea) {
            Ui.gameArea = game
            Ui.keypadArea = keys
            android.util.Log.i("INTVDS", "split: $mode, game ${game.width}x${game.height}, keypad ${keys.width}x${keys.height}")
            post { onAreasChanged?.invoke() }
        }
    }

    private fun split(w: Int, h: Int) {
        val f = fold
        // The hinge in this view's coordinates (the window may not start at the screen's corner).
        val hinge = f?.bounds?.let { Rect(it) }?.also {
            getLocationInWindow(where)
            it.offset(-where[0], -where[1])
        }
        // Half-open, or a real gap between two panels (a dual-panel phone); a flat foldable's
        // hinge doesn't divide the screen, so it is ignored unless it runs across.
        val halfOpen = f != null && (f.state == FoldingFeature.State.HALF_OPENED ||
            (f.isSeparating && f.occlusionType == FoldingFeature.OcclusionType.FULL))
        when {
            hinge != null && f!!.orientation == FoldingFeature.Orientation.HORIZONTAL &&
                (halfOpen || hinge.centerY() in h / 4..h * 3 / 4) -> {
                // Tabletop (or flat with the hinge across): game above the hinge, keypad below.
                mode = if (halfOpen) "tabletop" else "flat, hinge across"
                mainRect.set(0, 0, w, hinge.top.coerceIn(0, h))
                paneRect.set(0, hinge.bottom.coerceIn(0, h), w, h)
            }
            hinge != null && halfOpen -> {
                // Book: game left of the hinge, keypad right.
                mode = "book"
                mainRect.set(0, 0, hinge.left.coerceIn(0, w), h)
                paneRect.set(hinge.right.coerceIn(0, w), 0, w, h)
            }
            w >= h * 1.6f -> {
                // A wide window (a phone on its side): the game as big as fits, the keypad beside it.
                mode = "side by side"
                val gameW = minOf((h * ASPECT).toInt(), (w * 0.62f).toInt())
                mainRect.set(0, 0, gameW, h)
                paneRect.set(gameW, 0, w, h)
            }
            else -> {
                // Square or tall: the game across the top, the keypad below.
                mode = "stacked"
                val gameH = minOf((w / ASPECT).toInt(), (h * 0.6f).toInt())
                mainRect.set(0, 0, w, gameH)
                paneRect.set(0, gameH, w, h)
            }
        }
    }

    private companion object {
        /** The game picture's shape (352x224). */
        const val ASPECT = 352f / 224f
    }
}

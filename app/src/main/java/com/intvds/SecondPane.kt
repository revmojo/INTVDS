package com.intvds

import android.content.Context
import android.widget.FrameLayout

/**
 * What the second screen shows: during setup the animated logo, during a game the keypad, in
 * the library the selected game's cover and name. On a dual-screen device it fills the bottom
 * display ([BottomScreen]); on a single-screen one it is the keypad half of the window
 * ([SplitLayout]), where [touchControls] can add an on-screen disc and action buttons.
 */
class SecondPane(private val game: GameActivity, context: Context) : FrameLayout(context) {

    private var controls: ControlsPane? = null
    private var info: GameInfoView? = null
    private var intro: IntroView? = null

    /** Show the on-screen disc and action buttons beside the keypad during a game. */
    var touchControls = false
        set(v) { field = v; controls?.touch = v }

    private fun show(v: android.view.View) {
        removeAllViews()
        addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Matches this screen to what the game screen is doing. */
    fun refresh() {
        if (game.inSetup) {
            if (intro == null) {
                controls = null; info = null
                intro = IntroView(context).also { show(it) }
            }
        } else if (game.inGame) {
            if (controls == null) {
                info = null; intro = null
                controls = ControlsPane(context).also {
                    show(it)
                    it.keypad.setOverlays(game.currentOverlays)
                    it.touch = touchControls
                }
            }
        } else {
            if (info == null) {
                controls = null; intro = null
                info = GameInfoView(context, { game.playSelected() }, { game.toggleFavorite() }).also { show(it) }
            }
            info?.show(game.selectedName, game.selectedArt, game.selectedInfo, game.selectedScreens, game.selectedHasManual, game.selectedDescription, game.selectedIsFavorite)
        }
    }

    /**
     * The area changed size (a foldable was folded or unfolded). The game info is laid out for
     * one size when it is made, so it is made again.
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (Ui.keypadArea != null && w > 0 && info != null && !info!!.zoomed) post { info = null; refresh() }
    }

    /** A cover or screenshot is open full-screen in the library. */
    val zoomed get() = info?.zoomed == true
    fun closeZoom() { info?.closeZoom() }
}

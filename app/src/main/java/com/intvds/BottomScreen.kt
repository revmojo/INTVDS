package com.intvds

import android.app.Presentation
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * Bottom display ("Screen-2"). During a game: the 12-key keypad. In the library: the selected
 * game's cover and name. It stays up the whole time the app is in front, so the bottom screen
 * (and gamepad focus, which follows the last-touched screen) never falls back to another app.
 *
 * This is a Presentation window owned by [GameActivity], not an Activity of its own: the Thor
 * plays any app with an activity on the bottom screen at the separate "bottom screen" volume
 * (which can be very low), and that silenced the game. A Presentation keeps the app a
 * top-screen app, so the game uses the normal media volume.
 */
class BottomScreen(private val game: GameActivity, display: Display) : Presentation(game, display) {

    private var keypad: KeypadView? = null
    private var info: GameInfoView? = null
    private var intro: IntroView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        window?.decorView
        window?.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** Matches the bottom screen to what the top screen is doing. */
    fun refresh() {
        if (game.inSetup) {
            if (intro == null) {
                keypad = null; info = null
                intro = IntroView(context).also { setContentView(it) }
            }
        } else if (game.inGame) {
            if (keypad == null) {
                info = null; intro = null
                keypad = KeypadView(context).also { setContentView(it); it.setOverlays(game.currentOverlays) }
            }
        } else {
            if (info == null) {
                keypad = null; intro = null
                info = GameInfoView(context, { game.playSelected() }, { game.toggleFavorite() }).also { setContentView(it) }
            }
            info?.show(game.selectedName, game.selectedArt, game.selectedInfo, game.selectedScreens, game.selectedHasManual, game.selectedDescription, game.selectedIsFavorite)
        }
    }

    /** A cover or screenshot is open full-screen in the library. */
    val zoomed get() = info?.zoomed == true
    fun closeZoom() { info?.closeZoom() }

    override fun onStop() {
        super.onStop()
        Controller.setKeypad(-1)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Back and the open settings menu are handled by the top screen.
        if (game.menuOpen || game.manualOpen || event.keyCode == KeyEvent.KEYCODE_BACK) return game.dispatchKeyEvent(event)
        // Gamepad focus follows the last-touched screen on the Thor, so forward pad input from here too.
        if (game.inGame) return Controller.handleKey(event) || super.dispatchKeyEvent(event)
        // Library: the top screen handles d-pad / A / B, whichever screen has focus.
        return game.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (game.inGame && !game.menuOpen && !game.manualOpen && Controller.handleMotion(event)) || super.dispatchGenericMotionEvent(event)

    @Deprecated("Back opens the settings menu")
    override fun onBackPressed() = game.toggleMenu()
}

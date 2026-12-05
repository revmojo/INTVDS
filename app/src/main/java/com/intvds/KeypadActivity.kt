package com.intvds

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import java.lang.ref.WeakReference

/**
 * Bottom display ("Screen-2"). During a game: the 12-key keypad. In the library: the selected
 * game's cover and name. It stays up the whole time the app is open, so the bottom screen (and
 * gamepad focus, which follows the last-touched screen) never falls back to another app.
 */
class KeypadActivity : Activity() {

    private var keypad: KeypadView? = null
    private var info: GameInfoView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refresh()
    }

    /** Matches the bottom screen to what the top screen is doing. */
    fun refresh() {
        val game = GameActivity.current?.get()
        if (game?.inGame == true) {
            if (keypad == null) {
                info = null
                keypad = KeypadView(this).also { setContentView(it) }
            }
        } else {
            if (info == null) {
                keypad = null
                info = GameInfoView(this) { GameActivity.current?.get()?.playSelected() }.also { setContentView(it) }
            }
            info?.show(game?.selectedName, game?.selectedArt)
        }
    }

    override fun onResume() {
        super.onResume()
        window.decorView
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Controller.setKeypad(-1)
        if (current?.get() === this) current = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val game = GameActivity.current?.get()
        // Gamepad focus follows the last-touched screen on the Thor, so forward pad input from here too.
        if (game?.inGame == true) return Controller.handleKey(event) || super.dispatchKeyEvent(event)
        // Library: the top screen's grid handles d-pad / A / B, whichever screen has focus.
        if (game != null && event.keyCode != KeyEvent.KEYCODE_BACK) return game.dispatchKeyEvent(event)
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (GameActivity.current?.get()?.inGame == true && Controller.handleMotion(event)) ||
            super.dispatchGenericMotionEvent(event)

    // Back: leaves the game for the library, or leaves the app from the library.
    @Deprecated("Back exits the game")
    override fun onBackPressed() {
        GameActivity.current?.get()?.exitGame() ?: finish()
    }

    companion object {
        var current: WeakReference<KeypadActivity>? = null
    }
}

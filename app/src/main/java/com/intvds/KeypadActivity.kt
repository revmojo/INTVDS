package com.intvds

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import java.lang.ref.WeakReference

/** Bottom display ("Screen-2"): the 12-key keypad. */
class KeypadActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(KeypadView(this))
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

    // Gamepad focus follows the last-touched screen on the Thor, so forward pad input from here too.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        Controller.handleKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        Controller.handleMotion(event) || super.dispatchGenericMotionEvent(event)

    // GUESS: Back on either screen exits the game (and closes this keypad with it).
    @Deprecated("Back exits the game")
    override fun onBackPressed() {
        GameActivity.current?.get()?.exitGame() ?: finish()
    }

    companion object {
        var current: WeakReference<KeypadActivity>? = null
    }
}

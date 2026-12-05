package com.intvds

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * The one shared hand-controller state. Both Activities feed it: the Thor
 * sends gamepad events to whichever screen was touched last, so the game
 * screen and the keypad screen both forward their key/motion events here.
 */
object Controller {
    // libretro joypad ids (libretro.h)
    private const val B = 0; private const val Y = 1; private const val SELECT = 2; private const val START = 3
    private const val UP = 4; private const val DOWN = 5; private const val LEFT = 6; private const val RIGHT = 7
    private const val A = 8; private const val X = 9; private const val L2 = 12; private const val R2 = 13
    private const val L3 = 14; private const val R3 = 15

    /** Which hand controller you hold: libretro port 0 ("P1", right controller) or 1 ("P2"). */
    @Volatile var player = 0
        private set

    private var keyBits = 0      // from gamepad buttons
    private var hatBits = 0      // from the d-pad hat axes
    private var touchBits = 0    // from on-screen buttons (pause)
    private var lx = 0
    private var ly = 0
    private var keypad = -1

    var listener: (() -> Unit)? = null

    @Synchronized fun setPlayer(p: Int) {
        if (p == player) return
        Native.setPad(player, 0, 0, 0)
        main.removeCallbacks(delayedRelease)
        Native.setKeypad(player, -1)
        player = p
        push()
        listener?.invoke()
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var pressedAt = 0L
    private val delayedRelease = Runnable { synchronized(this) { if (keypad < 0) Native.setKeypad(player, -1) } }

    /**
     * The core samples the keypad once per frame, so a tap shorter than a frame could be missed.
     * GUESS: hold every press for at least 50 ms (3 frames).
     */
    @Synchronized fun setKeypad(index: Int) {
        keypad = index
        main.removeCallbacks(delayedRelease)
        if (index >= 0) {
            pressedAt = android.os.SystemClock.uptimeMillis()
            Native.setKeypad(player, index)
        } else {
            val held = android.os.SystemClock.uptimeMillis() - pressedAt
            if (held >= MIN_HOLD_MS) Native.setKeypad(player, -1)
            else main.postDelayed(delayedRelease, MIN_HOLD_MS - held)
        }
    }

    private const val MIN_HOLD_MS = 50L

    @Synchronized fun setTouchPause(down: Boolean) {
        touchBits = if (down) 1 shl START else 0
        push()
    }

    // GUESS: Android/Xbox face-button names -> Intellivision buttons. South (A) = right action,
    // east (B) = left action, west (X) = top action, north (Y) = repeat last keypad key.
    private fun bitFor(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> UP
        KeyEvent.KEYCODE_DPAD_DOWN -> DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
        KeyEvent.KEYCODE_BUTTON_A -> B          // libretro B = Right Action Button
        KeyEvent.KEYCODE_BUTTON_B -> A          // libretro A = Left Action Button
        KeyEvent.KEYCODE_BUTTON_X -> Y          // libretro Y = Top Action Button
        KeyEvent.KEYCODE_BUTTON_Y -> X          // libretro X = last keypad key
        KeyEvent.KEYCODE_BUTTON_START -> START  // FreeIntv pause
        KeyEvent.KEYCODE_BUTTON_SELECT -> SELECT // swap left/right controllers
        KeyEvent.KEYCODE_BUTTON_L2 -> L2        // keypad Clear
        KeyEvent.KEYCODE_BUTTON_R2 -> R2        // keypad Enter
        KeyEvent.KEYCODE_BUTTON_THUMBL -> L3    // keypad 0
        KeyEvent.KEYCODE_BUTTON_THUMBR -> R3    // keypad 5
        else -> -1
    }

    /** Returns true if the event was a controller key we handled. */
    @Synchronized fun handleKey(e: KeyEvent): Boolean {
        if (!isPad(e.source)) return false
        val bit = bitFor(e.keyCode)
        if (bit < 0) {
            // Swallow L1/R1 so FreeIntv's mini keypad popup never shows; the real keypad is below.
            return e.keyCode == KeyEvent.KEYCODE_BUTTON_L1 || e.keyCode == KeyEvent.KEYCODE_BUTTON_R1
        }
        when (e.action) {
            KeyEvent.ACTION_DOWN -> keyBits = keyBits or (1 shl bit)
            KeyEvent.ACTION_UP -> keyBits = keyBits and (1 shl bit).inv()
        }
        push()
        return true
    }

    @Synchronized fun handleMotion(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_MOVE || !isPad(e.source)) return false
        lx = (e.getAxisValue(MotionEvent.AXIS_X) * 32767f).toInt()
        ly = (e.getAxisValue(MotionEvent.AXIS_Y) * 32767f).toInt()
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        hatBits = (if (hx < -0.5f) 1 shl LEFT else 0) or (if (hx > 0.5f) 1 shl RIGHT else 0) or
            (if (hy < -0.5f) 1 shl UP else 0) or (if (hy > 0.5f) 1 shl DOWN else 0)
        push()
        return true
    }

    /** Clears held buttons, e.g. when the game loses the screen. */
    @Synchronized fun releaseAll() {
        keyBits = 0; hatBits = 0; touchBits = 0; lx = 0; ly = 0; keypad = -1
        main.removeCallbacks(delayedRelease)
        Native.setKeypad(player, -1)
        push()
    }

    private fun push() = Native.setPad(player, keyBits or hatBits or touchBits, lx, ly)

    private fun isPad(source: Int) =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            source and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD
}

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
    private var actionBits = 0   // from the on-screen action buttons (single-screen devices)
    private var lx = 0
    private var ly = 0
    private var discX = 0        // from the on-screen disc, -32767..32767
    private var discY = 0
    private var discDown = false
    private var keypad = -1

    var listener: (() -> Unit)? = null

    @Synchronized fun setPlayer(p: Int) {
        if (p == player) return
        Native.setPad(player, 0, 0, 0)
        main.removeCallbacks(delayedRelease); main.removeCallbacks(delayedPress); pendingPress = -1
        send(-1)
        player = p
        push()
        listener?.invoke()
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var pressedAt = 0L
    private var sentKey = -1         // what the core currently sees (-1 = no key)
    private var pendingPress = -1    // a press waiting out a short release gap
    private val delayedRelease = Runnable { synchronized(this) { if (keypad < 0) send(-1) } }
    private val delayedPress = Runnable { synchronized(this) { if (pendingPress >= 0 && keypad == pendingPress) press(pendingPress); pendingPress = -1 } }

    /**
     * Games read the keypad through their own debounce: Night Stalker ignores a key that is down
     * for fewer than about 8 frames (tested in the desktop harness, 2026-12-07). A finger tap on
     * glass is often shorter than that, so every press is held for at least MIN_HOLD_MS.
     * If a new tap of the same key arrives while the previous one is still being held out, the
     * core needs to see a release in between, or the game treats both taps as one long press.
     */
    @Synchronized fun setKeypad(index: Int) {
        keypad = index
        main.removeCallbacks(delayedRelease)
        main.removeCallbacks(delayedPress)
        pendingPress = -1
        if (index >= 0) {
            if (sentKey == index) {
                // Still held out from the last tap: release, then press again after a short gap.
                send(-1)
                pendingPress = index
                main.postDelayed(delayedPress, RELEASE_GAP_MS)
            } else press(index)
        } else {
            val held = android.os.SystemClock.uptimeMillis() - pressedAt
            if (sentKey < 0 || held >= MIN_HOLD_MS) send(-1)
            else main.postDelayed(delayedRelease, MIN_HOLD_MS - held)
        }
    }

    private fun press(index: Int) {
        pressedAt = android.os.SystemClock.uptimeMillis()
        send(index)
    }

    private fun send(index: Int) {
        sentKey = index
        Native.setKeypad(player, index)
    }

    private const val MIN_HOLD_MS = 150L    // about 9 frames
    private const val RELEASE_GAP_MS = 50L  // about 3 frames; games needed only 1 in testing

    @Synchronized fun setTouchPause(down: Boolean) {
        touchBits = if (down) 1 shl START else 0
        push()
    }

    /** The on-screen action buttons. */
    const val ACTION_TOP = 1 shl Y      // libretro Y = Top Action Button
    const val ACTION_LEFT = 1 shl A     // libretro A = Left Action Button
    const val ACTION_RIGHT = 1 shl B    // libretro B = Right Action Button

    @Synchronized fun setTouchActions(bits: Int) {
        actionBits = bits and (ACTION_TOP or ACTION_LEFT or ACTION_RIGHT)
        push()
    }

    /**
     * The on-screen disc, as a direction: x and y from -1 to 1 (y down), or null when it isn't
     * pressed. It goes to the core like an analog stick, which FreeIntv turns into the disc's
     * 16 directions.
     */
    @Synchronized fun setTouchDisc(x: Float?, y: Float?) {
        discDown = x != null && y != null
        discX = if (discDown) (x!! * 32767f).toInt() else 0
        discY = if (discDown) (y!! * 32767f).toInt() else 0
        push()
    }

    /** Called (on the main thread) the first time a game controller is used, see [padSeen]. */
    var onPadUsed: (() -> Unit)? = null

    /** A hardware game controller has sent input since the app started. */
    @Volatile var padSeen = false
        private set

    /** A controller was disconnected: forget [padSeen] until one is used again. */
    fun forgetPad() { padSeen = false }

    private fun sawPad() {
        if (padSeen) return
        padSeen = true
        main.post { onPadUsed?.invoke() }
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
        if (e.device?.isVirtual == false) sawPad()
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
        if (e.device?.isVirtual == false) sawPad()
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
        keyBits = 0; hatBits = 0; touchBits = 0; actionBits = 0; lx = 0; ly = 0; keypad = -1
        discX = 0; discY = 0; discDown = false
        main.removeCallbacks(delayedRelease); main.removeCallbacks(delayedPress); pendingPress = -1
        send(-1)
        push()
    }

    private fun push() = Native.setPad(player, keyBits or hatBits or touchBits or actionBits,
        if (discDown) discX else lx, if (discDown) discY else ly)

    /**
     * Whether a game controller is connected: a gamepad or joystick that isn't the system's
     * virtual keyboard. The AYN Thor's own controls count, as do Bluetooth and USB pads.
     */
    fun padConnected(): Boolean = InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id) ?: return@any false
        !d.isVirtual && d.supportsSource(InputDevice.SOURCE_GAMEPAD) && d.supportsSource(InputDevice.SOURCE_JOYSTICK)
    }

    private fun isPad(source: Int) =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            source and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD
}

package com.intvds

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import java.lang.ref.WeakReference

/** Top (default) display: runs the game. Launches [KeypadActivity] on the bottom display. */
class GameActivity : Activity(), SurfaceHolder.Callback {

    private var running = false
    private var keypadDisplayId = -1
    private var lastKeypadLaunch = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView // make sure the decor exists before touching the insets controller

        val bottom = Displays.findKeypadDisplay(this, display!!.displayId)
        if (bottom == null) {
            showNotice(
                "Dual-screen device required",
                "INTVDS puts the Intellivision keypad on a second built-in screen, and this device " +
                    "doesn't have one. It is made for dual-screen handhelds such as the AYN Thor."
            )
            return
        }
        keypadDisplayId = bottom.displayId

        val biosDir = getExternalFilesDir("bios")!!
        val romDir = getExternalFilesDir("roms")!!
        if (!File(biosDir, "exec.bin").isFile || !File(biosDir, "grom.bin").isFile) {
            showNotice(
                "BIOS files needed",
                "Copy your own exec.bin and grom.bin into:\n${biosDir.absolutePath}\n\nThen open INTVDS again."
            )
            return
        }

        val fromIntent = intent.getStringExtra(EXTRA_ROM)
        if (fromIntent != null) { start(biosDir, File(fromIntent)); return }

        // GUESS: a minimal picker until the ROM browser milestone.
        val roms = romDir.listFiles { f -> f.isFile && f.extension.lowercase() in setOf("int", "bin", "rom") }
            ?.sortedBy { it.name.lowercase() }.orEmpty()
        when (roms.size) {
            0 -> showNotice("No games found", "Copy Intellivision ROMs (.int, .bin or .rom) into:\n${romDir.absolutePath}")
            1 -> start(biosDir, roms[0])
            else -> AlertDialog.Builder(this)
                .setTitle("Choose a game")
                .setItems(roms.map { it.nameWithoutExtension }.toTypedArray()) { _, i -> start(biosDir, roms[i]) }
                .setOnCancelListener { finish() }
                .show()
        }
    }

    private fun start(biosDir: File, rom: File) {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val surface = GameSurfaceView(this)
        surface.holder.addCallback(this)
        root.addView(surface, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        setContentView(root)

        if (!Native.load(biosDir.absolutePath, rom.absolutePath)) {
            showNotice("Couldn't load the game", rom.name)
            return
        }
        running = true
        Log.i(TAG, "started ${rom.name}, keypad display $keypadDisplayId")
        showKeypad()
    }

    /** Puts the keypad on the bottom display (or brings it back if it was closed). */
    private fun showKeypad() {
        if (!running || keypadDisplayId < 0 || KeypadActivity.current?.get() != null) return
        // onResume and onTopResumedActivityChanged both land here at startup; launch once.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastKeypadLaunch < 1000) return
        lastKeypadLaunch = now
        try {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(keypadDisplayId)
            startActivity(
                Intent(this, KeypadActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
                opts.toBundle()
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "can't launch keypad on display $keypadDisplayId", e)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (running) { Native.setPaused(false); showKeypad() }
    }

    override fun onPause() {
        super.onPause()
        if (running) { Controller.releaseAll(); Native.setPaused(true) }
    }

    override fun onStop() {
        super.onStop()
        // The game left the screen: close the keypad too. It comes back in onResume.
        KeypadActivity.current?.get()?.finish()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (isTopResumedActivity) showKeypad()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (running && isFinishing) {
            KeypadActivity.current?.get()?.finish()
            Native.setSurface(null)
            Native.stop()
            running = false
        }
        if (current?.get() === this) current = null
    }

    @Deprecated("Back exits the game")
    override fun onBackPressed() = exitGame()

    fun exitGame() {
        KeypadActivity.current?.get()?.finish()
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        Controller.handleKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        Controller.handleMotion(event) || super.dispatchGenericMotionEvent(event)

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        Native.setSurface(holder.surface)
    override fun surfaceDestroyed(holder: SurfaceHolder) = Native.setSurface(null)

    private fun showNotice(title: String, body: String) {
        val tv = TextView(this).apply {
            text = "$title\n\n$body"
            textSize = 22f
            setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
            setBackgroundColor(Color.rgb(0x1B, 0x13, 0x0D))
            gravity = Gravity.CENTER
            setPadding(80, 80, 80, 80)
        }
        setContentView(tv)
    }

    private fun hideSystemBars() {
        window.decorView
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        const val TAG = "INTVDS"
        /** Absolute ROM path, for testing: adb shell am start -n com.intvds/.GameActivity --es rom /path */
        const val EXTRA_ROM = "rom"
        var current: WeakReference<GameActivity>? = null
    }
}

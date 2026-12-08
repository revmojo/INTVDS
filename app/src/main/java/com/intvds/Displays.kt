package com.intvds

import android.content.Context
import android.hardware.display.DeviceProductInfo
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

/**
 * Which screen shows the game and which shows the keypad.
 *
 * Only the device's own built-in panels count: a docked TV, HDMI, wireless or screen-recording
 * display is never used for the keypad. Of the two built-in panels, the game goes on the
 * physically larger one (the AYN Thor's top screen, the AYANEO Pocket DS's 7" top screen).
 */
object Displays {
    data class Roles(val game: Display, val keypad: Display)

    /**
     * The type Android gives a display: INTERNAL, EXTERNAL, WIFI, OVERLAY or VIRTUAL. Asked
     * directly where Android allows it, otherwise worked out from how the panel is connected.
     */
    fun type(d: Display): String {
        try {
            when (Display::class.java.getMethod("getType").invoke(d) as Int) {
                1 -> return "INTERNAL"; 2 -> return "EXTERNAL"; 3 -> return "WIFI"
                4 -> return "OVERLAY"; 5 -> return "VIRTUAL"
            }
        } catch (_: Exception) {}
        return when (d.deviceProductInfo?.connectionToSinkType) {
            DeviceProductInfo.CONNECTION_TO_SINK_BUILT_IN -> "INTERNAL"
            DeviceProductInfo.CONNECTION_TO_SINK_DIRECT, DeviceProductInfo.CONNECTION_TO_SINK_TRANSITIVE -> "EXTERNAL"
            else -> if (d.flags and Display.FLAG_PRIVATE != 0) "VIRTUAL" else "UNKNOWN"
        }
    }

    /**
     * Built-in panels. Debug builds also accept simulated displays (the emulator's, or
     * Developer options › Simulate secondary displays), so other screen sizes can be tried
     * without the hardware.
     */
    private fun builtIn(d: Display): Boolean {
        val t = type(d)
        return t == "INTERNAL" || (BuildConfig.DEBUG && (t == "OVERLAY" || t == "VIRTUAL"))
    }

    /** Diagonal in inches, from the panel's real size and dpi. */
    fun inches(context: Context, d: Display): Double {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") d.getRealMetrics(m)
        val wIn = m.widthPixels / m.xdpi.toDouble()
        val hIn = m.heightPixels / m.ydpi.toDouble()
        return Math.sqrt(wIn * wIn + hIn * hIn)
    }

    /**
     * The keypad and game screens, or null when the device doesn't have two built-in screens.
     *
     * The keypad is a Presentation window (see [BottomScreen]), and Android only allows those on
     * a screen marked for presentations: the AYN Thor's bottom panel, or a handheld's second
     * panel generally. The game goes on the largest of the other built-in screens.
     */
    fun roles(context: Context): Roles? {
        val dm = context.getSystemService(DisplayManager::class.java)
        val panels = dm.displays.filter { it.isValid && builtIn(it) }
        for (d in panels) android.util.Log.i("INTVDS", "display ${d.displayId} '${d.name}' ${type(d)} ${"%.1f".format(inches(context, d))}in")
        val canPresent = panels.filter { it.flags and Display.FLAG_PRESENTATION != 0 && it.flags and Display.FLAG_PRIVATE == 0 }
        // The AYN Thor names its bottom panel "Screen-2".
        val keypad = canPresent.firstOrNull { it.name.equals("Screen-2", ignoreCase = true) }
            ?: canPresent.filter { it.displayId != Display.DEFAULT_DISPLAY }.minByOrNull { inches(context, it) }
            ?: return null
        val game = panels.filter { it.displayId != keypad.displayId }.maxByOrNull { inches(context, it) } ?: return null
        return Roles(game, keypad)
    }
}

object Ui {
    /**
     * On a single-screen device (a foldable, see [SplitLayout]) the game and keypad share one
     * window, so each gets the size of its own part of it rather than the whole display.
     * Null on a dual-screen device, where each has a display to itself.
     */
    @Volatile var gameArea: android.util.Size? = null
    @Volatile var keypadArea: android.util.Size? = null

    /** For views on the game screen. */
    fun s(context: Context): Float {
        val m = context.resources.displayMetrics
        val w = gameArea?.width ?: m.widthPixels
        val h = gameArea?.height ?: m.heightPixels
        return minOf(maxOf(w, h) / 1920f, minOf(w, h) / 1080f)
    }

    /** For views on the keypad screen. */
    fun sKeypad(context: Context): Float {
        val m = context.resources.displayMetrics
        val w = keypadArea?.width ?: m.widthPixels
        val h = keypadArea?.height ?: m.heightPixels
        // A tall keypad area (a phone held upright, a foldable's cover screen) scales by its width.
        return if (keypadArea != null && h > w) minOf(w / 1080f, h / 1240f) else minOf(w / 1240f, h / 1080f)
    }

    /** Width of the game's part of the screen, in pixels. */
    fun gameWidth(context: Context) = gameArea?.width ?: context.resources.displayMetrics.widthPixels

    fun px(context: Context, thorPx: Int) = Math.round(thorPx * s(context))
}

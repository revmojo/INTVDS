package com.intvds

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display

object Displays {
    /**
     * The built-in bottom panel. On the AYN Thor it is named "Screen-2". We never fall back to
     * "any other display", because a docked TV/HDMI output is also a presentation display.
     */
    fun findKeypadDisplay(context: Context, gameDisplayId: Int): Display? {
        val dm = context.getSystemService(DisplayManager::class.java)
        val others = dm.displays.filter { it.displayId != gameDisplayId && it.isValid }
        return others.firstOrNull { it.name.equals("Screen-2", ignoreCase = true) }
            // GUESS: other dual-screen handhelds may name their second panel "Built-in ...".
            ?: others.firstOrNull { it.name.startsWith("Built-in", ignoreCase = true) }
    }
}

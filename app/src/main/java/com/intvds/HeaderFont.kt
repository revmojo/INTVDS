package com.intvds

import android.content.Context
import android.graphics.Typeface

/**
 * The Intellivision-style pixel font for large header text: "Intellivision" by Goatmeal
 * (FontStruct), CC BY-NC-SA 3.0. It ships in the app's assets with its licence and readme,
 * from fonts/intellivision/ (see licenses/NOTICES.txt).
 */
object HeaderFont {
    private var font: Typeface? = null

    fun get(context: Context): Typeface = font ?: try {
        Typeface.createFromAsset(context.assets, "intellivision/intellivision.otf")
    } catch (_: Exception) {
        Typeface.DEFAULT_BOLD
    }.also { font = it }
}

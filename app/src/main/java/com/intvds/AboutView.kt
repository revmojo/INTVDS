package com.intvds

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.KeyEvent
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView

/** A full-screen page over the top screen (a manual, About) that takes the buttons while open. */
interface Page {
    fun handleKey(event: KeyEvent): Boolean
    fun close()
}

/**
 * About INTVDS: the licence, where the source is, and the third-party notices and licence
 * texts (from the app's licenses/ assets). D-pad or touch scrolls; B or Back closes.
 */
class AboutView(context: Context, private val onClose: () -> Unit) : FrameLayout(context), Page {
    private val scroll = ScrollView(context)
    private var closed = false

    init {
        background = android.graphics.drawable.BitmapDrawable(resources, Woodgrain.bitmap()).apply { isFilterBitmap = true }
        isClickable = true
        val text = TextView(context).apply {
            setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setPadding(80, 48, 80, 80)
            this.text = buildString {
                append("INTVDS ${BuildConfig.VERSION_NAME}   (B or Back to close; d-pad scrolls)\n\n")
                append("Source code: https://github.com/revmojo/INTVDS\n\n")
                for (f in listOf("NOTICES.txt", "GPL-2.0.txt", "Apache-2.0.txt")) {
                    append(context.assets.open(f).bufferedReader().use { it.readText() }.trimEnd())
                    append("\n\n\n")
                }
            }
        }
        scroll.addView(text)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun handleKey(event: KeyEvent): Boolean {
        val step = height * 2 / 3
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B -> if (event.action == KeyEvent.ACTION_UP) close()
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_R1 ->
                if (event.action == KeyEvent.ACTION_DOWN) scroll.smoothScrollBy(0, step)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BUTTON_L1 ->
                if (event.action == KeyEvent.ACTION_DOWN) scroll.smoothScrollBy(0, -step)
        }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        onClose()
    }
}

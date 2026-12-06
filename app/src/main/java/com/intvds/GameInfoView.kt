package com.intvds

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Bottom screen while the library is showing: the selected game's cover and name, and how to
 * start it. Keeping our own Activity on the bottom screen also keeps gamepad input in the app,
 * because the Thor sends the gamepad to whichever screen was touched last.
 */
class GameInfoView(context: Context, private val onPlay: () -> Unit) : LinearLayout(context) {

    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = GradientDrawable().apply { cornerRadius = 18f; setColor(Color.rgb(0x3A, 0x26, 0x16)) }
    }
    private val title = TextView(context).apply {
        textSize = 34f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
    }
    private val sub = TextView(context).apply {
        textSize = 20f
        setTextColor(Color.rgb(0xB5, 0xA4, 0x8E))
        setPadding(0, 8, 0, 0)
    }
    private val details = TextView(context).apply {
        textSize = 19f
        setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
        setPadding(0, 18, 0, 0)
    }
    private val about = TextView(context).apply {
        textSize = 17f
        setTextColor(Color.rgb(0xB5, 0xA4, 0x8E))
        setPadding(0, 14, 0, 0)
        maxLines = 4
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val shots = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(0, 28, 0, 0)
    }
    private val shotViews = List(2) {
        ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_START; adjustViewBounds = true }
    }
    private var shownShots: List<Uri> = emptyList()
    private val hint = TextView(context).apply {
        textSize = 22f
        setTextColor(Color.rgb(0xD9, 0xB4, 0x5A))
        setPadding(0, 48, 0, 0)
        text = "A  or tap here  ·  Play\nBack  ·  Menu"
    }
    private var shown: Uri? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.rgb(0x1B, 0x13, 0x0D))
        setPadding(70, 70, 70, 70)
        addView(cover, LayoutParams(0, LayoutParams.MATCH_PARENT, 0.42f))
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(60, 0, 0, 0)
            addView(title); addView(sub); addView(details); addView(about); addView(shots); addView(hint)
            shotViews.forEachIndexed { i, v ->
                shots.addView(v, LayoutParams(0, 190, 1f).apply { if (i == 0) marginEnd = 16 })
            }
        }
        addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.58f))
        setOnClickListener { onPlay() }
        isFocusable = false                  // no grey system focus overlay when the gamepad is used
        defaultFocusHighlightEnabled = false
        show(null, null)
    }

    /** Title screen and gameplay screenshot, under the text. */
    private fun showShots(list: List<Uri>) {
        shots.visibility = if (list.isEmpty()) GONE else VISIBLE
        if (list == shownShots) return
        shownShots = list
        shotViews.forEachIndexed { i, v ->
            v.setImageBitmap(null)
            val uri = list.getOrNull(i) ?: return@forEachIndexed
            Thread {
                val bmp = LibraryView.decodeCover(context, uri, 352, 224)
                post { if (shownShots == list) v.setImageBitmap(bmp) }
            }.start()
        }
    }

    fun show(name: String?, art: Uri?, info: String? = null, screens: List<Uri> = emptyList(), manual: Boolean = false,
             description: String? = null) {
        about.text = description.orEmpty()
        about.visibility = if (name == null || description.isNullOrEmpty()) GONE else VISIBLE
        hint.text = "A  or tap here  ·  Play\n" + (if (manual) "Y  ·  Manual\n" else "") + "Back  ·  Menu"
        showShots(if (name == null) emptyList() else screens)
        details.text = info.orEmpty()
        details.visibility = if (info.isNullOrEmpty()) GONE else VISIBLE
        if (name == null) {
            title.text = "INTVDS"
            sub.text = "Pick a game on the top screen"
            cover.setImageBitmap(null)
            shown = null
            return
        }
        title.text = name.substringBefore(" (")
        sub.text = name.substringAfter(" (", "").removeSuffix(")").let { if (it.isEmpty()) "" else "($it)" }
        if (art == shown) return
        shown = art
        cover.setImageBitmap(null)
        if (art == null) return
        Thread {
            val bmp = LibraryView.decodeCover(context, art, 500, 680)
            post { if (shown == art) cover.setImageBitmap(bmp) }
        }.start()
    }
}

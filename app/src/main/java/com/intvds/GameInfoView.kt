package com.intvds

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Bottom screen while the library is showing: the selected game's cover and name, and how to
 * start it. Tapping the cover or a screenshot shows it full-screen; a tap or any button closes it. Keeping our own Activity on the bottom screen also keeps gamepad input in the app,
 * because the Thor sends the gamepad to whichever screen was touched last.
 */
class GameInfoView(context: Context, private val onPlay: () -> Unit, private val onFavorite: () -> Unit = {}) : FrameLayout(context) {

    /** Thor-sized pixels scaled to this (keypad) screen (see [Ui]). */
    private val ku = Ui.sKeypad(context)
    private fun k(px: Int) = Math.round(px * ku)

    private val row = LinearLayout(context)
    private var zoomedUri: Uri? = null
    private val zoomImage = RoundedImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; radius = k(26).toFloat() }
    private val zoom = FrameLayout(context).apply {
        setBackgroundColor(Color.argb(235, 0x0B, 0x08, 0x05))
        visibility = GONE
        setPadding(k(24), k(24), k(24), k(24))
        addView(zoomImage, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setOnClickListener { closeZoom() }
    }
    val zoomed get() = zoom.visibility == VISIBLE

    private val cover = RoundedImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        radius = k(26).toFloat()
    }
    private val title = FitTitle(context).apply {
        textSize = 27f
        typeface = HeaderFont.get(context)
        setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
    }
    private val sub = TextView(context).apply {
        textSize = 20f
        setTextColor(Color.rgb(0xB5, 0xA4, 0x8E))
        setPadding(0, k(8), 0, 0)
    }
    private val details = TextView(context).apply {
        textSize = 19f
        setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
        setPadding(0, k(18), 0, 0)
    }
    private val about = TextView(context).apply {
        textSize = 17f
        setTextColor(Color.rgb(0xB5, 0xA4, 0x8E))
        setPadding(0, k(14), 0, 0)
        maxLines = 4
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val shots = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, k(28), 0, 0)
    }
    private val shotViews = List(2) {
        RoundedImageView(context).apply { scaleType = ImageView.ScaleType.FIT_START; adjustViewBounds = true; radius = k(16).toFloat() }
    }
    /** Tap to add the game to favourites, or take it off: a gold star when it's one, an outline when not. */
    private val star = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 30f
        includeFontPadding = false
        contentDescription = "Favorite"
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.rgb(0x1A, 0x12, 0x0B))
        }
        setOnClickListener { onFavorite() }
        visibility = GONE
    }
    private var shownShots: List<Uri> = emptyList()
    private var shown: Uri? = null

    init {
        setBackgroundColor(Color.BLACK)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(k(70), k(70), k(70), k(70))
        row.addView(cover, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 0.42f))
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(k(60), 0, 0, 0)
            addView(title); addView(sub); addView(details); addView(about); addView(shots)
            shotViews.forEachIndexed { i, v ->
                shots.addView(v, LinearLayout.LayoutParams(0, k(190), 1f).apply { if (i == 0) marginEnd = k(16) })
            }
        }
        row.addView(col, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.58f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(star, LayoutParams(k(96), k(96), Gravity.TOP or Gravity.END).apply { topMargin = k(24); marginEnd = k(24) })
        addView(zoom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        row.setOnClickListener { onPlay() }
        cover.setOnClickListener { shown?.let { openZoom(it, cover) } ?: onPlay() }
        shotViews.forEachIndexed { i, v -> v.setOnClickListener { shownShots.getOrNull(i)?.let { openZoom(it, v) } ?: onPlay() } }
        isFocusable = false                  // no grey system focus overlay when the gamepad is used
        defaultFocusHighlightEnabled = false
        show(null, null)
    }

    /** Shows an image full-screen, growing out of the view that was tapped. */
    private fun openZoom(uri: Uri, from: android.view.View) {
        zoomedUri = uri
        zoomImage.setImageBitmap(null)
        zoom.visibility = VISIBLE
        zoom.alpha = 0f
        zoom.animate().alpha(1f).setDuration(150).start()
        val w = width.coerceAtLeast(1); val h = height.coerceAtLeast(1)
        val loc = IntArray(2); from.getLocationInWindow(loc)
        val me = IntArray(2); getLocationInWindow(me)
        zoomImage.pivotX = (loc[0] - me[0] + from.width / 2f)
        zoomImage.pivotY = (loc[1] - me[1] + from.height / 2f)
        zoomImage.scaleX = 0.4f; zoomImage.scaleY = 0.4f
        zoomImage.animate().scaleX(1f).scaleY(1f).setDuration(200)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        Thread {
            val bmp = LibraryView.decodeCover(context, uri, w, h)
            post { if (zoomedUri == uri) zoomImage.setImageBitmap(bmp) }
        }.start()
    }

    /** Closes the full-screen image; false if none was open. */
    fun closeZoom(): Boolean {
        if (!zoomed) return false
        zoomedUri = null
        zoom.animate().alpha(0f).setDuration(120).withEndAction { zoom.visibility = GONE; zoomImage.setImageBitmap(null) }.start()
        return true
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
             description: String? = null, favorite: Boolean = false) {
        star.visibility = if (name == null) GONE else VISIBLE
        star.text = if (favorite) "★" else "☆"
        star.setTextColor(if (favorite) Color.rgb(0xD9, 0xB4, 0x5A) else Color.rgb(0xB5, 0xA4, 0x8E))
        if (zoomed && shown != art) closeZoom()
        about.text = description.orEmpty()
        about.visibility = if (name == null || description.isNullOrEmpty()) GONE else VISIBLE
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

/**
 * A title that shrinks its text (down to a floor) until its longest word fits on a line, so the
 * wide pixel header font wraps between words instead of splitting them.
 */
private class FitTitle(context: Context) : TextView(context) {
    private var baseSizePx = 0f

    override fun setTextSize(size: Float) { super.setTextSize(size); baseSizePx = textSize }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val avail = MeasureSpec.getSize(widthMeasureSpec) - totalPaddingLeft - totalPaddingRight
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && avail > 0 && baseSizePx > 0) {
            val p = android.text.TextPaint(paint)
            var size = baseSizePx
            val words = text.split(' ').filter { it.isNotEmpty() }
            fun widest(): Float { p.textSize = size; return words.maxOfOrNull { p.measureText(it) } ?: 0f }
            while (size > baseSizePx * 0.45f && widest() > avail) size -= 1f
            if (size != paint.textSize) super.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

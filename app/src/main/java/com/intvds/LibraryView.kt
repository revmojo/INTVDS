package com.intvds

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * The main screen: every game in the ROM folder as a box-art tile. Art comes from the optional
 * box art folder (matched by file name); games without art get a plain title tile.
 * Works with touch and with the gamepad (d-pad moves, A starts, the grid keeps focus).
 */
class LibraryView(
    context: Context,
    private val games: List<Folders.Entry>,
    private val art: Map<String, Uri>,
    private val onPlay: (Folders.Entry) -> Unit,
    private val onFolders: () -> Unit,
    private val onSelect: (Folders.Entry, Uri?) -> Unit = { _, _ -> },
) : LinearLayout(context) {

    fun artFor(e: Folders.Entry): Uri? = art[key(e)]

    /** The highlighted game. It always matches what the bottom screen shows. */
    var current = 0
        private set

    val grid = GridView(context)
    private val status = TextView(context)
    private var idleStatus: CharSequence = ""

    /** Replaces the game count in the header (e.g. scraping progress); null puts it back. */
    fun setStatus(text: String?) { status.text = text?.let { "   $it" } ?: idleStatus }
    private val tileW = 230                       // px; the Thor's top screen fits 7 across
    private val artH = (tileW * 680f / 498f).toInt() // ES-DE covers are 498x680

    init {
        orientation = VERTICAL
        setBackgroundColor(BG)
        setPadding(48, 28, 48, 0)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 0, 12, 20)
        }
        header.addView(TextView(context).apply {
            text = "Library"
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(CREAM)
        })
        val withArt = games.count { art.containsKey(key(it)) }
        header.addView(status.apply {
            text = "   ${games.size} game${if (games.size == 1) "" else "s"}" +
                if (art.isEmpty()) "  ·  no box art yet (Back › Scrape art & info)" else "  ·  $withArt with box art"
            textSize = 18f
            setTextColor(MUTED)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        idleStatus = status.text
        addView(header)

        if (games.isEmpty()) {
            addView(TextView(context).apply {
                text = "No games in your game folder yet.\nAdd .int, .bin, .rom or .zip files, or tap here (or Back › Folders) to pick another folder."
                setOnClickListener { onFolders() }
                textSize = 22f
                setTextColor(MUTED)
                gravity = Gravity.CENTER
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            grid.apply {
                numColumns = GridView.AUTO_FIT
                columnWidth = tileW
                stretchMode = GridView.STRETCH_SPACING_UNIFORM
                verticalSpacing = 28
                horizontalSpacing = 20
                selector = StateListDrawable()   // tiles draw their own focus ring
                isDrawSelectorOnTop = false
                clipToPadding = false
                clipChildren = false   // the highlighted tile's zoom spills over its neighbours
                setPadding(0, 8, 0, 40)
                adapter = Adapter()
                setOnItemClickListener { _, _, pos, _ -> select(pos); onPlay(games[pos]) }
                setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        select(pos)
                    }
                    override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
                })
            }
            addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    /** Moves the highlight with the d-pad, from either screen. */
    fun moveBy(keyCode: Int): Boolean {
        if (games.isEmpty()) return false
        val pos = current
        val next = when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> pos - 1
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> pos + 1
            android.view.KeyEvent.KEYCODE_DPAD_UP -> pos - cols
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> pos + cols
            else -> return false
        }.coerceIn(0, games.size - 1)
        grid.setSelection(next)
        select(next)
        return true
    }

    /** Highlights a game (seeding the first one too) and tells the bottom screen. */
    fun select(pos: Int) {
        if (pos !in games.indices) return
        current = pos
        refreshFocus()
        onSelect(games[pos], artFor(games[pos]))
    }

    /** Tiles per row, as laid out (the grid is AUTO_FIT). */
    private val cols: Int get() {
        val first = grid.getChildAt(0) ?: return 1
        return (0 until grid.childCount).count { grid.getChildAt(it).top == first.top }.coerceAtLeast(1)
    }

    private fun refreshFocus() {
        for (i in 0 until grid.childCount) {
            val tile = grid.getChildAt(i) as? Tile ?: continue
            tile.setHighlighted(grid.firstVisiblePosition + i == current, animate = true)
        }
    }

    private fun key(e: Folders.Entry) = Folders.artKey(e.name.substringBeforeLast('.'))

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = games.size
        override fun getItem(p: Int) = games[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val tile = convert as? Tile ?: Tile(context)
            val game = games[p]
            tile.bind(Folders.displayName(game), art[key(game)])
            tile.setHighlighted(p == current)
            return tile
        }
    }

    /** One game: cover (or a title card) with the name underneath. */
    private inner class Tile(context: Context) : LinearLayout(context) {
        private val frame = FrameLayout(context)
        private val image = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        private val placeholder = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(CREAM)
            setPadding(16, 16, 16, 16)
            breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        }
        private val title = TextView(context).apply {
            textSize = 14f
            setTextColor(MUTED)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(4, 10, 4, 0)
        }
        private val ring = GradientDrawable().apply { cornerRadius = 14f; setColor(Color.TRANSPARENT) }
        private var boundUri: Uri? = null

        init {
            orientation = VERTICAL
            clipChildren = false
            frame.background = GradientDrawable().apply { cornerRadius = 14f; setColor(TILE) }
            frame.foreground = ring
            frame.setPadding(6, 6, 6, 6)
            frame.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
            frame.addView(image, FrameLayout.LayoutParams(-1, -1))
            addView(frame, LayoutParams(-1, artH))
            addView(title, LayoutParams(-1, -2))
        }

        private var lit = false

        /** Gold ring, and the cover zooms in a little (animated when moving with the d-pad). */
        fun setHighlighted(on: Boolean, animate: Boolean = false) {
            ring.setStroke(if (on) 8 else 0, GOLD)
            title.setTextColor(if (on) CREAM else MUTED)
            if (on == lit && (animate || frame.scaleX == (if (on) ZOOM else 1f))) return
            lit = on
            val s = if (on) ZOOM else 1f
            translationZ = if (on) 8f else 0f   // drawn above its neighbours
            frame.animate().cancel()
            if (animate) frame.animate().scaleX(s).scaleY(s).setDuration(140)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            else { frame.scaleX = s; frame.scaleY = s }
        }

        fun bind(name: String, uri: Uri?) {
            title.text = name.substringBefore(" (")
            placeholder.text = name.substringBefore(" (")
            boundUri = uri
            image.setImageBitmap(null)
            placeholder.visibility = VISIBLE
            if (uri == null) return
            val cached = cache.get(uri.toString())
            if (cached != null) { show(cached); return }
            loader.execute {
                val bmp = decodeCover(context, uri, tileW, artH)
                main.post {
                    if (bmp != null) cache.put(uri.toString(), bmp)
                    if (boundUri == uri && bmp != null) show(bmp)
                }
            }
        }

        private fun show(b: Bitmap) {
            image.setImageBitmap(b)
            placeholder.visibility = INVISIBLE
        }
    }

    companion object {
        /** Decodes a cover at roughly the given size, so ~150 covers stay small in memory. */
        fun decodeCover(context: Context, uri: Uri, w: Int, h: Int): Bitmap? = try {
            val cr = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
            cr.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        } catch (_: Exception) { null }

        private val BG = Color.rgb(0x1B, 0x13, 0x0D)
        private const val ZOOM = 1.08f
        private val TILE = Color.rgb(0x3A, 0x26, 0x16)
        private val GOLD = Color.rgb(0xD9, 0xB4, 0x5A)
        private val CREAM = Color.rgb(0xF1, 0xE7, 0xD6)
        private val MUTED = Color.rgb(0xB5, 0xA4, 0x8E)

        private val main = Handler(Looper.getMainLooper())
        private val loader = Executors.newFixedThreadPool(3)
        // GUESS: 48 MB is plenty for ~200 covers at tile size (about 250 KB each).
        private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    }
}

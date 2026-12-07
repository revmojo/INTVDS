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
 * The main screen: every game in the ROM folder, shown as a grid of box-art tiles, a grid of
 * larger tiles, a carousel, or a text list ([Mode]). Art comes from the optional box art folder
 * (matched by file name); games without art get a plain title tile.
 * Works with touch and with the gamepad (d-pad moves, A starts).
 */
class LibraryView(
    context: Context,
    private val games: List<Folders.Entry>,
    private val art: Map<String, Uri>,
    private val onPlay: (Folders.Entry) -> Unit,
    private val onFolders: () -> Unit,
    private val mode: Mode = Mode.GRID,
    private val onMode: (Mode) -> Unit = {},
    private val onSelect: (Folders.Entry, Uri?) -> Unit = { _, _ -> },
    /** The filter in use (shown in the header), or null for every game. */
    private val filterLabel: String? = null,
    /** The filter menu: every game, favourites, recently played and the categories. */
    private val filters: () -> List<Filter> = { emptyList() },
    /** File names of favourite games, marked with a star. */
    favorites: Set<String> = emptySet(),
) : LinearLayout(context) {

    class Filter(val label: String, val count: Int, val on: Boolean, val pick: () -> Unit)

    private val favorites = favorites.toMutableSet()

    /** Stars or unstars a game's tile without rebuilding the library. */
    fun setFavorite(e: Folders.Entry, on: Boolean) {
        if (on) favorites += e.name else favorites -= e.name
        (grid.adapter as? BaseAdapter)?.notifyDataSetChanged()
        carousel?.invalidate()
    }

    enum class Mode(val label: String) { GRID("Grid"), LARGE("Large tiles"), CAROUSEL("Carousel"), LIST("List") }

    fun artFor(e: Folders.Entry): Uri? = art[key(e)]

    /** The highlighted game. It always matches what the bottom screen shows. */
    var current = 0
        private set

    private val grid = GridView(context)
    private var carousel: Carousel? = null
    private val status = TextView(context)
    private var idleStatus: CharSequence = ""

    /** Replaces the game count in the header (e.g. scraping progress); null puts it back. */
    fun setStatus(text: String?) { status.text = text?.let { "   $it" } ?: idleStatus }
    // px; on the Thor's top screen the grid fits 6 tiles across, large tiles 4
    /** Thor-sized pixels scaled to this screen (see [Ui]). */
    private val u = Ui.s(context)
    private fun d(px: Int) = Math.round(px * u)
    private val tileW = d(if (mode == Mode.LARGE) 400 else 270)
    private val artH = (tileW * 680f / 498f).toInt() // ES-DE covers are 498x680

    init {
        orientation = VERTICAL
        setBackgroundColor(BG)
        setPadding(d(48), d(52), d(48), 0)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(12), 0, d(12), d(32))
        }
        header.addView(TextView(context).apply {
            text = "Library"
            textSize = 24f
            typeface = HeaderFont.get(context)
            setTextColor(CREAM)
        })
        header.addView(status.apply {
            text = "   ${games.size} game${if (games.size == 1) "" else "s"}" +
                (filterLabel?.let { "  ·  $it" } ?: "") +
                if (art.isEmpty()) "  ·  no box art yet (Back › Scrape art & info)" else ""
            textSize = 18f
            setTextColor(MUTED)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        idleStatus = status.text
        if (games.isNotEmpty() || filterLabel != null) header.addView(filterButton(), LayoutParams(d(84), d(84)).apply { marginEnd = d(16) })
        if (games.isNotEmpty()) header.addView(viewButton(), LayoutParams(d(84), d(84)))
        addView(header)

        if (games.isEmpty()) {
            addEmptyNotice()
        } else if (mode == Mode.CAROUSEL) {
            val c = Carousel(context)
            carousel = c
            addView(c, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            grid.apply {
                numColumns = if (mode == Mode.LIST) 1 else GridView.AUTO_FIT
                columnWidth = tileW
                stretchMode = if (mode == Mode.LIST) GridView.STRETCH_COLUMN_WIDTH else GridView.STRETCH_SPACING_UNIFORM
                verticalSpacing = if (mode == Mode.LIST) d(6) else d(28)
                horizontalSpacing = d(20)
                selector = StateListDrawable()   // tiles draw their own focus ring
                isDrawSelectorOnTop = false
                clipToPadding = false
                clipChildren = false   // the highlighted tile's zoom spills over its neighbours
                setPadding(0, d(36), 0, d(40))   // room above for the highlighted tile's zoom and ring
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

    /** Top-right button showing the current view's icon; tap for a menu of the views. */
    private fun viewButton() = ModeIcon(context, mode).apply {
        contentDescription = "View: ${mode.label}"
        val bg = GradientDrawable().apply { cornerRadius = 14f; setColor(TILE) }
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Color.argb(80, 0xD9, 0xB4, 0x5A)), bg, null)
        setPadding(d(18), d(18), d(18), d(18))
        setOnClickListener { showViewMenu(this) }
    }

    private fun showViewMenu(anchor: View) = showMenu(anchor, Mode.entries.map { m ->
        MenuRow(m.label, m == mode, ModeIcon(context, m)) { if (m != mode) onMode(m) }
    })

    /** Top-right button with a funnel; tap for a menu of the categories. Gold while filtering. */
    private fun filterButton() = FilterIcon(context, filterLabel != null).apply {
        contentDescription = "Show: ${filterLabel ?: "All games"}"
        val bg = GradientDrawable().apply { cornerRadius = 14f; setColor(TILE) }
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Color.argb(80, 0xD9, 0xB4, 0x5A)), bg, null)
        setPadding(d(20), d(20), d(20), d(20))
        setOnClickListener { showCategoryMenu(this) }
    }

    private fun showCategoryMenu(anchor: View) =
        showMenu(anchor, filters().map { f -> MenuRow(f.label, f.on, count = f.count) { if (!f.on) f.pick() } })

    private class MenuRow(val label: String, val on: Boolean, val icon: View? = null, val count: Int? = null, val pick: () -> Unit)

    /** A woodgrain drop-down under [anchor], lined up with its right edge. */
    private fun showMenu(anchor: View, rows: List<MenuRow>) {
        val list = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(d(20), d(20), d(20), d(20))
            minimumWidth = d(420)
            // No intrinsic size, so the wood fills the menu instead of sizing it.
            background = object : android.graphics.drawable.BitmapDrawable(resources, Woodgrain.bitmap()) {
                override fun getIntrinsicWidth() = -1
                override fun getIntrinsicHeight() = -1
            }.apply { isFilterBitmap = true }
            // Rounded corners; the shadow follows them.
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, 28f)
            }
            clipToOutline = true
        }
        val popup = android.widget.PopupWindow(list, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 24f
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        for (row in rows) {
            list.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(24), if (row.icon != null) d(22) else d(9), d(32), if (row.icon != null) d(22) else d(9))
                background = ShineRing(12f, 4f, horizontal = true, fill = TILE).also { it.on = row.on }
                row.icon?.let { addView(it, LayoutParams(d(60), d(60)).apply { marginEnd = d(30) }) }
                addView(TextView(context).apply {
                    text = row.label
                    textSize = if (row.icon != null) 24f else 20f
                    setTextColor(if (row.on) CREAM else MUTED)
                }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                row.count?.let { n ->
                    addView(TextView(context).apply {
                        text = "$n"
                        textSize = 18f
                        setTextColor(MUTED)
                        setPadding(d(40), 0, 0, 0)
                    })
                }
                setOnClickListener { popup.dismiss(); row.pick() }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4 })
        }
        // Shown unfocusable first so it doesn't bring back the system bars, then made focusable
        // (for Back and the d-pad) once its window has the bars hidden too.
        popup.isFocusable = false
        // Measured first so it lines up with the button's right edge.
        list.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        popup.width = list.measuredWidth
        popup.height = list.measuredHeight
        popup.showAsDropDown(anchor, 0, 12, Gravity.END)
        list.windowInsetsController?.let {
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(android.view.WindowInsets.Type.systemBars())
        }
        popup.isFocusable = true
        popup.update()
    }

    /** A funnel, for the category filter. */
    private class FilterIcon(context: Context, private val active: Boolean) : View(context) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = if (active) GOLD else CREAM }
        private val path = android.graphics.Path()
        override fun onDraw(c: android.graphics.Canvas) {
            val l = paddingLeft.toFloat(); val t = paddingTop.toFloat()
            val w = (width - paddingLeft - paddingRight).toFloat(); val h = (height - paddingTop - paddingBottom).toFloat()
            path.reset()
            path.moveTo(l, t + h * 0.08f); path.lineTo(l + w, t + h * 0.08f)
            path.lineTo(l + w * 0.6f, t + h * 0.52f); path.lineTo(l + w * 0.6f, t + h * 0.92f)
            path.lineTo(l + w * 0.4f, t + h * 0.8f); path.lineTo(l + w * 0.4f, t + h * 0.52f)
            path.close()
            c.drawPath(path, p)
        }
    }

    /** A small drawn icon for a view: tiles, big tiles, a carousel, or list lines. */
    private class ModeIcon(context: Context, private val m: Mode) : View(context) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = CREAM }
        private val r = android.graphics.RectF()
        override fun onDraw(c: android.graphics.Canvas) {
            val l = paddingLeft.toFloat(); val t = paddingTop.toFloat()
            val w = (width - paddingLeft - paddingRight).toFloat(); val h = (height - paddingTop - paddingBottom).toFloat()
            fun box(x0: Float, y0: Float, x1: Float, y1: Float, a: Int = 255) {
                p.alpha = a; r.set(l + x0 * w, t + y0 * h, l + x1 * w, t + y1 * h); c.drawRoundRect(r, 3f, 3f, p)
            }
            when (m) {
                Mode.GRID -> for (i in 0..2) for (j in 0..2) box(i * 0.36f, j * 0.36f, i * 0.36f + 0.28f, j * 0.36f + 0.28f)
                Mode.LARGE -> for (i in 0..1) for (j in 0..1) box(i * 0.54f, j * 0.54f, i * 0.54f + 0.46f, j * 0.54f + 0.46f)
                Mode.CAROUSEL -> { box(0f, 0.25f, 0.2f, 0.75f, 150); box(0.8f, 0.25f, 1f, 0.75f, 150); box(0.26f, 0.05f, 0.74f, 0.95f) }
                Mode.LIST -> for (j in 0..3) { box(0f, j * 0.27f + 0.02f, 0.16f, j * 0.27f + 0.18f); box(0.26f, j * 0.27f + 0.04f, 1f, j * 0.27f + 0.16f) }
            }
        }
    }

    private fun addEmptyNotice() {
        run {
            addView(TextView(context).apply {
                text = "No games in your game folder yet.\nAdd .int, .bin, .rom or .zip files, or tap here (or Back › Folders) to pick another folder."
                setOnClickListener { onFolders() }
                textSize = 22f
                setTextColor(MUTED)
                gravity = Gravity.CENTER
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    /** Moves the highlight with the d-pad, from either screen. */
    fun moveBy(keyCode: Int): Boolean {
        if (games.isEmpty()) return false
        val pos = current
        // Carousel: left/right step, up/down jump 5. List: up/down step, left/right jump a page.
        val (side, vertical) = when (mode) {
            Mode.CAROUSEL -> 1 to 5
            Mode.LIST -> 10 to 1
            else -> 1 to cols
        }
        val next = when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> pos - side
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> pos + side
            android.view.KeyEvent.KEYCODE_DPAD_UP -> pos - vertical
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> pos + vertical
            else -> return false
        }.coerceIn(0, games.size - 1)
        jumpTo(next)
        return true
    }

    /** Shows and highlights a game (scrolling to it). */
    fun jumpTo(pos: Int) {
        if (pos !in games.indices) return
        if (carousel == null) grid.setSelection(pos)
        select(pos)
    }

    fun focusContent() { (carousel ?: grid).requestFocus() }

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
        carousel?.moveTo(current)
        for (i in 0 until grid.childCount) {
            val item = grid.getChildAt(i) as? Item ?: continue
            item.setHighlighted(grid.firstVisiblePosition + i == current, animate = true)
        }
    }

    /** A grid tile or list row. */
    private interface Item { fun setHighlighted(on: Boolean, animate: Boolean = false) }

    private fun key(e: Folders.Entry) = Folders.artKey(e.name.substringBeforeLast('.'))

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = games.size
        override fun getItem(p: Int) = games[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val game = games[p]
            if (mode == Mode.LIST) {
                val row = convert as? Row ?: Row(context)
                row.bind((if (game.name in favorites) "★  " else "") + Folders.displayName(game))
                row.setHighlighted(p == current)
                return row
            }
            val tile = convert as? Tile ?: Tile(context)
            tile.bind(Folders.displayName(game), art[key(game)])
            tile.star.visibility = if (game.name in favorites) VISIBLE else GONE
            tile.setHighlighted(p == current)
            return tile
        }
    }

    /** One game: cover (or a title card) with the name underneath. */
    private inner class Tile(context: Context) : LinearLayout(context), Item {
        private val frame = FrameLayout(context)
        private val image = RoundedImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; radius = d(20).toFloat() }
        private val placeholder = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(CREAM)
            setPadding(d(16), d(16), d(16), d(16))
            breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        }
        private val title = TextView(context).apply {
            textSize = if (mode == Mode.LARGE) 17f else 14f
            setTextColor(MUTED)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(d(4), d(10), d(4), 0)
        }
        private val ring = ShineRing(d(26).toFloat(), 8f)
        /** Shown on favourites: a gold star in a dark circle (a fixed square, so it stays round). */
        private val starSize = d(if (mode == Mode.LARGE) 52 else 40)
        val star = TextView(context).apply {
            text = "★"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, starSize * 0.62f)
            setTextColor(GOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            includeFontPadding = false
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(200, 0x1A, 0x12, 0x0B)) }
            visibility = GONE
        }
        private var boundUri: Uri? = null

        init {
            orientation = VERTICAL
            clipChildren = false
            frame.background = GradientDrawable().apply { cornerRadius = d(26).toFloat(); setColor(TILE) }
            frame.foreground = ring
            frame.setPadding(d(6), d(6), d(6), d(6))
            frame.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
            frame.addView(image, FrameLayout.LayoutParams(-1, -1))
            frame.addView(star, FrameLayout.LayoutParams(starSize, starSize, Gravity.TOP or Gravity.END).apply {
                topMargin = d(8); marginEnd = d(8)
            })
            addView(frame, LayoutParams(-1, artH))
            addView(title, LayoutParams(-1, -2))
        }

        private var lit = false

        /** Gold ring, and the cover zooms in a little (animated when moving with the d-pad). */
        override fun setHighlighted(on: Boolean, animate: Boolean) {
            ring.on = on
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
            val cacheKey = "$uri@$tileW"
            val cached = cache.get(cacheKey)
            if (cached != null) { show(cached); return }
            loader.execute {
                val bmp = decodeCover(context, uri, tileW, artH)
                main.post {
                    if (bmp != null) cache.put(cacheKey, bmp)
                    if (boundUri == uri && bmp != null) show(bmp)
                }
            }
        }

        private fun show(b: Bitmap) {
            image.setImageBitmap(b)
            placeholder.visibility = INVISIBLE
        }
    }

    /** One game in the text list: its name, with a shining gold ring when highlighted. */
    private inner class Row(context: Context) : TextView(context), Item {
        private val bg = ShineRing(12f, 5f, horizontal = true, fill = TILE)
        init {
            textSize = 22f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(28), 0, d(28), 0)
            minHeight = d(76)
            background = bg
        }
        fun bind(name: String) { text = name }
        override fun setHighlighted(on: Boolean, animate: Boolean) {
            bg.on = on
            setTextColor(if (on) CREAM else MUTED)
        }
    }

    /**
     * Covers in a row with the highlighted one large in the middle and its neighbours smaller
     * and dimmer either side; it glides when the highlight moves. Tap the middle cover to play,
     * a side one to move to it, or swipe sideways.
     */
    private inner class Carousel(context: Context) : View(context) {
        private var shown = current.toFloat()   // animated towards current
        private var anim: android.animation.ValueAnimator? = null
        private val covers = HashMap<Int, Bitmap?>()
        private val coverH get() = (height * 0.74f).coerceAtLeast(1f)
        private val coverW get() = coverH * 498f / 680f
        private val step get() = coverW * 0.78f
        private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val shaderMatrix = android.graphics.Matrix()
        private val box = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = TILE }
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = GOLD; style = android.graphics.Paint.Style.STROKE; strokeWidth = 8f
        }
        private val shade = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val starBg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 0x1A, 0x12, 0x0B) }
        private val starPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = GOLD; textAlign = android.graphics.Paint.Align.CENTER
        }
        private val titlePaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = CREAM; textAlign = android.graphics.Paint.Align.CENTER; textSize = 40f
        }
        private val namePaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = CREAM; textAlign = android.graphics.Paint.Align.CENTER; textSize = 26f
        }
        private val rect = android.graphics.RectF()

        init { isFocusable = true; defaultFocusHighlightEnabled = false }

        fun moveTo(pos: Int) {
            anim?.cancel()
            if (width == 0) { shown = pos.toFloat(); return }   // first showing: no glide
            anim = android.animation.ValueAnimator.ofFloat(shown, pos.toFloat()).apply {
                duration = 180
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { shown = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        private fun cover(i: Int): Bitmap? {
            if (covers.containsKey(i)) return covers[i]
            val uri = art[key(games[i])]
            covers[i] = null
            if (uri == null) return null
            val k = "$uri@carousel"
            cache.get(k)?.let { covers[i] = it; return it }
            val w = coverW.toInt(); val h = coverH.toInt()
            loader.execute {
                val bmp = decodeCover(context, uri, w, h)
                main.post { if (bmp != null) { cache.put(k, bmp); covers[i] = bmp; invalidate() } }
            }
            return null
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { covers.clear() }

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (games.isEmpty()) return
            val cx = width / 2f
            val cy = height * 0.44f
            val centre = Math.round(shown)
            // Far covers first so nearer ones overlap them.
            val order = (centre - 5..centre + 5).filter { it in games.indices }
                .sortedByDescending { kotlin.math.abs(it - shown) }
            for (i in order) {
                val d = i - shown
                val ad = kotlin.math.abs(d)
                val scale = (1f - 0.2f * ad).coerceAtLeast(0.4f)
                val w = coverW * scale; val h = coverH * scale
                val x = cx + d * step * (1f - 0.08f * ad).coerceAtLeast(0.6f)
                rect.set(x - w / 2, cy - h / 2, x + w / 2, cy + h / 2)
                val bmp = cover(i)
                val r = d(26) * scale
                if (bmp != null) {
                    val sh = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                    shaderMatrix.setRectToRect(android.graphics.RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), rect, android.graphics.Matrix.ScaleToFit.FILL)
                    sh.setLocalMatrix(shaderMatrix)
                    paint.shader = sh
                    canvas.drawRoundRect(rect, r, r, paint)
                    paint.shader = null
                } else {
                    canvas.drawRoundRect(rect, r, r, box)
                    namePaint.textSize = 26f * scale
                    drawWrapped(canvas, Folders.displayName(games[i]).substringBefore(" ("), rect, namePaint)
                }
                shade.color = Color.argb((ad.coerceAtMost(3f) * 60).toInt(), 0, 0, 0)
                canvas.drawRoundRect(rect, r, r, shade)
                if (i == current && ad < 0.5f) { ring.shader = Shine.shader(rect); canvas.drawRoundRect(rect, r, r, ring) }
                if (games[i].name in favorites) {
                    val sr = d(26) * scale
                    val sx = rect.right - sr - d(12) * scale; val sy = rect.top + sr + d(12) * scale
                    canvas.drawCircle(sx, sy, sr, starBg)
                    starPaint.textSize = sr * 1.3f
                    canvas.drawText("★", sx, sy - (starPaint.descent() + starPaint.ascent()) / 2, starPaint)
                }
            }
            val name = Folders.displayName(games[current]).substringBefore(" (")
            canvas.drawText(
                android.text.TextUtils.ellipsize(name, titlePaint, width * 0.8f, android.text.TextUtils.TruncateAt.END).toString(),
                cx, cy + coverH / 2 + 80f, titlePaint
            )
        }

        private fun drawWrapped(canvas: android.graphics.Canvas, text: String, r: android.graphics.RectF, p: android.text.TextPaint) {
            val layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length, p, (r.width() * 0.8f).toInt().coerceAtLeast(1))
                .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL).build()
            canvas.save()
            canvas.translate(r.centerX(), r.centerY() - layout.height / 2f)
            layout.draw(canvas)
            canvas.restore()
        }

        private var downX = 0f

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN -> downX = e.x
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = e.x - downX
                    if (kotlin.math.abs(dx) > 40) {
                        jumpTo((current - Math.round(dx / step)).coerceIn(0, games.size - 1))
                    } else {
                        val target = (current + Math.round((e.x - width / 2f) / step)).coerceIn(0, games.size - 1)
                        if (target == current) onPlay(games[current]) else jumpTo(target)
                    }
                }
            }
            return true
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

        private val BG = Color.BLACK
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

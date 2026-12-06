package com.intvds

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/**
 * A game manual (PDF) on the top screen, a page or a two-page spread at a time. D-pad left/right or L1/R1 turn pages, B or Back closes. By touch:
 * tap the left or right half to turn, the top-right corner to close; pinch (or double-tap) to
 * zoom, drag to move around a zoomed page, double-tap again to zoom back out.
 */
class ManualView(context: Context, pdf: File, private val title: String, private val onClose: () -> Unit) :
    FrameLayout(context), Page {

    private val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val pages = renderer.pageCount
    private val leftPage = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_XY }
    private val rightPage = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_XY }
    private lateinit var row: LinearLayout
    private val caption = TextView(context).apply {
        textSize = 16f
        setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
        setBackgroundColor(Color.argb(170, 0, 0, 0))
        setPadding(24, 10, 24, 10)
    }
    private val worker = Executors.newSingleThreadExecutor()
    private var closed = false

    /**
     * What each screenful shows: one page or two. Scans come both ways: single portrait pages
     * (shown in pairs, like the open booklet, cover alone) and pages that are already
     * two-page spreads (landscape, shown alone).
     */
    private val views: List<List<Int>> = run {
        val portrait = (0 until pages).map { i -> renderer.openPage(i).use { it.height >= it.width } }
        val out = ArrayList<List<Int>>()
        var i = 0
        while (i < pages) {
            if (i > 0 && portrait[i] && i + 1 < pages && portrait[i + 1]) { out += listOf(i, i + 1); i += 2 }
            else { out += listOf(i); i++ }
        }
        out
    }
    private var at = 0

    init {
        setBackgroundColor(Color.rgb(0x10, 0x0B, 0x07))
        row = LinearLayout(context).apply {
            pivotX = 0f; pivotY = 0f
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(leftPage, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            addView(rightPage, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(caption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        addView(TextView(context).apply {
            text = "✕"
            textSize = 30f
            setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            setPadding(36, 18, 36, 18)
            setOnClickListener { close() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        show()
    }

    private fun show() {
        resetZoom()
        val shown = views.getOrNull(at) ?: return
        val pageText = if (shown.size == 2) "pages ${shown[0] + 1}–${shown[1] + 1}" else "page ${shown[0] + 1}"
        caption.text = "$title  ·  $pageText of $pages  ·  ◀ ▶ turn  ·  pinch to zoom  ·  B close"
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val slotW = w / shown.size
        val want = at
        sharp = 1f
        worker.execute {
            val bmps = shown.map { render(it, slotW, h) }
            post {
                if (closed || want != at) return@post
                // Each page keeps this on-screen size; sharper renders (when zoomed) fill the same box.
                for ((v, b) in listOf(leftPage to bmps[0], rightPage to bmps.getOrNull(1))) {
                    v.setImageBitmap(b)
                    v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply {
                        width = b?.width ?: 0; height = b?.height ?: 0
                    }
                }
                rightPage.visibility = if (bmps.size > 1) VISIBLE else GONE
            }
        }
    }

    // ---------- pinch zoom ----------

    private var zoom = 1f
    private var sharp = 1f   // the render scale of the pages on screen (1 = fits the screen)

    private fun resetZoom() {
        zoom = 1f
        row.scaleX = 1f; row.scaleY = 1f; row.translationX = 0f; row.translationY = 0f
    }

    /** Keeps the zoomed page covering the screen (no panning off past its edges). */
    private fun clampPan() {
        row.translationX = row.translationX.coerceIn(width - width * zoom, 0f)
        row.translationY = row.translationY.coerceIn(height - height * zoom, 0f)
    }

    private fun zoomTo(z: Float, fx: Float, fy: Float) {
        val nz = z.coerceIn(1f, MAX_ZOOM)
        row.translationX = fx - (fx - row.translationX) * (nz / zoom)
        row.translationY = fy - (fy - row.translationY) * (nz / zoom)
        zoom = nz
        row.scaleX = nz; row.scaleY = nz
        clampPan()
    }

    /** After zooming in, renders the pages again at a higher resolution so the text stays crisp. */
    private fun sharpen() {
        val want = zoom.coerceAtMost(MAX_SHARP)
        if (want <= sharp + 0.25f) return
        sharp = want
        val shown = views.getOrNull(at) ?: return
        val w = resources.displayMetrics.widthPixels / shown.size
        val h = resources.displayMetrics.heightPixels
        val page = at
        worker.execute {
            val bmps = shown.map { render(it, (w * want).toInt(), (h * want).toInt()) }
            post {
                if (closed || page != at || sharp != want) return@post
                leftPage.setImageBitmap(bmps[0])
                if (bmps.size > 1) rightPage.setImageBitmap(bmps[1])
            }
        }
    }

    private var gesturing = false
    private val scaler = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { gesturing = true; return true }
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
            zoomTo(zoom * d.scaleFactor, d.focusX, d.focusY); return true
        }
        override fun onScaleEnd(d: android.view.ScaleGestureDetector) { if (zoom < 1.05f) resetZoom() else sharpen() }
    })
    private val taps = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (zoom <= 1f) { if (e.x < width / 2) prev() else next() }   // turn pages only when not zoomed
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (zoom > 1f) resetZoom() else { zoomTo(2.5f, e.x, e.y); sharpen() }
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (zoom > 1f && !scaler.isInProgress) { row.translationX -= dx; row.translationY -= dy; clampPan() }
            return true
        }
    })

    /** Renders one page as large as fits [w] x [h]. PdfRenderer allows one open page at a time. */
    private fun render(i: Int, w: Int, h: Int): Bitmap? = synchronized(renderer) {
        if (closed || i !in 0 until pages) return null
        renderer.openPage(i).use { page ->
            val scale = minOf(w.toFloat() / page.width, h.toFloat() / page.height)
            val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    }

    fun next() { if (at + 1 < views.size) { at++; show() } }
    fun prev() { if (at > 0) { at--; show() } }

    override fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.keyCode !in CLOSE_KEYS) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_DPAD_DOWN -> next()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_DPAD_UP -> prev()
            in CLOSE_KEYS -> if (event.action == KeyEvent.ACTION_UP) close()
        }
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) gesturing = false
        scaler.onTouchEvent(e)
        if (!gesturing) taps.onTouchEvent(e)
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        worker.execute { synchronized(renderer) { renderer.close(); fd.close() } }
        worker.shutdown()
        onClose()
    }

    companion object {
        private const val MAX_ZOOM = 5f
        private const val MAX_SHARP = 2.5f   // sharper renders beyond this cost too much memory
        private val CLOSE_KEYS = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B)
    }
}

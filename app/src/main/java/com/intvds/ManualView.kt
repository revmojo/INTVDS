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
 * tap the left or right half to turn, the top-right corner to close.
 */
class ManualView(context: Context, pdf: File, private val title: String, private val onClose: () -> Unit) :
    FrameLayout(context), Page {

    private val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val pages = renderer.pageCount
    private val leftPage = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER }
    private val rightPage = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER }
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
        val row = LinearLayout(context).apply {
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
        val shown = views.getOrNull(at) ?: return
        val pageText = if (shown.size == 2) "pages ${shown[0] + 1}–${shown[1] + 1}" else "page ${shown[0] + 1}"
        caption.text = "$title  ·  $pageText of $pages  ·  ◀ ▶ turn  ·  B close"
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val slotW = w / shown.size
        val want = at
        worker.execute {
            val bmps = shown.map { render(it, slotW, h) }
            post {
                if (closed || want != at) return@post
                leftPage.setImageBitmap(bmps[0])
                rightPage.setImageBitmap(bmps.getOrNull(1))
                rightPage.visibility = if (bmps.size > 1) VISIBLE else GONE
            }
        }
    }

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
        if (e.action == MotionEvent.ACTION_UP) { if (e.x < width / 2) prev() else next() }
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
        private val CLOSE_KEYS = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B)
    }
}

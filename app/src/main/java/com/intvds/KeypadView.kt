package com.intvds

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Intellivision hand-controller keypad: a 3x4 grid (1-9, Clear, 0, Enter) in the middle,
 * a P1/P2 switch on the left and a Pause button on the right.
 *
 * With a controller overlay for the game, the card is drawn in the middle at full height and
 * the keys become touch areas over the spots printed on it (pressed ones light up). A game
 * with several cards (e.g. [Left] and [Right]) shows the one for the current player; the
 * Card button under the player switch steps through them.
 * The real controller can only report one key at a time: with several fingers down, the most
 * recently pressed key wins, and lifting it falls back to a key that is still held.
 */
class KeypadView(context: Context) : View(context) {

    private companion object {
        /** The part of an overlay card that's shown: below the title strip, above the rounded bottom. */
        const val CROP_TOP = 0.25f
        const val CROP_BOTTOM = 0.92f
        /** Corner radius of the shown card, as a fraction of its width. */
        const val CARD_CORNER = 0.045f
        /** Walnut tone shown until the woodgrain is ready. */
        val WOOD = android.graphics.Color.rgb(0x2A, 0x1B, 0x10)
    }

    private val labels = arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "CLEAR", "0", "ENTER")

    private val keyRects = Array(12) { RectF() }
    private val hitRects = Array(12) { RectF() }
    private val cardRect = RectF()
    private val cardSrc = android.graphics.Rect()
    private val cardSwitchRect = RectF()

    private var overlays: List<Overlays.Overlay> = emptyList()
    private var overlayIndex = 0
    private var overlayPlayer = -1
    private var overlayBitmap: Bitmap? = null
    /** The screen colour behind the card: the card's own background, sampled from its edges. */
    private var wood: Bitmap? = null
    private var overlayLoading: Overlays.Overlay? = null
    private val playerRect = RectF()
    private val pauseRect = RectF()

    private val pointerKey = HashMap<Int, Int>()   // pointer id -> key index (-1 = none)
    private val pressOrder = ArrayList<Int>()      // pointer ids, oldest first
    private var activeKey = -1
    private var pausePointer = -1

    private val gold = Color.rgb(0xD9, 0xB4, 0x5A)
    private val bg = Color.BLACK
    private val keyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x2A, 0x1D, 0x12) }
    private val keyDown = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x7A, 0x5A, 0x1E) }
    private val padFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xC8, 0x46, 0x2F) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; color = gold
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xF1, 0xE2, 0xBF); textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val small = Paint(text).apply { typeface = Typeface.DEFAULT }
    private val pressGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 0xFF, 0xD8, 0x6A) }
    private val pressRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f; color = gold }
    private val cardShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(30f, 0f, 6f, Color.argb(70, 0, 0, 0))
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var cardShader: android.graphics.BitmapShader? = null
    private var cardShaderFor: Bitmap? = null
    private val cardMatrix = android.graphics.Matrix()
    private val tiny = Paint(small).apply { alpha = 170 }

    init {
        Controller.listener = { post { if (overlays.size > 1 && Controller.player != overlayPlayer) pickForPlayer(); invalidate() } }
        isHapticFeedbackEnabled = true
    }

    /** The game's overlay cards (none: the plain keypad). Images load in the background. */
    fun setOverlays(list: List<Overlays.Overlay>) {
        overlays = list
        overlayBitmap = null
        overlayIndex = 0
        pickForPlayer()
        loadOverlay()
    }

    private fun pickForPlayer() {
        overlayPlayer = Controller.player
        val i = Overlays.forPlayer(overlays, overlayPlayer)
        if (i >= 0 && i != overlayIndex) { overlayIndex = i; loadOverlay() }
    }

    private fun loadOverlay() {
        val o = overlays.getOrNull(overlayIndex) ?: return
        overlayLoading = o
        Thread {
            val bmp = try {
                context.contentResolver.openInputStream(o.entry.uri)?.use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { null }
            post {
                if (overlayLoading != o) return@post
                overlayBitmap = bmp
                layout(width, height)
                invalidate()
            }
        }.start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layout(w, h)
        if (w > 0 && h > 0) Woodgrain.warmUp(w, h) { b -> post { if (b.width == width && b.height == height) { wood = b; invalidate() } } }
    }

    private fun layout(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val card = overlayBitmap
        if (card != null) { layoutOverlay(w, h, card); return }
        // Grid: 3 columns x 4 rows, keys slightly wider than tall, centred.
        val pad = h * 0.05f
        val gridH = h - 2 * pad
        val cellW = minOf(gridH / 4f * 1.25f, w * 0.6f / 3f)
        // In a narrow, tall area (a phone upright) the keys don't grow much taller than wide.
        val cellH = minOf(gridH / 4f, cellW * 1.1f)
        val gridW = cellW * 3f
        val left = (w - gridW) / 2f
        val top = (h - cellH * 4f) / 2f
        for (i in 0 until 12) {
            val cx = left + (i % 3) * cellW
            val cy = top + (i / 3) * cellH
            val g = minOf(cellW, cellH) * 0.06f
            keyRects[i].set(cx + g, cy + g, cx + cellW - g, cy + cellH - g)
        }
        val side = (w - gridW) / 2f
        val bw = minOf(side * 0.8f, cellH * 1.6f)   // not stretched when the keypad area is wide
        val bh = minOf(h * 0.24f, bw * 1.1f)
        playerRect.set((side - bw) / 2f, (h - bh) / 2f, (side + bw) / 2f, (h + bh) / 2f)
        pauseRect.set(w - (side + bw) / 2f, (h - bh) / 2f, w - (side - bw) / 2f, (h + bh) / 2f)
        text.textSize = minOf(cellH * 0.34f, cellW * 0.5f)
        small.textSize = minOf(cellH * 0.16f, cellW * 0.2f, bw * 0.2f)
        tiny.textSize = minOf(cellH * 0.11f, bw * 0.13f)
        for (i in 0 until 12) hitRects[i].set(keyRects[i])
    }

    /**
     * The card at full height in the middle, cropped to its control area: the title strip at
     * the top and the rounded bottom are cut off so the keys come out bigger. Key spots on the
     * cards (all drawn on the same template) are centred at 23%, 50% and 77% across and 34.8%,
     * 52.2%, 69.7% and 86.2% down the whole card.
     */
    private fun layoutOverlay(w: Int, h: Int, card: Bitmap) {
        val ch = h.toFloat()
        val span = CROP_BOTTOM - CROP_TOP
        val cw = ch * card.width / (card.height * span)
        cardSrc.set(0, (card.height * CROP_TOP).toInt(), card.width, (card.height * CROP_BOTTOM).toInt())
        cardRect.set((w - cw) / 2f, 0f, (w + cw) / 2f, ch)
        val cols = floatArrayOf(0.23f, 0.5f, 0.77f)
        val rows = floatArrayOf(0.348f, 0.522f, 0.697f, 0.862f)
        fun down(f: Float) = cardRect.top + (f - CROP_TOP) / span * ch
        val stepX = 0.27f * cw
        val stepY = 0.177f / span * ch
        for (i in 0 until 12) {
            val x = cardRect.left + cols[i % 3] * cw
            val y = down(rows[i / 3])
            // Touch areas fill the grid with no gaps (the top and bottom rows reach the card's
            // edges); the press highlight is the key spot.
            val top = if (i < 3) cardRect.top else y - stepY / 2
            val bottom = if (i >= 9) cardRect.bottom else y + stepY / 2
            hitRects[i].set(x - stepX / 2, top, x + stepX / 2, bottom)
            keyRects[i].set(x - 0.125f * cw, y - 0.08f / span * ch, x + 0.125f * cw, y + 0.08f / span * ch)
        }
        val side = cardRect.left
        val bw = minOf(side * 0.84f, ch * 0.3f)
        val bh = minOf(h * 0.22f, bw * 1.1f)
        playerRect.set((side - bw) / 2f, (h - bh) / 2f, (side + bw) / 2f, (h + bh) / 2f)
        pauseRect.set(w - (side + bw) / 2f, (h - bh) / 2f, w - (side - bw) / 2f, (h + bh) / 2f)
        val gap = bh * 0.25f
        cardSwitchRect.set(playerRect.left, playerRect.bottom + gap, playerRect.right, playerRect.bottom + gap + bh * 0.7f)
        text.textSize = bw * 0.34f
        small.textSize = bw * 0.17f
        tiny.textSize = bw * 0.13f
    }

    override fun onDraw(canvas: Canvas) {
        val card = overlayBitmap
        canvas.drawColor(if (card != null) WOOD else bg)
        if (card != null) {
            // The same walnut as the menu; the left half is the right half mirrored, so the
            // grain is symmetrical either side of the card.
            wood?.let {
                val mid = width / 2f
                canvas.save(); canvas.clipRect(mid, 0f, width.toFloat(), height.toFloat())
                canvas.drawBitmap(it, 0f, 0f, null); canvas.restore()
                canvas.save(); canvas.clipRect(0f, 0f, mid, height.toFloat())
                canvas.scale(-1f, 1f, mid, 0f); canvas.drawBitmap(it, 0f, 0f, null); canvas.restore()
            }
            // A soft shadow round the card so it seems to sit on the background.
            cardShadow.color = WOOD
            // Rounded corners, drawn as a mask over the card (the image file is untouched).
            val radius = cardRect.width() * CARD_CORNER
            canvas.drawRoundRect(cardRect, radius, radius, cardShadow)
            if (cardShaderFor !== card) {
                cardShaderFor = card
                cardShader = android.graphics.BitmapShader(card, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            }
            cardMatrix.setRectToRect(android.graphics.RectF(cardSrc), cardRect, android.graphics.Matrix.ScaleToFit.FILL)
            cardShader?.setLocalMatrix(cardMatrix)
            bitmapPaint.shader = cardShader
            canvas.drawRoundRect(cardRect, radius, radius, bitmapPaint)
            bitmapPaint.shader = null
            if (activeKey >= 0) {
                val r = keyRects[activeKey]
                canvas.drawRoundRect(r, 30f, 30f, pressGlow)
                canvas.drawRoundRect(r, 30f, 30f, pressRing)
            }
            // Games with several cards: which one is showing; tap to switch.
            if (overlays.size > 1) drawButton(canvas, cardSwitchRect, "CARD ${overlayIndex + 1}/${overlays.size}", "", false)
            drawButton(canvas, playerRect, "P${Controller.player + 1}", "switch", false)
            drawButton(canvas, pauseRect, "PAUSE", "", pausePointer >= 0)
            return
        }
        val grid = RectF(keyRects[0].left, keyRects[0].top, keyRects[11].right, keyRects[11].bottom)
        grid.inset(-16f, -16f)
        canvas.drawRoundRect(grid, 24f, 24f, padFill)
        for (i in 0 until 12) {
            val r = keyRects[i]
            canvas.drawRoundRect(r, 18f, 18f, if (i == activeKey) keyDown else keyFill)
            canvas.drawRoundRect(r, 18f, 18f, stroke)
            val p = if (labels[i].length > 1) small else text
            canvas.drawText(labels[i], r.centerX(), r.centerY() - (p.descent() + p.ascent()) / 2, p)
        }
        drawButton(canvas, playerRect, "P${Controller.player + 1}", "switch", false)
        drawButton(canvas, pauseRect, "PAUSE", "", pausePointer >= 0)
    }

    private fun drawButton(c: Canvas, r: RectF, label: String, sub: String, down: Boolean) {
        c.drawRoundRect(r, 24f, 24f, if (down) keyDown else keyFill)
        c.drawRoundRect(r, 24f, 24f, stroke)
        val p = if (label.length > 2) small else text
        c.drawText(label, r.centerX(), r.centerY() - (p.descent() + p.ascent()) / 2, p)
        if (sub.isNotEmpty()) c.drawText(sub, r.centerX(), r.bottom - tiny.textSize * 0.8f, tiny)
    }

    private fun keyAt(x: Float, y: Float): Int = hitRects.indexOfFirst { it.contains(x, y) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                when {
                    playerRect.contains(x, y) -> {
                        Controller.setKeypad(-1)
                        Controller.setPlayer(1 - Controller.player)
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    overlayBitmap != null && overlays.size > 1 && cardSwitchRect.contains(x, y) -> {
                        overlayIndex = (overlayIndex + 1) % overlays.size
                        loadOverlay()
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    pauseRect.contains(x, y) -> {
                        pausePointer = id
                        Controller.setTouchPause(true)
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    else -> {
                        pointerKey[id] = keyAt(x, y)
                        pressOrder.remove(id); pressOrder.add(id)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    if (pointerKey.containsKey(id)) {
                        val k = keyAt(e.getX(i), e.getY(i))
                        if (k != pointerKey[id]) {
                            pointerKey[id] = k
                            pressOrder.remove(id); pressOrder.add(id)  // sliding onto a key = new press
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL)
                    (0 until e.pointerCount).map { e.getPointerId(it) } else listOf(e.getPointerId(e.actionIndex))
                for (id in ids) {
                    pointerKey.remove(id); pressOrder.remove(id)
                    if (id == pausePointer) { pausePointer = -1; Controller.setTouchPause(false) }
                }
                if (e.actionMasked != MotionEvent.ACTION_POINTER_UP) {
                    pointerKey.clear(); pressOrder.clear()
                    if (pausePointer >= 0) { pausePointer = -1; Controller.setTouchPause(false) }
                }
            }
        }
        updateActiveKey()
        invalidate()
        return true
    }

    private fun updateActiveKey() {
        val k = pressOrder.asReversed().map { pointerKey[it] ?: -1 }.firstOrNull { it >= 0 } ?: -1
        if (k != activeKey) {
            activeKey = k
            Controller.setKeypad(k)
            if (k >= 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }
}

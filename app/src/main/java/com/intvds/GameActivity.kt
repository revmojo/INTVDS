package com.intvds

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.lang.ref.WeakReference

/** Top (default) display: runs the game. Shows [BottomScreen] on the bottom display. */
class GameActivity : Activity(), SurfaceHolder.Callback {

    private var running = false
    val inGame get() = running
    /** The step-by-step setup is on the top screen (the bottom screen shows the animated logo). */
    val inSetup get() = !running && wizardStep >= 0
    var selectedName: String? = null
        private set
    var selectedArt: android.net.Uri? = null
        private set
    /** Year, publisher, genre, players of the selected game, if scraped. */
    var selectedInfo: String? = null
        private set
    private var scrapedInfo: Map<String, Scraper.Info> = emptyMap()
    private var scraping = false
    private var selectedEntry: Folders.Entry? = null
    /** Name of the running game, for its save state file. */
    private var currentGame: String? = null
    /** File name of the running game in the game folder (for its scraped info and manual). */
    private var currentFile: String? = null
    /** The running game's controller overlay cards, from the overlays folder. */
    var currentOverlays: List<Overlays.Overlay> = emptyList()
        private set
    /** Title screen and screenshot of the selected game, if scraped. */
    var selectedScreens: List<android.net.Uri> = emptyList()
        private set
    /** Whether the selected game has a manual to show. */
    val selectedDescription get() = selectedEntry?.let { scrapedInfo[it.name]?.description }
    val selectedHasManual get() = selectedEntry?.let { scrapedInfo[it.name]?.manual } != null
    private var manualView: Page? = null   // a manual or the About page
    val manualOpen get() = manualView != null
    private var keypadDisplayId = -1
    private var bottomScreen: BottomScreen? = null

    /**
     * No second screen (a foldable, a phone, a tablet): the game and the keypad share this
     * window, split by [SplitLayout], with the keypad side in [splitPane].
     */
    private var singleScreen = false
    private var split: SplitLayout? = null
    private var splitPane: SecondPane? = null
    private val windowInfo by lazy {
        androidx.window.java.layout.WindowInfoTrackerCallbackAdapter(androidx.window.layout.WindowInfoTracker.getOrCreate(this))
    }
    private val foldListener = androidx.core.util.Consumer<androidx.window.layout.WindowLayoutInfo> { info ->
        val fold = info.displayFeatures.filterIsInstance<androidx.window.layout.FoldingFeature>().firstOrNull()
        Log.i(TAG, "fold: ${fold?.let { "${it.state} ${it.orientation} ${it.bounds} separating=${it.isSeparating}" } ?: "none"}")
        split?.fold = fold
    }
    private val padListener = object : android.hardware.input.InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = updateTouchControls()
        override fun onInputDeviceChanged(deviceId: Int) = updateTouchControls()
        override fun onInputDeviceRemoved(deviceId: Int) {
            if (!Controller.padConnected()) Controller.forgetPad()
            updateTouchControls()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        Woodgrain.warmUp()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView // make sure the decor exists before touching the insets controller

        val here = display!!
        val roles = Displays.roles(this)
        if (roles == null) {
            // One screen (a foldable, a phone): the game and the keypad share it.
            singleScreen = true
            Log.i(TAG, "single screen: game and keypad share ${here.name}")
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            splitPane = SecondPane(this, this)
            Controller.onPadUsed = ::updateTouchControls
            getSystemService(android.hardware.input.InputManager::class.java).registerInputDeviceListener(padListener, null)
            updateTouchControls()
        }
        // Opened on the keypad screen (or a smaller one): reopen on the game screen. Once only, so a device that won't move us can't loop.
        if (roles != null && roles.game.displayId != here.displayId && !intent.getBooleanExtra(EXTRA_MOVED, false)) {
            Log.i(TAG, "moving to display ${roles.game.displayId} (${roles.game.name})")
            val again = Intent(intent).putExtra(EXTRA_MOVED, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            finish()
            startActivity(again, android.app.ActivityOptions.makeBasic().setLaunchDisplayId(roles.game.displayId).toBundle())
            return
        }
        if (roles != null) {
            keypadDisplayId = roles.keypad.displayId
            Log.i(TAG, "game on ${here.name} (${Displays.type(here)}), keypad on display $keypadDisplayId")
        }

        val fromIntent = intent.getStringExtra(EXTRA_ROM)   // adb testing: an absolute path
        if (fromIntent != null) {
            val bios = folders.prepareBios()
            if (bios != null) { currentGame = File(fromIntent).nameWithoutExtension; currentOverlays = emptyList(); start(bios, File(fromIntent)); return }
        }
        if (intent.getBooleanExtra(EXTRA_SETUP, false)) { showWizard(0); return }   // adb: the setup steps
        showHome()
    }

    private val folders by lazy { Folders(this) }

    /** First launch (or a folder went missing): set up folders. Otherwise: pick a game. */
    private fun showHome() {
        if (folders.biosReady() && folders.get(Folders.Kind.ROMS) != null) showLibrary() else showWizard(0)
    }

    // ---------- first-launch setup, one step at a time ----------

    /** The setup step on screen, or -1 when the step-by-step setup isn't showing. */
    private var wizardStep = -1

    /** After a folder pick or the ScreenScraper dialog: back to whichever setup screen was up. */
    private fun refreshSetup() { if (wizardStep >= 0) showWizard(wizardStep) else showSetup() }

    private class Step(
        val title: String,
        val body: String,
        val optional: Boolean,
        val kind: Folders.Kind? = null,
        val req: Int = 0,
    )

    private val steps by lazy { listOf(
        Step("Welcome to INTVDS", (if (singleScreen) "Intellivision with its keypad: the game on one half of the screen, the keypad and overlay on the other."
            else "Intellivision on two screens: the game on top, the keypad and overlay below.") + "\n\n" +
            "INTVDS doesn't include the BIOS or any games. The next steps point it at your folders. Only the first " +
            "two are needed, and you can change them later under Back › Folders.", optional = false),
        Step("BIOS", "Choose the folder that holds the Intellivision BIOS files exec.bin and grom.bin.",
            optional = false, kind = Folders.Kind.BIOS, req = REQ_BIOS),
        Step("Games", "Choose the folder with your games (.int, .bin, .rom or .zip files).",
            optional = false, kind = Folders.Kind.ROMS, req = REQ_ROMS),
        Step("Box art", "Optional. A folder of cover images named like the games. Without one, games show as " +
            "title tiles; you can also download covers later with Back › Scrape art & info.",
            optional = true, kind = Folders.Kind.ART, req = REQ_ART),
        Step("Overlays", "Optional. A folder of controller overlay images, one per game, named like the game. " +
            "The game's overlay then shows on the bottom screen while you play.",
            optional = true, kind = Folders.Kind.OVERLAYS, req = REQ_OVERLAYS),
        Step("Save states", "Optional. Where saved states go, e.g. RetroArch's states folder. Without one they " +
            "stay inside INTVDS.", optional = true, kind = Folders.Kind.STATES, req = REQ_STATES),
        Step("ScreenScraper", "Optional. With a free screenscraper.fr account, scraping also fetches game " +
            "descriptions and art or manuals libretro doesn't have.", optional = true),
        Step("All set", "", optional = false),
    ) }

    /** Status line for a step, and whether it is satisfied (shown in gold). */
    private fun stepStatus(i: Int): Pair<String, Boolean> {
        val st = steps[i]
        val uri = st.kind?.let { folders.get(it) }
        return when (st.kind) {
            Folders.Kind.BIOS -> when {
                uri == null -> "Not chosen yet" to false
                folders.biosReady() -> "${folders.label(uri)}  ✓ exec.bin and grom.bin found" to true
                else -> "${folders.label(uri)}  ✗ exec.bin and grom.bin aren't both here" to false
            }
            Folders.Kind.ROMS -> {
                val n = if (uri == null) 0 else folders.roms().size
                when {
                    uri == null -> "Not chosen yet" to false
                    n == 0 -> "${folders.label(uri)}  ✗ no games found here" to false
                    else -> "${folders.label(uri)}  ✓ $n game${if (n == 1) "" else "s"}" to true
                }
            }
            Folders.Kind.ART -> if (uri == null) "Not chosen" to false else folders.art().size.let { "${folders.label(uri)}  ✓ $it image${if (it == 1) "" else "s"}" to (it > 0) }
            Folders.Kind.OVERLAYS -> if (uri == null) "Not chosen" to false else folders.overlays().size.let { "${folders.label(uri)}  ✓ $it overlay${if (it == 1) "" else "s"}" to (it > 0) }
            Folders.Kind.STATES -> if (uri == null) "Not chosen" to false else "${folders.label(uri)}  ✓" to true
            else -> if (i == 6) {
                val ss = ScreenScraper.account(this)
                if (ss != null) "Account: ${ss.user}  ✓" to true else "Not set up" to false
            } else "" to false
        }
    }

    /** Thor-sized pixels scaled to the game screen (see [Ui]). */
    private fun d(px: Int) = Ui.px(this, px)

    private fun showWizard(step: Int) {
        library = null
        wizardStep = step.coerceIn(0, steps.size - 1)
        val i = wizardStep
        val st = steps[i]
        val last = i == steps.size - 1
        val (status, ok) = stepStatus(i)
        val canGo = when (st.kind) {
            Folders.Kind.BIOS -> ok
            Folders.Kind.ROMS -> ok
            else -> true
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(72), d(56), d(72), d(56))
            minimumHeight = d(700)   // the same size on every step, so it doesn't jump about
            background = object : android.graphics.drawable.BitmapDrawable(resources, Woodgrain.bitmap()) {
                override fun getIntrinsicWidth() = -1
                override fun getIntrinsicHeight() = -1
            }.apply { isFilterBitmap = true }
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, d(32).toFloat())
            }
            clipToOutline = true
            elevation = 24f
        }
        // Progress: one dot per step, the current one gold.
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (d in steps.indices) addView(View(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (d == i) GOLD else if (d < i) Color.rgb(0x8A, 0x72, 0x45) else Color.rgb(0x4A, 0x36, 0x24))
                }
            }, LinearLayout.LayoutParams(d(18), d(18)).apply { marginEnd = d(14) })
            addView(label(if (i in 1 until steps.size - 1) "Step $i of ${steps.size - 2}" + if (st.optional) "  ·  optional" else "" else "", 16f, dim = true, center = false)
                .apply { setPadding(d(16), 0, 0, 0) })
        })
        card.addView(label(st.title, 26f, center = false).apply {
            typeface = HeaderFont.get(this@GameActivity); setPadding(0, d(36), 0, d(20))
        })
        val body = if (last) {
            val (romsText, _) = stepStatus(2)
            "INTVDS is ready: ${romsText.substringAfter("✓ ", romsText)} found." +
                "\n\nIn the library, the d-pad or a tap moves between games and A (or tapping the highlighted one) plays. " +
                "Back opens the menu: scrape art & info, change the view, the CRT filter, folders and more."
        } else st.body
        card.addView(label(body, 19f, center = false).apply { setLineSpacing(0f, 1.15f) })

        var firstFocus: View? = null
        if (st.kind != null || i == 6) {
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, d(36), 0, 0)
                val choose = wizButton(if (i == 6) "Set up account…" else if (st.kind?.let { folders.get(it) } != null) "Change folder…" else "Choose folder…", primary = !ok) {
                    if (i == 6) screenScraperDialog() else pick(st.kind!!, st.req)
                }
                addView(choose)
                addView(label(status, 18f, dim = !ok, center = false).apply {
                    if (ok) setTextColor(GOLD); setPadding(d(32), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (!ok) firstFocus = choose
            })
        }

        card.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        // Back · (Skip) · Next
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(48), 0, 0)
        }
        if (i > 0) nav.addView(wizButton("Back", primary = false) { showWizard(i - 1) })
        nav.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (st.optional && !ok) nav.addView(wizButton("Skip", primary = false) { showWizard(i + 1) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = d(24) })
        val next = wizButton(when { last -> "Open the library"; i == 0 -> "Get started"; else -> "Next" }, primary = true) {
            if (last) { wizardStep = -1; showLibrary() } else showWizard(i + 1)
        }.apply { isEnabled = canGo; alpha = if (canGo) 1f else 0.4f }
        nav.addView(next)
        card.addView(nav, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val root = FrameLayout(this).apply {
            setBackgroundColor(BG)
            setPadding(0, d(64), 0, d(64))   // keeps the card off the top and bottom of the screen
            addView(card, FrameLayout.LayoutParams(minOf(d(1240), (Ui.gameWidth(this@GameActivity) * 0.92f).toInt()), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        hideSystemBars()
        // On one screen the game half can be short (a foldable in tabletop), so the card scrolls.
        setContentView(if (!singleScreen) root else android.widget.ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        })
        wizardStep = i   // setContentView paths may reset it
        showKeypad()
        refreshPane()
        (if (canGo && firstFocus == null) next else firstFocus ?: next).requestFocus()
        refreshPane()
    }

    /** A setup button: gold when it's the main action, outlined otherwise; a shining ring when focused. */
    private fun wizButton(text: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 20f
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        gravity = Gravity.CENTER
        setPadding(d(44), d(22), d(44), d(22))
        setTextColor(if (primary) Color.rgb(0x2A, 0x1B, 0x10) else Color.rgb(0xF1, 0xE7, 0xD6))
        val corner = d(16).toFloat()
        background = android.graphics.drawable.StateListDrawable().apply {
            if (primary) {
                // Solid gold with the same shine as the highlights; a shining ring, tilted the other way, when focused.
                addState(intArrayOf(android.R.attr.state_focused), ShineFill(corner, 7f))
                addState(intArrayOf(), ShineFill(corner))
            } else {
                val fill = Color.argb(120, 0, 0, 0)
                addState(intArrayOf(android.R.attr.state_focused),
                    ShineRing(corner, 6f, horizontal = true, fill = fill).also { it.on = true })
                addState(intArrayOf(), android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = corner; setColor(fill); setStroke(2, GOLD)
                })
            }
        }
        setOnClickListener { onClick() }
    }


    private fun showSetup() {
        library = null
        wizardStep = -1
        refreshPane()   // the setup animation, if it was showing, gives way
        val bios = folders.get(Folders.Kind.BIOS)
        val roms = folders.get(Folders.Kind.ROMS)
        val biosOk = folders.biosReady()
        val romCount = folders.roms().size

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            setPadding(120, 60, 120, 60)
        }
        col.addView(label("Choose your folders", 24f).apply { typeface = HeaderFont.get(this@GameActivity) })
        col.addView(label("INTVDS never ships BIOS or game files. Pick the folders on this device where yours are.", 18f, dim = true))
        col.addView(spacer(), LinearLayout.LayoutParams(1, 40))
        col.addView(rowWrap(row(
            "BIOS folder (exec.bin and grom.bin)",
            when {
                bios == null -> "Not chosen"
                biosOk -> "${folders.label(bios)}  ✓ both files found"
                else -> "${folders.label(bios)}  ✗ exec.bin and grom.bin not both found here"
            },
            biosOk
        ) { pick(Folders.Kind.BIOS, REQ_BIOS) }))
        col.addView(rowWrap(row(
            "Game folder (.int, .bin, .rom or .zip)",
            if (roms == null) "Not chosen" else "${folders.label(roms)}  ·  $romCount game${if (romCount == 1) "" else "s"}",
            roms != null && romCount > 0
        ) { pick(Folders.Kind.ROMS, REQ_ROMS) }))
        val art = folders.get(Folders.Kind.ART)
        val artCount = if (art == null) 0 else folders.art().size
        col.addView(rowWrap(row(
            "Box art folder (optional: covers named like the games)",
            if (art == null) "Not chosen: games show as title tiles"
            else "${folders.label(art)}  ·  $artCount image${if (artCount == 1) "" else "s"}",
            art != null && artCount > 0
        ) { pick(Folders.Kind.ART, REQ_ART) }))
        val states = folders.get(Folders.Kind.STATES)
        val overlays = folders.get(Folders.Kind.OVERLAYS)
        val overlayCount = if (overlays == null) 0 else folders.overlays().size
        col.addView(rowWrap(row(
            "Overlays folder (optional: keypad cards for the games)",
            if (overlays == null) "Not chosen: games use the plain keypad"
            else "${folders.label(overlays)}  ·  $overlayCount overlay${if (overlayCount == 1) "" else "s"}",
            overlays != null && overlayCount > 0
        ) { pick(Folders.Kind.OVERLAYS, REQ_OVERLAYS) }))
        col.addView(rowWrap(row(
            "Save states folder (optional: e.g. RetroArch's states folder)",
            if (states == null) "Not chosen: states stay inside INTVDS" else folders.label(states),
            states != null
        ) { pick(Folders.Kind.STATES, REQ_STATES) }))
        val ss = ScreenScraper.account(this)
        val ssUser = ScreenScraper.saved(this, "user")
        col.addView(rowWrap(row(
            "ScreenScraper account (optional: descriptions and more art)",
            when {
                ss != null -> "Account: ${ss.user}  ·  used when you scrape"
                ssUser.isNotEmpty() -> "$ssUser  ·  also needs a developer ID (Set up… to add it)"
                else -> "Not set: scraping uses libretro's databases only"
            },
            ss != null, button = "Set up…"
        ) { screenScraperDialog() }))
        col.addView(spacer(), LinearLayout.LayoutParams(1, 40))
        val go = Button(this).apply {
            text = "Continue"
            textSize = 22f
            isEnabled = biosOk && roms != null
            setOnClickListener { showLibrary() }
        }
        col.addView(go, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        hideSystemBars()
        setContentView(android.widget.ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        })
        if (go.isEnabled) go.requestFocus()
    }

    private fun row(title: String, status: String, ok: Boolean, button: String = "Choose…", onPick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 24, 0, 24)
            val text = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 22f, bold = true, center = false))
                addView(label(status, 18f, dim = !ok, center = false).apply { if (ok) setTextColor(GOLD) })
            }
            addView(Button(context).apply { this.text = button; textSize = 20f; setOnClickListener { onPick() } },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = 40 })
            addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

    /**
     * The optional ScreenScraper account: the user's own login, plus ScreenScraper's developer
     * ID for the app when this build doesn't carry one. "Check" signs in to test it.
     */
    private fun screenScraperDialog() {
        val pad = 48
        fun field(hint: String, value: String, secret: Boolean) = android.widget.EditText(this).apply {
            this.hint = hint
            setText(value)
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                (if (secret) android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            typeface = android.graphics.Typeface.DEFAULT   // password fields otherwise switch to monospace
        }
        val user = field("Username", ScreenScraper.saved(this, "user"), false)
        val pass = field("Password", ScreenScraper.saved(this, "password"), true)
        val devId = field("Developer ID", ScreenScraper.saved(this, "devid"), false)
        val devPass = field("Developer password", ScreenScraper.saved(this, "devpassword"), true)
        val status = TextView(this).apply { textSize = 15f; setPadding(0, 16, 0, 0) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 24, pad, 0)
            addView(TextView(context).apply {
                textSize = 15f
                text = "Your free screenscraper.fr account. INTVDS uses it when you scrape, for game descriptions " +
                    "and art or manuals libretro doesn't have. It's kept on this device only."
            })
            addView(user); addView(pass)
            if (!ScreenScraper.buildHasDevId) {
                addView(TextView(context).apply {
                    textSize = 15f
                    setPadding(0, 20, 0, 0)
                    text = "ScreenScraper also asks each app for a developer ID. This copy of INTVDS doesn't have one, " +
                        "so enter one you got from ScreenScraper."
                })
                addView(devId); addView(devPass)
            }
            addView(status)
        }
        val save = {
            ScreenScraper.save(this, user.text.toString(), pass.text.toString(), devId.text.toString(), devPass.text.toString())
        }
        val scroll = android.widget.ScrollView(this).apply { addView(col) }
        fun say(text: String) { status.text = text; scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) } }
        val dialog = AlertDialog.Builder(this)
            .setTitle("ScreenScraper account")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ -> save(); if (!running) refreshSetup() }
            .setNeutralButton("Check", null)
            .setNegativeButton("Remove") { _, _ -> ScreenScraper.save(this, "", "", "", ""); if (!running) refreshSetup() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                save()
                val account = ScreenScraper.account(this)
                if (account == null) { say("Fill in every field first."); return@setOnClickListener }
                say("Checking…")
                Thread {
                    val result = ScreenScraper(account).check()
                    runOnUiThread { say(result) }
                }.start()
            }
        }
        dialog.show()
    }

    private fun rowWrap(v: LinearLayout) = v.also {
        it.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun label(t: String, size: Float, bold: Boolean = false, dim: Boolean = false, center: Boolean = true) =
        TextView(this).apply {
            text = t
            textSize = size
            setTextColor(if (dim) Color.rgb(0xB5, 0xA4, 0x8E) else Color.rgb(0xF1, 0xE7, 0xD6))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (center) gravity = Gravity.CENTER
            setPadding(0, 6, 0, 6)
        }

    private fun spacer() = android.view.View(this).apply { minimumHeight = 40 }

    @Suppress("DEPRECATION")
    private fun pick(kind: Folders.Kind, req: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                (if (kind.write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
        folders.get(kind)?.let { i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) }
        startActivityForResult(i, req)
    }

    @Deprecated("Plain Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            folders.set(when (requestCode) {
                REQ_BIOS -> Folders.Kind.BIOS
                REQ_ART -> Folders.Kind.ART
                REQ_STATES -> Folders.Kind.STATES
                REQ_OVERLAYS -> Folders.Kind.OVERLAYS
                else -> Folders.Kind.ROMS
            }, uri)
        }
        if (!running) refreshSetup()
    }

    private var library: LibraryView? = null
    private var libraryPos = 0

    /** Main screen: the game folder as box-art tiles. Lists folders off the UI thread. */
    private fun showLibrary() {
        library = null
        wizardStep = -1
        hideSystemBars()
        setContentView(TextView(this).apply {
            text = "Loading library…"; textSize = 22f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(0xB5, 0xA4, 0x8E)); setBackgroundColor(BG)
        })
        Thread {
            val all = folders.roms()
            // Art from the box art folder wins over scraped art.
            val art = Scraper(this).art() + folders.art()
            val info = Scraper(this).info()
            val categories = all.associateWith { Category.of(Folders.displayName(it), info[it.name]?.genre) }
            val filter = libraryFilter
            val games = gamesFor(filter, all, categories)
            runOnUiThread {
                if (running || isFinishing) return@runOnUiThread
                scrapedInfo = info
                val view = LibraryView(this, games, art, ::launch, { showSetup() }, libraryMode, { m ->
                    libraryMode = m
                    library?.let { libraryPos = it.current }
                    showLibrary()
                }, { e, uri ->
                    selectedEntry = e
                    selectedName = Folders.displayName(e)
                    selectedArt = uri
                    selectedInfo = scrapedInfo[e.name]?.line()?.ifEmpty { null }
                    selectedScreens = Scraper(this).screens(Folders.displayName(e))
                    refreshPane()
                }, filterLabel(filter), {
                    // Counted when the menu opens, so favourites changed since are included.
                    val counts = categories.values.groupingBy { it }.eachCount()
                    val choices = ArrayList<LibraryView.Filter>()
                    fun add(key: String?, label: String, n: Int) {
                        choices += LibraryView.Filter(label, n, key == filter) { libraryFilter = key; libraryPos = 0; showLibrary() }
                    }
                    add(null, "All games", all.size)
                    gamesFor(FAVORITES, all, categories).size.let { if (it > 0 || filter == FAVORITES) add(FAVORITES, "Favorites", it) }
                    gamesFor(RECENT, all, categories).size.let { if (it > 0 || filter == RECENT) add(RECENT, "Recently played", it) }
                    for (c in Category.entries) counts[c]?.let { add(c.name, c.label, it) }
                    choices
                }, MyGames.favorites(this))
                library = view
                setContentView(view)
                if (games.isNotEmpty()) {
                    val pos = libraryPos.coerceIn(0, games.size - 1)
                    // The grid only reports selections made with keys, so seed the first one here.
                    view.jumpTo(pos)
                    view.focusContent()
                }
                showKeypad()
                refreshPane()
            }
        }.start()
    }

    /** Bottom screen "Play" (tap or A while it has focus). */
    fun playSelected() { if (!running) selectedEntry?.let(::launch) }


    private fun launch(entry: Folders.Entry) {
        library?.let { libraryPos = it.current }
        MyGames.played(this, entry.name)
        val bios = folders.prepareBios()
        if (bios == null) { showSetup(); return }
        val rom = try { folders.prepareRom(entry) } catch (e: Exception) { Log.e(TAG, "copy failed", e); null }
        if (rom == null) { showNotice("Couldn't read the game", entry.name); return }
        // Named after the file in the game folder (the .zip, if zipped), like RetroArch.
        currentGame = Folders.displayName(entry)
        currentFile = entry.name
        currentOverlays = try {
            Overlays.forGame(folders.overlays(), currentGame, scrapedInfo[entry.name]?.name)
        } catch (e: Exception) { Log.w(TAG, "overlays", e); emptyList() }
        Log.i(TAG, "overlays for $currentGame: ${currentOverlays.joinToString { it.name }}")
        start(bios, rom)
    }

    private fun start(biosDir: File, rom: File) {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val surface = GameSurfaceView(this)
        surface.mode = pictureMode
        gameSurface = surface
        surface.holder.addCallback(this)
        root.addView(surface, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        setContentView(root)

        Native.setCrt(crt)
        if (!Native.load(biosDir.absolutePath, rom.absolutePath)) {
            showNotice("Couldn't load the game", rom.name)
            return
        }
        running = true
        Log.i(TAG, "started ${rom.name}, keypad display $keypadDisplayId")
        showKeypad()
        refreshPane()
    }

    /** Puts the keypad (or, in the library, the selected game) on the bottom display. */
    private fun showKeypad() {
        if (keypadDisplayId < 0 || bottomScreen?.isShowing == true || isFinishing) return
        val display = getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(keypadDisplayId) ?: return
        try {
            bottomScreen = BottomScreen(this, display).also { it.show() }
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.e(TAG, "can't show the keypad on display $keypadDisplayId", e)
            bottomScreen = null
        }
    }

    /** Matches the keypad screen (or, on one screen, the keypad half) to what the game screen shows. */
    private fun refreshPane() {
        bottomScreen?.refresh()
        splitPane?.refresh()
    }

    private val paneZoomed get() = bottomScreen?.zoomed == true || splitPane?.zoomed == true

    /**
     * On screen controls: "auto" (shown unless a game controller is connected or has been used),
     * "on" or "off". Only for single-screen devices; the Thor has its own controls.
     */
    private var touchSetting: String
        get() = getSharedPreferences("settings", MODE_PRIVATE).getString("touch_controls", "auto") ?: "auto"
        set(v) {
            getSharedPreferences("settings", MODE_PRIVATE).edit().putString("touch_controls", v).apply()
            updateTouchControls()
        }

    private fun updateTouchControls() {
        val pane = splitPane ?: return
        pane.touchControls = when (touchSetting) {
            "on" -> true
            "off" -> false
            else -> !Controller.padConnected() && !Controller.padSeen
        }
    }

    /** The split moved (folded, unfolded, turned): lay out the library or setup again for the new size. */
    private fun areasChanged() {
        if (running || isFinishing) return
        if (library != null) { library?.let { libraryPos = it.current }; showLibrary() }
        else if (wizardStep >= 0) showWizard(wizardStep)
    }

    override fun onStart() {
        super.onStart()
        if (singleScreen) windowInfo.addWindowLayoutInfoListener(this, mainExecutor, foldListener)
    }

    private fun hideKeypad() {
        bottomScreen?.dismiss()
        bottomScreen = null
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        hideSystemBars()
        if (running && !menuOpen && !manualOpen) Native.setPaused(false)
        if (running || library != null || wizardStep >= 0) showKeypad()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        if (running) { Controller.releaseAll(); Native.setPaused(true) }
    }

    override fun onStop() {
        super.onStop()
        // The game left the screen: close the keypad too. It comes back in onResume.
        hideKeypad()
        if (singleScreen) { windowInfo.removeWindowLayoutInfoListener(foldListener); Controller.setKeypad(-1) }
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (isTopResumedActivity && (running || library != null || wizardStep >= 0)) showKeypad()
    }

    override fun onDestroy() {
        super.onDestroy()
        hideKeypad()
        if (running && isFinishing) {
            Native.setSurface(null)
            Native.stop()
            running = false
        }
        if (current?.get() === this) current = null
        if (singleScreen) {
            getSystemService(android.hardware.input.InputManager::class.java).unregisterInputDeviceListener(padListener)
            if (Controller.onPadUsed == (::updateTouchControls)) Controller.onPadUsed = null
        }
    }

    // ---------- settings menu (the handheld's Back button) ----------

    private val drawer by lazy { SettingsDrawer(this).also { it.onClosed = ::menuClosed } }
    private var screenRoot: FrameLayout? = null
    val menuOpen get() = screenRoot != null && drawer.isOpen

    /** Every screen goes under the settings drawer, so the menu can open over any of them. */
    override fun setContentView(view: View) {
        val root = screenRoot ?: FrameLayout(this).also {
            screenRoot = it
            val pane = splitPane
            if (pane == null) super.setContentView(it)
            else super.setContentView(SplitLayout(this, it, pane).also { s -> split = s; s.onAreasChanged = ::areasChanged })
        }
        manualView?.close()
        root.removeAllViews()
        drawer.dismissNow()
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(drawer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /** Back (from either screen): opens the menu, or closes it if it's open. */
    private var gameSurface: GameSurfaceView? = null

    /** Shape and scaling of the game picture (see [GameSurfaceView.Mode]). Remembered between runs. */
    private var pictureMode: GameSurfaceView.Mode
        get() = getSharedPreferences("settings", MODE_PRIVATE).getString("picture", null)
            ?.let { n -> GameSurfaceView.Mode.entries.firstOrNull { it.name == n } } ?: GameSurfaceView.Mode.FILL
        set(m) {
            getSharedPreferences("settings", MODE_PRIVATE).edit().putString("picture", m.name).apply()
            gameSurface?.mode = m
        }

    /** How the library shows the games (see [LibraryView.Mode]). Remembered between runs. */
    private var libraryMode: LibraryView.Mode
        get() = getSharedPreferences("settings", MODE_PRIVATE).getString("library_view", null)
            ?.let { n -> LibraryView.Mode.entries.firstOrNull { it.name == n } } ?: LibraryView.Mode.GRID
        set(m) { getSharedPreferences("settings", MODE_PRIVATE).edit().putString("library_view", m.name).apply() }

    /**
     * The library's filter: a [Category] name, [FAVORITES] or [RECENT]; null shows every game.
     * Remembered between runs.
     */
    private var libraryFilter: String?
        get() = getSharedPreferences("settings", MODE_PRIVATE).getString("library_category", null)
        set(f) {
            getSharedPreferences("settings", MODE_PRIVATE).edit().apply {
                if (f == null) remove("library_category") else putString("library_category", f)
            }.apply()
        }

    private fun filterLabel(f: String?): String? = when (f) {
        null -> null
        FAVORITES -> "Favorites"
        RECENT -> "Recently played"
        else -> Category.entries.firstOrNull { it.name == f }?.label
    }

    /** The games a filter shows. Recently played comes newest first; the rest keep folder order. */
    private fun gamesFor(f: String?, all: List<Folders.Entry>, categories: Map<Folders.Entry, Category>): List<Folders.Entry> =
        when (f) {
            null -> all
            FAVORITES -> MyGames.favorites(this).let { fav -> all.filter { it.name in fav } }
            RECENT -> all.associateBy { it.name }.let { byName -> MyGames.recent(this).mapNotNull { byName[it] } }
            else -> all.filter { categories[it]?.name == f }
        }

    /** Adds or removes the highlighted game from favourites (Back menu, X in the library, or the bottom screen's heart). */
    fun toggleFavorite() {
        val e = selectedEntry ?: return
        val on = !MyGames.isFavorite(this, e.name)
        MyGames.setFavorite(this, e.name, on)
        library?.setFavorite(e, on)
        refreshPane()
        toast(if (on) "Added to favorites" else "Removed from favorites")
    }

    val selectedIsFavorite get() = selectedEntry?.let { MyGames.isFavorite(this, it.name) } == true

    /** CRT look for the game picture (scanlines, mask, curvature). Remembered between runs. */
    private var crt: Boolean
        get() = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("crt", false)
        set(on) {
            getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("crt", on).apply()
            Native.setCrt(on)
        }

    fun toggleMenu() {
        if (keypadDisplayId < 0 && !singleScreen) { finish(); return }
        if (drawer.isOpen) { drawer.close(); return }
        if (running) { Controller.releaseAll(); Native.setPaused(true) }   // the game waits under the menu
        val items = ArrayList<SettingsDrawer.Item>()
        if (running) {
            items += SettingsDrawer.Item("Resume game") { drawer.close() }
            items += SettingsDrawer.Item("Switch to P${2 - Controller.player}") {
                Controller.setKeypad(-1)
                Controller.setPlayer(1 - Controller.player)
                drawer.close()
                toast("Playing as P${Controller.player + 1}")
            }
            items += SettingsDrawer.Item("Pause") {
                // The game's own pause (Start on a controller), pressed once as the menu closes.
                drawer.close()
                window.decorView.postDelayed({
                    Controller.setTouchPause(true)
                    window.decorView.postDelayed({ Controller.setTouchPause(false) }, 150)
                }, 300)
            }
            items += SettingsDrawer.Item("Save state") { saveState() }
            items += SettingsDrawer.Item(if (currentGame?.let(folders::stateExists) == true) "Load state" else "Load state (empty)") { loadState() }
            if (currentFile?.let { scrapedInfo[it]?.manual } != null) items += SettingsDrawer.Item("Manual") { openManual() }
            items += SettingsDrawer.Item("Close game") { closeGame() }
        } else {
            items += SettingsDrawer.Item("Back to ${if (library != null) "library" else "setup"}") { drawer.close() }
            if (library != null && selectedHasManual) items += SettingsDrawer.Item("Manual: ${selectedName?.substringBefore(" (")}") { openManual() }
            if (library != null && selectedEntry != null) items += SettingsDrawer.Item(
                if (selectedIsFavorite) "Remove from favorites" else "Add to favorites") { toggleFavorite(); drawer.close() }
            if (library != null) items += SettingsDrawer.Item(if (scraping) "Scraping…" else "Scrape art & info") { scrape() }
            if (library != null) items += SettingsDrawer.Item("View: ${libraryMode.label}") {
                val all = LibraryView.Mode.entries
                libraryMode = all[(libraryMode.ordinal + 1) % all.size]
                library?.let { libraryPos = it.current }
                drawer.close()
                showLibrary()
            }
        }
        items += SettingsDrawer.Item("CRT filter: ${if (crt) "On" else "Off"}") {
            crt = !crt
            drawer.close()
            toast(if (crt) "CRT filter on" else "CRT filter off")
        }
        items += SettingsDrawer.Item("Picture: ${pictureMode.label}") {
            val all = GameSurfaceView.Mode.entries
            pictureMode = all[(pictureMode.ordinal + 1) % all.size]
            drawer.close()
            toast("Picture: ${pictureMode.label}")
        }
        if (singleScreen) items += SettingsDrawer.Item("Touch controls: ${when (touchSetting) {
            "on" -> "On"; "off" -> "Off"; else -> "Auto"
        }}") {
            touchSetting = when (touchSetting) { "auto" -> "on"; "on" -> "off"; else -> "auto" }
            drawer.close()
            toast(when (touchSetting) {
                "on" -> "Touch controls on"
                "off" -> "Touch controls off"
                else -> "Touch controls: shown unless a game controller is in use"
            })
        }
        items += SettingsDrawer.Item("Folders") { closeGame(toLibrary = false); showSetup() }
        items += SettingsDrawer.Item("About & licences") { showAbout() }
        items += SettingsDrawer.Item("Quit INTVDS") { quit() }
        drawer.open(
            "INTVDS",
            if (running) selectedName?.let { "Playing ${it.substringBefore(" (")}" } ?: "Playing" else null,
            items
        )
    }

    /** Downloads box art and game info for the whole game folder, then reloads the library. */
    private fun scrape() {
        drawer.close()
        if (scraping || library == null) return
        scraping = true
        library?.setStatus("Scraping: getting the game lists…")
        Thread {
            val games = folders.roms()
            val result = try {
                Scraper(this).scrape(games) { done, total ->
                    runOnUiThread { library?.setStatus("Scraping art & info: $done of $total…") }
                }
            } catch (e: Exception) {
                Log.e(TAG, "scrape failed", e); null
            }
            runOnUiThread {
                scraping = false
                if (result == null) {
                    library?.setStatus(null)
                    toast("Couldn't reach the libretro databases. Check the Wi-Fi and try again.")
                } else {
                    val ss = when {
                        result.screenScraper == null -> ""
                        result.ssStopped != null -> " (ScreenScraper stopped: ${result.ssStopped})"
                        else -> "; ScreenScraper found ${result.screenScraper}"
                    }
                    toast("Scraped: box art for ${result.withArt}, info for ${result.withInfo} of ${games.size} games$ss")
                    if (!running && library != null) showLibrary()
                }
            }
        }.start()
    }

    /**
     * Shows the running (or, in the library, the selected) game's manual over the top screen,
     * downloading it the first time. The game stays paused while it is open.
     */
    private fun openManual() {
        drawer.dismissNow()
        val file = if (running) currentFile else selectedEntry?.name
        val item = file?.let { scrapedInfo[it]?.manual }
        if (file == null || item == null) { menuClosed(); return }
        val base = file.substringBeforeLast('.')
        val title = base.substringBefore(" (")
        val scraper = Scraper(this)
        val have = scraper.manualFile(base)
        if (have != null) { showManual(have, title); return }
        toast("Downloading the $title manual…")
        Thread {
            val got = scraper.downloadManual(base, item)
            runOnUiThread {
                if (got == null) { toast("Couldn't download the manual. Check the Wi-Fi and try again."); menuClosed() }
                else showManual(got, title)
            }
        }.start()
    }

    private fun showManual(pdf: File, title: String) {
        val root = screenRoot ?: return
        if (running) { Controller.releaseAll(); Native.setPaused(true) }
        val view = try {
            ManualView(this, pdf, title) { closeManual() }
        } catch (e: Exception) {
            Log.e(TAG, "can't open manual", e); pdf.delete()
            toast("That manual file is damaged; it will download again next time."); menuClosed(); return
        }
        manualView = view
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun showAbout() {
        val root = screenRoot ?: return
        drawer.dismissNow()
        val view = AboutView(this) { closeManual() }
        manualView = view
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun closeManual() {
        (manualView as? View)?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        manualView = null
        menuClosed()
    }

    private fun saveState() {
        val game = currentGame ?: return
        val raw = Native.saveState()
        val ok = raw != null && folders.writeState(game, StateFile.encode(raw))
        toast(if (ok) "State saved" else "Couldn't save the state")
        if (ok) drawer.close()
    }

    private fun loadState() {
        val game = currentGame ?: return
        val file = folders.readState(game)
        if (file == null) { toast("No saved state for this game yet"); return }
        val raw = StateFile.decode(file)
        val ok = raw != null && Native.loadState(raw)
        toast(if (ok) "State loaded" else "That state file doesn't fit this game or core")
        if (ok) drawer.close()
    }

    private fun toast(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    private fun menuClosed() {
        if (running && resumed) { Controller.releaseAll(); Native.setPaused(false) }
    }

    /** Stops the running game, if any, and (normally) goes back to the library. */
    private fun closeGame(toLibrary: Boolean = true) {
        drawer.dismissNow()
        if (running) {
            Controller.releaseAll()
            Native.setSurface(null)
            Native.stop()
            running = false
            refreshPane()
        }
        if (toLibrary) showLibrary()
    }

    private fun quit() {
        closeGame(toLibrary = false)
        hideKeypad()
        finish()
    }

    @Deprecated("Back opens the settings menu")
    override fun onBackPressed() = toggleMenu()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        manualView?.let { return it.handleKey(event) }
        if (menuOpen) return drawer.handleKey(event)
        // A cover or screenshot open full-screen on the bottom screen: any button closes it.
        if (!running && paneZoomed) {
            if (event.action == KeyEvent.ACTION_UP) { bottomScreen?.closeZoom(); splitPane?.closeZoom() }
            return true
        }
        if (!running && event.keyCode == KeyEvent.KEYCODE_BUTTON_X && library?.parent != null) {
            if (event.action == KeyEvent.ACTION_UP) toggleFavorite()
            return true
        }
        if (!running && event.keyCode == KeyEvent.KEYCODE_BUTTON_Y && library?.parent != null) {
            if (event.action == KeyEvent.ACTION_UP && selectedHasManual) openManual()
            return true
        }
        // The handheld's Back button (and B outside a game) opens the settings menu.
        // Step-by-step setup: B goes back a step.
        if (!running && wizardStep > 0 && event.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            if (event.action == KeyEvent.ACTION_UP) showWizard(wizardStep - 1)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK || (!running && event.keyCode == KeyEvent.KEYCODE_BUTTON_B)) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) toggleMenu()
            return true
        }
        if (running) return Controller.handleKey(event) || super.dispatchKeyEvent(event)
        // Library and setup screens: d-pad moves focus as usual, A selects, B goes back.
        val lib = library
        if (lib != null && lib.parent != null && event.keyCode in DPAD_KEYS) {
            // Moved here rather than by the grid, so it works the same whichever screen has
            // focus and doesn't spend the first press leaving touch mode.
            if (event.action == KeyEvent.ACTION_DOWN) lib.moveBy(event.keyCode)
            return true
        }
        if (lib != null && lib.parent != null && event.keyCode in PLAY_KEYS) {
            // Start the highlighted game ourselves: works the same whichever screen has focus.
            if (event.action == KeyEvent.ACTION_UP) playSelected()
            return true
        }
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> super.dispatchKeyEvent(KeyEvent(event.action, KeyEvent.KEYCODE_DPAD_CENTER))
            else -> super.dispatchKeyEvent(event)
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (running && !menuOpen && !manualOpen && Controller.handleMotion(event)) || super.dispatchGenericMotionEvent(event)

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        Native.setSurface(holder.surface)
    override fun surfaceDestroyed(holder: SurfaceHolder) = Native.setSurface(null)

    private fun showNotice(title: String, body: String) {
        val tv = TextView(this).apply {
            text = "$title\n\n$body"
            textSize = 22f
            setTextColor(Color.rgb(0xF1, 0xE7, 0xD6))
            setBackgroundColor(Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(80, 80, 80, 80)
        }
        setContentView(tv)
    }

    private fun hideSystemBars() {
        window.decorView
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        const val TAG = "INTVDS"
        /** Absolute ROM path, for testing: adb shell am start -n com.intvds/.GameActivity --es rom /path */
        const val EXTRA_ROM = "rom"
        const val EXTRA_SETUP = "com.intvds.SETUP"
        private const val EXTRA_MOVED = "com.intvds.MOVED"
        /** Library filters besides the categories. */
        private const val FAVORITES = "FAVORITES"
        private const val RECENT = "RECENT"
        private const val REQ_BIOS = 1
        private const val REQ_ROMS = 2
        private const val REQ_ART = 3
        private const val REQ_STATES = 4
        private const val REQ_OVERLAYS = 5
        private val PLAY_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)
        private val DPAD_KEYS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
        private val BG = Color.BLACK
        private val GOLD = Color.rgb(0xD9, 0xB4, 0x5A)
        var current: WeakReference<GameActivity>? = null
    }
}

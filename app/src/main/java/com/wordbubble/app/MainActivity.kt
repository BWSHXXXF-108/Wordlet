package com.wordbubble.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var pal: Palette
    private lateinit var frame: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var scrollParams: FrameLayout.LayoutParams
    private lateinit var content: LinearLayout
    private lateinit var nav: PillNav
    private lateinit var navParams: FrameLayout.LayoutParams
    private var tab = 0
    private var insetTop = 0
    private var insetBottom = 0
    private var pendingAction: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())

    private var power: PowerButton? = null
    private var stateTitle: TextView? = null
    private var stateSub: TextView? = null
    private var chipText: TextView? = null
    private var chipDot: View? = null
    private var listBox: LinearLayout? = null
    private var historyFilter = ""
    // History renders in pages: building hundreds of glass rows at once
    // blocks the main thread long enough to swallow the nav glide.
    private var historyShown = 30
    private var sheet: FrameLayout? = null
    private var sheetPanel: ResultPanel? = null
    private var sheetClosing = false

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // ───────── lifecycle ─────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab", 0) ?: 0
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        build(false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        val action = pendingAction
        pendingAction = null
        if (Prefs.isDark(this) != pal.dark || Prefs.accentHue(this) != pal.hue) {
            build(false)
        } else if (tab == 2) {
            renderTab(false)
        } else {
            bindState(FloatingService.running, false)
        }
        if (action != null && Settings.canDrawOverlays(this)) action()
    }

    // ───────── shell ─────────

    private fun build(fade: Boolean) {
        sheetPanel?.release()
        sheet = null
        sheetPanel = null
        sheetClosing = false
        pal = Palette(Prefs.isDark(this), Prefs.accentHue(this))
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = pal.bgBottom
        var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        if (!pal.dark) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
        window.setBackgroundDrawable(ColorDrawable(pal.bgBottom))

        frame = FrameLayout(this)
        frame.addView(AuroraView(this, pal.dark, pal.hue), FrameLayout.LayoutParams(MATCH, MATCH))

        scroll = object : ScrollView(this) {
            override fun getTopFadingEdgeStrength(): Float = 0f
        }
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(dp(56))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipToPadding = false
        scroll.clipChildren = false
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        scroll.addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
        scrollParams = FrameLayout.LayoutParams(MATCH, MATCH)
        frame.addView(scroll, scrollParams)

        nav = PillNav(
            this, pal,
            listOf("Home", "History", "Settings"),
            listOf(Ico.HOME, Ico.HISTORY, Ico.SETTINGS)
        ) { i -> switchTab(i) }
        nav.setSelectedSilently(tab)
        navParams = FrameLayout.LayoutParams(MATCH, dp(68))
        navParams.gravity = Gravity.BOTTOM
        navParams.leftMargin = dp(20)
        navParams.rightMargin = dp(20)
        frame.addView(nav, navParams)

        frame.setOnApplyWindowInsetsListener { _, insets ->
            insetTop = insets.systemWindowInsetTop
            insetBottom = insets.systemWindowInsetBottom
            applyInsets()
            insets
        }
        applyInsets()
        setContentView(frame)
        renderTab(true)
        if (fade) {
            frame.alpha = 0f
            frame.animate().alpha(1f).setDuration(280).start()
        }
    }

    private fun applyInsets() {
        scroll.setPadding(dp(20), insetTop + dp(10), dp(20), 0)
        scrollParams.bottomMargin = insetBottom + dp(14) + dp(68) + dp(6)
        scroll.layoutParams = scrollParams
        navParams.bottomMargin = insetBottom + dp(14)
        nav.layoutParams = navParams
    }

    private fun switchTab(i: Int) {
        if (i == tab) return
        tab = i
        renderTab(true)
    }

    private fun renderTab(animate: Boolean) {
        content.removeAllViews()
        power = null
        stateTitle = null
        stateSub = null
        chipText = null
        chipDot = null
        listBox = null
        when (tab) {
            0 -> buildHome()
            1 -> buildHistory()
            else -> buildSettings()
        }
        content.addView(View(this), lp(MATCH, dp(28)))
        scroll.scrollTo(0, 0)
        if (animate) {
            for (i in 0 until content.childCount) {
                val v = content.getChildAt(i)
                if (v === listBox) continue
                v.alpha = 0f
                v.translationY = dpf(14f)
                v.animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * 40L).setDuration(340)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
        }
    }

    // ───────── small builders ─────────

    private fun lp(w: Int, h: Int, top: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h)
        p.topMargin = dp(top)
        return p
    }

    /** style: 0 regular, 1 medium, 2 bold */
    private fun tv(text: String, size: Float, color: Int, style: Int): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = size
        t.setTextColor(color)
        t.typeface = when (style) {
            2 -> Typeface.create("sans-serif", Typeface.BOLD)
            1 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        return t
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.background = glassImg(pal, 22f, 255)
        c.setPadding(dp(18), dp(18), dp(18), dp(18))
        return c
    }

    private fun section(label: String): TextView {
        val t = tv(label, 11f, pal.textFaint, 2)
        t.letterSpacing = 0.14f
        t.setPadding(dp(4), 0, 0, 0)
        return t
    }

    private fun pillButton(text: String, onClick: () -> Unit): TextView {
        val b = tv(text, 14f, pal.onAccent, 1)
        b.gravity = Gravity.CENTER
        b.background = accentBg(pal, 16f)
        b.setPadding(dp(18), dp(14), dp(18), dp(14))
        b.setOnClickListener { onClick() }
        pressFx(b)
        return b
    }

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60000L
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min ago"
            m < 1440 -> "${m / 60} h ago"
            m < 2880 -> "yesterday"
            else -> "${m / 1440} days ago"
        }
    }

    // ───────── HOME ─────────

    private fun buildHome() {
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(LogoView(this, false, false, pal.hue), LinearLayout.LayoutParams(dp(38), dp(38)))
        val name = tv("Wordlet", 21f, pal.text, 2)
        name.setPadding(dp(12), 0, 0, 0)
        top.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))

        val chip = LinearLayout(this)
        chip.orientation = LinearLayout.HORIZONTAL
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.background = solidBg(pal.chip, 100f, pal.cardStroke, 1)
        chip.setPadding(dp(11), dp(6), dp(13), dp(6))
        val dot = View(this)
        chip.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)))
        val ct = tv("Idle", 12f, pal.textSoft, 1)
        ct.setPadding(dp(7), 0, 0, 0)
        chip.addView(ct)
        top.addView(chip)
        chipDot = dot
        chipText = ct
        content.addView(top, lp(MATCH, WRAP))

        val searchBar = buildSearchBar()
        val sbLp = lp(MATCH, WRAP, 6)
        sbLp.leftMargin = -dp(14)
        sbLp.rightMargin = -dp(14)
        sbLp.bottomMargin = -dp(6)
        content.addView(searchBar, sbLp)
        content.addView(buildRefineEntry(), lp(MATCH, WRAP, 10))
        val title = tv("Any word, answered\nright where you are.", 27f, pal.text, 2)
        title.setLineSpacing(0f, 1.06f)
        content.addView(title, lp(MATCH, WRAP, 18))
        content.addView(
            tv("Switch it on, then tap the bubble over any video, manga or page.", 14f, pal.textSoft, 0),
            lp(MATCH, WRAP, 8)
        )

        val pb = PowerButton(this, pal)
        pb.onTap = { toggleBubble() }
        power = pb
        val pbWrap = FrameLayout(this)
        pbWrap.addView(pb, FrameLayout.LayoutParams(dp(244), dp(244), Gravity.CENTER))
        content.addView(pbWrap, lp(MATCH, WRAP, 10))

        val st = tv("", 19f, pal.text, 2)
        st.gravity = Gravity.CENTER
        stateTitle = st
        content.addView(st, lp(MATCH, WRAP, 0))
        val ss = tv("", 14f, pal.textSoft, 0)
        ss.gravity = Gravity.CENTER
        stateSub = ss
        content.addView(ss, lp(MATCH, WRAP, 4))

        val all = History.load(this)
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val startOfDay = cal.timeInMillis
        val today = all.count { it.last >= startOfDay }

        val stats = LinearLayout(this)
        stats.orientation = LinearLayout.HORIZONTAL
        val left = LinearLayout.LayoutParams(0, WRAP, 1f)
        left.rightMargin = dp(6)
        val right = LinearLayout.LayoutParams(0, WRAP, 1f)
        right.leftMargin = dp(6)
        stats.addView(statCard(all.size.toString(), "Saved words"), left)
        stats.addView(statCard(today.toString(), "Looked up today"), right)
        content.addView(stats, lp(MATCH, WRAP, 28))

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(tv("Recent words", 18f, pal.text, 2), LinearLayout.LayoutParams(0, WRAP, 1f))
        if (all.isNotEmpty()) {
            val seeAll = tv("See all", 13f, pal.accentBright, 1)
            seeAll.setPadding(dp(10), dp(6), dp(2), dp(6))
            seeAll.setOnClickListener {
                nav.glideTo(1)
                switchTab(1)
            }
            head.addView(seeAll)
        }
        content.addView(head, lp(MATCH, WRAP, 26))

        if (all.isEmpty()) {
            content.addView(emptyCard("No words yet", "Words you look up with the bubble are saved here."), lp(MATCH, WRAP, 12))
        } else {
            all.take(3).forEachIndexed { i, e ->
                content.addView(wordRow(e, false), lp(MATCH, WRAP, if (i == 0) 12 else 10))
            }
        }

        bindState(FloatingService.running, false)
    }

    private fun statCard(value: String, label: String): LinearLayout {
        val c = card()
        c.setPadding(dp(16), dp(14), dp(16), dp(14))
        c.addView(tv(value, 28f, pal.text, 2))
        c.addView(tv(label, 12f, pal.textSoft, 0), lp(WRAP, WRAP, 2))
        return c
    }

    private fun emptyCard(title: String, body: String): LinearLayout {
        val c = card()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.setPadding(dp(18), dp(26), dp(18), dp(26))
        val circle = FrameLayout(this)
        circle.background = solidBg(pal.chip, 100f, pal.cardStroke, 1)
        val ic = IconView(this, Ico.SEARCH)
        ic.tint = pal.accentBright
        circle.addView(ic, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        c.addView(circle, LinearLayout.LayoutParams(dp(56), dp(56)))
        val t = tv(title, 16f, pal.text, 1)
        t.gravity = Gravity.CENTER
        c.addView(t, lp(MATCH, WRAP, 14))
        val b = tv(body, 13f, pal.textSoft, 0)
        b.gravity = Gravity.CENTER
        c.addView(b, lp(MATCH, WRAP, 4))
        return c
    }

    private fun wordRow(e: Entry, deletable: Boolean): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = glassImg(pal, 18f, 235)
        row.setPadding(dp(16), dp(12), dp(12), dp(12))

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(tv(e.word.replaceFirstChar { it.uppercase() }, 17f, pal.text, 1))
        val meta = ago(e.last) + (if (e.count > 1) "  ·  looked up ${e.count} times" else "")
        texts.addView(tv(meta, 12f, pal.textFaint, 0), lp(WRAP, WRAP, 2))
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))

        val side = FrameLayout(this)
        side.background = solidBg(pal.chip, 100f)
        val ic = IconView(this, if (deletable) Ico.CLOSE else Ico.ARROW)
        ic.tint = pal.textSoft
        side.addView(ic, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        row.addView(side, LinearLayout.LayoutParams(dp(36), dp(36)))

        if (deletable) {
            side.setOnClickListener {
                row.animate().alpha(0f).translationX(dpf(40f)).setDuration(180).withEndAction {
                    History.remove(this, e.word)
                    val fresh = History.load(this)
                    if (fresh.isEmpty()) renderTab(false) else fillHistoryList(fresh, false)
                }.start()
            }
            pressFx(side)
        }
        row.setOnClickListener { openWord(e.word) }
        pressFx(row, 0.98f)
        return row
    }

    // ───────── HISTORY ─────────

    private fun buildHistory() {
        historyFilter = ""
        historyShown = 30
        val all = History.load(this)

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.BOTTOM
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.addView(tv("History", 30f, pal.text, 2))
        titles.addView(
            tv(if (all.isEmpty()) "No words yet" else "${all.size} saved words", 14f, pal.textSoft, 0),
            lp(WRAP, WRAP, 2)
        )
        head.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (all.isNotEmpty()) {
            val clear = tv("Clear all", 13f, pal.danger, 1)
            clear.setPadding(dp(14), dp(8), dp(14), dp(8))
            clear.background = solidBg(withAlpha(pal.danger, 0.13f), 100f)
            clear.setOnClickListener { confirmClear() }
            pressFx(clear)
            head.addView(clear)
        }
        content.addView(head, lp(MATCH, WRAP, 6))

        if (all.isNotEmpty()) {
            val bar = LinearLayout(this)
            bar.orientation = LinearLayout.HORIZONTAL
            bar.gravity = Gravity.CENTER_VERTICAL
            bar.background = glassBg(pal, 18f)
            bar.setPadding(dp(16), 0, dp(10), 0)
            val ic = IconView(this, Ico.SEARCH)
            ic.tint = pal.textSoft
            bar.addView(ic, LinearLayout.LayoutParams(dp(18), dp(18)))
            val et = EditText(this)
            et.hint = "Filter your words"
            et.setHintTextColor(pal.textFaint)
            et.setTextColor(pal.text)
            et.textSize = 15f
            et.background = null
            et.setSingleLine(true)
            et.inputType = InputType.TYPE_CLASS_TEXT
            et.setPadding(dp(10), dp(14), dp(10), dp(14))
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    historyFilter = s?.toString() ?: ""
                    historyShown = 30
                    fillHistoryList(History.load(this@MainActivity), false)
                }
            })
            bar.addView(et, LinearLayout.LayoutParams(0, WRAP, 1f))
            content.addView(bar, lp(MATCH, WRAP, 18))
        }

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        listBox = box
        content.addView(box, lp(MATCH, WRAP, 16))
        fillHistoryList(all, true)
    }

    private fun fillHistoryList(all: List<Entry>, animate: Boolean) {
        val box = listBox ?: return
        box.removeAllViews()
        val q = historyFilter.trim().lowercase()
        val shown = if (q.isEmpty()) all else all.filter { it.word.contains(q) }
        if (shown.isEmpty()) {
            if (all.isEmpty()) {
                box.addView(emptyCard("Nothing here yet", "Tap the bubble, look up a word, and it will appear here."))
            } else {
                box.addView(emptyCard("No match", "None of your saved words match that."))
            }
            return
        }
        shown.take(historyShown).forEachIndexed { i, e ->
            val row = wordRow(e, true)
            box.addView(row, lp(MATCH, WRAP, if (i == 0) 0 else 10))
            if (animate && i < 10) {
                row.alpha = 0f
                row.translationY = dpf(12f)
                row.animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * 35L + 80L).setDuration(300)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
        }
        if (shown.size > historyShown) {
            val more = tv("Show more (${shown.size - historyShown} more)", 13.5f, pal.accentBright, 1)
            more.gravity = Gravity.CENTER
            more.setPadding(dp(18), dp(14), dp(18), dp(14))
            more.background = solidBg(pal.chip, 100f, pal.cardStroke, 1)
            more.setOnClickListener {
                historyShown += 30
                fillHistoryList(History.load(this), false)
            }
            pressFx(more, 0.98f)
            box.addView(more, lp(MATCH, WRAP, 14))
        }
    }

    private fun confirmClear() {
        val style = if (pal.dark) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert
        AlertDialog.Builder(this, style)
            .setTitle("Clear history?")
            .setMessage("This removes every saved word.")
            .setPositiveButton("Clear") { _, _ ->
                History.clear(this)
                renderTab(true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ───────── SETTINGS ─────────

    private fun buildSettings() {
        content.addView(tv("Settings", 30f, pal.text, 2), lp(MATCH, WRAP, 6))
        content.addView(tv("Make Wordlet feel like yours.", 14f, pal.textSoft, 0), lp(MATCH, WRAP, 2))

        content.addView(section("APPEARANCE"), lp(MATCH, WRAP, 26))
        val c1 = card()
        c1.addView(tv("Theme", 16f, pal.text, 1))
        c1.addView(tv("Dark is the default. Auto follows your phone.", 12f, pal.textFaint, 0), lp(MATCH, WRAP, 2))
        c1.addView(
            Segmented(this, pal, listOf("Dark", "Light", "Auto"), Prefs.themeMode(this)) { i ->
                Prefs.setThemeMode(this, i)
                handler.postDelayed({ build(true) }, 260)
            },
            lp(MATCH, WRAP, 14)
        )
        content.addView(c1, lp(MATCH, WRAP, 8))
        content.addView(buildHueCard(), lp(MATCH, WRAP, 12))

        content.addView(section("MESSAGE REFINER"), lp(MATCH, WRAP, 22))
        content.addView(buildRefineCard(), lp(MATCH, WRAP, 8))

        content.addView(section("FLOATING BUBBLE"), lp(MATCH, WRAP, 22))
        val c2 = card()
        val headRow = LinearLayout(this)
        headRow.orientation = LinearLayout.HORIZONTAL
        headRow.gravity = Gravity.CENTER_VERTICAL
        val txt = LinearLayout(this)
        txt.orientation = LinearLayout.VERTICAL
        txt.addView(tv("Preview", 16f, pal.text, 1))
        txt.addView(tv("How the bubble looks while you read.", 12f, pal.textFaint, 0), lp(WRAP, WRAP, 2))
        headRow.addView(txt, LinearLayout.LayoutParams(0, WRAP, 1f))
        val stage = FrameLayout(this)
        val prev = LogoView(this, true, true, pal.hue)
        prev.alpha = Prefs.idleAlpha(this)
        stage.addView(
            prev,
            FrameLayout.LayoutParams(dp(Prefs.bubbleDp(this)) + dp(12), dp(Prefs.bubbleDp(this)) + dp(12), Gravity.CENTER)
        )
        headRow.addView(stage, LinearLayout.LayoutParams(dp(80), dp(80)))
        c2.addView(headRow)

        c2.addView(tv("Idle visibility", 13f, pal.textSoft, 1), lp(WRAP, WRAP, 12))
        c2.addView(
            Segmented(this, pal, listOf("Faint", "Subtle", "Clear"), Prefs.idleLevel(this)) { i ->
                Prefs.setIdleLevel(this, i)
                prev.animate().alpha(Prefs.idleAlpha(this)).setDuration(250).start()
                refreshBubble()
            },
            lp(MATCH, WRAP, 8)
        )
        c2.addView(tv("Size", 13f, pal.textSoft, 1), lp(WRAP, WRAP, 16))
        c2.addView(
            Segmented(this, pal, listOf("Small", "Medium", "Large"), Prefs.sizeLevel(this)) { i ->
                Prefs.setSizeLevel(this, i)
                val side = dp(Prefs.bubbleDp(this)) + dp(12)
                val l = prev.layoutParams
                l.width = side
                l.height = side
                prev.layoutParams = l
                refreshBubble()
            },
            lp(MATCH, WRAP, 8)
        )
        content.addView(c2, lp(MATCH, WRAP, 8))

        content.addView(section("BACKUP"), lp(MATCH, WRAP, 22))
        val cb = card()
        cb.addView(tv("Word history", 16f, pal.text, 1))
        cb.addView(
            tv("Save your word history to a file on this phone, or bring it back from one. Importing never creates duplicates.", 13f, pal.textSoft, 0),
            lp(MATCH, WRAP, 4)
        )
        val brow = LinearLayout(this)
        brow.orientation = LinearLayout.HORIZONTAL
        val copyLp = LinearLayout.LayoutParams(0, WRAP, 1f)
        copyLp.rightMargin = dp(6)
        val restLp = LinearLayout.LayoutParams(0, WRAP, 1f)
        restLp.leftMargin = dp(6)
        brow.addView(pillButton("Export") { exportHistory() }, copyLp)
        brow.addView(pillButton("Import") { importHistory() }, restLp)
        cb.addView(brow, lp(MATCH, WRAP, 14))
        content.addView(cb, lp(MATCH, WRAP, 8))

        content.addView(section("KEEP IT RUNNING"), lp(MATCH, WRAP, 22))
        val c3 = card()
        c3.addView(tv("Battery usage", 16f, pal.text, 1))
        c3.addView(
            tv("Some phones close background apps. Set Wordlet to Unrestricted so the bubble is always there when you need it.", 13f, pal.textSoft, 0),
            lp(MATCH, WRAP, 4)
        )
        c3.addView(pillButton("Open battery settings") { openBatterySettings() }, lp(MATCH, WRAP, 14))
        content.addView(c3, lp(MATCH, WRAP, 8))

        content.addView(section("PERMISSIONS"), lp(MATCH, WRAP, 22))
        val allowed = Settings.canDrawOverlays(this)
        val c4 = card()
        c4.orientation = LinearLayout.HORIZONTAL
        c4.gravity = Gravity.CENTER_VERTICAL
        val t4 = LinearLayout(this)
        t4.orientation = LinearLayout.VERTICAL
        t4.addView(tv("Display over other apps", 16f, pal.text, 1))
        t4.addView(tv("Needed to float the bubble above videos and pages.", 12f, pal.textFaint, 0), lp(MATCH, WRAP, 2))
        c4.addView(t4, LinearLayout.LayoutParams(0, WRAP, 1f))
        val status = tv(if (allowed) "Allowed" else "Allow", 12f, if (allowed) pal.good else pal.onAccent, 1)
        status.setPadding(dp(14), dp(8), dp(14), dp(8))
        status.background = if (allowed) solidBg(withAlpha(pal.good, 0.14f), 100f) else accentBg(pal, 100f)
        c4.addView(status, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) })
        if (!allowed) {
            c4.setOnClickListener { openOverlaySettings() }
            pressFx(c4, 0.98f)
        }
        content.addView(c4, lp(MATCH, WRAP, 8))

        val by = tv("Designed & built by", 11f, pal.textFaint, 0)
        by.gravity = Gravity.CENTER
        content.addView(by, lp(MATCH, WRAP, 30))
        val author = tv("VYOM DIXIT", 14f, pal.text, 2)
        author.gravity = Gravity.CENTER
        author.letterSpacing = 0.22f
        content.addView(author, lp(MATCH, WRAP, 4))
        val ver = tv("Wordlet 2.9", 11f, pal.textFaint, 0)
        ver.gravity = Gravity.CENTER
        content.addView(ver, lp(MATCH, WRAP, 4))
    }

    // App Customization: global hue shift, mirroring the Windows slider.
    // While dragging, a colour-matrix layer previews the shift over the whole
    // window; on release the UI rebuilds with the final palette.
    private fun buildHueCard(): LinearLayout {
        val c = card()
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.addView(tv("App Customization", 16f, pal.text, 1))
        titles.addView(
            tv("Shift the whole colour palette \u2014 background, artwork and accents together.", 12f, pal.textFaint, 0),
            lp(MATCH, WRAP, 2)
        )
        head.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        val chip = tv(hueLabel(pal.hue), 12f, pal.accentBright, 1)
        chip.setPadding(dp(12), dp(6), dp(12), dp(6))
        chip.background = solidBg(pal.chip, 100f, pal.cardStroke, 1)
        val chipLp = LinearLayout.LayoutParams(WRAP, WRAP)
        chipLp.leftMargin = dp(12)
        head.addView(chip, chipLp)
        c.addView(head)

        val slider = HueSlider(this, pal, pal.hue)
        val reset = tv("Reset to blue", 13f, pal.textSoft, 1)
        reset.gravity = Gravity.CENTER
        reset.setPadding(dp(18), dp(11), dp(18), dp(11))
        reset.background = solidBg(pal.chip, 100f, pal.cardStroke, 1)
        fun paintReset(v: Int) {
            reset.alpha = if (v == 0) 0.45f else 1f
            chip.text = hueLabel(v)
        }
        paintReset(pal.hue)
        slider.onChange = { v ->
            paintReset(v)
            previewHue(v - pal.hue)
        }
        slider.onRelease = { v -> commitHue(v) }
        slider.onDoubleTap = { animateHueToZero(slider) }
        c.addView(slider, lp(MATCH, dp(44), 10))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(tv("-180\u00B0", 12f, pal.textFaint, 0))
        val resetLp = LinearLayout.LayoutParams(0, WRAP, 1f)
        resetLp.leftMargin = dp(14)
        resetLp.rightMargin = dp(14)
        row.addView(reset, resetLp)
        row.addView(tv("+180\u00B0", 12f, pal.textFaint, 0))
        c.addView(row, lp(MATCH, WRAP, 2))
        reset.setOnClickListener { animateHueToZero(slider) }
        pressFx(reset, 0.97f)
        return c
    }

    private fun previewHue(delta: Int) {
        if (delta == 0) {
            frame.setLayerType(View.LAYER_TYPE_NONE, null)
        } else {
            val p = Paint()
            p.colorFilter = hueFilter(delta)
            frame.setLayerType(View.LAYER_TYPE_HARDWARE, p)
        }
    }

    private fun commitHue(v: Int) {
        frame.setLayerType(View.LAYER_TYPE_NONE, null)
        if (v == pal.hue) return
        Prefs.setAccentHue(this, v)
        val y = scroll.scrollY
        build(false)
        scroll.post { scroll.scrollTo(0, y) }
        refreshBubble()
    }

    private fun animateHueToZero(slider: HueSlider) {
        if (slider.value == 0) return
        val a = ValueAnimator.ofInt(slider.value, 0)
        a.duration = 380L
        a.interpolator = DecelerateInterpolator()
        a.addUpdateListener { slider.setValue(it.animatedValue as Int, true) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                commitHue(0)
            }
        })
        a.start()
    }


    // Message Refiner template prompt: dimmed and locked until explicitly
    // edited; saving applies it to every future Refine chat.
    private fun buildRefineCard(): LinearLayout {
        val c = card()
        c.addView(tv("Refine prompt", 16f, pal.text, 1))
        c.addView(
            tv("Sent to Google AI Mode to set up each Refine chat. Tap Edit to change it.", 12f, pal.textFaint, 0),
            lp(MATCH, WRAP, 2)
        )
        val editor = EditText(this)
        editor.setText(Prefs.refinePrompt(this))
        editor.textSize = 13f
        editor.setTextColor(pal.text)
        editor.setHintTextColor(pal.textFaint)
        editor.hint = "Template prompt"
        editor.gravity = Gravity.TOP or Gravity.START
        editor.minLines = 4
        editor.maxLines = 9
        editor.setPadding(dp(14), dp(12), dp(14), dp(12))
        editor.background = solidBg(pal.chip, 16f, pal.cardStroke, 1)
        editor.alpha = 0.55f
        editor.isFocusable = false
        editor.isFocusableInTouchMode = false
        editor.isCursorVisible = false
        c.addView(editor, lp(MATCH, WRAP, 12))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val editBtn = tv("Edit prompt", 13f, pal.onAccent, 1)
        editBtn.gravity = Gravity.CENTER
        editBtn.setPadding(dp(18), dp(11), dp(18), dp(11))
        editBtn.background = accentBg(pal, 100f)
        val restoreBtn = tv("Restore default", 13f, pal.textSoft, 1)
        restoreBtn.gravity = Gravity.CENTER
        restoreBtn.setPadding(dp(18), dp(11), dp(18), dp(11))
        restoreBtn.background = solidBg(pal.chip, 100f, pal.cardStroke, 1)
        val editLp = LinearLayout.LayoutParams(0, WRAP, 1f)
        editLp.rightMargin = dp(6)
        val restoreLp = LinearLayout.LayoutParams(0, WRAP, 1f)
        restoreLp.leftMargin = dp(6)
        row.addView(editBtn, editLp)
        row.addView(restoreBtn, restoreLp)
        c.addView(row, lp(MATCH, WRAP, 12))

        var editing = false
        fun lock() {
            editing = false
            editor.alpha = 0.55f
            editor.isFocusable = false
            editor.isFocusableInTouchMode = false
            editor.isCursorVisible = false
            editor.clearFocus()
            editBtn.text = "Edit prompt"
        }
        editBtn.setOnClickListener {
            if (!editing) {
                editing = true
                editor.alpha = 1f
                editor.isFocusable = true
                editor.isFocusableInTouchMode = true
                editor.isCursorVisible = true
                editor.requestFocus()
                editor.setSelection(editor.text.length)
                editBtn.text = "Save prompt"
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
            } else {
                Prefs.setRefinePrompt(this, editor.text.toString())
                editor.setText(Prefs.refinePrompt(this))
                lock()
                refreshBubble()
                toast("Refine prompt saved. New chats will use it.")
            }
        }
        pressFx(editBtn, 0.97f)
        restoreBtn.setOnClickListener {
            Prefs.setRefinePrompt(this, Prefs.DEFAULT_REFINE_PROMPT)
            editor.setText(Prefs.DEFAULT_REFINE_PROMPT)
            lock()
            refreshBubble()
            toast("Default refine prompt restored.")
        }
        pressFx(restoreBtn, 0.97f)
        return c
    }

    private val reqExport = 41
    private val reqImport = 42

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun exportHistory() {
        if (History.load(this).isEmpty()) {
            toast("Nothing to export yet.")
            return
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "application/json"
        i.putExtra(Intent.EXTRA_TITLE, "wordlet-history-" + stamp + ".json")
        try {
            startActivityForResult(i, reqExport)
        } catch (e: Exception) {
            toast("No file manager found to save the file.")
        }
    }

    private fun importHistory() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        try {
            startActivityForResult(i, reqImport)
        } catch (e: Exception) {
            toast("No file manager found to pick a file.")
        }
    }

    private fun readLimited(uri: Uri): ByteArray {
        val input = contentResolver.openInputStream(uri) ?: throw IOException("no stream")
        input.use { s ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                total += n
                if (total > 5000000) throw IOException("too big")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode == reqExport) {
            try {
                val json = History.exportJson(this)
                val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")
                out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                toast("Saved " + History.load(this).size + " words.")
            } catch (e: Exception) {
                toast("Export failed. Try saving to a different folder.")
            }
        } else if (requestCode == reqImport) {
            try {
                val res = History.importAny(this, String(readLimited(uri), Charsets.UTF_8))
                if (res == null) {
                    toast("That doesn't look like a Wordlet history file.")
                } else {
                    var msg = res.added.toString() + " new, " + res.updated + " updated, " + res.unchanged + " already there"
                    if (res.invalid > 0) msg += ", " + res.invalid + " skipped"
                    toast(msg)
                    renderTab(false)
                }
            } catch (e: Exception) {
                toast("Couldn't read that file.")
            }
        }
    }

    private fun refreshBubble() {
        if (!FloatingService.running) return
        val i = Intent(this, FloatingService::class.java)
        i.putExtra(FloatingService.EXTRA_REFRESH, true)
        startForegroundService(i)
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
            } catch (e2: Exception) {
            }
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        } catch (e: Exception) {
        }
    }

    // ───────── in-app search ─────────

    private fun buildSearchBar(): View {
        val g = dp(14)
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = if (pal.dark) GlowBarDrawable(dpf(20f), g.toFloat(), pal.hue)
        else android.graphics.drawable.InsetDrawable(glassBg(pal, 20f), g)
        bar.setPadding(g + dp(16), g + dp(6), g + dp(6), g + dp(6))

        val et = EditText(this)
        et.hint = "Search a word or phrase"
        et.setHintTextColor(pal.textFaint)
        et.setTextColor(pal.text)
        et.textSize = 16f
        et.background = null
        et.setSingleLine(true)
        et.inputType = InputType.TYPE_CLASS_TEXT
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        et.setPadding(0, dp(10), dp(8), dp(10))
        bar.addView(et, LinearLayout.LayoutParams(0, WRAP, 1f))

        val go = FrameLayout(this)
        go.background = accentBg(pal, 14f)
        val gi = IconView(this, Ico.SEARCH)
        gi.tint = pal.onAccent
        go.addView(gi, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        pressFx(go)
        bar.addView(go, LinearLayout.LayoutParams(dp(44), dp(44)))

        val submit = {
            val q = et.text.toString().trim()
            if (q.isNotEmpty()) {
                try {
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.hideSoftInputFromWindow(et.windowToken, 0)
                } catch (e: Exception) {
                }
                et.setText("")
                et.clearFocus()
                showResult(q)
            }
        }
        go.setOnClickListener { submit() }
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submit()
                true
            } else {
                false
            }
        }
        return bar
    }

    private fun buildRefineEntry(): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = glassImg(pal, 18f, 235)
        row.setPadding(dp(16), dp(13), dp(14), dp(13))
        val badge = FrameLayout(this)
        badge.background = accentBg(pal, 13f)
        val pen = tv("\u270E", 17f, pal.onAccent, 2)
        pen.gravity = Gravity.CENTER
        badge.addView(pen, FrameLayout.LayoutParams(MATCH, MATCH))
        row.addView(badge, LinearLayout.LayoutParams(dp(40), dp(40)))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.setPadding(dp(13), 0, 0, 0)
        texts.addView(tv("Refine a message", 16f, pal.text, 1))
        texts.addView(
            tv("Fix or translate a draft with AI Mode \u2014 no bubble needed.", 12.5f, pal.textSoft, 0),
            lp(WRAP, WRAP, 1)
        )
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        val chev = tv("\u203A", 24f, pal.textFaint, 0)
        row.addView(chev)
        row.setOnClickListener { showRefine() }
        pressFx(row, 0.98f)
        return row
    }

    private fun showRefine() {
        val existing = sheetPanel
        if (sheet != null && existing != null && !sheetClosing) {
            existing.openRefine()
            return
        }
        showSheet { it.openRefine() }
    }

    private fun showResult(word: String) {
        val existing = sheetPanel
        if (sheet != null && existing != null && !sheetClosing) {
            existing.search(word)
            return
        }
        showSheet { it.search(word) }
    }

    private fun showSheet(configure: (ResultPanel) -> Unit) {
        if (sheetClosing) return
        val overlay = FrameLayout(this)
        val scrim = View(this)
        scrim.setBackgroundColor(hueShift(0xB002050F.toInt(), pal.hue))
        scrim.alpha = 0f
        scrim.setOnClickListener { closeResult() }
        overlay.addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = ResultPanel(this, pal) { closeResult() }
        val dm = resources.displayMetrics
        // Landscape: same compact card as the floating window (slim one-row
        // chrome kicks in from the panel's own aspect), centred. Portrait
        // keeps the locked full-width sheet.
        val landscape = dm.widthPixels > dm.heightPixels
        val plp = if (landscape) {
            FrameLayout.LayoutParams(
                Math.min((dm.widthPixels * 0.94f).toInt(), dp(560)),
                (dm.heightPixels * 0.74f).toInt()
            )
        } else {
            FrameLayout.LayoutParams(MATCH, (dm.heightPixels * 0.78f).toInt())
        }
        plp.gravity = if (landscape) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.TOP
        plp.leftMargin = if (landscape) 0 else dp(14)
        plp.rightMargin = if (landscape) 0 else dp(14)
        plp.topMargin = insetTop + dp(24)
        overlay.addView(panel, plp)
        frame.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))
        sheet = overlay
        sheetPanel = panel

        panel.alpha = 0f
        panel.scaleX = 0.92f
        panel.scaleY = 0.92f
        panel.translationY = dpf(28f)
        panel.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        scrim.animate().alpha(1f).setDuration(260).start()
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(300).setInterpolator(DecelerateInterpolator(1.8f))
            .withEndAction { panel.setLayerType(View.LAYER_TYPE_NONE, null) }
            .start()
        configure(panel)
    }

    private fun closeResult() {
        val o = sheet
        val p = sheetPanel
        if (o == null || p == null || sheetClosing) return
        sheetClosing = true
        p.hideKeyboard()
        p.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        o.getChildAt(0).animate().alpha(0f).setDuration(220).start()
        p.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).translationY(dpf(24f))
            .setDuration(220).setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                p.visibility = View.INVISIBLE
                frame.removeView(o)
                p.release()
                sheet = null
                sheetPanel = null
                sheetClosing = false
                if (tab != 2) renderTab(false)
            }.start()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val p = sheetPanel
        if (sheet != null && p != null) {
            if (!sheetClosing) p.handleBack()
            return
        }
        super.onBackPressed()
    }

    override fun onDestroy() {
        sheetPanel?.release()
        super.onDestroy()
    }

    // ───────── bubble control ─────────

    private fun bindState(on: Boolean, animate: Boolean) {
        power?.setOn(on, animate)
        stateTitle?.text = if (on) "Wordlet is active" else "Tap to start"
        stateSub?.text = if (on) "The bubble is floating over your apps." else "Turns on the floating bubble over your apps."
        chipText?.text = if (on) "Active" else "Idle"
        chipText?.setTextColor(if (on) pal.good else pal.textSoft)
        chipDot?.background = solidBg(if (on) pal.good else pal.textFaint, 100f)
    }

    private fun syncSoon() {
        handler.postDelayed({ if (tab == 0) bindState(FloatingService.running, true) }, 800)
        handler.postDelayed({ if (tab == 0) bindState(FloatingService.running, true) }, 1800)
    }

    private fun ensureOverlay(then: () -> Unit) {
        if (Settings.canDrawOverlays(this)) {
            then()
            return
        }
        val style = if (pal.dark) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert
        AlertDialog.Builder(this, style)
            .setTitle("One quick permission")
            .setMessage("Wordlet needs \"Display over other apps\" to float its bubble above your videos and pages. Tap Continue, switch it on, then come back.")
            .setPositiveButton("Continue") { _, _ ->
                pendingAction = then
                openOverlaySettings()
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun toggleBubble() {
        if (FloatingService.running) {
            stopService(Intent(this, FloatingService::class.java))
            bindState(false, true)
            syncSoon()
            return
        }
        ensureOverlay { requestNotificationThenStart() }
    }

    private fun requestNotificationThenStart() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        startBubble(null)
    }

    private fun startBubble(word: String?) {
        val i = Intent(this, FloatingService::class.java)
        if (word != null) i.putExtra(FloatingService.EXTRA_WORD, word)
        startForegroundService(i)
        if (tab == 0) bindState(true, true)
        syncSoon()
    }

    private fun openWord(word: String) {
        showResult(word)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) startBubble(null)
    }
}

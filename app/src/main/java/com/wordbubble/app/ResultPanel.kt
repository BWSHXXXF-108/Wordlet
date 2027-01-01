package com.wordbubble.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

// Wavy gradient picture with rounded corners, a soft dark veil and a light-catching edge.
class WaveDrawable(
    private val bmp: Bitmap,
    private val radiusPx: Float,
    private val strokePx: Float,
    private val hue: Int = 0
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val veil = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        veil.color = 0x26000000
        if (hue != 0) paint.colorFilter = hueFilter(hue)
        edge.style = Paint.Style.STROKE
        edge.strokeWidth = strokePx
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val l = bounds.left.toFloat()
        val t = bounds.top.toFloat()
        rect.set(l + strokePx / 2f, t + strokePx / 2f, l + w - strokePx / 2f, t + h - strokePx / 2f)
        val sc = max(w / bmp.width, h / bmp.height)
        val m = Matrix()
        m.setScale(sc, sc)
        m.postTranslate(l + (w - bmp.width * sc) / 2f, t + (h - bmp.height * sc) / 2f)
        val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        sh.setLocalMatrix(m)
        paint.shader = sh
        edge.shader = LinearGradient(
            l, t, l + w, t + h,
            intArrayOf(0x80FFFFFF.toInt(), 0x14FFFFFF, hueShift(0x4D6FA8FF, hue)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun draw(c: Canvas) {
        if (rect.width() <= 0f) return
        val r = min(radiusPx, min(rect.width(), rect.height()) / 2f)
        c.drawRoundRect(rect, r, r, paint)
        c.drawRoundRect(rect, r, r, veil)
        c.drawRoundRect(rect, r, r, edge)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

// The search window used by both the floating bubble and the app itself.
class ResultPanel(
    ctx: Context,
    private val pal: Palette,
    private val onClose: () -> Unit
) : LinearLayout(ctx) {

    lateinit var web: WebView
    lateinit var input: EditText
    private lateinit var hintBox: LinearLayout
    private lateinit var hintText: TextView
    private lateinit var progressFill: View
    private val handler = Handler(Looper.getMainLooper())
    private var retriesLeft = 0
    private var checkToken = 0
    private var currentUrl = ""
    private var currentQuery = ""
    private lateinit var tabs: Segmented
    private lateinit var headRow: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var searchBar: LinearLayout
    private lateinit var searchGo: FrameLayout
    private lateinit var progressTrack: FrameLayout
    private lateinit var defineBox: FrameLayout
    private lateinit var refineActions: LinearLayout
    private lateinit var refineBox: FrameLayout
    private lateinit var definePage: LinearLayout
    private lateinit var refinePage: LinearLayout
    // Landscape gets slim one-row chrome (Option D): same compact card
    // footprint, so captions under it stay visible while typing.
    private var compactLandscape = false
    private lateinit var refineWeb: WebView
    private lateinit var refineStatus: TextView
    private var currentTab = Prefs.lastPanelTab(ctx)
    private var refinePrimedVersion = -1

    /** Set by the floating service: a tap outside the window dismisses it,
     *  while the tap itself still lands on the app underneath. */
    var onOutsideTouch: (() -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch?.invoke()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    init {
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        orientation = LinearLayout.VERTICAL
        background = makeBackground()
        setPadding(dp(14), dp(14), dp(14), dp(14))

        // header
        val head = LinearLayout(ctx)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(LogoView(ctx, false, false, pal.hue), LinearLayout.LayoutParams(dp(30), dp(30)))
        val title = TextView(ctx)
        title.text = "Wordlet"
        title.textSize = 16f
        title.setTextColor(pal.text)
        title.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        title.setPadding(dp(10), 0, 0, 0)
        head.addView(title, LinearLayout.LayoutParams(0, wrap, 1f))
        val closeBtn = FrameLayout(ctx)
        closeBtn.background = ctx.solidBg(pal.chip, 100f)
        val xi = IconView(ctx, Ico.CLOSE)
        xi.tint = pal.textSoft
        closeBtn.addView(xi, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        closeBtn.setOnClickListener { onClose() }
        pressFx(closeBtn)
        head.addView(closeBtn, LinearLayout.LayoutParams(dp(34), dp(34)))
        addView(head, LinearLayout.LayoutParams(match, wrap))
        headRow = head
        titleView = title

        // Define / Refine tabs
        tabs = Segmented(ctx, pal, listOf("Define", "Refine"), currentTab) { i -> showTab(i) }
        val tabsLp = LinearLayout.LayoutParams(match, wrap)
        tabsLp.topMargin = dp(12)
        addView(tabs, tabsLp)

        definePage = LinearLayout(ctx)
        definePage.orientation = LinearLayout.VERTICAL
        addView(definePage, LinearLayout.LayoutParams(match, 0, 1f))
        refinePage = buildRefinePage(ctx)
        definePage.visibility = if (currentTab == 0) View.VISIBLE else View.GONE
        refinePage.visibility = if (currentTab == 1) View.VISIBLE else View.GONE
        addView(refinePage, LinearLayout.LayoutParams(match, 0, 1f))

        // search field
        val bar = LinearLayout(ctx)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = ctx.glassImg(pal, 18f, 255)
        bar.setPadding(dp(14), dp(4), dp(6), dp(4))
        val si = IconView(ctx, Ico.SEARCH)
        si.tint = pal.textSoft
        bar.addView(si, LinearLayout.LayoutParams(dp(18), dp(18)))
        val et = EditText(ctx)
        et.hint = "Type a word or phrase"
        et.setHintTextColor(pal.textFaint)
        et.setTextColor(pal.text)
        et.textSize = 16f
        et.background = null
        et.setSingleLine(true)
        et.inputType = InputType.TYPE_CLASS_TEXT
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        et.setPadding(dp(10), dp(10), dp(10), dp(10))
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                search(et.text.toString())
                true
            } else {
                false
            }
        }
        bar.addView(et, LinearLayout.LayoutParams(0, wrap, 1f))
        val go = FrameLayout(ctx)
        go.background = ctx.accentBg(pal, 14f)
        val ai = IconView(ctx, Ico.ARROW)
        ai.tint = pal.onAccent
        go.addView(ai, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        go.setOnClickListener { search(et.text.toString()) }
        pressFx(go)
        bar.addView(go, LinearLayout.LayoutParams(dp(40), dp(40)))
        val barLp = LinearLayout.LayoutParams(match, wrap)
        barLp.topMargin = dp(12)
        definePage.addView(bar, barLp)

        // progress line
        val track = FrameLayout(ctx)
        track.background = ctx.solidBg(pal.chip, 100f)
        val fill = View(ctx)
        fill.background = ctx.accentBg(pal, 100f)
        fill.pivotX = 0f
        fill.scaleX = 0f
        track.addView(fill, FrameLayout.LayoutParams(match, match))
        val trackLp = LinearLayout.LayoutParams(match, dp(3))
        trackLp.topMargin = dp(10)
        definePage.addView(track, trackLp)

        // result area
        val box = FrameLayout(ctx)
        box.background = ctx.glassImg(pal, 18f, 255)
        box.clipToOutline = true
        val radius = dpf(18f)
        box.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }

        val wv = WebView(ctx)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.setBackgroundColor(Color.WHITE)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.visibility = View.INVISIBLE
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (view != null && url != null && url.contains("/search")) scheduleOverviewCheck(view)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    showHint("Can't reach Google. Check your connection and try again.")
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                fill.animate().cancel()
                fill.alpha = 1f
                fill.scaleX = newProgress / 100f
                if (newProgress >= 100) fill.animate().alpha(0f).setStartDelay(250).setDuration(300).start()
            }
        }
        box.addView(wv, FrameLayout.LayoutParams(match, match))

        val hint = LinearLayout(ctx)
        hint.orientation = LinearLayout.VERTICAL
        hint.gravity = Gravity.CENTER
        hint.setPadding(dp(24), dp(24), dp(24), dp(24))
        val hi = IconView(ctx, Ico.SEARCH)
        hi.tint = pal.accentBright
        hint.addView(hi, LinearLayout.LayoutParams(dp(30), dp(30)))
        val ht = TextView(ctx)
        ht.text = "Type a word to see what it means"
        ht.textSize = 14f
        ht.gravity = Gravity.CENTER
        ht.setTextColor(pal.textSoft)
        val htLp = LinearLayout.LayoutParams(wrap, wrap)
        htLp.topMargin = dp(10)
        hint.addView(ht, htLp)
        box.addView(hint, FrameLayout.LayoutParams(match, match))

        val boxLp = LinearLayout.LayoutParams(match, 0, 1f)
        boxLp.topMargin = dp(10)
        definePage.addView(box, boxLp)

        searchBar = bar
        searchGo = go
        progressTrack = track
        defineBox = box
        web = wv
        input = et
        hintBox = hint
        hintText = ht
        progressFill = fill
    }

    // ───────────────── landscape slim chrome (Option D) ─────────────────
    // The panel keeps today's compact footprint in landscape (so video
    // captions below it stay readable while typing), but the three stacked
    // chrome rows merge into one: logo, Define/Refine tabs, search, close.
    // That hands ~120dp back to the definition. Views are reparented, never
    // rebuilt, so both WebViews and the Refine thread survive rotation.
    // Portrait restores the exact locked layout.

    // Decide from the measure specs first so the merged row is measured
    // correctly in the same pass; onSizeChanged is the fallback.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (w > 0 && h > 0 && ::searchBar.isInitialized) applyCompactLandscape(w > h)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0 || !::searchBar.isInitialized) return
        applyCompactLandscape(w > h)
    }

    private fun applyCompactLandscape(compact: Boolean) {
        if (compact == compactLandscape) return
        compactLandscape = compact
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        if (compact) {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            titleView.visibility = View.GONE
            (tabs.parent as? ViewGroup)?.removeView(tabs)
            headRow.addView(tabs, 1, LinearLayout.LayoutParams(dp(184), wrap).apply {
                leftMargin = dp(8)
            })
            (searchBar.parent as? ViewGroup)?.removeView(searchBar)
            headRow.addView(searchBar, 2, LinearLayout.LayoutParams(0, wrap, 1f).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
            })
            tabs.setCompact(true)
            searchBar.setPadding(dp(12), dp(3), dp(5), dp(3))
            // The slim 42dp bar keeps neither the portrait 18dp outer
            // radius (nearly a pill at this height) nor the 14dp arrow
            // radius: 14 outer / 11 arrow stays concentric with the 3dp
            // inset and matches the rectangular container.
            searchBar.background = context.glassImg(pal, 14f, 255)
            searchGo.background = context.accentBg(pal, 11f)
            input.setPadding(dp(8), dp(6), dp(8), dp(6))
            searchGo.layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            (progressTrack.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
            (defineBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
            (refineActions.layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
            refineStatus.setPadding(dp(4), dp(5), dp(4), 0)
            (refineBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        } else {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            (tabs.parent as? ViewGroup)?.removeView(tabs)
            addView(tabs, 1, LinearLayout.LayoutParams(match, wrap).apply {
                topMargin = dp(12)
            })
            (searchBar.parent as? ViewGroup)?.removeView(searchBar)
            definePage.addView(searchBar, 0, LinearLayout.LayoutParams(match, wrap).apply {
                topMargin = dp(12)
            })
            titleView.visibility = View.VISIBLE
            searchBar.visibility = View.VISIBLE
            tabs.setCompact(false)
            searchBar.setPadding(dp(14), dp(4), dp(6), dp(4))
            searchBar.background = context.glassImg(pal, 18f, 255)
            searchGo.background = context.accentBg(pal, 14f)
            input.setPadding(dp(10), dp(10), dp(10), dp(10))
            searchGo.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            (progressTrack.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            (defineBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            (refineActions.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            refineStatus.setPadding(dp(4), dp(8), dp(4), 0)
            (refineBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        }
        updateCompactRow()
        requestLayout()
    }

    /** In compact landscape the search field lives in the top row on Define;
     *  on Refine it steps aside and the tabs stretch, leaving the action
     *  buttons their full-width row below. */
    private fun updateCompactRow() {
        if (!compactLandscape || !::searchBar.isInitialized) return
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        if (currentTab == 0) {
            searchBar.visibility = View.VISIBLE
            tabs.layoutParams = LinearLayout.LayoutParams(dp(184), wrap).apply {
                leftMargin = dp(8)
            }
        } else {
            searchBar.visibility = View.GONE
            tabs.layoutParams = LinearLayout.LayoutParams(0, wrap, 1f).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
            }
        }
    }

    private fun makeBackground(): Drawable {
        if (pal.dark) {
            try {
                val b = BitmapFactory.decodeResource(context.resources, R.drawable.bg_wave)
                if (b != null) return WaveDrawable(b, dpf(26f), dp(1).toFloat(), pal.hue)
            } catch (e: Exception) {
            }
        }
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(pal.panelTop, pal.panelBottom))
        bg.cornerRadius = dpf(26f)
        bg.setStroke(dp(1), pal.panelStroke)
        return bg
    }

    private fun showHint(msg: String) {
        hintText.text = msg
        hintBox.visibility = View.VISIBLE
        web.visibility = View.INVISIBLE
    }

    fun search(raw: String) {
        showTab(0)
        val word = raw.trim()
        if (word.isEmpty()) return
        History.add(context, word)
        input.setText(word)
        input.setSelection(word.length)
        hintBox.visibility = View.GONE
        web.visibility = View.VISIBLE
        val url = "https://www.google.com/search?hl=en&q=" + Uri.encode("define " + word)
        currentQuery = word
        currentUrl = url
        retriesLeft = 2
        checkToken++
        web.loadUrl(url)
        hideKeyboard()
    }

    // Google sometimes answers a first search with "Can't generate an AI overview right now".
    // When that happens, repeat the search the way Google's own search button does.
    private fun scheduleOverviewCheck(view: WebView) {
        if (retriesLeft <= 0) return
        val t = ++checkToken
        for (d in longArrayOf(1600L, 3400L)) {
            handler.postDelayed({ if (t == checkToken && retriesLeft > 0) inspect(view) }, d)
        }
    }

    private fun inspect(view: WebView) {
        val js = "(function(){var t=document.body?document.body.innerText:'';" +
            "if(t.indexOf('generate an AI overview')>=0)return 'fail';return 'ok';})()"
        view.evaluateJavascript(js) { r ->
            if (r != null && r.contains("fail") && retriesLeft > 0) retry(view)
        }
    }

    private fun retry(view: WebView) {
        retriesLeft--
        checkToken++
        val q = JSONObject.quote("define " + currentQuery)
        val js = "(function(){var f=document.querySelector('form[action=\"/search\"]');if(!f)return 'none';" +
            "var i=f.querySelector('[name=q]');if(i&&!i.value){i.value=" + q + ";}f.submit();return 'form';})()"
        view.evaluateJavascript(js) { r ->
            if (r == null || r.contains("none")) view.loadUrl(currentUrl)
        }
    }

    fun focusInput() {
        if (currentTab == 1) return
        input.requestFocus()
        input.postDelayed({
            try {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            } catch (e: Exception) {
            }
        }, 320)
    }

    fun hideKeyboard() {
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(input.windowToken, 0)
        } catch (e: Exception) {
        }
    }

    fun handleBack() {
        if (currentTab == 0 && web.visibility == View.VISIBLE && web.canGoBack()) web.goBack() else onClose()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        try {
            web.stopLoading()
            web.destroy()
        } catch (e: Exception) {
        }
        try {
            refineWeb.stopLoading()
            refineWeb.destroy()
        } catch (e: Exception) {
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) handleBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ───────────────────────── Refine tab (Google AI Mode) ─────────────────────────
    // AI Mode is primed by opening it with the template prompt as the first
    // message (search?udm=50&q=<prompt>), exactly like the manual workflow.
    // Drafts then go into AI Mode's own follow-up box; New chat re-primes.

    private fun aiModeUrl(prompt: String): String =
        "https://www.google.com/search?udm=50&hl=en&q=" + Uri.encode(prompt)

    private fun refineButton(ctx: Context, label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val b = TextView(ctx)
        b.text = label
        b.textSize = 12.5f
        b.gravity = Gravity.CENTER
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.setPadding(dp(10), dp(9), dp(10), dp(9))
        if (primary) {
            b.setTextColor(pal.onAccent)
            b.background = ctx.accentBg(pal, 100f)
        } else {
            b.setTextColor(pal.textSoft)
            b.background = ctx.solidBg(pal.chip, 100f, pal.cardStroke, 1)
        }
        b.setOnClickListener { onClick() }
        pressFx(b, 0.96f)
        return b
    }

    private fun buildRefinePage(ctx: Context): LinearLayout {
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val page = LinearLayout(ctx)
        page.orientation = LinearLayout.VERTICAL

        val actions = LinearLayout(ctx)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.gravity = Gravity.CENTER_VERTICAL
        val gap = dp(8)
        actions.addView(
            refineButton(ctx, "\u21BB  New chat", false) { resetRefine() },
            LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = gap }
        )
        actions.addView(
            refineButton(ctx, "Paste draft", false) { pasteDraft() },
            LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = gap }
        )
        actions.addView(
            refineButton(ctx, "Copy latest", true) { copyLatest() },
            LinearLayout.LayoutParams(0, wrap, 1f)
        )
        val actionsLp = LinearLayout.LayoutParams(match, wrap)
        actionsLp.topMargin = dp(12)
        page.addView(actions, actionsLp)
        refineActions = actions

        val status = TextView(ctx)
        status.text = "Your refiner chat will be set up here."
        status.textSize = 12f
        status.setTextColor(pal.textFaint)
        status.setPadding(dp(4), dp(8), dp(4), 0)
        page.addView(status, LinearLayout.LayoutParams(match, wrap))
        refineStatus = status

        val box = FrameLayout(ctx)
        box.background = ctx.glassImg(pal, 18f, 255)
        box.clipToOutline = true
        val radius = dpf(18f)
        box.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        val rw = WebView(ctx)
        rw.settings.javaScriptEnabled = true
        rw.settings.domStorageEnabled = true
        rw.settings.databaseEnabled = true
        rw.setBackgroundColor(Color.WHITE)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(rw, true)
        rw.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (currentTab == 1) {
                    refineStatus.text = "Ready \u2014 paste your draft in the box below, then Copy latest."
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    refineStatus.text = "Can\u2019t reach Google. Check your connection, then tap New chat."
                }
            }
        }
        box.addView(rw, FrameLayout.LayoutParams(match, match))
        val boxLp = LinearLayout.LayoutParams(match, 0, 1f)
        boxLp.topMargin = dp(10)
        page.addView(box, boxLp)
        refineBox = box
        refineWeb = rw
        return page
    }

    fun openDefine() = showTab(0)

    fun openRefine() = showTab(1)

    /** Reopen on whichever tab was used last, across closes and restarts. */
    fun openLastTab() = showTab(Prefs.lastPanelTab(context))

    private fun showTab(i: Int) {
        Prefs.setLastPanelTab(context, i)
        if (i == currentTab && ::definePage.isInitialized) {
            if (i == 1) primeRefine(false)
            updateCompactRow()
            return
        }
        currentTab = i
        updateCompactRow()
        if (::tabs.isInitialized) tabs.setSelectedSilently(i)
        definePage.visibility = if (i == 0) View.VISIBLE else View.GONE
        refinePage.visibility = if (i == 1) View.VISIBLE else View.GONE
        if (i == 1) {
            hideKeyboard()
            primeRefine(false)
        }
    }

    private fun primeRefine(force: Boolean) {
        val version = Prefs.refinePromptVersion(context)
        if (!force && refinePrimedVersion == version) return
        refinePrimedVersion = version
        refineStatus.text = "Setting up your refiner chat\u2026"
        refineWeb.loadUrl(aiModeUrl(Prefs.refinePrompt(context)))
    }

    private fun resetRefine() {
        try {
            refineWeb.clearHistory()
        } catch (e: Exception) {
        }
        refinePrimedVersion = -1
        primeRefine(true)
        Toast.makeText(context, "Fresh refiner chat", Toast.LENGTH_SHORT).show()
    }

    private fun copyLatest() {
        // The corrected text arrives in a code block; take the last one.
        val js = "(function(){var els=document.querySelectorAll('pre code, pre');" +
            "for(var i=els.length-1;i>=0;i--){var t=(els[i].innerText||'').trim();" +
            "if(t.length>0)return t;}return '';})()"
        refineWeb.evaluateJavascript(js) { r ->
            var text = ""
            try {
                if (r != null && r != "null") text = JSONObject("{\"v\":" + r + "}").optString("v")
            } catch (e: Exception) {
            }
            if (text.isBlank()) {
                Toast.makeText(context, "Nothing to copy yet \u2014 wait for the reply to finish.", Toast.LENGTH_LONG).show()
            } else {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Wordlet refined message", text))
                Toast.makeText(context, "Copied \u2014 paste it in your chat.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pasteDraft() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString() ?: ""
        } else ""
        if (text.isBlank()) {
            refineStatus.text = "Copy your rough draft first, then tap Paste draft."
            Toast.makeText(context, "Copy your rough draft first, then tap Paste draft.", Toast.LENGTH_LONG).show()
            return
        }
        val payload = JSONObject.quote(text)
        // AI Mode's follow-up box is a framework-controlled field, and the page
        // holds other hidden inputs too. Pick the visible, bottom-most field
        // (the follow-up box), insert the way a real paste would, then verify
        // the text actually landed before claiming success.
        val js = "(function(){var t=" + payload + ";" +
            "var els=[].slice.call(document.querySelectorAll('textarea,[contenteditable=\"true\"]'));" +
            "els=els.filter(function(e){var r=e.getBoundingClientRect();" +
            "return r.width>80&&r.height>10&&e.offsetParent!==null;});" +
            "if(!els.length)return 'none';" +
            "els.sort(function(a,b){return b.getBoundingClientRect().bottom-a.getBoundingClientRect().bottom;});" +
            "var el=els[0];el.focus();el.click();" +
            "try{document.execCommand('selectAll',false,null);}catch(e){}" +
            "var done=false;try{done=document.execCommand('insertText',false,t);}catch(e){}" +
            "var val=(el.value!==undefined?el.value:el.innerText)||'';" +
            "if(val.indexOf(t.slice(0,24))<0&&el.value!==undefined){" +
            "var proto=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;" +
            "var s=Object.getOwnPropertyDescriptor(proto,'value');" +
            "if(s&&s.set)s.set.call(el,t);else el.value=t;" +
            "el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:t}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "val=el.value||'';}" +
            "return val.indexOf(t.slice(0,24))>=0?'ok':'fail';})()"
        refineWeb.evaluateJavascript(js) { r ->
            if (r != null && r.contains("ok")) {
                refineStatus.text = "Draft pasted \u2014 tap send in AI Mode, then Copy latest."
                Toast.makeText(context, "Draft pasted.", Toast.LENGTH_SHORT).show()
            } else {
                // Guaranteed path: send template + draft as a fresh AI Mode chat.
                refinePrimedVersion = Prefs.refinePromptVersion(context)
                refineStatus.text = "Sending your draft as a fresh refiner chat\u2026"
                refineWeb.loadUrl(aiModeUrl(Prefs.refinePrompt(context) + "\n\n" + text))
                Toast.makeText(context, "Draft sent as a fresh refiner chat.", Toast.LENGTH_SHORT).show()
            }
        }
    }

}

package com.wordbubble.app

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

        // search field
        val bar = LinearLayout(ctx)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = ctx.glassImg(pal, 18f, 255)
        bar.setPadding(dp(14), dp(4), dp(6), dp(4))
        val si = IconView(ctx, Ico.SEARCH)
        si.tint = pal.textFaint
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
        addView(bar, barLp)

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
        addView(track, trackLp)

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
        addView(box, boxLp)

        web = wv
        input = et
        hintBox = hint
        hintText = ht
        progressFill = fill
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
        if (web.visibility == View.VISIBLE && web.canGoBack()) web.goBack() else onClose()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        try {
            web.stopLoading()
            web.destroy()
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
}

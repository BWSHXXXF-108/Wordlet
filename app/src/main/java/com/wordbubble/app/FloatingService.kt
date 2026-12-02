package com.wordbubble.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min

class FloatingService : Service() {

    companion object {
        @Volatile
        var running = false
        const val EXTRA_WORD = "word"
        const val EXTRA_REFRESH = "refresh"
        const val ACTION_STOP = "com.wordbubble.app.STOP"
        private const val CHANNEL_ID = "wordlet_bubble"
    }

    private lateinit var wm: WindowManager
    private lateinit var themed: Context
    private lateinit var pal: Palette
    private val handler = Handler(Looper.getMainLooper())

    private var bubble: LogoView? = null
    private var panel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelShown = false
    private var closing = false
    private var web: WebView? = null
    private var input: EditText? = null
    private var hintBox: View? = null
    private var hintText: TextView? = null
    private var progressFill: View? = null
    private var snapAnim: ValueAnimator? = null
    private val fadeRunnable = Runnable { fadeBubble() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        pal = Palette(Prefs.isDark(this))
        themed = ContextThemeWrapper(this, android.R.style.Theme_Material_NoActionBar)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(1, buildNotification())
        } catch (e: Exception) {
            // keep going; the bubble still works while the app is alive
        }
        if (intent?.getBooleanExtra(EXTRA_REFRESH, false) == true) removeBubble()
        if (bubble == null) addBubble()
        val word = intent?.getStringExtra(EXTRA_WORD)
        if (word != null) showPanel(word)
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Bubble running", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FloatingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Wordlet is active")
            .setContentText("Tap the floating bubble to look up a word")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Turn off", stop)
            .setOngoing(true)
            .build()
    }

    // ───────────────── bubble ─────────────────

    private fun addBubble() {
        val dm = resources.displayMetrics
        val size = dp(Prefs.bubbleDp(this)) + dp(12)
        val v = LogoView(this, true, true)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        val sp = Prefs.sp(this)
        val savedX = sp.getInt("bx", -1)
        val savedY = sp.getInt("by", -1)
        lp.x = if (savedX >= 0) savedX.coerceAtMost(dm.widthPixels - size) else dm.widthPixels - size
        lp.y = if (savedY >= 0) savedY.coerceAtMost(dm.heightPixels - size - dp(48)) else (dm.heightPixels * 0.35f).toInt()

        v.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0
            var sy = 0
            var tx = 0f
            var ty = 0f
            var moved = false

            override fun onTouch(view: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        snapAnim?.cancel()
                        handler.removeCallbacks(fadeRunnable)
                        sx = lp.x
                        sy = lp.y
                        tx = e.rawX
                        ty = e.rawY
                        moved = false
                        view.animate().alpha(1f).scaleX(1.1f).scaleY(1.1f).setDuration(120).start()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - tx).toInt()
                        val dy = (e.rawY - ty).toInt()
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                        if (moved) {
                            lp.x = sx + dx
                            lp.y = sy + dy
                            try {
                                wm.updateViewLayout(view, lp)
                            } catch (ex: Exception) {
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                        if (!moved) showPanel(null) else snapToEdge(lp, view)
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                        snapToEdge(lp, view)
                        return true
                    }
                }
                return false
            }
        })

        try {
            wm.addView(v, lp)
            bubble = v
            if (panelShown) v.visibility = View.INVISIBLE
            scheduleFade()
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun snapToEdge(lp: WindowManager.LayoutParams, view: View) {
        val dm = resources.displayMetrics
        val size = lp.width
        val targetX = if (lp.x + size / 2 < dm.widthPixels / 2) 0 else dm.widthPixels - size
        lp.y = lp.y.coerceIn(dp(24), dm.heightPixels - size - dp(48))
        snapAnim?.cancel()
        val a = ValueAnimator.ofInt(lp.x, targetX)
        a.duration = 240
        a.interpolator = DecelerateInterpolator(1.6f)
        a.addUpdateListener {
            lp.x = it.animatedValue as Int
            try {
                wm.updateViewLayout(view, lp)
            } catch (e: Exception) {
            }
        }
        a.start()
        snapAnim = a
        Prefs.sp(this).edit().putInt("bx", targetX).putInt("by", lp.y).apply()
        scheduleFade()
    }

    private fun scheduleFade() {
        handler.removeCallbacks(fadeRunnable)
        handler.postDelayed(fadeRunnable, 3500)
    }

    private fun fadeBubble() {
        if (!panelShown) bubble?.animate()?.alpha(Prefs.idleAlpha(this))?.setDuration(700)?.start()
    }

    private fun removeBubble() {
        handler.removeCallbacks(fadeRunnable)
        snapAnim?.cancel()
        val b = bubble
        if (b != null) {
            try {
                wm.removeView(b)
            } catch (e: Exception) {
            }
        }
        bubble = null
    }

    // ───────────────── search window ─────────────────

    private fun buildPanel() {
        pal = Palette(Prefs.isDark(this))
        themed = ContextThemeWrapper(
            this,
            if (pal.dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar
        )
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        val root = object : LinearLayout(themed) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) {
                        val w = web
                        if (w != null && w.visibility == View.VISIBLE && w.canGoBack()) w.goBack() else hidePanel()
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        root.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(pal.panelTop, pal.panelBottom))
        bg.cornerRadius = dpf(26f)
        bg.setStroke(dp(1), pal.panelStroke)
        root.background = bg
        root.setPadding(dp(14), dp(14), dp(14), dp(14))

        // header
        val head = LinearLayout(themed)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(LogoView(themed, false, false), LinearLayout.LayoutParams(dp(30), dp(30)))
        val title = TextView(themed)
        title.text = "Wordlet"
        title.textSize = 16f
        title.setTextColor(pal.text)
        title.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        title.setPadding(dp(10), 0, 0, 0)
        head.addView(title, LinearLayout.LayoutParams(0, wrap, 1f))
        val closeBtn = FrameLayout(themed)
        closeBtn.background = solidBg(pal.chip, 100f)
        val xi = IconView(themed, Ico.CLOSE)
        xi.tint = pal.textSoft
        closeBtn.addView(xi, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        closeBtn.setOnClickListener { hidePanel() }
        pressFx(closeBtn)
        head.addView(closeBtn, LinearLayout.LayoutParams(dp(34), dp(34)))
        root.addView(head, LinearLayout.LayoutParams(match, wrap))

        // search field
        val bar = LinearLayout(themed)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = glassBg(pal, 18f)
        bar.setPadding(dp(14), dp(4), dp(6), dp(4))
        val si = IconView(themed, Ico.SEARCH)
        si.tint = pal.textFaint
        bar.addView(si, LinearLayout.LayoutParams(dp(18), dp(18)))
        val et = EditText(themed)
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
        val go = FrameLayout(themed)
        go.background = accentBg(14f)
        val ai = IconView(themed, Ico.ARROW)
        ai.tint = Color.WHITE
        go.addView(ai, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        go.setOnClickListener { search(et.text.toString()) }
        pressFx(go)
        bar.addView(go, LinearLayout.LayoutParams(dp(40), dp(40)))
        val barLp = LinearLayout.LayoutParams(match, wrap)
        barLp.topMargin = dp(12)
        root.addView(bar, barLp)

        // progress line
        val track = FrameLayout(themed)
        track.background = solidBg(pal.chip, 100f)
        val fill = View(themed)
        fill.background = accentBg(100f)
        fill.pivotX = 0f
        fill.scaleX = 0f
        track.addView(fill, FrameLayout.LayoutParams(match, match))
        val trackLp = LinearLayout.LayoutParams(match, dp(3))
        trackLp.topMargin = dp(10)
        root.addView(track, trackLp)

        // result area
        val box = FrameLayout(themed)
        box.background = glassBg(pal, 18f)
        box.clipToOutline = true
        val radius = dpf(18f)
        box.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }

        val wv = WebView(themed)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.setBackgroundColor(Color.WHITE)
        wv.visibility = View.INVISIBLE
        wv.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    showHint("Can't reach Google. Check your connection and try again.")
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val f = progressFill ?: return
                f.animate().cancel()
                f.alpha = 1f
                f.scaleX = newProgress / 100f
                if (newProgress >= 100) f.animate().alpha(0f).setStartDelay(250).setDuration(300).start()
            }
        }
        box.addView(wv, FrameLayout.LayoutParams(match, match))

        val hint = LinearLayout(themed)
        hint.orientation = LinearLayout.VERTICAL
        hint.gravity = Gravity.CENTER
        hint.setPadding(dp(24), dp(24), dp(24), dp(24))
        val hi = IconView(themed, Ico.SEARCH)
        hi.tint = pal.accentBright
        hint.addView(hi, LinearLayout.LayoutParams(dp(30), dp(30)))
        val ht = TextView(themed)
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
        root.addView(box, boxLp)

        val dm = resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            min((dm.widthPixels * 0.94f).toInt(), dp(560)),
            (dm.heightPixels * 0.66f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(28)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING

        panel = root
        panelParams = lp
        web = wv
        input = et
        hintBox = hint
        hintText = ht
        progressFill = fill
    }

    private fun showHint(msg: String) {
        hintText?.text = msg
        hintBox?.visibility = View.VISIBLE
        web?.visibility = View.INVISIBLE
    }

    private fun destroyPanel() {
        val p = panel
        if (p != null) {
            p.animate().cancel()
            if (panelShown) {
                try {
                    wm.removeView(p)
                } catch (e: Exception) {
                }
            }
        }
        web?.destroy()
        web = null
        panel = null
        panelShown = false
        closing = false
    }

    private fun showPanel(word: String?) {
        if (panel != null && pal.dark != Prefs.isDark(this)) destroyPanel()
        if (closing) {
            val p = panel
            if (p != null) {
                p.animate().cancel()
                p.setLayerType(View.LAYER_TYPE_NONE, null)
                try {
                    wm.removeView(p)
                } catch (e: Exception) {
                }
            }
            panelShown = false
            closing = false
        }
        if (panel == null) buildPanel()
        val p = panel ?: return
        val lp = panelParams ?: return
        if (!panelShown) {
            try {
                p.animate().cancel()
                p.alpha = 0f
                p.scaleX = 0.14f
                p.scaleY = 0.14f
                p.translationY = 0f
                wm.addView(p, lp)
                panelShown = true
                handler.removeCallbacks(fadeRunnable)
                p.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        p.viewTreeObserver.removeOnPreDrawListener(this)
                        aimAtBubble(p)
                        bubble?.visibility = View.INVISIBLE
                        p.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        p.animate().alpha(1f).scaleX(1f).scaleY(1f)
                            .setDuration(300)
                            .setInterpolator(DecelerateInterpolator(1.8f))
                            .withEndAction { p.setLayerType(View.LAYER_TYPE_NONE, null) }
                            .start()
                        return true
                    }
                })
            } catch (e: Exception) {
                stopSelf()
                return
            }
        }
        if (word != null) {
            search(word)
        } else {
            val et = input ?: return
            et.requestFocus()
            et.postDelayed({
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
            }, 320)
        }
    }

    // Point the zoom at the centre of the bubble so the window grows from / shrinks into it.
    private fun aimAtBubble(p: View) {
        val sx = p.scaleX
        val sy = p.scaleY
        p.scaleX = 1f
        p.scaleY = 1f
        val pl = IntArray(2)
        p.getLocationOnScreen(pl)
        val b = bubble
        if (b != null && b.width > 0) {
            val bl = IntArray(2)
            b.getLocationOnScreen(bl)
            p.pivotX = bl[0] + b.width / 2f - pl[0]
            p.pivotY = bl[1] + b.height / 2f - pl[1]
        } else {
            p.pivotX = p.width / 2f
            p.pivotY = p.height / 2f
        }
        p.scaleX = sx
        p.scaleY = sy
    }

    private fun hidePanel() {
        val p = panel
        if (!panelShown || p == null || closing) return
        hideKeyboard()
        closing = true
        aimAtBubble(p)
        p.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        p.animate().alpha(0f).scaleX(0.14f).scaleY(0.14f)
            .setDuration(240)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                try {
                    wm.removeView(p)
                } catch (e: Exception) {
                }
                p.setLayerType(View.LAYER_TYPE_NONE, null)
                p.alpha = 1f
                p.scaleX = 1f
                p.scaleY = 1f
                panelShown = false
                closing = false
                val b = bubble
                if (b != null) {
                    b.visibility = View.VISIBLE
                    b.alpha = 1f
                    b.scaleX = 0.6f
                    b.scaleY = 0.6f
                    b.animate().scaleX(1f).scaleY(1f).setDuration(240)
                        .setInterpolator(OvershootInterpolator(2f)).start()
                }
                scheduleFade()
            }.start()
    }

    private fun hideKeyboard() {
        val et = input ?: return
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(et.windowToken, 0)
        } catch (e: Exception) {
        }
    }

    private fun search(raw: String) {
        val word = raw.trim()
        if (word.isEmpty()) return
        History.add(this, word)
        input?.setText(word)
        input?.setSelection(word.length)
        hintBox?.visibility = View.GONE
        web?.visibility = View.VISIBLE
        web?.loadUrl("https://www.google.com/search?hl=en&q=" + Uri.encode("define " + word))
        hideKeyboard()
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        removeBubble()
        destroyPanel()
        super.onDestroy()
    }
}

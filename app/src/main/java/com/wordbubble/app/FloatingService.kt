package com.wordbubble.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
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
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class FloatingService : Service() {
    companion object {
        @Volatile var running = false
        const val EXTRA_WORD = "word"
        private const val CHANNEL_ID = "wordlet_bubble"
    }

    private lateinit var wm: WindowManager
    private lateinit var themed: Context
    private var bubble: TextView? = null
    private var panel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelShown = false
    private var web: WebView? = null
    private var input: EditText? = null
    private val handler = Handler(Looper.getMainLooper())
    private var dark = false

    private val bg get() = if (dark) Color.rgb(7, 18, 37) else Color.rgb(246, 250, 255)
    private val surface get() = if (dark) Color.rgb(13, 31, 57) else Color.WHITE
    private val surfaceAlt get() = if (dark) Color.rgb(21, 49, 83) else Color.rgb(229, 242, 255)
    private val ink get() = if (dark) Color.rgb(239, 247, 255) else Color.rgb(20, 43, 72)
    private val muted get() = if (dark) Color.rgb(159, 184, 214) else Color.rgb(91, 119, 153)
    private val blue = Color.rgb(42, 139, 255)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private val fadeRunnable = Runnable {
        if (!panelShown) bubble?.animate()?.alpha(0.34f)?.setDuration(650)?.setInterpolator(DecelerateInterpolator())?.start()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        themed = ContextThemeWrapper(this, android.R.style.Theme_Material_Light_NoActionBar)
        dark = getSharedPreferences("appearance", MODE_PRIVATE).getBoolean("dark", false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startForeground(1, buildNotification()) } catch (_: Exception) { }
        if (bubble == null) addBubble()
        val word = intent?.getStringExtra(EXTRA_WORD)
        if (word != null) showPanel(word)
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Wordlet bubble", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Wordlet is ready")
            .setContentText("Tap the floating bubble to look up a word")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun rounded(color: Int, radius: Int, stroke: Int = Color.TRANSPARENT): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }

    private fun blueGradient(radius: Int): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(65, 166, 255), Color.rgb(23, 91, 216))
    ).apply { cornerRadius = dp(radius).toFloat() }

    private fun scheduleFade() {
        handler.removeCallbacks(fadeRunnable)
        handler.postDelayed(fadeRunnable, 3500)
    }

    private fun wakeBubble() {
        handler.removeCallbacks(fadeRunnable)
        bubble?.animate()?.alpha(0.98f)?.setDuration(140)?.start()
    }

    private fun addBubble() {
        val size = dp(54)
        val tv = TextView(themed).apply {
            text = "W"
            textSize = 23f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = blueGradient(27)
            elevation = dp(9).toFloat()
            alpha = 0.98f
        }
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dp(8)
        lp.y = dp(230)
        tv.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        wakeBubble(); startX = lp.x; startY = lp.y; touchX = e.rawX; touchY = e.rawY; moved = false
                        tv.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).start()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - touchX).toInt(); val dy = (e.rawY - touchY).toInt()
                        if (abs(dx) > dp(5) || abs(dy) > dp(5)) moved = true
                        if (moved) { lp.x = startX + dx; lp.y = startY + dy; wm.updateViewLayout(tv, lp) }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        tv.animate().scaleX(1f).scaleY(1f).setDuration(130).start()
                        if (!moved) showPanel(null) else scheduleFade()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> { tv.animate().scaleX(1f).scaleY(1f).setDuration(130).start(); scheduleFade(); return true }
                }
                return false
            }
        })
        try { wm.addView(tv, lp); bubble = tv; scheduleFade() } catch (_: Exception) { stopSelf() }
    }

    private fun buildPanel() {
        val root = object : LinearLayout(themed) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) {
                        val current = web
                        if (current != null && current.canGoBack()) current.goBack() else hidePanel()
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surface, 25, if (dark) Color.rgb(52, 93, 143) else Color.rgb(206, 226, 247))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            elevation = dp(18).toFloat()
        }

        val top = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(3), dp(3), dp(10))
        }
        val mark = TextView(themed).apply {
            text = "W"; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); background = blueGradient(12)
        }
        top.addView(mark, LinearLayout.LayoutParams(dp(34), dp(34)))
        val brand = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, 0, 0) }
        brand.addView(TextView(themed).apply { text = "Wordlet"; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ink) })
        brand.addView(TextView(themed).apply { text = "QUICK LOOKUP"; textSize = 9f; letterSpacing = .12f; setTextColor(muted) })
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val close = TextView(themed).apply {
            text = "×"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(muted)
            background = rounded(surfaceAlt, 15); setOnClickListener { hidePanel() }
        }
        top.addView(close, LinearLayout.LayoutParams(dp(40), dp(40)))

        val searchBar = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(surfaceAlt, 17, if (dark) Color.rgb(44, 80, 121) else Color.rgb(207, 227, 249))
            setPadding(dp(12), dp(2), dp(5), dp(2))
        }
        val et = EditText(themed).apply {
            hint = "Look up a word…"; textSize = 15f; setTextColor(ink); setHintTextColor(muted)
            setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(dp(3), dp(11), dp(3), dp(11))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) { search(text.toString()); true } else false
            }
        }
        searchBar.addView(et, LinearLayout.LayoutParams(0, -2, 1f))
        val go = TextView(themed).apply {
            text = "Search"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); background = blueGradient(13); setPadding(dp(15), dp(11), dp(15), dp(11))
            setOnClickListener { search(et.text.toString()) }
        }
        searchBar.addView(go)

        val wv = WebView(themed).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            webViewClient = WebViewClient(); setBackgroundColor(if (dark) Color.rgb(11, 24, 43) else Color.WHITE)
        }
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(searchBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        root.addView(wv, LinearLayout.LayoutParams(-1, 0, 1f))

        val dm = resources.displayMetrics
        val width = (dm.widthPixels * 0.94f).toInt().coerceAtMost(dp(560))
        val height = (dm.heightPixels * 0.68f).toInt()
        val lp = WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(34)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        root.alpha = 0f; root.scaleX = .97f; root.scaleY = .97f
        panel = root; panelParams = lp; web = wv; input = et
    }

    private fun showPanel(word: String?) {
        if (panel == null) buildPanel()
        val p = panel ?: return
        val lp = panelParams ?: return
        if (!panelShown) {
            try {
                wm.addView(p, lp); panelShown = true
                handler.removeCallbacks(fadeRunnable)
                bubble?.visibility = View.INVISIBLE
                p.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(190).setInterpolator(DecelerateInterpolator()).start()
            } catch (_: Exception) { stopSelf(); return }
        }
        if (word != null) search(word) else {
            val et = input ?: return
            et.requestFocus()
            et.postDelayed({ (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) }, 260)
        }
    }

    private fun hidePanel() {
        hideKeyboard()
        val p = panel
        if (panelShown && p != null) {
            try { wm.removeView(p) } catch (_: Exception) { }
        }
        panelShown = false
        bubble?.visibility = View.VISIBLE
        scheduleFade()
    }

    private fun hideKeyboard() {
        val et = input ?: return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(et.windowToken, 0)
    }

    private fun search(raw: String) {
        val word = raw.trim()
        if (word.isEmpty()) return
        History.add(this, word)
        input?.setText(word)
        val url = "https://www.google.com/search?hl=en&q=" + Uri.encode("define " + word)
        web?.loadUrl(url)
        hideKeyboard()
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        hidePanel()
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        bubble = null
        web?.destroy(); web = null
        super.onDestroy()
    }
}

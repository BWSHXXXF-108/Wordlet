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
import android.os.IBinder
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        @Volatile
        var running = false
        const val EXTRA_WORD = "word"
        private const val CHANNEL_ID = "bubble"
    }

    private lateinit var wm: WindowManager
    private lateinit var themed: Context
    private var bubble: View? = null
    private var panel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelShown = false
    private var web: WebView? = null
    private var input: EditText? = null

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        themed = ContextThemeWrapper(this, android.R.style.Theme_Material_Light_NoActionBar)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(1, buildNotification())
        } catch (e: Exception) {
            // keep going; the bubble still works while the app is alive
        }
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
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("WordBubble is on")
            .setContentText("Tap the floating bubble to look up a word")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    // ---------- Floating bubble ----------

    private fun addBubble() {
        val size = dp(52)
        val tv = android.widget.TextView(themed)
        tv.text = "Aa"
        tv.setTextColor(Color.WHITE)
        tv.textSize = 16f
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.gravity = Gravity.CENTER
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(Color.parseColor("#1A73E8"))
        tv.background = bg
        tv.alpha = 0.92f

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 0
        lp.y = dp(220)

        tv.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            var moved = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x
                        startY = lp.y
                        touchX = e.rawX
                        touchY = e.rawY
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - touchX).toInt()
                        val dy = (e.rawY - touchY).toInt()
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                        if (moved) {
                            lp.x = startX + dx
                            lp.y = startY + dy
                            wm.updateViewLayout(v, lp)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) showPanel(null)
                        return true
                    }
                }
                return false
            }
        })

        try {
            wm.addView(tv, lp)
            bubble = tv
        } catch (e: Exception) {
            stopSelf()
        }
    }

    // ---------- Search window ----------

    private fun buildPanel() {
        val root = object : LinearLayout(themed) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) {
                        val w = web
                        if (w != null && w.canGoBack()) w.goBack() else hidePanel()
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.elevation = dp(8).toFloat()

        val bar = LinearLayout(themed)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(8), dp(4), dp(4), dp(4))
        bar.setBackgroundColor(Color.parseColor("#E8EAED"))

        val et = EditText(themed)
        et.hint = "Type a word"
        et.inputType = InputType.TYPE_CLASS_TEXT
        et.setSingleLine(true)
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                search(et.text.toString())
                true
            } else {
                false
            }
        }
        bar.addView(
            et,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val go = Button(themed)
        go.text = "Search"
        go.setOnClickListener { search(et.text.toString()) }
        bar.addView(
            go,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val close = Button(themed)
        close.text = "X"
        close.setOnClickListener { hidePanel() }
        bar.addView(
            close,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val wv = WebView(themed)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = WebViewClient()
        wv.setBackgroundColor(Color.WHITE)

        root.addView(
            bar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        root.addView(
            wv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val dm = resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            (dm.widthPixels * 0.94f).toInt(),
            (dm.heightPixels * 0.5f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(36)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING

        panel = root
        panelParams = lp
        web = wv
        input = et
    }

    private fun showPanel(word: String?) {
        if (panel == null) buildPanel()
        val p = panel ?: return
        val lp = panelParams ?: return
        if (!panelShown) {
            try {
                wm.addView(p, lp)
                panelShown = true
                bubble?.visibility = View.INVISIBLE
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
            }, 300)
        }
    }

    private fun hidePanel() {
        hideKeyboard()
        val p = panel
        if (panelShown && p != null) {
            try {
                wm.removeView(p)
            } catch (e: Exception) {
                // already gone
            }
        }
        panelShown = false
        bubble?.visibility = View.VISIBLE
    }

    private fun hideKeyboard() {
        val et = input ?: return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(et.windowToken, 0)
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
        hidePanel()
        val b = bubble
        if (b != null) {
            try {
                wm.removeView(b)
            } catch (e: Exception) {
                // already gone
            }
        }
        bubble = null
        web?.destroy()
        web = null
        super.onDestroy()
    }
}

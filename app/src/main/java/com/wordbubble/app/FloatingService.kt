package com.wordbubble.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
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
    private lateinit var pal: Palette
    private val handler = Handler(Looper.getMainLooper())

    private var bubble: LogoView? = null
    private var panel: ResultPanel? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelShown = false
    private var closing = false
    private var snapAnim: ValueAnimator? = null
    private val fadeRunnable = Runnable { fadeBubble() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        pal = Palette(Prefs.isDark(this), Prefs.accentHue(this))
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
        val v = LogoView(this, true, true, Prefs.accentHue(this))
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
        pal = Palette(Prefs.isDark(this), Prefs.accentHue(this))
        val themed = ContextThemeWrapper(
            this,
            if (pal.dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar
        )
        val rp = ResultPanel(themed, pal) { hidePanel() }
        rp.onOutsideTouch = { hidePanel() }
        val dm = resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            min((dm.widthPixels * 0.94f).toInt(), dp(560)),
            (dm.heightPixels * 0.74f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // NOT_TOUCH_MODAL + WATCH_OUTSIDE_TOUCH: taps outside dismiss the
            // panel AND still land on the app underneath, so one tap on the
            // chat input both closes Wordlet and focuses the text field.
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(28)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        panel = rp
        panelParams = lp
    }

    /** Panel size is a share of the current screen, so it must be recomputed
     *  when the device rotates or the panel reopens in the other orientation.
     *  The footprint itself is unchanged (compact card, captions visible). */
    private fun refreshPanelParams() {
        val lp = panelParams ?: return
        val dm = resources.displayMetrics
        lp.width = min((dm.widthPixels * 0.94f).toInt(), dp(560))
        lp.height = (dm.heightPixels * 0.74f).toInt()
        lp.y = dp(28)
        val p = panel
        if (panelShown && p != null) {
            try {
                wm.updateViewLayout(p, lp)
            } catch (e: Exception) {
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshPanelParams()
        // Keep the bubble on screen after rotation (its saved spot may now
        // be past the narrower edge).
        val b = bubble ?: return
        val lp = b.layoutParams as? WindowManager.LayoutParams ?: return
        val dm = resources.displayMetrics
        lp.x = lp.x.coerceIn(0, maxOf(0, dm.widthPixels - lp.width))
        lp.y = lp.y.coerceIn(dp(24), maxOf(dp(24), dm.heightPixels - lp.height - dp(48)))
        try {
            wm.updateViewLayout(b, lp)
        } catch (e: Exception) {
        }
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
            p.release()
        }
        panel = null
        panelShown = false
        closing = false
    }

    private fun showPanel(word: String?) {
        if (panel != null && (pal.dark != Prefs.isDark(this) || pal.hue != Prefs.accentHue(this))) destroyPanel()
        if (closing) {
            val old = panel
            if (old != null) {
                old.animate().cancel()
                old.visibility = View.INVISIBLE
                try {
                    wm.removeView(old)
                } catch (e: Exception) {
                }
            }
            panelShown = false
            closing = false
        }
        if (panel == null) buildPanel()
        refreshPanelParams()
        val p = panel ?: return
        val lp = panelParams ?: return
        if (!panelShown) {
            try {
                p.animate().cancel()
                p.visibility = View.VISIBLE
                p.alpha = 0f
                p.scaleX = 0.14f
                p.scaleY = 0.14f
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
        if (word != null) p.search(word) else {
            p.openLastTab()
            p.focusInput()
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
        p.hideKeyboard()
        closing = true
        aimAtBubble(p)
        p.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        p.animate().alpha(0f).scaleX(0.14f).scaleY(0.14f)
            .setDuration(240)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                // Window removal is asynchronous: keep the view fully invisible and do NOT
                // reset its size/alpha here, or one full-size frame flashes before it is gone.
                p.visibility = View.INVISIBLE
                try {
                    wm.removeView(p)
                } catch (e: Exception) {
                }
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

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        removeBubble()
        destroyPanel()
        super.onDestroy()
    }
}

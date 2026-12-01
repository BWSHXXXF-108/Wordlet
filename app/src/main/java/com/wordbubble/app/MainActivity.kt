package com.wordbubble.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private var dark = false
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var nav: LinearLayout
    private var selectedTab = 0

    private val bg get() = if (dark) Color.rgb(4, 9, 22) else Color.rgb(231, 244, 255)
    private val surface get() = if (dark) Color.rgb(10, 22, 43) else Color.rgb(249, 253, 255)
    private val surfaceAlt get() = if (dark) Color.rgb(15, 35, 67) else Color.rgb(210, 234, 255)
    private val primary get() = if (dark) Color.rgb(75, 164, 255) else Color.rgb(25, 119, 242)
    private val textMain get() = if (dark) Color.rgb(239, 246, 255) else Color.rgb(16, 39, 69)
    private val textMuted get() = if (dark) Color.rgb(151, 177, 212) else Color.rgb(83, 117, 157)
    private val line get() = if (dark) Color.rgb(34, 66, 111) else Color.rgb(193, 222, 250)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = getSharedPreferences("appearance", MODE_PRIVATE).getBoolean("dark", false)
        buildShell()
        renderTab()
    }

    private fun shape(color: Int, radius: Int = 22, stroke: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    private fun gradient(top: Int, bottom: Int, radius: Int = 24): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply {
            cornerRadius = dp(radius).toFloat()
        }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = if (bold) Typeface.create("sans-serif", Typeface.BOLD) else Typeface.create("sans-serif", Typeface.NORMAL)
            includeFontPadding = true
        }

    private fun buildShell() {
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (dark) gradient(Color.rgb(7, 19, 43), Color.rgb(3, 8, 19), 0)
                         else gradient(Color.rgb(220, 239, 255), Color.rgb(241, 249, 255), 0)
            setPadding(dp(20), dp(18), dp(20), dp(8))
        }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = shape(if (dark) Color.rgb(12, 27, 51) else Color.argb(225, 248, 253, 255), 24, line)
            elevation = dp(8).toFloat()
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        root.addView(nav, LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = dp(10) })
        setContentView(root)
        buildNav()
    }

    private fun buildNav() {
        nav.removeAllViews()
        val names = listOf("Home", "History", "Settings")
        val icons = listOf("⌂", "◷", "⚙")
        names.forEachIndexed { index, name ->
            val active = selectedTab == index
            val item = TextView(this).apply {
                text = "${icons[index]}   $name"
                textSize = 12.5f
                typeface = Typeface.create("sans-serif", if (active) Typeface.BOLD else Typeface.NORMAL)
                gravity = Gravity.CENTER
                setTextColor(if (active) Color.WHITE else textMuted)
                background = if (active) gradient(Color.rgb(49, 151, 255), Color.rgb(22, 91, 207), 18) else shape(Color.TRANSPARENT, 18)
                setOnClickListener {
                    if (selectedTab != index) {
                        animate().alpha(.55f).setDuration(70).withEndAction {
                            selectedTab = index
                            buildNav()
                            renderTab()
                        }.start()
                    }
                }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(3); marginStart = dp(3) })
        }
    }

    private fun addSpace(parent: LinearLayout, height: Int) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    private fun card(parent: LinearLayout, child: View, padding: Int = 18, color: Int = surface) {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(color, 24, line)
            setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
            elevation = dp(5).toFloat()
            addView(child, LinearLayout.LayoutParams(-1, -2))
        }
        parent.addView(wrapper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }

    private fun heading(title: String, subtitle: String? = null) {
        content.addView(label(title, 29f, textMain, true))
        if (subtitle != null) {
            val sub = label(subtitle, 14f, textMuted)
            sub.setPadding(0, dp(5), 0, dp(18))
            content.addView(sub)
        } else addSpace(content, 18)
    }

    private fun actionButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = gradient(Color.rgb(54, 158, 255), Color.rgb(25, 99, 218), 17)
        elevation = dp(3).toFloat()
        setPadding(dp(14), dp(15), dp(14), dp(15))
        setOnClickListener {
            animate().scaleX(.98f).scaleY(.98f).setDuration(75).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(130).start()
            }.start()
            onClick()
        }
    }

    private fun renderTab() {
        content.removeAllViews()
        when (selectedTab) {
            0 -> renderHome()
            1 -> renderHistory()
            else -> renderSettings()
        }
        content.alpha = 0f
        content.translationY = dp(7).toFloat()
        content.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun renderHome() {
        heading("Wordlet", "A little clarity, wherever you read.")
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradient(if (dark) Color.rgb(17, 71, 139) else Color.rgb(65, 166, 255), if (dark) Color.rgb(6, 27, 65) else Color.rgb(23, 105, 221), 26)
            setPadding(dp(20), dp(20), dp(20), dp(20))
            elevation = dp(8).toFloat()
        }
        hero.addView(label("YOUR WORD COMPANION", 11f, Color.rgb(207, 232, 255), true))
        addSpace(hero, 10)
        hero.addView(label("Understand a word\nwithout losing your place.", 23f, Color.WHITE, true))
        addSpace(hero, 8)
        hero.addView(label("Keep your place. Look up a word. Get straight back to what you were enjoying.", 13f, Color.rgb(224, 240, 255)))
        val on = FloatingService.running
        val toggle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (on) gradient(Color.rgb(29, 129, 255), Color.rgb(9, 64, 159), 18)
                         else shape(Color.argb(48, 5, 28, 69), 18, Color.argb(125, 207, 233, 255))
            setPadding(dp(14), dp(12), dp(15), dp(12))
            isClickable = true
            isFocusable = true
            val power = PowerGlyph(this@MainActivity, on).apply {
                setColor(Color.WHITE)
                contentDescription = if (on) "Turn floating bubble off" else "Turn floating bubble on"
            }
            addView(power, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(13) })
            val copy = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(label(if (on) "Floating bubble is on" else "Turn on floating bubble", 15f, Color.WHITE, true))
            copy.addView(label(if (on) "Tap to switch it off" else "Tap to activate Wordlet anywhere", 11f, Color.rgb(218, 237, 255)))
            addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener {
                animate().scaleX(.985f).scaleY(.985f).setDuration(85).withEndAction {
                    animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                }.start()
                power.animate().rotationBy(25f).setDuration(180).start()
                onToggle()
            }
        }
        hero.addView(toggle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        content.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val recent = History.load(this).take(3)
        val recentBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rowHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        rowHead.addView(label("Recent words", 18f, textMain, true), LinearLayout.LayoutParams(0, -2, 1f))
        val seeAll = label("See all  →", 13f, primary, true).apply { setOnClickListener { selectedTab = 1; buildNav(); renderTab() } }
        rowHead.addView(seeAll)
        recentBlock.addView(rowHead)
        addSpace(recentBlock, 10)
        if (recent.isEmpty()) {
            recentBlock.addView(label("Your looked-up words will appear here.", 14f, textMuted))
        } else recent.forEach { entry ->
            val r = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = shape(surface, 16, line)
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            r.addView(label(entry.word.replaceFirstChar { it.uppercase() }, 15f, textMain, true), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(label("×${entry.count}", 13f, textMuted))
            recentBlock.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        card(content, recentBlock, 16)
        val note = label("A small helper that stays out of your way until you need it.", 12f, textMuted)
        note.setPadding(dp(3), dp(2), dp(3), dp(8))
        content.addView(note)
    }

    private fun renderHistory() {
        heading("Your history", "Words you've looked up, ready to revisit.")
        val items = History.load(this)
        if (items.isEmpty()) {
            val empty = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(20), dp(38), dp(20), dp(38)) }
            empty.addView(label("Aa", 34f, primary, true).apply { gravity = Gravity.CENTER })
            addSpace(empty, 10)
            empty.addView(label("Nothing here yet", 18f, textMain, true).apply { gravity = Gravity.CENTER })
            empty.addView(label("Look up your first word and it will show up here.", 13f, textMuted).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
            card(content, empty)
            return
        }
        items.forEach { entry ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = shape(surface, 18, line); setPadding(dp(15), dp(13), dp(12), dp(13)) }
            val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            words.addView(label(entry.word.replaceFirstChar { it.uppercase() }, 16f, textMain, true))
            words.addView(label("Looked up ${entry.count} ${if (entry.count == 1) "time" else "times"}", 12f, textMuted))
            words.setOnClickListener { openWord(entry.word) }
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            val open = label("↗", 20f, primary, true).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(5), dp(12), dp(5)); setOnClickListener { openWord(entry.word) } }
            row.addView(open)
            val delete = label("×", 24f, textMuted).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(5), dp(4)); setOnClickListener { History.remove(this@MainActivity, entry.word); renderTab() } }
            row.addView(delete)
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
    }

    private fun renderSettings() {
        heading("Personalization", "Make Wordlet feel like yours.")
        val appearance = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appearance.addView(label("Appearance", 17f, textMain, true))
        appearance.addView(label("Choose the look that's comfortable for you.", 13f, textMuted).apply { setPadding(0, dp(4), 0, dp(14)) })
        val choices = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = shape(surfaceAlt, 16, line); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        listOf("☀  Light", "◐  Dark").forEachIndexed { index, title ->
            val active = dark == (index == 1)
            val choice = TextView(this).apply {
                text = title; gravity = Gravity.CENTER; textSize = 14f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) Color.WHITE else textMuted)
                background = if (active) gradient(Color.rgb(55, 164, 255), Color.rgb(24, 105, 229), 13) else shape(Color.TRANSPARENT, 13)
                setPadding(dp(8), dp(13), dp(8), dp(13))
                setOnClickListener {
                    dark = index == 1
                    getSharedPreferences("appearance", MODE_PRIVATE).edit().putBoolean("dark", dark).apply()
                    buildShell(); renderTab()
                }
            }
            choices.addView(choice, LinearLayout.LayoutParams(0, -2, 1f))
        }
        appearance.addView(choices)
        card(content, appearance)

        val bubbleSettings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bubbleSettings.addView(label("Floating bubble", 17f, textMain, true))
        bubbleSettings.addView(label("Wordlet fades into the background while idle, then brightens when you touch it.", 13f, textMuted).apply { setPadding(0, dp(5), 0, dp(12)) })
        bubbleSettings.addView(label("Idle opacity   ·   Subtle", 13f, textMain, true))
        bubbleSettings.addView(label("Drag the bubble to reposition it. Tap to open the lookup panel.", 12f, textMuted).apply { setPadding(0, dp(6), 0, 0) })
        card(content, bubbleSettings)

        val about = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        about.addView(label("About Wordlet", 17f, textMain, true))
        about.addView(label("A focused word lookup companion.\nVersion 1.3 · Personal build", 13f, textMuted).apply { setPadding(0, dp(7), 0, 0) })
        card(content, about)
    }

    private class PowerGlyph(context: android.content.Context, private val active: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.5f * resources.displayMetrics.density
        }
        private var tint: Int = Color.WHITE
        fun setColor(color: Int) { tint = color; invalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density
            val cx = width / 2f
            val cy = height / 2f
            val radius = 10.5f * d
            paint.color = tint
            paint.alpha = if (active) 255 else 235
            if (active) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 5.5f * d
                paint.alpha = 55
                canvas.drawArc(RectF(cx-radius-2*d, cy-radius-2*d, cx+radius+2*d, cy+radius+2*d), 45f, 270f, false, paint)
                paint.alpha = 255
                paint.strokeWidth = 2.5f * d
            }
            paint.style = Paint.Style.STROKE
            canvas.drawArc(RectF(cx-radius, cy-radius, cx+radius, cy+radius), 45f, 270f, false, paint)
            canvas.drawLine(cx, cy-radius-3*d, cx, cy+1*d, paint)
        }
    }

    private fun hasOverlayPermission(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        Toast.makeText(this, "Allow Display over other apps for Wordlet, then return here.", Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        return false
    }

    private fun startBubble(word: String?) {
        val intent = Intent(this, FloatingService::class.java)
        if (word != null) intent.putExtra(FloatingService.EXTRA_WORD, word)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        window.decorView.postDelayed({ if (selectedTab == 0) renderTab() }, 500)
    }

    private fun onToggle() {
        if (FloatingService.running) {
            stopService(Intent(this, FloatingService::class.java))
            root.postDelayed({ renderTab() }, 350)
            return
        }
        if (!hasOverlayPermission()) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        startBubble(null)
    }

    private fun openWord(word: String) {
        if (hasOverlayPermission()) startBubble(word)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) startBubble(null)
    }
}

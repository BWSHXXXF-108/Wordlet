package com.wordbubble.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var toggle: Button
    private lateinit var list: LinearLayout
    private lateinit var empty: TextView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(20), dp(24), dp(20), dp(12))

        val title = TextView(this)
        title.text = "WordBubble"
        title.textSize = 28f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setTextColor(Color.BLACK)
        root.addView(title)

        status = TextView(this)
        status.textSize = 15f
        status.setTextColor(Color.DKGRAY)
        status.setPadding(0, dp(4), 0, dp(12))
        root.addView(status)

        toggle = Button(this)
        toggle.textSize = 18f
        toggle.setOnClickListener { onToggle() }
        root.addView(
            toggle,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60))
        )

        val tip = TextView(this)
        tip.text = "If the bubble disappears after a while, set this app's battery usage to Unrestricted in your phone settings."
        tip.textSize = 12f
        tip.setTextColor(Color.GRAY)
        tip.setPadding(0, dp(8), 0, dp(16))
        root.addView(tip)

        val header = TextView(this)
        header.text = "History"
        header.textSize = 20f
        header.typeface = Typeface.DEFAULT_BOLD
        header.setTextColor(Color.BLACK)
        header.setPadding(0, dp(4), 0, dp(4))
        root.addView(header)

        empty = TextView(this)
        empty.text = "Words you look up will appear here. Tap a word to see its meaning again."
        empty.textSize = 14f
        empty.setTextColor(Color.GRAY)
        root.addView(empty)

        val scroll = ScrollView(this)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val on = FloatingService.running
        toggle.text = if (on) "Disable bubble" else "Enable bubble"
        status.text = if (on) {
            "Bubble is ON. Open any app and tap the blue bubble."
        } else {
            "Bubble is OFF."
        }
        refreshHistory()
    }

    private fun refreshHistory() {
        list.removeAllViews()
        val items = History.load(this)
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        for (e in items) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, dp(12), 0, dp(12))

            val label = TextView(this)
            val countText = if (e.count > 1) "   x" + e.count else ""
            label.text = e.word + countText
            label.textSize = 18f
            label.setTextColor(Color.BLACK)
            label.setOnClickListener { openWord(e.word) }

            val del = TextView(this)
            del.text = "X"
            del.textSize = 18f
            del.typeface = Typeface.DEFAULT_BOLD
            del.setTextColor(Color.GRAY)
            del.setPadding(dp(20), dp(2), dp(8), dp(2))
            del.setOnClickListener {
                History.remove(this@MainActivity, e.word)
                refreshHistory()
            }

            row.addView(
                label,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(del)
            list.addView(row)

            val line = View(this)
            line.setBackgroundColor(Color.parseColor("#E0E0E0"))
            list.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
    }

    private fun hasOverlayPermission(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        Toast.makeText(
            this,
            "Allow 'Display over other apps' for WordBubble, then come back and tap again.",
            Toast.LENGTH_LONG
        ).show()
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))
        )
        return false
    }

    private fun startBubble(word: String?) {
        val i = Intent(this, FloatingService::class.java)
        if (word != null) i.putExtra(FloatingService.EXTRA_WORD, word)
        startForegroundService(i)
        toggle.postDelayed({ refreshUi() }, 600)
    }

    private fun onToggle() {
        if (FloatingService.running) {
            stopService(Intent(this, FloatingService::class.java))
            toggle.postDelayed({ refreshUi() }, 400)
            return
        }
        if (!hasOverlayPermission()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        startBubble(null)
    }

    private fun openWord(word: String) {
        if (!hasOverlayPermission()) return
        startBubble(word)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Start the bubble whether or not the notification permission was granted.
        if (requestCode == 1) startBubble(null)
    }
}

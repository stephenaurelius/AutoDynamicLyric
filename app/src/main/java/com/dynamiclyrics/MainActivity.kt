package com.dynamiclyrics

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings
import android.support.v4.media.MediaBrowserCompat
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var accessStatus: TextView
    private lateinit var settingsPanel: LinearLayout
    private lateinit var sizeView: TextView
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var statusChip: TextView
    private lateinit var artView: ImageView
    private lateinit var offsetView: TextView
    private lateinit var aurora: AuroraView
    private lateinit var list: RecyclerView
    private lateinit var browser: MediaBrowserCompat
    private val adapter = LyricsAdapter()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glass(radius: Int = 14, fill: Int = 0x26FFFFFF) = RippleDrawable(
        ColorStateList.valueOf(0x55FFFFFF),
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            setStroke(dp(1), 0x33FFFFFF)
        },
        null,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.loadOffset(this)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        aurora = AuroraView(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(44), dp(20), dp(14))
        }

        fun label(size: Float, bold: Boolean = false, alpha: Float = 1f) = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(Color.WHITE)
            this.alpha = alpha
            if (bold) setTypeface(null, Typeface.BOLD)
        }

        fun button(t: String, size: Float = 14f, onClick: () -> Unit) = Button(this).apply {
            text = t
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(Color.WHITE)
            background = glass()
            stateListAnimator = null
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener { onClick() }
        }

        fun gap(w: Int, h: Int = 1) = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)) }

        // Header: title + settings gear (top right)
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label(12f, true, 0.7f).apply {
            text = "AUTO DYNAMIC LYRIC"
            letterSpacing = 0.15f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val gear = TextView(this).apply {
            text = "⚙"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = glass(20)
            setOnClickListener { settingsPanel.visibility = if (settingsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        }
        header.addView(gear, LinearLayout.LayoutParams(dp(40), dp(40)))
        column.addView(header)

        // Now playing card
        val card = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(20, 0x1AFFFFFF)
            setPadding(dp(12), dp(12), dp(14), dp(12))
        }
        artView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = glass(12)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
            }
            clipToOutline = true
        }
        card.addView(artView, LinearLayout.LayoutParams(dp(64), dp(64)))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleView = label(18f, true).apply { text = "Nothing playing"; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        artistView = label(14f, alpha = 0.75f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        statusChip = label(11f, alpha = 0.6f)
        info.addView(titleView); info.addView(artistView); info.addView(statusChip)
        card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(14) })
        column.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // Lyrics
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            itemAnimator = null
        }
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

        // Sync controls
        val row1 = LinearLayout(this).apply { gravity = Gravity.CENTER }
        row1.addView(button("−", 18f) { AppState.setOffset(this, AppState.offsetMs.value - AppState.OFFSET_STEP_MS) })
        offsetView = label(14f, alpha = 0.85f).apply { gravity = Gravity.CENTER; minWidth = dp(130) }
        row1.addView(offsetView)
        row1.addView(button("+", 18f) { AppState.setOffset(this, AppState.offsetMs.value + AppState.OFFSET_STEP_MS) })
        row1.addView(gap(10))
        row1.addView(button("Reset") { AppState.setOffset(this, 0) })
        row1.addView(gap(8))
        row1.addView(button("Sync") { AppState.requestResync() })
        column.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val row2 = LinearLayout(this).apply { gravity = Gravity.CENTER }
        row2.addView(button("A−", 15f) { AppState.setTextScale(this, AppState.textScale.value - 0.1f) })
        sizeView = label(14f, alpha = 0.85f).apply { gravity = Gravity.CENTER; minWidth = dp(130) }
        row2.addView(sizeView)
        row2.addView(button("A+", 15f) { AppState.setTextScale(this, AppState.textScale.value + 0.1f) })
        column.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(10) })

        // Settings panel (shown from the gear)
        settingsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(18, 0xE61B1530.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
        }
        accessStatus = label(13f).apply {
            setPadding(0, dp(6), 0, dp(10))
        }
        settingsPanel.addView(label(12f, true, 0.6f).apply { text = "SETTINGS" })
        settingsPanel.addView(accessStatus)
        settingsPanel.addView(button("Open notification access", 13f) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        settingsPanel.addView(Switch(this).apply {
            text = "Car display"
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, 0)
            isChecked = AppState.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, on -> AppState.setEnabled(this@MainActivity, on) }
        })

        setContentView(FrameLayout(this).apply {
            addView(aurora, FrameLayout.LayoutParams(-1, -1))
            addView(column, FrameLayout.LayoutParams(-1, -1))
            addView(settingsPanel, FrameLayout.LayoutParams(dp(270), -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(92); rightMargin = dp(20)
            })
        })

        // Connecting keeps the media service alive while the app is open.
        browser = MediaBrowserCompat(
            this, ComponentName(this, LyricsMediaService::class.java),
            object : MediaBrowserCompat.ConnectionCallback() {}, null
        )

        scope.launch { AppState.colors.collect { aurora.setColors(it) } }
        scope.launch { AppState.art.collect { artView.setImageBitmap(it) } }
        scope.launch { AppState.lines.collect { adapter.setLines(it) } }
        scope.launch { AppState.index.collect { setCurrent(it) } }
        scope.launch { AppState.trackTitle.collect { titleView.text = it.ifBlank { "Nothing playing" } } }
        scope.launch { AppState.trackArtist.collect { artistView.text = it } }
        scope.launch { AppState.status.collect { statusChip.text = it.ifBlank { "Synced · LRCLIB" } } }
        scope.launch { AppState.offsetMs.collect { offsetView.text = "Phone sync: %+.1fs".format(it / 1000f) } }
        scope.launch {
            AppState.textScale.collect {
                sizeView.text = "Text size: ${Math.round(it * 100)}%"
                adapter.setScale(it)
            }
        }
    }

    private fun setCurrent(i: Int) {
        adapter.setCurrent(i)
        if (i < 0) return
        val scroller = object : LinearSmoothScroller(this) {
            override fun calculateDtToFit(viewStart: Int, viewEnd: Int, boxStart: Int, boxEnd: Int, snapPreference: Int) =
                (boxStart + boxEnd) / 2 - (viewStart + viewEnd) / 2

            override fun calculateSpeedPerPixel(metrics: DisplayMetrics) = 90f / metrics.densityDpi
        }
        scroller.targetPosition = i
        list.layoutManager?.startSmoothScroll(scroller)
    }

    override fun onStart() {
        super.onStart()
        browser.connect()
    }

    override fun onResume() {
        super.onResume()
        accessStatus.text = if (AppState.hasNotificationAccess(this)) "Notification access ✔"
        else "Notification access needed"
    }

    override fun onStop() {
        browser.disconnect()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private inner class LyricsAdapter : RecyclerView.Adapter<LyricsAdapter.VH>() {
        private var lines: List<String> = emptyList()
        private var current = -1
        private var scale = 1f

        fun setScale(s: Float) { scale = s; notifyDataSetChanged() }
        inner class VH(val row: LinearLayout, val arrow: TextView, val text: TextView) : RecyclerView.ViewHolder(row)

        fun setLines(l: List<String>) { lines = l; current = -1; notifyDataSetChanged() }

        fun setCurrent(i: Int) {
            current = i
            notifyItemRangeChanged(0, lines.size)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val arrow = TextView(parent.context).apply {
                text = "▶"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val text = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }
            val row = LinearLayout(parent.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
                addView(arrow, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(View(parent.context), LinearLayout.LayoutParams(dp(24), 1))
                layoutParams = RecyclerView.LayoutParams(-1, -2)
            }
            return VH(row, arrow, text)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val dist = if (current < 0) 3 else abs(position - current)
            val isCurrent = position == current
            h.text.text = lines[position]
            h.text.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCurrent) 24f * scale else 18f * scale)
            h.text.setTypeface(null, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
            h.row.alpha = if (isCurrent) 1f else (0.65f - 0.12f * (dist - 1)).coerceAtLeast(0.2f)
            h.arrow.visibility = if (isCurrent) View.VISIBLE else View.INVISIBLE
        }

        override fun getItemCount() = lines.size
    }
}

package com.shomer.settings.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class SheetItem(val label: String, val enabled: Boolean = true, val action: () -> Unit)

/**
 * The options sheet (the left soft key's menu, and every "which one?" question), drawn the
 * modern-1 way: a card rising from the bottom, the question on top, numbered rows with the
 * blue focus ring on the chosen one. Up/Down move, OK or the row's number picks, Back or the right
 * soft key closes it with nothing done. While it shows it takes every key.
 */
class Sheet(context: Context) : FrameLayout(context) {
    private var items: List<SheetItem> = emptyList()
    private var chosen = 0
    private val question = TextView(context)
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var scrollLimit = Int.MAX_VALUE
    private var rendered: Any? = null
    private val scroll = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val limit = if (mode == MeasureSpec.UNSPECIFIED) scrollLimit else minOf(size, scrollLimit)
            super.onMeasure(widthMeasureSpec, if (limit == Int.MAX_VALUE) heightMeasureSpec else MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }
    }.apply { isVerticalScrollBarEnabled = false; addView(list) }
    private val panel = LinearLayout(context)
    private data class KeyPress(val code: Int, val deviceId: Int, val downTime: Long)
    private var activePress: KeyPress? = null
    private var swallowUp: KeyPress? = null

    fun clearPendingKeys() {
        activePress = null
        swallowUp = null
    }

    var isShowing = false
        private set

    init {
        visibility = View.GONE
        val pad = Look.px(context, 8)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(pad, pad, pad, pad)
        question.setPadding(Look.px(context, 4), 0, Look.px(context, 4), Look.px(context, 6))
        panel.addView(question)
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        lp.setMargins(Look.px(context, 6), Look.px(context, 30), Look.px(context, 6), Look.px(context, 6))
        addView(panel, lp)
        isClickable = true
        recolor()
    }

    /** Draws itself again in the look in use now; what is asked and the chosen row stay. */
    fun recolor() {
        setBackgroundColor(Look.SCRIM)
        panel.background = Look.round(Look.CARD, 10f, context)
        Look.text(question, 12f, Look.DIM, 500)
        if (isShowing) render()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            resources.displayMetrics.heightPixels
        } else MeasureSpec.getSize(heightMeasureSpec)
        scrollLimit = (available - Look.px(context, 80)).coerceAtLeast(0)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun show(items: List<SheetItem>, title: String? = null) {
        activePress = null
        this.items = items
        chosen = items.indexOfFirst { it.enabled }.coerceAtLeast(0)
        question.text = title.orEmpty()
        question.visibility = if (title.isNullOrEmpty()) View.GONE else View.VISIBLE
        render()
        visibility = View.VISIBLE
        isShowing = true
    }

    fun hide() {
        activePress = null
        rendered = null
        visibility = View.GONE
        isShowing = false
    }

    private fun render() {
        val draw = Any()
        rendered = draw
        list.removeAllViews()
        items.forEachIndexed { i, item ->
            val row = TextView(context).apply {
                text = "${label(i)}  ${item.label}"
                Look.text(this, 13.5f, if (!item.enabled) Look.HINT else if (i == chosen) Look.FOCUS_TX else Look.TX, if (i == chosen) 500 else 400)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = if (i == chosen && item.enabled) Look.card(context, true, 7f) else Look.round(Look.CARD2, 7f, context)
                setPadding(Look.px(context, 8), Look.px(context, 7), Look.px(context, 8), Look.px(context, 7))
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = Look.px(context, 2)
            list.addView(row, lp)
        }
        list.post {
            if (!isShowing || rendered !== draw) return@post
            val v = list.getChildAt(chosen) ?: return@post
            scroll.scrollTo(0, (v.top - scroll.height / 2 + v.height / 2).coerceAtLeast(0))
        }
    }

    private fun label(i: Int) = when {
        i < 9 -> "${i + 1}"
        i == 9 -> "0"
        else -> "·"
    }

    /** Hands every key to the sheet while it shows; also swallows the key-up of the key that
     *  closed it, so it doesn't reach the page behind. True when the sheet took the event. */
    fun intercept(event: KeyEvent): Boolean {
        val press = KeyPress(event.keyCode, event.deviceId, event.downTime)
        if (event.action == KeyEvent.ACTION_UP) {
            if (activePress == press) activePress = null
            if (swallowUp == press) {
                swallowUp = null
                return true
            }
            return isShowing
        }
        if (!isShowing) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            activePress = null
            if (event.isCanceled) return true
            activePress = press
            swallowUp = press
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, Keys.SOFT_RIGHT -> hide()
                KeyEvent.KEYCODE_DPAD_UP -> move(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> pick(items.getOrNull(chosen))
                in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> pick(items.getOrNull(event.keyCode - KeyEvent.KEYCODE_1))
                KeyEvent.KEYCODE_0 -> pick(items.getOrNull(9))
            }
        } else if (event.action == KeyEvent.ACTION_DOWN && !event.isCanceled && activePress == press) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> move(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
            }
        }
        return true
    }

    private fun move(direction: Int) {
        if (items.none { it.enabled }) return
        do chosen = (chosen + direction + items.size) % items.size while (!items[chosen].enabled)
        render()
    }

    private fun pick(item: SheetItem?) {
        if (item == null || !item.enabled) return
        hide()
        item.action()
    }
}

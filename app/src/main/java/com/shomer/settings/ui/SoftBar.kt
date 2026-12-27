package com.shomer.settings.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The soft-key bar along the bottom, as in the Shomer launcher: the left soft key's label, the OK
 * key's label in a blue pill in the middle, the right soft key's label. It names what the three keys
 * under the screen do right now; it never shows a line of hints.
 */
class SoftBar(context: Context) : FrameLayout(context) {
    private val left = TextView(context)
    private val centre = TextView(context)
    private val right = TextView(context)

    init {
        val side = Look.px(context, 8)
        setPadding(side, Look.px(context, 1), side, 0)

        recolor()
        listOf(left, centre, right).forEach { it.maxLines = 1 }

        addView(left, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL))
        addView(centre, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(right, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))
    }

    /** Draws itself in the look in use now. */
    fun recolor() {
        val line = GradientDrawable().apply { setColor(Look.LINE) }
        val fill = GradientDrawable().apply { setColor(Look.SOFT_BAR) }
        background = LayerDrawable(arrayOf(line, fill)).apply { setLayerInset(1, 0, Look.px(context, 1), 0, 0) }
        Look.text(left, 12.5f, Look.TX, 500)
        Look.text(right, 12.5f, Look.TX, 500)
        Look.text(centre, 12f, Look.ON_ACC, 600)
        centre.background = Look.round(Look.ACC, 10f, context)
        centre.setPadding(Look.px(context, 12), Look.px(context, 3), Look.px(context, 12), Look.px(context, 3))
    }

    /** [keys]: left, OK, right; an empty label hides that key's place. */
    fun set(leftLabel: String, okLabel: String, rightLabel: String) {
        left.text = leftLabel
        centre.text = okLabel
        right.text = rightLabel
        centre.visibility = if (okLabel.isEmpty()) INVISIBLE else VISIBLE
    }

    val height30: Int get() = Look.px(context, 30)

    fun layoutParams(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height30)
}

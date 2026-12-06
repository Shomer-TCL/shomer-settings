package com.shomer.settings.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.widget.TextView

/**
 * The Shomer "modern-1" look, the same as the Shomer launcher's Look.java: a deep blue-black page,
 * dark cards, one blue accent and a blue focus ring. Sizes are given in the 240-wide mock's pixels
 * and scaled to the screen with [px], so the TCL Flip 2's 240x320 screen gets them one to one.
 */
object Look {
    const val BG = 0xFF0B0E13.toInt()
    const val CARD = 0xFF161B22.toInt()
    const val CARD2 = 0xFF1C222B.toInt()
    const val LINE = 0xFF232A35.toInt()
    const val TX = 0xFFF2F4F7.toInt()
    const val DIM = 0xFF9AA4B2.toInt()
    const val ACC = 0xFF3D8BFF.toInt()
    const val FOCUS_FILL = 0xFF1E2A3C.toInt()
    const val SOFT_BAR = 0xFF10141A.toInt()
    const val LABEL = 0xFFC9D1DC.toInt()
    const val HINT = 0xFF6B7688.toInt()
    const val BADGE = 0xFFE5484D.toInt()
    const val ON = 0xFF3FB950.toInt()
    const val SCRIM = 0xB3000000.toInt()

    /** A size in the 240-wide mock, in this screen's pixels. */
    fun px(context: Context, mock: Float): Int {
        val w = context.resources.displayMetrics.widthPixels.coerceAtLeast(1)
        return Math.round(mock * w / 240f).coerceAtLeast(if (mock > 0f) 1 else 0)
    }

    fun px(context: Context, mock: Int): Int = px(context, mock.toFloat())

    /** Text sized in mock pixels (not sp), so it fits the screen the way the mock does. */
    fun text(view: TextView, mockSize: Float, color: Int, weight: Int = 400) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(view.context, mockSize).toFloat())
        view.setTextColor(color)
        view.typeface = if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium".takeIf { weight >= 500 } ?: "sans-serif", Typeface.NORMAL)
        view.includeFontPadding = false
    }

    fun round(color: Int, radiusMock: Float, context: Context, strokeColor: Int = 0, strokeMock: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = px(context, radiusMock).toFloat()
            if (strokeMock > 0f) setStroke(px(context, strokeMock), strokeColor)
        }

    /** A card's background: plain [CARD], or, while it is the chosen row, [FOCUS_FILL] with a
     *  2px [ACC] ring. */
    fun card(context: Context, focused: Boolean, radiusMock: Float = 8f): Drawable =
        if (focused) round(FOCUS_FILL, radiusMock, context, ACC, 2f) else round(CARD, radiusMock, context)

    /** The same as a state list, for views that take focus themselves. */
    fun focusable(context: Context, radiusMock: Float = 8f): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), card(context, true, radiusMock))
        addState(intArrayOf(android.R.attr.state_selected), card(context, true, radiusMock))
        addState(intArrayOf(), card(context, false, radiusMock))
    }
}

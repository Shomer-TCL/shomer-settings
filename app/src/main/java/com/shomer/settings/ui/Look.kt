package com.shomer.settings.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.widget.TextView

/**
 * The Shomer "modern-1" look, the same as the Shomer launcher's Look.java: a page, cards on it, one
 * blue accent and a blue focus ring. There are two, following the phone's own light or dark
 * setting ([use]): a light bluish white one and a deep blue-black one. Sizes are given in the 240-wide mock's pixels
 * and scaled to the screen with [px], so the TCL Flip 2's 240x320 screen gets them one to one.
 */
object Look {
    /** Whether the colors below are the dark ones now. */
    var dark = false
        private set

    val BG get() = pick(0xFFE2ECF7, 0xFF0B0E13)
    val CARD get() = pick(0xFFF1F7FD, 0xFF161B22)
    val CARD2 get() = pick(0xFFD5E3F2, 0xFF1C222B)
    val LINE get() = pick(0xFFBFD1E6, 0xFF232A35)
    val TX get() = pick(0xFF14202E, 0xFFF2F4F7)
    val DIM get() = pick(0xFF4C5B70, 0xFF9AA4B2)
    val ACC get() = pick(0xFF1B57B0, 0xFF3D8BFF)
    val FOCUS_FILL get() = pick(0xFFA9CBF1, 0xFF1E2A3C)
    val SOFT_BAR get() = pick(0xFFCFDFF0, 0xFF10141A)
    val HINT get() = pick(0xFF56657A, 0xFF6B7688)
    val ON get() = pick(0xFF17652C, 0xFF3FB950)
    val SCRIM get() = pick(0x99000000, 0xB3000000)

    /** Text on [FOCUS_FILL]: the main line, and the smaller line or label beside it. */
    val FOCUS_TX get() = pick(0xFF0A2540, 0xFFFFFFFF)
    val FOCUS_LABEL get() = pick(0xFF0A2540, 0xFFC9D1DC)

    /** Text on [ACC]. */
    const val ON_ACC = 0xFFFFFFFF.toInt()

    private fun pick(light: Long, night: Long): Int = (if (dark) night else light).toInt()

    /** Takes the look the phone is set to. */
    fun use(configuration: Configuration) {
        dark = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }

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

package com.shomer.settings

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.shomer.settings.ui.Look
import kotlin.math.ceil

/** Row heights for RowListView (which takes dp), worked out from the 240-wide mock's pixels. */
fun rowHeightDp(context: Context, header: Boolean, hasMeta: Boolean): Int {
    val mock = when {
        header -> 22f
        hasMeta -> 40f
        else -> 32f
    }
    return ceil(Look.px(context, mock) / context.resources.displayMetrics.density).toInt()
}

/**
 * A row the modern-1 way: a card holding a title over a dim line of details, the chosen row
 * lit with the blue focus ring. A marked row (the choice in use) carries a blue tick at its end; a
 * row whose details are just "on" or "off" shows them as a small switch label in green or gray. A
 * header is a small label over the cards it names.
 */
class TwoLineRowView(context: Context) : FrameLayout(context) {
    private val card = LinearLayout(context)
    private val texts = LinearLayout(context)
    private val title = TextView(context)
    private val meta = TextView(context)
    private val end = TextView(context)
    private var bound: List<Any?>? = null

    init {
        setPadding(Look.px(context, 6), Look.px(context, 1), Look.px(context, 6), Look.px(context, 1))
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(Look.px(context, 9), 0, Look.px(context, 9), 0)
        texts.orientation = LinearLayout.VERTICAL
        texts.gravity = Gravity.CENTER_VERTICAL
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        meta.maxLines = 1
        meta.ellipsize = TextUtils.TruncateAt.END
        end.maxLines = 1
        texts.addView(title)
        texts.addView(meta)
        card.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        card.addView(end, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = Look.px(context, 6) })
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun bind(row: Row, selected: Boolean) {
        val key = listOf(row.title, row.meta, selected, row.marked, row.header, Look.dark)
        if (key == bound) return
        bound = key
        if (row.header) {
            card.background = null
            card.gravity = Gravity.BOTTOM
            card.setPadding(Look.px(context, 4), 0, Look.px(context, 4), Look.px(context, 3))
            title.text = row.title.uppercase()
            Look.text(title, 10f, Look.HINT, 600)
            title.letterSpacing = 0.06f
            meta.visibility = GONE
            end.visibility = GONE
            return
        }
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(Look.px(context, 9), 0, Look.px(context, 9), 0)
        card.background = Look.card(context, selected, 8f)
        title.letterSpacing = 0f
        title.text = row.title
        Look.text(title, 13.5f, if (selected) Look.FOCUS_TX else Look.TX, if (selected) 500 else 400)
        val toggle = row.meta == "on" || row.meta == "off"
        when {
            toggle -> {
                end.text = if (row.meta == "on") "ON" else "OFF"
                Look.text(end, 9.5f, toggleColor(row.meta == "on", selected), 600)
                end.visibility = VISIBLE
                meta.visibility = GONE
            }
            row.marked -> {
                end.text = "✓"
                Look.text(end, 13f, if (selected && !Look.dark) Look.FOCUS_TX else Look.ACC, 600)
                end.visibility = VISIBLE
                meta.text = row.meta
                meta.visibility = if (row.meta.isEmpty()) GONE else VISIBLE
            }
            else -> {
                end.visibility = GONE
                meta.text = row.meta
                meta.visibility = if (row.meta.isEmpty()) GONE else VISIBLE
            }
        }
        Look.text(meta, 10.5f, if (selected) Look.FOCUS_LABEL else Look.DIM)
    }

    /** ON is green and OFF gray; the light focus fill is too close to that green, so there both take the focus text color. */
    private fun toggleColor(on: Boolean, selected: Boolean) = when {
        on && !(selected && !Look.dark) -> Look.ON
        selected -> Look.FOCUS_LABEL
        else -> Look.HINT
    }
}

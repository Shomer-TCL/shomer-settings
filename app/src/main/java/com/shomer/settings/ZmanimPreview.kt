package com.shomer.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.shomer.settings.ui.Look

/** A local, illustrative card using the six Home 0.1.16 layouts and its actual palette.
 *  IDs are the existing provider IDs; these are not additional Home styles.
 *  Nothing is loaded from Calendar and browsing never applies a preference. */
internal object ZmanimPreview {
    fun draw(context: Context, style: Int, dark: Boolean): Bitmap {
        require(style in HomeSettingsLink.zmanimStyles.indices)
        val bitmap = Bitmap.createBitmap(Look.px(context, 240), Look.px(context, 76), Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.scale(bitmap.width / 240f, bitmap.height / 76f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun color(light: Long, night: Long) = (if (dark) night else light).toInt()
        val tx = color(0xff14202e, 0xfff2f4f7)
        val dim = if (style >= 3) color(0xff536678, 0xffabb8c8) else color(0xff4c5b70, 0xff9aa4b2)
        val line = if (style >= 3) color(0xffb7cde6, 0xff35445a) else color(0xffbfd1e6, 0xff232a35)
        val card = color(0xfff1f7fd, 0xff161b22)
        val accent = if (style == 2) color(0xff17479a, 0xffbfd4ff)
            else color(0xff1b57b0, 0xff74aaff)
        val height = when (style) { 0 -> 60f; 1 -> 60f; 2 -> 54f; 3 -> 62f; 4 -> 66f; else -> 58f }
        val top = (76f - height) / 2
        val bottom = top + height
        val radius = if (style == 2 || style == 5) 7f else 10f
        val rect = RectF(8f, top, 232f, bottom)
        p.color = card
        p.style = Paint.Style.FILL
        c.drawRoundRect(rect, radius, radius, p)
        if (style != 2 && style != 5) {
            p.color = line; p.strokeWidth = 1f; p.style = Paint.Style.STROKE
            c.drawRoundRect(RectF(8.5f, top + .5f, 231.5f, bottom - .5f), radius, radius, p)
            p.style = Paint.Style.FILL
        }
        fun text(s: String, x: Float, y: Float, size: Float, tint: Int, bold: Boolean = false,
                 align: Paint.Align = Paint.Align.LEFT) {
            p.color = tint; p.textSize = size; p.textAlign = align
            p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.drawText(s, x, y, p)
        }
        fun rule(x: Float, y: Float, xx: Float, yy: Float) {
            p.color = line; p.strokeWidth = 1f; c.drawLine(x, y, xx, yy, p)
        }
        fun time(x: Float, y: Float, size: Float) {
            text("3:24", x, y, size, tx, true)
            val end = x + p.measureText("3:24") + 3f
            text("PM", end, y, if (style == 4) 9f else 10f, tx, true)
        }
        fun sunset(x: Float, y: Float) {
            p.color = if (style == 3) accent else color(0xff744b00, 0xffffb547)
            p.strokeWidth = 1.3f; p.strokeCap = Paint.Cap.ROUND; p.style = Paint.Style.STROKE
            c.drawArc(RectF(x-4, y-4, x+4, y+4), 180f, 180f, false, p)
            c.drawLine(x-7, y, x+7, y, p)
            c.drawLine(x-5, y+3, x+5, y+3, p)
            c.drawLine(x, y-7, x, y-6, p)
            c.drawLine(x-6, y-5, x-5, y-4, p); c.drawLine(x+6, y-5, x+5, y-4, p)
            p.style = Paint.Style.FILL; p.strokeCap = Paint.Cap.BUTT
        }
        if (style == 1 || style == 4) {
            val y = top + if (style == 4) 22f else 20f
            time(18f, y, if (style == 4) 18f else 16f)
            text("in 1h 45m", 18f, y+13, 11f, dim)
            val split = if (style == 4) 127f else 120f
            rule(split, top+7, split, bottom-17)
            text("Mincha Ketana:", split+7, top+20, 12f, tx, true)
            text("MGA 72", split+7, top+33, 12f, tx, style == 1)
        } else {
            val center = style == 2 || style == 5
            val y = top + 15f
            if (!center) sunset(24f, y-4)
            text("Mincha Ketana: MGA 72", if (center) 120f else 36f, y,
                if (style == 5) 12.5f else 13f, tx, true, if (center) Paint.Align.CENTER else Paint.Align.LEFT)
            if (center) rule(18f, y+4, 222f, y+4)
            time(18f, top+height-18f, if (style == 3) 16f else if (style == 0) 15f else 14f)
            text("in 1h 45m", 222f, top+height-18f, 11f, if (center) accent else dim, align=Paint.Align.RIGHT)
        }
        text("Brooklyn, NY", 120f, bottom-5f, 11f, dim, align=Paint.Align.CENTER)
        // Keep the surrounding preview transparent in the system theme; the card colors
        // come from the separate Home theme, including the black variant (same card palette).
        return bitmap
    }
}

package com.shomer.settings

import android.content.Context
import android.provider.Settings

/**
 * Every time of day Settings shows or takes. It follows the phone's own switch (Date and time,
 * 24-hour clock); while nobody has chosen, it is the 12-hour clock with AM and PM.
 */
object Clock {
    fun is24(context: Context): Boolean =
        Settings.System.getString(context.contentResolver, Settings.System.TIME_12_24) == "24"

    /** [minutes] after midnight as "9:30 PM", or "21:30" on the 24-hour clock. */
    fun text(context: Context, minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (is24(context)) "%02d:%02d".format(h, m) else "%d:%02d %s".format(twelve(h), m, half(h))
    }

    /** The hour alone: "9 PM", or "21". */
    fun hour(context: Context, h: Int): String = if (is24(context)) "%02d".format(h) else "${twelve(h)} ${half(h)}"

    /** The SimpleDateFormat pattern of a time of day. */
    fun pattern(context: Context): String = if (is24(context)) "HH:mm" else "h:mm a"

    private fun twelve(h: Int) = if (h % 12 == 0) 12 else h % 12
    private fun half(h: Int) = if (h < 12) "AM" else "PM"

    /**
     * What typed digits can mean, in minutes after midnight: "930" is 9:30 and "9" is 9:00. On the
     * 12-hour clock that is a morning and an evening time, in that order, unless the hour can only
     * be one of them (0, or 13 to 23). Empty when it is no time at all.
     */
    fun parse(typed: String, is24: Boolean): List<Int> {
        val digits = typed.filter { it in '0'..'9' }
        if (digits.isEmpty() || digits.length > 4) return emptyList()
        val n = digits.toInt()
        val h = if (digits.length <= 2) n else n / 100
        val m = if (digits.length <= 2) 0 else n % 100
        if (h > 23 || m > 59) return emptyList()
        if (is24 || h == 0 || h > 12) return listOf(h * 60 + m)
        return listOf(h % 12 * 60 + m, (h % 12 + 12) * 60 + m)
    }

    /** Asks for a time on the number keys, then AM or PM, and hands over minutes after midnight. */
    fun ask(host: ScreenHost, title: String, onTime: (Int) -> Unit) {
        val context = host.context
        host.ask(FieldRequest("$title: type 930 for 9:30", FieldKind.NUMBER) { typed ->
            val times = parse(typed, is24(context))
            when (times.size) {
                0 -> host.say("That isn't a time. Type 930 for 9:30.")
                1 -> onTime(times[0])
                else -> host.choose("$title: AM or PM?", times.map { t -> text(context, t) to { onTime(t) } })
            }
        })
    }
}

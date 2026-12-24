package com.shomer.settings

import android.content.Context
import android.provider.Settings
import android.view.Surface
import java.time.LocalTime

// ── Night Light ─────────────────────────────────────────────────────────────────────────────

/**
 * Night Light: the screen tinted amber, the blue taken out (the system's night display, kept by
 * ColorDisplayService). Its state is in secure settings, which anyone may read. Changes go through
 * ColorDisplayManager (@SystemApi, by reflection), which needs CONTROL_DISPLAY_COLOR_TRANSFORMS;
 * without it (an APK installed over adb on top of the image's, whose copy didn't ask for it) they
 * go straight into the settings, which ColorDisplayService watches too (WRITE_SECURE_SETTINGS).
 */
object NightLight {
    const val ACTIVATED = "night_display_activated"
    const val TEMPERATURE = "night_display_color_temperature"
    const val AUTO_MODE = "night_display_auto_mode"
    const val START = "night_display_custom_start_time"
    const val END = "night_display_custom_end_time"

    /** ColorDisplayManager.AUTO_MODE_*: never on its own, between custom times, sunset to sunrise. */
    const val MODE_OFF = 0
    const val MODE_CUSTOM = 1
    const val MODE_TWILIGHT = 2
    /** In the order Left/Right step through them. */
    val MODES = listOf(MODE_OFF, MODE_TWILIGHT, MODE_CUSTOM)

    // AOSP's own defaults (config_nightDisplayColorTemperature*, config_defaultNightDisplayCustom*),
    // for when the framework doesn't say.
    const val MIN_KELVIN = 2596
    const val MAX_KELVIN = 4082
    const val DEFAULT_KELVIN = 2850
    const val DEFAULT_START_MS = 22 * HOUR_MS
    const val DEFAULT_END_MS = 6 * HOUR_MS
    /** How far one Left/Right moves a time. */
    const val TIME_STEP_MS = 30 * 60_000

    /** Intensity is shown in this many steps. */
    const val STEPS = 10

    private const val CDM = "android.hardware.display.ColorDisplayManager"

    private fun manager(context: Context): Any? = runCatching { context.getSystemService("color_display") }.getOrNull()

    fun on(context: Context): Boolean = context.secureInt(ACTIVATED, 0) == 1

    fun set(context: Context, on: Boolean): Boolean {
        val m = manager(context)
        if (m != null && Hidden.call(m, "setNightDisplayActivated", Hidden.BOOLEAN to on) as? Boolean == true) return true
        return Settings.Secure.putInt(context.contentResolver, ACTIVATED, if (on) 1 else 0)
    }

    /** The warmest and the coolest the screen can be made, in kelvin. */
    fun range(context: Context): IntRange {
        val min = Hidden.callStatic(CDM, "getMinimumColorTemperature", Context::class.java to context) as? Int ?: MIN_KELVIN
        val max = Hidden.callStatic(CDM, "getMaximumColorTemperature", Context::class.java to context) as? Int ?: MAX_KELVIN
        return if (min < max) min..max else MIN_KELVIN..MAX_KELVIN
    }

    fun temperature(context: Context): Int {
        val set = context.secureInt(TEMPERATURE, -1)
        if (set > 0) return set
        val m = manager(context)
        return m?.let { Hidden.call(it, "getNightDisplayColorTemperature") as? Int } ?: DEFAULT_KELVIN
    }

    fun setTemperature(context: Context, kelvin: Int): Boolean {
        val m = manager(context)
        if (m != null && Hidden.call(m, "setNightDisplayColorTemperature", Hidden.INT to kelvin) as? Boolean == true) return true
        return Settings.Secure.putInt(context.contentResolver, TEMPERATURE, kelvin)
    }

    /** How strong the tint is, 0..[STEPS]: the warmer, the stronger. */
    fun intensity(kelvin: Int, range: IntRange): Int {
        val span = (range.last - range.first).coerceAtLeast(1)
        return ((range.last - kelvin.coerceIn(range)) * STEPS + span / 2) / span
    }

    fun kelvinFor(intensity: Int, range: IntRange): Int =
        range.last - (range.last - range.first) * intensity.coerceIn(0, STEPS) / STEPS

    fun mode(context: Context): Int = context.secureInt(AUTO_MODE, MODE_OFF).takeIf { it in MODES } ?: MODE_OFF

    fun setMode(context: Context, mode: Int): Boolean {
        val m = manager(context)
        if (m != null && Hidden.call(m, "setNightDisplayAutoMode", Hidden.INT to mode) as? Boolean == true) return true
        return Settings.Secure.putInt(context.contentResolver, AUTO_MODE, mode)
    }

    fun modeText(mode: Int): String = when (mode) {
        MODE_TWILIGHT -> "sunset to sunrise"
        MODE_CUSTOM -> "at set times"
        else -> "none"
    }

    /** The start or the end of the custom times, as milliseconds since midnight. */
    fun time(context: Context, start: Boolean): Int =
        context.secureInt(if (start) START else END, -1).takeIf { it in 0 until DAY_MS } ?: if (start) DEFAULT_START_MS else DEFAULT_END_MS

    fun setTime(context: Context, start: Boolean, ms: Int): Boolean {
        if (ms !in 0 until DAY_MS) return false
        val m = manager(context)
        val time = LocalTime.ofSecondOfDay((ms / 1000).toLong())
        val method = if (start) "setNightDisplayCustomStartTime" else "setNightDisplayCustomEndTime"
        if (m != null && Hidden.call(m, method, LocalTime::class.java to time) as? Boolean == true) return true
        return Settings.Secure.putInt(context.contentResolver, if (start) START else END, ms)
    }

    /** [ms] moved by [direction] steps of [TIME_STEP_MS], around the clock, on the step. */
    fun stepTime(ms: Int, direction: Int): Int {
        val onStep = ms / TIME_STEP_MS * TIME_STEP_MS
        val next = if (direction < 0 && onStep != ms) onStep else onStep + direction * TIME_STEP_MS
        return ((next % DAY_MS) + DAY_MS) % DAY_MS
    }

    fun timeText(context: Context, ms: Int): String = Clock.text(context, ms / 60_000)

    /** What the shade's and Display's rows say: "on", "off · on at sunset", "on · until 6:00 AM". */
    fun summary(context: Context): String {
        val on = on(context)
        return when (mode(context)) {
            MODE_TWILIGHT -> if (on) "on · until sunrise" else "off · on at sunset"
            MODE_CUSTOM -> if (on) "on · until ${timeText(context, time(context, false))}" else "off · on at ${timeText(context, time(context, true))}"
            else -> onOff(on)
        }
    }
}

private const val HOUR_MS = 3_600_000
private const val DAY_MS = 24 * HOUR_MS

/** Display → Night Light: on or off, how strong, and when it comes on by itself. */
class NightLightScreen : Screen("Night Light") {
    override fun subtitle() = "takes the blue out of the screen: easier on the eyes at night"

    override fun hint() = "←→ or ok change · ‹ back"

    override fun rows(): List<Row> {
        val on = NightLight.on(context)
        val range = NightLight.range(context)
        val intensity = NightLight.intensity(NightLight.temperature(context), range)
        val mode = NightLight.mode(context)
        return buildList {
            add(Row("Night Light", NightLight.summary(context), marked = on, adjust = {
                if (!NightLight.set(context, !on)) say("Android didn't change it")
            }))
            add(Row("Intensity", bar(intensity, NightLight.STEPS), adjust = { direction ->
                val next = (intensity + direction).coerceIn(0, NightLight.STEPS)
                if (!NightLight.setTemperature(context, NightLight.kelvinFor(next, range))) say("Android didn't change it")
            }))
            add(header("Schedule"))
            add(Row("Comes on", NightLight.modeText(mode), adjust = { direction ->
                val list = NightLight.MODES
                val next = list[(list.indexOf(mode).coerceAtLeast(0) + direction + list.size) % list.size]
                if (!NightLight.setMode(context, next)) say("Android didn't change it")
                else if (next == NightLight.MODE_TWILIGHT) say("sunset and sunrise need the location once")
            }))
            if (mode == NightLight.MODE_CUSTOM) {
                for ((start, title) in listOf(true to "From", false to "Until")) {
                    val ms = NightLight.time(context, start)
                    add(Row(title, NightLight.timeText(context, ms), adjust = { direction ->
                        if (!NightLight.setTime(context, start, NightLight.stepTime(ms, direction))) say("Android didn't change it")
                    }, ok = {
                        Clock.ask(host, title) { minutes ->
                            if (!NightLight.setTime(context, start, minutes * 60_000)) say("Android didn't change it")
                        }
                    }))
                }
            }
        }
    }
}

// ── Auto-rotate ─────────────────────────────────────────────────────────────────────────────

/** Turning the screen with the phone (the accelerometer). Off, it stays upright: portrait, the
 *  way stock Android's rotation lock leaves a phone that doesn't allow every rotation. */
object AutoRotate {
    fun on(context: Context): Boolean = context.systemInt(Settings.System.ACCELEROMETER_ROTATION, 0) == 1

    fun set(context: Context, on: Boolean): Boolean = runCatching {
        val resolver = context.contentResolver
        if (!on && context.systemInt(Settings.System.USER_ROTATION, -1) != Surface.ROTATION_0 &&
            !Settings.System.putInt(resolver, Settings.System.USER_ROTATION, Surface.ROTATION_0)
        ) return@runCatching false
        Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0)
    }.getOrDefault(false)
}

package com.shomer.settings

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.text.format.Formatter

// ── Sound ───────────────────────────────────────────────────────────────────────────────────

object Sound {
    fun audio(context: Context): AudioManager? = context.getSystemService(AudioManager::class.java)

    fun mode(context: Context): String = when (audio(context)?.ringerMode) {
        AudioManager.RINGER_MODE_SILENT -> "silent"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        else -> "ring"
    }

    fun summary(context: Context): String {
        val audio = audio(context) ?: return ""
        val ring = audio.getStreamVolume(AudioManager.STREAM_RING)
        return "${mode(context)} · ring volume $ring of ${audio.getStreamMaxVolume(AudioManager.STREAM_RING)}"
    }
}

/** Volumes (Left/Right change them), ring or vibrate or silent, and the sounds themselves. */
class SoundScreen : Screen("Sound & vibration") {
    private val streams = listOf(
        AudioManager.STREAM_RING to "Ring volume",
        AudioManager.STREAM_NOTIFICATION to "Notification volume",
        AudioManager.STREAM_MUSIC to "Media volume",
        AudioManager.STREAM_ALARM to "Alarm volume",
        AudioManager.STREAM_VOICE_CALL to "Call volume",
    )
    private val modes = listOf(AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT)

    override fun hint() = "←→ change · ok open · ‹ back"

    override fun rows(): List<Row> {
        val audio = Sound.audio(context) ?: return listOf(Row("No sound on this phone"))
        return buildList {
            add(Row("Mode", Sound.mode(context), adjust = { direction ->
                val next = modes[(modes.indexOf(audio.ringerMode).coerceAtLeast(0) + direction + modes.size) % modes.size]
                runCatching { audio.ringerMode = next }.onFailure { say("Android didn't change the mode") }
            }))
            add(header("Volumes"))
            streams.forEach { (stream, label) ->
                val max = audio.getStreamMaxVolume(stream)
                val now = audio.getStreamVolume(stream)
                add(Row(label, bar(now, max), adjust = { direction ->
                    if (locked(android.os.UserManager.DISALLOW_ADJUST_VOLUME)) return@Row
                    runCatching { audio.setStreamVolume(stream, (now + direction).coerceIn(0, max), AudioManager.FLAG_PLAY_SOUND) }
                        .onFailure { say("Android didn't change it") }
                }))
            }
            add(header("Sounds"))
            add(soundRow("Ringtone", RingtoneManager.TYPE_RINGTONE))
            add(soundRow("Notification sound", RingtoneManager.TYPE_NOTIFICATION))
            add(soundRow("Alarm sound", RingtoneManager.TYPE_ALARM))
            val vibrateOnRing = context.systemInt("vibrate_when_ringing", 0) == 1
            add(Row("Vibrate when ringing", onOff(vibrateOnRing), adjust = {
                save { Settings.System.putInt(context.contentResolver, "vibrate_when_ringing", if (vibrateOnRing) 0 else 1) }
            }))
            val keyTones = context.systemInt(Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1
            add(Row("Keypad tones", onOff(keyTones), adjust = {
                save { Settings.System.putInt(context.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, if (keyTones) 0 else 1) }
            }))
        }
    }

    private fun soundRow(label: String, type: Int): Row =
        Row(label, Sounds.name(context, Sounds.current(context, type))) { open(Screens.SOUND_LIST, "$type") }
}

/** The phone's own ringtones, notification and alarm sounds. No app on the phone answers Android's sound picker,
 *  so the list is here. */
object Sounds {
    class Choice(val title: String, val uri: Uri)

    fun current(context: Context, type: Int): Uri? = RingtoneManager.getActualDefaultRingtoneUri(context, type)

    fun name(context: Context, uri: Uri?): String =
        if (uri == null) "none" else runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }.getOrNull() ?: "not known"

    fun list(context: Context, type: Int): List<Choice> = runCatching {
        val sounds = RingtoneManager(context).apply { setType(type) }
        sounds.cursor?.use { c ->
            (0 until c.count).mapNotNull { at ->
                val uri = sounds.getRingtoneUri(at)
                if (uri == null || !c.moveToPosition(at)) null else Choice(c.getString(RingtoneManager.TITLE_COLUMN_INDEX).orEmpty(), uri)
            }
        }.orEmpty()
    }.onFailure { android.util.Log.w("Settings", "Couldn't list the sounds", it) }.getOrDefault(emptyList())

    /** The setting may hold more than the address itself (its title, as "?title="). */
    fun same(a: Uri?, b: Uri?) = plain(a) == plain(b)
    private fun plain(uri: Uri?) = uri?.buildUpon()?.clearQuery()?.build()

    /** Null is no sound. True only when the phone then has it as the one in use. */
    fun choose(context: Context, type: Int, uri: Uri?): Boolean = runCatching {
        RingtoneManager.setActualDefaultRingtoneUri(context, type, uri)
        same(current(context, type), uri)
    }.getOrDefault(false)
}

/** The sounds to pick from for one kind: OK takes one and plays it, OK on it again stops it, and leaving the page does too. */
class SoundListScreen(private val type: Int) : Screen(
    when (type) {
        RingtoneManager.TYPE_NOTIFICATION -> "Notification sound"
        RingtoneManager.TYPE_ALARM -> "Alarm sound"
        else -> "Ringtone"
    },
) {
    private val sounds by lazy { Sounds.list(context, type) }
    private var playing: Ringtone? = null

    /** The one in use when the page opened, if it isn't among the phone's own (another app set it): it keeps its row. */
    private val other by lazy { Sounds.current(context, type)?.takeIf { now -> sounds.none { Sounds.same(it.uri, now) } } }

    override fun subtitle() = Sounds.name(context, Sounds.current(context, type))
    override fun hint() = "ok choose, play · ←→ next letter · ‹ back"

    override fun rows(): List<Row> = buildList {
        val current = Sounds.current(context, type)
        add(Row("None", "no sound", marked = current == null) { pick(null) })
        other?.let { add(Row(Sounds.name(context, it), "set by another app", marked = Sounds.same(it, current)) { pick(it) }) }
        sounds.forEach { sound ->
            add(Row(sound.title, marked = Sounds.same(sound.uri, current)) { pick(sound.uri) })
        }
    }

    override fun initialRow() = rows().indexOfFirst { it.marked }.coerceAtLeast(0)

    override fun jump(from: Int, direction: Int) = jumpByKey(rows().map { it.title.firstOrNull()?.uppercaseChar() }, from, direction)

    override fun onHide() = stop()

    private fun stop() {
        playing?.stop()
        playing = null
    }

    private fun pick(uri: Uri?) {
        val same = Sounds.same(uri, Sounds.current(context, type))
        val wasPlaying = playing?.isPlaying == true
        stop()
        if (same && wasPlaying) return
        if (!same && !Sounds.choose(context, type, uri)) return say("Android didn't change it")
        if (uri == null) return
        playing = RingtoneManager.getRingtone(context, uri)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(
                when (type) {
                    RingtoneManager.TYPE_NOTIFICATION -> AudioAttributes.USAGE_NOTIFICATION
                    RingtoneManager.TYPE_ALARM -> AudioAttributes.USAGE_ALARM
                    else -> AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                },
            ).build()
            play()
        }
    }
}

/** "▮▮▮▯▯ 3 of 5" - a value on a scale, the way volume and brightness rows show it. */
fun bar(value: Int, max: Int, width: Int = 10): String {
    if (max <= 0) return "$value"
    val filled = (value * width + max / 2) / max
    return "▮".repeat(filled.coerceIn(0, width)) + "▯".repeat((width - filled).coerceIn(0, width)) + "  $value of $max"
}

// ── Display ─────────────────────────────────────────────────────────────────────────────────

object Display {
    val TIMEOUTS = listOf(15_000, 30_000, 60_000, 120_000, 300_000, 600_000, 1_800_000)

    /** Whether this phone can set its brightness by the light around it; the TCL Flip 2 can't. */
    fun canAdapt(): Boolean {
        val phone = Resources.getSystem()
        val id = phone.getIdentifier("config_automatic_brightness_available", "bool", "android")
        return id != 0 && phone.getBoolean(id)
    }

    fun timeoutText(ms: Int): String = if (ms < 60_000) "${ms / 1000} seconds" else "${ms / 60_000} min"

    fun summary(context: Context): String {
        val level = context.systemInt(Settings.System.SCREEN_BRIGHTNESS, 128)
        return "brightness ${level * 100 / 255} % · off after ${timeoutText(context.systemInt(Settings.System.SCREEN_OFF_TIMEOUT, 30_000))}"
    }
}

class DisplayScreen : Screen("Display") {
    private val scales = listOf(0.85f, 1.0f, 1.15f, 1.3f)

    override fun hint() = "←→ change · ok open · ‹ back"

    override fun rows(): List<Row> {
        val resolver = context.contentResolver
        val brightness = context.systemInt(Settings.System.SCREEN_BRIGHTNESS, 128)
        val auto = context.systemInt(Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        val timeout = context.systemInt(Settings.System.SCREEN_OFF_TIMEOUT, 30_000)
        val uiMode = context.getSystemService(UiModeManager::class.java)
        // Android's Battery saver shows everything dark, whatever is chosen.
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val dark = PhoneTheme.dark(uiMode?.nightMode, saver, context.resources.configuration.uiMode)
        val scale = Settings.System.getFloat(resolver, Settings.System.FONT_SCALE, 1.0f)
        val stayOn = context.globalInt(Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0
        return listOfNotNull(
            Row("Brightness", bar((brightness * 20 + 127) / 255, 20), adjust = { direction ->
                if (locked(android.os.UserManager.DISALLOW_CONFIG_BRIGHTNESS)) return@Row
                val next = (brightness + direction * 13).coerceIn(1, 255)
                save { Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, next) }
            }),
            if (Display.canAdapt()) Row("Adaptive brightness", onOff(auto), adjust = {
                if (locked(android.os.UserManager.DISALLOW_CONFIG_BRIGHTNESS)) return@Row
                save {
                    Settings.System.putInt(
                        resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                        if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL else Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
                    )
                }
            }) else null,
            Row("Screen off after", Display.timeoutText(timeout), adjust = { direction ->
                if (locked(android.os.UserManager.DISALLOW_CONFIG_SCREEN_TIMEOUT)) return@Row
                val list = Display.TIMEOUTS
                val current = context.systemInt(Settings.System.SCREEN_OFF_TIMEOUT, 30_000)
                val next = if (direction > 0) list.firstOrNull { it > current } else list.lastOrNull { it < current }
                if (next != null && !Settings.System.putInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, next)) {
                    say("Android didn't change it")
                }
            }),
            Row("Theme", if (dark && saver && uiMode?.nightMode == UiModeManager.MODE_NIGHT_NO) "Dark, for Battery saver" else if (dark) "Dark" else "Light", adjust = {
                // UiModeManager.setNightMode needs MODIFY_DAY_NIGHT_MODE, which Settings holds.
                // From a schedule (Android's automatic or custom night) it goes to the plain choice that isn't in use now.
                if (saver && uiMode?.nightMode == UiModeManager.MODE_NIGHT_NO) {
                    say("Battery saver keeps the theme dark")
                } else if (uiMode == null || runCatching {
                        uiMode.nightMode = if (dark) UiModeManager.MODE_NIGHT_NO else UiModeManager.MODE_NIGHT_YES
                    }.isFailure
                ) say("Android didn't change the theme")
            }),
            Row("Night Light", NightLight.summary(context), adjust = { if (!NightLight.set(context, !NightLight.on(context))) say("Android didn't change it") }, ok = {
                open(Screens.NIGHT_LIGHT)
            }),
            Row("Wallpapers", "Home, lock screen, outer screen") { open(Screens.WALLPAPERS) },
            Row("Auto-rotate", onOff(AutoRotate.on(context)), adjust = {
                if (!AutoRotate.set(context, !AutoRotate.on(context))) say("Android didn't change it")
            }),
            Row("Text size", "${(scale * 100).toInt()} %", adjust = { direction ->
                val at = scales.indexOfFirst { it >= scale - 0.01f }.coerceAtLeast(0)
                save { Settings.System.putFloat(resolver, Settings.System.FONT_SCALE, scales[(at + direction).coerceIn(0, scales.lastIndex)]) }
            }),
            Row("Stay on while charging", onOff(stayOn), adjust = {
                // 7: AC, USB and wireless.
                save { Settings.Global.putInt(resolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, if (stayOn) 0 else 7) }
            }),
        )
    }
}

/** Light or dark, as it is really in use on the phone. */
object PhoneTheme {
    /** [nightMode] is what is chosen: light or dark, or (never by this app) a schedule, for which [uiMode], the screen's own, tells. */
    fun dark(nightMode: Int?, batterySaver: Boolean, uiMode: Int): Boolean = when {
        batterySaver || nightMode == UiModeManager.MODE_NIGHT_YES -> true
        nightMode == UiModeManager.MODE_NIGHT_NO -> false
        else -> uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
}

/**
 * Battery saver turns the whole phone dark, and off again the look is what it was: Android does both by itself
 * and keeps the chosen theme meanwhile, through a restart too. But TCL put a switch before it, this secure setting,
 * read backwards: only 0 lets Battery saver turn the phone dark, and nothing in the phone sets it. Android
 * watches it, so setting it once is enough and works at once.
 */
object SaverDark {
    const val KEY = "NightModeOnInPowerSaveSettings"

    fun repair(context: Context) {
        val resolver = context.contentResolver
        if (Settings.Secure.getInt(resolver, KEY, 1) == 0) return
        if (runCatching { Settings.Secure.putInt(resolver, KEY, 0) }.getOrDefault(false) != true) {
            android.util.Log.w("Settings", "Couldn't let Battery saver turn the phone dark")
        }
    }
}

// ── Battery ─────────────────────────────────────────────────────────────────────────────────

/**
 * The number in the status bar's battery icon. This phone's status bar (TCL's TclBatteryMeterView)
 * looks at its own global setting, [STYLE]: 1 draws the number inside the icon, anything else draws none, and
 * a change shows at once. Android's [ANDROID] key, the only one the switch wrote up to 0.1.6, does
 * nothing there. Both are written, so whoever reads either sees the same.
 */
object BatteryPercent {
    private const val STYLE = "status_bar_battery_percent_styles"
    private const val ANDROID = "status_bar_show_battery_percent"

    fun on(context: Context): Boolean = context.globalInt(STYLE, 0) == 1 || context.systemInt(ANDROID, 0) == 1

    fun set(context: Context, on: Boolean): Boolean = runCatching {
        val value = if (on) 1 else 0
        Settings.Global.putInt(context.contentResolver, STYLE, value) and
            Settings.System.putInt(context.contentResolver, ANDROID, value)
    }.getOrDefault(false)

    /** Turned on with an older version, which the status bar never saw: on for the status bar too. */
    fun repair(context: Context) {
        if (context.systemInt(ANDROID, 0) == 1 && context.globalInt(STYLE, 0) != 1) set(context, true)
    }
}

class BatteryScreen : Screen("Battery") {
    override fun rows(): List<Row> {
        val battery = context.getSystemService(BatteryManager::class.java)
        val level = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val charging = battery?.isCharging == true
        val power = context.getSystemService(PowerManager::class.java)
        val saver = power?.isPowerSaveMode == true
        val percent = BatteryPercent.on(context)
        return listOf(
            Row("Charge", if (level >= 0) "${bar(level, 100, 10).substringBefore("  ")}  $level %" + if (charging) " · charging" else "" else "unknown"),
            Row("Battery saver", onOff(saver), adjust = {
                if (power == null || Hidden.call(power, "setPowerSaveModeEnabled", Hidden.BOOLEAN to !power.isPowerSaveMode) as? Boolean != true) {
                    say("Android didn't change it")
                }
            }),
            Row("Percentage in the status bar", onOff(percent), adjust = {
                if (!BatteryPercent.set(context, !percent)) say("Android didn't change it")
            }),
        )
    }
}

// ── Storage ─────────────────────────────────────────────────────────────────────────────────

object Storage {
    const val FILES = "com.shomer.files"

    fun stat(): StatFs? = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()

    fun summary(): String {
        val stat = stat() ?: return ""
        val used = stat.totalBytes - stat.availableBytes
        return "${used * 100 / stat.totalBytes.coerceAtLeast(1)} % used"
    }
}

class StorageScreen : Screen("Storage") {
    override fun rows(): List<Row> {
        val stat = Storage.stat() ?: return listOf(Row("Unknown"))
        val total = stat.totalBytes
        val free = stat.availableBytes
        return listOf(
            Row("Used", "${Formatter.formatFileSize(context, total - free)} of ${Formatter.formatFileSize(context, total)}"),
            Row("Free", Formatter.formatFileSize(context, free)),
            Row("Apps", "which apps take the space") { open(Screens.APPS) },
            Row("Files", "photos, downloads, documents") {
                val files = context.packageManager.getLaunchIntentForPackage(Storage.FILES)
                if (files == null) say("that isn't on this phone") else start(files)
            },
        )
    }
}

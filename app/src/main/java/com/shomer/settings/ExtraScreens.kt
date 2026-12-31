package com.shomer.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import java.util.Locale

// ── Keypad & flip ───────────────────────────────────────────────────────────────────────────

/**
 * The keys and the flip: key sounds and vibration, what the power key does in a call, and the
 * flip's call options (kept by the phone app, on the Calls page). TCL's own flip-close-locks
 * setting isn't named in any source we have, so it isn't here.
 */
class KeypadScreen : Screen("Keypad & flip") {
    override fun hint() = "←→ change · ok open · ‹ back"

    private fun toggle(title: String, read: () -> Boolean, write: (Boolean) -> Boolean, on: String = "on", off: String = "off"): Row {
        val value = read()
        return Row(title, if (value) on else off, adjust = {
            if (!runCatching { write(!read()) }.getOrDefault(false)) say("Android didn't change it")
        })
    }

    override fun rows(): List<Row> = buildList {
        val resolver = context.contentResolver
        add(header("Keys"))
        add(toggle("Key sounds", { context.systemInt(Settings.System.SOUND_EFFECTS_ENABLED, 1) == 1 },
            { Settings.System.putInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, if (it) 1 else 0) }))
        add(toggle("Key vibration", { context.systemInt(Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 1 },
            { Settings.System.putInt(resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, if (it) 1 else 0) }))
        add(toggle("Dial pad tones", { context.systemInt(Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1 },
            { Settings.System.putInt(resolver, Settings.System.DTMF_TONE_WHEN_DIALING, if (it) 1 else 0) }))
        add(toggle("Lock and unlock sound", { context.systemInt(LOCK_SOUNDS, 1) == 1 },
            { Settings.System.putInt(resolver, LOCK_SOUNDS, if (it) 1 else 0) }))
        add(toggle("Power key ends a call", { context.secureInt(POWER_IN_CALL, 1) == 2 },
            { Settings.Secure.putInt(resolver, POWER_IN_CALL, if (it) 2 else 1) }, on = "yes", off = "no"))
        add(Row("Favorites button opens", FavoritesButton.summary(context)) { open(Screens.FAVORITES) })
        add(Row("Typing", Keyboard.summary(context)) { open(Screens.KEYBOARD) })
        add(header("The flip"))
        add(Row("Answer, end and outer screen", "open to answer, close to end") { open(Screens.CALLS) })
        add(header("Charging"))
        add(toggle("Charging sound", { context.globalInt(CHARGING_SOUNDS, 1) == 1 },
            { Settings.Global.putInt(resolver, CHARGING_SOUNDS, if (it) 1 else 0) }))
    }

    private companion object {
        const val LOCK_SOUNDS = "lockscreen_sounds_enabled"          // Settings.System, hidden
        const val POWER_IN_CALL = "incall_power_button_behavior"     // Settings.Secure, hidden: 1 off, 2 hang up
        const val CHARGING_SOUNDS = "charging_sounds_enabled"        // Settings.Global, hidden
    }
}

// ── Emergency ───────────────────────────────────────────────────────────────────────────────

/** Emergency numbers this network answers, the owner's emergency info, and wireless alerts. */
object Emergency {
    private val ALERT_PAGES = listOf(
        // The TCL Flip 2's.
        ComponentName("com.android.cellbroadcastreceiver", "com.android.cellbroadcastreceiver.FeaturePhoneWEASettings"),
        ComponentName("com.android.cellbroadcastreceiver.module", "com.android.cellbroadcastreceiver.CellBroadcastSettings"),
        ComponentName("com.android.cellbroadcastreceiver", "com.android.cellbroadcastreceiver.CellBroadcastSettings"),
        ComponentName("com.google.android.cellbroadcastreceiver", "com.android.cellbroadcastreceiver.CellBroadcastSettings"),
    )

    /** The wireless emergency alerts page, from whichever alerts app this phone has. */
    fun alerts(context: Context): Intent? = ALERT_PAGES.map { Intent().setComponent(it) }
        .firstOrNull { it.resolveActivity(context.packageManager) != null }

    fun info(context: Context): Intent? = Intent("android.settings.EDIT_EMERGENCY_INFO")
        .takeIf { it.resolveActivity(context.packageManager) != null }

    /** The numbers the network or SIM lists for emergencies (112, 911...). */
    fun numbers(context: Context): List<String> = runCatching {
        Network.telephony(context)?.emergencyNumberList.orEmpty().values.flatten().map { it.number }.distinct().sorted()
    }.getOrDefault(emptyList())
}

class EmergencyScreen : Screen("Emergency") {
    override fun rows(): List<Row> = buildList {
        val numbers = Emergency.numbers(context)
        add(Row("Emergency numbers", numbers.joinToString(", ").ifEmpty { "dial 911 or 112" }))
        Emergency.info(context)?.let { intent -> add(Row("Emergency information", "medical info and contacts") { start(intent) }) }
        Emergency.alerts(context)?.let { intent -> add(Row("Wireless emergency alerts", "which alerts sound") { start(intent) }) }
            ?: add(Row("Wireless emergency alerts", "not on this phone"))
    }
}

// ── Search ──────────────────────────────────────────────────────────────────────────────────

/** One thing to find: what it's called, other words for it, and the page it's on. */
data class SearchEntry(val title: String, val page: String, val words: String = "")

object SearchIndex {
    val ENTRIES = listOf(
        SearchEntry("Wi-Fi", Screens.WIFI, "wireless internet network password join"),
        SearchEntry("Mobile data", Screens.MOBILE, "cellular data roaming carrier"),
        SearchEntry("SIM cards", Screens.SIMS, "sim pin lock carrier phone number"),
        SearchEntry("Data usage", Screens.DATA_USAGE, "data saver used month apps"),
        SearchEntry("Hotspot", Screens.HOTSPOT, "tethering share internet password usb bluetooth qr wps"),
        SearchEntry("Airplane mode", Screens.NETWORK, "flight"),
        SearchEntry("Bluetooth", Screens.BLUETOOTH, "pair headset car earpiece"),
        SearchEntry("Calls", Screens.CALLS, "flip answer end record recording call waiting forwarding voicemail caller id speed dial"),
        SearchEntry("Car apps", Screens.CAR_APPS, "car android auto head unit launcher waze maps driving"),
        SearchEntry("Do not disturb", Screens.DND, "dnd quiet silence schedule night priority"),
        SearchEntry("Apps", Screens.APPS, "application uninstall permissions storage force stop"),
        SearchEntry("Notifications", Screens.NOTIFICATIONS, "alerts lock screen"),
        SearchEntry("Sound", Screens.SOUND, "volume ringtone vibrate silent alarm"),
        SearchEntry("Keypad & flip", Screens.KEYPAD, "keys key sounds vibration power key lock sound charging"),
        SearchEntry("Favorites button", Screens.FAVORITES, "favourites key shortcut opens app star"),
        SearchEntry("Display", Screens.DISPLAY, "brightness screen timeout light dark theme text size"),
        SearchEntry("Home settings", Screens.HOME_SETTINGS, "home launcher app pages dock hidden clock theme wallpaper zmanim card style"),
        SearchEntry("Wallpapers", Screens.WALLPAPERS, "wallpaper picture photo background lock screen outer cover outside brightness"),
        SearchEntry("Night Light", Screens.NIGHT_LIGHT, "blue light warm evening"),
        SearchEntry("Battery", Screens.BATTERY, "saver percentage power"),
        SearchEntry("Storage", Screens.STORAGE, "space free memory files"),
        SearchEntry("Security", Screens.SECURITY, "pin lock password screen lock"),
        SearchEntry("Location", Screens.LOCATION, "gps"),
        SearchEntry("Emergency", Screens.EMERGENCY, "911 112 alerts medical sos"),
        SearchEntry("Accessibility", Screens.ACCESSIBILITY, "contrast inversion colors animations"),
        SearchEntry("Languages", Screens.LANGUAGES, "language english hebrew yiddish locale"),
        SearchEntry("Keyboard", Screens.KEYBOARD, "typing t9 layout input"),
        SearchEntry("Date and time", Screens.DATE_TIME, "clock time zone 24 hour 12 hour am pm"),
        SearchEntry("Reset", Screens.RESET, "erase factory wipe"),
        SearchEntry("About phone", Screens.ABOUT, "model version imei build number"),
    )

    /** Entries matching every word of [query], best (title match) first. */
    fun find(query: String): List<SearchEntry> {
        val words = query.lowercase(Locale.ROOT).split(' ', ',').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return ENTRIES.filter { entry ->
            val text = "${entry.title} ${entry.words}".lowercase(Locale.ROOT)
            words.all { it in text }
        }.sortedByDescending { entry -> words.count { it in entry.title.lowercase(Locale.ROOT) } }
    }
}

class SearchScreen : Screen("Search settings") {
    internal var query = ""
        private set
    private var asked = false

    internal fun restoreQuery(value: String) {
        query = value
        asked = true
    }

    override fun subtitle() = if (query.isEmpty()) "type what you're looking for" else "“$query”"

    override fun onShow() {
        if (!asked) {
            asked = true
            ask()
        }
    }

    private fun ask() = host.ask(FieldRequest("Search for", FieldKind.TEXT, query) { query = it.trim(); refresh() })

    override fun rows(): List<Row> = buildList {
        add(Row("Search for", query.ifEmpty { "nothing yet" }) { ask() })
        if (query.isEmpty()) return@buildList
        val found = SearchIndex.find(query)
        add(header(if (found.isEmpty()) "Nothing found" else "Found"))
        found.forEach { entry -> add(Row(entry.title, entry.words.split(' ').take(4).joinToString(", ")) { open(entry.page) }) }
    }

    override fun initialRow() = if (query.isNotEmpty() && SearchIndex.find(query).isNotEmpty()) 2 else 0
}

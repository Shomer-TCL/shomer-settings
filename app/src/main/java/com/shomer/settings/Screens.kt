package com.shomer.settings

import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings

/** Every page of Settings by name, and which page an `android.settings.*` intent opens. */
object Screens {
    const val MAIN = "main"
    const val NETWORK = "network"
    const val WIFI = "wifi"
    const val MOBILE = "mobile"
    const val BLUETOOTH = "bluetooth"
    const val APPS = "apps"
    const val APP = "app"
    const val APP_DISABLE_CONFIRM = "app_disable_confirm"
    const val APP_UNINSTALL_CONFIRM = "app_uninstall_confirm"
    const val EXTRA_APP_ACTION = "com.shomer.settings.extra.APP_ACTION"
    const val NOTIFICATIONS = "notifications"
    const val SOUND = "sound"
    const val SOUND_LIST = "sound_list"
    const val DISPLAY = "display"
    const val NIGHT_LIGHT = "night_light"
    const val WALLPAPERS = "wallpapers"
    const val HOME_SETTINGS = "home_settings"
    const val BATTERY = "battery"
    const val STORAGE = "storage"
    const val SECURITY = "security"
    const val LOCATION = "location"
    const val ACCESSIBILITY = "accessibility"
    const val SYSTEM = "system"
    const val LANGUAGES = "languages"
    const val KEYBOARD = "keyboard"
    const val LAYOUTS = "layouts"
    const val DATE_TIME = "date_time"
    const val ZONES = "zones"
    const val RESET = "reset"
    const val ABOUT = "about"
    const val HOTSPOT = "hotspot"
    const val HOTSPOT_QR = "hotspot_qr"
    const val DATA_USAGE = "data_usage"
    const val SIMS = "sims"
    const val DND = "dnd"
    const val DND_RULE = "dnd_rule"
    const val DND_STARRED = "dnd_starred"
    const val CALLS = "calls"
    const val KEYPAD = "keypad"
    const val FAVORITES = "favorites"
    const val EMERGENCY = "emergency"
    const val SEARCH = "search"
    const val CAR_APPS = "car_apps"

    /** Every page name, for checks. */
    val ALL = listOf(MAIN, NETWORK, WIFI, MOBILE, BLUETOOTH, APPS, APP, APP_DISABLE_CONFIRM, APP_UNINSTALL_CONFIRM, NOTIFICATIONS, SOUND, SOUND_LIST, DISPLAY, NIGHT_LIGHT,
        BATTERY, STORAGE, SECURITY, LOCATION, ACCESSIBILITY, SYSTEM, LANGUAGES, KEYBOARD, LAYOUTS, DATE_TIME, ZONES,
        RESET, ABOUT, HOTSPOT, HOTSPOT_QR, DATA_USAGE, SIMS, DND, DND_RULE, DND_STARRED, CALLS, KEYPAD, EMERGENCY, SEARCH,
        CAR_APPS, FAVORITES, WALLPAPERS, HOME_SETTINGS)

    fun create(name: String, arg: String?): Screen = when (name) {
        NETWORK -> NetworkScreen()
        WIFI -> WifiScreen()
        MOBILE -> MobileScreen()
        BLUETOOTH -> BluetoothScreen()
        APPS -> AppsScreen()
        CAR_APPS -> CarAppsScreen()
        APP -> AppScreen(arg.orEmpty())
        APP_DISABLE_CONFIRM -> AppActionScreen(arg.orEmpty(), false)
        APP_UNINSTALL_CONFIRM -> AppActionScreen(arg.orEmpty(), true)
        NOTIFICATIONS -> NotificationsScreen()
        SOUND -> SoundScreen()
        SOUND_LIST -> SoundListScreen(arg?.toIntOrNull() ?: RingtoneManager.TYPE_RINGTONE)
        DISPLAY -> DisplayScreen()
        NIGHT_LIGHT -> NightLightScreen()
        WALLPAPERS -> WallpapersScreen(arg)
        HOME_SETTINGS -> HomeSettingsScreen(arg)
        BATTERY -> BatteryScreen()
        STORAGE -> StorageScreen()
        SECURITY -> SecurityScreen()
        LOCATION -> LocationScreen()
        ACCESSIBILITY -> AccessibilityScreen()
        SYSTEM -> SystemScreen()
        LANGUAGES -> LanguagesScreen()
        KEYBOARD -> KeyboardScreen()
        LAYOUTS -> LayoutsScreen()
        DATE_TIME -> DateTimeScreen()
        ZONES -> ZonesScreen()
        RESET -> ResetScreen()
        ABOUT -> AboutScreen()
        HOTSPOT -> HotspotScreen()
        HOTSPOT_QR -> HotspotQrScreen()
        DATA_USAGE -> DataUsageScreen()
        SIMS -> SimsScreen()
        DND -> DndScreen()
        DND_RULE -> if (arg.isNullOrEmpty()) DndScreen() else DndRuleScreen(arg)
        DND_STARRED -> DndStarredScreen()
        CALLS -> CallsScreen()
        KEYPAD -> KeypadScreen()
        FAVORITES -> FavoritesScreen()
        EMERGENCY -> EmergencyScreen()
        SEARCH -> SearchScreen()
        else -> MainScreen()
    }

    /** The `android.settings.*` actions these Settings answer (the manifest lists the same), and
     *  the page each opens. One not here opens the main page. */
    val ACTIONS: Map<String, String> = mapOf(
        Settings.ACTION_SETTINGS to MAIN,
        Settings.ACTION_WIRELESS_SETTINGS to NETWORK,
        Settings.ACTION_AIRPLANE_MODE_SETTINGS to NETWORK,
        Settings.ACTION_WIFI_SETTINGS to WIFI,
        Settings.ACTION_WIFI_IP_SETTINGS to WIFI,
        Settings.ACTION_DATA_ROAMING_SETTINGS to MOBILE,
        Settings.ACTION_NETWORK_OPERATOR_SETTINGS to MOBILE,
        Settings.ACTION_BLUETOOTH_SETTINGS to BLUETOOTH,
        Settings.ACTION_APPLICATION_SETTINGS to APPS,
        Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS to APPS,
        Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS to APPS,
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS to APP,
        Settings.ACTION_APP_NOTIFICATION_SETTINGS to APP,
        "android.settings.ALL_APPS_NOTIFICATION_SETTINGS" to NOTIFICATIONS,
        "android.settings.ZEN_MODE_SETTINGS" to DND,
        "android.settings.ZEN_MODE_PRIORITY_SETTINGS" to DND,
        "android.settings.ZEN_MODE_AUTOMATION_SETTINGS" to DND,
        "android.settings.ZEN_MODE_SCHEDULE_RULE_SETTINGS" to DND,
        "android.settings.TETHER_SETTINGS" to HOTSPOT,
        "android.settings.TETHER_PROVISIONING_UI" to HOTSPOT,
        "com.android.settings.WIFI_TETHER_SETTINGS" to HOTSPOT,
        Settings.ACTION_DATA_USAGE_SETTINGS to DATA_USAGE,
        "android.settings.MOBILE_DATA_USAGE" to DATA_USAGE,
        "android.settings.SIM_SETTINGS" to SIMS,
        "android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS" to SIMS,
        "android.settings.CALL_SETTINGS" to CALLS,
        "android.settings.EMERGENCY_SETTINGS" to EMERGENCY,
        "android.settings.APP_SEARCH_SETTINGS" to SEARCH,
        Settings.ACTION_SOUND_SETTINGS to SOUND,
        Settings.ACTION_DISPLAY_SETTINGS to DISPLAY,
        "android.settings.DARK_THEME_SETTINGS" to DISPLAY,
        "android.settings.NIGHT_DISPLAY_SETTINGS" to NIGHT_LIGHT,
        Wallpapers.ACTION to WALLPAPERS,
        HomeSettingsLink.ACTION to HOME_SETTINGS,
        Settings.ACTION_BATTERY_SAVER_SETTINGS to BATTERY,
        Intent.ACTION_POWER_USAGE_SUMMARY to BATTERY,
        Settings.ACTION_INTERNAL_STORAGE_SETTINGS to STORAGE,
        Settings.ACTION_MEMORY_CARD_SETTINGS to STORAGE,
        Settings.ACTION_SECURITY_SETTINGS to SECURITY,
        "android.settings.LOCK_SCREEN_SETTINGS" to SECURITY,
        Settings.ACTION_PRIVACY_SETTINGS to SECURITY,
        Settings.ACTION_LOCATION_SOURCE_SETTINGS to LOCATION,
        Settings.ACTION_ACCESSIBILITY_SETTINGS to ACCESSIBILITY,
        Settings.ACTION_LOCALE_SETTINGS to LANGUAGES,
        "android.settings.LANGUAGE_SETTINGS" to LANGUAGES,
        Settings.ACTION_INPUT_METHOD_SETTINGS to KEYBOARD,
        Settings.ACTION_HARD_KEYBOARD_SETTINGS to KEYBOARD,
        Settings.ACTION_DATE_SETTINGS to DATE_TIME,
        Settings.ACTION_DEVICE_INFO_SETTINGS to ABOUT,
    )

    /** The page (and its argument: the app an app page is about, the photo handed to Wallpapers) an intent asks for. */
    fun forIntent(intent: Intent): Pair<String, String?> {
        val name = ACTIONS[intent.action] ?: MAIN
        val arg = when (name) {
            APP -> intent.data?.takeIf { it.scheme == "package" }?.schemeSpecificPart
                ?: intent.getStringExtra(Settings.EXTRA_APP_PACKAGE)
            WALLPAPERS -> intent.data?.toString()
            else -> null
        }
        if (intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
            intent.data?.scheme == "package" && !arg.isNullOrBlank()) {
            val action = runCatching { intent.getStringExtra(EXTRA_APP_ACTION) }.getOrNull()
            if (action == "disable") return APP_DISABLE_CONFIRM to arg
            if (action == "uninstall") return APP_UNINSTALL_CONFIRM to arg
        }
        return if (name == APP && arg == null) APPS to null else name to arg
    }

    /** An intent for another app's settings page, the way apps ask for one. */
    fun appDetails(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
}

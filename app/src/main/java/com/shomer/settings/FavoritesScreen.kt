package com.shomer.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * The app the Favorites button opens outside a text box. The keyboard sees the button (it is the key
 * F11) and opens the app named here; nothing is chosen until the owner chooses. How an app catches the
 * button itself is in the keyboard's docs/FAVORITES_BUTTON.md (Shomer-TCL/TT9-dictate).
 */
object FavoritesButton {
    /** Settings.Secure: a package name, or nothing. The keyboard reads the same key. */
    const val CHOSEN_APP = "shomer_favorites_app"

    /**
     * Never offered: the same list as the Shomer launcher's AppRules and the keyboard's FavoritesRules
     * (which checks again before it opens anything), so the button is no way around the phone's lock.
     */
    val NEVER = setOf(
        "com.android.settings", "com.android.browser", "com.android.chrome", "org.chromium.chrome",
        "org.chromium.webview_shell", "com.android.webview", "com.google.android.webview", "com.android.vending",
        "com.google.android.googlequicksearchbox", "com.android.quicksearchbox", "com.android.documentsui",
        "com.google.android.documentsui", "com.android.shell", "com.android.development", "com.android.traceur",
        "com.android.launcher3", "com.android.stk", "com.mediatek.engineermode", "com.android.dialer",
        "com.android.contacts", "com.android.messaging", "com.android.mms", "com.google.android.apps.messaging",
        "com.android.gallery3d", "com.android.camera2", "com.android.deskclock", "com.android.calendar",
        "com.android.calculator2", "com.android.music", "com.android.soundrecorder", "com.android.email",
        "com.shomer.keyboard", "com.mediatek.gnss.nonframeworklbs", "com.shomer.launcher",
    )

    fun chosen(context: Context): String? =
        Settings.Secure.getString(context.contentResolver, CHOSEN_APP)?.takeIf { it.isNotEmpty() }

    /** Null opens nothing. */
    fun choose(context: Context, packageName: String?): Boolean =
        runCatching { Settings.Secure.putString(context.contentResolver, CHOSEN_APP, packageName.orEmpty()) }.getOrDefault(false)

    fun summary(context: Context): String {
        val app = chosen(context) ?: return NOTHING
        if (app in StoreControls.lastKnownBlocked()) return "restricted"
        val pm = context.packageManager
        return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString() }.getOrDefault("an app that's gone")
    }

    /** The apps the home screen would show: they have an icon, are on, and aren't browsers or [NEVER]. */
    fun apps(context: Context): List<AppItem> {
        val pm = context.packageManager
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        // Only real browsers, which take any web address; not apps that open their own links.
        val browsers = pm.queryIntentActivities(web, PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER)
            .filter { val filter = it.filter; filter == null || filter.countDataAuthorities() == 0 }
            .map { it.activityInfo.packageName }.toSet()
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo }
            .filter { it.enabled && it.applicationInfo.enabled && it.packageName !in NEVER && it.packageName !in browsers }
            .distinctBy { it.packageName }
            .map { AppItem(it.packageName, pm.getApplicationLabel(it.applicationInfo).toString(), system = false, enabled = true) }
            .sortedBy { it.label.lowercase() }
    }

    const val NOTHING = "nothing"
}

class FavoritesScreen : Screen("Favorites button") {
    private var apps: List<AppItem>? = null
    private var unavailable = false
    private var observer: android.database.ContentObserver? = null
    private var active = false
    /** Policy and labels are read off the main thread; a newer load or onHide drops an older one. */
    private var loads = 0

    override fun subtitle() = "opens, outside a text box"

    override fun hint() = "ok choose · ‹ back"

    override fun onShow() {
        active = true
        observer = StoreControls.observe(context) { if (active) load() }
        load()
    }

    private fun load() {
        val load = ++loads
        val app = context.applicationContext
        val main = android.os.Handler(app.mainLooper)
        apps = null
        unavailable = false
        refresh()
        Thread({
            val policy = StoreControls.read(app)
            val list = runCatching {
                FavoritesButton.apps(app).filterNot { it.packageName in policy.lastKnownBlocked() }
            }.getOrNull()
            main.post {
                if (load != loads) return@post
                apps = list.orEmpty()
                unavailable = list == null || policy is StorePolicy.Unavailable
                refresh()
            }
        }, "settings-favorites").start()
    }

    override fun onHide() {
        active = false
        StoreControls.unobserve(context, observer)
        observer = null
        loads++
        apps = null
    }

    override fun rows(): List<Row> = buildList {
        val chosen = FavoritesButton.chosen(context)
        add(choice("Nothing", null, chosen))
        val list = apps
        if (list == null) add(Row("Loading apps…"))
        if (unavailable) add(Row("App availability unavailable", "OK to retry") { load() })
        list?.forEach { add(choice(it.label, it.packageName, chosen)) }
    }

    private fun choice(title: String, packageName: String?, chosen: String?) = Row(title, marked = packageName == chosen) {
        if (packageName != null && (packageName in StoreControls.lastKnownBlocked() ||
                apps?.none { it.packageName == packageName } != false)) {
            say("App unavailable")
        } else if (FavoritesButton.choose(context, packageName)) refresh() else say("Android didn't change it")
    }

    override fun jump(from: Int, direction: Int) =
        jumpByKey(List<Char?>(if (unavailable) 2 else 1) { null } +
            apps.orEmpty().map { it.label.firstOrNull()?.uppercaseChar() }, from, direction)
}

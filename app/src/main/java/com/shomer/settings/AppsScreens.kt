package com.shomer.settings

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import java.io.File

/** An installed app as the Apps page lists it. */
data class AppItem(val packageName: String, val label: String, val system: Boolean, val enabled: Boolean)

object Apps {
    /** Without Android's own Settings: it is listed nowhere here, so it isn't a way around these Settings. */
    fun list(context: Context, includeSystem: Boolean): List<AppItem> {
        val pm = context.packageManager
        val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_DISABLED_COMPONENTS)
            .map { it.activityInfo.packageName }.toSet()
        val off = StoreControls.offThePhone(context)
        return pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { it.packageName !in off && it.packageName != StockSettings.PACKAGE }
            .filter { includeSystem || it.packageName in launchable || !isSystem(it) }
            .map { AppItem(it.packageName, pm.getApplicationLabel(it).toString(), isSystem(it), it.enabled) }
            .sortedBy { it.label.lowercase() }
    }

    private fun isSystem(info: ApplicationInfo) = info.flags and ApplicationInfo.FLAG_SYSTEM != 0

    /** Null when Android doesn't say. */
    fun notificationsOn(packageName: String, uid: Int): Boolean? {
        val service = notificationService() ?: return null
        return Hidden.call(service, "areNotificationsEnabledForPackage", String::class.java to packageName, Hidden.INT to uid) as? Boolean
    }

    fun setNotifications(packageName: String, uid: Int, on: Boolean): Boolean {
        val service = notificationService() ?: return false
        return Hidden.run(service, "setNotificationsEnabledForPackage", String::class.java to packageName, Hidden.INT to uid, Hidden.BOOLEAN to on)
    }

    private fun notificationService(): Any? = Hidden.callStatic("android.app.NotificationManager", "getService")

    fun forceStop(context: Context, packageName: String): Boolean {
        if (Protect.app(context, packageName)) return false
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        return Hidden.run(am, "forceStopPackage", String::class.java to packageName)
    }

    /**
     * Android's own "Do you want to uninstall this app?", which removes it and says how it went; null when protected.
     * Android 11 lets only the app that installed another remove it without that question, so asking
     * PackageInstaller to do it straight from here removed nothing.
     */
    fun uninstallQuestion(context: Context, packageName: String): Intent? {
        if (Protect.app(context, packageName)) return null
        @Suppress("DEPRECATION")
        return Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.fromParts("package", packageName, null))
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
    }

    fun setEnabled(context: Context, packageName: String, on: Boolean): Boolean {
        if (Protect.app(context, packageName)) return false
        return runCatching {
            context.packageManager.setApplicationEnabledSetting(
                packageName,
                if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                0,
            )
        }.isSuccess
    }

    /** Android keeps these two for the phone maker's own key: an image that grants them has the rows work here. */
    private const val CLEAR_DATA = "android.permission.CLEAR_APP_USER_DATA"
    private const val CLEAR_CACHE = "android.permission.INTERNAL_DELETE_CACHE_FILES"
    fun mayClearData(context: Context) = context.checkSelfPermission(CLEAR_DATA) == PackageManager.PERMISSION_GRANTED
    fun mayClearCache(context: Context) = context.checkSelfPermission(CLEAR_CACHE) == PackageManager.PERMISSION_GRANTED

    /** The Store manages the phone, so it can clear an app's data: its page for [packageName], or its front page. */
    fun storePage(context: Context, packageName: String): Intent? {
        val page = Intent(STORE_APP).setPackage(STORE).putExtra("pkg", packageName)
        val pm = context.packageManager
        return if (page.resolveActivity(pm) != null) page else pm.getLaunchIntentForPackage(STORE)
    }

    private const val STORE = "com.shomer.store"
    /** The Store's page of one app (extra "pkg"), where the Store has opened it to Settings. */
    const val STORE_APP = "com.shomer.store.action.APP"

    /** ActivityManager.clearApplicationUserData(package, observer): hidden; null observer. */
    fun clearData(context: Context, packageName: String): Boolean {
        if (Protect.app(context, packageName)) return false
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val observer = runCatching { Class.forName("android.content.pm.IPackageDataObserver") }.getOrNull() ?: return false
        return Hidden.call(am, "clearApplicationUserData", String::class.java to packageName, observer to null) as? Boolean == true
    }

    /** PackageManager.deleteApplicationCacheFiles(package, observer): hidden; null observer. */
    fun clearCache(context: Context, packageName: String): Boolean {
        if (Protect.app(context, packageName)) return false
        return try {
            val observer = Class.forName("android.content.pm.IPackageDataObserver")
            context.packageManager.javaClass.getMethod("deleteApplicationCacheFiles", String::class.java, observer)
                .invoke(context.packageManager, packageName, null)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun size(info: ApplicationInfo): Long = runCatching { File(info.sourceDir).length() }.getOrDefault(0L)
}

/** Every app: OK opens one. The options menu shows or hides the system's own apps. */
class AppsScreen : Screen("Apps") {
    private var showSystem = false
    private var apps: List<AppItem> = emptyList()

    override fun subtitle() = "${apps.size} apps" + if (showSystem) ", system apps included" else ""

    /** Apps.list loads every label: done off the main thread; a newer load or onHide drops an older one. */
    private var loads = 0
    private var loading = false

    override fun onShow() = load()

    override fun onHide() {
        loads++
        loading = false
    }

    private fun load() {
        val load = ++loads
        val app = context.applicationContext
        val system = showSystem
        val main = android.os.Handler(app.mainLooper)
        loading = true
        Thread({
            val list = runCatching { Apps.list(app, system) }.getOrDefault(emptyList())
            main.post {
                if (load != loads) return@post
                apps = list
                loading = false
                refresh()
            }
        }, "settings-apps").start()
    }

    override fun rows(): List<Row> = buildList {
        // No link to Android's permission manager: from there anyone could take permissions away
        // from the filter or the MDM. Each app's own page has its permissions (Protect guards those).
        add(header("All apps"))
        if (loading && apps.isEmpty()) add(Row("Loading apps…"))
        apps.forEach { app ->
            add(Row(app.label, listOfNotNull(app.packageName, if (!app.enabled) "turned off" else null).joinToString(" · ")) {
                open(Screens.APP, app.packageName)
            })
        }
    }

    override fun jump(from: Int, direction: Int) =
        jumpByKey(listOf<Char?>(null, null, null) + apps.map { it.label.firstOrNull()?.uppercaseChar() }, from, direction)

    override fun menu() = listOf(
        (if (showSystem) "Hide system apps" else "Show system apps") to {
            showSystem = !showSystem
            load()
        },
    )
}

/** One app: what it is, and what can be done with it. */
class AppScreen(private val packageName: String) : Screen("App") {
    private var armed: String? = null

    /** Kept off the phone by the Store's parental controls: asked each time the page comes up. One that is allowed
     *  only in the car is not hidden by Android while the car shows it, and another app can ask for this page by
     *  name, so the answer is waited for before any row is shown. */
    private var off: Boolean? = null
    private fun offThePhone() = off ?: (packageName in StoreControls.offThePhone(context)).also { off = it }

    override fun onShow() {
        off = null
    }

    private fun info(): ApplicationInfo? = runCatching {
        context.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS)
    }.getOrNull()

    override fun subtitle() = packageName

    override fun rows(): List<Row> {
        if (offThePhone()) return listOf(Row("Blocked", "by parental controls"))
        val pm = context.packageManager
        val info = info() ?: return listOf(Row("Not installed", packageName))
        val label = pm.getApplicationLabel(info).toString()
        val version = runCatching { pm.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val notifications = Apps.notificationsOn(packageName, info.uid)
        // Another app can ask for this page by name: Android's own Settings doesn't open from here either.
        val launch = if (packageName == StockSettings.PACKAGE) null else pm.getLaunchIntentForPackage(packageName)
        return buildList {
            add(Row(label, listOfNotNull(version.ifEmpty { null }, if (system) "system app" else null, Formatter.formatShortFileSize(context, Apps.size(info))).joinToString(" · ")))
            if (launch != null) add(Row("Open") { start(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
            add(Row("Notifications", notifications?.let(::onOff) ?: "not known", adjust = {
                if (notifications == null) say("Android doesn't say if they are on")
                else if (!Apps.setNotifications(packageName, info.uid, !notifications)) say("Android didn't change it")
            }))
            if (Protect.app(context, packageName)) {
                // The filter, the management, the store, the launcher and Android's own apps stay as they are:
                // no stop, uninstall, clearing or permission changes.
                add(Row("Protected", if (Protect.heldNow(context, packageName)) "can't be removed now" else "part of the phone"))
                return@buildList
            }
            add(Row("Permissions", "what it may use") {
                start(
                    Intent("android.intent.action.MANAGE_APP_PERMISSIONS")
                        .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            })
            add(Row("Force stop", if (armed == STOP) "OK again to stop it" else "if it misbehaves") { confirm(STOP) { if (Apps.forceStop(context, packageName)) say("Stopped.") else say("Android didn't stop it.") } })
            if (!Protect.blocked(context, android.os.UserManager.DISALLOW_APPS_CONTROL)) {
                if (info.enabled) {
                    add(Row("Disable", if (armed == DISABLE) "OK again to turn $label off" else "keeps it, but it can't run") {
                        confirm(DISABLE) { if (!Apps.setEnabled(context, packageName, false)) say("Android didn't turn it off.") }
                    })
                } else {
                    add(Row("Enable", "it is turned off") { if (!Apps.setEnabled(context, packageName, true)) say("Android didn't turn it on.") })
                }
            }
            if (!system && !Protect.blocked(context, android.os.UserManager.DISALLOW_UNINSTALL_APPS) && !Protect.blocked(context, android.os.UserManager.DISALLOW_APPS_CONTROL)) {
                add(Row("Uninstall", "Android asks first") {
                    Apps.uninstallQuestion(context, packageName)?.let { question ->
                        host.startForResult(question) { result, _ ->
                            when {
                                info() == null -> say("Uninstalled.")
                                result != Activity.RESULT_CANCELED -> say("Android didn't uninstall it.")
                            }
                        }
                    }
                })
            }
            if (!Protect.blocked(context, android.os.UserManager.DISALLOW_APPS_CONTROL)) {
                if (Apps.mayClearCache(context)) add(Row("Clear cache", "temporary files only") {
                    if (Apps.clearCache(context, packageName)) say("Cache cleared.") else say("Android didn't clear it.")
                })
                if (!Apps.mayClearData(context)) {
                    Apps.storePage(context, packageName)?.let { page -> add(Row("Clear data", "opens the Store, which does this") { start(page) }) }
                } else add(Row("Clear data", if (armed == CLEAR) "OK again: its settings and files go" else "start the app over, as if just installed") {
                    confirm(CLEAR) { if (Apps.clearData(context, packageName)) say("Cleared.") else say("Android didn't clear it.") }
                })
            }
        }
    }

    /** A step that can't be undone needs OK twice on the same row. */
    private fun confirm(what: String, action: () -> Unit) {
        if (armed == what) {
            armed = null
            action()
        } else {
            armed = what
        }
    }

    override fun onHide() {
        armed = null
    }

    override fun back(): Boolean {
        if (armed == null) return false
        armed = null
        return true
    }

    private companion object {
        const val STOP = "stop"
        const val DISABLE = "disable"
        const val CLEAR = "clear"
    }
}

/** Launcher shortcuts open an actual confirmation page; an incoming intent never changes an app. */
class AppActionScreen(private val packageName: String, private val uninstall: Boolean) :
    Screen(if (uninstall) "Uninstall app" else "Disable app") {

    private data class Target(val uid: Int, val installed: Long, val updated: Long, val label: String)
    private fun eligible(): Target? = runCatching {
        val blocked = StoreControls.freshForAction(context) ?: return null
        if (packageName.isBlank() || packageName in blocked ||
            Protect.app(context, packageName) || Protect.blocked(context, android.os.UserManager.DISALLOW_APPS_CONTROL))
            return null
        val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java) ?: return null
        if (dpm.isDeviceOwnerApp(packageName) || dpm.isProfileOwnerApp(packageName) ||
            dpm.activeAdmins.orEmpty().any { it.packageName == packageName } ||
            dpm.isUninstallBlocked(null, packageName)) return null
        val pm = context.packageManager
        val pkg = pm.getPackageInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS)
        val info = pkg.applicationInfo ?: return null
        if (!info.enabled || (uninstall && (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
                    Protect.blocked(context, android.os.UserManager.DISALLOW_UNINSTALL_APPS)))) return null
        Target(info.uid, pkg.firstInstallTime, pkg.lastUpdateTime, pm.getApplicationLabel(info).toString())
    }.getOrNull()

    override fun subtitle() = packageName

    override fun rows(): List<Row> {
        val target = eligible() ?: return listOf(Row("Not available", "This app cannot be changed"), Row("Close") { host.close() })
        return listOf(
            Row(target.label, if (uninstall) "Android asks before removal" else "Keeps data, but the app cannot run"),
            Row("Cancel") { host.close() },
            Row(if (uninstall) "Uninstall" else "Disable", "Confirm for this app") {
                // Revalidate the exact package and policy at the final user action.
                if (eligible() != target) {
                    say("App changed or is no longer available")
                } else if (uninstall) {
                    Apps.uninstallQuestion(context, packageName)?.let { question ->
                        host.startForResult(question) { _, _ -> host.close() }
                    } ?: say("Android didn't allow it")
                } else {
                    if (Apps.setEnabled(context, packageName, false)) host.close()
                    else say("Android didn't turn it off.")
                }
            },
        )
    }

    override fun initialRow() = 1 // safe Cancel, never the destructive action
}

/** Do not disturb, what the lock screen shows, and each app's notifications (on its page). */
object Notifications {
    fun dndOn(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter.let {
            it != null && it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }

    /** NotificationManager.setZenMode(mode, conditionId, reason): hidden. 0 off, 1 priority only. */
    fun setDnd(context: Context, on: Boolean): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return Hidden.run(nm, "setZenMode", Hidden.INT to (if (on) 1 else 0), android.net.Uri::class.java to null, String::class.java to "Settings")
    }
}

class NotificationsScreen : DndStateScreen("Notifications") {
    override fun rows(): List<Row> {
        val dnd = Notifications.dndOn(context)
        val onLock = context.secureInt("lock_screen_show_notifications", 1) == 1
        val private = context.secureInt("lock_screen_allow_private_notifications", 1) == 1
        return listOf(
            Row("Do not disturb", Dnd.summary(context), adjust = {
                if (!Notifications.setDnd(context, !dnd)) say("Android didn't change it")
            }) { open(Screens.DND) },
            Row("On the lock screen", onOff(onLock), adjust = {
                toggleLockSetting("lock_screen_show_notifications")
            }),
            Row("Their contents when locked", if (private) "shown" else "hidden", adjust = {
                toggleLockSetting("lock_screen_allow_private_notifications")
            }),
            Row("Per app", "Apps → an app → Notifications") { open(Screens.APPS) },
        )
    }

    private fun toggleLockSetting(key: String) {
        val next = if (context.secureInt(key, 1) == 1) 0 else 1
        if (!Settings.Secure.putInt(context.contentResolver, key, next)) say("Android didn't change it")
    }
}


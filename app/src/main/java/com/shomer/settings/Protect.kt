package com.shomer.settings

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.UserManager

/**
 * What Settings must never let anyone use to get around the phone's filter or its management:
 * no app that keeps the phone kosher (the filter, the management app, the store, the launcher,
 * Settings itself, Android's own apps) can be stopped, turned off, cleared or uninstalled here, and
 * whatever the phone's management forbids (a user restriction) is not offered at all. Nothing here
 * names or shows the managing app; a blocked row only says it isn't allowed on this phone.
 */
object Protect {
    const val NOT_ALLOWED = "not allowed on this phone"

    /** Package names (or their starts) of the apps that keep the phone kosher. A prefix ends in a dot. */
    val KEEP = listOf(
        "org.shomer.",
        "com.xp3.",
        "android",
        "com.android.",
        "com.google.android.",
        "com.tcl.",
        "com.jrdcom.",
        "com.qualcomm.",
        "org.codeaurora.",
        "com.mdm.", "com.kosher.", "com.netspark.", "com.techloq.", "com.koshercell.", "com.jtechforums.",
    )

    /** The Shomer apps the phone can't do without: the Store's own protected list
     *  (STORE_PROTECTED_PACKAGES), and the ROM's helper. Messages is one: clearing its data would
     *  take away its whitelist password. Every other Shomer app is the user's to manage, as in the Store. */
    val CORE = setOf(
        "com.shomer.store", "com.shomer.settings", "com.shomer.aare", "com.shomer.phone", "com.shomer.messages",
        "com.shomer.contacts", "com.shomer.launcher", "com.shomer.keyboard", "com.shomer.camera", "com.shomer.clock",
        "com.shomer.romsetup",
    )
    private const val SHOMER = "com.shomer."

    fun named(packageName: String): Boolean =
        packageName in CORE || KEEP.any { if (it.endsWith(".")) packageName.startsWith(it) else packageName == it }

    /** An ordinary app the phone's management keeps from being removed for now (parental controls are on). */
    fun heldNow(context: Context, packageName: String): Boolean = !named(packageName) && runCatching {
        context.getSystemService(DevicePolicyManager::class.java)?.isUninstallBlocked(null, packageName) == true
    }.getOrDefault(false)

    /** True for an app Settings must leave running and untouched. */
    fun app(context: Context, packageName: String): Boolean {
        if (packageName == context.packageName || named(packageName)) return true
        val pm = context.packageManager
        val info = runCatching { pm.getApplicationInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS) }.getOrNull() ?: return true
        val shomer = packageName.startsWith(SHOMER)
        if (!shomer && info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return true
        if (info.flags and ApplicationInfo.FLAG_PERSISTENT != 0) return true
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        if (dpm != null) {
            if (runCatching { dpm.isDeviceOwnerApp(packageName) || dpm.isProfileOwnerApp(packageName) }.getOrDefault(false)) return true
            if (Hidden.call(dpm, "packageHasActiveAdmins", String::class.java to packageName) == true) return true
            if (runCatching { dpm.activeAdmins.orEmpty().any { it.packageName == packageName } }.getOrDefault(false)) return true
            if (runCatching { dpm.isUninstallBlocked(null, packageName) }.getOrDefault(false)) return true
        }
        // The rest of what the Store installs is what the Store says it is: not part of the phone.
        if (shomer) return false
        // An app that can manage the phone at all (it has a device-admin receiver) is left alone even while inactive.
        val admins = runCatching {
            pm.queryBroadcastReceivers(Intent(android.app.admin.DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED).setPackage(packageName), PackageManager.MATCH_DISABLED_COMPONENTS)
        }.getOrDefault(emptyList())
        if (admins.isNotEmpty()) return true
        // The home screen, and anything holding an accessibility or VPN service (a filter often is one).
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        if (home?.activityInfo?.packageName == packageName) return true
        val services = runCatching { pm.getPackageInfo(packageName, PackageManager.GET_SERVICES or PackageManager.MATCH_DISABLED_COMPONENTS).services.orEmpty() }.getOrDefault(emptyArray())
        if (services.any { it.permission == "android.permission.BIND_VPN_SERVICE" || it.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE" || it.permission == "android.permission.BIND_DEVICE_ADMIN" }) return true
        // An app that may install other apps (a store) is left alone too.
        val requested = runCatching { pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty() }.getOrDefault(emptyArray())
        if ("android.permission.REQUEST_INSTALL_PACKAGES" in requested || "android.permission.INSTALL_PACKAGES" in requested) return true
        return false
    }

    /** True when the phone's management forbids [restriction] (a UserManager.DISALLOW_* key). */
    fun blocked(context: Context, restriction: String): Boolean =
        runCatching { context.getSystemService(UserManager::class.java)?.hasUserRestriction(restriction) == true }.getOrDefault(true)

    /** True when the phone is managed (a device owner is set): erasing the phone is then never offered here. */
    fun managed(context: Context): Boolean = runCatching {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        Hidden.call(dpm, "isDeviceManaged") as? Boolean ?: (Hidden.call(dpm, "getDeviceOwner") != null)
    }.getOrDefault(true)
}

package com.shomer.settings

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.io.File
import android.util.Log
import life.furrer.nine.core.KeyHelp
import life.furrer.nine.core.Nine
import life.furrer.nine.core.NineApp
import life.furrer.nine.core.NineSurface

class SettingsApp : Application() {

    // Settings keeps its preferences in device-protected storage, readable before the first unlock.
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base.createDeviceProtectedStorageContext())
    }

    override fun onCreate() {
        super.onCreate()
        // every activity, the core library's too: TCL's MenuBar never shows
        TclMenuBar.install(this)
        if (getSystemService(UserManager::class.java)?.isUserUnlocked == true) DeviceStorage.moveFrom(this)
        Nine.init(
            NineApp(
                id = "settings",
                name = "Settings",
                tagline = "The phone's settings",
                surfaces = listOf(
                    NineSurface(
                        id = "",
                        name = "Settings",
                        introText = "The phone's settings, as Nine lists: network, Bluetooth, apps, sound, display, security, languages, keyboard and the rest.",
                        keyMap = listOf(
                            KeyHelp("Up / Down", "Move"),
                            KeyHelp("OK", "Open, choose, or flip a value"),
                            KeyHelp("Left / Right", "Change a value; jump by letter in long lists"),
                            KeyHelp("Back", "The previous page"),
                            KeyHelp("*", "Menu"),
                        ),
                    ),
                ),
                websiteUrl = "",
                sourceUrl = "",
                trackerUrl = "",
                settingsActivity = ScreenActivity::class.java,
            ),
        )
        OwnPermissions.grant(this)
        Dnd.repair(this)
        BatteryPercent.repair(this)
        SaverDark.repair(this)
    }
}

/**
 * Settings was updated, or the phone started (a new phone or image has no update): starting for this runs
 * [SettingsApp.onCreate], so what it puts right doesn't wait until Settings is opened.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}

/**
 * Settings' preferences moved to device-protected storage (0.4.0): the ones an older version
 * kept in the credential-protected one come over once, the first time the phone is unlocked.
 */
object DeviceStorage {
    fun moveFrom(context: Context) {
        val device = context.createDeviceProtectedStorageContext()
        // Context.createCredentialProtectedStorageContext is hidden.
        val credential = Hidden.call(context, "createCredentialProtectedStorageContext") as? Context ?: return
        val old = File(credential.dataDir, "shared_prefs").listFiles().orEmpty()
        for (file in old) {
            val name = file.name.removeSuffix(".xml")
            if (file.name == name || File(device.dataDir, "shared_prefs/${file.name}").exists()) continue
            if (!device.moveSharedPreferencesFrom(credential, name)) Log.w("Settings", "Couldn't move $name")
        }
    }
}

/**
 * Settings is the phone's own settings app, so it grants itself the runtime permissions it asks
 * (phone state, location) instead of asking. Android does that by itself only for
 * persistent platform apps, which Settings isn't. Takes GRANT_RUNTIME_PERMISSIONS, which Settings holds by the platform signature.
 */
object OwnPermissions {
    fun grant(context: Context) {
        val pm = context.packageManager
        val requested = runCatching {
            pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        }.getOrNull().orEmpty()
        for (permission in requested) {
            if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) continue
            val info = runCatching { pm.getPermissionInfo(permission, 0) }.getOrNull() ?: continue
            if (info.protection != PermissionInfo.PROTECTION_DANGEROUS) continue
            Hidden.call(pm, "grantRuntimePermission", String::class.java to context.packageName,
                String::class.java to permission, UserHandle::class.java to Process.myUserHandle())
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                Log.w("Settings", "Couldn't grant itself $permission")
            }
        }
    }
}

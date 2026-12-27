package com.shomer.settings

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.util.Log

// ── Screen lock ─────────────────────────────────────────────────────────────────────────────

/** The screen lock PIN, through Android's lock service (hidden): set, change, remove. Changing or
 *  removing one needs the current PIN first, as Android requires. */
object Lock {
    private const val TAG = "Settings"
    private val NEEDED = listOf("ACCESS_KEYGUARD_SECURE_STORAGE", "CREATE_USERS", "STORAGE_INTERNAL")
    /** Where the phone lists one of these, Android 11 wipes the fingerprints or faces in the middle of a
     *  removal, still as the app that asked, and only takes that from its own system user. */
    private val READERS = listOf(PackageManager.FEATURE_FINGERPRINT, PackageManager.FEATURE_FACE)

    fun hasPin(context: Context) = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** UserHandle.getIdentifier is @SystemApi; a uid is user * 100000 + app. */
    private fun userId(): Int = Process.myUid() / 100_000

    private fun credential(pin: String?): Any? {
        val cls = Class.forName("com.android.internal.widget.LockscreenCredential")
        return if (pin == null) cls.getMethod("createNone").invoke(null)
        else cls.getMethod("createPin", CharSequence::class.java).invoke(null, pin)
    }

    /**
     * Sets [newPin] (null: no lock) where the current one is [oldPin] (null: none now).
     * Asks Android's lock service itself. LockPatternUtils.setLockCredential does more after the
     * lock is set (the password of an older kind of encryption, which this phone doesn't have) and
     * needs rights for it that Settings doesn't have, so it threw with the PIN already set.
     */
    fun setPin(context: Context, newPin: String?, oldPin: String?): Result = try {
        // Without one of these Android stops halfway, a removal even after it began: then don't start.
        NEEDED.firstOrNull { context.checkSelfPermission("android.permission.$it") != PackageManager.PERMISSION_GRANTED }
            ?.let { throw SecurityException("Settings has no permission $it") }
        // A PIN that can't be removed again is never set; changing one is fine.
        if (newPin == null || oldPin == null) READERS.firstOrNull { context.packageManager.hasSystemFeature(it) }
            ?.let { throw UnsupportedOperationException("the phone lists a reader: $it") }
        val utilsClass = Class.forName("com.android.internal.widget.LockPatternUtils")
        val utils = utilsClass.getConstructor(Context::class.java).newInstance(context)
        val service = checkNotNull(utilsClass.getMethod("getLockSettings").invoke(utils)) { "no lock service" }
        val credentialClass = Class.forName("com.android.internal.widget.LockscreenCredential")
        val set = Class.forName("com.android.internal.widget.ILockSettings")
            .getMethod("setLockCredential", credentialClass, credentialClass, Int::class.javaPrimitiveType)
        val taken = try {
            set.invoke(service, credential(newPin), credential(oldPin), userId()) as Boolean
        } catch (e: Exception) {
            // A removal that stops halfway leaves the lock on with a PIN the lock screen can't check any
            // more. Setting the same PIN again makes it whole.
            if (newPin == null && oldPin != null) try {
                val whole = set.invoke(service, credential(oldPin), credential(oldPin), userId())
                Log.w(TAG, "The removal stopped; the PIN was set again: $whole")
            } catch (again: Exception) {
                Log.w(TAG, "The removal stopped, and setting the PIN again too: ${details(again, listOf(oldPin))}")
            }
            throw e
        }
        if (taken) {
            // As Android's own Settings do: the lock screen's helpers look at the lock again.
            context.getSystemService("trust")?.let { Hidden.run(it, "reportEnabledTrustAgentsChanged", Hidden.INT to userId()) }
            Result.Done
        } else {
            Log.w(TAG, "Android refused the screen lock change without a reason; there was " + if (oldPin == null) "no PIN" else "a PIN")
            Result.Refused
        }
    } catch (e: Exception) {
        // Only the cleaned words and where it was: an error's own text is never logged unread.
        val cause = cause(e)
        Log.w(TAG, "Couldn't change the screen lock: ${details(e, listOfNotNull(newPin, oldPin))}\n" + cause.stackTrace.take(12).joinToString("\n") { "    at $it" })
        Result.Failed(why(e))
    }

    sealed class Result {
        object Done : Result()
        /** Android said no: the current PIN is wrong, or it gave no reason. */
        object Refused : Result()
        class Failed(val why: String) : Result()
    }

    private fun cause(e: Throwable): Throwable =
        generateSequence(e) { it.cause }.take(8).firstOrNull { it !is java.lang.reflect.InvocationTargetException } ?: e

    /** For the log: Android's own words, without the PINs. */
    internal fun details(e: Throwable, pins: List<String>): String {
        val cause = cause(e)
        val words = pins.filter { it.isNotEmpty() }.fold(cause.message.orEmpty()) { text, pin -> text.replace(pin, "(PIN)") }
        return cause.javaClass.simpleName + if (words.isEmpty()) "" else ": $words"
    }

    /** For the page: a few plain words that still tell one cause from another in a photo of the screen. */
    internal fun why(e: Throwable): String {
        val cause = cause(e)
        val words = cause.message.orEmpty()
        return when {
            cause is SecurityException && "permission" in words -> "a permission is missing"
            "factory reset" in words -> "the phone isn't set up yet"
            "lists a reader" in words -> "it lists a fingerprint reader"
            cause is ReflectiveOperationException -> "this Android is different"
            cause is IllegalStateException -> "the phone's lock part failed"
            else -> "error ${cause.javaClass.simpleName}"
        }
    }

    fun isValidPin(pin: String) = pin.length in 4..16 && pin.all { it in '0'..'9' }
}

class SecurityScreen : Screen("Security") {
    override fun rows(): List<Row> {
        val pin = Lock.hasPin(context)
        return buildList {
            add(header("Screen lock"))
            if (pin) {
                add(Row("Change the PIN", "the current one first") { askCurrent { old -> askNew(old) } })
                add(Row("Remove the PIN", "anyone can open the phone") {
                    askCurrent { old ->
                        say(when (val result = Lock.setPin(context, null, old)) {
                            Lock.Result.Done -> "no screen lock now"
                            Lock.Result.Refused -> "wrong PIN"
                            is Lock.Result.Failed -> "Android didn't remove the PIN: ${result.why}"
                        })
                    }
                })
            } else {
                add(Row("Set a PIN", "4 to 16 digits") { askNew(null) })
            }
            add(header("Privacy"))
            // No link to Android's own permission manager: it would let anyone take permissions
            // away from the filter or the MDM. An app's permissions are on its own page (Apps),
            // only for apps that aren't part of the phone (Protect).
            add(Row("App permissions", "Apps → an app → Permissions") { open(Screens.APPS) })
            val showPasswords = context.systemInt(Settings.System.TEXT_SHOW_PASSWORD, 1) == 1
            add(Row("Show passwords", if (showPasswords) "each letter briefly as typed" else "never", adjust = {
                save { Settings.System.putInt(context.contentResolver, Settings.System.TEXT_SHOW_PASSWORD, if (showPasswords) 0 else 1) }
            }))
        }
    }

    private fun askCurrent(then: (String) -> Unit) {
        host.ask(FieldRequest("The current PIN", FieldKind.PIN) { then(it) })
    }

    private fun askNew(old: String?) {
        host.ask(FieldRequest("New PIN, 4 to 16 digits", FieldKind.PIN) { first ->
            if (!Lock.isValidPin(first)) {
                say("a PIN is 4 to 16 digits")
                askNew(old)
            } else {
                host.ask(FieldRequest("The same PIN again", FieldKind.PIN) { second ->
                    when {
                        second != first -> {
                            say("the two PINs differ: once more")
                            askNew(old)
                        }
                        else -> say(when (val result = Lock.setPin(context, first, old)) {
                            Lock.Result.Done -> "PIN set"
                            Lock.Result.Refused -> if (old != null) "wrong current PIN" else "Android didn't take the PIN: it gave no reason"
                            is Lock.Result.Failed ->
                                // An error halfway can leave a lock: never say there is none.
                                if (old == null && Lock.hasPin(context)) "The PIN is set, but Android said ${result.why}"
                                else "Android didn't take the PIN: ${result.why}"
                        })
                    }
                })
            }
        })
    }
}

// ── Location ────────────────────────────────────────────────────────────────────────────────

class LocationScreen : Screen("Location") {
    override fun rows(): List<Row> {
        val lm = context.getSystemService(LocationManager::class.java)
        val on = lm?.isLocationEnabled == true
        return listOf(
            Row("Use location", onOff(on), adjust = {
                // LocationManager.setLocationEnabledForUser: @SystemApi.
                if (locked(android.os.UserManager.DISALLOW_CONFIG_LOCATION, android.os.UserManager.DISALLOW_SHARE_LOCATION)) return@Row
                if (lm == null || !Hidden.run(lm, "setLocationEnabledForUser", Hidden.BOOLEAN to !lm.isLocationEnabled, UserHandle::class.java to Process.myUserHandle())) {
                    say("Android didn't change it")
                }
            }),
            // No per-permission app list (Android's permission manager): it would let anyone stop
            // the MDM from knowing where the phone is. Each app's own page has its permissions.
            Row("App access", "Apps → an app → Permissions") { open(Screens.APPS) },
        )
    }
}

// ── Accessibility ───────────────────────────────────────────────────────────────────────────

class AccessibilityScreen : Screen("Accessibility") {
    override fun hint() = "←→ change · ‹ back"

    override fun rows(): List<Row> {
        val resolver = context.contentResolver
        val inversion = context.secureInt("accessibility_display_inversion_enabled", 0) == 1
        val highContrast = context.secureInt("high_text_contrast_enabled", 0) == 1
        val noAnimations = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val scale = Settings.System.getFloat(resolver, Settings.System.FONT_SCALE, 1.0f)
        return listOf(
            Row("Text size", "${(scale * 100).toInt()} % · Display has the same") { open(Screens.DISPLAY) },
            Row("High-contrast text", onOff(highContrast), adjust = {
                save { Settings.Secure.putInt(resolver, "high_text_contrast_enabled", if (highContrast) 0 else 1) }
            }),
            Row("Color inversion", onOff(inversion), adjust = {
                save { Settings.Secure.putInt(resolver, "accessibility_display_inversion_enabled", if (inversion) 0 else 1) }
            }),
            Row("Remove animations", onOff(noAnimations), adjust = {
                val value = if (noAnimations) 1f else 0f
                save {
                    listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.WINDOW_ANIMATION_SCALE)
                        .map { Settings.Global.putFloat(resolver, it, value) }.all { it }
                }
            }),
        ) + services()
    }

    /** Installed accessibility services (screen readers and such), each on or off. */
    private fun services(): List<Row> {
        val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java) ?: return emptyList()
        val installed = am.installedAccessibilityServiceList
        if (installed.isEmpty()) return emptyList()
        val resolver = context.contentResolver
        fun enabledServices() = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').filter { it.isNotEmpty() }.toSet()
        val enabled = enabledServices()
        return listOf(header("Services")) + installed.map { service ->
            val id = service.id
            val on = id in enabled
            Row(service.resolveInfo.loadLabel(context.packageManager).toString(), onOff(on), adjust = {
                if (am.installedAccessibilityServiceList.none { it.id == id }) {
                    say("That service is no longer available.")
                    return@Row
                }
                val current = enabledServices()
                val next = if (id in current) current - id else current + id
                if (!Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next.joinToString(":"))) {
                    say("Android didn't change the service list.")
                    return@Row
                }
                if (!Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, if (next.isEmpty()) 0 else 1)) {
                    say("Android changed the service list but didn't update accessibility status.")
                }
            })
        }
    }
}

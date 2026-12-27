package com.shomer.settings

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/**
 * The phone app's own call options (flip to answer, flip to end, recording, the answer key…),
 * read and written through the guarded provider DumberKit-Phone shares only with apps signed
 * with our key or allowed as priv-apps (com.shomer.phone.permission.CALL_SETTINGS).
 */
object CallOptions {
    const val PHONE = "com.shomer.phone"
    val URI: Uri = Uri.parse("content://com.shomer.phone.settings/options")

    const val FLIP_OPEN_ANSWER = "flip_open_answer"
    const val FLIP_CLOSE_END = "flip_close_end"
    const val OUTER_SCREEN_CALLER = "outer_screen_caller"
    const val SHOW_RECORD_BUTTON = "show_record_button"
    const val RECORD_EVERY_CALL = "record_every_call"
    const val ANSWER_WITH = "answer_with"
    const val DIALPAD_BEEPS = "dialpad_beeps"
    const val DIALPAD_VIBRATION = "dialpad_vibration"
    const val DISABLE_PROXIMITY_SENSOR = "disable_proximity_sensor"
    const val GROUP_SUBSEQUENT_CALLS = "group_subsequent_calls"
    const val OPEN_DIAL_PAD_AT_LAUNCH = "open_dial_pad_at_launch"

    /** flip_close_end values. */
    const val CLOSE_OFF = 0
    const val CLOSE_ALWAYS = 1
    const val CLOSE_NOT_SPEAKER = 2

    const val SPEED_DIAL = "com.shomer.phone.action.SPEED_DIAL_SETTINGS"

    /** Every option the phone app shares, or null when it isn't there (or won't share). */
    fun read(context: Context): Map<String, Int>? = runCatching {
        context.contentResolver.query(URI, arrayOf("key", "type", "value"), null, null, null)?.use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(2)) }
        }
    }.getOrNull()

    fun write(context: Context, key: String, value: Int): Boolean = runCatching {
        context.contentResolver.update(URI, ContentValues().apply { put(key, value) }, null, null) > 0
    }.getOrDefault(false)

    fun closeName(value: Int) = when (value) {
        CLOSE_OFF -> "off"
        CLOSE_ALWAYS -> "always"
        else -> "unless on speaker"
    }
}

/** The calling options Android's own phone service keeps: caller ID, call waiting, forwarding,
 *  voicemail. Their screens are the phone service's own (com.android.phone). */
object CallService {
    private const val PHONE_SERVICE = "com.android.phone"

    fun telephony(context: Context): TelephonyManager? = context.getSystemService(TelephonyManager::class.java)

    fun subId(context: Context): Int = SubscriptionManager.getDefaultVoiceSubscriptionId().let {
        if (it == SubscriptionManager.INVALID_SUBSCRIPTION_ID) SubscriptionManager.getDefaultSubscriptionId() else it
    }

    private fun page(context: Context, cls: String) = Intent().setComponent(ComponentName(PHONE_SERVICE, cls))
        .putExtra("com.android.phone.settings.SubscriptionInfoHelper.SubscriptionId", subId(context))
        .putExtra("android.telephony.extra.SUBSCRIPTION_INDEX", subId(context))

    /** Caller ID and call waiting (GSM). */
    fun additional(context: Context) = page(context, "com.android.phone.GsmUmtsAdditionalCallOptions")
    fun forwarding(context: Context) = page(context, "com.android.phone.GsmUmtsCallForwardOptions")
    fun voicemail(context: Context) = Intent(TelephonyManager.ACTION_CONFIGURE_VOICEMAIL)
    fun fdn(context: Context) = page(context, "com.android.phone.settings.fdn.FdnSetting")
    fun all() = Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)

    fun exists(context: Context, intent: Intent) = intent.resolveActivity(context.packageManager) != null

    fun voicemailNumber(context: Context): String? = runCatching { telephony(context)?.voiceMailNumber }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The SIMs in the phone (name, id). */
    fun sims(context: Context): List<Pair<String, Int>> = runCatching {
        context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            .map { "${it.displayName ?: "SIM"} (slot ${it.simSlotIndex + 1})" to it.subscriptionId }
    }.getOrDefault(emptyList())

    /** SubscriptionManager.setDefaultVoiceSubscriptionId, a system API on Android 11. */
    fun setCallSim(context: Context, subId: Int): Boolean {
        val sm = context.getSystemService(SubscriptionManager::class.java) ?: return false
        return Hidden.run(sm, "setDefaultVoiceSubscriptionId", Hidden.INT to subId) ||
            Hidden.run(sm, "setDefaultVoiceSubId", Hidden.INT to subId)
    }
}

class CallsScreen : Screen("Calls") {
    override fun subtitle() = "answering, recording, call options"

    override fun rows(): List<Row> = buildList {
        val options = CallOptions.read(context)
        if (options == null) {
            add(Row("Phone app options", "the Shomer phone app isn't sharing them"))
        } else {
            fun bool(key: String) = (options[key] ?: 0) != 0
            fun toggle(title: String, key: String, on: String = "on", off: String = "off") {
                if (key !in options) return
                val value = bool(key)
                add(Row(title, if (value) on else off, adjust = { put(key, if (value) 0 else 1) }))
            }
            add(header("The flip"))
            toggle("Open the flip to answer", CallOptions.FLIP_OPEN_ANSWER)
            options[CallOptions.FLIP_CLOSE_END]?.let { close ->
                add(Row("Close the flip to end a call", CallOptions.closeName(close)) {
                    choose("Closing the flip ends a call", listOf(
                        "Always" to { put(CallOptions.FLIP_CLOSE_END, CallOptions.CLOSE_ALWAYS) },
                        "Unless on speaker" to { put(CallOptions.FLIP_CLOSE_END, CallOptions.CLOSE_NOT_SPEAKER) },
                        "Never" to { put(CallOptions.FLIP_CLOSE_END, CallOptions.CLOSE_OFF) },
                    ))
                })
            }
            toggle("Caller on the outer screen", CallOptions.OUTER_SCREEN_CALLER)
            add(header("Answering"))
            options[CallOptions.ANSWER_WITH]?.let { with ->
                add(Row("Answer with", if (with == 1) "any key" else "the call key", adjust = { put(CallOptions.ANSWER_WITH, if (with == 1) 0 else 1) }))
            }
            add(header("Recording"))
            toggle("Record every call", CallOptions.RECORD_EVERY_CALL)
            toggle("Record button in calls", CallOptions.SHOW_RECORD_BUTTON, on = "shown", off = "hidden")
            add(header("Dialing"))
            add(Row("Speed dial", "numbers on keys 2 to 9") {
                start(Intent(CallOptions.SPEED_DIAL).setPackage(CallOptions.PHONE))
            })
            toggle("Keypad tones", CallOptions.DIALPAD_BEEPS)
            toggle("Keypad vibration", CallOptions.DIALPAD_VIBRATION)
            toggle("Open the keypad first", CallOptions.OPEN_DIAL_PAD_AT_LAUNCH, on = "yes", off = "no")
            toggle("Group calls from one number", CallOptions.GROUP_SUBSEQUENT_CALLS, on = "yes", off = "no")
            toggle("Screen off near the ear", CallOptions.DISABLE_PROXIMITY_SENSOR, on = "off", off = "on")
        }
        val tones = context.systemInt("dtmf_tone_type", 0)
        add(Row("Tone length", if (tones == 1) "long" else "normal", adjust = {
            save { Settings.System.putInt(context.contentResolver, "dtmf_tone_type", if (tones == 1) 0 else 1) }
        }))

        add(header("Ringing"))
        add(Row("Ringtone and volume", Sound.summary(context)) { open(Screens.SOUND) })
        val vibrate = context.systemInt("vibrate_when_ringing", 0) == 1
        add(Row("Vibrate when ringing", onOff(vibrate), adjust = {
            save { Settings.System.putInt(context.contentResolver, "vibrate_when_ringing", if (vibrate) 0 else 1) }
        }))

        add(header("From your carrier"))
        val sims = CallService.sims(context)
        if (sims.size > 1) {
            val current = CallService.subId(context)
            add(Row("SIM for calls", sims.firstOrNull { it.second == current }?.first ?: "ask") {
                choose("Calls go out on", sims.map { (name, id) ->
                    name to {
                        if (CallService.sims(context).none { it.second == id }) say("That SIM is no longer available.")
                        else if (!CallService.setCallSim(context, id)) say("Android didn't change it.")
                        refresh()
                    }
                })
            })
        }
        add(Row("Caller ID and call waiting", "") { start(CallService.additional(context)) })
        add(Row("Call forwarding", "") { start(CallService.forwarding(context)) })
        add(Row("Voicemail", CallService.voicemailNumber(context) ?: "number not set") { start(CallService.voicemail(context)) })
        add(Row("Fixed dialing numbers", "only call numbers on a list") { start(CallService.fdn(context)) })
        add(Row("More carrier options", "") { start(CallService.all()) })
    }

    private fun put(key: String, value: Int) {
        if (!CallOptions.write(context, key, value)) say("The phone app didn't take it.")
        refresh()
    }
}

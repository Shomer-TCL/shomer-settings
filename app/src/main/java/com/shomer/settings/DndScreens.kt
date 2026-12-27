package com.shomer.settings

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.NotificationManager.Policy
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import java.util.Calendar

/**
 * Do not disturb, all of it: on and off (for how long), who and what may still get through
 * (calls, repeat callers, messages, conversations, alarms, media, touch sounds, reminders,
 * events), what silenced notifications still show, and schedules that turn it on by themselves.
 * Settings holds MANAGE_NOTIFICATIONS, so the policy calls need no access grant.
 */
object Dnd {
    /** Settings.Global.ZEN_MODE values. */
    const val OFF = 0
    const val PRIORITY = 1
    const val SILENCE = 2
    const val ALARMS = 3

    /** Senders: Policy.PRIORITY_SENDERS_* , and NONE when the category is off. */
    const val ANYONE = Policy.PRIORITY_SENDERS_ANY
    const val CONTACTS = Policy.PRIORITY_SENDERS_CONTACTS
    const val STARRED = Policy.PRIORITY_SENDERS_STARRED
    const val NONE = -1

    /** Policy.CONVERSATION_SENDERS_* (Android 11). */
    const val CONVERSATIONS_ANY = 1
    const val CONVERSATIONS_IMPORTANT = 2
    const val CONVERSATIONS_NONE = 3

    /** Policy.SUPPRESSED_EFFECT_*: pop-ups and lights, and everything (status bar, list, badges). */
    const val HIDE_POPUPS = 4 or 8 or 16 or 128
    const val HIDE_ALL = HIDE_POPUPS or 32 or 64 or 256

    const val MODE = "zen_mode"
    const val DURATION = "zen_duration"
    const val ASK = -1
    const val UNTIL_OFF = 0

    fun nm(context: Context): NotificationManager? = context.getSystemService(NotificationManager::class.java)

    fun mode(context: Context) = context.globalInt(MODE, OFF)

    fun modeName(mode: Int) = when (mode) {
        PRIORITY -> "priority only"
        ALARMS -> "alarms only"
        SILENCE -> "total silence"
        else -> "off"
    }

    fun policy(context: Context): Policy? = runCatching { nm(context)?.notificationPolicy }.getOrNull()

    fun has(policy: Policy, category: Int) = policy.priorityCategories and category != 0

    fun calls(policy: Policy) = if (has(policy, Policy.PRIORITY_CATEGORY_CALLS)) policy.priorityCallSenders else NONE
    fun messages(policy: Policy) = if (has(policy, Policy.PRIORITY_CATEGORY_MESSAGES)) policy.priorityMessageSenders else NONE
    fun conversations(policy: Policy): Int =
        (runCatching { Policy::class.java.getField("priorityConversationSenders").getInt(policy) }.getOrNull() ?: CONVERSATIONS_NONE)
            .let { if (has(policy, 256)) it else CONVERSATIONS_NONE }

    fun sendersName(senders: Int) = when (senders) {
        ANYONE -> "anyone"
        CONTACTS -> "contacts"
        STARRED -> "starred contacts"
        else -> "no one"
    }

    fun conversationsName(value: Int) = when (value) {
        CONVERSATIONS_ANY -> "all conversations"
        CONVERSATIONS_IMPORTANT -> "important ones"
        else -> "none"
    }

    /** Writes a new policy: [categories] and the senders, keeping what isn't given. */
    fun write(
        context: Context,
        categories: Int? = null,
        calls: Int? = null,
        messages: Int? = null,
        conversations: Int? = null,
        effects: Int? = null,
    ): Boolean {
        val nm = nm(context) ?: return false
        val now = policy(context) ?: return false
        var cats = categories ?: now.priorityCategories
        val callSenders = when (calls) {
            null -> now.priorityCallSenders
            NONE -> { cats = cats and Policy.PRIORITY_CATEGORY_CALLS.inv(); now.priorityCallSenders }
            else -> { cats = cats or Policy.PRIORITY_CATEGORY_CALLS; calls }
        }
        val messageSenders = when (messages) {
            null -> now.priorityMessageSenders
            NONE -> { cats = cats and Policy.PRIORITY_CATEGORY_MESSAGES.inv(); now.priorityMessageSenders }
            else -> { cats = cats or Policy.PRIORITY_CATEGORY_MESSAGES; messages }
        }
        val conv = when (conversations) {
            null -> conversations(now).let { if (it == CONVERSATIONS_NONE) CONVERSATIONS_IMPORTANT else it }
            CONVERSATIONS_NONE -> { cats = cats and 256.inv(); CONVERSATIONS_NONE }
            else -> { cats = cats or 256; conversations }
        }
        val visual = effects ?: now.suppressedVisualEffects
        return runCatching {
            nm.notificationPolicy = Policy(cats, callSenders, messageSenders, visual, conv)
        }.isSuccess
    }

    fun toggleCategory(context: Context, category: Int): Boolean {
        val now = policy(context) ?: return false
        return write(context, categories = now.priorityCategories xor category)
    }

    /** NotificationManager.setZenMode(mode, conditionId, reason), hidden; [minutes] > 0 ends it then. */
    fun turnOn(context: Context, mode: Int, minutes: Int): Boolean {
        val nm = nm(context) ?: return false
        val condition = if (minutes > 0) countdown(System.currentTimeMillis() + minutes * 60_000L) else null
        return Hidden.run(nm, "setZenMode", Hidden.INT to mode, Uri::class.java to condition, String::class.java to "Settings")
    }

    fun turnOff(context: Context): Boolean {
        val nm = nm(context) ?: return false
        return Hidden.run(nm, "setZenMode", Hidden.INT to OFF, Uri::class.java to null, String::class.java to "Settings")
    }

    /** ZenModeConfig.toCountdownConditionId: condition://android/countdown/<end ms>. */
    fun countdown(endMs: Long): Uri = Uri.Builder().scheme("condition").authority("android").appendPath("countdown").appendPath(endMs.toString()).build()

    /** When the Do-not-disturb turned on by hand ends (a countdown), or null (until turned off). */
    fun endsAt(context: Context): Long? = runCatching {
        val config = Hidden.call(nm(context) ?: return null, "getZenModeConfig") ?: return null
        val manual = config.javaClass.getField("manualRule").get(config) ?: return null
        val id = manual.javaClass.getField("conditionId").get(manual) as? Uri ?: return null
        if (id.scheme == "condition" && id.authority == "android" && id.pathSegments.firstOrNull() == "countdown") id.pathSegments.getOrNull(1)?.toLongOrNull() else null
    }.getOrNull()

    fun duration(context: Context) = context.secureInt(DURATION, UNTIL_OFF)

    fun durationName(minutes: Int) = when {
        minutes == ASK -> "ask each time"
        minutes <= UNTIL_OFF -> "until you turn it off"
        minutes < 60 -> "$minutes minutes"
        minutes == 60 -> "1 hour"
        else -> "${minutes / 60} hours"
    }

    fun summary(context: Context): String {
        val mode = mode(context)
        if (mode == OFF) return "off"
        val end = endsAt(context)
        return if (end != null) "on until ${time(context, end)}" else "on"
    }

    fun time(context: Context, ms: Long): String = DateTime.format(Clock.pattern(context), ms)

    // ── Schedules (automatic rules the system's schedule provider runs) ──

    /** The system's own schedule provider and its condition id (ZenModeConfig.toScheduleConditionId). */
    val SCHEDULE_PROVIDER = ComponentName("android", "com.android.server.notification.ScheduleConditionProvider")

    data class Schedule(val days: Set<Int>, val start: Int, val end: Int, val endAtAlarm: Boolean) {
        /** Minutes after midnight. */
        fun uri(): Uri = Uri.Builder().scheme("condition").authority("android").appendPath("schedule")
            .appendQueryParameter("days", days.sorted().joinToString("."))
            .appendQueryParameter("start", "${start / 60}.${start % 60}")
            .appendQueryParameter("end", "${end / 60}.${end % 60}")
            .appendQueryParameter("exitAtAlarm", endAtAlarm.toString())
            .build()

        companion object {
            fun parse(uri: Uri?): Schedule? {
                if (uri == null || uri.scheme != "condition" || uri.authority != "android" ||
                    uri.pathSegments != listOf("schedule")
                ) return null
                fun minutes(text: String?): Int? {
                    val parts = text?.split(".") ?: return null
                    if (parts.size != 2) return null
                    val h = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
                    val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
                    return h * 60 + m
                }
                val days = uri.getQueryParameter("days").orEmpty().split(".").mapNotNull { it.toIntOrNull() }.filter { it in 1..7 }.toSet()
                return Schedule(days, minutes(uri.getQueryParameter("start")) ?: return null, minutes(uri.getQueryParameter("end")) ?: return null,
                    uri.getQueryParameter("exitAtAlarm")?.toBoolean() ?: false)
            }
        }
    }

    fun rules(context: Context): Map<String, AutomaticZenRule> = runCatching { nm(context)?.automaticZenRules.orEmpty() }.getOrDefault(emptyMap())

    /** Android's own rule for calendar events: there on every phone, off until something turns it on. */
    fun isEvents(rule: AutomaticZenRule) =
        rule.conditionId?.let { it.authority == "android" && it.pathSegments.firstOrNull() == "event" } == true

    /** A schedule the system runs, which these Settings may change or delete; other apps' rules are only shown. */
    fun ours(context: Context, rule: AutomaticZenRule) =
        rule.owner == SCHEDULE_PROVIDER || rule.configurationActivity?.packageName == context.packageName

    /**
     * Before 0.1.3 a schedule was added with a configuration activity. Android takes such a rule as
     * one its app switches by itself and never starts it (ZenModeConditions.evaluateRule), so those
     * schedules never came on. This puts the same schedule back without it.
     */
    fun repair(context: Context) {
        for ((id, rule) in rules(context)) {
            if (rule.owner != SCHEDULE_PROVIDER || rule.configurationActivity?.packageName != context.packageName) continue
            val added = runCatching {
                nm(context)?.addAutomaticZenRule(AutomaticZenRule(
                    rule.name, SCHEDULE_PROVIDER, null, rule.conditionId, rule.zenPolicy, rule.interruptionFilter, rule.isEnabled,
                ))
            }.getOrNull()
            if (added != null) remove(context, id)
        }
    }

    fun addSchedule(context: Context, name: String, schedule: Schedule): String? = runCatching {
        val rule = AutomaticZenRule(
            // no configuration activity: with one, Android leaves the switching to the app (see repair)
            name, SCHEDULE_PROVIDER, null, schedule.uri(), null,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY, true,
        )
        nm(context)?.addAutomaticZenRule(rule)
    }.getOrNull()

    fun update(context: Context, id: String, change: (AutomaticZenRule) -> Boolean): Boolean = runCatching {
        val nm = nm(context) ?: return false
        val rule = nm.getAutomaticZenRule(id) ?: return false
        if (!ours(context, rule)) return false
        if (!change(rule)) return false
        nm.updateAutomaticZenRule(id, rule)
    }.getOrDefault(false)

    fun remove(context: Context, id: String): Boolean = runCatching {
        val nm = nm(context) ?: return false
        val rule = nm.getAutomaticZenRule(id) ?: return false
        ours(context, rule) && nm.removeAutomaticZenRule(id)
    }.getOrDefault(false)

    val DAY_NAMES = mapOf(
        Calendar.SUNDAY to "Sun", Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue", Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu", Calendar.FRIDAY to "Fri", Calendar.SATURDAY to "Sat",
    )

    fun daysText(days: Set<Int>): String = when {
        days.size == 7 -> "every day"
        days.isEmpty() -> "no days"
        days == setOf(2, 3, 4, 5, 6) -> "weekdays"
        days == setOf(1, 2, 3, 4, 5) -> "Sun to Thu"
        else -> (1..7).filter { it in days }.joinToString(" ") { DAY_NAMES.getValue(it) }
    }

    fun clock(context: Context, minutes: Int): String = Clock.text(context, minutes)

    fun scheduleText(context: Context, s: Schedule) = "${daysText(s.days)}, ${clock(context, s.start)} to ${clock(context, s.end)}"

    /** The starred contacts (they may always call or message when "starred" is chosen). */
    fun starred(context: Context): List<String> = runCatching {
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            "${ContactsContract.Contacts.STARRED}=1", null, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        )?.use { c -> buildList { while (c.moveToNext()) add(c.getString(0).orEmpty()) } }.orEmpty()
    }.getOrElse { emptyList() }
}

/** A page that shows Do not disturb: Android takes a change of it a moment after it is asked, so the rows are read again then. */
abstract class DndStateScreen(title: String) : Screen(title) {
    private var watch: ContentObserver? = null

    override fun onShow() {
        if (watch != null) return
        watch = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }.also { context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Dnd.MODE), false, it) }
    }

    override fun onHide() {
        watch?.let { context.contentResolver.unregisterContentObserver(it) }
        watch = null
    }
}

class DndScreen : DndStateScreen("Do not disturb") {
    override fun subtitle() = "silence the phone, with exceptions"

    override fun rows(): List<Row> = buildList {
        val mode = Dnd.mode(context)
        val policy = Dnd.policy(context)
        add(Row("Do not disturb", Dnd.summary(context)) { toggle(mode) })
        add(Row("When it's on", Dnd.modeName(if (mode == Dnd.OFF) Dnd.PRIORITY else mode)) {
            choose("When it's on", listOf(
                "Priority only: the exceptions below" to { if (!Dnd.turnOn(context, Dnd.PRIORITY, 0)) say("Android didn't change it.") },
                "Alarms only" to { if (!Dnd.turnOn(context, Dnd.ALARMS, 0)) say("Android didn't change it.") },
                "Total silence" to { if (!Dnd.turnOn(context, Dnd.SILENCE, 0)) say("Android didn't change it.") },
            ))
        })
        val duration = Dnd.duration(context)
        add(Row("For how long", Dnd.durationName(duration)) {
            choose("Turned on by hand, it lasts", listOf(
                "Until I turn it off" to { putDuration(Dnd.UNTIL_OFF) },
                "1 hour" to { putDuration(60) },
                "2 hours" to { putDuration(120) },
                "4 hours" to { putDuration(240) },
                "8 hours" to { putDuration(480) },
                "Ask each time" to { putDuration(Dnd.ASK) },
            ))
        })
        if (policy == null) {
            add(Row("Exceptions", "Android didn't share them"))
        } else {
            add(header("Who can still reach you"))
            add(Row("Calls from", Dnd.sendersName(Dnd.calls(policy))) { sendersChoice("Calls from") { Dnd.write(context, calls = it) } })
            val repeat = Dnd.has(policy, Policy.PRIORITY_CATEGORY_REPEAT_CALLERS)
            add(Row("Repeat callers", if (repeat) "a second call within 15 min rings" else "off", adjust = { cat(Policy.PRIORITY_CATEGORY_REPEAT_CALLERS) }))
            add(Row("Messages from", Dnd.sendersName(Dnd.messages(policy))) { sendersChoice("Messages from") { Dnd.write(context, messages = it) } })
            add(Row("Conversations", Dnd.conversationsName(Dnd.conversations(policy))) {
                choose("Conversations", listOf(
                    "All conversations" to { done(Dnd.write(context, conversations = Dnd.CONVERSATIONS_ANY)) },
                    "Important ones" to { done(Dnd.write(context, conversations = Dnd.CONVERSATIONS_IMPORTANT)) },
                    "None" to { done(Dnd.write(context, conversations = Dnd.CONVERSATIONS_NONE)) },
                ))
            })
            val starred = Dnd.starred(context)
            add(Row("Starred contacts", if (starred.isEmpty()) "none starred" else "${starred.size}: ${starred.take(3).joinToString(", ")}") { open(Screens.DND_STARRED) })
            add(header("Sounds that still play"))
            add(category(policy, "Alarms", Policy.PRIORITY_CATEGORY_ALARMS))
            add(category(policy, "Media (music, videos)", Policy.PRIORITY_CATEGORY_MEDIA))
            add(category(policy, "Touch and keypad sounds", Policy.PRIORITY_CATEGORY_SYSTEM))
            add(category(policy, "Reminders", Policy.PRIORITY_CATEGORY_REMINDERS))
            add(category(policy, "Calendar events", Policy.PRIORITY_CATEGORY_EVENTS))
            add(header("Silenced notifications"))
            val effects = policy.suppressedVisualEffects
            add(Row("They show", when {
                effects and Dnd.HIDE_ALL == Dnd.HIDE_ALL -> "not at all"
                effects and Dnd.HIDE_POPUPS == Dnd.HIDE_POPUPS -> "in the list only, no pop-ups"
                else -> "as usual, without sound"
            }) {
                choose("Silenced notifications", listOf(
                    "As usual, without sound" to { done(Dnd.write(context, effects = 0)) },
                    "In the list only, no pop-ups or light" to { done(Dnd.write(context, effects = Dnd.HIDE_POPUPS)) },
                    "Not at all" to { done(Dnd.write(context, effects = Dnd.HIDE_ALL)) },
                ))
            })
        }
        add(header("Schedules"))
        val rules = Dnd.rules(context)
        rules.entries.sortedBy { it.value.name }.forEach { (id, rule) ->
            val schedule = Dnd.Schedule.parse(rule.conditionId)
            val what = schedule?.let { Dnd.scheduleText(context, it) }
                ?: if (Dnd.isEvents(rule)) "during calendar events" else "set by another app"
            add(Row(rule.name ?: "Schedule", "${if (rule.isEnabled) "on" else "off"} · $what") {
                if (Dnd.ours(context, rule) && schedule != null) open(Screens.DND_RULE, id)
                else say(if (Dnd.isEvents(rule)) "This one is Android's own and can't be changed here." else "Only the app that made it can change it.")
            })
        }
        add(Row("Add a schedule", "nights, Shabbos, meetings…") {
            host.ask(FieldRequest("Schedule name", FieldKind.TEXT, "Night") { name ->
                val id = Dnd.addSchedule(context, name.trim().ifEmpty { "Schedule" }, Dnd.Schedule((1..7).toSet(), 22 * 60, 7 * 60, true))
                if (id == null) say("Android didn't add it.") else open(Screens.DND_RULE, id)
            })
        })
    }

    private fun toggle(mode: Int) {
        if (mode != Dnd.OFF) {
            if (!Dnd.turnOff(context)) say("Android didn't turn it off.")
            return refresh()
        }
        val duration = Dnd.duration(context)
        if (duration == Dnd.ASK) {
            choose("Turn on for", listOf(
                "Until I turn it off" to { on(0) },
                "1 hour" to { on(60) },
                "2 hours" to { on(120) },
                "4 hours" to { on(240) },
                "8 hours" to { on(480) },
            ))
        } else {
            on(duration)
        }
    }

    private fun on(minutes: Int) {
        if (!Dnd.turnOn(context, Dnd.PRIORITY, minutes)) say("Android didn't turn it on.")
        refresh()
    }

    private fun putDuration(minutes: Int) {
        save { Settings.Secure.putInt(context.contentResolver, Dnd.DURATION, minutes) }
        refresh()
    }

    private fun sendersChoice(question: String, write: (Int) -> Boolean) {
        choose(question, listOf(
            "Anyone" to { done(write(Dnd.ANYONE)) },
            "Contacts" to { done(write(Dnd.CONTACTS)) },
            "Starred contacts" to { done(write(Dnd.STARRED)) },
            "No one" to { done(write(Dnd.NONE)) },
        ))
    }

    private fun category(policy: Policy, title: String, category: Int) =
        Row(title, onOff(Dnd.has(policy, category)), adjust = { cat(category) })

    private fun cat(category: Int) = done(Dnd.toggleCategory(context, category))

    private fun done(ok: Boolean) {
        if (!ok) say("Android didn't change it.")
        refresh()
    }
}

/** One schedule: its name, days, start, end, and whether an alarm ends it. */
class DndRuleScreen(private val id: String) : Screen("Schedule") {
    override fun rows(): List<Row> {
        val rule = Dnd.nm(context)?.getAutomaticZenRule(id) ?: return listOf(Row("This schedule is gone"))
        val schedule = Dnd.Schedule.parse(rule.conditionId) ?: return listOf(Row(rule.name ?: "Schedule", "set by another app"))
        fun put(change: (Dnd.Schedule) -> Dnd.Schedule) {
            val ok = Dnd.update(context, id) { current ->
                val latest = Dnd.Schedule.parse(current.conditionId) ?: return@update false
                current.conditionId = change(latest).uri()
                true
            }
            if (!ok) say("Android didn't change it.")
        }
        return buildList {
            add(Row("Name", rule.name.orEmpty()) {
                host.ask(FieldRequest("Name", FieldKind.TEXT, rule.name.orEmpty()) { name ->
                    if (name.isNotBlank() && !Dnd.update(context, id) { it.name = name.trim(); true }) say("Android didn't change it.")
                })
            })
            add(Row("On", onOff(rule.isEnabled), adjust = { if (!Dnd.update(context, id) { it.isEnabled = !it.isEnabled; true }) say("Android didn't change it.") }))
            add(Row("Starts", Dnd.clock(context, schedule.start), adjust = { d -> put { it.copy(start = (it.start + d * 15 + 1440) % 1440) } }, ok = { Clock.ask(host, "Starts") { m -> put { it.copy(start = m) } } }))
            add(Row("Ends", Dnd.clock(context, schedule.end) + if (schedule.end <= schedule.start) " next day" else "", adjust = { d -> put { it.copy(end = (it.end + d * 15 + 1440) % 1440) } }, ok = { Clock.ask(host, "Ends") { m -> put { it.copy(end = m) } } }))
            add(Row("An alarm ends it", onOff(schedule.endAtAlarm), adjust = { put { it.copy(endAtAlarm = !it.endAtAlarm) } }))
            add(header("Days"))
            for (day in 1..7) {
                val on = day in schedule.days
                add(Row(java.text.DateFormatSymbols.getInstance().weekdays[day], onOff(on), adjust = {
                    put { it.copy(days = if (day in it.days) it.days - day else it.days + day) }
                }))
            }
            add(Row("Delete this schedule", "") {
                if (Dnd.remove(context, id)) host.close() else say("Android didn't delete it.")
            })
        }
    }
}

/** The starred contacts, who may get through when "starred contacts" is chosen. */
class DndStarredScreen : Screen("Starred contacts") {
    override fun subtitle() = "star a contact in Contacts to add one"

    override fun rows(): List<Row> {
        val names = Dnd.starred(context)
        if (names.isEmpty()) return listOf(Row("No starred contacts", "open a contact in Contacts and star it"))
        return names.map { Row(it) }
    }
}

package com.shomer.settings

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Process
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.text.format.Formatter
import java.util.Calendar

// ── Data usage ──────────────────────────────────────────────────────────────────────────────

/**
 * How much data the phone used this month (mobile and Wi-Fi), the apps that used most, and Data
 * saver. Read through NetworkStatsManager (READ_NETWORK_USAGE_HISTORY, a priv-app permission);
 * Data saver is NetworkPolicyManager.setRestrictBackground, hidden on Android 11.
 */
object DataUsage {
    private const val PREFS = "data_usage"
    private const val CYCLE_DAY = "cycle_day"

    fun cycleDay(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(CYCLE_DAY, 1).coerceIn(1, 28)

    fun setCycleDay(context: Context, day: Int) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(CYCLE_DAY, day.coerceIn(1, 28)).apply()

    /** Start of the current month of use (the day it starts on, at midnight), in millis. */
    fun cycleStart(day: Int, now: Calendar = Calendar.getInstance()): Long {
        val start = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            set(Calendar.DAY_OF_MONTH, day)
        }
        if (start.timeInMillis > now.timeInMillis) start.add(Calendar.MONTH, -1)
        return start.timeInMillis
    }

    private fun stats(context: Context) = context.getSystemService(NetworkStatsManager::class.java)

    /** The SIM's subscriber id (null: every mobile network), which the mobile totals are kept by. */
    // The subscriber id only keys the phone's own usage totals; it never leaves the phone.
    @android.annotation.SuppressLint("HardwareIds")
    private fun subscriber(context: Context): String? =
        runCatching { @Suppress("DEPRECATION") Network.telephony(context)?.subscriberId }.getOrNull()

    private fun type(mobile: Boolean) = if (mobile) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI

    /** Bytes used on mobile (or Wi-Fi) since the month started, or null when Android won't say. */
    fun total(context: Context, mobile: Boolean): Long? = runCatching {
        val bucket = stats(context)?.querySummaryForDevice(type(mobile), if (mobile) subscriber(context) else null,
            cycleStart(cycleDay(context)), System.currentTimeMillis()) ?: return null
        bucket.rxBytes + bucket.txBytes
    }.getOrNull()

    /** Bytes per app uid since the month started, most first. */
    fun byApp(context: Context, mobile: Boolean): List<Pair<Int, Long>> = runCatching {
        val manager = stats(context) ?: return emptyList()
        val totals = HashMap<Int, Long>()
        manager.querySummary(type(mobile), if (mobile) subscriber(context) else null,
            cycleStart(cycleDay(context)), System.currentTimeMillis()).use { stats ->
            val bucket = NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                totals[bucket.uid] = (totals[bucket.uid] ?: 0L) + bucket.rxBytes + bucket.txBytes
            }
        }
        totals.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key to it.value }
    }.getOrDefault(emptyList())

    fun size(context: Context, bytes: Long?) = bytes?.let { Formatter.formatShortFileSize(context, it) } ?: "unknown"

    fun summary(context: Context): String {
        val mobile = total(context, mobile = true) ?: return ""
        return "${size(context, mobile)} mobile this month"
    }

    private fun policy(context: Context): Any? = context.getSystemService("netpolicy")

    fun saverOn(context: Context): Boolean =
        (policy(context)?.let { Hidden.call(it, "getRestrictBackground") } as? Boolean) ?: false

    fun setSaver(context: Context, on: Boolean): Boolean =
        policy(context)?.let { Hidden.run(it, "setRestrictBackground", Hidden.BOOLEAN to on) } ?: false

    /** A name for an app uid (system ones get a plain word). */
    fun appName(context: Context, uid: Int): String = when {
        uid == Process.SYSTEM_UID || uid == 0 -> "Android system"
        uid == -5 -> "Hotspot and tethering"   // NetworkStats.UID_TETHERING
        uid == -4 -> "Removed apps"            // NetworkStats.UID_REMOVED
        else -> {
            val pm = context.packageManager
            val packages = pm.getPackagesForUid(uid).orEmpty()
            packages.firstNotNullOfOrNull { name ->
                runCatching { pm.getApplicationInfo(name, 0).loadLabel(pm).toString() }.getOrNull()
            } ?: packages.firstOrNull() ?: "app $uid"
        }
    }
}

class DataUsageScreen : Screen("Data usage") {
    private var mobile = true
    private var policy: StorePolicy? = null
    private var policyLoads = 0
    private var observer: android.database.ContentObserver? = null
    private var active = false

    override fun onShow() {
        active = true
        observer = StoreControls.observe(context) { if (active) loadPolicy() }
        loadPolicy()
    }

    override fun onHide() {
        active = false
        StoreControls.unobserve(context, observer)
        observer = null
        policyLoads++
        policy = null
    }

    private fun loadPolicy() {
        val load = ++policyLoads
        val app = context.applicationContext
        val main = android.os.Handler(app.mainLooper)
        policy = null
        refresh()
        Thread({
            val read = StoreControls.read(app)
            main.post {
                if (load != policyLoads) return@post
                policy = read
                refresh()
            }
        }, "settings-usage-policy").start()
    }

    override fun subtitle() = "since day ${DataUsage.cycleDay(context)} of the month"
    override fun hint() = "←→ change · ok open · ‹ back"

    override fun rows(): List<Row> = buildList {
        add(Row("Mobile data", DataUsage.size(context, DataUsage.total(context, true))))
        add(Row("Wi-Fi", DataUsage.size(context, DataUsage.total(context, false))))
        val saver = DataUsage.saverOn(context)
        add(Row("Data saver", if (saver) "on: apps in the background can't use mobile data" else "off", adjust = {
            if (!locked(android.os.UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS) && !DataUsage.setSaver(context, !saver)) say("Android didn't change Data saver")
        }))
        val day = DataUsage.cycleDay(context)
        add(Row("Month starts on day", "$day", adjust = { direction ->
            DataUsage.setCycleDay(context, ((day - 1 + direction + 28) % 28) + 1)
        }))
        add(Row("Show apps by", if (mobile) "mobile data" else "Wi-Fi", adjust = { mobile = !mobile }))
        add(header(if (mobile) "Apps on mobile data" else "Apps on Wi-Fi"))
        val read = policy
        if (read == null) {
            add(Row("Checking app availability…"))
            return@buildList
        }
        val blocked = read.lastKnownBlocked()
        if (read is StorePolicy.Unavailable) add(Row("App availability unavailable", "OK to retry") { loadPolicy() })
        val pm = context.packageManager
        val apps = DataUsage.byApp(context, mobile).mapNotNull { (uid, bytes) ->
            // A shared UID can name more than one app. Hide the entire row if any is restricted.
            val packages = runCatching { pm.getPackagesForUid(uid).orEmpty().toList() }.getOrNull()
                ?: return@mapNotNull null
            if (packages.any { it in blocked }) null else Triple(uid, bytes, packages.singleOrNull())
        }.take(30)
        if (apps.isEmpty() && read !is StorePolicy.Unavailable) add(Row("Nothing used yet"))
        apps.forEach { (uid, bytes, packageName) ->
            add(Row(DataUsage.appName(context, uid), DataUsage.size(context, bytes)) {
                if (packageName != null && packageName !in StoreControls.lastKnownBlocked()) open(Screens.APP, packageName)
            })
        }
    }
}

// ── SIM cards ───────────────────────────────────────────────────────────────────────────────

/** The SIMs in the phone, which one data, calls and texts use. */
object Sims {
    fun manager(context: Context): SubscriptionManager? = context.getSystemService(SubscriptionManager::class.java)

    fun list(context: Context): List<SubscriptionInfo> =
        runCatching { manager(context)?.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())

    fun summary(context: Context): String = when (val sims = list(context)) {
        emptyList<SubscriptionInfo>() -> "no SIM"
        else -> sims.joinToString(", ") { name(it) }
    }

    fun name(info: SubscriptionInfo) = (info.displayName?.toString() ?: info.carrierName?.toString()).orEmpty().ifEmpty { "SIM ${info.simSlotIndex + 1}" }

    @Suppress("DEPRECATION")
    fun number(context: Context, info: SubscriptionInfo): String =
        runCatching { info.number }.getOrNull().orEmpty().ifEmpty { "number not on the SIM" }

    fun setDataSim(context: Context, id: Int): Boolean {
        val sm = manager(context) ?: return false
        return Hidden.run(sm, "setDefaultDataSubId", Hidden.INT to id)
    }

    fun setSmsSim(context: Context, id: Int): Boolean {
        val sm = manager(context) ?: return false
        return Hidden.run(sm, "setDefaultSmsSubId", Hidden.INT to id)
    }

    fun rename(context: Context, info: SubscriptionInfo, name: String): Boolean {
        val sm = manager(context) ?: return false
        // setDisplayName returns the rows changed (an Int), so call() is right here.
        return (Hidden.call(sm, "setDisplayName", String::class.java to name, Hidden.INT to info.subscriptionId) as? Int ?: 0) > 0
    }
}

class SimsScreen : Screen("SIM cards") {
    private fun activeSim(original: SubscriptionInfo): SubscriptionInfo? = Sims.list(context).firstOrNull {
        it.subscriptionId == original.subscriptionId && it.simSlotIndex == original.simSlotIndex
    }

    override fun rows(): List<Row> = buildList {
        val sims = Sims.list(context)
        if (sims.isEmpty()) {
            add(Row("No SIM card", "put one in to use mobile data and calls"))
            return@buildList
        }
        sims.forEach { info ->
            add(header("SIM ${info.simSlotIndex + 1}"))
            add(Row("Name", Sims.name(info)) {
                host.ask(FieldRequest("Name for this SIM", FieldKind.TEXT, Sims.name(info)) { name ->
                    if (name.isBlank()) return@FieldRequest
                    val active = activeSim(info)
                    if (active == null) say("That SIM is no longer available.")
                    else if (!Sims.rename(context, active, name.trim())) say("Android didn't rename it")
                })
            })
            add(Row("Carrier", info.carrierName?.toString().orEmpty().ifEmpty { "unknown" }))
            add(Row("Phone number", Sims.number(context, info)))
        }
        if (sims.size > 1) {
            add(header("Which SIM for"))
            fun pick(title: String, current: Int, set: (Int) -> Boolean) = Row(title,
                sims.firstOrNull { it.subscriptionId == current }?.let { Sims.name(it) } ?: "ask each time") {
                if (locked(android.os.UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)) return@Row
                choose(title, sims.map { info ->
                    Sims.name(info) to {
                        if (!locked(android.os.UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)) {
                            val active = activeSim(info)
                            if (active == null) say("That SIM is no longer available.")
                            else if (!set(active.subscriptionId)) say("Android didn't change it")
                        }
                        refresh()
                    }
                })
            }
            add(pick("Mobile data", SubscriptionManager.getDefaultDataSubscriptionId()) { Sims.setDataSim(context, it) })
            add(pick("Calls", SubscriptionManager.getDefaultVoiceSubscriptionId()) { CallService.setCallSim(context, it) })
            add(pick("Texts", SubscriptionManager.getDefaultSmsSubscriptionId()) { Sims.setSmsSim(context, it) })
        }
        // No SIM-PIN page: it lives in the stock Settings, whose Up arrow reaches every page we
        // left out on purpose.
    }
}

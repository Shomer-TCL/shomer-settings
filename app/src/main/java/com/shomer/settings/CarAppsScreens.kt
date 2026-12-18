package com.shomer.settings

import android.content.ContentValues
import android.content.Context
import android.net.Uri

/** One app the car launcher (AARE) can show on the car's screen. */
data class CarApp(val packageName: String, val label: String, val chosen: Boolean, val nav: Boolean)

/**
 * The car launcher's app list, kept by AARE (net.prototux.aare) and read and changed through its
 * provider, guarded by net.prototux.aare.permission.CAR_APPS (signature|privileged).
 */
object CarApps {
    const val PACKAGE = "net.prototux.aare"
    private val APPS: Uri = Uri.parse("content://net.prototux.aare.carapps/apps")
    private val STATE: Uri = Uri.parse("content://net.prototux.aare.carapps/state")

    fun installed(context: Context) =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    /** Null when AARE is missing or refused us. */
    fun list(context: Context): List<CarApp>? = runCatching {
        context.contentResolver.query(APPS, null, null, null, null)?.use { c ->
            val p = c.getColumnIndexOrThrow("package")
            val l = c.getColumnIndexOrThrow("label")
            val ch = c.getColumnIndexOrThrow("chosen")
            val n = c.getColumnIndexOrThrow("nav")
            buildList {
                while (c.moveToNext()) add(CarApp(c.getString(p), c.getString(l), c.getInt(ch) == 1, c.getInt(n) == 1))
            }.sortedWith(compareByDescending<CarApp> { it.chosen }.thenBy { it.label.lowercase() })
        }
    }.getOrNull()

    fun set(context: Context, packageName: String, chosen: Boolean): Boolean = runCatching {
        val values = ContentValues().apply { put("package", packageName); put("chosen", chosen) }
        context.contentResolver.update(APPS, values, null, null)
        true
    }.getOrDefault(false)

    fun reset(context: Context): Boolean = runCatching { context.contentResolver.delete(APPS, null, null); true }.getOrDefault(false)

    /** "connected to <car>" or "not connected"; empty when unknown. */
    fun state(context: Context): String = runCatching {
        context.contentResolver.query(STATE, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use ""
            if (c.getInt(c.getColumnIndexOrThrow("connected")) == 1) {
                val name = c.getString(c.getColumnIndexOrThrow("head_unit")).orEmpty()
                if (name.isBlank()) "connected" else "connected to $name"
            } else "not connected"
        }
    }.getOrNull().orEmpty()
}

/** Which apps the car's screen shows: OK ticks or unticks one. */
class CarAppsScreen : Screen("Car apps") {
    private var apps: List<CarApp>? = null

    override fun subtitle() = CarApps.state(context).ifEmpty { "apps on the car's screen" }
    override fun hint() = "ok show/hide · ‹ back · * menu"

    override fun onShow() {
        apps = CarApps.list(context)
    }

    override fun rows(): List<Row> {
        val list = apps ?: return listOf(Row(if (CarApps.installed(context)) "The car app didn't answer" else "The car app isn't on this phone"))
        if (list.isEmpty()) return listOf(Row("No apps to show"))
        return buildList {
            add(header("Shown on the car: ${list.count { it.chosen }}"))
            for (app in list) {
                val meta = buildString {
                    append(if (app.chosen) "shown" else "hidden")
                    if (app.nav) append(" · navigation")
                }
                add(Row(app.label, meta, marked = app.chosen) {
                    val current = CarApps.list(context)
                    val live = current?.firstOrNull { it.packageName == app.packageName }
                    apps = current
                    when {
                        current == null -> say("the car app didn't answer")
                        live == null -> say("that app is no longer available")
                        live.chosen != app.chosen -> say("that app's setting changed; choose it again")
                        CarApps.set(context, live.packageName, !live.chosen) -> apps = CarApps.list(context)
                        else -> say("the car app didn't allow it")
                    }
                    refresh()
                })
            }
        }
    }

    override fun menu(): List<Pair<String, () -> Unit>> = if (apps == null) emptyList() else listOf(
        "Back to the navigation apps only" to {
            if (CarApps.reset(context)) { apps = CarApps.list(context); refresh(); say("reset") } else say("the car app didn't allow it")
        },
    )
}

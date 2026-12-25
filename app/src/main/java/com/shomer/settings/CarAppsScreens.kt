package com.shomer.settings

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri

/** One app the car launcher (AARE) can show on the car's screen. */
data class CarApp(val packageName: String, val label: String, val chosen: Boolean, val nav: Boolean, val onlyCar: Boolean = false)

/** AARE's privileged app list, addressed only through an authenticated ROM provider. */
internal object CarApps {
    fun installed(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(CarAppsEndpoint.packageName, 0)
        true
    }.getOrDefault(false)

    fun endpoint(context: Context): CarAppsEndpoint? = runCatching {
        val candidate = CarAppsEndpoint
        val pm = context.packageManager
        val provider = pm.resolveContentProvider(candidate.authority, 0) ?: return null
        candidate.takeIf {
            it.matchesProvider(
                provider.packageName,
                provider.readPermission,
                provider.writePermission,
                pm.checkSignatures(context.packageName, it.packageName) == PackageManager.SIGNATURE_MATCH,
                context.checkSelfPermission(it.permission) == PackageManager.PERMISSION_GRANTED,
            )
        }
    }.getOrNull()

    private fun uri(endpoint: CarAppsEndpoint, path: String): Uri =
        Uri.Builder().scheme("content").authority(endpoint.authority).appendPath(path).build()

    /** The same endpoint must still be trusted immediately before and after acquiring its client. */
    private fun <T> use(
        context: Context, expected: CarAppsEndpoint?, path: String,
        block: (android.content.ContentProviderClient, Uri) -> T,
    ): T? = runCatching {
        if (expected == null || endpoint(context) != expected) return null
        val uri = uri(expected, path)
        context.contentResolver.acquireUnstableContentProviderClient(uri)?.use { client ->
            if (endpoint(context) != expected) return null
            block(client, uri)
        }
    }.getOrNull()

    /** Null when the selected provider is missing, changed, failed or refused us. */
    fun list(context: Context, endpoint: CarAppsEndpoint?): List<CarApp>? =
        use(context, endpoint, "apps") { client, uri ->
            client.query(uri, null, null, null, null)?.use { c ->
                val p = c.getColumnIndexOrThrow("package")
                val l = c.getColumnIndexOrThrow("label")
                val ch = c.getColumnIndexOrThrow("chosen")
                val n = c.getColumnIndexOrThrow("nav")
                val o = c.getColumnIndex("only_car") // Car 0.1.2 and newer
                buildList {
                    while (c.moveToNext()) add(CarApp(c.getString(p), c.getString(l), c.getInt(ch) == 1, c.getInt(n) == 1, o >= 0 && c.getInt(o) == 1))
                }.sortedWith(compareByDescending<CarApp> { it.chosen }.thenBy { it.label.lowercase() })
            }
        }

    fun set(context: Context, endpoint: CarAppsEndpoint?, packageName: String, chosen: Boolean): Boolean =
        use(context, endpoint, "apps") { client, uri ->
            val values = ContentValues().apply { put("package", packageName); put("chosen", chosen) }
            client.update(uri, values, null, null) > 0
        } == true

    fun reset(context: Context, endpoint: CarAppsEndpoint?): Boolean =
        use(context, endpoint, "apps") { client, uri -> client.delete(uri, null, null) > 0 } == true

    fun state(context: Context, endpoint: CarAppsEndpoint?): String =
        use(context, endpoint, "state") { client, uri ->
            client.query(uri, null, null, null, null)?.use stateRows@{ c ->
                if (!c.moveToFirst()) return@stateRows ""
                if (c.getInt(c.getColumnIndexOrThrow("connected")) == 1) {
                    val name = c.getString(c.getColumnIndexOrThrow("head_unit")).orEmpty()
                    if (name.isBlank()) "connected" else "connected to $name"
                } else "not connected"
            }
        }.orEmpty()
}

/** Which apps the car's screen shows: OK ticks or unticks one. */
class CarAppsScreen : Screen("Car apps") {
    private var apps: List<CarApp>? = null
    private var selectedEndpoint: CarAppsEndpoint? = null
    private var asked = false
    private var blocked = false

    override fun subtitle() = CarApps.state(context, selectedEndpoint).ifEmpty { "apps on the car's screen" }
    override fun hint() = "ok show/hide · ‹ back · * menu"

    override fun onShow() {
        selectedEndpoint = CarApps.endpoint(context)
        apps = CarApps.list(context, selectedEndpoint)
        lookWhyNot()
        asked = true
    }

    /** No answer: the Store's parental controls may have taken the car app off the phone. */
    private fun lookWhyNot() {
        blocked = apps == null && CarAppsEndpoint.packageName in StoreControls.offThePhone(context)
    }

    override fun rows(): List<Row> {
        // Before the first answer this row only fills the page: the ring isn't kept on it then.
        val empty = "none".takeIf { asked }
        val list = apps ?: return listOf(if (blocked) Row("Car is blocked", "by the Store's parental controls", key = empty)
            else Row(if (CarApps.installed(context)) "The car app didn't answer" else "The car app isn't on this phone", key = empty))
        if (list.isEmpty()) return listOf(Row("No apps to show", key = empty))
        val boundEndpoint = selectedEndpoint
        return buildList {
            add(header("Shown on the car: ${list.count { it.chosen }}"))
            for (app in list) {
                val meta = buildString {
                    append(if (app.chosen) "shown" else "hidden")
                    if (app.nav) append(" · navigation")
                    if (app.onlyCar) append(" · only in the car")
                }
                add(Row(app.label, meta, marked = app.chosen, key = "app ${app.packageName}") {
                    val current = CarApps.list(context, boundEndpoint)
                    val live = current?.firstOrNull { it.packageName == app.packageName }
                    apps = current
                    lookWhyNot()
                    when {
                        blocked -> say("Car is blocked")
                        current == null -> say("the car app didn't answer")
                        live == null -> say("that app is no longer available")
                        live.chosen != app.chosen -> say("that app's setting changed; choose it again")
                        CarApps.set(context, boundEndpoint, live.packageName, !live.chosen) -> apps = CarApps.list(context, boundEndpoint)
                        else -> say("the car app didn't allow it")
                    }
                    refresh()
                })
            }
        }
    }

    override fun menu(): List<Pair<String, () -> Unit>> {
        if (apps == null) return emptyList()
        val boundEndpoint = selectedEndpoint
        return listOf("Back to the navigation apps only" to {
            if (CarApps.reset(context, boundEndpoint)) {
                apps = CarApps.list(context, boundEndpoint)
                refresh()
                say("reset")
            } else say("the car app didn't allow it")
        })
    }
}

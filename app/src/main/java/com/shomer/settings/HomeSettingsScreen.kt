package com.shomer.settings

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** Settings UI only. The Launcher remains the sole owner of these preferences and component lists. */
internal object HomeSettingsLink {
    const val ACTION = "com.shomer.settings.HOME_SETTINGS"
    const val ZMANIM_STYLE = "zmanimStyle"
    val zmanimStyles = listOf("Balanced", "Time first", "Minimal", "Mockup 1", "Mockup 2", "Mockup 3")
    // The new key is also the capability signal. Old or incompatible Home versions must not offer a dead control.
    fun supportsZmanimStyle(data: Bundle): Boolean = data.getInt(ZMANIM_STYLE, -1) in zmanimStyles.indices
    private const val OWNER = "com.shomer.launcher"
    private const val AUTHORITY = "com.shomer.launcher.home.v2"
    private const val PERMISSION = "com.shomer.launcher.permission.HOME_SETTINGS"
    private val uri = Uri.parse("content://$AUTHORITY")
    private fun trusted(c: Context): Boolean = runCatching {
        val pm = c.packageManager
        val provider = pm.resolveContentProvider(AUTHORITY, 0) ?: return false
        provider.packageName == OWNER && provider.enabled && provider.exported &&
            provider.readPermission == PERMISSION && provider.writePermission == PERMISSION &&
            c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED &&
            pm.checkSignatures(c.packageName, OWNER) == PackageManager.SIGNATURE_MATCH
    }.getOrDefault(false)
    fun call(c: Context, method: String, args: Bundle? = null): Bundle? = runCatching {
        if (!trusted(c)) return null
        c.contentResolver.acquireUnstableContentProviderClient(uri)?.use { client ->
            if (!trusted(c)) return null
            client.call(method, null, args)
        }
    }.getOrNull()
}

/** One page of the real Settings app, including the same Home preferences as the long-right shortcut. */
class HomeSettingsScreen(private val section: String?) : Screen(when (section) {
    "dock" -> "Home apps"; "hidden" -> "Hidden apps"; "pick" -> "Add to Home"; else -> "Home settings"
}) {
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var current: Bundle? = null
    private var busy = false
    private var unavailable = false
    private companion object { val worker = java.util.concurrent.ThreadPoolExecutor(2, 2, 0L, java.util.concurrent.TimeUnit.MILLISECONDS, java.util.concurrent.ArrayBlockingQueue(8)) }
    private data class AppRow(val key: String, val label: String)

    override fun onShow() { read() }
    override fun onHide() { generation++; busy = false }

    private fun read(method: String = "snapshot", args: Bundle? = null) {
        if (busy) return
        busy = true; unavailable = false
        val owner = ++generation
        val app = context.applicationContext
        refresh()
        // A hung provider cannot freeze the screen or leave it permanently disabled. The result of a
        // timed-out mutation is unknown, so the UI offers a fresh read rather than retrying the write.
        main.postDelayed({ if (generation == owner && busy) {
            generation++; busy = false; unavailable = true; current = null
            say("Home didn't answer. Read again to check."); refresh()
        } }, 8_000)
        try { worker.execute {
            val result = HomeSettingsLink.call(app, method, args)
            val snapshot = if (method == "snapshot") result else HomeSettingsLink.call(app, "snapshot")
            main.post {
                if (generation != owner) return@post
                busy = false
                current = snapshot?.takeIf { it.getBoolean("ok") }
                unavailable = current == null
                if (method != "snapshot" && result?.getBoolean("ok") != true) say("Home didn't confirm the change. Check the list again.")
                refresh()
            }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {
            generation++; busy=false; current=null; unavailable=true; say("Home is busy. Read again later."); refresh()
        }
    }
    private fun action(method: String, key: String? = null, neighbor: String? = null, name: String? = null, direction: Int? = null) =
        read(method, Bundle().apply { key?.let { putString("key", it) }; neighbor?.let { putString("neighbor", it) }; name?.let { putString("name", it) }; direction?.let { putInt("direction", it) } })
    private fun scalar(data: Bundle, title: String, key: String, values: List<String>): Row {
        val at = data.getInt(key).coerceIn(values.indices)
        fun set(i: Int) = read("scalar", Bundle().apply { putString("key", key); putInt("value", i) })
        return Row(title, values[at], adjust = { d -> set((at + d + values.size) % values.size) }, key = key) {
            choose(title, values.mapIndexed { i, v -> v to { set(i) } })
        }
    }
    private fun list(data: Bundle, name: String): List<AppRow> {
        val keys = data.getStringArrayList(name + "Keys").orEmpty()
        val labels = data.getStringArrayList(name + "Labels").orEmpty()
        if (keys.size != labels.size || keys.size > 512) return emptyList()
        return keys.zip(labels) { k, label -> AppRow(k, label) }
    }
    override fun rows(): List<Row> {
        if (busy) return listOf(Row("Reading Home…"))
        val data = current ?: return listOf(Row(if (unavailable) "Home settings unavailable" else "Reading Home…", "Update both Home and Settings if needed.") { read() })
        val layout = data.getBoolean("layoutAvailable")
        if (section != null && !layout) return listOf(Row("Home app list unavailable", "Try again") { read() })
        if (section == "dock") {
            val dock = list(data, "dock")
            return dock.mapIndexed { i, app -> Row(app.label, "${i+1}", key = app.key) {
                val options = mutableListOf<Pair<String, () -> Unit>>()
                if (i > 0) options += "Move up" to { action("swap", app.key, dock[i-1].key, direction = -1) }
                if (i + 1 < dock.size) options += "Move down" to { action("swap", app.key, dock[i+1].key, direction = 1) }
                if (dock.size > 1) options += "Remove from Home" to { action("unpin", app.key) }
                options += "Rename" to { host.ask(FieldRequest("Rename", FieldKind.TEXT, app.label) { action("rename", app.key, name = it) }) }
                choose(app.label, options)
            } } + if (dock.size < 4) listOf(Row("Add an app") { open(Screens.HOME_SETTINGS, "pick") }) else emptyList()
        }
        if (section == "hidden") return list(data, "hidden").map { app -> Row(app.label, "Show again", key = app.key) { action("unhide", app.key) } }.ifEmpty { listOf(Row("No hidden apps")) }
        if (section == "pick") return list(data, "pick").map { app -> Row(app.label, "Add to Home", key = app.key) { action("pin", app.key) } }.ifEmpty { listOf(Row("No apps available")) }
        return listOf(header("Home"), scalar(data, "Clock style", "clock", listOf("Thin", "Bold")),
            scalar(data, "Home card", "card", listOf("Next zman", "Off"))) +
            (if (HomeSettingsLink.supportsZmanimStyle(data))
                listOf(scalar(data, "Zmanim style", HomeSettingsLink.ZMANIM_STYLE, HomeSettingsLink.zmanimStyles))
            else emptyList()) + listOf(
            Row("Home apps", if (layout) "${list(data, "dock").size} · order, add" else "Unavailable") { if (layout) open(Screens.HOME_SETTINGS, "dock") else read() },
            Row("Wallpaper", "Home, lock and outer screen") { open(Screens.WALLPAPERS) },
            header("Apps"), scalar(data, "App pages", "apps", listOf("Grid 3×3", "Big 2×3", "List")),
            Row("Hidden apps", if (layout) "${list(data, "hidden").size} hidden" else "Unavailable") { if (layout) open(Screens.HOME_SETTINGS, "hidden") else read() },
            Row("Sort A–Z") { if (layout) action("sort") else read() },
            header("Look"), scalar(data, "Theme", "theme", listOf("Follow system", "Shomer Light", "Shomer Dark", "Black")),
            scalar(data, "Text size", "text", listOf("Normal", "Large", "Larger")),
            scalar(data, "Soft keys", "soft", listOf("Shown", "Hidden")),
            header("Reset"), Row("Reset Home", "Layout and style; wallpapers unchanged") {
                if (layout) choose("Reset Home layout and style?", listOf("Reset Home" to { action("reset") })) else read()
            })
    }
}

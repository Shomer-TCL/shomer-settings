package com.shomer.settings

import android.content.Context
import android.net.Uri
import org.json.JSONArray

/**
 * Apps the Store's parental controls keep off the phone. Android hides them already; this matters while one
 * that is allowed only in the car is let out for the car's screen: it must not turn up in the lists here.
 *
 * Store 0.1.4 answers only its one-row query, and Android does not hide the apps it blocks, so they are left out
 * here. A Store without parental controls (0.1.3 and older) answers nothing: no such apps. If the Store can't be
 * read just now, the last answer stands.
 */
internal object StoreControls {
    private val STORE: Uri = Uri.parse("content://com.shomer.store.parental")
    private val STATE: Uri = Uri.parse("content://com.shomer.store.parental/state")
    @Volatile private var last: Set<String> = emptySet()

    /** For lists, not on the main thread: the Store may have to start. An app's own page and Data usage wait for the answer. */
    fun offThePhone(context: Context): Set<String> {
        val read = try {
            val answer = context.contentResolver.call(STORE, "list", null, null)
            if (answer == null) null else if (!answer.getBoolean("on")) emptySet()
            else answer.getStringArrayList("blocked").orEmpty().toSet() + answer.getStringArrayList("car").orEmpty()
        } catch (_: IllegalArgumentException) {
            emptySet() // this Store has no parental controls
        } catch (_: RuntimeException) {
            fromState(context)
        }
        return read?.also { last = it } ?: last
    }

    /** A new package-changing shortcut must never rely on a cached parental answer. */
    fun freshForAction(context: Context): Set<String>? {
        if (runCatching { context.packageManager.resolveContentProvider(STORE.authority.orEmpty(), 0) }.getOrElse { return null } == null)
            return emptySet() // no parental provider on this installation
        return try {
            val answer = context.contentResolver.call(STORE, "list", null, null)
            if (answer == null || !answer.containsKey("on")) fromState(context)
            else if (!answer.getBoolean("on")) emptySet()
            else if (!answer.containsKey("blocked") || !answer.containsKey("car")) fromState(context)
            else answer.getStringArrayList("blocked").orEmpty().toSet() + answer.getStringArrayList("car").orEmpty()
        } catch (_: RuntimeException) { fromState(context) }
    }

    private fun fromState(context: Context): Set<String>? = runCatching {
        context.contentResolver.query(STATE, arrayOf("enabled", "blocked_packages", "revision"), null, null, null)?.use { c ->
            if (!c.moveToFirst()) null else if (c.getInt(0) != 1) emptySet()
            else JSONArray(c.getString(1)).let { list -> List(list.length(), list::getString).toSet() }
        }
    }.getOrNull()
}

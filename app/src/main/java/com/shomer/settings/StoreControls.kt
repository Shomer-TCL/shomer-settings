package com.shomer.settings

import android.content.Context
import android.net.Uri

/**
 * Apps the Store's parental controls keep off the phone. Android hides them already; this matters while one
 * that is allowed only in the car is let out for the car's screen: it must not turn up in the lists here. A
 * Store without parental controls (0.1.3 and older) answers nothing: no such apps.
 */
internal object StoreControls {
    private val STORE: Uri = Uri.parse("content://com.shomer.store.parental")

    /** For lists, not on the main thread: the Store may have to start. An app's own page and Data usage wait for the answer. */
    fun offThePhone(context: Context): Set<String> = runCatching {
        val answer = context.contentResolver.call(STORE, "list", null, null) ?: return emptySet()
        if (!answer.getBoolean("on")) return emptySet()
        answer.getStringArrayList("blocked").orEmpty().toSet() + answer.getStringArrayList("car").orEmpty()
    }.getOrDefault(emptySet())
}

package com.shomer.settings

import android.app.ActivityManager
import android.content.Context

/**
 * Only one Settings at a time, whatever way in. Every opening from outside (the launcher, the
 * shade, a notification, another app) is a new visit, and the pages opened from it belong to it.
 * A new visit closes every page of the one before, in whatever task it lies, so Back never comes
 * upon an older copy.
 *
 * The visit's number is kept in the preferences: a page Android brings back after it had closed
 * this process sees that its visit is over, and closes itself.
 */
object OneCopy {
    private const val PREFS = "one_copy"
    private const val VISIT = "visit"

    /** The pages open in this process, the oldest first. */
    private val live = mutableListOf<ScreenActivity>()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun current(context: Context): Int = prefs(context).getInt(VISIT, 0)

    /** [entry] was opened from outside: a new visit, and the end of the one before. */
    fun begin(entry: ScreenActivity): Int {
        val visit = current(entry) + 1
        prefs(entry).edit().putInt(VISIT, visit).apply()
        close(live.toList())
        // Older copies this process no longer knows, because Android had closed it meanwhile.
        entry.getSystemService(ActivityManager::class.java)?.appTasks.orEmpty().forEach { task ->
            runCatching { if (task.taskInfo.taskId != entry.taskId) task.finishAndRemoveTask() }
        }
        return visit
    }

    fun add(page: ScreenActivity) {
        live += page
    }

    fun remove(page: ScreenActivity) {
        live -= page
    }

    /** The open pages from the one showing [page] up: closed when that page is opened again, so
     *  Main, Wi-Fi, Search, Wi-Fi leaves Main and one Wi-Fi. */
    fun from(page: Pair<String, String?>): List<ScreenActivity> =
        live.filter { !it.isFinishing }.dropWhile { it.page != page }

    fun close(pages: List<ScreenActivity>) = pages.forEach { page ->
        live -= page
        runCatching { page.leave() }
    }
}

package com.shomer.settings

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.ContentObserver
import android.os.Handler
import android.net.Uri
import android.os.Build

/** Read-only, signature-protected ordinary Store state. Call from a worker, never the UI thread. */
internal object StoreControls {
    private const val STORE = "com.shomer.store"
    private const val AUTHORITY = "com.shomer.store.parental"
    private const val PERMISSION = "com.shomer.store.permission.READ_PARENTAL_STATE"
    private const val FIRST_PROVIDER_VERSION = 5L
    private val URI = Uri.parse("content://$AUTHORITY/state")
    private val COLUMNS = arrayOf("enabled", "blocked_packages", "revision")
    private val memory = StorePolicyMemory()

    private data class Reading(val state: StorePolicy, val installation: String? = null,
                               val modernProducer: Boolean = false)

    fun read(context: Context): StorePolicy {
        val request = memory.begin()
        val reading = try {
            query(context)
        } catch (_: Exception) {
            Reading(StorePolicy.Unavailable(emptySet()))
        }
        return memory.finish(request, reading.state, reading.installation, reading.modernProducer)
    }

    fun lastKnownBlocked(): Set<String> = memory.currentlyBlocked()

    /** Only a UI refresh callback; no provider writes or background actions. */
    fun observe(context: Context, changed: () -> Unit): ContentObserver? {
        val observer = object : ContentObserver(Handler(context.mainLooper)) {
            override fun onChange(selfChange: Boolean) = changed()
        }
        return try {
            context.contentResolver.registerContentObserver(URI, false, observer)
            observer
        } catch (_: Exception) {
            null
        }
    }

    fun unobserve(context: Context, observer: ContentObserver?) {
        if (observer != null) runCatching { context.contentResolver.unregisterContentObserver(observer) }
    }

    @Suppress("DEPRECATION")
    private fun query(context: Context): Reading {
        val pm = context.packageManager
        val unavailable = Reading(StorePolicy.Unavailable(emptySet()), modernProducer = true)
        val info = try {
            pm.getPackageInfo(STORE, PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS)
        } catch (_: PackageManager.NameNotFoundException) {
            // Initial confirmed package absence remains compatible; memory preserves prior modern restrictions.
            return Reading(StorePolicy.Absent)
        }
        val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val declared = info.providers.orEmpty().any { AUTHORITY in it.authority.orEmpty().split(';') }
        if (!declared) {
            return when {
                version in 1L until FIRST_PROVIDER_VERSION -> Reading(StorePolicy.Legacy)
                version >= FIRST_PROVIDER_VERSION -> unavailable
                else -> Reading(StorePolicy.Unavailable(emptySet()))
            }
        }

        // Once the ordinary authority is declared, even query/permission exceptions prove a
        // modern producer was observed; they never make a later disappearance look legacy.
        return try {
            val provider = pm.resolveContentProvider(AUTHORITY, 0) ?: return unavailable
            if (provider.packageName != STORE || !provider.exported || !provider.enabled ||
                provider.readPermission != PERMISSION ||
                context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED ||
                pm.checkSignatures(context.packageName, STORE) != PackageManager.SIGNATURE_MATCH) return unavailable

            val state = context.contentResolver.query(URI, COLUMNS, null, null, null)?.use { cursor ->
                if (cursor.count != 1 || !cursor.moveToFirst()) return@use null
                val enabled = cursor.getColumnIndex("enabled")
                val blocked = cursor.getColumnIndex("blocked_packages")
                val revision = cursor.getColumnIndex("revision")
                if (enabled < 0 || blocked < 0 || revision < 0 ||
                    cursor.getType(enabled) != Cursor.FIELD_TYPE_INTEGER ||
                    cursor.getType(blocked) != Cursor.FIELD_TYPE_STRING ||
                    cursor.getType(revision) != Cursor.FIELD_TYPE_INTEGER) return@use null
                StorePolicyRow.decode(cursor.getLong(enabled), cursor.getString(blocked), cursor.getLong(revision))
            } ?: return unavailable
            Reading(state, "${info.firstInstallTime}:${info.lastUpdateTime}:$version", modernProducer = true)
        } catch (_: Exception) {
            unavailable
        }
    }
}

package com.shomer.settings

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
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
    private const val CACHE = "ordinary_store_state.cache"
    private const val FORMAT = "ORDINARY_STORE_POLICY_1"
    private const val MAX_CACHE_BYTES = 513_000
    private val publicationLock = Any()
    @Volatile private var memory = StorePolicyMemory()
    // Both initialization and disk commits are worker-only; the same lock orders them
    // with request generation so a stale response can never write an older checkpoint.
    private var initialized = false
    private var cacheDirty = false

    private data class Reading(val state: StorePolicy, val installation: String? = null,
                               val modernProducer: Boolean = false)

    fun read(context: Context): StorePolicy {
        val app = context.applicationContext
        val cache = runCatching { AtomicFile(File(app.filesDir, CACHE)) }.getOrNull()
        val request = synchronized(publicationLock) {
            if (!initialized) {
                val loaded = loadCheckpoint(cache)
                memory = StorePolicyMemory(loaded.first)
                cacheDirty = loaded.second
                initialized = true
            }
            memory.begin()
        }
        val reading = try {
            query(app)
        } catch (_: Exception) {
            Reading(StorePolicy.Unavailable(emptySet()))
        }
        return synchronized(publicationLock) {
            val before = memory.snapshot()
            val state = memory.finish(request, reading.state, reading.installation, reading.modernProducer)
            val after = memory.snapshot()
            if (after != before || cacheDirty) {
                cacheDirty = !saveCheckpoint(cache, after)
            }
            // A successful provider reply is still trusted in memory, but a failed
            // checkpoint cannot be advertised as durable. Expose retry, retaining
            // that exact known effective set (never an invented cold block-all).
            if (cacheDirty) StorePolicy.Unavailable(memory.currentlyBlocked()) else state
        }
    }

    private fun validInstallation(installation: String?): Boolean =
        installation != null && installation.length <= 80 &&
            installation.split(':').let { parts ->
                parts.size == 3 && parts.all { part ->
                    part.isNotEmpty() && part.all { it in '0'..'9' } &&
                        part.toLongOrNull()?.let { it >= 0L } == true
                }
            }

    /** Read a bounded record, including recovery from AtomicFile's backup. An
     * inaccessible or damaged record is unavailable, not off or block-all. */
    private fun loadCheckpoint(cache: AtomicFile?): Pair<StorePolicySnapshot, Boolean> {
        val damaged = StorePolicySnapshot(seenModernProducer = true) to true
        if (cache == null) return damaged
        val base = cache.baseFile
        val existed = base.exists() || File(base.path + ".bak").exists() || File(base.path + ".new").exists()
        return try {
            val bytes = ByteArray(MAX_CACHE_BYTES + 1)
            var count = 0
            cache.openRead().use { input ->
                while (count < bytes.size) {
                    val n = input.read(bytes, count, bytes.size - count)
                    if (n < 0) break
                    if (n == 0) return damaged
                    count += n
                }
            }
            if (count > MAX_CACHE_BYTES) return damaged
            val text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, count)).toString()
            if (!text.endsWith('\n')) return damaged
            val lines = text.dropLast(1).split('\n')
            if (lines.size == 3 && lines == listOf(FORMAT, "modern=1", "known=0"))
                return StorePolicySnapshot(seenModernProducer = true) to false
            if (lines.size != 7 || lines.take(3) != listOf(FORMAT, "modern=1", "known=1")) return damaged
            val enabled = when (lines[3]) { "enabled=0" -> 0L; "enabled=1" -> 1L; else -> return damaged }
            if (!lines[4].startsWith("revision=") || !lines[5].startsWith("installation=") ||
                !lines[6].startsWith("blocked=")) return damaged
            val revisionText = lines[4].removePrefix("revision=")
            if (revisionText.isEmpty() || revisionText.any { it !in '0'..'9' }) return damaged
            val revision = revisionText.toLongOrNull()?.takeIf { it >= 0L } ?: return damaged
            val installation = lines[5].removePrefix("installation=")
            if (!validInstallation(installation)) return damaged
            val state = StorePolicyRow.decode(enabled, lines[6].removePrefix("blocked="), revision) ?: return damaged
            StorePolicySnapshot(true, state, installation) to false
        } catch (_: FileNotFoundException) {
            if (!existed && !base.exists()) StorePolicySnapshot() to false else damaged
        } catch (_: Exception) {
            damaged
        }
    }

    private fun saveCheckpoint(cache: AtomicFile?, checkpoint: StorePolicySnapshot): Boolean {
        if (cache == null) return false
        if (!checkpoint.seenModernProducer) return !cache.baseFile.exists()
        return try {
            val state = checkpoint.lastState
            val text = if (state == null) {
                "$FORMAT\nmodern=1\nknown=0\n"
            } else {
                val installation = checkpoint.lastInstallation
                if (!validInstallation(installation)) return false
                val blocked = state.blocked.sorted().joinToString(",", "[", "]") { "\"" + it + "\"" }
                if (StorePolicyRow.decode(if (state.enabled) 1L else 0L, blocked, state.revision) != state)
                    return false
                "$FORMAT\nmodern=1\nknown=1\nenabled=" + (if (state.enabled) "1" else "0") +
                    "\nrevision=${state.revision}\ninstallation=$installation\nblocked=$blocked\n"
            }
            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            if (bytes.size > MAX_CACHE_BYTES) return false
            val output = cache.startWrite()
            try {
                output.write(bytes)
                output.fd.sync()
                cache.finishWrite(output)
            } catch (_: Exception) {
                cache.failWrite(output)
                return false
            }
            // Confirm the committed record matches the exact validated snapshot,
            // including the installation identity and explicit off state.
            val verified = loadCheckpoint(cache)
            !verified.second && verified.first == checkpoint
        } catch (_: Exception) {
            false
        }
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

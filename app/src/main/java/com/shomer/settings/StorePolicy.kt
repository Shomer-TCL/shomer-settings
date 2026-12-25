package com.shomer.settings

/** Ordinary Store policy only; no credentials or enforcement mutation. */
internal sealed interface StorePolicy {
    data object Absent : StorePolicy
    data object Legacy : StorePolicy
    data class Known(val enabled: Boolean, val blocked: Set<String>, val revision: Long) : StorePolicy
    data class Unavailable(val lastBlocked: Set<String>) : StorePolicy

    /** Keep known restrictions visible across an unavailable read; never manufacture more. */
    fun lastKnownBlocked(): Set<String> = blockedOrNull() ?: (this as Unavailable).lastBlocked

    fun blockedOrNull(): Set<String>? = when (this) {
        Absent, Legacy -> emptySet()
        is Known -> if (enabled) blocked else emptySet()
        is Unavailable -> null
    }
}

/** The provider publishes canonical JSON package identifiers, not arbitrary JSON values. */
internal object StorePolicyRow {
    private val packageId = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun decode(enabled: Long, packages: String, revision: Long): StorePolicy.Known? {
        if (enabled !in 0L..1L || revision < 0L || packages.length > 512_000) return null
        val array = packages.trim()
        if (array.length < 2 || array.first() != '[' || array.last() != ']') return null
        val body = array.substring(1, array.lastIndex).trim()
        val ids = linkedSetOf<String>()
        if (body.isNotEmpty()) {
            for (part in body.split(',')) {
                val item = part.trim()
                if (item.length < 3 || item.first() != '"' || item.last() != '"') return null
                val id = item.substring(1, item.lastIndex)
                if (!packageId.matches(id) || !ids.add(id) || ids.size > 10_000) return null
            }
        }
        return StorePolicy.Known(enabled == 1L, ids.toSet(), revision)
    }
}

/** The validated, app-private checkpoint; no password, credential or other app data. */
internal data class StorePolicySnapshot(
    val seenModernProducer: Boolean = false,
    val lastState: StorePolicy.Known? = null,
    val lastInstallation: String? = null,
)

/** A failed response never becomes "off", and older worker results never replace newer ones. */
internal class StorePolicyMemory(initial: StorePolicySnapshot = StorePolicySnapshot()) {
    private var requested = 0L
    private var lastBlocked: Set<String> = initial.lastState?.blockedOrNull().orEmpty()
    private var lastState: StorePolicy.Known? = initial.lastState
    private var lastInstallation: String? = initial.lastInstallation
    private var seenModernProducer = initial.seenModernProducer || initial.lastState != null

    @Synchronized fun snapshot(): StorePolicySnapshot = StorePolicySnapshot(seenModernProducer, lastState, lastInstallation)

    @Synchronized fun currentlyBlocked(): Set<String> = lastBlocked

    @Synchronized fun begin(): Long = ++requested

    @Synchronized fun finish(request: Long, state: StorePolicy, installation: String? = null,
                             modernProducer: Boolean = false): StorePolicy {
        if (request != requested) return StorePolicy.Unavailable(lastBlocked)
        if (modernProducer || state is StorePolicy.Known) seenModernProducer = true
        return when (state) {
            is StorePolicy.Known -> {
                if (lastInstallation == installation &&
                    lastState?.let { state.revision < it.revision || (state.revision == it.revision && state != it) } == true) {
                    return StorePolicy.Unavailable(lastBlocked)
                }
                lastInstallation = installation
                lastState = state
                lastBlocked = state.blockedOrNull().orEmpty()
                state
            }
            StorePolicy.Absent, StorePolicy.Legacy -> {
                // A modern producer seen earlier may be temporarily inaccessible, removed or downgraded.
                // Only a valid explicit off row can clear its effective restrictions; a genuinely initial
                // absent/legacy installation remains compatible with the ordinary older Store.
                if (seenModernProducer) StorePolicy.Unavailable(lastBlocked) else state
            }
            is StorePolicy.Unavailable -> StorePolicy.Unavailable(lastBlocked)
        }
    }
}

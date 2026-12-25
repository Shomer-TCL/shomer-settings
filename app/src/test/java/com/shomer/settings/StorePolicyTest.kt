package com.shomer.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorePolicyTest {
    private val restricted = setOf("com.example.one", "com.example.two")
    private fun known(enabled: Boolean = true, revision: Long = 9L) =
        StorePolicy.Known(enabled, restricted, revision)

    @Test fun strictOrdinaryRow() {
        assertEquals(known(), StorePolicyRow.decode(1, """["com.example.one","com.example.two"]""", 9))
        assertEquals(StorePolicy.Known(true, emptySet(), 0), StorePolicyRow.decode(1, "[ ]", 0))
        assertEquals(emptySet<String>(), StorePolicyRow.decode(0, """["com.example.one"]""", 2)?.blockedOrNull())
        for (invalid in listOf("", "null", "{}", "[null]", "[123]", "[true]", "[com.example.one]",
            "[\"one\"]", "[\"com.example.one\",]", "[\"com.example.one\",\"com.example.one\"]",
            "[\"com.example.bad-name\"]", "[\"com.example.one\"] garbage")) {
            assertNull(invalid, StorePolicyRow.decode(1, invalid, 1))
        }
        assertNull(StorePolicyRow.decode(2, "[]", 1))
        assertNull(StorePolicyRow.decode(1, "[]", -1))
    }

    @Test fun unknownRetainsLastBlockedAndIsNotOff() {
        val memory = StorePolicyMemory()
        assertEquals(known(), memory.finish(memory.begin(), known(), "install"))
        val error = memory.finish(memory.begin(), StorePolicy.Unavailable(emptySet()))
        assertEquals(StorePolicy.Unavailable(restricted), error)
        assertNull(error.blockedOrNull())
        val lowRevision = memory.finish(memory.begin(), known(false, 8), "install")
        assertEquals(StorePolicy.Unavailable(restricted), lowRevision)
        assertEquals(StorePolicy.Unavailable(restricted), memory.finish(memory.begin(), known(false, 9), "install"))
        val explicitOff = memory.finish(memory.begin(), known(false, 10), "install")
        assertEquals(emptySet<String>(), explicitOff.blockedOrNull())
        assertEquals(StorePolicy.Unavailable(emptySet()), memory.finish(memory.begin(), StorePolicy.Unavailable(emptySet())))
    }

    @Test fun staleObservationAndConfirmedLegacyOrAbsence() {
        val memory = StorePolicyMemory()
        val old = memory.begin()
        val current = memory.begin()
        assertEquals(known(), memory.finish(current, known(), "install"))
        assertEquals(StorePolicy.Unavailable(restricted), memory.finish(old, StorePolicy.Absent))
        assertEquals(StorePolicy.Unavailable(restricted), memory.finish(memory.begin(), StorePolicy.Legacy))
        assertEquals(StorePolicy.Unavailable(restricted), memory.finish(memory.begin(), StorePolicy.Absent))
        assertEquals(restricted, memory.currentlyBlocked())
        // A valid explicit off response—not a disappearance/downgrade—clears restrictions.
        assertEquals(emptySet<String>(), memory.finish(memory.begin(), known(false, 10), "install").blockedOrNull())
        assertEquals(StorePolicy.Unavailable(emptySet()), memory.finish(memory.begin(), StorePolicy.Absent))

        val initial = StorePolicyMemory()
        assertEquals(StorePolicy.Legacy, initial.finish(initial.begin(), StorePolicy.Legacy))
        assertEquals(StorePolicy.Absent, initial.finish(initial.begin(), StorePolicy.Absent))
        assertTrue(initial.finish(initial.begin(), StorePolicy.Unavailable(emptySet())) is StorePolicy.Unavailable)
        assertEquals(StorePolicy.Absent, initial.finish(initial.begin(), StorePolicy.Absent))
    }

    @Test fun modernProviderSeenBeforeFirstValidResponseIsNotLaterMistakenForLegacy() {
        val memory = StorePolicyMemory()
        val old = memory.begin()
        val current = memory.begin()
        // A stale worker must not mark the current producer modern.
        assertEquals(StorePolicy.Absent, memory.finish(current, StorePolicy.Absent))
        assertEquals(StorePolicy.Unavailable(emptySet()), memory.finish(old, StorePolicy.Unavailable(emptySet()), modernProducer = true))
        assertEquals(StorePolicy.Legacy, memory.finish(memory.begin(), StorePolicy.Legacy))
        assertEquals(StorePolicy.Unavailable(emptySet()), memory.finish(memory.begin(), StorePolicy.Unavailable(emptySet()), modernProducer = true))
        assertEquals(StorePolicy.Unavailable(emptySet()), memory.finish(memory.begin(), StorePolicy.Absent))
        assertEquals(StorePolicy.Unavailable(emptySet()), memory.finish(memory.begin(), StorePolicy.Legacy))
    }

    @Test fun validatedCheckpointKeepsRestrictionsAcrossNewMemoryAndOnlyValidOffClears() {
        val first = StorePolicyMemory()
        val installation = "10:20:5"
        val active = known(true, 9)
        assertEquals(active, first.finish(first.begin(), active, installation))
        val restart = StorePolicyMemory(first.snapshot())
        assertEquals(restricted, restart.currentlyBlocked())
        assertEquals(StorePolicy.Unavailable(restricted), restart.finish(restart.begin(), StorePolicy.Absent))
        assertEquals(StorePolicy.Unavailable(restricted), restart.finish(restart.begin(), StorePolicy.Legacy))
        assertEquals(StorePolicy.Unavailable(restricted), restart.finish(restart.begin(), StorePolicy.Unavailable(emptySet())))
        assertEquals(StorePolicy.Unavailable(restricted), restart.finish(restart.begin(), known(false, 8), installation))
        assertEquals(StorePolicy.Unavailable(restricted), restart.finish(restart.begin(), known(false, 9), installation))
        val off = known(false, 10)
        assertEquals(off, restart.finish(restart.begin(), off, installation))
        val afterOff = StorePolicyMemory(restart.snapshot())
        assertEquals(emptySet<String>(), afterOff.currentlyBlocked())
        assertEquals(StorePolicy.Unavailable(emptySet()), afterOff.finish(afterOff.begin(), StorePolicy.Absent))

        val marker = StorePolicyMemory(StorePolicySnapshot(seenModernProducer = true))
        assertEquals(StorePolicy.Unavailable(emptySet()), marker.finish(marker.begin(), StorePolicy.Legacy))
    }
}

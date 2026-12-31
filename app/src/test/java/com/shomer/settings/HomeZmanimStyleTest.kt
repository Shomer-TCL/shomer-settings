package com.shomer.settings

import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HomeZmanimStyleTest {
    @Test fun styleCapabilityRequiresExplicitSupportedSnapshotValue() {
        val old = Bundle().apply { putInt("card", 0) }
        assertFalse(HomeSettingsLink.supportsZmanimStyle(old))
        for (id in -1..6) {
            val snapshot = Bundle().apply { putInt(HomeSettingsLink.ZMANIM_STYLE, id) }
            assertEquals(id in 0..5, HomeSettingsLink.supportsZmanimStyle(snapshot))
        }
    }
    @Test fun stableIdsMatchLauncherContract() {
        assertEquals("zmanimStyle", HomeSettingsLink.ZMANIM_STYLE)
        assertEquals(listOf("Classic balanced", "Classic split", "Classic minimal", "Sunset outline", "Large time", "Minimal accent"),
            HomeSettingsLink.zmanimStyles)
    }
}

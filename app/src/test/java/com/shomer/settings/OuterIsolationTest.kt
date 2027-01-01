package com.shomer.settings

import android.content.Context
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OuterIsolationTest {
    private val context:Context get() = RuntimeEnvironment.getApplication()
    @Test fun incompatibleOrUnsplitDoesNotActivateMigration() {
        Settings.Secure.putString(context.contentResolver,"shomer_lock_split","0")
        assertFalse(OuterIsolation.connect(context).getBoolean("handled"))
        assertFalse(OuterIsolation.active(context))
        assertNull(OuterIsolation.id(context))
    }
    @Test fun isolatedSelectionFailsClosedWithoutSnapshot() {
        Settings.Secure.putString(context.contentResolver,"shomer_outer_isolated_v3","1")
        assertTrue(OuterIsolation.active(context))
        assertNull(OuterIsolation.id(context))
        assertTrue(runCatching { OuterIsolation.chosen(context,null) }.isFailure)
    }
}

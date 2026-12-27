package com.shomer.settings

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class NightLightTest {
    private val context = RuntimeEnvironment.getApplication()
    private val range = 2596..4082

    @Test
    fun `intensity runs from the coolest to the warmest`() {
        assertEquals(0, NightLight.intensity(4082, range))
        assertEquals(NightLight.STEPS, NightLight.intensity(2596, range))
        assertEquals(NightLight.STEPS, NightLight.intensity(1000, range))
        for (step in 0..NightLight.STEPS) assertEquals(step, NightLight.intensity(NightLight.kelvinFor(step, range), range))
    }

    @Test
    fun `times step by half an hour around the clock`() {
        val hour = 3_600_000
        assertEquals(22 * hour + hour / 2, NightLight.stepTime(22 * hour, 1))
        assertEquals(21 * hour + hour / 2, NightLight.stepTime(22 * hour, -1))
        assertEquals(23 * hour + hour / 2, NightLight.stepTime(0, -1))
        assertEquals(0, NightLight.stepTime(23 * hour + hour / 2, 1))
        // Off the step, a move lands on it.
        assertEquals(6 * hour, NightLight.stepTime(6 * hour + 10 * 60_000, -1))
        assertEquals(6 * hour + hour / 2, NightLight.stepTime(6 * hour + 10 * 60_000, 1))
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, null)
        assertEquals("6:30 AM", NightLight.timeText(context, 6 * hour + hour / 2))
    }

    @Test
    fun `the summary says when it comes on`() {
        val resolver = context.contentResolver
        Settings.Secure.putInt(resolver, NightLight.ACTIVATED, 0)
        Settings.Secure.putInt(resolver, NightLight.AUTO_MODE, NightLight.MODE_OFF)
        assertEquals("off", NightLight.summary(context))
        Settings.Secure.putInt(resolver, NightLight.AUTO_MODE, NightLight.MODE_CUSTOM)
        Settings.System.putString(resolver, Settings.System.TIME_12_24, null)
        assertEquals("off · on at 10:00 PM", NightLight.summary(context))
        Settings.System.putString(resolver, Settings.System.TIME_12_24, "24")
        assertEquals("off · on at 22:00", NightLight.summary(context))
        Settings.System.putString(resolver, Settings.System.TIME_12_24, "12")
        Settings.Secure.putInt(resolver, NightLight.AUTO_MODE, NightLight.MODE_TWILIGHT)
        Settings.Secure.putInt(resolver, NightLight.ACTIVATED, 1)
        assertEquals("on · until sunrise", NightLight.summary(context))
    }

    @Test
    fun `auto-rotate off keeps the screen upright`() {
        val resolver = context.contentResolver
        Settings.System.putInt(resolver, Settings.System.USER_ROTATION, 1)
        assertTrue(AutoRotate.set(context, false))
        assertFalse(AutoRotate.on(context))
        assertEquals(0, Settings.System.getInt(resolver, Settings.System.USER_ROTATION))
        assertTrue(AutoRotate.set(context, true))
        assertTrue(AutoRotate.on(context))
    }

    @Test
    fun `Battery saver may turn the phone dark once Settings has started`() {
        val resolver = context.contentResolver
        // SettingsApp.onCreate has run for this test already.
        assertEquals(0, Settings.Secure.getInt(resolver, SaverDark.KEY, 1))
        Settings.Secure.putInt(resolver, SaverDark.KEY, 1)
        SaverDark.repair(context)
        assertEquals(0, Settings.Secure.getInt(resolver, SaverDark.KEY, 1))
    }
}

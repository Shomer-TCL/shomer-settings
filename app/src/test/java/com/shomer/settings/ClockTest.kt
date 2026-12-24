package com.shomer.settings

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ClockTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun choose(value: String?) = Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, value)

    @Test
    fun `12-hour unless 24-hour was chosen`() {
        for (chosen in listOf(null, "12")) {
            choose(chosen)
            assertEquals(
                listOf("12:00 AM", "6:05 AM", "12:00 PM", "10:30 PM"),
                listOf(0, 365, 720, 1350).map { Clock.text(context, it) },
            )
            assertEquals("9 PM", Clock.hour(context, 21))
            assertEquals("h:mm a", Clock.pattern(context))
        }
        choose("24")
        assertEquals("22:30", Clock.text(context, 1350))
        assertEquals("00:00", Clock.text(context, 0))
    }

    @Test
    fun `typed digits become a time`() {
        assertEquals(listOf(9 * 60 + 30, 21 * 60 + 30), Clock.parse("930", false))
        assertEquals(listOf(9 * 60, 21 * 60), Clock.parse("9", false))
        assertEquals(listOf(0, 12 * 60), Clock.parse("12", false))
        assertEquals(listOf(15, 12 * 60 + 15), Clock.parse("1215", false))
        assertEquals(listOf(21 * 60 + 30), Clock.parse("2130", false))
        assertEquals(listOf(9 * 60 + 30), Clock.parse("930", true))
        for (bad in listOf("", "2460", "99", "975", "12345")) assertEquals(emptyList<Int>(), Clock.parse(bad, false))
    }

    @Test
    fun `apps from the Store aren't part of the phone, the core ones are`() {
        fun install(name: String, system: Boolean = false) = shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply {
                packageName = name
                if (system) flags = ApplicationInfo.FLAG_SYSTEM
            }
        })
        listOf("com.shomer.authenticator", "com.shomer.email.pro", "com.shomer.maps").forEach {
            install(it)
            assertFalse(it, Protect.app(context, it))
        }
        install("com.shomer.calculator", system = true)
        assertFalse(Protect.app(context, "com.shomer.calculator"))
        listOf("com.shomer.messages", "com.shomer.store", "com.shomer.romsetup", "com.android.phone", "com.tcl.thing").forEach {
            install(it)
            assertTrue(it, Protect.app(context, it))
        }
        install("org.example.maker", system = true)
        assertTrue(Protect.app(context, "org.example.maker"))
    }
}

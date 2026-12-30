package com.shomer.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import life.furrer.nine.core.ui.RowListView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ScreensTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun launch(intent: Intent): ScreenActivity =
        Robolectric.buildActivity(ScreenActivity::class.java, intent).setup().get()

    private fun texts(activity: ScreenActivity): List<String> {
        fun collect(v: View, out: MutableList<String>) {
            when (v) {
                is RowListView -> (0 until v.childCount).forEach { collect(v.getChildAt(it), out) }
                is android.widget.TextView -> out += v.text.toString()
                is ViewGroup -> (0 until v.childCount).forEach { collect(v.getChildAt(it), out) }
            }
        }
        return mutableListOf<String>().also { collect(activity.window.decorView, it) }
    }

    @Test
    fun `the main page lists the sections`() {
        val activity = launch(Intent(context, ScreenActivity::class.java))
        val shown = texts(activity)
        assertTrue(shown.contains("Settings"))
        assertTrue(shown.contains("Network & internet"))
        assertTrue(shown.contains("Bluetooth"))
    }

    @Test
    fun `navigation repeats keep the same rows while moving focus`() {
        val activity = launch(Intent(context, ScreenActivity::class.java))
        val rows = ScreenActivity::class.java.getDeclaredField("rows").apply { isAccessible = true }
        val initial = rows.get(activity)
        val before = activity.selected
        val down = KeyEvent.KEYCODE_DPAD_DOWN
        assertTrue(activity.onKeyDown(down, KeyEvent(10L, 10L, KeyEvent.ACTION_DOWN, down, 0)))
        assertTrue(activity.onKeyDown(down, KeyEvent(10L, 20L, KeyEvent.ACTION_DOWN, down, 1)))
        assertEquals(before + 2, activity.selected)
        org.junit.Assert.assertSame(initial, rows.get(activity))
        activity.refresh()
        org.junit.Assert.assertNotSame(initial, rows.get(activity))
    }

    @Test
    fun `every page opens without breaking`() {
        val names = Screens.ALL - Screens.APP
        names.forEach { name ->
            val activity = launch(ScreenActivity.intentFor(context, name))
            assertFalse("$name broke", texts(activity).contains("This page didn't open"))
        }
        val app = launch(ScreenActivity.intentFor(context, Screens.APP, context.packageName))
        assertFalse(texts(app).contains("This page didn't open"))
    }

    @Test
    fun `android settings intents open the matching page`() {
        assertEquals(Screens.WIFI to null, Screens.forIntent(Intent(Settings.ACTION_WIFI_SETTINGS)))
        assertEquals(Screens.MAIN to null, Screens.forIntent(Intent("android.settings.SOMETHING_NEW")))
        assertEquals(Screens.NIGHT_LIGHT to null, Screens.forIntent(Intent("android.settings.NIGHT_DISPLAY_SETTINGS")))
        assertEquals(Screens.WALLPAPERS to "content://media/1", Screens.forIntent(Intent(Wallpapers.ACTION, Uri.parse("content://media/1"))))
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.example"))
        assertEquals(Screens.APP to "com.example", Screens.forIntent(details))
        val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, "com.example")
        assertEquals(Screens.APP to "com.example", Screens.forIntent(notifications))
        assertEquals(Screens.APPS to null, Screens.forIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)))
    }

    @Test
    fun `app action shortcut is an explicit confirmation and protected package cannot be changed`() {
        val packageName = "com.example.synthetic"
        val pm = shadowOf(context.packageManager)
        pm.addActivityIfNotPresent(android.content.ComponentName(packageName, "$packageName.Main"))
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        assertEquals(Screens.APP_DISABLE_CONFIRM to packageName,
            Screens.forIntent(details.putExtra(Screens.EXTRA_APP_ACTION, "disable")))
        assertEquals(Screens.APP_UNINSTALL_CONFIRM to packageName,
            Screens.forIntent(details.putExtra(Screens.EXTRA_APP_ACTION, "uninstall")))
        assertEquals(Screens.APP to packageName,
            Screens.forIntent(details.putExtra(Screens.EXTRA_APP_ACTION, "unknown")))
        assertEquals(Screens.APPS to null, Screens.forIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .putExtra(Screens.EXTRA_APP_ACTION, "disable")))
        val field = ScreenActivity::class.java.getDeclaredField("rows").apply { isAccessible = true }
        for (action in listOf("disable", "uninstall")) {
            val page = launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .putExtra(Screens.EXTRA_APP_ACTION, action).setClass(context, ScreenActivity::class.java))
            val rows = (field.get(page) as List<*>).map { (it as Row).title }
            assertTrue(rows.toString(), "Cancel" in rows)
            assertEquals("Cancel", rows[page.selected])
            assertNull(shadowOf(page).nextStartedActivity)
            assertTrue(context.packageManager.getApplicationInfo(packageName, 0).enabled)
            val protected = launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                .putExtra(Screens.EXTRA_APP_ACTION, action).setClass(context, ScreenActivity::class.java))
            assertEquals(listOf("Not available", "Close"),
                (field.get(protected) as List<*>).map { (it as Row).title })
        }
    }

    /** The Store's answer about parental controls. */
    class ParentalStub : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: android.os.Bundle?) = android.os.Bundle().apply {
            putBoolean("on", on)
            putStringArrayList("blocked", ArrayList(blocked))
            putStringArrayList("car", arrayListOf("com.example.car"))
        }
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        companion object { var on = true; var blocked = listOf("com.example.blocked") }
    }

    @Test
    fun `another app asking for the page of an app parental controls keep off the phone gets nothing to open`() {
        Robolectric.setupContentProvider(ParentalStub::class.java, "com.shomer.store.parental")
        // Android does not hide them here, as with an only-in-the-car app while the car shows it.
        val pm = shadowOf(context.packageManager)
        val names = listOf("com.example.blocked", "com.example.car", "com.example.allowed")
        names.forEach { name ->
            val main = android.content.ComponentName(name, "$name.Main")
            pm.addActivityIfNotPresent(main)
            pm.addIntentFilterForActivity(main, android.content.IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addCategory(Intent.CATEGORY_DEFAULT)
            })
        }
        val field = ScreenActivity::class.java.getDeclaredField("rows").apply { isAccessible = true }
        fun rows(name: String): List<String> {
            val page = launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$name")).setClass(context, ScreenActivity::class.java))
            return (field.get(page) as List<*>).map { (it as Row).title }
        }
        ParentalStub.on = true
        assertEquals(listOf("Blocked"), rows(names[0]))
        assertEquals(listOf("Blocked"), rows(names[1]))
        assertTrue(rows(names[2]).toString(), "Open" in rows(names[2]))
        ParentalStub.on = false
        names.forEach { assertTrue("$it: ${rows(it)}", "Open" in rows(it)) }
    }

    @Test
    fun `Android's own Settings is in no list of apps and its page has no Open`() {
        val pm = shadowOf(context.packageManager)
        val names = listOf(StockSettings.PACKAGE, "com.example.plain")
        names.forEach { name ->
            val main = android.content.ComponentName(name, "$name.Main")
            pm.addActivityIfNotPresent(main)
            pm.addIntentFilterForActivity(main, android.content.IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addCategory(Intent.CATEGORY_DEFAULT)
            })
        }
        for (system in listOf(false, true)) {
            assertEquals(listOf(names[1]), Apps.list(context, system).map { it.packageName }.filter { it in names })
        }
        assertEquals(listOf(names[1]), FavoritesButton.apps(context).map { it.packageName }.filter { it in names })
        val field = ScreenActivity::class.java.getDeclaredField("rows").apply { isAccessible = true }
        fun rows(name: String) = (field.get(launch(ScreenActivity.intentFor(context, Screens.APP, name))) as List<*>).map { (it as Row).title }
        assertFalse(rows(names[0]).toString(), "Open" in rows(names[0]))
        assertTrue(rows(names[0]).toString(), "Notifications" in rows(names[0]))
        assertTrue(rows(names[1]).toString(), "Open" in rows(names[1]))
    }

    @Test
    fun `the car's page says when Car itself is blocked`() {
        Robolectric.setupContentProvider(ParentalStub::class.java, "com.shomer.store.parental")
        val field = ScreenActivity::class.java.getDeclaredField("rows").apply { isAccessible = true }
        fun rows() = (field.get(launch(ScreenActivity.intentFor(context, Screens.CAR_APPS))) as List<*>).map { (it as Row).title }
        try {
            ParentalStub.on = true
            assertEquals(listOf("The car app isn't on this phone"), rows())
            ParentalStub.blocked = listOf("com.shomer.aare")
            assertEquals(listOf("Car is blocked"), rows())
            ParentalStub.on = false
            assertEquals(listOf("The car app isn't on this phone"), rows())
        } finally {
            ParentalStub.blocked = listOf("com.example.blocked")
        }
    }

    @Test
    fun `data usage has no row for an app parental controls keep off the phone`() {
        val packages = shadowOf(context.packageManager)
        packages.setPackagesForUid(10101, "com.example.blocked")
        packages.setPackagesForUid(10102, "com.example.car")
        packages.setPackagesForUid(10103, "com.example.allowed")
        packages.setPackagesForUid(10104, "com.example.blocked", "com.example.shares")
        val usage = listOf(10101 to 50L, 10102 to 40L, 10103 to 30L, 10104 to 20L, 1000 to 10L, -4 to 5L)
        Robolectric.setupContentProvider(ParentalStub::class.java, "com.shomer.store.parental")
        ParentalStub.on = true
        assertEquals(listOf(10103, 10104, 1000, -4), DataUsage.without(context, usage, StoreControls.offThePhone(context)).map { it.first })
        ParentalStub.on = false
        assertEquals(usage, DataUsage.without(context, usage, StoreControls.offThePhone(context)))
    }

    /** Store 0.1.4: only the one-row query, and "call" is refused. */
    class OldParentalStub : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle? = throw UnsupportedOperationException("read-only")
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor? {
            if (broken) throw IllegalStateException("not now")
            return android.database.MatrixCursor(arrayOf("enabled", "blocked_packages", "revision"))
                .apply { addRow(arrayOf<Any>(enabled, "[\"com.example.blocked\"]", 3L)) }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        companion object { var enabled = 1; var broken = false }
    }

    @Test
    fun `Store 0_1_4 answers too, and an answer that fails keeps the last one`() {
        Robolectric.setupContentProvider(OldParentalStub::class.java, "com.shomer.store.parental")
        OldParentalStub.broken = false
        OldParentalStub.enabled = 1
        assertEquals(setOf("com.example.blocked"), StoreControls.offThePhone(context))
        OldParentalStub.broken = true
        assertEquals(setOf("com.example.blocked"), StoreControls.offThePhone(context))
        OldParentalStub.broken = false
        OldParentalStub.enabled = 0
        assertEquals(emptySet<String>(), StoreControls.offThePhone(context))
    }

    @Test
    fun `OK on a section opens its page, and Back closes a page`() {
        val activity = launch(Intent(context, ScreenActivity::class.java))
        // OK and Back act when let go (the D-pad pattern), so each press is a down and an up.
        activity.onKeyDown(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        activity.onKeyUp(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        val next = shadowOf(activity).nextStartedActivity
        assertEquals(Screens.NETWORK, next.getStringExtra(ScreenActivity.EXTRA_SCREEN))
        activity.onKeyDown(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        activity.onKeyUp(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `another way in closes every page of the one before`() {
        val main = launch(Intent(context, ScreenActivity::class.java))
        main.open(Screens.NETWORK)
        val network = launch(shadowOf(main).nextStartedActivity)
        assertFalse(main.isFinishing)
        assertFalse(network.isFinishing)
        val wifi = launch(Intent(Settings.ACTION_WIFI_SETTINGS).setClass(context, ScreenActivity::class.java))
        assertTrue(main.isFinishing)
        assertTrue(network.isFinishing)
        val again = launch(Intent(context, ScreenActivity::class.java))
        assertTrue(wifi.isFinishing)
        assertFalse(again.isFinishing)
    }

    @Test
    fun `a page opened again inside Settings replaces its older copy`() {
        val main = launch(Intent(context, ScreenActivity::class.java))
        main.open(Screens.BLUETOOTH)
        val bluetooth = launch(shadowOf(main).nextStartedActivity)
        bluetooth.open(Screens.SEARCH)
        val search = launch(shadowOf(bluetooth).nextStartedActivity)
        search.open(Screens.BLUETOOTH)
        assertTrue(bluetooth.isFinishing)
        assertTrue(search.isFinishing)
        assertFalse(main.isFinishing)
        val again = launch(shadowOf(search).nextStartedActivity)
        assertFalse(main.isFinishing)
        // "All settings" is the only main list: Back from it leaves Settings.
        again.open(Screens.MAIN)
        val top = launch(shadowOf(again).nextStartedActivity)
        assertTrue(main.isFinishing)
        assertTrue(again.isFinishing)
        assertFalse(top.isFinishing)
    }

    @Test
    fun `an older copy Android brings back closes itself unseen`() {
        val old = Robolectric.buildActivity(ScreenActivity::class.java, Intent(context, ScreenActivity::class.java)).setup()
        val saved = android.os.Bundle().also { old.saveInstanceState(it) }
        val same = Robolectric.buildActivity(ScreenActivity::class.java, Intent(context, ScreenActivity::class.java)).create(saved).get()
        assertFalse("the same visit comes back as it was", same.isFinishing)
        launch(Intent(Settings.ACTION_WIFI_SETTINGS).setClass(context, ScreenActivity::class.java))
        val back = Robolectric.buildActivity(ScreenActivity::class.java, Intent(context, ScreenActivity::class.java)).create(saved).get()
        assertTrue(back.isFinishing)
    }

    @Test
    fun `the new pages answer their android settings actions`() {
        assertEquals(Screens.HOTSPOT to null, Screens.forIntent(Intent("android.settings.TETHER_SETTINGS")))
        assertEquals(Screens.DND to null, Screens.forIntent(Intent("android.settings.ZEN_MODE_SETTINGS")))
        assertEquals(Screens.DATA_USAGE to null, Screens.forIntent(Intent(Settings.ACTION_DATA_USAGE_SETTINGS)))
        assertEquals(Screens.SIMS to null, Screens.forIntent(Intent("android.settings.SIM_SETTINGS")))
        assertEquals(Screens.CALLS to null, Screens.forIntent(Intent("android.settings.CALL_SETTINGS")))
        // Left out on purpose: these fall back to the main page, never a page that isn't here.
        assertEquals(Screens.MAIN to null, Screens.forIntent(Intent("android.settings.VPN_SETTINGS")))
        assertEquals(Screens.MAIN to null, Screens.forIntent(Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS")))
        assertEquals(Screens.MAIN to null, Screens.forIntent(Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS")))
    }

    @Test
    fun `search finds pages and every result is a real page`() {
        assertEquals(Screens.HOTSPOT, SearchIndex.find("hotspot").first().page)
        assertEquals(Screens.CALLS, SearchIndex.find("flip answer").first().page)
        assertTrue(SearchIndex.find("").isEmpty())
        assertTrue(SearchIndex.find("vpn").isEmpty())
        SearchIndex.ENTRIES.forEach { assertTrue("${it.page} isn't a page", it.page in Screens.ALL) }
    }

    @Test
    fun `the Favorites button opens nothing until an app is chosen`() {
        assertEquals("nothing", FavoritesButton.summary(context))
        assertTrue(FavoritesButton.choose(context, context.packageName))
        assertEquals(context.packageName, Settings.Secure.getString(context.contentResolver, "shomer_favorites_app"))
        assertTrue(FavoritesButton.choose(context, null))
        assertNull(FavoritesButton.chosen(context))
        assertEquals(Screens.FAVORITES, SearchIndex.find("favorites").first().page)
    }

    @Test
    fun `the Favorites list offers only apps the phone lets the user open`() {
        fun install(name: String, enabled: Boolean = true, browser: Boolean = false) {
            val component = android.content.ComponentName(name, "$name.Main")
            val packages = shadowOf(context.packageManager)
            packages.installPackage(android.content.pm.PackageInfo().apply {
                packageName = name
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = name
                    this.enabled = enabled
                    nonLocalizedLabel = name
                }
            })
            packages.addActivityIfNotPresent(component)
            packages.addIntentFilterForActivity(component, android.content.IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
            if (browser) packages.addIntentFilterForActivity(component, android.content.IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("http")
            })
        }
        install("com.shomer.music")
        install("com.android.settings")
        install("com.android.chrome")
        install("org.example.web", browser = true)
        install("org.example.off", enabled = false)
        val offered = FavoritesButton.apps(context).map { it.packageName }
        assertTrue("$offered", "com.shomer.music" in offered)
        listOf("com.android.settings", "com.android.chrome", "org.example.web", "org.example.off").forEach {
            assertFalse("$it offered", it in offered)
        }
    }

    @Test
    fun `the data month starts on its day, or that day last month`() {
        val now = java.util.Calendar.getInstance().apply { set(2026, java.util.Calendar.DECEMBER, 6, 12, 0, 0) }
        val start = java.util.Calendar.getInstance().apply { timeInMillis = DataUsage.cycleStart(10, now) }
        assertEquals(java.util.Calendar.NOVEMBER, start.get(java.util.Calendar.MONTH))
        assertEquals(10, start.get(java.util.Calendar.DAY_OF_MONTH))
        val early = java.util.Calendar.getInstance().apply { timeInMillis = DataUsage.cycleStart(1, now) }
        assertEquals(java.util.Calendar.DECEMBER, early.get(java.util.Calendar.MONTH))
        assertEquals(0, early.get(java.util.Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `jumping skips headers and wraps`() {
        val keys = listOf(null, 'A', 'A', null, 'B', 'C')
        assertEquals(4, jumpByKey(keys, 1, 1))
        assertEquals(5, jumpByKey(keys, 4, 1))
        assertEquals(1, jumpByKey(keys, 5, 1))
        assertNull(jumpByKey(listOf<Char?>('A', 'A'), 0, 1))
    }

    @Test
    fun `a bar shows a value on its scale`() {
        assertEquals("▮▮▮▮▮▯▯▯▯▯  5 of 10", bar(5, 10))
        assertEquals("▯▯▯▯▯▯▯▯▯▯  0 of 15", bar(0, 15))
    }

    @Test
    fun `a PIN is 4 to 16 digits`() {
        assertTrue(Lock.isValidPin("1234"))
        assertFalse(Lock.isValidPin("123"))
        assertFalse(Lock.isValidPin("12a4"))
    }

    @Test
    fun `why a PIN failed is short and plain on the page, whole in the log, and never shows the PIN`() {
        val real = java.lang.reflect.InvocationTargetException(IllegalStateException("Fail to enroll 73051 for user 0\nmore"))
        assertEquals("IllegalStateException: Fail to enroll (PIN) for user 0\nmore", Lock.details(real, listOf("73051")))
        assertEquals("the phone's lock part failed", Lock.why(real))
        assertEquals("a permission is missing", Lock.why(SecurityException("You either need MANAGE_USERS or CREATE_USERS permission to: query user")))
        assertEquals("error NullPointerException", Lock.why(NullPointerException("73051")))
        assertEquals("it lists a fingerprint reader", Lock.why(UnsupportedOperationException("the phone lists a reader: android.hardware.fingerprint")))
    }
}

package com.shomer.settings

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Looper
import android.view.KeyEvent
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice

/** The ring on the pages whose rows come, go and change places while they are open. The emulator has no other
 *  networks and no Bluetooth, so Android's answers are made up here; the pages and their keys are the real ones. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class RingTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun page(intent: Intent) = Robolectric.buildActivity(PageActivity::class.java, intent).setup().get()
    private fun page(name: String) = page(ScreenActivity.intentFor(context, name))

    private fun <T> ScreenActivity.field(name: String): T {
        @Suppress("UNCHECKED_CAST")
        return ScreenActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
    }
    private val ScreenActivity.titles get() = field<List<Row>>("rows").map { it.title }
    private val ScreenActivity.ring get() = titles[selected]
    private val ScreenActivity.message get() = field<String?>("message")

    private fun ScreenActivity.press(code: Int) {
        dispatchKeyEvent(KeyEvent(10L, 10L, KeyEvent.ACTION_DOWN, code, 0))
        dispatchKeyEvent(KeyEvent(10L, 20L, KeyEvent.ACTION_UP, code, 0))
    }
    private fun ScreenActivity.moveTo(title: String) {
        repeat(20) { if (ring != title) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(title, ring)
    }

    private fun send(intent: Intent) {
        context.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun scan(vararg found: Pair<String, Int>, caps: String = "[ESS]") {
        val wifi = context.getSystemService(WifiManager::class.java)
        shadowOf(wifi).setScanResults(found.map { (name, level) ->
            ScanResult().apply { SSID = name; BSSID = "00:00:00:00:00:01"; capabilities = caps; this.level = level; frequency = 2412 }
        })
        send(Intent(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
    }

    private fun wifi(vararg found: Pair<String, Int>, caps: String = "[ESS]"): ScreenActivity {
        @Suppress("DEPRECATION")
        context.getSystemService(WifiManager::class.java).isWifiEnabled = true
        scan(*found, caps = caps)
        return page(Screens.WIFI)
    }

    @Test
    fun `the ring stays on its network when a scan changes the order, and OK joins that one`() {
        val page = wifi("Harbor" to -40, "Cafe" to -60)
        page.moveTo("Cafe")
        scan("Cafe" to -40, "New" to -55, "Harbor" to -80)
        assertEquals(listOf("Wi-Fi", "Networks", "Cafe", "New", "Harbor"), page.titles)
        assertEquals("Cafe", page.ring)
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("${page.message}", "Cafe" in page.message.orEmpty())
    }

    @Test
    fun `when the network is gone OK does nothing, until it is back or the ring moves`() {
        val page = wifi("Harbor" to -40, "Cafe" to -50, "Library" to -80)
        page.moveTo("Cafe")
        scan("Harbor" to -40, "Library" to -80)
        assertEquals("Cafe", page.ring)
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertNull(page.message)
        assertEquals("Cafe", page.ring)
        scan("Cafe" to -40, "Harbor" to -60)
        assertEquals(listOf("Wi-Fi", "Networks", "Cafe", "Harbor"), page.titles)
        assertEquals("Cafe", page.ring)
        scan("Harbor" to -60)
        page.moveTo("Harbor")
        scan("Harbor" to -60)
        assertEquals(listOf("Wi-Fi", "Networks", "Harbor"), page.titles)
        assertEquals("Harbor", page.ring)
    }

    @Test
    fun `a network found while the ring is on the looking row does not get the ring`() {
        val page = wifi()
        page.moveTo("Looking for networks…")
        scan("Harbor" to -40)
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertNull(page.message)
        page.moveTo("Harbor")
    }

    @Test
    fun `after typing a password the ring is on the same network, not on its old place`() {
        val page = wifi("Harbor" to -40, "Cafe" to -60, caps = "[WPA2-PSK-CCMP][ESS]")
        page.moveTo("Cafe")
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        page.field<EditText>("input").setText("12345678")
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val again = shadowOf(page).nextStartedActivity
        scan("New" to -40, "Cafe" to -60, "Harbor" to -80, caps = "[WPA2-PSK-CCMP][ESS]")
        assertEquals("Cafe", page(again).ring)
    }

    private fun device(address: String, name: String, bond: Int) = ShadowBluetoothDevice.newInstance(address).also {
        shadowOf(it).setName(name)
        shadowOf(it).setBondState(bond)
    }
    private val kit = device("00:00:00:00:00:0A", "Car kit", BluetoothDevice.BOND_BONDED)
    private val headset = device("00:00:00:00:00:0B", "Headset", BluetoothDevice.BOND_BONDED)
    private val speaker = device("00:00:00:00:00:0C", "Speaker", BluetoothDevice.BOND_BONDED)
    private val phone = device("00:00:00:00:00:0D", "Another phone", BluetoothDevice.BOND_NONE)

    private fun paired(vararg devices: BluetoothDevice) {
        shadowOf(context.getSystemService(BluetoothManager::class.java).adapter).setBondedDevices(devices.toSet())
        send(Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
    }

    private fun bluetooth(vararg devices: BluetoothDevice): ScreenActivity {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(adapter).setEnabled(true)
        paired(*devices)
        return page(Screens.BLUETOOTH)
    }

    @Test
    fun `the ring stays on its paired device, and OK asks for that one`() {
        val page = bluetooth(kit, speaker)
        page.moveTo("Speaker")
        paired(kit, headset, speaker)
        assertEquals("Speaker", page.ring)
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("${page.message}", page.message != null && "Headset" !in page.message!!)
        page.moveTo("Look for devices")
        paired(kit)
        assertEquals("Look for devices", page.ring)
    }

    @Test
    fun `when the device is gone OK does nothing`() {
        val page = bluetooth(kit, headset, speaker)
        page.moveTo("Headset")
        paired(kit, speaker)
        assertEquals("Headset", page.ring)
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertNull(page.message)
        assertEquals("Headset", page.ring)
    }

    @Test
    fun `a found device keeps the ring when it is paired and moves up to the others`() {
        val page = bluetooth(kit)
        send(Intent(BluetoothDevice.ACTION_FOUND).putExtra(BluetoothDevice.EXTRA_DEVICE, phone))
        page.moveTo("Another phone")
        shadowOf(phone).setBondState(BluetoothDevice.BOND_BONDED)
        paired(kit, phone)
        assertEquals("Another phone", page.ring)
    }

    private fun carApps(page: ScreenActivity, vararg apps: Pair<String, Boolean>) {
        val screen = page.field<Screen>("screen")
        CarAppsScreen::class.java.getDeclaredField("apps").apply { isAccessible = true }
            .set(screen, apps.map { (name, chosen) -> CarApp("app.${name.lowercase()}", name, chosen, false) })
        page.refresh()
    }

    @Test
    fun `the ring stays on its car app, and OK does nothing when the app is gone`() {
        val page = page(Screens.CAR_APPS)
        carApps(page, "Waze" to true, "Games" to false, "Maps" to false)
        page.moveTo("Maps")
        carApps(page, "Maps" to true, "Waze" to true, "Games" to false)
        assertEquals("Maps", page.ring)
        carApps(page, "Waze" to true, "Games" to false)
        assertEquals("Maps", page.ring)
        page.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertNull(page.message)
        assertEquals("Maps", page.ring)
    }

    @Test
    fun `a page whose rows keep their places keeps the ring by its place`() {
        val page = page(Screens.NETWORK)
        page.moveTo("Hotspot & tethering")
        val place = page.selected
        page.refresh()
        assertEquals(place, page.selected)
    }

    @Test
    fun `only the pages whose rows come and go follow a thing`() {
        val pages = Screens.ALL.filter { name -> page(name).field<List<Row>>("rows").any { it.key != null } }
        assertTrue("$pages", (pages - setOf(Screens.WIFI, Screens.BLUETOOTH, Screens.CAR_APPS)).isEmpty())
    }
}

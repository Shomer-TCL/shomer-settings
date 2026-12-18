package com.shomer.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.UserManager
import android.util.Log
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * Sharing the phone's connection: the Wi-Fi hotspot (name, password, security, band, hidden, auto
 * off, how many may join, who is on it), USB and Bluetooth tethering. Android 11 has these only as
 * @SystemApi (SoftApConfiguration, TetheringManager), reached by reflection; Settings holds
 * TETHER_PRIVILEGED, OVERRIDE_WIFI_CONFIG and NETWORK_SETTINGS in the image.
 */
object Hotspot {
    private const val TAG = "Hotspot"
    const val WIFI = 0
    const val USB = 1
    const val BLUETOOTH = 2

    // SoftApConfiguration constants (Android 11).
    const val OPEN = 0
    const val WPA2 = 1
    const val WPA3_TRANSITION = 2
    const val WPA3 = 3
    const val BAND_2GHZ = 1
    const val BAND_5GHZ = 2
    const val BAND_ANY = 3

    /** WifiManager.WIFI_AP_STATE_* : 10 disabling, 11 off, 12 enabling, 13 on, 14 failed. */
    const val AP_ENABLED = 13
    const val AP_ENABLING = 12
    const val AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    const val TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"

    fun allowed(context: Context) = !Protect.blocked(context, UserManager.DISALLOW_CONFIG_TETHERING)

    private fun wifi(context: Context) = Network.wifi(context)

    fun apState(context: Context): Int = (wifi(context)?.let { Hidden.call(it, "getWifiApState") } as? Int) ?: 11

    fun on(context: Context) = apState(context) == AP_ENABLED

    /** The hotspot's settings now, as a SoftApConfiguration (or null when Android won't say). */
    fun config(context: Context): Any? = wifi(context)?.let { Hidden.call(it, "getSoftApConfiguration") }

    fun ssid(config: Any?): String = (config?.let { Hidden.call(it, "getSsid") } as? String).orEmpty()
    fun passphrase(config: Any?): String = (config?.let { Hidden.call(it, "getPassphrase") } as? String).orEmpty()
    fun security(config: Any?): Int = (config?.let { Hidden.call(it, "getSecurityType") } as? Int) ?: WPA2
    fun band(config: Any?): Int = (config?.let { Hidden.call(it, "getBand") } as? Int) ?: BAND_2GHZ
    fun hidden(config: Any?): Boolean = (config?.let { Hidden.call(it, "isHiddenSsid") } as? Boolean) ?: false
    fun autoOff(config: Any?): Boolean = (config?.let { Hidden.call(it, "isAutoShutdownEnabled") } as? Boolean) ?: true
    fun maxClients(config: Any?): Int = (config?.let { Hidden.call(it, "getMaxNumberOfClients") } as? Int) ?: 0

    fun securityName(type: Int) = when (type) {
        OPEN -> "none (anyone may join)"
        WPA2 -> "WPA2"
        WPA3_TRANSITION -> "WPA2 / WPA3"
        WPA3 -> "WPA3"
        else -> "other"
    }

    fun bandName(band: Int) = when {
        band and BAND_5GHZ != 0 && band and BAND_2GHZ != 0 -> "2.4 or 5 GHz"
        band and BAND_5GHZ != 0 -> "5 GHz"
        else -> "2.4 GHz"
    }

    /** True when the phone can run a 5 GHz hotspot (WifiManager.is5GHzBandSupported). */
    fun has5GHz(context: Context) = runCatching { wifi(context)?.is5GHzBandSupported == true }.getOrDefault(false)

    /**
     * Changes the hotspot's settings: builds a new SoftApConfiguration from the current one with
     * [change] applied to its Builder, and hands it to WifiManager.setSoftApConfiguration. A
     * hotspot that is on picks the change up when it is next turned on; Settings restarts it.
     */
    fun update(context: Context, change: (builder: Any, builderClass: Class<*>) -> Unit): Boolean {
        val wifi = wifi(context) ?: return false
        val current = config(context) ?: return false
        return try {
            val configClass = Class.forName("android.net.wifi.SoftApConfiguration")
            val builderClass = Class.forName("android.net.wifi.SoftApConfiguration\$Builder")
            val builder = builderClass.getConstructor(configClass).newInstance(current)
            change(builder, builderClass)
            val next = builderClass.getMethod("build").invoke(builder)
            val ok = wifi.javaClass.getMethod("setSoftApConfiguration", configClass).invoke(wifi, next) as? Boolean == true
            if (ok && on(context)) restart(context)
            ok
        } catch (e: Exception) {
            Log.w(TAG, "update failed", e.cause ?: e)
            false
        }
    }

    fun setSsid(context: Context, name: String) = update(context) { b, c -> c.getMethod("setSsid", String::class.java).invoke(b, name) }

    /** Security and password together, the way SoftApConfiguration.Builder takes them. */
    fun setSecurity(context: Context, type: Int, passphrase: String?) = update(context) { b, c ->
        c.getMethod("setPassphrase", String::class.java, Hidden.INT).invoke(b, if (type == OPEN) null else passphrase, type)
    }

    fun setBand(context: Context, band: Int) = update(context) { b, c -> c.getMethod("setBand", Hidden.INT).invoke(b, band) }
    fun setHidden(context: Context, hide: Boolean) = update(context) { b, c -> c.getMethod("setHiddenSsid", Hidden.BOOLEAN).invoke(b, hide) }
    fun setAutoOff(context: Context, on: Boolean) = update(context) { b, c -> c.getMethod("setAutoShutdownEnabled", Hidden.BOOLEAN).invoke(b, on) }
    fun setMaxClients(context: Context, max: Int) = update(context) { b, c -> c.getMethod("setMaxNumberOfClients", Hidden.INT).invoke(b, max) }

    /** A password Android takes for WPA2/WPA3: 8 to 63 printable ASCII characters. */
    fun validPassword(text: String) = text.length in 8..63 && text.all { it.code in 32..126 }

    private fun tethering(context: Context): Any? = context.getSystemService("tethering")

    /**
     * TetheringManager.startTethering(TetheringRequest, Executor, StartTetheringCallback) for
     * [type] (WIFI, USB, BLUETOOTH); [done] gets true or false, on the main thread.
     */
    fun start(context: Context, type: Int, done: (Boolean) -> Unit) {
        val manager = tethering(context) ?: return done(false)
        try {
            val requestClass = Class.forName("android.net.TetheringManager\$TetheringRequest")
            val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            val builder = builderClass.getConstructor(Hidden.INT).newInstance(type)
            runCatching { builderClass.getMethod("setShouldShowEntitlementUi", Hidden.BOOLEAN).invoke(builder, false) }
            val request = builderClass.getMethod("build").invoke(builder)
            val callbackClass = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val main = context.mainExecutor
            val callback = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { _, method, _ ->
                when (method.name) {
                    "onTetheringStarted" -> main.execute { done(true) }
                    "onTetheringFailed" -> main.execute { done(false) }
                }
                null
            }
            manager.javaClass.getMethod("startTethering", requestClass, Executor::class.java, callbackClass)
                .invoke(manager, request, main, callback)
        } catch (e: Exception) {
            Log.w(TAG, "startTethering failed", e.cause ?: e)
            done(false)
        }
    }

    fun stop(context: Context, type: Int): Boolean {
        val manager = tethering(context) ?: return false
        return Hidden.run(manager, "stopTethering", Hidden.INT to type)
    }

    private fun restart(context: Context) {
        stop(context, WIFI)
        android.os.Handler(context.mainLooper).postDelayed({ start(context, WIFI) {} }, 1500)
    }

    /** The interfaces sharing now, from the sticky TETHER_STATE_CHANGED broadcast ("tetherArray").
     *  Not ConnectivityManager.getTetheredIfaces: that waits for the tethering service to bind and
     *  can hold the page (it never returns under Robolectric). */
    fun tethered(context: Context): List<String> {
        val state = runCatching { context.registerReceiver(null, IntentFilter("android.net.conn.TETHER_STATE_CHANGED")) }.getOrNull()
            ?: return emptyList()
        return state.getStringArrayListExtra("tetherArray").orEmpty()
    }

    fun usbOn(context: Context) = tethered(context).any { it.startsWith("rndis") || it.startsWith("usb") || it.startsWith("ncm") }
    fun bluetoothOn(context: Context) = tethered(context).any { it.startsWith("bt-pan") || it.startsWith("bt") }

    /** True while a USB cable to a computer is in (the sticky android.hardware.usb.action.USB_STATE). */
    fun usbConnected(context: Context): Boolean {
        val state = context.registerReceiver(null, IntentFilter("android.hardware.usb.action.USB_STATE")) ?: return false
        return state.getBooleanExtra("connected", false)
    }

    /** The text a phone camera reads to join the hotspot (the Wi-Fi QR format). */
    fun joinCode(ssid: String, password: String, security: Int, hidden: Boolean): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
        val type = if (security == OPEN) "nopass" else if (security == WPA3) "SAE" else "WPA"
        return buildString {
            append("WIFI:T:").append(type).append(";S:").append(esc(ssid)).append(";")
            if (security != OPEN) append("P:").append(esc(password)).append(";")
            if (hidden) append("H:true;")
            append(";")
        }
    }

    fun summary(context: Context): String = when {
        !allowed(context) -> Protect.NOT_ALLOWED
        on(context) -> "on: ${ssid(config(context))}"
        usbOn(context) -> "sharing over USB"
        bluetoothOn(context) -> "sharing over Bluetooth"
        else -> "off"
    }
}

/** The hotspot and tethering page. */
class HotspotScreen : Screen("Hotspot & tethering") {
    private var listening = false
    private val pendingStarts = mutableMapOf<Int, Any>()
    private val unconfirmedStarts = mutableSetOf<Int>()

    private fun observeOn(type: Int, on: Boolean): Boolean {
        if (on) {
            pendingStarts.remove(type)
            unconfirmedStarts.remove(type)
        }
        return on
    }
    private var clients: Int? = null
    private var softApCallback: Any? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (listening) refresh()
        }
    }

    override fun subtitle() = "share this phone's mobile data"

    override fun onShow() {
        if (listening) return
        val filter = IntentFilter().apply {
            addAction(Hotspot.AP_STATE_CHANGED)
            addAction(Hotspot.TETHER_STATE_CHANGED)
            addAction("android.hardware.usb.action.USB_STATE")
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        listening = true
        watchClients()
    }

    override fun onHide() {
        if (!listening) return
        runCatching { context.unregisterReceiver(receiver) }
        softApCallback?.let { cb -> Network.wifi(context)?.let { Hidden.run(it, "unregisterSoftApCallback", cb.javaClass.interfaces.first() to cb) } }
        softApCallback = null
        listening = false
    }

    /** WifiManager.registerSoftApCallback: the number of phones on the hotspot as it changes. */
    private fun watchClients() {
        val wifi = Network.wifi(context) ?: return
        try {
            val callbackClass = Class.forName("android.net.wifi.WifiManager\$SoftApCallback")
            val main = context.mainExecutor
            val cb = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { owner, method, args ->
                if (method.name == "onConnectedClientsChanged") {
                    val list = args?.firstOrNull() as? List<*>
                    main.execute {
                        if (listening && softApCallback === owner) {
                            clients = list?.size
                            refresh()
                        }
                    }
                }
                null
            }
            wifi.javaClass.getMethod("registerSoftApCallback", Executor::class.java, callbackClass).invoke(wifi, main, cb)
            softApCallback = cb
        } catch (e: Exception) {
            Log.w("Hotspot", "no SoftApCallback", e.cause ?: e)
        }
    }

    override fun rows(): List<Row> = buildList {
        if (!Hotspot.allowed(context)) {
            add(Row("Hotspot and tethering", Protect.NOT_ALLOWED))
            return@buildList
        }
        val config = Hotspot.config(context)
        val state = Hotspot.apState(context)
        val on = observeOn(Hotspot.WIFI, state == Hotspot.AP_ENABLED)
        val security = Hotspot.security(config)
        val password = Hotspot.passphrase(config)
        add(header("Wi-Fi hotspot"))
        add(Row("Wi-Fi hotspot", when {
            on -> "on"
            Hotspot.WIFI in pendingStarts || state == Hotspot.AP_ENABLING -> "turning on…"
            Hotspot.WIFI in unconfirmedStarts -> "Android didn't confirm"
            else -> "off"
        }, adjust = { toggle(Hotspot.WIFI, on) }))
        if (on) add(Row("Connected devices", clients?.let { if (it == 1) "1 device" else "$it devices" } ?: "—"))
        if (config == null) {
            add(Row("Hotspot settings", "Android didn't share them"))
        } else {
            add(Row("Hotspot name", Hotspot.ssid(config)) {
                host.ask(FieldRequest("Hotspot name", FieldKind.TEXT, Hotspot.ssid(config)) { name ->
                    val clean = name.trim()
                    when {
                        clean.isEmpty() -> say("A name is needed.")
                        clean.toByteArray().size > 32 -> say("Too long: 32 letters at most.")
                        !Hotspot.setSsid(context, clean) -> say("Android didn't change it.")
                    }
                    refresh()
                })
            })
            add(Row("Security", Hotspot.securityName(security)) {
                choose("Security", listOf(
                    "WPA2 (works with every phone)" to { setSecurity(Hotspot.WPA2, password) },
                    "WPA2 / WPA3" to { setSecurity(Hotspot.WPA3_TRANSITION, password) },
                    "WPA3 (newer phones only)" to { setSecurity(Hotspot.WPA3, password) },
                    "None: anyone may join" to { setSecurity(Hotspot.OPEN, null) },
                ))
            })
            if (security != Hotspot.OPEN) {
                add(Row("Password", if (password.isEmpty()) "not set" else "•".repeat(password.length.coerceAtMost(12))) {
                    host.ask(FieldRequest("New password (8 or more)", FieldKind.PASSWORD, "") { text ->
                        when {
                            !Hotspot.validPassword(text) -> say("8 to 63 letters, numbers or signs.")
                            !Hotspot.setSecurity(context, security, text) -> say("Android didn't change it.")
                            else -> say("Password changed.")
                        }
                        refresh()
                    })
                })
                add(Row("Show password", "on the screen, once") { if (password.isNotEmpty()) say(password) else say("No password set.") })
            }
            add(Row("Share with a QR code", "another phone's camera joins") { open(Screens.HOTSPOT_QR) })
            if (Hotspot.has5GHz(context)) {
                val band = Hotspot.band(config)
                add(Row("Band", Hotspot.bandName(band)) {
                    choose("Band", listOf(
                        "2.4 GHz (reaches further, every phone)" to { if (!Hotspot.setBand(context, Hotspot.BAND_2GHZ)) say("Android didn't change it.") },
                        "5 GHz (faster, newer phones)" to { if (!Hotspot.setBand(context, Hotspot.BAND_5GHZ)) say("Android didn't change it.") },
                        "Either" to { if (!Hotspot.setBand(context, Hotspot.BAND_ANY)) say("Android didn't change it.") },
                    ))
                })
            }
            val hidden = Hotspot.hidden(config)
            add(Row("Hide the name", onOff(hidden), adjust = { if (!Hotspot.setHidden(context, !hidden)) say("Android didn't change it.") }))
            val autoOff = Hotspot.autoOff(config)
            add(Row("Turn off when nobody's on", onOff(autoOff), adjust = { if (!Hotspot.setAutoOff(context, !autoOff)) say("Android didn't change it.") }))
            val max = Hotspot.maxClients(config)
            add(Row("Devices allowed", if (max <= 0) "no limit" else "$max", adjust = { direction ->
                val next = (max + direction).coerceIn(0, 10)
                if (next != max && !Hotspot.setMaxClients(context, next)) say("Android didn't change it.")
            }))
        }
        add(header("Tethering"))
        val usb = observeOn(Hotspot.USB, Hotspot.usbOn(context))
        add(Row("USB tethering", when {
            usb -> "on"
            Hotspot.USB in pendingStarts -> "turning on…"
            Hotspot.USB in unconfirmedStarts -> "Android didn't confirm"
            !Hotspot.usbConnected(context) -> "connect a USB cable first"
            else -> "off"
        }, adjust = {
            if (!usb && !Hotspot.usbConnected(context)) say("Connect the phone to a computer by USB first.") else toggle(Hotspot.USB, usb)
        }))
        val bt = observeOn(Hotspot.BLUETOOTH, Hotspot.bluetoothOn(context))
        add(Row("Bluetooth tethering", when {
            bt -> "on"
            Hotspot.BLUETOOTH in pendingStarts -> "turning on…"
            Hotspot.BLUETOOTH in unconfirmedStarts -> "Android didn't confirm"
            else -> "off"
        }, adjust = { toggle(Hotspot.BLUETOOTH, bt) }))
        add(Row("Data used", "this month, all apps") { open(Screens.DATA_USAGE) })
    }

    private fun setSecurity(type: Int, password: String?) {
        if (type != Hotspot.OPEN && (password == null || !Hotspot.validPassword(password))) {
            host.ask(FieldRequest("Password (8 or more)", FieldKind.PASSWORD, "") { text ->
                if (!Hotspot.validPassword(text)) say("8 to 63 letters, numbers or signs.")
                else if (!Hotspot.setSecurity(context, type, text)) say("Android didn't change it.")
                refresh()
            })
            return
        }
        if (!Hotspot.setSecurity(context, type, password)) say("Android didn't change it.")
        refresh()
    }

    private fun toggle(type: Int, on: Boolean) {
        if (on) {
            if (!Hotspot.stop(context, type)) say("Android didn't turn it off.")
            refresh()
            return
        }
        if (Network.airplane(context)) return say("Airplane mode is on.")
        if (type in unconfirmedStarts) {
            choose("Android didn't confirm. Try turning it on again?", listOf(
                "Don't retry" to {},
                "Try again" to { start(type) },
            ))
            return
        }
        start(type)
    }

    private fun start(type: Int) {
        if (!Hotspot.allowed(context)) return
        val alreadyOn = when (type) {
            Hotspot.WIFI -> Hotspot.on(context)
            Hotspot.USB -> Hotspot.usbOn(context)
            Hotspot.BLUETOOTH -> Hotspot.bluetoothOn(context)
            else -> return
        }
        if (observeOn(type, alreadyOn)) return
        if (Network.airplane(context) || type in pendingStarts ||
            (type == Hotspot.WIFI && Hotspot.apState(context) == Hotspot.AP_ENABLING)) return
        unconfirmedStarts.remove(type)
        val attempt = Any()
        pendingStarts[type] = attempt
        android.os.Handler(context.mainLooper).postDelayed({
            if (pendingStarts[type] === attempt) {
                pendingStarts.remove(type)
                unconfirmedStarts.add(type)
                if (listening) refresh()
            }
        }, 15_000L)
        Hotspot.start(context, type) { ok ->
            if (pendingStarts[type] !== attempt) return@start
            pendingStarts.remove(type)
            if (listening) {
                if (!ok) say("Android didn't turn it on. Is mobile data on?")
                refresh()
            }
        }
        refresh()
    }
}

/** The hotspot's QR code, full screen: another phone points its camera at it and joins. */
class HotspotQrScreen : Screen("Join the hotspot") {
    override fun subtitle() = "point the other phone's camera here"

    override fun rows(): List<Row> {
        val config = Hotspot.config(context) ?: run {
            host.showCode(null)
            return listOf(Row("Android didn't share the hotspot's settings"))
        }
        val ssid = Hotspot.ssid(config)
        val security = Hotspot.security(config)
        host.showCode(Hotspot.joinCode(ssid, Hotspot.passphrase(config), security, Hotspot.hidden(config)))
        return listOf(
            Row("Name", ssid),
            Row("Password", if (security == Hotspot.OPEN) "none" else Hotspot.passphrase(config)),
        )
    }

    override fun onHide() = host.showCode(null)
}

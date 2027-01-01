package com.shomer.settings

import android.app.Activity
import android.app.AutomaticZenRule
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.util.Calendar

/**
 * Do not disturb schedules on a disposable emulator, run inside the app with MANAGE_NOTIFICATIONS,
 * which the platform signature gives Settings on the phone (here borrowed from the shell): add one
 * with the keys, type its start, and see Android turn it on at its time and off after it.
 */
class ScheduleCheck : Instrumentation() {
    @Volatile private var current: Activity? = null
    private var isolation=false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        isolation=arguments?.getString("outerIsolation")=="true"
        start()
    }

    override fun callActivityOnResume(activity: Activity) {
        super.callActivityOnResume(activity)
        current = activity
    }

    override fun onStart() {
        super.onStart()
        val result = Bundle()
        val text = try {
            if(isolation) {
                uiAutomation.adoptShellPermissionIdentity("android.permission.WRITE_SECURE_SETTINGS")
                checkOuterIsolation()
                "OUTER-ISOLATION-OK: exact transferred snapshots and lock validation on Android 11"
            } else {
            uiAutomation.adoptShellPermissionIdentity("android.permission.MANAGE_NOTIFICATIONS")
            check()
            "SCHEDULES-OK: added and typed with the keys, on at its time, off after it, an old one repaired"
            }
        } catch (e: Throwable) {
            "SCHEDULES-FAILED: ${e.stackTraceToString()}"
        }
        result.putString(REPORT_KEY_STREAMRESULT, "$text\n")
        finish(Activity.RESULT_OK, result)
    }

    /** Android native bitmap/PFD/AtomicFile test. No actual handset wallpaper mutation.
     * Shell permissions are used only to set/reset the test marker in the disposable emulator. */
    private fun checkOuterIsolation() {
        val c=targetContext.applicationContext
        val folder=java.io.File(c.createDeviceProtectedStorageContext().filesDir,"outer-isolation")
        val previous=Settings.Secure.getString(c.contentResolver,"shomer_outer_isolated_v3")
        check(!folder.exists()&&previous==null)
        fun asset(n:String)=c.assets.open("shomer/$n.png").use{it.readBytes()}
        fun fd(bytes:ByteArray):ParcelFileDescriptor {
            val f=java.io.File.createTempFile("wallpaper-fixture",".png",c.cacheDir);f.writeBytes(bytes)
            return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)
        }
        fun tx(method:String,b:Bundle?=null)=OuterIsolation.transaction(c,method,b)
        fun photo(s:Bundle)=s.getParcelable<ParcelFileDescriptor>("photo")?.let {
            ParcelFileDescriptor.AutoCloseInputStream(it).use{stream->stream.readBytes()}
        }
        try {
            val main=asset("outer-light");val lock=asset("lock-dark")
            val snapshot=tx("outerBegin3",Bundle().apply {
                putParcelable("main",fd(main));putParcelable("lock",fd(lock));putInt("mainId",50);putInt("lockId",51)
            }) ?: error("snapshot")
            check(snapshot.getString("phase")=="snapshot"&&!OuterIsolation.active(c))
            val restart=tx("outer3")!!;check(restart.getString("phase")=="snapshot")
            fun ready(l:ByteArray)=tx("outerReady3",Bundle().apply{
                putInt("mainId",50);putString("mainHash",restart.getString("originalHash"));putInt("lockId",51);putParcelable("lock",fd(l))
            })
            check(ready(asset("lock-light"))==null&&!OuterIsolation.active(c))
            val good=ready(lock)?:error("ready");check(OuterIsolation.active(c)&&photo(good)!!.contentEquals(main))
            val done=tx("outerFinish3",Bundle().apply{
                putParcelable("main",fd(asset("system-fixed")));putParcelable("lock",fd(lock));putInt("lockId",51)
            })?:error("finish")
            check(done.getString("phase")=="fixed"&&photo(done)!!.contentEquals(main))
            check(photo(tx("outer3")!!)!!.contentEquals(main))
            check(OuterIsolation.chosen(c,null)!=50&&photo(tx("outer3")!!)==null)
        } finally {
            Settings.Secure.putString(c.contentResolver,"shomer_outer_isolated_v3",previous);folder.deleteRecursively()
        }
    }

    private fun check() {
        val app = targetContext.applicationContext
        val before = Dnd.rules(app).keys
        // As on the phone: the list lies on top of the main page.
        startActivitySync(Intent("android.settings.SETTINGS").setClass(app, ScreenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        startActivitySync(Intent("android.settings.ZEN_MODE_SETTINGS").setClass(app, ScreenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("Do not disturb")
        repeat(40) { sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN) }
        await("Add a schedule")
        shot("7-dnd-list")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Night")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Starts", "10:00 PM", "Ends", "7:00 AM next day")
        press(KeyEvent.KEYCODE_3)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        for (digit in "1145") sendKeyDownUpSync(KeyEvent.KEYCODE_0 + (digit - '0'))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        press(KeyEvent.KEYCODE_2)
        await("Starts", "11:45 PM")
        shot("7-dnd-schedule")
        press(KeyEvent.KEYCODE_BACK)
        await("Night", "Add a schedule", "off · during calendar events")
        shot("7-dnd-added")

        val id = (Dnd.rules(app).keys - before).single()
        val now = Calendar.getInstance().let { it[Calendar.HOUR_OF_DAY] * 60 + it[Calendar.MINUTE] }
        fun at(start: Int, end: Int) = check(Dnd.update(app, id) {
            it.conditionId = Dnd.Schedule((1..7).toSet(), (now + start) % 1440, (now + end) % 1440, false).uri()
            true
        }) { "the times weren't changed" }
        at(2, 60)
        SystemClock.sleep(3000)
        check(mode() == Dnd.OFF) { "on before its time" }
        val limit = SystemClock.elapsedRealtime() + 180_000
        while (mode() == Dnd.OFF && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(2000)
        check(mode() == Dnd.PRIORITY) { "its time came and Do not disturb is ${mode()}" }
        at(120, 180)
        SystemClock.sleep(3000)
        check(mode() == Dnd.OFF) { "still on outside its time" }
        check(Dnd.remove(app, id)) { "not deleted" }

        val old = AutomaticZenRule("Old one", Dnd.SCHEDULE_PROVIDER, ComponentName(app, ScreenActivity::class.java),
            Dnd.Schedule(setOf(7), 60, 120, true).uri(), null, android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY, false)
        val oldId = Dnd.nm(app)!!.addAutomaticZenRule(old)
        Dnd.repair(app)
        val (newId, rule) = Dnd.rules(app).entries.single { it.value.name == "Old one" }
        check(newId != oldId && rule.configurationActivity == null && !rule.isEnabled && rule.conditionId == old.conditionId) { "repaired into $rule" }
        Dnd.remove(app, newId)
        check(Dnd.rules(app).keys == before) { "schedules left behind" }
    }

    private fun mode() = Settings.Global.getInt(targetContext.contentResolver, "zen_mode", 0)

    /** One press as a real key makes it: the release carries the time of its own down. (With
     *  sendKeyDownUpSync the two times differ, and the page rightly ignores such a release.) */
    private fun press(key: Int) {
        val down = SystemClock.uptimeMillis()
        sendKeySync(KeyEvent(down, down, KeyEvent.ACTION_DOWN, key, 0))
        sendKeySync(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, key, 0))
        SystemClock.sleep(1000)
    }

    private fun await(vararg expected: String) {
        var seen = emptySet<String>()
        repeat(12) {
            runOnMainSync { seen = current?.window?.decorView?.let(::texts).orEmpty().toSet() }
            if (seen.containsAll(expected.toList())) return
            SystemClock.sleep(500)
        }
        error("expected ${expected.toList()}, on the page: $seen")
    }

    private fun texts(view: View): List<String> = when {
        !view.isShown -> emptyList()
        view is TextView -> listOf(view.text.toString())
        view is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun shot(name: String) {
        ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("screencap -p /sdcard/$name.png")).use { it.readBytes() }
    }
}

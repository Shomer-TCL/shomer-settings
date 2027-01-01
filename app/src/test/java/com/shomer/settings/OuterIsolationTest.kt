package com.shomer.settings

import android.content.Context
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OuterIsolationTest {
    private val c:Context get()=RuntimeEnvironment.getApplication()
    private fun asset(n:String)=c.assets.open("shomer/$n.png").use{it.readBytes()}
    private fun fd(bytes:ByteArray):ParcelFileDescriptor {
        val f=File.createTempFile("wallpaper-test",".png",c.cacheDir);f.writeBytes(bytes)
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)
    }
    private fun transaction(method:String,b:Bundle?=null)=OuterIsolation.transaction(c,method,b)
    private fun begin(main:ByteArray?,lock:ByteArray?,mainId:Int=11,lockId:Int=12)=transaction("outerBegin3",Bundle().apply{
        putParcelable("main",main?.let(::fd));putParcelable("lock",lock?.let(::fd));putInt("mainId",mainId);putInt("lockId",lockId)
    })
    private fun ready(state:Bundle,lock:ByteArray,lockId:Int)=transaction("outerReady3",Bundle().apply{
        putInt("mainId",state.getInt("originalId"));putString("mainHash",state.getString("originalHash"));putInt("lockId",lockId);putParcelable("lock",fd(lock))
    })
    private fun finish(main:ByteArray,lock:ByteArray,lockId:Int)=transaction("outerFinish3",Bundle().apply{
        putParcelable("main",fd(main));putParcelable("lock",fd(lock));putInt("lockId",lockId)
    })
    private fun photo(state:Bundle):ByteArray?=state.getParcelable<ParcelFileDescriptor>("photo")?.let{
        ParcelFileDescriptor.AutoCloseInputStream(it).use{stream->stream.readBytes()}
    }
    @Before fun clean(){
        File(c.createDeviceProtectedStorageContext().filesDir,"outer-isolation").deleteRecursively()
        Settings.Secure.putString(c.contentResolver,"shomer_outer_isolated_v3",null)
    }
    @Test fun absentOrOldCompanionDoesNotActivateMigration() {
        assertFalse(transaction("outer3")!!.getBoolean("handled"))
        assertFalse(OuterIsolation.active(c));assertFalse(OuterIsolation.pending(c));assertNull(OuterIsolation.id(c))
    }
    @Test fun distinctLockAndOuterPreservedExactlyBeforeCommit() {
        val main=asset("outer-light");val lock=asset("lock-dark")
        val initial=begin(main,lock)!!;assertEquals("snapshot",initial.getString("phase"))
        assertFalse(OuterIsolation.active(c));assertTrue(OuterIsolation.pending(c))
        assertNull(ready(initial,asset("lock-light"),12))
        assertNull(ready(initial,lock,99));assertFalse(OuterIsolation.active(c))
        val state=ready(initial,lock,12)!!;assertTrue(state.getBoolean("handled"));assertArrayEquals(main,photo(state))
        assertEquals(11,OuterIsolation.id(c));assertTrue(OuterIsolation.pending(c))
        assertNull(finish(asset("system-fixed"),asset("lock-light"),12))
        val done=finish(asset("system-fixed"),lock,12)!!;assertEquals("fixed",done.getString("phase"));assertArrayEquals(main,photo(done))
        assertFalse(OuterIsolation.pending(c));assertArrayEquals(main,photo(transaction("outer3")!!))
        assertNotEquals(11,OuterIsolation.chosen(c,null))
        assertNull(photo(transaction("outer3")!!))
        val next=android.graphics.Bitmap.createBitmap(24,32,android.graphics.Bitmap.Config.ARGB_8888)
        next.eraseColor(0xFF2468AC.toInt())
        val nextId=OuterIsolation.chosen(c,next)
        assertEquals(nextId,OuterIsolation.id(c));assertNotNull(photo(transaction("outer3")!!))
    }
    @Test fun inheritedDefaultRequiresSeparateVerifiedLockBeforeActivation() {
        val initial=begin(null,null,mainId=0,lockId=-1)!!
        assertFalse(initial.getBoolean("handled"));assertNull(ready(initial,asset("outer-dark"),21))
        val lock=asset("lock-"+initial.getString("defaultMode")); val state=ready(initial,lock,21)!!
        assertTrue(state.getBoolean("handled"));assertNull(photo(state))
        val done=finish(asset("system-fixed"),lock,21)!!;assertNull(photo(done));assertEquals("fixed",done.getString("phase"))
    }
    @Test fun proportionalNativeScaleIsExactAndDistortionRejected() {
        fun resized(name:String,w:Int,h:Int):ByteArray {
            val raw=asset(name);val src=android.graphics.BitmapFactory.decodeByteArray(raw,0,raw.size)
            val target=android.graphics.Bitmap.createScaledBitmap(src,w,h,true)
            val out=java.io.ByteArrayOutputStream()
            assertTrue(target.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))
            if(target!==src)target.recycle();src.recycle()
            return out.toByteArray()
        }
        val initial=begin(null,null,mainId=0,lockId=-1)!!
        val lockName="lock-"+initial.getString("defaultMode")
        assertNull(ready(initial,resized(lockName,300,400).let { bytes ->
            val bitmap=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size).copy(android.graphics.Bitmap.Config.ARGB_8888,true)
            bitmap.setPixel(0,0,0xFFFF0000.toInt())
            val out=java.io.ByteArrayOutputStream();bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);bitmap.recycle();out.toByteArray()
        },21))
        assertNull(ready(initial,resized(lockName,301,400),21))
        val lock=resized(lockName,300,400)
        val state=ready(initial,lock,21)!!;assertTrue(state.getBoolean("handled"))
        assertEquals("fixed",finish(resized("system-fixed",300,400),lock,21)!!.getString("phase"))
    }
    @Test fun interruptedSnapshotReopensWithoutChangingOldSelection() {
        val main=asset("outer-light");val lock=asset("lock-light")
        begin(main,lock)!!
        val restarted=transaction("outer3")!!;assertEquals("snapshot",restarted.getString("phase"));assertFalse(restarted.getBoolean("handled"))
        assertNull(begin(asset("outer-dark"),lock));assertFalse(OuterIsolation.active(c))
        assertEquals("none",transaction("outerAbort3")!!.getString("phase"));assertFalse(OuterIsolation.pending(c))
    }
    @Test fun badSourceOrMissingStateNeverStartsMigration() {
        assertNull(begin(byteArrayOf(1,2,3),asset("lock-light")))
        assertFalse(OuterIsolation.active(c));assertFalse(OuterIsolation.pending(c))
        Settings.Secure.putString(c.contentResolver,"shomer_outer_isolated_v3","1")
        assertTrue(runCatching{OuterIsolation.chosen(c,null)}.isFailure)
    }
}

package com.shomer.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

/** Private device-protected storage. Only authenticated SystemUI supplies or verifies native
 * wallpaper bytes; Settings never needs privileged access to Android's wallpaper files.
 * All transactions run under WallpaperV2's monitor, including selection and reconciliation. */
internal object OuterIsolation {
    private const val MARKER="shomer_outer_isolated_v3"
    private const val MAX_BYTES=16_000_000
    internal data class State(val id:Int,val hash:String?,val originalId:Int,val originalHash:String?,
        val initialLockId:Int,val initialLockHash:String?,val lockId:Int,val lockHash:String?,
        val defaultMode:String,val phase:String)
    private fun dir(c:Context)=File(c.createDeviceProtectedStorageContext().filesDir,"outer-isolation")
    private fun stateFile(c:Context)=AtomicFile(File(dir(c),"state.json"))
    private fun file(c:Context,h:String)=File(dir(c),"$h.bin")
    private fun digest(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
    private fun bounded(input:InputStream):ByteArray {
        val output=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
        while(true) { val n=input.read(buf);if(n<0)break;require(n>0 && output.size()<=MAX_BYTES-n);output.write(buf,0,n) }
        require(output.size()>0);return output.toByteArray()
    }
    private fun save(c:Context,a:AtomicFile,b:ByteArray) {
        require(dir(c).isDirectory || dir(c).mkdirs())
        val out=a.startWrite()
        try { out.write(b);a.finishWrite(out) }catch(t:Throwable){a.failWrite(out);throw t}
        require(a.openRead().use{bounded(it)}.contentEquals(b))
    }
    private fun valid(b:ByteArray):Boolean {
        // Reject truncated/nonimage inputs before the platform bounds decoder.
        fun starts(vararg header:Int)=b.size>=header.size && header.indices.all{(b[it].toInt() and 255)==header[it]}
        val png=starts(137,80,78,71,13,10,26,10)
        val jpg=starts(255,216,255)
        val webp=starts(82,73,70,70)&&b.size>=12&&b.copyOfRange(8,12).contentEquals("WEBP".toByteArray())
        val bmp=starts(66,77)
        if(!(png||jpg||webp||bmp)||b.size<16)return false
        val o=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(b,0,b.size,o)
        return o.outWidth in 1..8192 && o.outHeight in 1..8192 && o.outWidth.toLong()*o.outHeight<=16_000_000
    }
    private fun retain(c:Context,b:ByteArray):String {
        require(valid(b));val h=digest(b);val f=file(c,h)
        if(!f.exists()){require(dir(c).listFiles().orEmpty().sumOf{it.length()}<=64_000_000L-b.size);save(c,AtomicFile(f),b)}
        require(digest(AtomicFile(f).openRead().use{bounded(it)})==h);return h
    }
    private fun bytes(c:Context,h:String?):ByteArray?=h?.let{
        AtomicFile(file(c,it)).openRead().use{stream->bounded(stream)}.also{data->require(valid(data) && digest(data)==it)}
    }
    private fun read(c:Context):State? {
        val f=stateFile(c);if(!f.baseFile.exists() && !File(f.baseFile.path+".bak").exists())return null
        val j=JSONObject(f.openRead().use{bounded(it)}.toString(Charsets.UTF_8));require(j.getInt("version")==3)
        fun hash(k:String)=if(j.isNull(k))null else j.getString(k).also{require(Regex("[0-9a-f]{64}").matches(it))}
        val phase=j.getString("phase");require(phase in setOf("snapshot","ready","fixed","paused"))
        val mode=j.getString("defaultMode");require(mode in setOf("light","dark"))
        return State(j.getInt("id"),hash("hash"),j.getInt("originalId"),hash("originalHash"),
            j.getInt("initialLockId"),hash("initialLockHash"),j.getInt("lockId"),hash("lockHash"),mode,phase)
    }
    private fun write(c:Context,s:State) {
        val j=JSONObject().put("version",3).put("id",s.id).put("hash",s.hash?:JSONObject.NULL)
            .put("originalId",s.originalId).put("originalHash",s.originalHash?:JSONObject.NULL)
            .put("initialLockId",s.initialLockId).put("initialLockHash",s.initialLockHash?:JSONObject.NULL)
            .put("lockId",s.lockId).put("lockHash",s.lockHash?:JSONObject.NULL)
            .put("defaultMode",s.defaultMode).put("phase",s.phase)
        save(c,stateFile(c),j.toString().toByteArray());require(read(c)==s)
    }
    private fun asset(c:Context,name:String)=c.assets.open("shomer/$name.png").use{bounded(it)}
    private fun matches(b:ByteArray?,expected:ByteArray):Boolean {
        if(b==null||!valid(b)||!valid(expected))return false
        if(b.contentEquals(expected))return true
        val o=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(b,0,b.size,o)
        if(o.outWidth !in 1..2048 || o.outHeight !in 1..2048 || o.outWidth.toLong()*o.outHeight>4_000_000)return false
        val a=BitmapFactory.decodeByteArray(b,0,b.size)?:return false;val z=BitmapFactory.decodeByteArray(expected,0,expected.size)?:return false
        var scaled:Bitmap?=null
        return try{
            if(a.width==z.width&&a.height==z.height)a.sameAs(z)
            else if(a.width!=Math.round(z.width*a.height.toFloat()/z.height))false
            else Bitmap.createScaledBitmap(z,a.width,a.height,true).also{scaled=it}.sameAs(a)
        }finally{if(scaled!=null&&scaled!==z)scaled?.recycle();a.recycle();z.recycle()}
    }
    fun compatible(c:Context)=runCatching{c.packageManager.getPackageInfo("com.android.systemui",0).longVersionCode>=202202292L}.getOrDefault(false)
    fun active(c:Context)=Settings.Secure.getString(c.contentResolver,MARKER)=="1"
    fun pending(c:Context)=runCatching{read(c)?.phase in setOf("snapshot","ready")}.getOrDefault(true)
    fun id(c:Context):Int?=if(active(c))runCatching{read(c)?.id}.getOrNull()else null
    fun picture(c:Context):Bitmap?=runCatching{
        val b=bytes(c,read(c)?.hash)?:return null
        val o=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(b,0,b.size,o)
        var sample=1;while(maxOf(o.outWidth,o.outHeight)/sample>768)sample*=2
        BitmapFactory.decodeByteArray(b,0,b.size,BitmapFactory.Options().apply{inSampleSize=sample})
    }.getOrNull()
    fun chosen(c:Context,b:Bitmap?):Int {
        require(active(c));val old=read(c)?:error("missing isolated wallpaper")
        require(old.phase in setOf("fixed","paused"))
        val h=b?.let{val out=java.io.ByteArrayOutputStream();require(it.compress(Bitmap.CompressFormat.PNG,100,out));retain(c,out.toByteArray())}
        if(h==old.hash)return old.id
        val next=old.copy(id=if(old.id>=-1)Int.MIN_VALUE+1 else Math.addExact(old.id,1),hash=h);write(c,next)
        if(old.hash!=null && old.hash !in setOf(old.originalHash,old.initialLockHash,old.lockHash,h))file(c,old.hash).delete()
        return next.id
    }
    private fun fromFd(b:Bundle,name:String):ByteArray? {
        val fd=b.getParcelable<ParcelFileDescriptor>(name)?:return null
        return ParcelFileDescriptor.AutoCloseInputStream(fd).use{bounded(it)}
    }
    private fun status(c:Context):Bundle {
        val s=read(c)?:return Bundle().apply{putBoolean("handled",false);putString("phase","none")}
        return Bundle().apply{
            putBoolean("handled",active(c));putString("phase",s.phase);putInt("originalId",s.originalId);putString("originalHash",s.originalHash)
            putInt("initialLockId",s.initialLockId);putString("initialLockHash",s.initialLockHash)
            putInt("lockId",s.lockId);putString("lockHash",s.lockHash);putString("defaultMode",s.defaultMode)
            // The only returned descriptor is the current verified outer slot, never arbitrary files.
            if(active(c)&&s.hash!=null){require(bytes(c,s.hash)!=null);putParcelable("photo",ParcelFileDescriptor.open(file(c,s.hash),ParcelFileDescriptor.MODE_READ_ONLY))}
        }
    }
    /** All native reads/writes remain in the exact signed SystemUI process. */
    fun transaction(c:Context,method:String,b:Bundle?):Bundle? {
        return try {
            val s=read(c);val active=active(c)
            when(method){
                "outer3"->status(c)
                "outerBegin3"->{
                    require(b!=null && b.keySet()==setOf("main","lock","mainId","lockId"))
                    val main=fromFd(b,"main");val lock=fromFd(b,"lock")
                    val mainId=b.getInt("mainId");val lockId=b.getInt("lockId")
                    require((lock==null)==(lockId<0))
                    val mainHash=main?.let{retain(c,it)};val lockHash=lock?.let{retain(c,it)}
                    if(s==null){require(!active);write(c,State(mainId,mainHash,mainId,mainHash,lockId,lockHash,lockId,lockHash,WallpaperV2.mode(c).key,"snapshot"))}
                    else { require(s.phase=="snapshot"&&!active&&s.originalId==mainId&&s.originalHash==mainHash)
                        if(s.initialLockId>=0)require(s.initialLockId==lockId&&s.initialLockHash==lockHash) }
                    status(c)
                }
                "outerReady3"->{
                    require(s!=null&&b!=null&&s.phase in setOf("snapshot","ready"))
                    require(b.keySet()==setOf("mainId","mainHash","lockId","lock"))
                    require(s.originalId==b.getInt("mainId")&&s.originalHash==b.getString("mainHash"))
                    val lock=fromFd(b,"lock")?:error("missing separate lock");val lockId=b.getInt("lockId");require(lockId>0)
                    if(s.initialLockId>=0)require(s.initialLockId==lockId&&s.initialLockHash==digest(lock))
                    else require(matches(lock,asset(c,"lock-${s.defaultMode}")))
                    val lockHash=retain(c,lock)
                    write(c,s.copy(phase="ready",lockId=lockId,lockHash=lockHash))
                    require(Settings.Secure.putString(c.contentResolver,MARKER,"1")&&active(c));status(c)
                }
                "outerFinish3"->{
                    require(s!=null&&active&&s.phase=="ready"&&b!=null)
                    require(b.keySet()==setOf("main","lock","lockId"))
                    val main=fromFd(b,"main");val lock=fromFd(b,"lock")?:error("missing lock")
                    require(s.lockId==b.getInt("lockId")&&s.lockHash==digest(lock))
                    require(matches(main,asset(c,"system-fixed")))
                    write(c,s.copy(phase="fixed"));status(c)
                }
                "outerAbort3"->{
                    require(b==null&&s!=null&&!active&&s.phase=="snapshot")
                    // Keep immutable snapshots. Delete only the transaction marker to unblock old settings.
                    stateFile(c).delete();status(c)
                }
                "outerPause3"->{
                    require(b==null&&s!=null&&active&&s.phase=="ready")
                    // Preserve an isolated outer even if the underlying fixed write cannot be verified.
                    write(c,s.copy(phase="paused"));status(c)
                }
                else->null
            }
        }catch(_:Exception){null}catch(_:OutOfMemoryError){null}
    }
}

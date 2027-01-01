package com.shomer.settings

import android.app.WallpaperManager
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

/** Owns only the original system and outer slots. Called under WallpaperV2's monitor.
 * No caller can choose files/bytes through IPC. The new SystemUI must request the
 * dedicated protocol before we touch Android wallpaper storage. */
internal object OuterIsolation {
    private const val MARKER = "shomer_outer_isolated_v3"
    private const val MAX_BYTES = 16_000_000
    private const val SPLIT = "shomer_lock_split"
    private const val LOCK_CHOICE = "shomer_lock_choice"
    internal data class State(val id: Int, val hash: String?, val originalId: Int,
        val originalHash: String?, val phase: String, val lockId: Int, val defaultLock: String? = null)
    private fun directory(c: Context) = File(c.createDeviceProtectedStorageContext().filesDir,"outer-isolation")
    private fun stateFile(c: Context) = AtomicFile(File(directory(c),"state.json"))
    private fun file(c: Context, h: String) = File(directory(c),"$h.bin")
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun bounded(input: InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer); if (n < 0) break
            require(n > 0 && output.size() <= MAX_BYTES - n)
            output.write(buffer,0,n)
        }
        require(output.size() > 0)
        return output.toByteArray()
    }
    private fun save(c: Context,a: AtomicFile,bytes: ByteArray) {
        require(directory(c).isDirectory || directory(c).mkdirs())
        val out = a.startWrite()
        try { out.write(bytes); a.finishWrite(out) } catch (t: Throwable) { a.failWrite(out); throw t }
        require(a.openRead().use { bounded(it) }.contentEquals(bytes))
    }
    private fun retain(c: Context, bytes: ByteArray): String {
        require(validImage(bytes))
        val h=digest(bytes); val f=file(c,h)
        if (!f.exists()) {
            require(directory(c).listFiles().orEmpty().sumOf { it.length() } <= 64_000_000L-bytes.size)
            save(c,AtomicFile(f),bytes)
        }
        require(digest(AtomicFile(f).openRead().use { bounded(it) }) == h)
        return h
    }
    private fun validImage(bytes: ByteArray): Boolean {
        val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        return options.outWidth in 1..8192 && options.outHeight in 1..8192 &&
            options.outWidth.toLong()*options.outHeight <= 16_000_000
    }
    private fun read(c: Context): State? {
        val f=stateFile(c)
        if (!f.baseFile.exists() && !File(f.baseFile.path+".bak").exists()) return null
        val j=JSONObject(f.openRead().use { bounded(it) }.toString(Charsets.UTF_8))
        require(j.getInt("version")==3)
        fun hash(key:String)=if(j.isNull(key)) null else j.getString(key).also { require(Regex("[0-9a-f]{64}").matches(it)) }
        val phase=j.getString("phase"); require(phase in setOf("snapshot","ready","fixed"))
        return State(j.getInt("id"),hash("hash"),j.getInt("originalId"),hash("originalHash"),phase,j.getInt("lockId"),hash("defaultLock"))
    }
    private fun write(c: Context,s: State) {
        val j=JSONObject().put("version",3).put("id",s.id).put("hash",s.hash ?: JSONObject.NULL)
            .put("originalId",s.originalId).put("originalHash",s.originalHash ?: JSONObject.NULL)
            .put("phase",s.phase).put("lockId",s.lockId).put("defaultLock",s.defaultLock ?: JSONObject.NULL)
        save(c,stateFile(c),j.toString().toByteArray())
        require(read(c)==s)
    }
    private fun native(w: WallpaperManager,flag:Int): ByteArray? =
        w.getWallpaperFile(flag)?.let { ParcelFileDescriptor.AutoCloseInputStream(it).use { stream -> bounded(stream) } }
    private fun asset(c: Context,name:String) = c.assets.open("shomer/$name.png").use { bounded(it) }
    private fun matches(bytes:ByteArray?, expected:ByteArray):Boolean {
        if(bytes==null || !validImage(bytes) || !validImage(expected)) return false
        if(bytes.contentEquals(expected)) return true
        // Only a complete, unscaled, pixel-identical platform read-back is accepted.
        if(bytes.size > MAX_BYTES || expected.size > MAX_BYTES) return false
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if(bounds.outWidth.toLong()*bounds.outHeight>1_000_000) return false
        val a=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return false
        val b=BitmapFactory.decodeByteArray(expected,0,expected.size) ?: return false
        return try { a.sameAs(b) } finally { a.recycle(); b.recycle() }
    }
    private fun bytes(c: Context,h:String?):ByteArray? = h?.let {
        AtomicFile(file(c,it)).openRead().use { stream -> bounded(stream) }.also { data -> require(digest(data)==it && validImage(data)) }
    }
    fun compatible(c:Context):Boolean = runCatching {
        c.packageManager.getPackageInfo("com.android.systemui",0).longVersionCode >= 202202292L
    }.getOrDefault(false)
    fun active(c: Context):Boolean = Settings.Secure.getString(c.contentResolver,MARKER)=="1"
    fun id(c: Context):Int? = if(active(c)) runCatching { read(c)?.id }.getOrNull() else null
    fun picture(c: Context): Bitmap? = runCatching {
        val data=bytes(c,read(c)?.hash) ?: return null
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(data,0,data.size,opts)
        var sample=1; while(maxOf(opts.outWidth,opts.outHeight)/sample>768) sample*=2
        BitmapFactory.decodeByteArray(data,0,data.size,BitmapFactory.Options().apply { inSampleSize=sample })
    }.getOrNull()
    fun chosen(c:Context,b:Bitmap?): Int {
        require(active(c)); val old=read(c) ?: error("missing isolated wallpaper")
        require(old.phase in setOf("ready","fixed"))
        val h=b?.let {
            val out=java.io.ByteArrayOutputStream(); require(it.compress(Bitmap.CompressFormat.PNG,100,out)); retain(c,out.toByteArray())
        }
        if(h==old.hash) return old.id
        val next=old.copy(id=if(old.id>=-1) Int.MIN_VALUE+1 else Math.addExact(old.id,1),hash=h)
        write(c,next)
        // Original snapshot stays permanently. Remove only the previous derived outer image.
        if(old.hash!=null && old.hash!=old.originalHash && old.hash!=h) file(c,old.hash).delete()
        return next.id
    }
    /** New SystemUI has authenticated itself through the signature-protected provider.
     * Do not run during ordinary app startup or from old SystemUI. */
    fun connect(c:Context):Bundle {
        val resolver=c.contentResolver
        val w=WallpaperManager.getInstance(c)
        if(!active(c)) {
            try {
                require(c.checkSelfPermission("android.permission.READ_WALLPAPER_INTERNAL")==android.content.pm.PackageManager.PERMISSION_GRANTED)
                require(w.isWallpaperSupported && w.isSetWallpaperAllowed && !Protect.blocked(c,android.os.UserManager.DISALLOW_SET_WALLPAPER))
                // Existing TCL split runs first. Unsplit or unsupported legacy state is not safe to migrate.
                require(Settings.Secure.getString(resolver,SPLIT)=="1")
                val systemId=w.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                val oldSystem=native(w,WallpaperManager.FLAG_SYSTEM)
                val oldHash=oldSystem?.let { retain(c,it) }
                var s=read(c)
                if(s==null) {
                    s=State(systemId,oldHash,systemId,oldHash,"snapshot",w.getWallpaperId(WallpaperManager.FLAG_LOCK))
                    write(c,s)
                }
                require(s.phase in setOf("snapshot","ready") && s.originalId==systemId && s.originalHash==oldHash)
                val currentLock=native(w,WallpaperManager.FLAG_LOCK)
                val currentLockId=w.getWallpaperId(WallpaperManager.FLAG_LOCK)
                if(s.phase=="snapshot" && s.lockId<0) {
                    // Persist the intended lock bytes BEFORE the first platform write.
                    if(s.defaultLock==null) {
                        require(currentLock==null && currentLockId<0)
                        val h=retain(c,asset(c,"lock-"+WallpaperV2.mode(c).key))
                        s=s.copy(defaultLock=h); write(c,s)
                    }
                    val default=bytes(c,s.defaultLock) ?: error("missing default lock")
                    var lockId=currentLockId
                    if(currentLock==null && currentLockId<0) {
                        lockId=default.inputStream().use { w.setStream(it,null,false,WallpaperManager.FLAG_LOCK) }
                        require(lockId>0 && w.getWallpaperId(WallpaperManager.FLAG_LOCK)==lockId)
                    }
                    require(lockId>0 && matches(native(w,WallpaperManager.FLAG_LOCK),default))
                    require(Settings.Secure.putString(resolver,LOCK_CHOICE,"shomer:"+lockId))
                    require(Settings.Secure.getString(resolver,LOCK_CHOICE)=="shomer:"+lockId)
                    s=s.copy(lockId=lockId)
                } else {
                    // A distinct lock remains byte-for-byte untouched.
                    require(currentLock!=null && currentLockId>=0 && s.lockId==currentLockId)
                    require(validImage(currentLock))
                }
                require(w.getWallpaperId(WallpaperManager.FLAG_SYSTEM)==systemId)
                require(native(w,WallpaperManager.FLAG_SYSTEM)?.let { digest(it) }==oldHash)
                write(c,s.copy(phase="ready"))
                require(Settings.Secure.putString(resolver,MARKER,"1") && active(c))
            } catch (_: Exception) { return Bundle().apply { putBoolean("handled",false) } }
              catch (_: OutOfMemoryError) { return Bundle().apply { putBoolean("handled",false) } }
        }
        val result=Bundle().apply { putBoolean("handled",true) }
        try {
            var s=read(c) ?: return result
            require(s.phase!="snapshot")
            val selected=bytes(c,s.hash)
            if(selected!=null) result.putParcelable("photo",ParcelFileDescriptor.open(file(c,s.hash!!),ParcelFileDescriptor.MODE_READ_ONLY))
            // Outer now reads exclusively from retained private bytes. Never call setStream before this is committed.
            val fixed=asset(c,"system-fixed")
            if(s.phase=="ready" && !Protect.blocked(c,android.os.UserManager.DISALLOW_SET_WALLPAPER)) {
                val lockId=w.getWallpaperId(WallpaperManager.FLAG_LOCK)
                val lockBytes=native(w,WallpaperManager.FLAG_LOCK) ?: error("lock not isolated")
                require(lockId>=0 && validImage(lockBytes))
                val lockHash=digest(lockBytes)
                val main=native(w,WallpaperManager.FLAG_SYSTEM)
                if(!matches(main,fixed)) {
                    require(w.getWallpaperId(WallpaperManager.FLAG_SYSTEM)==s.originalId && main?.let { digest(it) }==s.originalHash)
                    require(fixed.inputStream().use { w.setStream(it,null,false,WallpaperManager.FLAG_SYSTEM) }>0)
                }
                require(w.getWallpaperId(WallpaperManager.FLAG_LOCK)==lockId && native(w,WallpaperManager.FLAG_LOCK)?.let { digest(it) }==lockHash)
                require(matches(native(w,WallpaperManager.FLAG_SYSTEM),fixed))
                s=s.copy(phase="fixed"); write(c,s)
            }
        } catch (_: Exception) { /* retain private selection; no destructive retry */ }
          catch (_: OutOfMemoryError) {}
        return result
    }
}

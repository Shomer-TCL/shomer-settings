package com.shomer.settings

import android.app.WallpaperManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.shomer.settings.ui.Look
import java.io.InputStream
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.UserManager
import android.provider.Settings
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Six explicit slots. Native means keep the existing Android wallpaper, never infer ownership. */
internal object WallpaperChoices {
    enum class Place(val key: String, val label: String) { LOCK("lock", "Lock screen"), OUTER("outer", "Outer screen"), HOME("home", "Home") }
    enum class Mode(val key: String) { LIGHT("light"), DARK("dark") }
    enum class Scope { BOTH, LIGHT, DARK }
    const val NATIVE = "native"
    const val SHOMER = "shomer"
    const val DEFAULT_HOME = "default"
    val palette = linkedMapOf("Mist blue" to 0xFFDCE8F5.toInt(), "Soft green" to 0xFFDDE9DB.toInt(),
        "Warm sand" to 0xFFF2E5D3.toInt(), "Soft lavender" to 0xFFE5DFEF.toInt(),
        "Midnight blue" to 0xFF16263B.toInt(), "Deep green" to 0xFF1B302D.toInt(),
        "Charcoal" to 0xFF20262D.toInt(), "Black" to 0xFF000000.toInt())
    fun slot(place: Place, mode: Mode) = "${place.key}_${mode.key}"
    fun default(place: Place) = if (place == Place.HOME) DEFAULT_HOME else NATIVE
    fun valid(ref: String): Boolean = ref in listOf(NATIVE, SHOMER, DEFAULT_HOME) ||
        ref.startsWith("color:") && palette.containsKey(ref.substringAfter(":")) ||
        Regex("photo:[0-9a-f]{64}").matches(ref)
    fun change(old: Map<String, String>, places: Set<Place>, scope: Scope, ref: String): Map<String, String>? {
        if (places.isEmpty() || !valid(ref) || ref == NATIVE) return null
        val modes = when (scope) { Scope.BOTH -> Mode.values().toList(); Scope.LIGHT -> listOf(Mode.LIGHT); Scope.DARK -> listOf(Mode.DARK) }
        // We cannot restore an unowned native wallpaper after changing it for only one theme.
        // The user must explicitly select both modes first, then refine either independently.
        if (scope != Scope.BOTH && places.any { p -> p != Place.HOME && Mode.values().any { old[slot(p,it)] == null || old[slot(p,it)] == NATIVE } }) return null
        if (ref == DEFAULT_HOME && places.any { it != Place.HOME }) return null
        return old.toMutableMap().apply { for (p in places) for (m in modes) put(slot(p,m), ref) }
    }
}

/** Private, device-protected normalized selected wallpaper derivatives. Never rewrites the user's source image. */
internal object WallpaperV2 {
    const val AUTHORITY = "com.shomer.settings.wallpaper.v2"
    const val PERMISSION = "com.shomer.settings.permission.WALLPAPER_V2"
    val URI: Uri = Uri.parse("content://$AUTHORITY")
    private const val CHANGED = "shomer_pictures_changed"
    private const val SPLIT = "shomer_lock_split"
    private const val LOCK_CHOICE = "shomer_lock_choice"
    private const val MAX_IMAGE = 3_200_000L
    private const val MAX_STORE = 32_000_000L
    private val worker = Executors.newSingleThreadExecutor()
    private val scheduled = AtomicBoolean()
    private val dirty = AtomicBoolean()
    data class Applied(val ref: String, val id: Int)
    data class Plan(val revision: Long = 0, val slots: Map<String,String> = emptyMap(), val applied: Map<String,Applied> = emptyMap()) {
        fun ref(p: WallpaperChoices.Place, m: WallpaperChoices.Mode) = slots[WallpaperChoices.slot(p,m)] ?: WallpaperChoices.default(p)
    }
    private fun bounded(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) { val n = input.read(buffer); if (n < 0) break; require(n > 0 && out.size() <= max - n); out.write(buffer,0,n) }
        return out.toByteArray()
    }
    private fun dir(c: Context): File = File(c.applicationContext.createDeviceProtectedStorageContext().filesDir, "wallpapers-v2")
    private fun atomic(c: Context) = AtomicFile(File(dir(c), "plan.json"))
    @Synchronized fun read(c: Context): Plan? = runCatching {
        val file = atomic(c)
        if (!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists()) return Plan()
        val bytes = file.openRead().use { input -> bounded(input,65_536) }
        require(bytes.size <= 65_536)
        val j = JSONObject(bytes.toString(Charsets.UTF_8)); require(j.getInt("version") == 2)
        val revision = j.getLong("revision"); require(revision in 0 until Long.MAX_VALUE)
        val slots = mutableMapOf<String,String>(); val saved = j.getJSONObject("slots")
        for (p in WallpaperChoices.Place.values()) for (m in WallpaperChoices.Mode.values()) {
            val k = WallpaperChoices.slot(p,m)
            if (saved.has(k)) { val ref = saved.getString(k); require(WallpaperChoices.valid(ref) && (if(p==WallpaperChoices.Place.HOME) ref!=WallpaperChoices.NATIVE else ref!=WallpaperChoices.DEFAULT_HOME)); slots[k] = ref }
        }
        require(saved.length() == slots.size)
        val applied = mutableMapOf<String,Applied>(); val entries = j.getJSONObject("applied")
        for (p in listOf(WallpaperChoices.Place.LOCK, WallpaperChoices.Place.OUTER)) if (entries.has(p.key)) {
            val entry = entries.getJSONObject(p.key); val ref = entry.getString("ref"); require(WallpaperChoices.valid(ref) && ref != WallpaperChoices.NATIVE)
            applied[p.key] = Applied(ref, entry.getInt("id"))
        }
        require(entries.length() == applied.size)
        Plan(revision,slots,applied)
    }.getOrNull()
    private fun write(c: Context, p: Plan): Boolean = runCatching {
        require(dir(c).isDirectory || dir(c).mkdirs())
        val entries = JSONObject(); p.applied.forEach { (k,v) -> entries.put(k,JSONObject().put("ref",v.ref).put("id",v.id)) }
        val bytes = JSONObject().put("version",2).put("revision",p.revision).put("slots",JSONObject(p.slots)).put("applied",entries).toString().toByteArray()
        val file = atomic(c); val out = file.startWrite()
        try { out.write(bytes); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
        true
    }.getOrDefault(false)
    fun mode(c: Context) = if (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES) WallpaperChoices.Mode.DARK else WallpaperChoices.Mode.LIGHT
    /** Read a picked photo, respecting orientation and hard pixel limits before decoding. */
    fun decode(c: Context, uri: Uri): Bitmap? = try {
        if (uri.scheme != "content") null else ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width; val h = info.size.height
            require(w > 0 && h > 0)
            var sample = 1
            while (maxOf(w,h) / sample > 768 || (w.toLong()/sample)*(h.toLong()/sample) > 589_824L) sample *= 2
            d.setTargetSampleSize(sample)
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
    @Synchronized fun storePhoto(c: Context, b: Bitmap): String? = runCatching {
        require(b.width in 1..768 && b.height in 1..768)
        require(dir(c).isDirectory || dir(c).mkdirs())
        val out = java.io.ByteArrayOutputStream(); require(b.compress(Bitmap.CompressFormat.PNG, 100, out)); val bytes = out.toByteArray()
        require(bytes.size.toLong() <= MAX_IMAGE)
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val file = File(dir(c), "$id.png")
        if (!file.exists()) {
            require(dir(c).listFiles().orEmpty().size < 128 && dir(c).listFiles().orEmpty().sumOf { it.length() } + bytes.size <= MAX_STORE)
            val atomic = AtomicFile(file); val stream = atomic.startWrite()
            try { stream.write(bytes); atomic.finishWrite(stream) } catch (e: Exception) { atomic.failWrite(stream); throw e }
        }
        "photo:$id"
    }.getOrNull()
    private fun photoFile(c: Context, ref: String): File? = if (Regex("photo:[0-9a-f]{64}").matches(ref)) File(dir(c), ref.substringAfter(":")+".png").takeIf { it.isFile && it.length() in 1..MAX_IMAGE } else null
    private fun signal(c: Context) { runCatching { c.contentResolver.notifyChange(URI, null) } }
    private fun homeCompatible(c: Context): Boolean = runCatching { val pm=c.packageManager; val p=pm.resolveContentProvider("com.shomer.launcher.home.v2",0) ?: return false; p.packageName=="com.shomer.launcher" && p.enabled && p.exported && p.readPermission=="com.shomer.launcher.permission.HOME_SETTINGS" && pm.checkPermission(PERMISSION,p.packageName)==PackageManager.PERMISSION_GRANTED && pm.checkSignatures(c.packageName,p.packageName)==PackageManager.SIGNATURE_MATCH }.getOrDefault(false)
    /** Commit the six settings atomically before applying the explicitly managed active native slots. */
    @Synchronized fun choose(c: Context, places: Set<WallpaperChoices.Place>, scope: WallpaperChoices.Scope, ref: String): String {
        if (Protect.blocked(c,UserManager.DISALLOW_SET_WALLPAPER)) return "Wallpaper is locked on this phone"
        if (places.any { it!=WallpaperChoices.Place.HOME } && (OuterIsolation.pending(c) || OuterIsolation.active(c) && !OuterIsolation.compatible(c)))
            return "Wallpaper update in progress. Restart the phone, then try again"
        if (ref.startsWith("photo:") && photoFile(c,ref) == null) return "Couldn't retain that photo"
        val old = read(c) ?: return "Wallpaper choices couldn't be read; nothing changed"
        val slots = WallpaperChoices.change(old.slots, places, scope, ref) ?: return "Set both themes first, then change either theme separately"
        val next = old.copy(revision = old.revision+1, slots = slots)
        if (!write(c,next)) return "Couldn't save wallpaper choices"
        signal(c)
        val current = mode(c)
        val affectsCurrent = scope == WallpaperChoices.Scope.BOTH || (scope == WallpaperChoices.Scope.LIGHT && current == WallpaperChoices.Mode.LIGHT) || (scope == WallpaperChoices.Scope.DARK && current == WallpaperChoices.Mode.DARK)
        if (!affectsCurrent) return "Other theme saved; it follows compatible phone software"
        val errors = apply(c, next, places, explicit = true).toMutableList()
        if (WallpaperChoices.Place.HOME in places && !homeCompatible(c)) errors += "Home needs update"
        val warning = if(scope != WallpaperChoices.Scope.BOTH && places.any { it != WallpaperChoices.Place.HOME } && Settings.Secure.getString(c.contentResolver,"shomer_wallpaper_v2") != "1") " · Auto switch needs compatible System UI" else ""
        return if (errors.isEmpty()) "${if (places.size == 1) places.first().label else "All screens"} picture set$warning" else "Choices saved. Couldn't apply: ${errors.joinToString()}"
    }
    @Synchronized fun connectOuter(c: Context,method:String,extras:Bundle?): Bundle? {
        val result=OuterIsolation.transaction(c,method,extras)
        if(OuterIsolation.active(c)) {
            val p=read(c); val old=p?.applied?.get(WallpaperChoices.Place.LOCK.key)
            val now=WallpaperManager.getInstance(c).getWallpaperId(WallpaperManager.FLAG_LOCK)
            if(p!=null && old!=null && old.id<0 && old.ref==WallpaperChoices.SHOMER && now>0 &&
                Settings.Secure.getString(c.contentResolver,LOCK_CHOICE)=="shomer:"+now)
                write(c,p.copy(applied=p.applied+(WallpaperChoices.Place.LOCK.key to Applied(old.ref,now))))
        }
        return result
    }
    private fun currentId(c:Context,w:WallpaperManager,p:WallpaperChoices.Place):Int =
        if(p==WallpaperChoices.Place.OUTER && OuterIsolation.active(c))
            OuterIsolation.id(c) ?: error("isolated outer unavailable")
        else w.getWallpaperId(flag(p))
    private fun flag(p: WallpaperChoices.Place) = if (p == WallpaperChoices.Place.LOCK) WallpaperManager.FLAG_LOCK else WallpaperManager.FLAG_SYSTEM
    private fun clear(c: Context, w: WallpaperManager, flag: Int) {
        WallpaperManager::class.java.getMethod("clearWallpaper", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(w,flag,android.os.Process.myUid()/100_000)
    }
    private fun backupNative(c: Context, w: WallpaperManager, p: WallpaperChoices.Place, id: Int) {
        // Preserve exact bytes when the platform lets Settings read them; never delete the old app's PNG copies.
        if (id < 0) return
        runCatching {
            val backup = File(dir(c), "legacy-${p.key}-$id.bin")
            if (backup.exists()) return
            w.getWallpaperFile(flag(p))?.let { fd ->
                val remaining = (MAX_STORE - dir(c).listFiles().orEmpty().sumOf { it.length() }).coerceAtMost(16_000_000L)
                ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                    if(remaining<=0) return
                    val file = AtomicFile(backup); val out = file.startWrite()
                    try {
                        val buffer = ByteArray(8192); var total=0L
                        while(true) { val n=input.read(buffer); if(n<0) break; require(n>0 && total<=remaining-n); out.write(buffer,0,n); total+=n }
                        require(total>0); file.finishWrite(out)
                    } catch(e: Exception) { file.failWrite(out); throw e }
                }
            }
        }
    }
    private fun picture(c: Context, p: WallpaperChoices.Place, ref: String, m: WallpaperChoices.Mode): Bitmap? = runCatching {
        when {
            ref.startsWith("photo:") -> photoFile(c,ref)?.let { file ->
                val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeFile(file.path,opts)
                require(opts.outWidth in 1..768 && opts.outHeight in 1..768); BitmapFactory.decodeFile(file.path)
            }
            ref.startsWith("color:") -> Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888).apply { eraseColor(WallpaperChoices.palette.getValue(ref.substringAfter(":"))) }
            ref == WallpaperChoices.SHOMER && p != WallpaperChoices.Place.HOME -> c.assets.open("shomer/${p.key}-${m.key}.png").use { BitmapFactory.decodeStream(it) }
            ref == WallpaperChoices.NATIVE && p != WallpaperChoices.Place.HOME -> {
                if(p==WallpaperChoices.Place.OUTER && OuterIsolation.active(c)) {
                    return@runCatching OuterIsolation.picture(c) ?: if(OuterIsolation.id(c)!=null && Wallpapers.kind(c,Wallpapers.Place.OUTER)==Wallpapers.Kind.SHOMER)
                        c.assets.open("shomer/outer-${m.key}.png").use(BitmapFactory::decodeStream) else null
                }
                val old = if (p == WallpaperChoices.Place.LOCK) Wallpapers.Place.LOCK else Wallpapers.Place.OUTER
                Wallpapers.picture(c,old,Wallpapers.kind(c,old))
            }
            else -> null
        }
    }.getOrNull()
    /** WallpaperManager writes only explicitly selected/previously verified slots. Unknown native changes win. */
    private fun apply(c: Context, p: Plan, places: Set<WallpaperChoices.Place>, explicit: Boolean): List<String> {
        if (Protect.blocked(c,UserManager.DISALLOW_SET_WALLPAPER)) return listOf("wallpaper locked")
        val w = WallpaperManager.getInstance(c); val current = mode(c); var plan = p
        val errors = mutableListOf<String>()
        // Outer first: Android may inherit an old system wallpaper into a missing lock file. Restore
        // only the already-separated Shomer lock default, never an unknown/unsplit native lock.
        for (place in listOf(WallpaperChoices.Place.OUTER,WallpaperChoices.Place.LOCK)) {
            if (place !in places) continue
            val ref = plan.ref(place,current)
            if (ref == WallpaperChoices.NATIVE) continue
            if(OuterIsolation.pending(c) || OuterIsolation.active(c) && !OuterIsolation.compatible(c)) { errors+=place.label; continue }
            val id = runCatching { currentId(c,w,place) }.getOrNull()
            if(id==null) { errors+=place.label; continue }
            val previous = plan.applied[place.key]
            if (!explicit && (previous == null || previous.id != id) &&
                !(place==WallpaperChoices.Place.LOCK && OuterIsolation.active(c) && previous?.ref==WallpaperChoices.SHOMER &&
                  Settings.Secure.getString(c.contentResolver,LOCK_CHOICE)=="shomer:"+id)) continue
            if (previous != null && previous.id == id && previous.ref == ref) continue
            val ok = runCatching {
                require(w.isWallpaperSupported && w.isSetWallpaperAllowed && Wallpapers.supported(c))
                val isolated=OuterIsolation.active(c)
                if (explicit && (previous == null || previous.id != id) && !(isolated && place==WallpaperChoices.Place.OUTER)) backupNative(c,w,place,id)
                val hadLock = w.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0
                if (isolated && place==WallpaperChoices.Place.OUTER) {
                    val source=if(ref==WallpaperChoices.SHOMER) null else picture(c,place,ref,current) ?: error("missing")
                    OuterIsolation.chosen(c, source?.let { Wallpapers.crop(it,256,256) })
                } else if (ref == WallpaperChoices.SHOMER && !(isolated && place==WallpaperChoices.Place.LOCK)) clear(c,w,flag(place)) else {
                    val source = picture(c,place,ref,current) ?: error("missing")
                    val target = if (place == WallpaperChoices.Place.OUTER) Wallpapers.crop(source,256,256) else Wallpapers.crop(source,240,320)
                    require(w.setBitmap(target,null,false,flag(place)) != 0)
                }
                if (!isolated && place == WallpaperChoices.Place.OUTER && !hadLock && Settings.Secure.getString(c.contentResolver,SPLIT) == "1") clear(c,w,WallpaperManager.FLAG_LOCK)
                val now = currentId(c,w,place)
                if (place == WallpaperChoices.Place.LOCK) Settings.Secure.putString(c.contentResolver,LOCK_CHOICE,(if (ref == WallpaperChoices.SHOMER) "shomer:" else "photo:")+now)
                plan = plan.copy(applied=plan.applied + (place.key to Applied(ref,now)))
                require(write(c,plan)); true
            }.getOrDefault(false)
            if (!ok) errors += place.label
        }
        if (p.applied != plan.applied) { runCatching { Settings.Secure.putString(c.contentResolver,CHANGED,System.currentTimeMillis().toString()) }; signal(c) }
        return errors
    }
    /** Same-signed SystemUI may only signal the real current global mode, not choose a picture. */
    fun reconcile(c: Context) {
        dirty.set(true)
        if (!scheduled.compareAndSet(false,true)) return
        val app = c.applicationContext
        worker.execute {
            try { while (dirty.getAndSet(false)) {
                // The remote SystemUI callback can precede this process receiving its new resources.
                Thread.sleep(300)
                synchronized(this) {
                runCatching { Settings.Secure.putString(app.contentResolver,"shomer_wallpaper_v2","1") }
                read(app)?.let { apply(app,it,WallpaperChoices.Place.values().toSet(),explicit=false) }
                }
            } }
            finally { scheduled.set(false); if (dirty.get()) reconcile(app) }
        }
    }
    @Synchronized fun manifest(c: Context, m: WallpaperChoices.Mode): Bundle? {
        val p = read(c) ?: return null; val ref = p.ref(WallpaperChoices.Place.HOME,m)
        return Bundle().apply { putBoolean("ok",true); putLong("revision",p.revision); putString("ref",ref); if (ref.startsWith("color:")) putInt("color",WallpaperChoices.palette.getValue(ref.substringAfter(":"))) }
    }
    @Synchronized fun openHome(c: Context, rev: Long, m: WallpaperChoices.Mode): ParcelFileDescriptor {
        val p = read(c) ?: throw FileNotFoundException(); if (p.revision != rev) throw FileNotFoundException()
        val file = photoFile(c,p.ref(WallpaperChoices.Place.HOME,m)) ?: throw FileNotFoundException()
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
    }
    fun replacementWarning(c: Context, places:Set<WallpaperChoices.Place>, scope:WallpaperChoices.Scope): Boolean {
        val plan=read(c) ?: return false; val mode=mode(c)
        if(scope==WallpaperChoices.Scope.LIGHT && mode!=WallpaperChoices.Mode.LIGHT || scope==WallpaperChoices.Scope.DARK && mode!=WallpaperChoices.Mode.DARK) return false
        val manager=WallpaperManager.getInstance(c)
        return places.filter { it!=WallpaperChoices.Place.HOME }.any { place ->
            val old=if(place==WallpaperChoices.Place.LOCK) Wallpapers.Place.LOCK else Wallpapers.Place.OUTER
            val id=runCatching { currentId(c,manager,place) }.getOrNull()
            (plan.ref(place,mode)==WallpaperChoices.NATIVE || plan.applied[place.key]?.id!=id) &&
                Wallpapers.kind(c,old) in listOf(Wallpapers.Kind.OTHER,Wallpapers.Kind.SAME)
        }
    }
    fun summary(c: Context,p: WallpaperChoices.Place, plan: Plan? = read(c)): String {
        if (plan == null) return "Unavailable"
        fun label(ref: String): String = when { ref == WallpaperChoices.DEFAULT_HOME -> "Original Home"; ref == WallpaperChoices.NATIVE -> {
            val old = if(p==WallpaperChoices.Place.LOCK) Wallpapers.Place.LOCK else Wallpapers.Place.OUTER
            when(Wallpapers.kind(c,old)) { Wallpapers.Kind.SHOMER -> "Shomer picture"; Wallpapers.Kind.SAME -> "Same as outer screen"; else -> "Set earlier" }
        }; ref == WallpaperChoices.SHOMER -> "Shomer picture"; ref.startsWith("color:") -> ref.substringAfter(":"); else -> "A photo" }
        val l=plan.ref(p,WallpaperChoices.Mode.LIGHT); val d=plan.ref(p,WallpaperChoices.Mode.DARK)
        val text = if(l==d) label(l) else "Light: ${label(l)} · Dark: ${label(d)}"
        if (p == WallpaperChoices.Place.HOME) return text
        val active = plan.ref(p, mode(c)); val applied = plan.applied[p.key]
        if (active != WallpaperChoices.NATIVE) {
            val id = runCatching { currentId(c,WallpaperManager.getInstance(c),p) }.getOrNull()
            if (applied == null || applied.id != id || applied.ref != active) return "$text · not applied"
        }
        return text
    }
    fun preview(c: Context, plan: Plan): Bitmap? = runCatching {
        val w=56; val h=70; val caption=14; val gap=6; val out=Bitmap.createBitmap(3*w+2*gap,h+caption,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(out); val paint=Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); val m=mode(c)
        for ((i,p) in listOf(WallpaperChoices.Place.HOME,WallpaperChoices.Place.LOCK,WallpaperChoices.Place.OUTER).withIndex()) {
            val x=i*(w+gap); val dest=Rect(x,0,x+w,h); val ref=plan.ref(p,m); val source=picture(c,p,ref,m)
            if(source!=null) canvas.drawBitmap(Wallpapers.crop(source,w,h),null,dest,paint) else { paint.color=Look.CARD2;canvas.drawRect(dest,paint) }
            paint.color=Look.DIM; paint.textSize=10f; paint.textAlign=Paint.Align.CENTER; canvas.drawText(p.key.replaceFirstChar { it.uppercase() },dest.exactCenterX(),h+11f,paint)
        }
        out
    }.getOrNull()
}

/** Only exact Launcher reads its own selected image; only exact SystemUI signals mode reconcile. */
class WallpaperV2Provider : ContentProvider() {
    override fun onCreate() = true
    private fun requireCaller(expected: String) {
        val c=context ?: throw SecurityException(); c.enforceCallingPermission(WallpaperV2.PERMISSION,"Wallpaper")
        val pm=c.packageManager
        if (callingPackage != expected || Binder.getCallingUid() != pm.getPackageUid(expected,0) || pm.checkSignatures(c.packageName,expected)!=PackageManager.SIGNATURE_MATCH) throw SecurityException("Untrusted wallpaper caller")
    }
    override fun call(method: String,arg: String?,extras: Bundle?): Bundle? = when(method) {
        "home" -> { requireCaller("com.shomer.launcher"); if (extras != null && !extras.isEmpty) null else WallpaperChoices.Mode.values().firstOrNull { it.key==arg }?.let { WallpaperV2.manifest(context!!,it) } }
        "outer3", "outerBegin3", "outerReady3", "outerFinish3", "outerAbort3", "outerPause3" -> {
            requireCaller("com.android.systemui")
            if(arg!=null) null
            else {
                val c=context!!
                val info=c.packageManager.getPackageInfo("com.android.systemui",0)
                if(info.longVersionCode<202202292L) null else {
                    val identity=Binder.clearCallingIdentity()
                    try { WallpaperV2.connectOuter(c,method,extras) } finally { Binder.restoreCallingIdentity(identity) }
                }
            }
        }
        "reconcile" -> { requireCaller("com.android.systemui"); if(arg!=null || extras!=null && !extras.isEmpty) null else { WallpaperV2.reconcile(context!!); Bundle().apply { putBoolean("ok",true) } } }
        else -> throw UnsupportedOperationException()
    }
    override fun openFile(uri: Uri,mode: String): ParcelFileDescriptor {
        requireCaller("com.shomer.launcher")
        val parts=uri.pathSegments; if(mode!="r" || uri.authority!=WallpaperV2.AUTHORITY || uri.query!=null || uri.fragment!=null || parts.size!=3 || parts[0]!="home") throw FileNotFoundException()
        val rev=parts[1].toLongOrNull() ?: throw FileNotFoundException(); val m=WallpaperChoices.Mode.values().firstOrNull { it.key==parts[2] } ?: throw FileNotFoundException()
        return WallpaperV2.openHome(context!!,rev,m)
    }
    override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,sort:String?):Cursor?=throw UnsupportedOperationException()
    override fun getType(u:Uri):String?=null
    override fun insert(u:Uri,v:ContentValues?):Uri?=throw UnsupportedOperationException()
    override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=throw UnsupportedOperationException()
    override fun delete(u:Uri,s:String?,a:Array<out String>?):Int=throw UnsupportedOperationException()
}

package com.shomer.settings

import android.app.Activity
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import android.view.Display
import com.shomer.settings.ui.Look
import com.tcl.keyguard.ShomerPicture
import java.io.File
import java.util.Date
import java.util.Locale

/**
 * The lock screen's and the outer screen's pictures, as Android's wallpaper store keeps them: the
 * lock screen's is the lock picture, the outer screen's the main one. With none stored, Shomer's
 * System UI shows its own Shomer picture there, light or dark with the phone. The two sides meet
 * only in that store and in the phone's secure settings, which other apps can't write.
 */
object Wallpapers {
    /** Another app (Shomer Gallery) hands a photo over: the page opens and asks what it is for. */
    const val ACTION = "com.shomer.settings.SET_WALLPAPER"
    const val GALLERY = "com.shomer.gallery"

    private const val TAG = "Wallpapers"
    private const val PREFS = "wallpapers"
    /** System UI looks at both pictures again when this changes. */
    private const val CHANGED = "shomer_pictures_changed"
    /** System UI's: "1" once the lock screen no longer shows the main picture. */
    private const val SPLIT = "shomer_lock_split"
    private const val BRIGHTNESS = "shomer_outer_brightness"
    const val DEFAULT_BRIGHTNESS = 80

    enum class Place(val flag: Int, val key: String, val label: String) {
        LOCK(WallpaperManager.FLAG_LOCK, "lock", "Lock screen"),
        OUTER(WallpaperManager.FLAG_SYSTEM, "outer", "Outer screen");

        /** System UI's note of what it shows there: "shomer" or "photo". */
        val shown get() = "shomer_${key}_shown"
    }

    /** What a place shows: MINE is a photo set here, OTHER one set some other way. */
    enum class Kind { SHOMER, MINE, OTHER, SAME }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun secure(context: Context, key: String): String? = Settings.Secure.getString(context.contentResolver, key)
    private fun manager(context: Context): WallpaperManager = WallpaperManager.getInstance(context.applicationContext)
    private fun copy(context: Context, place: Place) = File(context.applicationContext.filesDir, "wallpaper-${place.key}.png")

    /** Whether the phone's System UI is one with the Shomer pictures: it notes what it shows at every start. */
    fun supported(context: Context) = secure(context, Place.OUTER.shown) != null

    fun kind(context: Context, place: Place): Kind {
        val id = manager(context).getWallpaperId(place.flag)
        if (prefs(context).getInt("${place.key}_id", Int.MIN_VALUE) == id) {
            when (prefs(context).getString(place.key, null)) {
                "photo" -> if (copy(context, place).exists()) return Kind.MINE
                "shomer" -> return Kind.SHOMER
            }
        }
        if (place == Place.LOCK && id < 0 && secure(context, SPLIT) != "1") {
            return if (secure(context, place.shown) == "shomer") Kind.SHOMER else Kind.SAME
        }
        return if (secure(context, place.shown) == "shomer") Kind.SHOMER else Kind.OTHER
    }

    /** The photo set here for [place], or the Shomer picture; null for one this app has no copy of. */
    fun picture(context: Context, place: Place, kind: Kind): Bitmap? = runCatching {
        when (kind) {
            Kind.MINE -> BitmapFactory.decodeFile(copy(context, place).path)
            Kind.SHOMER -> context.assets.open("shomer/${place.key}-${if (Look.dark) "dark" else "light"}.png").use(BitmapFactory::decodeStream)
            else -> null
        }
    }.getOrNull()

    /** The photo at [uri], upright and no larger than needed. Not on the main thread. */
    fun read(context: Context, uri: Uri): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.applicationContext.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            var sample = 1
            while (minOf(info.size.width, info.size.height) / (sample * 2) >= READ_SIDE ||
                (info.size.width / sample).toLong() * (info.size.height / sample) > READ_PIXELS
            ) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
    } catch (e: Exception) {
        Log.w(TAG, "couldn't read a photo", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "a photo too large to read", e)
        null
    }

    /** Puts [photo] on [place] and leaves the other one as it is. Not on the main thread. */
    fun set(context: Context, place: Place, photo: Bitmap): Boolean = change(context, place, "photo") { manager ->
        val inner = innerSize(context)
        val made = if (place == Place.OUTER) crop(photo, OUTER_SIDE, OUTER_SIDE) else crop(photo, inner.first, inner.second)
        val hadLock = manager.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0
        if (manager.setBitmap(made, null, false, place.flag) == 0) return@change false
        // Android hands the outer picture it replaces to a lock screen that has none stored. That
        // is right only while the lock screen shows it; one with the Shomer picture keeps that.
        if (place == Place.OUTER && !hadLock && secure(context, SPLIT) == "1") clear(manager, WallpaperManager.FLAG_LOCK)
        copy(context, place).outputStream().use { made.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    }

    /** Takes the photo off [place], so the Shomer picture shows there. Not on the main thread. */
    fun useShomer(context: Context, place: Place): Boolean = change(context, place, "shomer") { manager ->
        clear(manager, place.flag)
        copy(context, place).delete()
        true
    }

    private fun change(context: Context, place: Place, kind: String, work: (WallpaperManager) -> Boolean): Boolean {
        val manager = manager(context)
        val done = try {
            manager.isWallpaperSupported && manager.isSetWallpaperAllowed && work(manager)
        } catch (e: Exception) {
            Log.w(TAG, "couldn't change the ${place.key} picture", e)
            false
        }
        val edit = prefs(context).edit()
        if (done) edit.putString(place.key, kind).putInt("${place.key}_id", manager.getWallpaperId(place.flag))
        else edit.remove(place.key)
        edit.commit()
        runCatching { Settings.Secure.putString(context.contentResolver, CHANGED, System.currentTimeMillis().toString()) }
        return done
    }

    /** Not `clear(which)`: for the main picture that stores Android's own default as a new one, on both screens. */
    private fun clear(manager: WallpaperManager, flag: Int) {
        WallpaperManager::class.java.getMethod("clearWallpaper", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(manager, flag, android.os.Process.myUid() / 100_000)
    }

    /** The inner screen, in pixels. */
    private fun innerSize(context: Context): Pair<Int, Int> {
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        context.applicationContext.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
        return minOf(size.x, size.y) to maxOf(size.x, size.y)
    }

    /** The middle of [from], filling [width] by [height]. */
    fun crop(from: Bitmap, width: Int, height: Int): Bitmap {
        val scale = minOf(from.width.toFloat() / width, from.height.toFloat() / height)
        val w = (width * scale).toInt().coerceIn(1, from.width)
        val h = (height * scale).toInt().coerceIn(1, from.height)
        val left = (from.width - w) / 2
        val top = (from.height - h) / 2
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.drawColor(0xFF000000.toInt())
            canvas.drawBitmap(from, Rect(left, top, left + w, top + h), Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    fun brightness(context: Context): Int =
        Settings.Secure.getInt(context.contentResolver, BRIGHTNESS, DEFAULT_BRIGHTNESS).coerceIn(10, 100)

    /** One step of 10 % up or down; System UI follows at once. */
    fun stepBrightness(context: Context, direction: Int): Boolean {
        val next = ((brightness(context) + 5) / 10 * 10 + direction * 10).coerceIn(10, 100)
        return Settings.Secure.putInt(context.contentResolver, BRIGHTNESS, next)
    }

    /** What the lock and the outer screen look like now, side by side; the outer one with its clock on it. */
    fun preview(context: Context): Bitmap {
        val tall = Look.px(context, 96)
        val gap = Look.px(context, 14)
        val caption = Look.px(context, 14)
        val lockWide = tall * 3 / 4
        val out = Bitmap.createBitmap(lockWide + gap + tall, tall + caption, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val lock = Rect(0, 0, lockWide, tall)
        val outer = Rect(lockWide + gap, 0, lockWide + gap + tall, tall)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Look.DIM
            textAlign = Paint.Align.CENTER
            textSize = Look.px(context, 10).toFloat()
        }
        val outerKind = kind(context, Place.OUTER)
        val outerPicture = picture(context, Place.OUTER, outerKind)
        val lockKind = kind(context, Place.LOCK)
        val lockPicture = if (lockKind == Kind.SAME) outerPicture else picture(context, Place.LOCK, lockKind)

        fun tile(place: Rect) {
            canvas.drawRect(place, Paint().apply { color = Look.CARD2 })
            canvas.drawText("No preview", place.exactCenterX(), place.exactCenterY(), words)
        }
        if (lockPicture == null) tile(lock) else canvas.drawBitmap(crop(lockPicture, lock.width(), lock.height()), null, lock, smooth)
        if (outerPicture == null) tile(outer) else {
            val made = ShomerPicture.make(outerPicture)
            canvas.drawBitmap(made.bitmap, null, outer, smooth)
            clock(context, canvas, outer, made)
        }
        val line = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = Look.LINE }
        for (place in listOf(lock, outer)) canvas.drawRect(RectF(place.left + .5f, place.top + .5f, place.right - .5f, place.bottom - .5f), line)
        canvas.drawText("Lock", lock.exactCenterX(), out.height - Look.px(context, 3).toFloat(), words)
        canvas.drawText("Outer", outer.exactCenterX(), out.height - Look.px(context, 3).toFloat(), words)
        return out
    }

    /** The outer screen's lettering where System UI has it, on a picture 128 wide. */
    private fun clock(context: Context, canvas: Canvas, place: Rect, picture: ShomerPicture) {
        val unit = place.width() / 128f
        val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (picture.darkText) ShomerPicture.DARK_TEXT else ShomerPicture.LIGHT_TEXT
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            if (picture.shaded) setShadowLayer(2f * unit, 0f, 0f, if (picture.darkText) 0xB3FFFFFF.toInt() else 0xB3000000.toInt())
        }
        val now = Date()
        fun line(pattern: String, size: Float, base: Float) {
            letters.textSize = size * unit
            canvas.drawText(DateFormat.format(pattern, now).toString().uppercase(Locale.getDefault()), place.exactCenterX(), place.top + base * unit, letters)
        }
        line("a", 10.5f, 43f)
        line(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", 29f, 73f)
        line("EEE, MMM d", 10.5f, 91f)
    }

    private const val OUTER_SIDE = 256
    private const val READ_SIDE = 320
    private const val READ_PIXELS = 4_000_000L
}

/** Display, Wallpapers: a picture for the lock screen, one for the outer screen, and the outer
 *  screen's brightness. [photo] is one another app handed over, to be used for either. */
class WallpapersScreen(private val photo: String?) : Screen("Wallpapers") {
    private val main = Handler(Looper.getMainLooper())
    var asked = false
    private var watching: ContentObserver? = null
    private var plan: WallpaperV2.Plan? = null
    private var preview: Bitmap? = null
    private var generation = 0
    private var busy = false
    private var visible = false
    private var reading = false
    private var readAgain = false
    private var pendingDelivery: (() -> Unit)? = null
    private var brightnessCheck = "OK to check"
    private var brightnessCheckBusy = false
    private var brightnessCheckEpoch = 0

    override fun hint() = "←→ change · ok open · ‹ back"
    override fun rows(): List<Row> {
        host.showPicture(preview)
        val level = Wallpapers.brightness(context)
        fun entry(p: WallpaperChoices.Place) = Row("${p.label} picture", plan?.let { WallpaperV2.summary(context,p,it) } ?: if (reading || busy) "Reading…" else "Unavailable") { ask(setOf(p)) }
        return listOf(entry(WallpaperChoices.Place.LOCK), entry(WallpaperChoices.Place.OUTER),
            Row("Outer screen brightness", if (Wallpapers.supported(context)) "▮".repeat(level/10)+"▯".repeat(10-level/10)+"  $level %" else LATER, adjust = { direction ->
                if (!Wallpapers.supported(context)) return@Row say(LATER)
                if (!locked(UserManager.DISALLOW_CONFIG_BRIGHTNESS)) save { Wallpapers.stepBrightness(context,direction) }
            }),
            entry(WallpaperChoices.Place.HOME),
            Row("All three screens", "Use one photo or color on Home, lock and outer") { ask(WallpaperChoices.Place.values().toSet()) },
            Row("Outer brightness check", brightnessCheck, key = "brightness-check") { checkOuterBrightness() })
    }
    /** Local diagnostic only; not a new setting and never changes either light. */
    private fun checkOuterBrightness() {
        if (!visible || brightnessCheckBusy) return
        brightnessCheckBusy=true
        val owner=++brightnessCheckEpoch
        val app=context.applicationContext
        brightnessCheck="Checking…"
        refresh()
        WORK.execute {
            val result=runCatching {
                val inner=Settings.System.getInt(app.contentResolver,Settings.System.SCREEN_BRIGHTNESS,-1)
                val innerText=if(inner in 1..255) "${inner*100/255}%" else "?"
                val outerText="${Wallpapers.brightness(app)}%"
                "Inner $innerText · Outer $outerText · ${CoverBrightnessCheck.check()}"
            }.getOrDefault("Check unavailable")
            main.post {
                if(owner!=brightnessCheckEpoch || !visible) return@post
                brightnessCheckBusy=false
                brightnessCheck=result
                refresh()
                if (rows().getOrNull(host.selected)?.key == "brightness-check") say(result)
            }
        }
    }
    fun themeChanged() = reloadPictures()
    private fun reloadPictures() {
        if (busy || !visible) return
        if (reading) { readAgain=true; return }
        reading=true
        val owner=generation; val app=context.applicationContext
        WORK.execute {
            val current=WallpaperV2.read(app); val picture=current?.let { WallpaperV2.preview(app,it) }
            main.post {
                reading=false
                if (owner==generation && visible && !busy) { plan=current; preview=picture; refresh() }
                if(readAgain) { readAgain=false; reloadPictures() }
            }
        }
    }
    override fun onShow() {
        visible=true
        pendingDelivery?.let { pendingDelivery=null; it() }
        watching = object : ContentObserver(main) { override fun onChange(self:Boolean)=reloadPictures() }.also { observer ->
            Wallpapers.Place.values().forEach { context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(it.shown),false,observer) }
            context.contentResolver.registerContentObserver(WallpaperV2.URI,false,observer)
        }
        reloadPictures()
        if (photo==null || asked) return
        asked=true
        val uri=Uri.parse(photo); if(uri.scheme!="content") return say(UNREAD)
        background({ WallpaperV2.decode(it,uri) }) { read ->
            if(read==null) say(UNREAD) else choose("Use this photo for", targets().map { (label,places) -> label to { usePhoto(places,WallpaperChoices.Scope.BOTH,read) } } +
                ("Different for light / dark" to { choose("Use this photo for", targets().map { (label,places) -> label to { theme(places) { scope -> usePhoto(places,scope,read) } } }) }))
        }
    }
    override fun onHide() {
        visible=false; generation++; busy=false; pendingDelivery=null
        brightnessCheckEpoch++; brightnessCheckBusy=false; brightnessCheck="OK to check"
        watching?.let { context.contentResolver.unregisterContentObserver(it) }; watching=null
    }
    private fun targets(): List<Pair<String,Set<WallpaperChoices.Place>>> = WallpaperChoices.Place.values().map { it.label to setOf(it) } + ("All three screens" to WallpaperChoices.Place.values().toSet())
    private fun theme(places:Set<WallpaperChoices.Place>, done:(WallpaperChoices.Scope)->Unit) {
        choose("Which theme?", listOf("Light only" to { done(WallpaperChoices.Scope.LIGHT) },"Dark only" to { done(WallpaperChoices.Scope.DARK) }))
    }
    private fun ask(places:Set<WallpaperChoices.Place>, scope:WallpaperChoices.Scope=WallpaperChoices.Scope.BOTH) {
        if(locked(UserManager.DISALLOW_SET_WALLPAPER) || busy) return
        val name=if(places.size==1) places.first().label else "All screens"
        val choices=mutableListOf<Pair<String,()->Unit>>(
            "Choose photo" to { pick(places,scope) },
            (if(places==setOf(WallpaperChoices.Place.HOME)) "Use original Home" else "Use Shomer picture") to { use(places,scope,if(places==setOf(WallpaperChoices.Place.HOME)) WallpaperChoices.DEFAULT_HOME else WallpaperChoices.SHOMER) },
            "Solid colors" to { choose("Choose a color",WallpaperChoices.palette.keys.map { label -> label to { use(places,scope,"color:$label") } }) })
        if(scope==WallpaperChoices.Scope.BOTH) choices += "Different for light / dark" to { theme(places) { ask(places,it) } }
        choose("$name picture",choices)
    }
    private fun pick(places:Set<WallpaperChoices.Place>,scope:WallpaperChoices.Scope) {
        picking(context).edit().putString(PICKING,places.joinToString(",") { it.name }+"|"+scope.name).apply()
        val intent=Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        val gallery=Intent(intent).setPackage(Wallpapers.GALLERY)
        host.startForResult(if(gallery.resolveActivity(context.packageManager)!=null) gallery else intent) { code,data -> picked(code,data) }
    }
    fun picked(code:Int,data:Intent?) {
        val kept=picking(context); val encoded=kept.getString(PICKING,null) ?: return
        kept.edit().remove(PICKING).apply()
        val parts=encoded.split("|"); val places=runCatching { parts[0].split(",").map { WallpaperChoices.Place.valueOf(it) }.toSet() }.getOrNull() ?: return
        val scope=runCatching { WallpaperChoices.Scope.valueOf(parts.getOrElse(1){"BOTH"}) }.getOrNull() ?: return
        val uri=data?.data?.takeIf { code==Activity.RESULT_OK && it.scheme=="content" } ?: return
        say("Reading the photo…")
        background({ WallpaperV2.decode(it,uri) }) { read -> if(read==null) say(UNREAD) else usePhoto(places,scope,read) }
    }
    private fun confirmReplacement(places:Set<WallpaperChoices.Place>,scope:WallpaperChoices.Scope,action:()->Unit) {
        if(WallpaperV2.replacementWarning(context,places,scope))
            choose("Replace an earlier wallpaper? Its own source photo is unchanged, but Android may not let us keep a copy of that wallpaper.",listOf("Replace" to action))
        else action()
    }
    private fun usePhoto(places:Set<WallpaperChoices.Place>,scope:WallpaperChoices.Scope,read:Bitmap) {
        if(locked(UserManager.DISALLOW_SET_WALLPAPER)) return
        confirmReplacement(places,scope) {
            say("Setting the picture…")
            background({ app -> WallpaperV2.storePhoto(app,read)?.let { WallpaperV2.choose(app,places,scope,it) } ?: "Couldn't save that photo" }) { say(it) }
        }
    }
    private fun use(places:Set<WallpaperChoices.Place>,scope:WallpaperChoices.Scope,ref:String) {
        if(locked(UserManager.DISALLOW_SET_WALLPAPER)) return
        confirmReplacement(places,scope) {
            say("Setting the picture…")
            background({ WallpaperV2.choose(it,places,scope,ref) }) { say(it) }
        }
    }
    private fun picking(context:Context)=context.applicationContext.getSharedPreferences("wallpapers",Context.MODE_PRIVATE)
    private fun <T> background(work:(Context)->T,done:(T)->Unit) {
        if(busy) return
        busy=true; val owner=++generation; val app=context.applicationContext
        WORK.execute {
            val answer=runCatching { work(app) }; val current=WallpaperV2.read(app); val picture=current?.let { WallpaperV2.preview(app,it) }
            main.post {
                if(owner!=generation) return@post
                val deliver = {
                    busy=false; plan=current; preview=picture
                    answer.onSuccess(done).onFailure { say("Couldn't change the picture") }; refresh()
                }
                if(visible) deliver() else pendingDelivery=deliver
            }
        }
    }
    private companion object {
        val WORK=java.util.concurrent.Executors.newSingleThreadExecutor()
        const val PICKING="picking"
        const val LATER="Comes with the next phone software"
        const val UNREAD="Couldn't read that photo"
    }
}

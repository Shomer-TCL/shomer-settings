package com.shomer.settings

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class WallpaperV2StorageTest {
    private val context:Context get() = RuntimeEnvironment.getApplication()
    @Test fun homeOnlySelectionDoesNotTouchAndroidNativeWallpaperIds() {
        val manager=WallpaperManager.getInstance(context)
        val oldLock=manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
        val oldOuter=manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val home=setOf(WallpaperChoices.Place.HOME)
        val source=Bitmap.createBitmap(32,48,Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2468AC.toInt()) }
        val ref=WallpaperV2.storePhoto(context,source)!!
        WallpaperV2.choose(context,home,WallpaperChoices.Scope.BOTH,ref)
        val plan=WallpaperV2.read(context)!!
        assertEquals(ref,plan.ref(WallpaperChoices.Place.HOME,WallpaperChoices.Mode.LIGHT))
        assertEquals(ref,plan.ref(WallpaperChoices.Place.HOME,WallpaperChoices.Mode.DARK))
        assertEquals("native",plan.ref(WallpaperChoices.Place.LOCK,WallpaperChoices.Mode.DARK))
        assertEquals(oldLock,manager.getWallpaperId(WallpaperManager.FLAG_LOCK))
        assertEquals(oldOuter,manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
    }
    @Test fun exactHomeSettingsActionOpensOnlyThatPage() {
        assertEquals(Screens.HOME_SETTINGS to null,Screens.forIntent(Intent(HomeSettingsLink.ACTION)))
    }
    @Test(expected=UnsupportedOperationException::class)
    fun wallpaperProviderHasNoRawWriteRoute() {
        WallpaperV2Provider().insert(Uri.parse("content://com.shomer.settings.wallpaper.v2/home"),ContentValues())
    }
}

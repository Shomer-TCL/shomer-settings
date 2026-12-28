package com.shomer.settings

import org.junit.Assert.*
import org.junit.Test

class WallpaperChoicesTest {
    private val all = WallpaperChoices.Place.values().toSet()
    private val photo = "photo:" + "a".repeat(64)
    @Test fun defaultKeepsNativePicturesUnmanaged() {
        assertEquals("native", WallpaperChoices.default(WallpaperChoices.Place.LOCK))
        assertEquals("native", WallpaperChoices.default(WallpaperChoices.Place.OUTER))
        assertEquals("default", WallpaperChoices.default(WallpaperChoices.Place.HOME))
    }
    @Test fun oneSourceCanFillAllSixSlotsThenSeparateOneThemeAndScreen() {
        val first = WallpaperChoices.change(emptyMap(), all, WallpaperChoices.Scope.BOTH, photo)!!
        assertEquals(6, first.size)
        assertEquals(setOf(photo),first.values.toSet())
        val second = WallpaperChoices.change(first,setOf(WallpaperChoices.Place.HOME),WallpaperChoices.Scope.DARK,"color:Black")!!
        assertEquals("color:Black",second["home_dark"])
        assertEquals(photo,second["home_light"])
        assertEquals(photo,second["outer_dark"])
        assertEquals(photo,second["lock_dark"])
        assertEquals(photo,first["home_dark"])
    }
    @Test fun unownedNativeThemeIsNotSilentlyReplacedOrInherited() {
        val lock=setOf(WallpaperChoices.Place.LOCK)
        assertNull(WallpaperChoices.change(emptyMap(),lock,WallpaperChoices.Scope.LIGHT,photo))
        val both=WallpaperChoices.change(emptyMap(),lock,WallpaperChoices.Scope.BOTH,photo)!!
        val onlyDark=WallpaperChoices.change(both,lock,WallpaperChoices.Scope.DARK,"shomer")!!
        assertEquals(photo,onlyDark["lock_light"])
        assertEquals("shomer",onlyDark["lock_dark"])
        assertFalse(onlyDark.containsKey("outer_light"))
    }
    @Test fun invalidReferencesAndWrongTargetsAreRejected() {
        for(ref in listOf("photo:../../private","color:#ff00ff","native","photo:"+"a".repeat(65)))
            assertNull(WallpaperChoices.change(emptyMap(),all,WallpaperChoices.Scope.BOTH,ref))
        assertNull(WallpaperChoices.change(emptyMap(),all,WallpaperChoices.Scope.BOTH,"default"))
        assertNotNull(WallpaperChoices.change(emptyMap(),setOf(WallpaperChoices.Place.HOME),WallpaperChoices.Scope.DARK,photo))
    }
}

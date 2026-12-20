package com.shomer.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TclDuplicateBarTest {
    @Test fun ordinaryAospOrAppViewsAreNotSuppressed() {
        assertFalse(isDuplicateTclMenuBar("android.widget.FrameLayout", 0x01020062, true))
        assertFalse(isDuplicateTclMenuBar("com.example.MenuBar", 0x01020062, true))
    }

    @Test fun exactOemClassIdAndOverlapAreAllRequired() {
        assertFalse(isDuplicateTclMenuBar("android.widget.MenuBar", 123, true))
        assertFalse(isDuplicateTclMenuBar("android.widget.MenuBar", 0x01020062, false))
        assertTrue(isDuplicateTclMenuBar("android.widget.MenuBar", 0x01020062, true))
    }
}

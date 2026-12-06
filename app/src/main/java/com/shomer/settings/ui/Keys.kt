package com.shomer.settings.ui

import android.view.KeyEvent

/** The TCL Flip 2's keys, as the Shomer launcher and the xp3 apps read them. */
object Keys {
    /** The left soft key: the options menu (KEYCODE_SOFT_LEFT; some keypads send MENU). */
    const val SOFT_LEFT = KeyEvent.KEYCODE_SOFT_LEFT
    /** The right soft key: back. */
    const val SOFT_RIGHT = KeyEvent.KEYCODE_SOFT_RIGHT

    fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
    fun isMenu(code: Int) = code == SOFT_LEFT || code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_STAR
    fun isBack(code: Int) = code == SOFT_RIGHT || code == KeyEvent.KEYCODE_BACK
}

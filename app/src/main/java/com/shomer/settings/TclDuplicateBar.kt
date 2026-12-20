package com.shomer.settings

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver

private const val TCL_DECOR_BAR_ID = 0x01020062
private const val TCL_DECOR_BAR_CLASS = "android.widget.MenuBar"

internal fun isDuplicateTclMenuBar(barClass: String, id: Int, overlapsBottom: Boolean): Boolean =
    barClass == TCL_DECOR_BAR_CLASS && id == TCL_DECOR_BAR_ID && overlapsBottom

/** Suppress only a visible TCL decor child sitting over this window's own visible bottom row. */
internal fun guardDuplicateTclMenuBar(decor: View, appBar: View) {
    val root = decor as? ViewGroup ?: return
    val ownedRect = Rect()
    val overlayRect = Rect()
    val listener = ViewTreeObserver.OnGlobalLayoutListener {
        if (appBar.rootView !== root || !appBar.isShown || !appBar.getGlobalVisibleRect(ownedRect)) {
            return@OnGlobalLayoutListener
        }
        var content = appBar
        while (content.parent !== root) {
            content = content.parent as? View ?: return@OnGlobalLayoutListener
        }
        val contentIndex = root.indexOfChild(content)
        for (index in root.childCount - 1 downTo contentIndex + 1) {
            val candidate = root.getChildAt(index)
            if (!candidate.isShown || candidate.z < content.z || candidate.bottom != root.height ||
                candidate.javaClass.name != TCL_DECOR_BAR_CLASS || candidate.id != TCL_DECOR_BAR_ID
            ) continue
            val overlapsBottom = candidate.getGlobalVisibleRect(overlayRect) && Rect.intersects(ownedRect, overlayRect)
            if (isDuplicateTclMenuBar(candidate.javaClass.name, candidate.id, overlapsBottom)) {
                candidate.visibility = View.GONE
            }
        }
    }
    var observer: ViewTreeObserver? = null
    fun attach() {
        if (observer != null) return
        observer = root.viewTreeObserver.also { it.addOnGlobalLayoutListener(listener) }
        listener.onGlobalLayout()
    }
    appBar.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = attach()
        override fun onViewDetachedFromWindow(v: View) {
            observer?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(listener)
            observer = null
        }
    })
    if (appBar.isAttachedToWindow) attach()
}

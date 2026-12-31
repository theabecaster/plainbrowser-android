package com.plainbrowser.engine.webwebview

import android.content.Context
import android.content.ContextWrapper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector

/**
 * Closes the choices of a field of [page]. The engine shows them in a window of their own, which would stay over the next tab and still fill the field. That window
 * stands on the page's [context], as no other does, and takes Escape as it takes Back: the page keeps its focus and hears no more than from a person who changes their
 * mind. Main thread.
 */
internal fun closePickers(page: View, context: Context) {
    for (root in WindowInspector.getGlobalWindowViews()) {
        if (root === page.rootView || !takesKeys(root) || !root.standsOn(context)) continue
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) root.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ESCAPE))
    }
}

/** The bar over a selection takes none, and goes with the page by itself. */
private fun takesKeys(root: View) = (root.layoutParams as? WindowManager.LayoutParams)?.run { flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE } == 0

/** The frame of a dialog has Android's own context. What is in it has the one that it was made on. */
private fun View.standsOn(wanted: Context): Boolean =
    generateSequence(context) { (it as? ContextWrapper)?.baseContext }.any { it === wanted } || this is ViewGroup && (0 until childCount).any { getChildAt(it).standsOn(wanted) }

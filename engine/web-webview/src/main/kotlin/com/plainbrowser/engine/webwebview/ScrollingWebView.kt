package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import com.plainbrowser.engine.web.EngineViewEvents

/**
 * Tells how the page itself is scrolled, and that a finger pulls it down with nothing left above. A box or a frame that scrolls inside the page is never told, and a
 * touch that the page keeps for itself pulls nothing: the engine hands on only what nobody in the page has used.
 */
@SuppressLint("ViewConstructor")
internal open class ScrollingWebView(context: Context, private val events: EngineViewEvents, private val pulled: () -> Unit) : WebView(context) {
    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        if (top != oldTop) events.scrolled(oldTop, top, computeVerticalScrollRange(), computeHorizontalScrollRange())
    }

    override fun overScrollBy(
        deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int, scrollRangeX: Int, scrollRangeY: Int, maxOverScrollX: Int, maxOverScrollY: Int, isTouchEvent: Boolean,
    ): Boolean {
        if (deltaY < 0 && scrollY + deltaY < 0) pulled()
        return super.overScrollBy(deltaX, deltaY, scrollX, scrollY, scrollRangeX, scrollRangeY, maxOverScrollX, maxOverScrollY, isTouchEvent)
    }
}

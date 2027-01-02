package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import com.plainbrowser.engine.web.PageFinds
import com.plainbrowser.engine.web.PageSearch

/** `WebView`'s own search. It has one listener and one search for each view. */
internal class WebViewSearch(private val web: WebView) : PageSearch {
    val finds = PageFinds(this)

    override fun seek(words: String) {
        web.setFindListener(finds::answered)
        web.findAllAsync(words)
    }

    override fun step(isForward: Boolean) = web.findNext(isForward)

    override fun clear() {
        web.setFindListener(null)
        web.clearMatches()
    }
}

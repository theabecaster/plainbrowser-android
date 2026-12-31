package com.plainbrowser.engine.webwebview

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebView.HitTestResult
import com.plainbrowser.core.browsercore.LinkMenuRules
import com.plainbrowser.core.browsercore.PressedElement

/**
 * A long press on a link or a picture (docs/plan/02, WE-040). The engine knows both, in a frame too, and what lies on what. Anywhere else the press stays the page's:
 * it marks text.
 */
internal class PagePresses(web: WebView, on: (PressedElement) -> Unit) {
    init {
        val answers = Handler(Looper.getMainLooper()) { message ->
            val link = message.data.getString("url")?.ifEmpty { null }
            val image = LinkMenuRules.fetchableImage(message.data.getString("src"))
            if (link != null || image != null) on(PressedElement(link, image))
            true
        }
        web.setOnLongClickListener {
            val isOurs = web.hitTestResult.type in PRESSED
            // The hit alone names the picture of a link and not the link.
            if (isOurs) web.requestFocusNodeHref(answers.obtainMessage())
            isOurs
        }
    }

    private companion object {
        val PRESSED = setOf(HitTestResult.SRC_ANCHOR_TYPE, HitTestResult.SRC_IMAGE_ANCHOR_TYPE, HitTestResult.IMAGE_TYPE, HitTestResult.EMAIL_TYPE, HitTestResult.PHONE_TYPE, HitTestResult.GEO_TYPE)
    }
}

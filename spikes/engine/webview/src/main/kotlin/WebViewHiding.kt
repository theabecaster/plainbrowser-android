package com.plainbrowser.spike.engine.webview

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import com.plainbrowser.spike.engine.Hiding

/** The hide script in every frame of this view, in a world of its own. Before the first load. */
@SuppressLint("RequiresFeature")
internal fun WebView.hidesWith(tab: Hiding.Tab) {
    val world = WebViewCompat.getExecutionWorld(this, "PlainHide")
    val everywhere = setOf("*")
    WebViewCompat.addWebMessageListener(this, "plainHide", everywhere, world) { _, message, origin, isMainFrame, proxy ->
        // The script takes the answers in the order of its questions.
        tab.ask(message.data.orEmpty(), origin.toString(), isMainFrame) { answer -> post { proxy.postMessage(answer) } }
    }
    val script = context.assets.open("hide/hide.js").use { it.readBytes().decodeToString() }
    WebViewCompat.addJavaScriptOnEvent(this, script, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, everywhere, world)
}

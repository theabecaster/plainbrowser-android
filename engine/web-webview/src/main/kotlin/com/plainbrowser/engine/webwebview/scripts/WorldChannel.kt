package com.plainbrowser.engine.webwebview.scripts

import android.webkit.WebView
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewOutcomeReceiver
import org.json.JSONObject

/**
 * One world of one document, as WebView hands it over. It alone runs a script there (`sourceRules`), and always
 * with a receiver for the outcome.
 */
internal class WorldChannel(private val proxy: JavaScriptReplyProxy) {
    fun post(text: String) = proxy.postMessage(text)

    /** [failed] hears whether the document is gone, and what the engine says. */
    fun run(script: String, failed: (Boolean, String) -> Unit, done: (String?) -> Unit) = proxy.executeJavaScript(script, object : WebViewOutcomeReceiver<String, JavaScriptExecutionException> {
        override fun onResult(result: String?) = done(result)
        override fun onError(error: JavaScriptExecutionException) = failed(error.errorType == JavaScriptExecutionException.ERROR_FRAME_DESTROYED, error.message.orEmpty())
    })
}

/** The address takes the place of a page without a world of ours: the engine's own error page, or the empty one of a new window. */
internal fun replaceEmptyPage(web: WebView, address: String, ran: () -> Unit = {}) = web.evaluateJavascript("location.replace(${JSONObject.quote(address)})") { ran() }

/** What `EmptyDocument` wants to know of the document that a new window begins with: no world of ours is in it. */
internal fun askEmptyDocument(web: WebView, script: String, answer: (String?) -> Unit) = web.evaluateJavascript(script, answer)

/** As many entries away as the list says: WebView's own step would pass some by. In another page, which came meanwhile, it does nothing. */
internal fun stepFromErrorPage(web: WebView, offset: Int) = web.evaluateJavascript("if (location.protocol === 'chrome-error:') history.go($offset)") {}

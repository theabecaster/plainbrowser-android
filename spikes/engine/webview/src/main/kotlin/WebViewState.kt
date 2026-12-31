package com.plainbrowser.spike.engine.webview

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import com.plainbrowser.spike.engine.StateEngine
import com.plainbrowser.spike.engine.StateEvents
import com.plainbrowser.spike.engine.StateTab
import com.plainbrowser.spike.engine.TabList
import org.json.JSONException
import org.json.JSONObject

/** Probe 9 on WebView. */
class WebViewStates : StateEngine {
    override fun tab(context: Context, isPrivate: Boolean, events: StateEvents): StateTab = WebViewStateTab(context, isPrivate, events)
}

@SuppressLint("RequiresFeature", "SetJavaScriptEnabled")
private class WebViewStateTab(context: Context, isPrivate: Boolean, private val events: StateEvents) : StateTab {
    private val main = Handler(Looper.getMainLooper())
    private val web = WebView(context)
    override val view get() = web
    private var page: JavaScriptReplyProxy? = null
    private var restore: ScriptHandler? = null

    init {
        if (isPrivate) WebViewCompat.setProfile(web, androidx.webkit.ProfileStore.getInstance().getOrCreateProfile("private-state").name)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.useWideViewPort = true
        val world = WebViewCompat.getExecutionWorld(web, WORLD)
        WebViewCompat.addWebMessageListener(web, "plainState", EVERYWHERE, world) { _, message, _, isMainFrame, proxy ->
            if (!isMainFrame) return@addWebMessageListener
            val told = message.data.orEmpty()
            if ("\"is\":\"hello\"" in told) page = proxy
            events.heard(told)
        }
        val script = context.assets.open("state/state.js").use { it.readBytes().decodeToString() }
        WebViewCompat.addJavaScriptOnEvent(web, script, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, EVERYWHERE, world)
        WebViewCompat.addNavigationListener(web, Navigations())
        web.webViewClient = object : WebViewClient() {
            /** The one call that names the method of a page's request. */
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.isForMainFrame && request.method == "POST") request.url.toString().let { main.post { events.posted(it) } }
                return null
            }

            override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) {
                events.askedForForm()
                (if (sendsForm) resend else dontResend).sendToTarget()
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String) = tell()
        }
        // Without a listener a download is dropped in silence. The file is not asked for again.
        web.setDownloadListener { _, _, _, _, _ -> }
    }

    override fun load(address: String, restore: String?) {
        forget()
        if (restore != null) this.restore = WebViewCompat.addJavaScriptOnEvent(web, restore, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, EVERYWHERE, WebViewCompat.getExecutionWorld(web, WORLD))
        web.loadUrl(address)
    }

    override fun forget() {
        restore?.remove()
        restore = null
    }

    override fun move(by: Int) = web.goBackOrForward(by)
    override fun canMove(by: Int) = web.canGoBackOrForward(by)
    override fun emptyHistory() = web.clearHistory()
    override fun say(asked: String) { page?.postMessage(asked) }
    override fun address() = web.url.orEmpty()
    override fun close() = web.destroy()
    override var sendsForm = false

    /** The byte arrays of the Bundle alone, by name: only they may go to a file (docs/plan/02, 2.7). The other names are told. */
    @SuppressLint("UnsafeOptInUsageError")
    override fun bytes(done: (String?, String) -> Unit) {
        val bundle = Bundle()
        WebViewCompat.saveState(web, bundle, MOST_BYTES, true)
        @Suppress("DEPRECATION") val arrays = bundle.keySet().associateWith { bundle.get(it) }.filterValues { it is ByteArray }
        val text = arrays.takeIf { it.isNotEmpty() }?.let { all -> JSONObject(all.mapValues { Base64.encodeToString(it.value as ByteArray, Base64.NO_WRAP) }).toString() }
        done(text, bundle.keySet().joinToString { name -> name + (arrays[name]?.let { " ${(it as ByteArray).size}" } ?: " no bytes") })
    }

    override fun restoreBytes(text: String): Boolean {
        val bundle = Bundle()
        try {
            val all = JSONObject(text)
            for (name in all.keys()) bundle.putByteArray(name, Base64.decode(all.getString(name), Base64.DEFAULT))
        } catch (_: JSONException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        }
        return web.restoreState(bundle) != null
    }

    private fun tell() {
        val list = web.copyBackForwardList()
        if (list.size > 0) events.has(List(list.size) { n -> list.getItemAtIndex(n).let { TabList.Entry(it.url, it.title.orEmpty(), null) } }, list.currentIndex)
    }

    private inner class Navigations : NavigationListener {
        override fun onNavigationStarted(navigation: Navigation) {
            if (!navigation.isSameDocument) events.began(navigation, navigation.url)
        }

        override fun onNavigationCompleted(navigation: Navigation) {
            when {
                navigation.isSameDocument -> Unit
                navigation.didCommit() -> events.committed(navigation, navigation.url)
                else -> return events.ended(navigation, "no commit, status ${navigation.statusCode}")
            }
            tell()
        }
    }

    private companion object {
        const val WORLD = "PlainState"
        const val MOST_BYTES = 1 shl 20
        val EVERYWHERE = setOf("*")
    }
}

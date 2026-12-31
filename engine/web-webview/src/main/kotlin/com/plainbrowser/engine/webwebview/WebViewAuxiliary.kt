package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.plainbrowser.core.browsercore.OutsideLinks
import com.plainbrowser.engine.web.AuxiliaryView
import com.plainbrowser.engine.web.LocalAddress
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.webwebview.scripts.BridgeTexts
import com.plainbrowser.engine.webwebview.scripts.WebViewScriptHost
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** The `WebView` of a page that is no tab's: a tab's settings, none of its scripts. What the reader and the preview answer and allow comes with their steps. */
@SuppressLint("RequiresFeature")
internal class WebViewAuxiliary(private val app: Context, profile: String, private val kind: ScriptView, texts: BridgeTexts, others: ScriptMessages, private val died: () -> Unit) : AuxiliaryView {
    private val context = MutableContextWrapper(app)
    private val web = WebView(context).also { WebViewProfiles.give(it, profile) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isOver = false

    init { web.settings.asATab() }

    override val view: View get() = web
    override val scripts = WebViewScriptHost(web, kind, texts, emptyList(), others, scope)

    init {
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val address = request.url.toString()
                if (LocalAddress.isRefused(address)) return true
                if (kind != ScriptView.PREVIEW) return false
                return when (OutsideLinks.kind(address)) {
                    OutsideLinks.Kind.Web -> false
                    OutsideLinks.Kind.InPage -> request.isForMainFrame
                    else -> true
                }
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = refusal(request)

            /** Always true: otherwise Android ends the app. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                scripts.rendererGone()
                if (!isOver) died()
                return true
            }
        }
    }

    override fun preview(address: String) {
        check(kind == ScriptView.PREVIEW) { "$kind loads its page in another way" }
        if (!isOver && OutsideLinks.kind(address) == OutsideLinks.Kind.Web && !LocalAddress.isRefused(address)) web.loadUrl(address)
    }

    override fun hostIn(parent: PageParent?) { context.baseContext = parent?.windowContext ?: app }

    override fun close(ended: () -> Unit) {
        if (isOver) return
        isOver = true
        web.stopLoading()
        scripts.close()
        scope.cancel()
        if (web.parent == null) return end(ended)
        web.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            // Not within the change itself, which the view has not finished.
            override fun onViewDetachedFromWindow(view: View) {
                web.removeOnAttachStateChangeListener(this)
                Dispatchers.Main.dispatch(EmptyCoroutineContext) { end(ended) }
            }
        })
    }

    private fun end(ended: () -> Unit) {
        web.destroy()
        context.baseContext = app
        ended()
    }
}

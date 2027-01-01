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
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.OutsideLinks
import com.plainbrowser.engine.web.AuxiliaryView
import com.plainbrowser.engine.web.LocalAddress
import com.plainbrowser.engine.web.PageLineage
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageRules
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
internal class WebViewAuxiliary(private val app: Context, give: (WebView) -> Unit, private val kind: ScriptView, texts: BridgeTexts, others: ScriptMessages, private val rules: PageRules, private val died: () -> Unit) : AuxiliaryView {
    private val context = MutableContextWrapper(app)
    private val web = WebView(context).also(give)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isOver = false

    /** Whose loads these are. A page that is asked for may never come (204), and the one before stays. */
    private val lineage = PageLineage()

    init { web.settings.asATab() }

    override val view: View get() = web
    override val scripts = WebViewScriptHost(web, kind, texts, emptyList(), others, scope)

    init {
        WebViewCompat.addNavigationListener(web, object : NavigationListener {
            private val underWay = HashSet<Navigation>()
            override fun onNavigationStarted(navigation: Navigation) { if (!navigation.isSameDocument) underWay += navigation }
            override fun onNavigationCompleted(navigation: Navigation) {
                if (navigation.isSameDocument) return
                underWay -= navigation
                if (navigation.didCommit()) { val _ = lineage.committed(navigation.url, isPage = !navigation.didCommitErrorPage()) } else if (underWay.isEmpty()) lineage.ended()
            }
        })
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val address = request.url.toString()
                if (LocalAddress.isRefused(address)) return true
                if (kind == ScriptView.PREVIEW) when (OutsideLinks.kind(address)) {
                    OutsideLinks.Kind.Web -> Unit
                    OutsideLinks.Kind.InPage -> return request.isForMainFrame
                    else -> return true
                }
                // The request of a redirect is seen here alone.
                return request.isForMainFrame && request.isRedirect && stopsHop(address)
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val asked = Asked(request)
                val stops = LocalAddress.isRefused(asked.address) || if (request.isForMainFrame) lineage.opens(asked.address, rules::stopsPage) else rules.stops(asked, lineage)
                return if (stops) refused(asked) else null
            }

            /** Always true: otherwise Android ends the app. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                scripts.rendererGone()
                if (!isOver) died()
                return true
            }
        }
    }

    private fun stopsHop(address: String): Boolean {
        if (rules.stopsPage(address)) return true
        lineage.hop(address)
        return false
    }

    override fun preview(address: String) {
        check(kind == ScriptView.PREVIEW) { "$kind loads its page in another way" }
        if (!isOver && OutsideLinks.kind(address) == OutsideLinks.Kind.Web && !LocalAddress.isRefused(address)) web.loadUrl(address)
    }

    override fun hostIn(parent: PageParent?) { context.baseContext = parent?.windowContext ?: app }

    override fun close(ended: () -> Unit) {
        if (isOver) return
        isOver = true
        lineage.close()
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

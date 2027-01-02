package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.PageScript
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.ShippedScripts
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.engine.webwebview.scripts.BridgeTexts
import com.plainbrowser.engine.webwebview.scripts.WebViewScriptHost
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.ContractEngine
import com.plainbrowser.testing.webcontract.ContractTab
import com.plainbrowser.testing.webcontract.Ground
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine

private const val PRIVATE = "contract-private"

/**
 * The views are what the app ships: [WebViewFactory] makes them. Private ones come with step 7.6: until then they are those views with a private tab's scripts,
 * in another profile. [Tab] is for the measurements, which want other scripts and texts.
 */
@SuppressLint("RequiresFeature", "SetJavaScriptEnabled")
internal class WebViewEngine(private val scripts: ShippedScripts, private val tell: (String) -> Unit, override val hasOptional: Boolean = true) : ContractEngine {
    val texts by lazy { BridgeTexts(scripts.own("bridge.js"), scripts.own("page.js"), scripts.own("fields.js"), scripts.own("kept.js"), scripts.own("wide.js"), scripts.handlers) }

    private lateinit var factory: WebViewFactory

    override suspend fun prepare(activity: ContractActivity) {
        factory = WebViewFactory(activity.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
        check(suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } } == null) { "this WebView has not all that Plain needs" }
        tell("engine ${WebViewCompat.getCurrentWebViewPackage(activity)?.versionName}, back/forward cache ${has(WebViewFeature.BACK_FORWARD_CACHE)}, optional features ${if (hasOptional) "as they are" else "reported missing"}")
        WebView.setWebContentsDebuggingEnabled(false)
    }

    override fun open(activity: ContractActivity, view: ScriptView, kind: TabScripts, messages: ScriptMessages): ContractTab = (scripts.of(kind) + standIns).let { own ->
        when {
            view == ScriptView.TAB -> ShippedTab(activity, kind, own, messages)
            else -> ShippedAuxiliary(activity, view, kind, messages)
        }
    }

    private var standIns = emptyList<PageScript>()

    /** The tabs that are opened from now on. */
    override suspend fun standIns(areOn: Boolean) {
        standIns = if (!areOn) emptyList() else listOf("start", "end").map { PageScript("stand-in-$it", ScriptWorld.ENGINE, atEnd = it == "end", mainFrameOnly = false, WebViewContractTests.asset("stand-ins/$it.js")) }
    }

    /** Passkeys wait for Google's approval and are not switched on in the app yet; the cases prove that the scripts are ready for them. The cache for Back is on in every tab, so here it goes off where the optional features are to be missing. */
    private fun allow(web: WebView, kind: TabScripts) {
        if ((kind == TabScripts.REGULAR_WITHOUT_PASSKEYS || kind == TabScripts.PRIVATE_WITHOUT_PASSKEYS) && has(WebViewFeature.WEB_AUTHENTICATION)) {
            WebSettingsCompat.setWebAuthenticationSupport(web.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP)
        }
        if (!hasOptional && WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) WebSettingsCompat.setBackForwardCacheEnabled(web.settings, false)
    }

    private fun profileOf(kind: TabScripts) = if (kind.isPrivate) PRIVATE.also { val _ = factory.profiles.make(it) } else factory.testProfile()

    /** That nothing of the view's own making took the profile away again. */
    private fun checkProfile(web: WebView, kind: TabScripts) = check((WebViewCompat.getProfile(web).name == PRIVATE) == kind.isPrivate) { "a view in the wrong profile" }

    private fun has(optional: String) = hasOptional && WebViewFeature.isFeatureSupported(optional)

    private inner class ShippedTab(activity: ContractActivity, private val kind: TabScripts, own: List<PageScript>, messages: ScriptMessages) : ContractTab {
        private val told = Told()
        private val ground = Ground(activity)
        private val page = factory.view(told, profileOf(kind), kind.isPrivate, own, messages)
        private var withNothing = 0
        override val view get() = page.view
        override val scripts get() = page.scripts
        override val trail = mutableListOf<String>()
        override val title get() = told.now.title

        init {
            val web = page.view as WebView
            allow(web, kind)
            // After the page's own.
            WebViewCompat.addNavigationListener(web, object : NavigationListener {
                override fun onNavigationCompleted(navigation: Navigation) {
                    if (navigation.didCommit()) trail += "at ${navigation.url.substringAfterLast('/')}, entry ${web.copyBackForwardList().currentIndex}"
                    else if (!navigation.isSameDocument) withNothing++
                }
            })
            page.hostIn(ground)
            ground.add(page, 0, below = false)
        }

        override fun loadsWithNothing() = withNothing
        override fun secretsOf(document: FrameDocument) = page.scripts.secretsOf(document)
        override fun load(address: String) = page.load(address)
        override fun back() = page.goBack()
        override fun forward() = page.goForward()
        override fun stop() = page.stop()
        override fun close() {
            checkProfile(page.view as WebView, kind)
            (page.view.parent as? android.view.ViewGroup)?.removeView(page.view)
            page.hostIn(null)
            page.close()
        }
    }

    /** The reader's, a post's, a hidden page's, a preview's. */
    private inner class ShippedAuxiliary(activity: ContractActivity, view: ScriptView, private val kind: TabScripts, messages: ScriptMessages) : ContractTab {
        private val page = factory.auxiliary(view, profileOf(kind), kind == TabScripts.PRIVATE, messages) {}
        private val web = page.view as WebView
        private var withNothing = 0
        override val view get() = page.view
        override val scripts get() = page.scripts
        override val trail = mutableListOf<String>()
        override val title get() = web.title.orEmpty()

        init {
            WebViewCompat.addNavigationListener(web, object : NavigationListener {
                override fun onNavigationCompleted(navigation: Navigation) {
                    if (navigation.didCommit()) trail += "at ${navigation.url.substringAfterLast('/')}" else if (!navigation.isSameDocument) withNothing++
                }
            })
            page.hostIn(Ground(activity))
            activity.ground.addView(web)
        }

        override fun loadsWithNothing() = withNothing
        override fun secretsOf(document: FrameDocument) = page.scripts.secretsOf(document)
        override fun load(address: String) = web.loadUrl(address)
        override fun back() = web.goBack()
        override fun forward() = web.goForward()
        override fun stop() = web.stopLoading()
        override fun close() {
            checkProfile(web, kind)
            page.close()
            (web.parent as? android.view.ViewGroup)?.removeView(web)
        }
    }

    /** With these [own] scripts, and other texts of the bridges when somebody measures. */
    inner class Tab(
        activity: ContractActivity, view: ScriptView, kind: TabScripts, messages: ScriptMessages, own: List<PageScript>, texts: BridgeTexts = this@WebViewEngine.texts,
    ) : ContractTab {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val webView = WebView(activity).also {
            // Before anything else touches the view.
            WebViewCompat.setProfile(it, profileOf(kind))
            it.settings.javaScriptEnabled = true
            it.settings.domStorageEnabled = true
            // As a tab has it: otherwise a new window would load in this one.
            it.settings.setSupportMultipleWindows(true)
            allow(it, kind)
        }
        override val view get() = webView
        override val scripts = WebViewScriptHost(
            webView, view, texts, if (view == ScriptView.TAB) own else emptyList(), messages, scope,
        )

        init {
            webView.webViewClient = object : WebViewClient() {
                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    trail += "at ${url.substringAfterLast('/')}, entry ${view.copyBackForwardList().currentIndex}"
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    this@Tab.scripts.rendererGone()
                    return true
                }
            }
            // After the one of the tab's scripts, which so has heard it too.
            WebViewCompat.addNavigationListener(webView, object : NavigationListener {
                override fun onNavigationCompleted(navigation: Navigation) {
                    if (!navigation.isSameDocument && !navigation.didCommit()) withNothing++
                }
            })
            activity.ground.addView(webView)
        }

        override val trail = mutableListOf<String>()
        private var withNothing = 0
        override fun loadsWithNothing() = withNothing
        override val title get() = webView.title.orEmpty()
        override fun secretsOf(document: FrameDocument) = scripts.secretsOf(document)
        override fun load(address: String) = webView.loadUrl(address)
        override fun back() = webView.goBack()
        override fun forward() = webView.goForward()
        override fun stop() = webView.stopLoading()
        override fun close() {
            scripts.close()
            scope.cancel()
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.destroy()
        }
    }
}

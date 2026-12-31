package com.plainbrowser.spike.engine.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.engine.contentblocking.LoadKind
import com.plainbrowser.engine.contentblocking.workerSource
import com.plainbrowser.spike.engine.BarRoom
import com.plainbrowser.spike.engine.DownloadSource
import com.plainbrowser.spike.engine.EngineEvents
import com.plainbrowser.spike.engine.EngineFactory
import com.plainbrowser.spike.engine.EngineFacts
import com.plainbrowser.spike.engine.EngineTab
import com.plainbrowser.spike.engine.Gate
import com.plainbrowser.spike.engine.Ground
import com.plainbrowser.spike.engine.Growth
import com.plainbrowser.spike.engine.OwnWorld
import com.plainbrowser.spike.engine.PrivateEnd
import com.plainbrowser.spike.engine.SizedOnce
import com.plainbrowser.spike.engine.SourceBody
import com.plainbrowser.spike.engine.TabPages
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/** Android System WebView with the public calls of androidx.webkit alone: the column "ships today" of docs/plan/02, 6.1. */
@SuppressLint("RequiresFeature") // the floor is a condition of the spike: a WebView without it fails here
class WebViewFactory : EngineFactory {
    override val name = "webview"
    override var profile = ""

    override val backgroundPreparation: (Context) -> Unit = { start(it, withMainThreadPart = false) {} }

    private val main = Handler(Looper.getMainLooper())
    private val launch = UUID.randomUUID().toString().take(8)
    private var privateNumber = 0
    private var gate: Gate? = null
    private var privateSession: Profile? = null

    override fun prepare(context: Context, note: (String) -> Unit, ready: (EngineFacts) -> Unit) = start(context, withMainThreadPart = true) {
        note("startUpWebView answered")
        val version = WebViewCompat.getCurrentWebViewPackage(context)?.let { "${it.packageName} ${it.versionName}" }
        ready(EngineFacts(version ?: "none", FLOOR.associateWith(WebViewFeature::isFeatureSupported), OPTIONAL.associateWith(WebViewFeature::isFeatureSupported)))
    }

    private fun start(context: Context, withMainThreadPart: Boolean, done: () -> Unit) {
        val config = WebViewStartUpConfig.Builder(background).setShouldRunUiThreadStartUpTasks(withMainThreadPart).build()
        WebViewCompat.startUpWebView(context.applicationContext, config, object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
            override fun onResult(result: WebViewStartUpResult) = done()
            override fun onError(error: WebViewStartupException) = throw error
        })
    }

    override fun tab(context: Context, isPrivate: Boolean, events: EngineEvents): EngineTab {
        // One profile for the session, shared by its tabs. Its name carries the launch, so a later one can delete it unloaded.
        if (isPrivate && privateSession == null) {
            val profile = ProfileStore.getInstance().getOrCreateProfile("private-$launch-${++privateNumber}")
            // A profile has workers of its own, and the client of the default one never hears of them.
            gate?.let { profile.serviceWorkerController.setServiceWorkerClient(Workers(it)) }
            privateSession = profile
        }
        val named = profile.takeIf { it.isNotEmpty() && !isPrivate }?.let { ProfileStore.getInstance().getOrCreateProfile(it).name }
        return WebViewTab(context, isPrivate, if (isPrivate) privateSession?.name else named, events, gate)
    }

    /** A service worker's loads come here, without a tab, a page or a client. */
    override fun guard(gate: Gate, ready: () -> Unit) {
        this.gate = gate
        ServiceWorkerController.getInstance().setServiceWorkerClient(Workers(gate))
        privateSession?.serviceWorkerController?.setServiceWorkerClient(Workers(gate))
        ready()
    }

    private class Workers(private val gate: Gate) : ServiceWorkerClient() {
        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
            val address = request.url.toString()
            val headers = request.requestHeaders
            return if (gate.stopsWorker(address, PageOrigin.of(workerSource(headers)), LoadKind.ofWebView(false, address, headers), headers)) blocked() else null
        }
    }

    /** The wipe of docs/plan/02, 2.5, steps 4 to 7. The caller has closed every tab (step 3). */
    override fun endPrivateSession(done: (PrivateEnd) -> Unit) {
        val profile = privateSession ?: return done(PrivateEnd("failed", "there was no private session", 0))
        privateSession = null
        fun attempt(number: Int) {
            pass(profile, passes = 2) { hasAnswered ->
                when {
                    hasAnswered && !profile.cookieManager.hasCookies() -> done(PrivateEnd("done", "deleteBrowsingData", number))
                    number == WIPE_TRIES -> done(PrivateEnd("failed", if (hasAnswered) "cookies left" else "no answer", number))
                    else -> main.postDelayed({ attempt(number + 1) }, WIPE_PAUSE)
                }
            }
        }
        main.post { attempt(1) }
    }

    /** The whole storage of the profile, so many times one after the other: what is written during one pass may outlive it. */
    private fun pass(profile: Profile, passes: Int, done: (Boolean) -> Unit) {
        var isOver = false
        fun over(hasAnswered: Boolean) {
            if (isOver) return
            isOver = true
            if (hasAnswered && passes > 1) pass(profile, passes - 1, done) else done(hasAnswered)
        }
        profile.geolocationPermissions.clearAll()
        WebStorageCompat.deleteBrowsingData(profile.webStorage) { main.post { over(true) } }
        main.postDelayed({ over(false) }, WIPE_TIMEOUT)
    }

    override fun removeOldPrivateStores(done: (List<String>, List<String>) -> Unit) {
        val store = ProfileStore.getInstance()
        val old = ArrayDeque(privateStores().filterNot { it.startsWith("private-$launch-") })
        val removed = mutableListOf<String>()
        val failed = mutableListOf<String>()
        // One for each idle turn of the main loop.
        fun next() {
            Looper.myQueue().addIdleHandler {
                val name = old.removeFirstOrNull()
                if (name == null) {
                    done(removed, failed)
                } else {
                    val isGone = try { store.deleteProfile(name) } catch (_: IllegalStateException) { false }
                    (if (isGone) removed else failed) += name
                    next()
                }
                false
            }
        }
        next()
    }

    override fun privateStores() = ProfileStore.getInstance().allProfileNames.filter { it.startsWith("private-") }

    private companion object {
        const val WIPE_TRIES = 3
        const val WIPE_PAUSE = 2_000L
        const val WIPE_TIMEOUT = 10_000L        // plan 02: profileWipeTimeout
        val background = Executors.newSingleThreadExecutor()

        /** The floor of docs/plan/02, 2.2. A run without one of them fails (driver/judge.py). */
        val FLOOR = listOf(
            WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD, WebViewFeature.WEB_MESSAGE_LISTENER, WebViewFeature.DOCUMENT_START_SCRIPT,
            WebViewFeature.MULTI_PROFILE, WebViewFeature.NAVIGATION_LISTENER, WebViewFeature.DELETE_BROWSING_DATA,
            WebViewFeature.VISUAL_STATE_CALLBACK, WebViewFeature.USER_AGENT_METADATA, WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE,
            WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST,
        )

        /** Only asked for: the warm-up is marked experimental and not called. */
        @SuppressLint("UnsafeOptInUsageError")
        val OPTIONAL = listOf(
            WebViewFeature.WEB_AUTHENTICATION, WebViewFeature.BACK_FORWARD_CACHE, WebViewFeature.WARM_UP_RENDERER_PROCESS,
            WebViewFeature.ALGORITHMIC_DARKENING, WebViewFeature.SAVE_STATE, WebViewFeature.DOWNLOAD_FAVICONS_ENABLED,
            WebViewFeature.MUTE_AUDIO, WebViewFeature.PROXY_OVERRIDE,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
private class WebViewTab(context: Context, private val isPrivate: Boolean, profile: String?, private val events: EngineEvents, private val gate: Gate?) : EngineTab {
    private val pages = TabPages()
    private val main = Handler(Looper.getMainLooper())

    /** Counts commits, for the answer that comes after one. */
    private var document = 0

    private val web = WebView(MutableContextWrapper(context))
    override val view: View get() = web

    init {
        if (profile != null) WebViewCompat.setProfile(web, profile)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true          // a phone browser's page width
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true) // with onCreateWindow: a pop-up is refused
        }
        web.webViewClient = Client()
        web.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String) = events.titled(title)
            override fun onShowCustomView(view: View, callback: CustomViewCallback) = events.fullscreen(view, callback::onCustomViewHidden)
            override fun onHideCustomView() = events.fullscreen(null) {}
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) = false
        }
        web.setDownloadListener { address, userAgent, disposition, type, _ ->
            events.download(SecondRequest(address, URLUtil.guessFileName(address, disposition, type), userAgent, WebViewCompat.getProfile(web).cookieManager.getCookie(address)))
        }
        WebViewCompat.addNavigationListener(web, Navigations())
        gate?.hiding?.let { web.hidesWith(it.Tab(isPrivate)) }
    }

    override fun load(address: String) {
        if (gate == null) return web.loadUrl(address)
        val navigation = pages.began(address)
        matcher.execute {
            val stops = gate.stopsPage(address, "start")
            main.post {
                if (!pages.isCurrent(navigation)) return@post
                if (!stops) return@post web.loadUrl(address)
                pages.ended()
                events.failed(address, "blocked at the start")
            }
        }
    }
    override fun stop() {
        pages.ended()
        document++
        cover(false)
        web.stopLoading()
    }
    override fun reload() = web.reload()
    override fun goBack() = web.goBack()
    override fun goForward() = web.goForward()
    override fun pageRoom(room: BarRoom, growth: Growth) = SizedOnce(room, growth)

    // Android's own call takes the main page alone (Chromium 159, AwContents.flingScroll: targetViewport). A box inside the page never gets it.
    override fun goOn(speed: Int) = true.also { web.flingScroll(0, speed) }
    override val pictures = mapOf<String, (Float, (Bitmap?) -> Unit) -> Unit>("software" to { scale, done ->
        val small = Bitmap.createBitmap((web.width * scale).toInt(), (web.height * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(small)
        canvas.scale(scale, scale)
        canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
        web.draw(canvas)
        done(small)
    })
    override val isInWindow = true
    override fun whenDrawn(then: () -> Unit) = true.also { WebViewCompat.postVisualStateCallback(web, 0) { then() } }
    override val scrollPlace: Int get() = web.scrollY
    override fun scrollBy(pixels: Int) = true.also { web.scrollBy(0, pixels) }
    override var onScrolled: (() -> Unit)? = null
        set(value) {
            field = value
            web.setOnScrollChangeListener(if (value == null) null else View.OnScrollChangeListener { _, _, _, _, _ -> value() })
        }
    override fun keepDrawn(isOn: Boolean) = true.also { web.settings.offscreenPreRaster = isOn }
    override fun rest(isResting: Boolean) = if (isResting) web.onPause() else web.onResume()
    override fun inOwnWorld(script: String, heard: (String) -> Unit): OwnWorld {
        val everywhere = setOf("*")
        val world = WebViewCompat.getExecutionWorld(web, "PlainEngine")
        var page: JavaScriptReplyProxy? = null
        WebViewCompat.addWebMessageListener(web, "plainEdge", everywhere, world) { _, message, _, isMainFrame, proxy ->
            if (isMainFrame) {
                page = proxy
                heard(message.data.orEmpty())
            }
        }
        fun add(text: String) = WebViewCompat.addJavaScriptOnEvent(web, text, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, everywhere, world)
        var added = add(script)
        return object : OwnWorld {
            override fun say(word: String) { page?.postMessage(word) }
            override fun startsWith(json: String) {
                added.remove()
                added = add("globalThis.plainStart = $json;\n$script")
            }
        }
    }
    override fun behind(color: Int) = web.setBackgroundColor(color)
    override fun close() {
        document++
        pages.ended()
        web.destroy()
    }

    private fun cover(isOn: Boolean) {
        web.foreground = if (isOn) ColorDrawable(Ground.color(isPrivate)) else null
    }

    /** The backstop of docs/plan/02, 2.4: the pages' rules for a hop that no callback showed, beside the main thread and under a cover. */
    private fun askAfterCommit(gate: Gate, address: String) {
        val asked = document
        cover(true)
        main.postDelayed({ if (document == asked) cover(false) }, BACKSTOP_WAIT)
        matcher.execute {
            val stops = gate.stopsPage(address, "commit")
            main.post {
                if (document != asked) return@post
                cover(stops)
                if (!stops) return@post
                document++       // the end of the wait must not lift the cover: it stands for the blocked page
                web.stopLoading()
                events.failed(address, "blocked after its commit")
            }
        }
    }

    private inner class Navigations : NavigationListener {
        override fun onNavigationStarted(navigation: Navigation) {
            if (!navigation.isSameDocument) events.began(navigation.url)
        }

        override fun onNavigationCompleted(navigation: Navigation) {
            if (navigation.isSameDocument) return
            if (!navigation.didCommit() || navigation.didCommitErrorPage()) return pages.ended()
            events.committed(navigation.url)
            document++
            cover(false)
            if (pages.committed(navigation.url) && gate != null) askAfterCommit(gate, navigation.url)
            // Plan 02, 2.22. Its script, which says whether the page is empty, comes with 7.0a. A page that sent only its head
            // got no answer here until its body came (seen with WebView 149).
            WebViewCompat.postVisualStateCallback(web, 0) { events.painted("postVisualStateCallback") }
        }

        /** Told 0.15 to 0.5 s after the paint it speaks of, so it is for the record only. */
        override fun onFirstContentfulPaintMillis(page: Page, millis: Long) = events.note("first contentful paint", "$millis")

        override fun onPageLoadEvent(page: Page) = events.finished(true)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (gate == null || !request.isForMainFrame) return false
            val address = request.url.toString()
            if (request.isRedirect) pages.hop(address) else pages.began(address)
            if (!gate.stopsPage(address, if (request.isRedirect) "redirect" else "link")) return false
            pages.ended()
            events.failed(address, "blocked on the way")
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val address = request.url.toString()
            if (gate == null) return null
            if (request.isForMainFrame) {
                pages.requested(address)
                return if (gate.stopsPage(address, "request, ${request.method}")) blocked() else null
            }
            val headers = request.requestHeaders
            return if (gate.stopsLoad(address, pages.sourceOf(headers), LoadKind.ofWebView(false, address, headers), headers, isPrivate)) blocked() else null
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) events.failed(request.url.toString(), "${error.errorCode} ${error.description}")
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) events.note("http status", "${response.statusCode}")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            events.gone(if (detail.didCrash()) "crash" else "killed")
            return true
        }
    }
}

/** For the pages' rules at a start and at a commit: never on the main thread. */
private val matcher = Executors.newSingleThreadExecutor()

/** Plan 02: pagesBackstopWait. */
private const val BACKSTOP_WAIT = 100L

/** An empty answer. Each load needs its own: WebView reads it to its end. */
private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

/** WebView drops the response and names the address, so the file is asked for again (docs/plan/02, 2.9, rule 1). */
private class SecondRequest(
    override val address: String,
    override val fileName: String,
    private val userAgent: String,
    private val cookies: String?,
) : DownloadSource {
    override val asksAgain = true

    override fun open() = (URL(address).openConnection() as HttpURLConnection).run {
        setRequestProperty("User-Agent", userAgent)
        cookies?.let { setRequestProperty("Cookie", it) }
        SourceBody(inputStream, getHeaderField("X-Spike-Request")?.toInt())
    }
}

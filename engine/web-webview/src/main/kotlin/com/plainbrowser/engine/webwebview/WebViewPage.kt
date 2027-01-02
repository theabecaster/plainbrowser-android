package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.LocaleList
import android.os.Message
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.webkit.GeolocationPermissions.Callback as LocationAnswer
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebBackForwardList
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.CookieManagerCompat
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.Profile
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.OutsideLinks
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageCookies
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.bridgeReplyTimeout
import com.plainbrowser.core.browsercore.downloadIdle
import com.plainbrowser.core.browsercore.downloadMadeBytes
import com.plainbrowser.core.browsercore.downloadNameAnswer
import com.plainbrowser.core.browsercore.downloadNameFrames
import com.plainbrowser.core.browsercore.downloadPieceBytes
import com.plainbrowser.core.browsercore.freshFormTime
import com.plainbrowser.core.browsercore.historyStepWait
import com.plainbrowser.engine.web.CookieRules
import com.plainbrowser.engine.web.DownloadNames
import com.plainbrowser.core.browsercore.pagePlaceWait
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.FileAddresses
import com.plainbrowser.engine.web.FormAnswers
import com.plainbrowser.engine.web.FormRecord
import com.plainbrowser.engine.web.Found
import com.plainbrowser.engine.web.HistoryStep
import com.plainbrowser.engine.web.HttpsTry
import com.plainbrowser.engine.web.LeadingLoad
import com.plainbrowser.engine.web.LinkNames
import com.plainbrowser.engine.web.LoadAddresses
import com.plainbrowser.engine.web.LoadWay
import com.plainbrowser.engine.web.LocalAddress
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageAgent
import com.plainbrowser.engine.web.PageDecisions
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageFailures
import com.plainbrowser.engine.web.PageGround
import com.plainbrowser.engine.web.PageHistory
import com.plainbrowser.engine.web.PageLoads
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.PageFile
import com.plainbrowser.engine.web.PageKept
import com.plainbrowser.engine.web.PageMedia
import com.plainbrowser.engine.web.PageModes
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PagePieces
import com.plainbrowser.engine.web.PagePick
import com.plainbrowser.engine.web.PagePlace
import com.plainbrowser.engine.web.PageProgress
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageRefresh
import com.plainbrowser.engine.web.PageRequests
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.PageSecurity
import com.plainbrowser.engine.web.PageShade
import com.plainbrowser.engine.web.PageShades
import com.plainbrowser.engine.web.PageSource
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.PageTitle
import com.plainbrowser.engine.web.PageTrackerCount
import com.plainbrowser.engine.web.PageVisits
import com.plainbrowser.engine.web.SecondLoads
import com.plainbrowser.engine.web.scripts.AppearanceScript
import com.plainbrowser.engine.web.scripts.FormWords
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import com.plainbrowser.engine.web.scripts.PageScript
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptFeature
import com.plainbrowser.engine.web.scripts.ScriptFeatures
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptText
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.webwebview.scripts.BridgeTexts
import com.plainbrowser.engine.webwebview.scripts.WebViewScriptHost
import com.plainbrowser.engine.webwebview.scripts.askEmptyDocument
import com.plainbrowser.engine.webwebview.scripts.replaceEmptyPage
import com.plainbrowser.engine.webwebview.scripts.stepFromErrorPage
import java.util.Base64
import java.util.UUID
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** One tab's `WebView`, with Plain's scripts in it. [WebViewFactory] makes it, once it has seen that the engine has all that is called here. Main thread. */
@SuppressLint("RequiresFeature", "SetJavaScriptEnabled")
class WebViewPage internal constructor(
    private val app: Context, give: (WebView) -> Unit, texts: BridgeTexts, own: List<PageScript>, private val events: EngineViewEvents,
    /** Hears all that the page's scripts say, after this view. The features that answer them come with their steps. */
    private val others: ScriptMessages, private val rules: PageRules, secure: (String) -> String?, wantsDesktop: (String) -> Boolean?, private val isConnected: () -> Boolean, private val mayUseLocalNetwork: () -> Boolean, private val appearance: () -> AppearanceScript.Chosen, keepsPages: Boolean, isPrivate: Boolean, isDebug: Boolean, private val blobReader: String, private val tellsOfCookies: Boolean, private val closed: (WebViewPage) -> Unit,
) : EngineView {
    /** What the view takes for its window: one of its own, so that it can go to another and hold on to none. */
    private val context = MutableContextWrapper(app)
    private var look = PageLook.Shown

    /**
     * One that has left and still holds the keys gets no finger: it goes to what lies below. Its keys are handed on before one comes. It is a `WebView` to everybody,
     * so that the build sees who tells it to load.
     */
    private val taps = PageTaps(ViewConfiguration.get(context).scaledTouchSlop)
    /** The finger went down on the page's own cover, or was down as that came: the page gets nothing of it, to its end. */
    private var isOnCover = false
    private var hasFinger = false
    private var movedAt = 0L
    private val web: WebView = object : ScrollingWebView(context, events, { edge.pulled() }) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            emptyDocument?.look()
        }

        override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
            super.onScrollChanged(left, top, oldLeft, oldTop)
            movedAt = SystemClock.uptimeMillis()
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // One that is passed on is never heard of again.
            hasFinger = look != PageLook.Clear && event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            if (look == PageLook.Clear) return false
            if (event.actionMasked == MotionEvent.ACTION_DOWN) isOnCover = false
            if (isCovered && !isOnCover) {
                isOnCover = true
                // It began on the page before, which is not to wait for its end.
                if (event.actionMasked != MotionEvent.ACTION_DOWN) MotionEvent.obtain(event).run {
                    action = MotionEvent.ACTION_CANCEL
                    val _ = goesOn(this)
                    recycle()
                }
            }
            return isOnCover || goesOn(event)
        }

        private fun goesOn(event: MotionEvent): Boolean {
            if (taps.isTap(event)) events.tapped()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in OPENING) events.tapped()
            return super.dispatchKeyEvent(event)
        }
    }.also(give)
    private val search = WebViewSearch(web)
    private val presses = PagePresses(web) { if (!isOver) events.pressed(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** That of the window, or of the last one. */
    private var windowContext: Context = app
    private var asksFor = PageAppearance.Off
    private val loads = PageLoads<Navigation, Page>()
    private val media = PageMedia<FrameDocument>()
    private val ground = PageGround<FrameDocument>()
    private val shades = PageShades(MainLater(), object : PageShades.Page {
        override val script get() = appearance()
        override val main get() = scripts.mainFrame
        override val documents get() = scripts.documents
        override val isMoving get() = hasFinger || SystemClock.uptimeMillis() - movedAt < FixedChoices.darkPagesCheckDelay.inWholeMilliseconds
        override fun colours(pick: PageAppearance) {
            asksFor = pick
            // The engine reads the theme when it hears of a configuration, and tells the page at once.
            web.dispatchConfigurationChanged(wearsLook().resources.configuration)
        }
        override fun run(script: String, on: FrameDocument) {
            val _ = scope.launch { val _ = scripts.evaluate(on, ScriptWorld.ENGINE, script, FixedChoices.bridgeReplyTimeout) }
        }
        override fun ask(script: String, of: FrameDocument, then: (Boolean) -> Unit) {
            val _ = scope.launch { then(scripts.evaluate(of, ScriptWorld.ENGINE, script, FixedChoices.bridgeReplyTimeout).isTrue) }
        }
        override fun call(body: String, on: FrameDocument, then: (Boolean) -> Unit) {
            val _ = scope.launch { then((scripts.callAsync(on, ScriptWorld.ENGINE, body, emptyMap(), FixedChoices.bridgeReplyTimeout) as? ScriptAnswer.Value)?.json.let { it != null && it != "null" }) }
        }
    })
    private val history = PageHistory()
    private val failures = PageFailures<Navigation>()
    private val visits = PageVisits(events::visited, events::named)
    private var arrival = 0L

    /** The view of a window that a page opened, until its first page is there. Its empty page has no script of ours. */
    private var isEmptyWindow = false

    /** No document was ever here, and no page opened this window: nobody hears a change of the colours. */
    private var isFresh = true

    /** In a window that a page opened, until another document is there. */
    private var emptyDocument: EmptyDocument? = null

    /** Where the empty page of a window without an opener leads ([loadFromNobody]), until a page is there or it came to nothing. */
    private var leadsTo: String? = null

    /** It was told to go on over https, and has not begun. */
    private var isSentOver = false
    private val progress = PageProgress { if (!isOver) events.progressed(it) }
    private var isOver = false

    /** As it was last read with no other page on its way. */
    private var title = ""

    /** Written on a thread of the engine too. */
    private val onTheirWay = LoadAddresses()

    /** The page that is there came over a connection with a certificate. */
    private var hasCertificate = false

    private val refresh = PageRefresh<Navigation> { web.settings.cacheMode = if (it) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT }
    private val pick = PagePick()
    /** The loads that set out and are not over. */
    private val underWay = HashSet<Navigation>()
    private val leading = LeadingLoad<Navigation>()

    /** Plain or a link leads somewhere, and no start was told since. It may stay on too long: then a stop also ends the pictures of the page, and no page comes over a sentence. */
    private var isAhead = false

    /** The engine's own error page is the entry that is there, also that of a try over https under its cover: it must not show. */
    private var isOnErrorPage = false

    /** What is there is no page to go back to: the engine's error page, or one behind the cover of the rules. */
    private val hasNoPage: Boolean get() = isOnErrorPage || decisions.isRefused

    private val answers = FormAnswers<Navigation>(::afterAForm)
    private var sent = FormRecord<Navigation>(TimeSource.Monotonic)
    private val requests = PageRequests(TimeSource.Monotonic)

    /** The page that opened this window. */
    private var openedBy: String? = null

    private val way = LoadWay<Navigation>(TimeSource.Monotonic)
    private val hides = PageHides(rules) { scripts.mainFrame }
    /** What the frames were asked for the load of the app that the engine has not begun yet. */
    private var askedAhead: FormWords.Question? = null
    private val forms = FormWords { document, json -> others.received(document, FormWords.HANDLER, json) }

    private val decisions = PageDecisions(
        rules, MainLater(), beside = { scope.launch(ASKING) { it() } }, main = { scope.launch(Dispatchers.Main) { it() } },
        object : PageDecisions.Page {
            override fun cover(isOn: Boolean) = this@WebViewPage.cover(isOn)
            override fun stopLoading() = engineStops()
            override fun sendsNothing() = forms.drop()
            override fun allowed() = tell()
            override fun judged(stays: Boolean?) = trackers.judged(stays)
            override val isLeaving get() = loads.isAwaited || underWay.isNotEmpty()
            override val mayStillCome get() = underWay.isNotEmpty() || isAhead
            override fun refused(address: String, isThere: Boolean) {
                keptIsOver()
                loads.stopped()
                leadsTo = null
                // The start of what was called off may still be told, and is no news.
                if (!isThere) {
                    isAhead = false
                    tries.over()
                }
                // Nothing comes in the place of the error page, and Back leads to the page before it.
                if (isOnErrorPage) cover(false)
                failures.refused(address, isThere || hasNoPage)
                events.refused(address, isThere, leader)
                tell()
            }
        },
    )

    private val trackers: PageTrackerCount<Page> = PageTrackerCount<Page>(
        decisions.lineage, isPrivate, MainLater(), beside = { COUNTING.launch { it() } }, main = { COUNTING.launch(Dispatchers.Main) { it() } }, judge = rules::trackers, show = events::trackers, record = events::stopped,
    )

    private val tries: HttpsTry<Navigation> = HttpsTry<Navigation>(secure, MainLater(), object : HttpsTry.Page {
        override fun stopLoading() = engineStops()

        /** Until the page is there it counts as one load, the try too: nothing is told of the engine's error page, and a cover lies over it. */
        override fun fallBack(address: String, way: HttpsTry.Way, isByApp: Boolean) {
            if (!events.goesOn(ending)) return goesNowhere()
            // First: the next one may begin at once.
            ending?.let(loads::goesOn)
            goesOn(address, way, isByApp)
        }

        /** The view goes with the next frame. Until then it shows nothing, and says nothing of the failure: the tab says that its page has expired. */
        private fun goesNowhere() {
            isNowhere = true
            tries.over()
            cover(true)
            keptIsOver()
            loads.stopped()
            way.over()
            decisions.ended()
            refresh.over()
            tell()
        }

        private fun goesOn(address: String, way: HttpsTry.Way, isByApp: Boolean) = when (way) {
            HttpsTry.Way.Load -> {
                loads.asked(address)
                decisions.load(address) { goes(address) }
            }
            HttpsTry.Way.Link -> seconds.goesOn(address)
            HttpsTry.Way.InPlace -> {
                decisions.pageHasGone()
                cover(true)
                isOnErrorPage = true
                isErrorUntold = true
                loads.asked(address)
                leading.asked()
                leads()
                // Now, at its commit: `onPageFinished` of an error comes before that, while the page of before is still there.
                this@WebViewPage.way.asked(address, isByApp, isInPage = true)
                replaceEmptyPage(web, address)
            }
        }

        override fun nothingCame() {
            keptIsOver()
            loads.stopped()
            leadsTo = null
            way.over()
            errorStays()
            events.cameToNothing(null)
            if (!decisions.isRefused) cover(false)
            if (underWay.isEmpty()) forms.drop()
            decisions.ended()
            refresh.over()
            tell()
        }
    })

    init {
        web.settings.asATab()
        // Back shows the page as it was, at once (docs/decisions.md).
        if (keepsPages) WebSettingsCompat.setBackForwardCacheEnabled(web.settings, true)
    }

    /** The window's own colour: light by day, dark by night. */
    private fun behindPages() = windowContext.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground)).run { getColor(0, Color.BLACK).also { recycle() } }

    // What the page's own world says comes by another way: a held pop-up, and nothing else (`heldBack`).
    internal val scripts = WebViewScriptHost(web, ScriptView.TAB, texts, own, Messages((texts.handlers - ScriptWorld.PAGE).values.flatMapTo(HashSet()) { it.keys }, isDebug), scope)
    private val edge = PageEdge(scripts, scope, events)
    override fun askFoot(covered: Int, then: (PageFoot) -> Unit) = edge.askFoot(covered.toDouble() / web.width.coerceAtLeast(1), then)
    /** Tests say a word of it themselves: in which order the engine does is not theirs to choose. */
    internal val navigations: NavigationListener = Navigations()
    private val mode = WebViewMode(web, scripts::widen)
    private val modes = PageModes<Page>(wantsDesktop) { isDesktop, isLeft ->
        if (isLeft) loads.pageStops()
        mode.turn(isDesktop, isLeft)
    }

    private val seconds: SecondLoads = SecondLoads(tries, modes, MainLater(), turn = { scope.launch(Dispatchers.Main) { if (!isOver) it() } }, object : SecondLoads.Page {
        override val there get() = scripts.mainFrame

        /**
         * The page goes there itself, so that the engine knows who leads there: a site trusts what its own pages ask for, and not what others do. A page that wakes too
         * late goes nowhere.
         */
        override fun tells(address: String, own: String, heard: (SecondLoads.Heard) -> Unit): Boolean {
            // From the empty page, so that the new one still has its opener. Its server does not hear who leads there (docs/plan/02, WE-018).
            val document = scripts.mainFrame ?: return if (isEmptyWindow) false.also { replaceEmptyPage(web, address) { if (!isOver) heard(SecondLoads.Heard.Goes) } } else true.also { heard(SecondLoads.Heard.Nobody) }
            val asked = System.currentTimeMillis()
            val until = asked + FixedChoices.bridgeReplyTimeout.inWholeMilliseconds
            scope.launch {
                val script = "__plain.goes(${ScriptText.literal(address)}, ${ScriptText.literal(own)}, $asked, $until)"
                val answer = scripts.evaluate(document, ScriptWorld.ENGINE, script, FixedChoices.bridgeReplyTimeout) as? ScriptAnswer.Value
                heard(when (answer?.json) { null, "false" -> SecondLoads.Heard.Nobody; "0" -> SecondLoads.Heard.Stays; else -> SecondLoads.Heard.Goes })
            }
            return true
        }

        override fun loads(address: String, isTried: Boolean, begins: () -> Unit) {
            loads.asked(address)
            val first = if (isTried) address else tries.load(address)
            decisions.load(first) {
                begins()
                goes(first, isApps = false)
            }
            tell()
        }

        /** Whoever called it off tells of it. */
        override fun takesBack() {
            decisions.takesBack()
            tries.over()
            val _ = loads.calledOff()
        }

        override fun staysHere() { if (!isOver) this@WebViewPage.staysHere() }
    })
    internal val wishes = PageWishes(events, ::pageOfTheEngine, ::arriving)
    private val files = PageFiles(events, own = { app.ownProviders })

    /**
     * The address of the page that is there, when Plain and the engine agree on its site. One of them may be a page ahead for a moment, and then an answer would go to
     * another site than the question names. What stands in the place of a page that failed asks for nothing.
     */
    private fun pageOfTheEngine(): String? = loads.addressOfPage?.takeIf { !failures.isOfPage && PageOrigin.of(it).address == PageOrigin.of(web.copyBackForwardList().currentItem?.url.orEmpty()).address }

    /** The engine may show what Plain has no word of yet. Where the site stays the same only the entry tells: the load that is under way stands there already. */
    private fun arriving(): Set<Navigation> {
        if (underWay.isEmpty()) return emptySet()
        val here = if (pageOfTheEngine() == null) null else web.copyBackForwardList().currentItem?.url
        return underWay.filterTo(HashSet()) { here == null || it.url == here }
    }

    override val view: View get() = web
    override val holdsKeys get() = web.hasFocus()

    init {
        web.webViewClient = Client()
        web.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String) = tell()
            override fun onJsBeforeUnload(view: WebView, url: String, message: String?, result: JsResult): Boolean {
                // The iPhone cannot ask and leaves (docs/decisions.md). Without this WebView would ask in its own words.
                result.confirm()
                return true
            }

            override fun onJsAlert(view: WebView, url: String, message: String?, result: JsResult): Boolean {
                events.asks(PageQuestion.Says(PageQuestion.siteOf(url), message.orEmpty())) { result.confirm() }
                return true
            }

            override fun onJsConfirm(view: WebView, url: String, message: String?, result: JsResult): Boolean {
                events.asks(PageQuestion.Confirms(PageQuestion.siteOf(url), message.orEmpty())) { if (it) result.confirm() else result.cancel() }
                return true
            }

            override fun onJsPrompt(view: WebView, url: String, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
                events.asks(PageQuestion.WantsText(PageQuestion.siteOf(url), message.orEmpty(), defaultValue.orEmpty())) { if (it != null) result.confirm(it) else result.cancel() }
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) = wishes.asks(request)
            override fun onPermissionRequestCanceled(request: PermissionRequest) = wishes.takesBack(request)
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: LocationAnswer) = wishes.asksForLocation(origin, callback)
            override fun onGeolocationPermissionsHidePrompt() = wishes.takesBackLocation()

            override fun onShowFileChooser(view: WebView, answer: ValueCallback<Array<Uri>?>, asked: FileChooserParams): Boolean {
                files.asks(asked, answer)
                return true
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) return false
                val child = events.opensWindow() as WebViewPage? ?: return false
                child.loads.opens()
                child.isEmptyWindow = true
                child.modes.begins(modes.showsDesktop)
                child.isFresh = false
                child.sent = sent.copy()
                child.openedBy = loads.addressOfPage ?: openedBy
                child.emptyDocument = EmptyDocument({ child.web.url != null }, { script, answer -> askEmptyDocument(child.web, script, answer) }) { child.tell() }
                (resultMsg.obj as WebView.WebViewTransport).webView = child.web
                // The engine puts the window into the view with that message, and lets it load.
                val handler = resultMsg.target
                resultMsg.sendToTarget()
                handler.post(child::opened)
                return true
            }

            // Not in this call, which stands on the engine's own: whoever hears it closes the view.
            override fun onCloseWindow(window: WebView) {
                scope.launch(Dispatchers.Main) {
                    // It may still say what its link calls a file that it began.
                    naming.children.toList().joinAll()
                    events.closesWindow()
                }
            }
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.told(newProgress)
                rests()
            }
        }
        web.setDownloadListener { address, agent, disposition, type, _ -> if (!isOver) brings(address, agent?.ifEmpty { null } ?: web.settings.userAgentString, disposition, type?.ifEmpty { null }) }
        waive(true)
        startsWithChoices()
        WebViewCompat.addNavigationListener(web, navigations)
    }

    /** @param agent as the engine says it, for what no navigation led to. Else the view may have gone back to that of its page since */
    private fun brings(address: String, agent: String, disposition: String?, type: String?) {
        val languages = LocaleList.getDefault().run { List(size()) { get(it).toLanguageTag() } }
        val isMade = address.startsWith("blob:", ignoreCase = true)
        // What the page made itself, or wrote into the address, is asked of no server.
        val mayAsk = !FileAddresses.hasServer(address) || sent.mayAsk(address)
        val asked = requests.came(address)
        val isMainFrames = asked?.isMainFrame
        // What stands in a frame drops no file by answering with something odd: its server has to say that it is one.
        if (isMainFrames == false && !DownloadNames.isAttachment(disposition)) return
        val came = if (isMainFrames == false) null else way.came(address)
        val page = if (came?.isApps == true) null else came?.page ?: ledBy()
        val made = if (isMade) MadeFile(address) else null
        val isInFrame = isMainFrames == false
        // Where nobody saw a load, the engine may have come over another site.
        val isForeign = came?.isForeign ?: (!isInFrame && FileAddresses.hasServer(address))
        // The page may let go of it while it is asked for the name.
        if (made != null) scope.launch { val _ = made.open() }
        // Also where another name goes before: what the link said was for this file, and not for the next one from there. What the person asked for has no link.
        val said = if (came?.isApps == true) null else linksWord(address, if (came != null) true else isMainFrames)
        val name = DownloadNames.named(disposition)
        events.brings(PageFile(
            address, type, name, mayAsk, page, came?.agent ?: agent, PageAgent.languages(languages), asked?.referrer, isForeign, isInFrame, inPage = made, cookies = cookies(),
            linkName = said?.first.takeIf { name == null }, isOfALink = said?.second.takeIf { came == null && isForeign },
        ))
    }

    private val naming = SupervisorJob(scope.coroutineContext[Job])

    /** Who shows now leads to what comes. */
    private fun ledBy() = loads.addressOfPage?.takeUnless { it == EMPTY } ?: openedBy ?: EMPTY

    /** What the page's link calls the file, and whether it has one of this very address. Both come soon, also from a page that goes: null if this view is closed first. */
    private fun linksWord(address: String, isMainFrames: Boolean?): Pair<Deferred<String?>, Deferred<Boolean?>> {
        val (name, isThere) = CompletableDeferred<String?>() to CompletableDeferred<Boolean?>()
        val since = System.currentTimeMillis()
        scope.launch(naming) {
            val words = askLinks(address, isMainFrames, since)
            // The end of this view answers for the page, before it ends this.
            if (isOver) return@launch
            val _ = name.complete(LinkNames.name(words))
            val _ = isThere.complete(LinkNames.isWhole(address) && words.any { (_, word) -> word != null })
        }.invokeOnCompletion {
            val _ = name.complete(null)
            val _ = isThere.complete(null)
        }
        return name to isThere
    }

    private suspend fun askLinks(address: String, isMainFrames: Boolean?, since: Long): List<Pair<FrameDocument, String?>> = coroutineScope {
        val ask = "__plain.linkName(${ScriptText.literal(LinkNames.mark(address))}, $since, ${since + FixedChoices.downloadNameAnswer.inWholeMilliseconds})"
        LinkNames.asked(scripts.documents, address, isMainFrames).map { document ->
            async {
                val answer = scripts.evaluate(document, ScriptWorld.ENGINE, ask, FixedChoices.downloadNameAnswer) as? ScriptAnswer.Value
                document to answer?.let { try { JSONTokener(it.json).nextValue() as? String } catch (_: JSONException) { null } }
            // The next one in a turn of its own.
            }.also { yield() }
        }.awaitAll()
    }

    /** Only the page that made it can read it. */
    private inner class MadeFile(private val address: String) : PagePieces {
        private val id = UUID.randomUUID().toString()
        private val opening = Mutex()
        private var document: FrameDocument? = null
        private var made: PagePieces.Made? = null

        override suspend fun open(): PagePieces.Made? = withContext(Dispatchers.Main.immediate) {
            opening.withLock {
                if (document == null && !isOver) {
                    document = holder((listOfNotNull(scripts.mainFrame) + scripts.documents).distinct().filter { it.origin != "null" && address.startsWith("blob:${it.origin}/") })
                    made = said("open")?.let { try { JSONObject(it).run { PagePieces.Made(getLong("size"), getString("type")) } } catch (_: JSONException) { null } }
                }
                made
            }
        }

        /** Of several documents of one site the one where the click was: only that one has the file when the page has let go of its address. */
        private suspend fun holder(documents: List<FrameDocument>): FrameDocument? {
            if (documents.size < 2) return documents.firstOrNull()
            val ask = "__plain.holds(${ScriptText.literal(address)})"
            return coroutineScope {
                documents.take(FixedChoices.downloadNameFrames).map { document ->
                    async { document.takeIf { (scripts.evaluate(it, ScriptWorld.ENGINE, ask, FixedChoices.downloadNameAnswer) as? ScriptAnswer.Value)?.json == "true" } }
                }.awaitAll().firstNotNullOfOrNull { it }
            } ?: documents.first()
        }

        override suspend fun read(from: Long): ByteArray? {
            val text = withContext(Dispatchers.Main) { said("read", from) } ?: return null
            return withContext(Dispatchers.Default) {
                try { (JSONTokener(text).nextValue() as? String)?.let(Base64.getDecoder()::decode) } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null }
            }
        }

        override fun close() { scope.launch(Dispatchers.Main) { val _ = said("close") } }

        private suspend fun said(step: String, from: Long = 0): String? {
            val document = document?.takeUnless { isOver } ?: return null
            val given = mapOf("step" to step, "url" to address, "id" to id, "from" to from, "count" to FixedChoices.downloadPieceBytes, "most" to FixedChoices.downloadMadeBytes)
            return (scripts.callAsync(document, ScriptWorld.ENGINE, blobReader, given, FixedChoices.downloadIdle) as? ScriptAnswer.Value)?.json
        }
    }

    private fun opened() {
        if (isOver) return
        loads.opened()
        tell()
    }

    // --- Its place ---

    override fun hostIn(parent: PageParent?) {
        if (parent == null) closePickers(web, context)
        // Out of a window it keeps the look of the last one, so that a page does not change its colours behind the person's back.
        windowContext = parent?.windowContext ?: ContextThemeWrapper(app.createConfigurationContext(Configuration(windowContext.resources.configuration)), app.applicationInfo.theme)
        val _ = wearsLook()
    }

    /** A site that somebody chose Dark or Light for is asked for that design of its own, whatever Plain's colours are. */
    private fun wearsLook(): Context {
        val night = when (asksFor) {
            PageAppearance.Off -> null
            PageAppearance.Dark -> Configuration.UI_MODE_NIGHT_YES
            PageAppearance.Light -> Configuration.UI_MODE_NIGHT_NO
        }
        val look = if (night == null) windowContext else ContextThemeWrapper(windowContext, app.applicationInfo.theme).apply { applyOverrideConfiguration(Configuration().apply { uiMode = night }) }
        context.baseContext = look
        return look
    }

    private val isCovered get() = web.foreground != null

    /** Nobody sees the page under it: no finger reaches it, and the window's view keeps TalkBack away. The keys stay. */
    private fun cover(isOn: Boolean) {
        if (isOn == isCovered) return
        web.foreground = if (isOn) ColorDrawable(behindPages()) else null
        web.parent?.notifySubtreeAccessibilityStateChanged(web, web, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE)
    }

    override fun stand(look: PageLook) {
        if (this.look == PageLook.Shown && look != PageLook.Shown) closePickers(web, context)
        this.look = look
        web.alpha = if (look == PageLook.Clear) 0f else 1f
        web.importantForAccessibility = if (look == PageLook.Clear) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        web.visibility = if (look == PageLook.Invisible) View.INVISIBLE else View.VISIBLE
    }

    override fun keepDrawn(isOn: Boolean) { web.settings.offscreenPreRaster = isOn }
    override fun rest(isResting: Boolean) = if (isResting) web.onPause() else web.onResume()
    override fun waive(isWaived: Boolean) = web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, isWaived)
    override fun takeKeys() { web.requestFocus() }
    override fun whenDrawn(then: () -> Unit) = WebViewCompat.postVisualStateCallback(web, 0) { if (!isOver) then() }
    override fun drawAgain() = web.invalidate()

    /** The script for the pages that have it from their start, and with which choices. Without one there is nothing to take away: that would cost the pages kept for Back. */
    private var start: Pair<AppearanceScript.Chosen, ScriptHandler>? = null

    private fun startsWithChoices() {
        val now = appearance()
        if (now === start?.first) return
        start?.second?.remove()
        start = if (now.origins.isEmpty()) null else now to scripts.startWith(now.source, now.origins)
    }

    override fun appearancesChanged(drawn: ((Boolean) -> Unit)?) {
        startsWithChoices()
        shades.chosen(drawn)
    }

    internal fun pauseAllTimers(isPaused: Boolean) = if (isPaused) web.pauseTimers() else web.resumeTimers()

    // --- Its page ---

    /** Each command comes here first: what an older one still had to do is not done any more. */
    private fun isNewest() {
        isAwaitedAtTop = false
        edge.pageLeaves()
        errorStays()
        pick.drop()
        seconds.over()
        keptIsOver()
        leadsTo = null
        // What an earlier load left. One that the page begins itself is no command.
        forms.drop()
        decisions.command()
        tries.over()
        leading.over()
        way.over()
        failures.command()
        refresh.over()
        maySendAgain = false
        sendsAgain = false
    }

    /** Every command but a load of an address and a stop. A load that still waits, for its rule or for the engine, is off, and nothing would end it. */
    private fun isNewestMove() {
        isNewest()
        if (loads.calledOff()) tell()
    }

    override fun load(address: String, isReturn: Boolean) = load(address, isFromOrigin = false, isReturn)
    override fun loadFromOrigin(address: String, isReturn: Boolean) = load(address, isFromOrigin = true, isReturn)

    private fun load(address: String, isFromOrigin: Boolean, isReturn: Boolean) {
        if (LocalAddress.isNoPage(address)) return
        isNewest()
        kept = keptNext?.let(scripts::giveBack)
        keptNext = null
        visits.asked(isReturn)
        if (isFromOrigin) wantNothingFromTheCache()
        loads.asked(address)
        progress.asked()
        val first = tries.load(address)
        decisions.load(first) { goes(first) }
        tell()
    }

    /** As the window that a page opened, which nobody has written into: from there on each link of it is one like others. */
    override fun loadFromNobody(address: String) {
        if (LocalAddress.isNoPage(address)) return
        isNewest()
        keptNext = null
        visits.asked(isReturn = false)
        loads.asked(address)
        progress.asked()
        isEmptyWindow = true
        isSentOver = false
        leadsTo = address
        leads()
        modes.before(address)
        way.asked(address, isApps = false, isInPage = true)
        replaceEmptyPage(web, address)
        tell()
    }

    /** From here on the page before is seen again, and not what was said over it. */
    private fun leads() {
        isAhead = true
        if (failures.leave()) tell()
    }

    /** What was asked for leads nowhere, and a load that it called off may have been the one that the cover of the error page waited for. */
    private fun leadsNowhere() { if (showsErrorPage()) tell() }

    /** The engine's error page is in its list, and nobody has heard of it: another page is to take its place. */
    private var isErrorUntold = false

    /** What does that, once it has begun. */
    private var replacing: Navigation? = null

    /** What ends now may not be tried in another way. */
    private var isNowhere = false

    /** What ends now. */
    private var ending: Navigation? = null

    /** Who leads to the address that the rules are asked about. */
    private var leader: Any? = EngineViewEvents.ASKED

    /** Nothing takes its place any more: it is the page that came. */
    private fun errorStays() {
        if (!isErrorUntold) return
        isErrorUntold = false
        failures.standsForEntry()
        arrival++
        val list = look()
        events.listed(history.listed, list.currentIndex, isAnother = true, isForm = false, hasFailed = true, navigation = replacing)
        replacing?.let(loads::settled)
        replacing = null
    }

    /** Nothing comes in the place of what is no page any more: what is said stands for that entry, and nobody goes back to it. @return a cover went */
    private fun showsErrorPage(): Boolean {
        if (!hasNoPage || loads.isAwaited || underWay.isNotEmpty()) return false
        failures.standsForEntry()
        // That of the rules stays.
        if (!isOnErrorPage) return false
        tries.over()
        errorStays()
        return isCovered.also { cover(false) }
    }

    private fun goes(address: String, isApps: Boolean = true) {
        leads()
        modes.before(address)
        leading.asked()
        way.asked(address, isApps)
        onTheirWay.began(address)
        askedAhead = askFrames()
        // Else at the commit: a page that is there would hear what was chosen for the next site.
        if (isFresh) shades.isFor(PageOrigin.of(address).host)
        web.loadUrl(address)
    }

    override fun stop() {
        isNewest()
        isAhead = false
        decisions.stop()
        engineStops()
        loads.stopped()
        val _ = showsErrorPage()
        tell()
    }

    override fun settles() { if (isErrorUntold) stop() }

    private fun engineStops() {
        web.stopLoading()
        loads.engineStops()
    }

    /** It failed without an entry, and the engine's reload would ask for the one that is there. Only the engine's list knows that one: nothing is told of the error page of a try over https. */
    private fun isOfAnother(failure: PageFailure) = failure.isOverPage || hasNoPage && failure.address != web.copyBackForwardList().currentItem?.url

    /**
     * The person has asked for a Reload, which sends the form of the page once more (docs/plan/02, 2.18). The engine asks later, and before it begins: the next command, or the
     * next load that begins, ends it.
     */
    private var maySendAgain = false

    /** The same address keeps its one entry, and the engine would take it from what it has kept: the server is asked whether it has changed. Only an anchor or a file would go elsewhere, or stay. */
    override fun reloadAtTop() {
        val address = web.url
        if (address == null || address != loads.addressOfPage || hasNoPage || failures.shown != null || '#' in address || !address.startsWith("http")) return reload()
        isNewestMove()
        leads()
        asksAnew(address, modes::before)
        way.asked(address, isApps = true)
        isAwaitedAtTop = true
        web.loadUrl(address, mapOf("Cache-Control" to "max-age=0"))
    }

    /** What came in one mode says nothing of the other, and the site may not have said so. */
    private fun asksAnew(address: String, turn: (String) -> Unit) {
        if (!modes.fits(address)) wantNothingFromTheCache()
        turn(address)
        decisions.moves(address)
    }

    /** [reloadAtTop] is asked, and its load has not begun. */
    private var isAwaitedAtTop = false
    private var atTop: Navigation? = null

    /** That one too, which is a load of an address for the engine. */
    private val Navigation.isAnyReload get() = isReload || this === atTop

    /** The form goes out again, by the next load that begins. */
    private var sendsAgain = false
    private var sentAgain: Navigation? = null

    /** Where the page failed there is no answer to a form that could come again. */
    private fun reloads(mayBeForm: Boolean, turn: (String) -> Unit = { modes.reloads(it, mayBeForm) }) {
        leads()
        asksAnew(addressAt(0), turn)
        maySendAgain = mayBeForm
        loads.addressOfPage?.let { way.asked(it, isApps = true) }
        web.reload()
    }

    override fun reload(maySendForm: Boolean) {
        val failure = failures.shown
        if (failure != null && isOfAnother(failure)) return load(failure.address)
        isNewestMove()
        reloads(mayBeForm = maySendForm && failure == null)
    }

    override fun goBack() {
        isNewestMove()
        if (leaveFailure()) return
        if (!web.canGoBack()) return leadsNowhere()
        leads()
        moves(addressAt(-1))
        web.goBack()
    }

    override fun canGo(forward: Boolean) = if (forward) web.canGoForward() else web.canGoBack()

    /** To the page that is still there under it. */
    override fun leaveFailure(): Boolean {
        if (loads.address == null || !failures.leave()) return false
        tell()
        return true
    }

    override fun tellList() {
        if (isErrorUntold) return
        val list = look()
        events.listed(history.listed, list.currentIndex)
    }

    override fun letGoOfList() {
        web.clearHistory()
        // While another page is on its way the engine may keep them all.
        if (web.copyBackForwardList().size == 1) history.letGo()
        tellList()
    }

    /** For the load that comes now. */
    private var keptNext: PageKept? = null

    /** The script of [givesBack], until its page has run it or its load is over. */
    private var kept: ScriptHandler? = null
    private var isKeptsPageIn = false

    override fun givesBack(kept: PageKept) { keptNext = kept }

    private fun keptIsOver() {
        kept?.remove()
        kept = null
        isKeptsPageIn = false
    }

    /** The engine says that a page is in before there is a document, and a script that is taken away by then never runs. The word of Plain's own scripts comes after it. */
    private fun keptHasRun() { if (isKeptsPageIn && scripts.mainFrame != null) keptIsOver() }

    override fun askPlace(then: () -> Unit) {
        val document = scripts.mainFrame ?: return then()
        scope.launch {
            val answer = scripts.callAsync(document, ScriptWorld.ENGINE, "return __plainPlace()", emptyMap(), FixedChoices.pagePlaceWait)
            if (answer is ScriptAnswer.Value) placed(document, answer.json, isAsked = true)
            then()
        }
    }

    /** A word of the page before is nobody's: the next one of its site has the same storage. */
    private fun placed(document: FrameDocument, json: String, isAsked: Boolean) {
        if (document === scripts.mainFrame) PagePlace.of(json)?.let { events.placed(it, document.origin, isAsked) }
    }

    override fun source(): PageSource? = loads.addressOfPage?.let { PageSource(it, web.settings.userAgentString.let { now -> PageAgent.of(now, modes.showsDesktop) ?: now }, cookies()) }

    private fun cookies() = WebViewCompat.getProfile(web).let { ProfileCookies(it, tellsOfCookies, framesHaveTheirs = it.cookieManager.acceptThirdPartyCookies(web)) }

    override fun goForward() {
        isNewestMove()
        if (!web.canGoForward()) return leadsNowhere()
        leads()
        moves(addressAt(1))
        web.goForward()
    }

    /** WebView has no reload from the origin. What comes is kept again, and the files of other sites stay. */
    override fun reloadFromOrigin() {
        val failure = failures.shown
        if (failure != null && isOfAnother(failure)) return loadFromOrigin(failure.address)
        isNewestMove()
        wantNothingFromTheCache()
        reloads(mayBeForm = failure == null)
    }

    /** As [reloadFromOrigin], for a page that came in the wrong mode. That is no form's. */
    private fun comesAnew(turn: (String) -> Unit) {
        isNewestMove()
        wantNothingFromTheCache()
        reloads(mayBeForm = false, turn)
    }

    /** Pictures and scripts that the page before still had in memory would be taken from there, past the mode. This empties memory alone, for the whole app. */
    private fun wantNothingFromTheCache() {
        refresh.wanted()
        web.clearCache(false)
    }

    override fun historySteps(forward: Boolean, limit: Int): List<HistoryStep> {
        tellList()
        return history.steps(forward, limit)
    }

    /** In the engine's list, so many steps from where it is. The engine may pass it over and go further: then the page that comes is looked at. */
    private fun addressAt(steps: Int) = web.copyBackForwardList().run { getItemAtIndex(currentIndex + steps)?.url.orEmpty() }

    private fun look() = web.copyBackForwardList().also { history.look(entriesOf(it), it.currentIndex) }

    /**
     * WebView's own steps count past the pages that went on without a touch, and past some with ads, and say nothing of it: two steps back may be three. Where the
     * whole way in that direction is open there is no such page on it. Else the page's `history.go`, which counts every entry; ours, in a world that the page cannot
     * change.
     */
    override fun go(step: HistoryStep) {
        isNewestMove()
        val list = look()
        if (!history.has(step)) return leadsNowhere()
        val end = if (step.offset < 0) -list.currentIndex else list.size - 1 - list.currentIndex
        if (web.canGoBackOrForward(end)) {
            leads()
            moves(addressAt(step.offset))
            return web.goBackOrForward(step.offset)
        }
        if (failures.shown?.isOverPage == false) {
            leads()
            moves(addressAt(step.offset))
            return stepFromErrorPage(web, step.offset)
        }
        // Without a document of ours nothing opens rather than another page.
        val document = scripts.mainFrame ?: return leadsNowhere()
        val pick = pick.begin(step, list.currentItem?.url.orEmpty(), list.size)
        scope.launch { go(pick, document, list.size) }
    }

    /**
     * In two steps, since a script that was sent cannot be taken back and a busy page runs it late. The first one changes nothing. When it is answered the page is not
     * busy, and everything that came meanwhile has ended the pick; then the second one goes at once, if the page is still at the same entry.
     */
    private suspend fun go(pick: PagePick.Pick, document: FrameDocument, size: Int) {
        val key = (scripts.evaluate(document, ScriptWorld.ENGINE, pick.question, FixedChoices.historyStepWait) as? ScriptAnswer.Value)?.json
        if (!this.pick.isOpen(pick)) return
        if (key == null || key == "null" || look().size != size || !history.has(pick.step)) return this.pick.drop()
        val until = System.currentTimeMillis() + FixedChoices.historyStepWait.inWholeMilliseconds
        leads()
        moves(addressAt(pick.step.offset))
        if (scripts.evaluate(document, ScriptWorld.ENGINE, pick.move(key, until), FixedChoices.historyStepWait).isTrue || !this.pick.isOpen(pick)) return
        this.pick.drop()
        staysHere()
    }

    /** To [address], an entry of the list. */
    private fun moves(address: String) {
        modes.before(address)
        decisions.moves(address)
    }

    /** What [leads] said comes to nothing, and the engine tells of no end. */
    private fun staysHere() {
        isAhead = false
        val _ = showsErrorPage()
        tell()
    }

    private fun entriesOf(list: WebBackForwardList) = List(list.size) { n -> list.getItemAtIndex(n).run { PageHistory.Entry(title.orEmpty(), url.orEmpty()) } }

    override fun find(found: (Found?) -> Unit, ended: () -> Unit) = search.finds.open(found, ended)

    override fun close() {
        if (isOver) return
        isOver = true
        search.finds.pageHasGone()
        wishes.over()
        shades.close()
        decisions.close()
        trackers.close()
        tries.over()
        WebViewCompat.removeNavigationListener(web, navigations)
        forms.drop()
        scripts.close()
        scope.cancel()
        web.webViewClient = WebViewClient()
        web.webChromeClient = null
        // Before the end of the view: the timers of the others may need another one to speak for them.
        closed(this)
        web.destroy()
        windowContext = app
        context.baseContext = app
    }

    /** What somebody typed in a frame, as in that of a payment provider: the frame goes with its page and does not hear that before. The load goes on meanwhile. */
    private fun askFrames(): FormWords.Question {
        val question = forms.ask()
        for (frame in question.frames) scope.launch {
            val answer = scripts.evaluate(frame, ScriptWorld.AUTO_FILL, "__plainLeaving()", FixedChoices.bridgeReplyTimeout) as? ScriptAnswer.Value ?: return@launch
            val words = try { JSONArray(answer.json) } catch (_: JSONException) { return@launch }
            forms.answered(question, frame, List(words.length()) { words.optString(it) })
        }
        return question
    }

    /** The engine does not say that such a page has ended. */
    private fun brokeOff() { if (!loads.isAwaited && underWay.isEmpty()) loads.stopped() }

    private fun tell() {
        if (isOver) return
        way.isAt(ledBy())
        val failure = if (tries.isReplacing) null else failures.shown
        val ahead = leadsTo ?: loads.address.takeIf { loads.isOnItsWay }
        val isLoading = leadsTo != null || loads.isLoading
        // Until the page is there the view still has the title of the one before. A page that failed has the engine's, or that of the page under it.
        val isThere = ahead == null && failure == null
        // The view has the next page's title a moment before the engine says that this page is there, and it must not stand beside the address of the last one.
        if (underWay.isEmpty()) title = PageTitle.of(web.title.orEmpty(), web.url.orEmpty())
        // Before the state, which says that the load has ended. Nothing of a page behind the cover of the rules.
        if (!decisions.isRefused && !decisions.isAsking) visits.look(title, isLoading, isLeaving = loads.isAwaited || underWay.isNotEmpty())
        events.changed(PageState(
            ahead ?: failure?.address ?: loads.address, if (isThere) title else "", isLoading, isOnItsWay = ahead != null,
            canGoBack = web.canGoBack() || failure?.isOverPage == true && loads.address != null, web.canGoForward(), media.use,
            if (isThere) PageSecurity.of(loads.address, hasCertificate) else PageSecurity.None, if (isThere) shades.ground ?: ground.of(scripts.mainFrame) else null, arrival, failure,
            isEmpty = emptyDocument?.isEmpty == true, isCovered = isCovered, isDesktop = (ahead ?: failure?.address)?.let(modes::asksDesktop) ?: modes.showsDesktop, shade = if (isThere) shades.now else PageShade(),
        ))
        shades.loads(isLoading || !isThere)
        if (isLoading) return
        failures.read()
        progress.ended()
        refresh.allThere()
        rests()
    }

    /** The engine's progress may come to its end after the last word of a load. */
    private fun rests() { if (!isAhead && leadsTo == null && !loads.isLoading && mode.isAtRest) modes.rests() }

    private inner class Navigations : NavigationListener {
        /** Those of [WebViewMode.turn]. */
        private val ofTurns = HashSet<Navigation>()

        override fun onNavigationStarted(navigation: Navigation) {
            if (mode.isTurning) {
                ofTurns += navigation
                return
            }
            if (navigation.wasInitiatedByPage() && !navigation.isSameDocument) seconds.started(navigation.url, isStep = navigation.isHistory || navigation.isReload)
            // No link tells of these, so their request could be taken for a late one.
            if (navigation.isHistory || navigation.isReload) decisions.moves(navigation.url)
            val isPick = pick.isOpen && navigation.isHistory
            val wasAhead = isAhead
            isAhead = false
            pick.drop()
            val isCommand = !navigation.wasInitiatedByPage() && !navigation.isHistory
            // The end of a try goes on by itself in the page of the engine, and is what the app asked for all the same.
            val isAgain = !navigation.isSameDocument && tries.isOn(navigation.url)
            val isByApp = if (navigation.isSameDocument) isCommand else tries.started(navigation, navigation.url, isCommand) || isCommand || leadsTo != null
            if (isAwaitedAtTop && isCommand && !navigation.isSameDocument) {
                isAwaitedAtTop = false
                atTop = navigation
                decisions.moves(navigation.url)
            }
            events.begins(isByPage = navigation.wasInitiatedByPage() && !isByApp && !isPick, isInside = navigation.isSameDocument, navigation.isAnyReload, isStep = navigation.isHistory, isAgain, navigation)
            if (isAgain) isSentOver = false
            if (isErrorUntold && loads.isAwaited && isByApp) replacing = navigation
            // While what is said of a stop stands for an entry, only what Plain or a link has led to loads for the person.
            val isSeen = navigation.isSameDocument || !failures.isQuiet || wasAhead || loads.isAwaited && isByApp
            val isNew = if (isSeen) loads.started(navigation, isByApp, isInside = navigation.isSameDocument) else true
            if (navigation.isSameDocument) {
                // What the app asked for was a place in this page, and brings no file.
                if (isCommand) way.over()
                return
            }
            edge.pageLeaves()
            maySendAgain = false
            if (sendsAgain) sentAgain = navigation
            sendsAgain = false
            // It was for that load alone, also if none of Plain's scripts ran there. A try over https and what comes in its place are one.
            if (isKeptsPageIn || !isByApp) keptIsOver()
            leading.started(navigation, navigation.url, isByApp)
            way.started(navigation, navigation.url, isPages = navigation.wasInitiatedByPage() || navigation.isHistory, web.settings.userAgentString)
            sent.started(navigation, navigation.url, isExplained = sentAgain !== navigation && (isByApp || navigation.isHistory || navigation.isReload || leading.isOwn(navigation)))
            underWay += navigation
            answers.started(navigation, navigation.url, isReturn = navigation.isHistory)
            failures.started(navigation)
            if (isSeen) progress.started()
            refresh.started(navigation, isAsked = isByApp && (navigation.isAnyReload || !isNew))
            // A load of the app has asked them before it went out. Asked again they would have to answer again, and in less time. One of the page may have asked since.
            if (isNew || !forms.isOpen(askedAhead)) { val _ = askFrames() }
            askedAhead = null
            tell()
        }

        /** Comes right after `shouldOverrideUrlLoading`, which alone has the method. */
        override fun onNavigationRedirected(navigation: Navigation) {
            if (isFresh) shades.isFor(PageOrigin.of(navigation.url).host)
            answers.sentOn(navigation, navigation.url)
            way.sentOn(navigation, navigation.url)
        }

        override fun onNavigationCompleted(navigation: Navigation) {
            if (ofTurns.remove(navigation)) return
            ends(navigation)?.let(::comesAgain)
        }

        /** Anew, in the mode of its site, unless something else has begun since. */
        private fun comesAgain(way: Set<String?>) {
            val mine = arrival
            seconds.comesAgain { if (arrival == mine && !isAhead && !loads.isAwaited && underWay.isEmpty()) comesAnew { modes.again(it, way) } }
        }

        /** @return as [PageModes.committed] */
        private fun ends(navigation: Navigation): Set<String?>? {
            underWay -= navigation
            val isForm = answers.ended(navigation)
            if (sentAgain === navigation) sentAgain = null
            // Before a try goes on, which begins the next one.
            leading.ended(navigation)
            if (!navigation.isSameDocument) {
                onTheirWay.ended(navigation.url)
                sent.ended(navigation, hasCome = navigation.didCommit())
                way.ended(navigation, hasCome = navigation.didCommit())
                if (navigation.didCommit()) requests.pageCame(navigation.url) else requests.endedWithoutPage()
            }
            if (navigation.didCommit() && !navigation.isSameDocument) {
                edge.pageLeaves()
                isEmptyWindow = false
                isFresh = false
                // The engine may bring the empty document once more, as a page of that name.
                if (navigation.url != "about:blank") emptyDocument = null else emptyDocument?.isAnother()
                leadsTo = null
                if (kept != null && !navigation.didCommitErrorPage()) {
                    isKeptsPageIn = true
                    keptHasRun()
                }
                search.finds.pageHasGone()
                events.pageHasGone(isErrorPage = navigation.didCommitErrorPage())
            }
            val isNews = loads.isNews(navigation)
            ending = navigation
            val isTriedAgain = tries.ended(navigation, navigation.didCommit())
            ending = null
            val isUntold = isNowhere
            isNowhere = false
            // The error page of a try is in the list by now, and is the page if no other takes its place.
            if (!isUntold && !navigation.isSameDocument && (navigation.didCommit() || !isTriedAgain)) {
                if (failures.ended(navigation, navigation.url, navigation.statusCode, navigation.didCommit(), navigation.didCommitErrorPage())) events.failed(navigation)
            }
            if (isTriedAgain) return null.also { wishes.settled() }
            var way: Set<String?>? = null
            if (loads.isAsked(navigation) && (!navigation.didCommit() || navigation.didCommitErrorPage())) keptIsOver()
            if (navigation.didCommit()) {
                pick.drop()
                if (!navigation.isSameDocument) hasCertificate = web.certificate != null && !navigation.didCommitErrorPage()
                val list = web.copyBackForwardList()
                val isAnother = history.read(entriesOf(list), list.currentIndex, isMove = navigation.isHistory, isFailed = navigation.didCommitErrorPage())
                if (isAnother || !navigation.isSameDocument) arrival++
                events.listed(
                    history.listed, list.currentIndex, isAnother = !navigation.isSameDocument, isAsked = loads.isAsked(navigation),
                    isForm = if (navigation.isSameDocument || navigation.isHistory) null else if (navigation.isAnyReload) true.takeIf { isForm } else isForm, hasFailed = navigation.didCommitErrorPage(), if (isNews) navigation else EngineViewEvents.LATE, document = navigation.page,
                )
                visits.came(history.here, navigation.url, isAnother && !navigation.isAnyReload, isInside = navigation.isSameDocument, loads.isLoading, hasFailed = navigation.didCommitErrorPage())
            }
            // The page stays, so nothing of it was sent: after a load that came to nothing, or a jump of the app's within the page. Of a jump that the page makes itself
            // nobody was asked. Another load may be on its way still, and the form went with that.
            if ((!navigation.didCommit() || navigation.isSameDocument && loads.isAsked(navigation)) && underWay.isEmpty()) forms.drop()
            when {
                !navigation.didCommit() -> {
                    if (underWay.isEmpty() && !isSentOver) leadsTo = null
                    if (underWay.isEmpty() && !loads.isAwaited) errorStays()
                    if (isNews && loads.isNews(navigation)) events.cameToNothing(navigation)
                    decisions.ended()
                    loads.ended(navigation)
                    refresh.ended(navigation)
                    // A file, or an answer without a page.
                    val _ = showsErrorPage()
                }
                navigation.isSameDocument -> {
                    loads.moved(navigation, navigation.url)
                    shades.moved()
                    decisions.ended()
                }
                else -> {
                    loads.committed(navigation, navigation.url, navigation.page)
                    // The engine's error page is no page of that site.
                    shades.isFor(if (navigation.didCommitErrorPage()) null else PageOrigin.of(navigation.url).host)
                    isOnErrorPage = navigation.didCommitErrorPage()
                    isErrorUntold = false
                    replacing = null
                    progress.came()
                    trackers.committed(navigation.url, navigation.page)
                    decisions.committed(navigation.url, navigation.isHistory, hasFailed = navigation.didCommitErrorPage())
                    way = modes.committed(navigation.url, navigation.page, mayComeAgain = !navigation.didCommitErrorPage() && !decisions.isRefused, isForm, navigation.isHistory)
                    if (failures.shown != null) brokeOff()
                }
            }
            tell()
            wishes.settled()
            return way
        }

        override fun onPageLoadEvent(page: Page) {
            loads.read(page)
            tell()
        }

        override fun onPageDeleted(page: Page) {
            loads.gone(page)
            modes.gone(page)
            trackers.gone(page)
            events.documentHasGone(page)
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val address = request.url.toString()
            if (LocalAddress.isRefused(address)) return goesElsewhere(request)
            if (OutsideLinks.kind(address) !in PAGES) {
                events.leavesPlain(address, request.hasGesture(), request.isForMainFrame)
                return goesElsewhere(request)
            }
            if (!request.isForMainFrame) return false
            val isInsteadOfOne = !request.isRedirect && seconds.isOpen
            if (!request.isRedirect && seconds.isCalledOff(address)) return true
            // Of a form the engine says nothing here.
            if (request.method == "GET" && !request.isRedirect) sent.requested(address, isForm = false, isMainFrame = true)
            val isOn = !request.isRedirect && tries.isOn(address)
            val isSameLoad = isOn || request.isRedirect && leading.isSentOn(address)
            if (request.method == "GET" && events.appTakes(address, request.hasGesture(), request.isRedirect || isOn, isSameLoad)) {
                if (isInsteadOfOne) {
                    tries.over()
                    staysHere()
                }
                return goesElsewhere(request)
            }
            val begun = if (request.isRedirect) null else leading.leads(address)
            if (!request.isRedirect && request.hasGesture()) events.followsLink(begun)
            leader = when {
                isOn || isErrorUntold && address == loads.address -> EngineViewEvents.ASKED
                !request.isRedirect -> begun ?: EngineViewEvents.LINK.takeIf { request.hasGesture() }
                !isSameLoad -> null
                else -> leading.own ?: if (leading.isAsked) EngineViewEvents.ASKED else EngineViewEvents.LINK
            }
            val isRefused = decisions.link(address, request.isRedirect)
            leader = EngineViewEvents.ASKED
            if (isRefused) {
                leading.over()
                return true
            }
            if (request.isRedirect) {
                answers.leadsOn(address, byAddress = request.method == "GET")
                way.sentOn(address)
                onTheirWay.sentOn(address)
                tries.answered(address, isSameLoad)
                return false
            }
            val isAnew = seconds.takes(address, from = if (leadsTo == null) loads.address else null, mayTry = scripts.mainFrame != null || isEmptyWindow, mayTurn = request.method == "GET") {
                isSentOver = isSentOver || it
                events.triesLink(begun)
                begun?.let(loads::settled)
                leads()
            }
            if (isAnew) return true
            leads()
            way.leads(address)
            onTheirWay.began(address)
            return false
        }

        /** Nothing loads here. What was to come in the place of the error page has gone to another app, perhaps: no start and no end of it is told. */
        private fun goesElsewhere(request: WebResourceRequest): Boolean {
            if (request.isForMainFrame && !request.isRedirect && tries.isReplacing) tries.cannotGo()
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return frameFailed(request)
            tries.failed(request.url.toString())
            if (failures.error(request.url.toString(), ofALocalName(loadFailure(error.errorCode, error.description, isConnected), request.url.host, mayUseLocalNetwork))) {
                brokeOff()
                tell()
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, answer: WebResourceResponse) {
            if (!request.isForMainFrame) frameFailed(request)
        }

        private fun frameFailed(request: WebResourceRequest) {
            if (request.method == "POST") sent.frameFailed(request.url.toString())
            requests.frameHasNoFile(request.url.toString())
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // At once, whoever asked, and nobody can go on past it (docs/plan/02, WE-021).
            handler.cancel()
            tries.failed(error.url)
            failures.certificate(error.url)
        }

        /** The engine keeps a right answer until Plain ends, and gives it by itself. */
        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String?) {
            tries.asksThePerson(true)
            // It says so of the first try alone.
            val hasFailed = !handler.useHttpAuthUsernamePassword()
            events.asks(PageQuestion.SignIn(host, PageQuestion.isInClear(onTheirWay.all, loads.addressOfPage), hasFailed)) {
                tries.asksThePerson(false)
                if (it != null) handler.proceed(it.user, it.password) else handler.cancel()
            }
        }

        /** On a thread of the engine. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val asked = Asked(request)
            val address = asked.address
            if (request.isForMainFrame) {
                onTheirWay.requested(address)
                // Here and now: a word to the main thread may come after the end of a quick navigation.
                answers.requested(address, isForm = request.method == "POST")
                way.requested(address, isForm = request.method == "POST")
            }
            val stops = LocalAddress.isRefused(address) || if (request.isForMainFrame) decisions.request(address, isForm = request.method == "POST") else rules.stops(asked, decisions.lineage) { load, page -> trackers.stopped(load, page) }
            if (request.isForMainFrame || PageRequests.isOfADocument(request.requestHeaders::named)) {
                // Here and now as well.
                if (!stops) requests.requested(address, request.requestHeaders.named("Referer"), request.isForMainFrame)
                scope.launch(Dispatchers.Main) { sent.requested(address, request.method == "POST", request.isForMainFrame) }
            }
            return if (stops) refused(asked) else null
        }

        /** A form is not sent again unasked (docs/plan/02, 2.18). */
        override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) {
            if (maySendAgain) {
                maySendAgain = false
                sendsAgain = true
                // A file that answers it was not asked for by its address.
                way.over()
                // Here and now: a Stop that comes before a message that waits would be passed by.
                return resend.target.dispatchMessage(resend)
            }
            refresh.over()
            way.over()
            dontResend.sendToTarget()
            events.reloadsNothing()
            // No answer to it is there where the rules refused the page: what is asked for again is the address of that one.
            if (decisions.isRefused) failures.shown?.let { return load(it.address) }
            staysHere()
        }

        /** Always true: otherwise Android ends the app. Every view of that process hears it for itself, and none can be used again. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (!isOver) {
                isNewest()
                wishes.over()
                decisions.close()
                scripts.rendererGone()
                events.died()
            }
            return true
        }
    }

    /** The features, and behind them what only the tests hear. */
    private inner class Messages(shipped: Set<String>, isDebug: Boolean) : ScriptMessages {
        private val features = ScriptFeatures(listOf(Media(), Under(), Places(), Shades(), forms, hides), shipped, isDebug)

        override fun received(document: FrameDocument, handler: String, json: String) {
            features.received(document, handler, json)
            // Those of a form are passed on by themselves.
            if (handler != FormWords.HANDLER) others.received(document, handler, json)
        }

        /** Without rules the features have no answer, and a script that gets none does nothing. */
        override suspend fun reply(document: FrameDocument, handler: String, json: String) = (if (handler == PageHides.HANDLER && rules.hasAny) features else others).reply(document, handler, json)
        override fun heldBack(document: FrameDocument, popup: HeldPopup) {
            events.heldBack(document, popup)
            others.heldBack(document, popup)
        }

        override fun began(document: FrameDocument) {
            if (!document.isMainFrame) {
                sent.frameBegan(document.origin)
                if (requests.mayBeAsked(document.origin)) scope.launch(Dispatchers.Main) {
                    val at = scripts.evaluate(document, ScriptWorld.ENGINE, "location.href", FixedChoices.bridgeReplyTimeout) as? ScriptAnswer.Value
                    try { (at?.let { JSONTokener(it.json).nextValue() } as? String)?.let(requests::frameHasNoFile) } catch (_: JSONException) { }
                }
            }
            keptHasRun()
            shades.began(document)
            events.began(document)
            others.began(document)
        }

        override fun ended(document: FrameDocument) {
            features.ended(document)
            shades.ended(document)
            events.ended(document)
            tell()
            others.ended(document)
        }
    }

    private inner class Media : ScriptFeature {
        override val handlers = setOf("plainMedia")
        override fun received(document: FrameDocument, handler: String, json: String) {
            // A last word may come after the document has gone, and then nobody would take it back.
            if (document !in scripts.documents) return
            val said = try { JSONObject(json) } catch (_: JSONException) { return }
            media.told(document, said.optBoolean("playing"), said.optBoolean("audible"), said.optBoolean("pip"))
            tell()
        }
        override fun ended(document: FrameDocument) = media.ended(document)
    }

    private inner class Places : ScriptFeature {
        override val handlers = setOf("plainPlace")
        override fun received(document: FrameDocument, handler: String, json: String) = placed(document, json, isAsked = false)
    }

    private inner class Shades : ScriptFeature {
        override val handlers = setOf("plainDarkPages")
        override fun received(document: FrameDocument, handler: String, json: String) {
            if (document !in scripts.documents) return
            val said = try { JSONObject(json) } catch (_: JSONException) { return }
            if (!document.isMainFrame) return if (said.optBoolean("frame")) shades.frameAsks(document) else Unit
            val state = PageShades.State.of(said.optString("state")) ?: return
            val ground = said.optJSONArray("ground")?.takeIf { it.length() == 3 }?.run { Color.rgb(optInt(0), optInt(1), optInt(2)) }
            val toward = if (said.optString("to") == "light") PageAppearance.Light else PageAppearance.Dark
            if (shades.told(document, PageShades.Word(state, said.optString("mode"), said.optBoolean("own"), toward, said.optString("doc").ifEmpty { null }, ground))) tell()
        }
    }

    private inner class Under : ScriptFeature {
        override val handlers = setOf("plainGround")
        override fun received(document: FrameDocument, handler: String, json: String) {
            if (document !in scripts.documents || !document.isMainFrame) return
            ground.told(document, json)
            tell()
        }
    }
}

/** What every page view of ours has, a tab's or not. */
@Suppress("DEPRECATION") // off by default today, and said all the same
@SuppressLint("SetJavaScriptEnabled")
internal fun WebSettings.asATab() {
    javaScriptEnabled = true
    domStorageEnabled = true
    useWideViewPort = true
    loadWithOverviewMode = true
    builtInZoomControls = true
    displayZoomControls = false
    // A window that a tap opens is asked for (`onCreateWindow`), one without a tap is refused by the engine.
    setSupportMultipleWindows(true)
    javaScriptCanOpenWindowsAutomatically = false
    mediaPlaybackRequiresUserGesture = true
    safeBrowsingEnabled = true
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    allowFileAccess = false
    allowContentAccess = false
    allowFileAccessFromFileURLs = false
    allowUniversalAccessFromFileURLs = false
    asABrowser()
}

/** The keys that open a link which has the focus. */
private val OPENING = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER)

/**
 * As the engine itself sends and takes them. It knows no page.
 *
 * @param framesHaveTheirs the engine gives another site's frame cookies at all
 */
private class ProfileCookies(profile: Profile, private val tellsOfCookies: Boolean, private val framesHaveTheirs: Boolean) : PageCookies {
    @SuppressLint("RequiresFeature") // the page has its profile already
    private val cookies = profile.cookieManager

    override fun of(address: String, asker: Asker): String? {
        if (asker == Asker.ItsSite) return cookies.getCookie(address)
        if (!tellsOfCookies || asker == Asker.AnotherSitesFrame && !framesHaveTheirs) return null
        return CookieRules.sent(CookieManagerCompat.getCookieInfo(cookies, address), asker).joinToString("; ") { it.substringBefore(';') }.ifEmpty { null }
    }

    /** The engine keeps the order: who asks for them next has these. */
    override fun came(address: String, asker: Asker, lines: List<String>) {
        if (asker == Asker.AnotherSitesFrame && !framesHaveTheirs) return
        for (line in CookieRules.kept(lines, asker)) cookies.setCookie(address, line)
    }
}

private fun Map<String, String>.named(header: String) = entries.find { it.key.equals(header, ignoreCase = true) }?.value

/** The page of a window that has shown none yet. */
private const val EMPTY = "about:blank"

/** What a page view opens itself. */
private val PAGES = setOf(OutsideLinks.Kind.Web, OutsideLinks.Kind.InPage)

/** For the page rules, one question after the other. */
private val ASKING = Dispatchers.Default.limitedParallelism(1)

/** Apart from [ASKING]: the first count reads files of some megabytes, and no page waits for that. It outlives the view of a regular tab, whose last trackers are told when it has gone. */
private val COUNTING = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

/**
 * In two halves. After a frozen process wakes, the first one may be over at once, before the engine has posted a begin that waited. That has the second half to be told.
 */
private fun afterAForm(act: () -> Unit) {
    val later = MainLater()
    val half = FixedChoices.freshFormTime / 2
    val _ = later.after(half) { val _ = later.after(half, act) }
}

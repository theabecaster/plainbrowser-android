package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.webkit.WebViewFeature
import com.plainbrowser.engine.web.AuxiliaryView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpsFirst
import com.plainbrowser.core.browsercore.PageAppearanceChoices
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EngineTrouble
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.scripts.AppearanceScript
import com.plainbrowser.engine.web.scripts.PageScript
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ShippedScripts
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.engine.webwebview.scripts.BridgeTexts
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Android's System WebView. Making it touches nothing of the engine: [prepare] is the first call that does. Main thread.
 *
 * @param app the application, never a window
 * @param scope of the main thread, and as long as the process
 * @param rules what stops pages and loads, in private tabs and in the others
 * @param secure as in `HttpsTry`
 */
class WebViewFactory(
    private val app: Context, private val scope: CoroutineScope, private val rules: (isPrivate: Boolean) -> PageRules = { PageRules.None }, private val secure: (String) -> String? = HttpsFirst::of,
    /** Android has a network for Plain at this moment. */
    private val isConnected: () -> Boolean = { true },
    /** The person has let Plain into the network that the phone is in. */
    private val mayUseLocalNetwork: () -> Boolean = { true },
    /** As in `PageModes`. */
    private val wantsDesktop: (address: String, isPrivate: Boolean) -> Boolean? = { _, _ -> null },
    /** What the person chose for the look of sites. Of memory: it is asked for with every view. */
    private val appearances: (isPrivate: Boolean) -> PageAppearanceChoices = { PageAppearanceChoices() },
) : EngineFactory {
    private class Texts(val bridge: BridgeTexts, val scripts: List<PageScript>, val ofPrivate: List<PageScript>, val blobReader: String, val appearance: AppearanceScript)

    private val isDebug = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val access = EngineAccess(isDebug)
    internal val profiles = WebViewProfiles(access, rules) { access.folder(app) }
    private var texts: Texts? = null
    private var isAsked = false
    private var trouble: EngineTrouble? = null

    /** It can keep pages for Back. One that cannot loads them again, as it always did. */
    private var keepsPages = false
    private val waiting = mutableListOf<(EngineTrouble?) -> Unit>()
    private val pages = mutableSetOf<WebViewPage>()
    private val ofPrivate = mutableSetOf<WebViewPage>()
    private var shouldPause = false
    private var isPaused = false

    /** The one way to a profile, for the pool. @param folder and [mostPrivate] as in [ProfileGate] */
    fun gate(mostPrivate: Int = FixedChoices.privateProfilesPerProcess, folder: () -> File) = ProfileGate(profiles, scope, folder, isIsolated = TestIsolation.isActive, mostPrivate = mostPrivate)

    override fun prepare(done: (EngineTrouble?) -> Unit) {
        if (texts != null) return done(trouble)
        waiting += done
        if (isAsked) return
        isAsked = true
        scope.launch {
            val read = async(Dispatchers.IO) { read() }
            trouble = when {
                !access.start(app) -> EngineTrouble.DoesNotStart
                !FLOOR.all(access::supports) -> EngineTrouble.TooOld(access.provider())
                else -> null
            }
            if (trouble == null) {
                access.allowInspecting(isDebug)
                keepsPages = access.supports(WebViewFeature.BACK_FORWARD_CACHE)
            }
            texts = read.await()
            val all = waiting.toList()
            waiting.clear()
            all.forEach { it(trouble) }
        }
    }

    private fun read(): Texts {
        val files = ShippedScripts { name -> app.assets.open("page-scripts/$name").use { it.readBytes().decodeToString() } }
        // Until Google has approved Plain for passkeys the engine offers a page none.
        return Texts(BridgeTexts(files.own("bridge.js"), files.own("page.js"), files.own("fields.js"), files.own("kept.js"), files.own("wide.js"), files.handlers), files.forTabs(TabScripts.REGULAR), files.forTabs(TabScripts.PRIVATE), files.own("blob.js"), AppearanceScript(files.text(APPEARANCE)))
    }

    /** Each view adds the one for page appearance itself: it has the person's choices in it, and most pages do without it. */
    private fun ShippedScripts.forTabs(kind: TabScripts) = of(kind).filter { it.name != APPEARANCE }

    private val chosen = HashMap<Boolean, AppearanceScript.Chosen>()

    internal val hasPrivateChoices get() = true in chosen

    /** The same one for all views, as long as the choices are the same. */
    private fun appearance(isPrivate: Boolean): AppearanceScript.Chosen {
        val choices = appearances(isPrivate)
        chosen[isPrivate]?.let { if (it.choices == choices) return it }
        return checkNotNull(texts).appearance.Chosen(choices).also { chosen[isPrivate] = it }
    }

    override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean): WebViewPage =
        view(events, profile, isPrivate, own = texts?.run { if (isPrivate) ofPrivate else scripts }, others = object : ScriptMessages {})

    /** @param own other scripts than those of a regular tab */
    internal fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean, own: List<PageScript>?, others: ScriptMessages): WebViewPage {
        val texts = checkNotNull(texts?.takeIf { trouble == null }) { "a page view before the engine was prepared" }
        return WebViewPage(app, { profiles.give(it, profile, isPrivate) }, texts.bridge, own ?: texts.scripts, events, others, rules(isPrivate), secure, { wantsDesktop(it, isPrivate) }, isConnected, mayUseLocalNetwork, { appearance(isPrivate) }, keepsPages, isPrivate, isDebug, texts.blobReader, tellsOfCookies = access.supports(WebViewFeature.GET_COOKIE_INFO), closed = {
            pages -= it
            // The sites of a private session go with its last page.
            if (isPrivate && ofPrivate.remove(it) && ofPrivate.isEmpty()) chosen -= true
        }).also {
            if (isPrivate) ofPrivate += it
            pages += it
            settleTimers()
        }
    }

    override fun auxiliary(kind: ScriptView, profile: String, isPrivate: Boolean, died: () -> Unit): AuxiliaryView = auxiliary(kind, profile, isPrivate, object : ScriptMessages {}, died)

    /** @param others hears what the page's scripts say. The features that answer them come with their steps. */
    internal fun auxiliary(kind: ScriptView, profile: String, isPrivate: Boolean, others: ScriptMessages, died: () -> Unit): WebViewAuxiliary {
        require(kind != ScriptView.TAB) { "a tab's view comes from view()" }
        // A page of the reader or of a post is Plain's own.
        val rules = if (kind == ScriptView.PREVIEW || kind == ScriptView.HIDDEN) rules(isPrivate) else PageRules.None
        return WebViewAuxiliary(app, { profiles.give(it, profile, isPrivate) }, kind, checkNotNull(texts?.takeIf { trouble == null }) { "a page view before the engine was prepared" }.bridge, others, rules, died)
    }

    override fun pauseTimers(isPaused: Boolean) {
        shouldPause = isPaused
        settleTimers()
    }

    /** One call for the whole process, but only a view can make it. Without one there is nothing to pause, and what was paused stays so for the next view. */
    private fun settleTimers() {
        if (shouldPause == isPaused) return
        val any = pages.firstOrNull() ?: return
        isPaused = shouldPause
        any.pauseAllTimers(isPaused)
    }

    private companion object {
        const val APPEARANCE = "dark-pages"

        /** docs/plan/02, 2.2. Without one of them Plain asks for a newer WebView. */
        @SuppressLint("RequiresFeature")
        val FLOOR = listOf(
            WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD, WebViewFeature.WEB_MESSAGE_LISTENER, WebViewFeature.DOCUMENT_START_SCRIPT, WebViewFeature.MULTI_PROFILE,
            WebViewFeature.NAVIGATION_LISTENER, WebViewFeature.DELETE_BROWSING_DATA, WebViewFeature.VISUAL_STATE_CALLBACK, WebViewFeature.USER_AGENT_METADATA,
            WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE, WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST,
        )
    }
}

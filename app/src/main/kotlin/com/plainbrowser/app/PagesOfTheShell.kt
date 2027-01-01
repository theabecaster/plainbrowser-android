package com.plainbrowser.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import androidx.core.net.toUri
import com.plainbrowser.core.browsercore.OutsideLinks
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.engine.web.DownloadWish
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.LocalAddress
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageWord
import com.plainbrowser.engine.web.PhoneAccess
import com.plainbrowser.engine.web.PopupNotice
import com.plainbrowser.engine.web.SiteLists
import com.plainbrowser.engine.web.SitePermissions
import com.plainbrowser.engine.web.TabShell
import com.plainbrowser.platform.android.SystemAccess
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.permissions
import com.plainbrowser.ui.shell.Typed
import java.net.URISyntaxException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The shell for the pages of all tabs. Main thread. */
internal class PagesOfTheShell(
    private val window: (TabID) -> Activity?, private val isInFront: (TabID) -> Boolean, private val pages: () -> TabPages, private val command: (String) -> PlainCommand?, private val follow: (PlainCommand) -> Unit,
    override val permissions: SitePermissions, override val popupSites: SiteLists, private val links: AppLinks, private val scope: CoroutineScope, private val picker: PagePicker,
    private val forgetPrivate: () -> Unit, private val engine: () -> SearchEngine, private val downloads: () -> Downloads?,
) : TabShell {
    override fun privateSessionEnded() = forgetPrivate()
    override val searchEngine get() = engine()
    override fun openInApp(tab: EngineTab, address: String) = (window(tab.id) as? OpenWindow)?.let { links.opens(address, it) } == true

    @Suppress("UNCHECKED_CAST") // Each question says what its answer is.
    override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit {
        val prompts = (window(tab.id) as? BrowserActivity)?.prompts?.takeIf { it.canAsk() } ?: return {}.also { answer(question.unasked) }
        val typed = Typed(question::typed)
        return when (question) {
            is PageQuestion.Says -> prompts.says(tab.speaker(question.site), question.text) { answer(Unit as A) }
            is PageQuestion.Confirms -> prompts.confirms(tab.speaker(question.site), question.text, answer as (Boolean) -> Unit)
            is PageQuestion.WantsText -> prompts.wantsText(tab.speaker(question.site), question.text, question.given, typed, answer as (String?) -> Unit)
            is PageQuestion.SignIn -> prompts.signIn(question.host, question.isInClear, question.hasFailed, typed) { user, password ->
                answer((if (user != null && password != null) PageQuestion.Credentials(user, password) else null) as A)
            }
            is PageQuestion.LeavesPlain -> prompts.leavesPlain({ answer(question.unasked) }, answer as (Boolean?) -> Unit)
            is PageQuestion.Allows -> prompts.allows(question.site, question.permissions, answer as (Boolean?) -> Unit)
            is PageQuestion.Files -> pick(tab, question, answer as (PageQuestion.PickedFiles?) -> Unit)
        }
    }

    private fun pick(tab: EngineTab, question: PageQuestion.Files, answer: (PageQuestion.PickedFiles?) -> Unit): () -> Unit {
        val job = scope.launch { answer(picker.pick(tab, question.ask)) }
        return { job.cancel() }
    }

    override fun isInFront(tab: EngineTab) = isInFront(tab.id)
    override fun opened(tab: EngineTab, from: EngineTab) = pages().take(tab, from)
    override fun wantsToClose(tab: EngineTab) = pages().end(tab)

    override fun tell(tab: EngineTab, word: PageWord) { if (word == PageWord.NothingOpened) (window(tab.id) as? BrowserActivity)?.tellNothingOpened(tab) }

    override fun heldBack(tab: EngineTab, notice: PopupNotice) = (window(tab.id) as? BrowserActivity)?.tellHeldBack(tab, notice)

    /** The menu comes with docs/plan/03, SH-151. */
    override fun pressed(tab: EngineTab, element: PressedElement) = Unit

    override fun openOutside(tab: EngineTab, address: String): Boolean {
        val window = window(tab.id) ?: return false
        // Nobody takes it, or it is not open to others. Or the page wrote too much for Android to carry, which comes as a bare RuntimeException.
        return try {
            val intent = OutsideIntent.of(address, window.packageName) { window.packageManager.resolveActivity(it, ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))?.activityInfo?.packageName } ?: return false
            window.startActivity(intent)
            true
        } catch (_: RuntimeException) { false }
    }

    override fun brings(tab: EngineTab, file: DownloadWish, mayAsk: Boolean) { downloads()?.start(file, tab.id, tab.isPrivate, mayAsk) }
    override fun isDownloading(tab: TabID) = downloads()?.isRunning(tab) == true
    override fun isReadFrom(tab: TabID) = downloads()?.isReadFrom(tab) == true
    override fun hasClosed(tab: TabID) { downloads()?.tabHasClosed(tab) }

    /** As from any other app: a page is not the person. */
    override fun followOwn(tab: EngineTab, address: String) { command(address)?.let(follow) }
}

/** What the phone allows, as the window of the tab hears it, and Android's own question over that window. */
internal class WindowAccess(private val window: (TabID) -> Activity?, private val windowID: (TabID) -> WindowID?, private val up: WindowsUp, access: () -> SystemAccess) : PhoneAccess {
    private val access by lazy(LazyThreadSafetyMode.NONE, access)

    private fun mayExplain(tab: EngineTab, feature: SystemFeature) = feature.permissions.any { window(tab.id)?.shouldShowRequestPermissionRationale(it) == true }

    override suspend fun state(tab: EngineTab, feature: SystemFeature) = access.state(feature, mayExplain(tab, feature))

    override fun mayAsk(tab: EngineTab) = windowID(tab.id)?.let(up::isUp) == true && window(tab.id) is BrowserActivity

    override suspend fun untilItMayAsk(tab: EngineTab): Boolean {
        up.until(windowID(tab.id) ?: return false)
        return mayAsk(tab)
    }

    /** To its end, also when the page that wanted it has gone: Android gives a second question the answer of nobody. */
    override suspend fun ask(tab: EngineTab, features: List<SystemFeature>) = withContext(NonCancellable) {
        val window = window(tab.id) as? BrowserActivity ?: return@withContext
        val how = window.askAndroid(features.flatMap { it.permissions })
        if (how == BrowserActivity.Asked.Nobody) return@withContext
        for (feature in features) { val _ = access.answered(feature, mayExplain(tab, feature), wasShown = how == BrowserActivity.Asked.Shown) }
    }
}

/** A link in a page, as what Android starts for it. The page wrote it, so it names no part of an app and carries no rights. */
internal object OutsideIntent {
    /**
     * @param own Plain's package: a page does not reach into Plain this way, by none of its doors
     * @param taker the package that Android would give an intent to
     */
    fun of(address: String, own: String, taker: (Intent) -> String?): Intent? {
        val intent = when (OutsideLinks.kind(address)) {
            // Only fills in what the person then sends or calls.
            OutsideLinks.Kind.Direct -> Intent(if (address.startsWith("tel:", ignoreCase = true)) Intent.ACTION_DIAL else Intent.ACTION_SENDTO, address.toUri().normalizeScheme())
            // A number that is none comes as another exception than a wrong address (seen on Android 17), and a page must not end Plain with it.
            OutsideLinks.Kind.Intent -> try { Intent.parseUri(address, Intent.URI_INTENT_SCHEME) } catch (_: URISyntaxException) { return null } catch (_: RuntimeException) { return null }
            OutsideLinks.Kind.Other -> Intent(Intent.ACTION_VIEW, address.toUri().normalizeScheme())
            else -> return null
        }
        val leadsTo = intent.dataString.orEmpty()
        if (intent.`package` == own || LocalAddress.isRefused(leadsTo) || OutsideLinks.kind(leadsTo) in HIDDEN) return null
        intent.apply {
            component = null
            selector = null
            clipData = null
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            // Only what an app has opened to browsers.
            if (OutsideLinks.kind(address) != OutsideLinks.Kind.Direct) addCategory(Intent.CATEGORY_BROWSABLE)
        }
        return intent.takeIf { taker(it) != own }
    }

    /** What an intent does not carry in its address: a link of Plain's own, and another intent. */
    private val HIDDEN = setOf(OutsideLinks.Kind.Own, OutsideLinks.Kind.Intent)
}

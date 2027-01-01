package com.plainbrowser.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import androidx.core.net.toUri
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.OutsideLinks
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.shared.PlainCommand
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
import java.net.URISyntaxException

/**
 * What a page says that has no place on the screen yet: a question of these gets the answer of one that nobody is asked, and the rest is not told. The dialogs come with docs/plan/03, P3-15, whose
 * row names each of them: this set is empty when that step is done.
 */
internal val WITHOUT_A_PLACE = setOf(
    PageWord.AsksForAnotherApp, PageWord.NothingOpened, PageWord.Says, PageWord.Confirms, PageWord.WantsText, PageWord.SignIn, PageWord.Allows, PageWord.IsOff, PageWord.Files, PageWord.HeldBack,
)

/** The shell for the pages of all tabs. Main thread. */
internal class PagesOfTheShell(private val window: (TabID) -> Activity?, private val pages: () -> TabPages, private val command: (String) -> PlainCommand?, private val follow: (PlainCommand) -> Unit, override val permissions: SitePermissions, override val popupSites: SiteLists, private val links: AppLinks, private val forgetPrivate: () -> Unit) : TabShell {
    override fun privateSessionEnded() = forgetPrivate()
    override val searchEngine get() = FixedChoices.defaultSearchEngine
    override fun openInApp(tab: EngineTab, address: String) = (window(tab.id) as? OpenWindow)?.let { links.opens(address, it) } == true

    override fun ask(tab: EngineTab, word: PageWord, answer: (Boolean) -> Unit) = answer(false)

    override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit {
        answer(question.unasked)
        return {}
    }

    override fun opened(tab: EngineTab, from: EngineTab) = pages().take(tab, from)
    override fun wantsToClose(tab: EngineTab) = pages().end(tab)

    override fun tell(tab: EngineTab, word: PageWord) = Unit
    override fun heldBack(tab: EngineTab, notice: PopupNotice) = null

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

    /** As from any other app: a page is not the person. */
    override fun followOwn(tab: EngineTab, address: String) { command(address)?.let(follow) }
}

/** What the phone allows, as the window of the tab hears it. Android's own question comes with docs/plan/03, P3-15: until then nobody is asked, and nothing changes. */
internal class WindowAccess(private val window: (TabID) -> Activity?, access: () -> SystemAccess) : PhoneAccess {
    private val access by lazy(LazyThreadSafetyMode.NONE, access)

    override suspend fun state(tab: EngineTab, feature: SystemFeature) = access.state(feature, feature.permissions.any { window(tab.id)?.shouldShowRequestPermissionRationale(it) == true })
    override suspend fun ask(tab: EngineTab, features: List<SystemFeature>) = Unit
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

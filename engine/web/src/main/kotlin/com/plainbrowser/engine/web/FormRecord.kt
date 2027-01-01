package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadFormWaitFrame
import com.plainbrowser.core.browsercore.downloadFormWaitMain
import com.plainbrowser.core.browsercore.downloadFormsKept
import com.plainbrowser.engine.web.scripts.isOriginOf
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * What a tab has sent by a form. The engine names a file's address and not what was asked, and Plain can only ask for it by GET: so a file that may answer a form is not
 * asked for (docs/decisions.md, "Files of forms"). A window that a tap opened begins with a [copy] of its opener's. Main thread, in the order of the requests.
 *
 * @param N a navigation of the engine
 */
class FormRecord<N : Any>(private val clock: TimeSource.WithComparableMarks) {
    /** A form on its way: [address] is where it was sent, not where its server leads. */
    private class Form<N>(val address: String, val isMainFrame: Boolean, var navigation: N?, var until: ComparableTimeMark, val isGuess: Boolean = false)

    private val open = ArrayList<Form<N>>()

    /** The address of the main frame's load that has begun last. */
    private var latest: Pair<N, String>? = null

    /** The main frame asked for it without a form, and the engine has not told of the start. */
    private var unstarted: String? = null

    /** Addresses whose last request was a form's, the oldest first. */
    private val posted = LinkedHashSet<String>()

    /** A request that can lead to a page, of the main frame or of another. */
    fun requested(address: String, isForm: Boolean, isMainFrame: Boolean) {
        val plain = FileAddresses.key(address)
        posted -= plain
        if (!isForm) {
            // A load that nobody had announced was no form after all.
            if (isMainFrame) {
                open.removeAll { it.isMainFrame && it.isGuess && it.address == plain }
                unstarted = plain.takeIf { latest?.second != plain }
            }
            return
        }
        if (isMainFrame) unstarted = null
        posted += plain
        if (posted.size > FixedChoices.downloadFormsKept) posted -= posted.first()
        val begun = latest?.takeIf { isMainFrame && it.second == plain }?.first
        if (begun != null) open.removeAll { it.navigation === begun }
        begins(plain, isMainFrame, begun)
    }

    /** @param isExplained the app asked for it, the page announced it as a link, or it is a move in the list. Else it may be a form that a service worker took */
    fun started(navigation: N, address: String, isExplained: Boolean) {
        val plain = FileAddresses.key(address)
        latest = navigation to plain
        val isKnown = isExplained || unstarted == plain
        unstarted = null
        val unnamed = open.filter { it.isMainFrame && it.navigation == null }
        // The engine may tell of the start only after the first redirects, and then with the address they lead to.
        val sent = unnamed.find { it.address == plain } ?: if (isKnown) null else unnamed.lastOrNull()
        if (sent != null) sent.navigation = navigation
        else if (!isKnown) begins(plain, isMainFrame = true, navigation, isGuess = true)
    }

    /**
     * Not for a move within the page, which sends nothing.
     *
     * @param hasCome another page is there, and the frames of the one before are gone. Else the answer may be a file that the engine tells of in a moment
     */
    fun ended(navigation: N, hasCome: Boolean) {
        if (latest?.first === navigation) latest = null
        if (hasCome) open.removeAll { !it.isMainFrame || it.navigation === navigation }
        else for (form in open) if (form.navigation === navigation) form.until = minOf(form.until, clock.markNow() + FixedChoices.downloadFormGrace)
    }

    /** A frame's form came to an error. */
    fun frameFailed(address: String) = isOver { !it.isMainFrame && it.address == FileAddresses.key(address) }

    /** A frame has a new document of [origin], as the engine writes one: most likely the answer. */
    fun frameBegan(origin: String) {
        // A document without an origin of its own may be anybody's.
        if (origin != "null") isOver { !it.isMainFrame && isOriginOf(it.address, origin) }
    }

    /** The engine has a file. @return Plain may ask for it: no form can have brought it */
    fun mayAsk(address: String): Boolean {
        val plain = FileAddresses.key(address)
        dropLate()
        val isFree = open.isEmpty() && plain !in posted
        // This was its answer. A file of any other address says nothing of a form that is still out.
        isOver { it.address == plain }
        return isFree
    }

    /** Without those that already lead somewhere in this window: their answers come here, and the other one would never hear of their end. */
    fun copy() = FormRecord<N>(clock).also {
        it.open += open.filter { form -> form.navigation == null }.map { form -> Form(form.address, form.isMainFrame, null, form.until, form.isGuess) }
        it.posted += posted
    }

    private fun begins(address: String, isMainFrame: Boolean, navigation: N?, isGuess: Boolean = false) {
        dropLate()
        // A page may send as many as it likes from its frames.
        if (open.size >= FixedChoices.downloadFormsKept) isOver { !it.isMainFrame }
        val wait = if (isMainFrame) FixedChoices.downloadFormWaitMain else FixedChoices.downloadFormWaitFrame
        open += Form(address, isMainFrame, navigation, clock.markNow() + wait, isGuess)
    }

    private fun dropLate() {
        val now = clock.markNow()
        open.removeAll { it.until <= now }
    }

    /** One answer ends one form, the oldest of those that it fits. */
    private fun isOver(fits: (Form<N>) -> Boolean) {
        val at = open.indexOfFirst(fits)
        if (at >= 0) open.removeAt(at)
    }
}

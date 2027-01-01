package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.dialogLimit
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The questions of one view's pages (docs/plan/02, WE-019, WE-020). Each gets one answer, whatever happens: a page's script stands still until then, and with it every
 * page in the same process. A question belongs to the page's tab, and a window only shows it: one that is made anew shows it again. Main thread.
 *
 * @param shown the tab, while the person sees its page
 */
internal class PageAsks(private val shell: TabShell, private val isWindowSeen: () -> Boolean, private val shown: () -> EngineTab?) {
    /** Those that the shell shows or keeps in its line. */
    private val open = LinkedHashSet<Open<*>>()

    /**
     * For the moment when the person sees the page. While its window is made anew all of them wait; else a sign-in alone, which holds up no script. Of these no more than so
     * many at a time, seen or not, or a page behind could pile them up.
     */
    private val waiting = LinkedHashSet<Open<*>>()

    /** Pictures that the camera took for this page: each goes with it. */
    private val files = mutableListOf<() -> Unit>()

    private inner class Open<A>(val question: PageQuestion<A>, private val answer: (A) -> Unit) {
        private var close = {}
        private var interval = Interval.None

        fun ask(tab: EngineTab) {
            open += this
            interval = Signposter.begin(Signposts.enginePrompt)
            var isAnswered = false
            val close = shell.ask(tab, question) {
                val isWanted = !isAnswered && open.remove(this)
                isAnswered = true
                if (isWanted) over()
                if (it is PageQuestion.PickedFiles) if (isWanted) files += it.forget else it.forget()
                if (isWanted) answer(it)
            }
            this.close = {
                isAnswered = true
                close()
            }
        }

        /** The shell shows it no more. */
        fun leave() {
            open -= this
            over()
            // It may wait for the next window, and must not keep this one.
            close.also { close = {} }()
        }

        private fun over() {
            Signposter.end(Signposts.enginePrompt, interval, question.word)
            interval = Interval.None
        }

        fun takeBack() = answer(question.unasked)
    }

    /** A file picker is open for the page: another app's window, over a page that nobody may take away meanwhile. */
    val hasPicker get() = open.any { it.question is PageQuestion.Files }

    /** The tab whose window is being made anew, from the end of the one until the next shows this tab or another. */
    private var held: EngineTab? = null
    val isHeld get() = held != null

    /** Something of the page waits for its next window, and nobody may take the page away meanwhile. */
    val holdsPage get() = isHeld && (waiting.isNotEmpty() || wishes.isNotEmpty())

    /** The window ends, and another takes its place: nothing is answered. */
    fun hold() {
        held = shown() ?: return
        for (one in open.toList()) if (one.question !is PageQuestion.Files) {
            one.leave()
            waiting += one
        }
    }

    /** Another tab stands in front there by now. */
    fun letGo() {
        held = null
        waiting.filter { it.question !is PageQuestion.SignIn }.forEach {
            waiting -= it
            it.takeBack()
        }
        settled()
    }

    /** Those who want to know whether the person sees the page, while its window is made anew. */
    private val unsettled = LinkedHashSet<CancellableContinuation<Unit>>()
    private fun settled() = unsettled.toList().also { unsettled.clear() }.forEach { it.resume(Unit) }

    private suspend fun isSeen(tab: EngineTab): Boolean {
        while (isHeld) wait(unsettled)
        return shown() === tab
    }

    private suspend fun wait(line: LinkedHashSet<CancellableContinuation<Unit>>) = suspendCancellableCoroutine { wait ->
        line += wait
        wait.invokeOnCancellation { line -= wait }
    }

    /** Wishes that go on when the person sees the page. */
    private val unseen = LinkedHashSet<CancellableContinuation<Unit>>()

    /** What the page wants of the phone, and how each ends with a no. */
    private val wishes = LinkedHashSet<() -> Unit>()

    /** @return ends it with a no */
    fun want(permissions: List<SitePermission>, site: String, answer: (Boolean) -> Unit): () -> Unit {
        val tab = shown() ?: held
        if (tab == null) {
            answer(false)
            return {}
        }
        var isOver = false
        var takeBack = {}
        val end = { takeBack() }
        takeBack = shell.permissions.ask(SiteRequest(tab, tab.isPrivate, permissions, site, isShown = { shown() === tab }, isSeen = { isSeen(tab) }, untilShown = { wait(unseen) }, isInSight = { shown() === tab && isWindowSeen() }) { question, said ->
            ask(question, said)
            return@SiteRequest { (open + waiting).filter { it.question === question }.forEach(::withdraw) }
        }) {
            isOver = true
            wishes -= end
            answer(it)
        }
        if (!isOver) wishes += end
        return end
    }

    fun <A> ask(question: PageQuestion<A>, answer: (A) -> Unit) {
        val tab = shown()
        val asked = Open(question, answer)
        when {
            question is PageQuestion.SignIn && (open + waiting).count { it.question is PageQuestion.SignIn } >= FixedChoices.dialogLimit -> answer(question.unasked)
            isDialog(question) && (tab ?: held)?.dialogs?.allows() != true -> answer(question.unasked)
            tab != null -> asked.ask(tab)
            isHeld || question is PageQuestion.SignIn -> waiting += asked
            else -> answer(question.unasked)
        }
    }

    private fun isDialog(question: PageQuestion<*>) = question is PageQuestion.Says || question is PageQuestion.Confirms || question is PageQuestion.WantsText

    /** The person sees the page. */
    fun appeared() {
        val tab = shown() ?: return
        held = null
        settled()
        waiting.toList().also { waiting.clear() }.forEach { it.ask(tab) }
        unseen.toList().also { unseen.clear() }.forEach { it.resume(Unit) }
    }

    /** They do not any more. */
    fun disappeared() {
        if (isHeld) return
        for (one in open.toList()) {
            // The chooser is another app's window, and it is what covers the page.
            if (one.question is PageQuestion.Files) continue
            one.leave()
            if (one.question is PageQuestion.SignIn) waiting += one else one.takeBack()
        }
    }

    /** The scripts of other pages stand still with this one's, and the person wants one of those. */
    fun endMessages() = (open + waiting).filter { isDialog(it.question) }.forEach(::withdraw)

    private fun withdraw(one: Open<*>) {
        if (!waiting.remove(one)) one.leave()
        one.takeBack()
    }

    /** Another page is there, or the view ends. */
    fun pageHasGone() {
        takeBack()
        files.toList().also { files.clear() }.forEach { it() }
    }

    /** Another page is there, or the person wants something else, or the view ends. */
    fun takeBack() {
        wishes.toList().forEach { it() }
        val all = open + waiting
        waiting.clear()
        open.toList().forEach { it.leave() }
        all.forEach { it.takeBack() }
    }
}

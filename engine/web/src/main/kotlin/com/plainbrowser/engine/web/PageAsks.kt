package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.dialogLimit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The questions of one view's pages (docs/plan/02, WE-019, WE-020). Each gets one answer, whatever happens: a page's script stands still until then, and with it every
 * page in the same process. Main thread.
 *
 * @param shown the tab, while the person sees its page
 */
internal class PageAsks(private val shell: TabShell, private val shown: () -> EngineTab?) {
    /** Those that the shell shows or keeps in its line. */
    private val open = LinkedHashSet<Open<*>>()

    /** For the moment when the person sees the page. Only a sign-in waits: it holds up no script. No more than so many at a time, seen or not, or a page behind could pile them up. */
    private val waiting = LinkedHashSet<Open<*>>()

    /** Pictures that the camera took for this page: each goes with it. */
    private val files = mutableListOf<() -> Unit>()

    private inner class Open<A>(val question: PageQuestion<A>, private val answer: (A) -> Unit) {
        private var close = {}

        fun ask(tab: EngineTab) {
            open += this
            var isAnswered = false
            val close = shell.ask(tab, question) {
                val isWanted = !isAnswered && open.remove(this)
                isAnswered = true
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
            close()
        }

        fun takeBack() = answer(question.unasked)
    }

    /** A file picker is open for the page: another app's window, over a page that nobody may take away meanwhile. */
    val hasPicker get() = open.any { it.question is PageQuestion.Files }

    /** Wishes that go on when the person sees the page. */
    private val unseen = LinkedHashSet<CancellableContinuation<Unit>>()

    private suspend fun untilShown() = suspendCancellableCoroutine { wait ->
        unseen += wait
        wait.invokeOnCancellation { unseen -= wait }
    }

    /** What the page wants of the phone, and how each ends with a no. */
    private val wishes = LinkedHashSet<() -> Unit>()

    /** @return ends it with a no */
    fun want(permissions: List<SitePermission>, site: String, answer: (Boolean) -> Unit): () -> Unit {
        val tab = shown()
        if (tab == null) {
            answer(false)
            return {}
        }
        var isOver = false
        var takeBack = {}
        val end = { takeBack() }
        takeBack = shell.permissions.ask(SiteRequest(tab, tab.isPrivate, permissions, site, isShown = { shown() === tab }, ::untilShown, ::ask)) {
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
            tab == null && question is PageQuestion.SignIn -> waiting += asked
            tab == null || isDialog(question) && !tab.dialogs.allows() -> answer(question.unasked)
            else -> asked.ask(tab)
        }
    }

    private fun isDialog(question: PageQuestion<*>) = question is PageQuestion.Says || question is PageQuestion.Confirms || question is PageQuestion.WantsText

    /** The person sees the page. */
    fun appeared() {
        val tab = shown() ?: return
        waiting.toList().also { waiting.clear() }.forEach { it.ask(tab) }
        unseen.toList().also { unseen.clear() }.forEach { it.resume(Unit) }
    }

    /** They do not any more. */
    fun disappeared() {
        for (one in open.toList()) {
            // The chooser is another app's window, and it is what covers the page.
            if (one.question is PageQuestion.Files) continue
            one.leave()
            if (one.question is PageQuestion.SignIn) waiting += one else one.takeBack()
        }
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

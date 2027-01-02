package com.plainbrowser.engine.web

/** What a finished search found. @property at which match the page shows, from 1; 0 without one */
data class Found(val at: Int, val of: Int)

/** The engine's own search in the page of one view. Its answers go to [PageFind.answered]. */
interface PageSearch {
    /** Marks every match, and moves the page to the first one from where it stands. Case does not count. */
    fun seek(words: String)
    /** To the next match, or the one before, and around the end of the page. */
    fun step(isForward: Boolean)
    /** The marks go. */
    fun clear()
}

/**
 * Find on Page in one view, for one document (docs/plan/02, WE-063): another document ends it, as the iPhone's engine does, and a step inside the page does not. Main thread.
 *
 * @param found null: nothing is sought, or the answer is still to come
 * @param ended the document went, or the view. Not after [close]
 */
class PageFind internal constructor(private val search: PageSearch, found: (Found?) -> Unit, ended: () -> Unit) {
    private var found: ((Found?) -> Unit)? = found
    private var ended: (() -> Unit)? = ended
    private var words = ""
    private var told: Found? = null

    /** The engine has answered for [words]. */
    private var hasAnswer = false

    var isOver = false
        private set

    fun seek(words: String) {
        if (isOver || words == this.words) return
        this.words = words
        hasAnswer = false
        told = null
        if (words.isEmpty()) {
            search.clear()
            found?.invoke(null)
        } else {
            search.seek(words)
        }
    }

    fun step(isForward: Boolean) { if (!isOver && words.isNotEmpty()) search.step(isForward) }

    /** @param at counted from 0 */
    fun answered(at: Int, of: Int, isFinished: Boolean) {
        // The engine counts a long page in parts, and may still answer for words that are gone, as after the end.
        if (!isFinished || words.isEmpty()) return
        val isFirst = !hasAnswer
        hasAnswer = true
        // The engine goes on with the words of the document before while this one is still empty, and then holds that nothing is there. Asked again it looks.
        if (isFirst && of == 0) return search.seek(words)
        tell(if (of > 0) Found(at + 1, of) else NOTHING)
    }

    private fun tell(now: Found) {
        if (now == told) return
        told = now
        found?.invoke(now)
    }

    /** Nothing of it is kept: the words may be private, and the view goes on. */
    private fun letGo() {
        isOver = true
        search.clear()
        words = ""
        told = null
        found = null
        ended = null
    }

    fun close() {
        if (!isOver) letGo()
    }

    internal fun end() {
        if (isOver) return
        val ended = ended
        letGo()
        ended?.invoke()
    }

    private companion object { val NOTHING = Found(0, 0) }
}

/** The one search that a view has: a second one takes the place of the first. */
class PageFinds(private val search: PageSearch) {
    private var now: PageFind? = null

    fun open(found: (Found?) -> Unit, ended: () -> Unit): PageFind {
        now?.end()
        return PageFind(search, found, ended).also { now = it }
    }

    fun answered(at: Int, of: Int, isFinished: Boolean) { now?.answered(at, of, isFinished) }

    /** The document that was sought in is there no more, or its view is not. */
    fun pageHasGone() {
        now?.end()
        now = null
    }
}

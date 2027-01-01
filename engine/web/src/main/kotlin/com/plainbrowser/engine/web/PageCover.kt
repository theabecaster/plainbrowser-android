package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.pageDrawnWait
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts

/**
 * Lies over a page that was put into its window again, until the engine says that it is drawn. It goes on that word, never after a time alone: once in 137 returns
 * a page stayed empty (docs/research/engine-bars-2026-12-28.md, section 27).
 *
 * Without the word the page is asked to draw again, and after the same time once more it is taken out of its window and put back; then the cover goes all the same: a
 * page whose script is busy gives no word for long, and nobody could use it. One that holds the keys is not taken out: a field would lose
 * them and an unfinished word. No touch reaches it before.
 *
 * A view that has no page yet is another case: an empty view shows black or white of its own. Its cover waits for the first page without a limit, also while nothing is
 * loading. Only when the page is there the word is asked for, for an empty view is drawn at once. A page that still loads may have nothing to draw yet, as one that
 * waits for its style: the time without a word counts from the load's end, and what the view shows until then is its own white or black.
 *
 * **Neither act is proven.** The empty page never came again to try them on. How each cover ended is in the trace, so that we learn whether it happens and what helps.
 */
internal class PageCover(private val later: Later) {
    /** @property isShown the page is before the eyes now */
    enum class End(val isShown: Boolean = true) {
        Drawn,
        DrawnWhenAsked,

        /** No word: the page was taken out of its window and put back. */
        PutBack,

        /** No word, and the page was left where it is. */
        NoWord,

        /** The load came to no page. */
        NoPage(isShown = false),

        /** What lay under it is nothing to see any more, and its next cover takes its place at once. */
        Lost(isShown = false),

        /** The page left first. */
        Left(isShown = false),
    }

    private var open: (End) -> Unit = {}

    /** The word was asked for, for the document that is in the view. */
    private var isAsked = false
    private var ask: () -> Unit = {}

    /** How it ends with the word. */
    private var word = End.Drawn

    /** Begins the time without a word. Null while there is no cover. */
    private var count: (() -> Unit)? = null
    private var isCounting = false
    private var isEmpty = false
    private var wait: Later.Cancel? = null

    /** What comes after [wait]. */
    private var next: (() -> Unit)? = null

    /** Counts covers, and the documents under each: a word that comes after its page has left, or after another took its place, is nobody's. */
    private var number = 0

    var isUp = false
        private set

    private var interval: Interval? = null

    /** Somebody waits for a page or for its picture. The trace counts from here: an empty tab may lie under its cover for hours. */
    var isLoading = false
        private set

    /** Whether anybody sees the window. While nobody does nothing is drawn, and the wait stands; it begins anew when the window is back. */
    var isSeen = true
        set(value) {
            if (field == value) return
            field = value
            wait?.cancel()
            wait = null
            if (!value || !isUp || !isAsked) return
            // Nothing is drawn unseen, and the engine may have lost the word with that. It is asked anew, and has the whole time for it.
            if (isCounting) count?.invoke()
            again()
        }

    private var again: () -> Unit = {}

    /**
     * @param putBack takes the page out of its window and puts it back. False: it must stay, and nothing happened.
     * @param isEmpty the view has drawn no page yet: nobody asks for the word before [came], and the view is never put back
     * @param isLoading as long as it is false nobody waits, until [loads]
     * @param gone the cover goes
     */
    fun up(page: EngineView, putBack: () -> Boolean, isEmpty: Boolean = false, isLoading: Boolean = true, gone: (End) -> Unit) {
        end(End.Left)
        number++
        isUp = true
        if (isLoading) loads()
        open = { how ->
            interval?.let { Signposter.end(Signposts.tabCover, it, how) }
            interval = null
            gone(how)
        }
        this.isEmpty = isEmpty
        word = End.Drawn
        ask = {
            val mine = number
            page.whenDrawn { if (mine == number) end(word) }
        }
        again = {
            page.drawAgain()
            ask()
        }
        count = {
            after {
                word = End.DrawnWhenAsked
                after { end(if (!isEmpty && putBack()) End.PutBack else End.NoWord) }
                page.drawAgain()
            }
        }
        if (!isEmpty) came()
    }

    /** Its first page is on its way now. */
    fun loads() {
        if (!isUp || isLoading) return
        isLoading = true
        interval = Signposter.begin(Signposts.tabCover)
    }

    /**
     * The page is there, and each of its changes says so again.
     *
     * @param isLoading counts for a view that had no page: its time without a word begins at the end of the load, and anew at the end of the next one
     */
    fun came(isLoading: Boolean = false) {
        // Its picture is waited for from now on, also when nobody was told of a load. A failure ends that wait, and the time with it.
        loads()
        // First, for the word may come at once.
        if (isUp && !isAsked) {
            isAsked = true
            ask()
        }
        val counts = !isLoading || !isEmpty
        if (!isUp || counts == isCounting) return
        isCounting = counts
        if (counts) count?.invoke() else stop()
    }

    /** Another document is in the view: what was asked and counted for the one before is void. [came] tells when there is something of it to wait for. */
    fun another() {
        if (!isUp) return
        number++
        isAsked = false
        word = End.Drawn
        isCounting = false
        stop()
    }

    private fun stop() {
        next = null
        wait?.cancel()
        wait = null
    }

    private fun after(act: () -> Unit) {
        next = act
        run()
    }

    private fun run() {
        val act = next?.takeIf { isSeen } ?: return
        wait = later.after(FixedChoices.pageDrawnWait) {
            next = null
            act()
        }
    }

    /** The page leaves, or the cover is no longer wanted. */
    fun end(how: End = End.Left) {
        if (!isUp) return
        isUp = false
        isLoading = false
        number++
        isAsked = false
        ask = {}
        count = null
        again = {}
        isCounting = false
        stop()
        // The engine may keep a word that it still owes, and with it this cover. The window must not hang on that.
        val last = open
        open = {}
        last(how)
    }
}

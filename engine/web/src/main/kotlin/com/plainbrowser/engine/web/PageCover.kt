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
 * page whose script is busy gives no word for long, and nobody could use it. One that holds the keys, or that a person has touched since it came, is not taken out: a
 * field would lose the keys and an unfinished word.
 *
 * A view that has no page yet is another case: an empty view shows black or white of its own. Its cover waits for the first page without a limit, also while nothing is
 * loading. Only when the page is there the word is asked for, for an empty view is drawn at once.
 *
 * **Neither act is proven.** The empty page never came again to try them on. How each cover ended is in the trace, so that we learn whether it happens and what helps.
 */
internal class PageCover(private val later: Later) {
    enum class End {
        Drawn,
        DrawnWhenAsked,

        /** No word: the page was taken out of its window and put back. */
        PutBack,

        /** No word, and the page was left where it is. */
        NoWord,

        /** The load came to no page. */
        NoPage,

        /** The page left first. */
        Left,
    }

    private var open: (End) -> Unit = {}

    /** Asks for the word. Null once that was done. */
    private var ask: (() -> Unit)? = null
    private var wait: Later.Cancel? = null

    /** What comes after [wait]. */
    private var next: (() -> Unit)? = null

    /** Counts covers: a word that comes after its page has left is nobody's. */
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
            run()
        }

    /**
     * @param putBack takes the page out of its window and puts it back. False: it must stay, and nothing happened.
     * @param isEmpty the view had no page yet: nobody asks for the word before [came], and the view is never put back
     * @param isLoading as long as it is false nobody waits, until [loads]
     * @param gone the cover goes
     */
    fun up(page: EngineView, putBack: () -> Boolean, isEmpty: Boolean = false, isLoading: Boolean = true, gone: () -> Unit) {
        end(End.Left)
        val mine = ++number
        isUp = true
        if (isLoading) loads()
        open = { how ->
            interval?.let { Signposter.end(Signposts.tabCover, it, how) }
            interval = null
            gone()
        }
        ask = {
            var word = End.Drawn
            after {
                word = End.DrawnWhenAsked
                after { end(if (!isEmpty && putBack()) End.PutBack else End.NoWord) }
                page.drawAgain()
            }
            page.whenDrawn { if (mine == number) end(word) }
        }
        if (!isEmpty) came()
    }

    /** Its first page is on its way now. */
    fun loads() {
        if (!isUp || isLoading) return
        isLoading = true
        interval = Signposter.begin(Signposts.tabCover)
    }

    /** The first page of the view is there. Nothing to do for a view that had one. */
    fun came() {
        val asks = ask ?: return
        ask = null
        asks()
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
        ask = null
        next = null
        wait?.cancel()
        wait = null
        // The engine may keep a word that it still owes, and with it this cover. The window must not hang on that.
        val last = open
        open = {}
        last(how)
    }
}

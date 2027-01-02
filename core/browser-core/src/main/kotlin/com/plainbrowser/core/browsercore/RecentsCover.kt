package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * When a private window is covered, so that its card in Recents shows nothing of it (docs/plan/03, 2.7 item 1). Android draws that card from the living
 * window for as long as Recents is open, and pauses nothing meanwhile. What tells of it is Android's word that dialogs should close, with "recentapps" or
 * "homekey" as the reason. It comes before the card begins to shrink, and never for the shade, a dialog, a tap into the other half of a split screen or the
 * question for a PIN: all of these take the focus too, so the focus alone does not cover.
 *
 * The word can come and nothing follow. The cover goes when the focus was not lost within [FixedChoices.recentsWordDoubt], or once it is back. The reasons are
 * not documented: where a phone gives none, the window is covered when it is paused.
 *
 * Not covered: a window in a split screen while the other half is in use. Nothing would say that Recents has closed, and a page that is being read must not
 * stay dark.
 *
 * Main thread.
 *
 * @param after runs what it is given after a time
 * @param changed is told each time [isUp] changes
 */
class RecentsCover(private val after: (Duration, () -> Unit) -> Unit, private val changed: (isUp: Boolean) -> Unit) {
    private enum class Word { None, Covers, Doubted }

    var isUp = false
        private set
    private var word = Word.None
    private var words = 0
    /** Since the last word. */
    private var hasLostFocus = false
    private var hasFocus = false
    private var isTopmost = false
    private var isPaused = false
    private var isStopped = false
    private var isUnderOurSheet = false

    /** `ACTION_CLOSE_SYSTEM_DIALOGS` came. */
    fun dialogsClose(reason: String?) {
        if (reason !in LEAVING || !isTopmost && !isUnderOurSheet) return
        word = Word.Covers
        hasLostFocus = !hasFocus
        val mine = ++words
        after(FixedChoices.recentsWordDoubt) { if (mine == words && word == Word.Covers && !hasLostFocus) become(Word.Doubted) }
        after(FixedChoices.recentsWordLate) { if (mine == words && word == Word.Doubted) become(Word.None) }
        update()
    }

    /** @param isOurs this window has the keys, or a window of its own over it: a dialog, a menu */
    fun focus(isOurs: Boolean) {
        if (isOurs == hasFocus) return
        hasFocus = isOurs
        if (!isOurs) {
            hasLostFocus = true
            // A slow phone.
            if (word == Word.Doubted) become(Word.Covers)
        } else if (hasLostFocus) become(Word.None)
    }

    fun topmost(isTopmost: Boolean) {
        this.isTopmost = isTopmost
        if (isTopmost) return
        // On the way out the pause follows in the same moment. Without one the other half of a split screen is in use now.
        val mine = words
        after(FixedChoices.recentsWordDoubt) { if (mine == words && !this.isTopmost && !isPaused) become(Word.None) }
    }

    /** Plain opens a sheet of the system's over its own window: Share, the question for a PIN. The page behind it stays, as on the iPhone, until the next [resumed]. */
    fun ourSheetOpens() { isUnderOurSheet = true }

    /** Its answer came. Android may give one without showing anything, and then no [resumed] follows. */
    fun ourSheetIsOver() { if (!isPaused) isUnderOurSheet = false }

    fun paused() {
        isPaused = true
        update()
    }

    fun stopped() {
        isStopped = true
        update()
    }

    fun resumed() {
        isPaused = false
        isStopped = false
        isUnderOurSheet = false
        become(Word.None)
    }

    private fun become(next: Word) {
        word = next
        update()
    }

    private fun update() {
        val now = word == Word.Covers || isStopped || isPaused && !isUnderOurSheet
        if (now == isUp) return
        isUp = now
        changed(now)
    }

    private companion object {
        /** Not for the power menu, the assistant or a screen that goes dark, which give other reasons. */
        val LEAVING = setOf("recentapps", "homekey")
    }
}

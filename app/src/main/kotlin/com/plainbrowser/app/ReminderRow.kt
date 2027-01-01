package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.android.BrowserRole
import com.plainbrowser.ui.shell.SearchRow
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the row needs of its window. */
internal interface ReminderPlaces {
    /** The window shows regular tabs. */
    val isRegular: Boolean
    /** The open field is the search that Plain opens by itself at a start, perhaps over the page of the last time. */
    val isFreshSearch: Boolean
    /** Nothing is in the tab, or there is none. Not before the stored tabs are read. */
    val isEmpty: Boolean
    /** The window is used, and the row is there to be seen. Who changes it tells [ReminderRow.sightChanged]. */
    val isInSight: Boolean
    /** Other rows stand under the untouched field now. */
    fun changed()
    fun ask(): BrowserQuestion.Way
    /** Android's list of default apps. False: this phone has none. */
    fun openList(): Boolean
    /** A yes: felt, as it is said. */
    fun isDone()
}

/**
 * The reminder as a row in one window's empty field (iOS: `BrowserViewController+DefaultAsk`). Decided as the field opens, and from then on only taken away, so that none
 * comes under a finger. It belongs to the window and outlives its Activity: Android's question may be answered after a turn or an unfolding made another one.
 */
internal class ReminderRow(
    private val reminder: BrowserReminder, private val scope: CoroutineScope, clock: TimeSource = TimeSource.Monotonic,
    private val wait: suspend (Duration) -> Unit = ::delay,
) {
    /** Of the window's Activity now. Null between two of them. */
    private var places: ReminderPlaces? = null
    val question = BrowserQuestion(clock) { places?.openList() == true }

    private enum class Trip { None, Question, Answered, List, Away }

    var row: SearchRow.DefaultBrowser? = null
        private set
    private var isOpen = false
    private var trip = Trip.None
    /** The question before the person is the row's, also once the row has gone. Settings asks the same one. */
    private var isAskOfRow = false
    private var sight: Job? = null
    private val leave = reminder.observe(::reminderChanged)

    fun attach(places: ReminderPlaces) { this.places = places }

    fun detach(places: ReminderPlaces) {
        if (this.places !== places) return
        this.places = null
        sightChanged()
    }

    /** @param comesBack the field was open when its view went, and goes on in another one: so does the row */
    fun opened(comesBack: Boolean = false) {
        val places = places ?: return
        if (comesBack && isOpen) {
            // What ended meanwhile, and a field that came back in the other mode.
            if (!places.isRegular || row?.isDone == false && trip == Trip.None && !reminder.mayShow()) over()
            return sightChanged()
        }
        over()
        isOpen = true
        if (places.isRegular && (places.isFreshSearch || places.isEmpty) && reminder.mayShow()) put(SearchRow.DefaultBrowser(isDone = false))
    }

    fun fieldClosed() {
        isOpen = false
        over()
    }

    /** Something was typed. What is on its way ends without a word. */
    fun over() {
        trip = Trip.None
        put(null)
    }

    private fun put(next: SearchRow.DefaultBrowser?) {
        row = next
        sightChanged()
    }

    private fun drop() {
        over()
        places?.changed()
    }

    private fun reminderChanged() {
        if (row?.isDone == false && trip == Trip.None && !reminder.mayShow()) drop()
    }

    /** The ask ends once Android's question or its list came before the person. Whether the question did is known with its answer. */
    fun picked() {
        if (row?.isDone != false || trip != Trip.None) return
        val way = places?.ask() ?: return
        trip = when (way) {
            BrowserQuestion.Way.Question -> Trip.Question
            BrowserQuestion.Way.List -> Trip.List
            BrowserQuestion.Way.Nowhere -> return
        }
        isAskOfRow = way == BrowserQuestion.Way.Question
        sightChanged()
        if (way == BrowserQuestion.Way.List) reminder.end()
    }

    /** Its own Close: this ask is over. */
    fun dismissed() {
        if (row?.isDone != false) return
        Signposter.event(Signposts.defaultBrowserCardClose)
        drop()
        reminder.end()
    }

    /** Android's question has its answer. It may have shown none, and then its list of default apps comes up. */
    fun answered(isYes: Boolean) {
        val way = question.answered(isYes) ?: return
        if (!isAskOfRow) return
        isAskOfRow = false
        if (trip == Trip.Question) trip = when (way) {
            BrowserQuestion.Way.Question -> Trip.Answered
            BrowserQuestion.Way.List -> Trip.List
            BrowserQuestion.Way.Nowhere -> Trip.None
        }
        if (way != BrowserQuestion.Way.Nowhere) return reminder.end()
        // The row goes on, unless another window ended the ask meanwhile.
        reminderChanged()
        sightChanged()
    }

    fun left() { if (trip == Trip.List) trip = Trip.Away }

    /** Whether the role that is read from now on is the answer. While the list only comes up it is not. */
    val awaitsRole get() = trip == Trip.Answered || trip == Trip.Away

    /** A yes: the row says so until the field is used or closed. A no needs no word. */
    fun settle(role: BrowserRole) {
        if (!awaitsRole) return
        if (role != BrowserRole.Held) return drop()
        trip = Trip.None
        put(SearchRow.DefaultBrowser(isDone = true))
        places?.changed()
        places?.isDone()
    }

    /** The row came into sight or went out of it: today counts once it has been there for a moment without a break. */
    fun sightChanged() {
        val isSeen = row?.isDone == false && trip == Trip.None && places?.isInSight == true
        if (isSeen == (sight != null)) return
        sight?.cancel()
        sight = if (!isSeen) null else scope.launch {
            wait(FixedChoices.defaultBrowserAskInSight)
            reminder.seen()
        }
    }

    fun end() {
        over()
        leave()
    }
}

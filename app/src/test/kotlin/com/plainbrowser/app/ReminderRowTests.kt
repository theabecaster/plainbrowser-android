package com.plainbrowser.app

import android.content.ActivityNotFoundException
import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.EarlyResult
import com.plainbrowser.platform.android.BrowserRole
import com.plainbrowser.ui.shell.SearchRow
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the reminder's row stands in a window's field, and what ends it. Its dates alone: `DefaultBrowserAsksTests`. */
class ReminderRowTests {
    private val lost = ArrayList<Throwable>()
    private val scope = CoroutineScope(Dispatchers.Unconfined + CoroutineExceptionHandler { _, fault -> lost += fault })
    private val role = MutableStateFlow<BrowserRole?>(BrowserRole.Open)
    private var now = Instant.parse("2027-03-10T12:00:00Z")
    private val kept = ArrayList<DefaultBrowserAsks>()
    private var file = CompletableDeferred(DefaultBrowserAsks(metAt = now - 3.days))
    private val reminder = BrowserReminder(scope, role, { now }, EarlyResult(), { file.await() }, { kept += it })
    private val clock = TestTimeSource()

    private inner class Window(reminder: BrowserReminder = this@ReminderRowTests.reminder) : ReminderPlaces {
        override var isRegular = true
        override var isFreshSearch = false
        override var isEmpty = true
        override var isInSight = true
            set(value) { field = value; rows.sightChanged() }
        /** Android has no question for it, or no list. */
        var cannotAsk = false
        var hasList = true
        var asked = 0
        var lists = 0
        var changes = 0
        var done = 0
        var second = CompletableDeferred<Unit>()
        override fun changed() { changes++ }
        override fun ask() = rows.question.ask(hasFocus = true) {
            asked++
            if (cannotAsk) throw ActivityNotFoundException()
        }
        override fun openList() = hasList.also { lists++ }
        override fun isDone() { done++ }
        val rows = ReminderRow(reminder, scope, clock) { second.await() }.also { it.attach(this) }
        val shown get() = rows.row?.isDone

        fun aSecondPasses() { second.also { second = CompletableDeferred() }.complete(Unit) }
        /** As a person does: the question took the focus, and stood for a while. */
        fun answers(isYes: Boolean) {
            rows.question.losesFocus()
            clock += 1.seconds
            rows.answered(isYes)
        }
        /** Android said no by itself. */
        fun isSilent() = rows.answered(isYes = false)
        fun comesBackWith(next: BrowserRole) {
            val isAnswer = rows.awaitsRole
            role.value = next
            if (isAnswer) rows.settle(next)
        }
    }

    private fun window(opens: Boolean = true) = Window().also {
        reminder.begin()
        if (opens) it.rows.opened()
    }

    @Test fun itStandsInTheEmptyFieldOfARegularTab() {
        val window = window()
        assertEquals(false, window.shown)
        // The field asks for its rows itself.
        assertEquals(0, window.changes)
        for (at in listOf<Window.() -> Unit>({ isRegular = false }, { isEmpty = false }, { isRegular = false; isFreshSearch = true })) {
            val other = window(opens = false).apply(at)
            other.rows.opened()
            assertNull(other.shown)
        }
    }

    @Test fun itStandsInTheSearchThatAStartOpensOverAPageUntilThatCloses() {
        val window = window(opens = false)
        window.isEmpty = false
        window.isFreshSearch = true
        window.rows.opened()
        assertEquals(false, window.shown)
        window.rows.fieldClosed()
        window.isFreshSearch = false
        window.rows.opened()
        assertNull(window.shown)
    }

    @Test fun onlyAPhoneThatCanChooseIsAsked() {
        for (none in listOf(BrowserRole.Held, BrowserRole.Unavailable)) {
            role.value = none
            assertNull(window().shown)
        }
    }

    @Test fun notOnTheFirstDay() {
        file = CompletableDeferred(DefaultBrowserAsks(metAt = now))
        assertNull(window().shown)
    }

    /** A start reads them beside its first frame. What comes later than the field comes into the next one. */
    @Test fun aStartHasTheRowAtOnceAndNoRowComesLate() {
        val dates = DefaultBrowserAsks(metAt = now - 3.days)
        file = CompletableDeferred()
        val late = window()
        file.complete(dates)
        assertEquals(null to 0, late.shown to late.changes)
        late.rows.opened()
        assertEquals(false, late.shown)

        val read = EarlyResult<DefaultBrowserAsks>()
        val start = BrowserReminder(scope, role, { now }, read, { error("it has them") }) { kept += it }
        val before = Window(start)
        before.rows.opened()
        assertFalse("nothing was read", start.isLate)
        read.give(dates)
        assertEquals(null to true, before.shown to start.isLate)
        val first = Window(start)
        first.rows.opened()
        assertEquals("before anything began", false to null, first.shown to before.shown)
        start.begin()
        start.end()
        assertEquals(null to 1, first.shown to kept.lastOrNull()?.ended)
    }

    @Test fun withoutTheRoleItDoesNotShow() {
        role.value = null
        val window = window()
        role.value = BrowserRole.Open
        assertEquals(null to 0, window.shown to window.changes)
    }

    /** What is decided at the opening stays so: nothing comes under a finger. */
    @Test fun inAnOpenFieldItNeverComesLater() {
        role.value = BrowserRole.Held
        val window = window()
        role.value = BrowserRole.Open
        now += 3.days
        assertNull(window.shown)
        window.rows.opened()
        assertEquals(false, window.shown)
    }

    @Test fun typingTakesItAwayForThisOpeningAlone() {
        val window = window()
        window.rows.over()
        assertNull(window.shown)
        assertEquals(0, kept.size)
        window.rows.opened()
        assertEquals(false, window.shown)
    }

    @Test fun itsCloseEndsTheAskInEveryWindow() {
        val (one, other) = window() to window()
        one.rows.dismissed()
        assertEquals(listOf(null, null), listOf(one.shown, other.shown))
        assertEquals(listOf(1, 1), listOf(one.changes, other.changes))
        assertEquals(1, kept.lastOrNull()?.ended)
        now += 13.days
        assertNull(window().shown)
        now += 1.days
        assertEquals(false, window().shown)
    }

    @Test fun aYesIsSaidInTheRowUntilTheFieldCloses() {
        val (one, other) = window() to window()
        one.rows.picked()
        assertEquals(1, one.asked)
        assertEquals("nobody knows yet whether the question is seen", listOf(0, false, false), listOf(kept.size, one.shown, other.shown))
        one.answers(isYes = true)
        assertEquals("the ask has ended, and the row waits for the role", 1 to false, kept.lastOrNull()?.ended to one.shown)
        assertNull(other.shown)
        one.comesBackWith(BrowserRole.Held)
        assertEquals(Triple(true, 1, 1), Triple(one.shown, one.done, one.changes))
        one.rows.picked()
        one.rows.dismissed()
        assertEquals("the answer leads nowhere", 1 to true, one.asked to one.shown)
        one.rows.fieldClosed()
        one.rows.opened()
        assertNull(one.shown)
        assertEquals("another browser later begins anew", 0, kept.lastOrNull()?.ended)
    }

    @Test fun aNoTakesTheRowAwayWithoutAWord() {
        val window = window()
        window.rows.picked()
        window.answers(isYes = false)
        window.comesBackWith(BrowserRole.Open)
        assertEquals(Triple(null, 0, 1), Triple(window.shown, window.done, window.changes))
        assertEquals(1, kept.lastOrNull()?.ended)
    }

    @Test fun whatSettingsAskedEndsNoAsk() {
        val window = window(opens = false)
        for (isShown in listOf(true, false)) {
            window.ask()
            if (isShown) window.answers(isYes = false) else window.isSilent()
            window.comesBackWith(BrowserRole.Open)
        }
        assertEquals(emptyList<DefaultBrowserAsks>() to 1, kept to window.lists)
        window.rows.opened()
        assertEquals(false, window.shown)
        // The row's own answer ends it, and after that a second one from Settings changes nothing.
        window.rows.picked()
        window.rows.fieldClosed()
        window.answers(isYes = false)
        window.ask()
        window.answers(isYes = false)
        assertEquals(1, kept.lastOrNull()?.ended)
    }

    /** Android showed no question, and the list comes up: what is read before the person has been there is no answer. */
    @Test fun theListIsAnsweredOnTheWayBack() {
        for (isAtOnce in listOf(true, false)) {
            now += 60.days
            val window = window()
            window.cannotAsk = isAtOnce
            window.rows.picked()
            if (!isAtOnce) window.isSilent()
            assertEquals("the list is before the person", 1, kept.lastOrNull()?.ended)
            window.rows.picked()
            assertEquals("one list, and no question over it", 1, window.lists)
            window.comesBackWith(BrowserRole.Open)
            assertEquals(false, window.shown)
            window.rows.left()
            window.comesBackWith(BrowserRole.Held)
            assertEquals(true to 1, window.shown to window.done)
            role.value = BrowserRole.Open
        }
    }

    /** The question lies over the window, and Android is asked for the role whenever a window comes forward. */
    @Test fun whileTheQuestionStandsNothingIsAnAnswer() {
        val window = window()
        window.rows.picked()
        window.rows.left()
        assertFalse(window.rows.awaitsRole)
        window.rows.picked()
        assertEquals(1, window.asked)
    }

    @Test fun whereNothingOpensTheAskGoesOn() {
        val window = window()
        window.cannotAsk = true
        window.hasList = false
        window.rows.picked()
        assertEquals(0 to false, kept.size to window.shown)
        // And where Android silences its question too.
        window.cannotAsk = false
        window.rows.picked()
        window.isSilent()
        window.comesBackWith(BrowserRole.Open)
        assertEquals(0 to false, kept.size to window.shown)
        window.hasList = true
        window.rows.picked()
        assertEquals("it can be asked again", 3, window.asked)
        window.isSilent()
        assertEquals(1, kept.lastOrNull()?.ended)
    }

    /** Another window's Close came while this one's question reached nobody. */
    @Test fun whereNothingOpensTheRowGoesWithItsAsk() {
        val (one, other) = window() to window()
        one.hasList = false
        one.rows.picked()
        other.rows.dismissed()
        assertEquals("it waits for the answer", false, one.shown)
        one.isSilent()
        assertEquals(null to 1, one.shown to kept.lastOrNull()?.ended)
    }

    @Test fun anAnswerAfterTypingOrAfterTheFieldIsSilent() {
        for (ends in listOf<ReminderRow.() -> Unit>({ over() }, { fieldClosed() })) {
            now += 60.days
            val window = window()
            window.rows.picked()
            window.answers(isYes = true)
            window.rows.ends()
            window.comesBackWith(BrowserRole.Held)
            assertEquals(null to 0, window.shown to window.done)
            role.value = BrowserRole.Open
        }
    }

    /** A turn or an unfolding may make another Activity in just that moment: the window's row goes on in it. */
    @Test fun theAnswerIsSaidInTheViewThatIsThereThen() {
        for (isAnsweredFirst in listOf(false, true)) {
            now += 60.days
            val old = window()
            old.rows.picked()
            if (isAnsweredFirst) old.answers(isYes = true)
            old.rows.detach(old)
            // It is another Window with the rows of the one before.
            val next = Window()
            old.rows.attach(next)
            old.rows.detach(old)
            old.rows.opened(comesBack = true)
            assertEquals("it still asks", false, old.shown)
            if (!isAnsweredFirst) old.answers(isYes = true)
            old.comesBackWith(BrowserRole.Held)
            assertEquals(Triple(true, 1, 0), Triple(old.shown, next.done, old.done))
            old.rows.opened(comesBack = true)
            assertEquals("and through another turn", true, old.shown)
            old.rows.fieldClosed()
            role.value = BrowserRole.Open
        }
    }

    /** And a silenced question leads to the list from the Activity of now. */
    @Test fun theListOpensFromTheViewThatIsThereThen() {
        val old = window()
        old.rows.picked()
        old.rows.detach(old)
        val next = Window()
        old.rows.attach(next)
        old.rows.answered(isYes = false)
        assertEquals(0 to 1, old.lists to next.lists)
    }

    @Test fun aFieldThatComesBackIsDecidedAsItWas() {
        val window = window()
        window.rows.over()
        window.rows.opened(comesBack = true)
        assertNull("typing took it", window.shown)
        window.rows.fieldClosed()
        window.rows.opened(comesBack = true)
        assertEquals("nobody knows of one before", false, window.shown)
        window.isRegular = false
        window.rows.opened(comesBack = true)
        assertNull("another mode", window.shown)
        window.isRegular = true
        window.rows.opened()
        // Nobody tells the row of these dates.
        reminder.asks = DefaultBrowserAsks(metAt = now)
        assertEquals("until it is looked at", false, window.shown)
        window.rows.opened(comesBack = true)
        assertNull("its ask is over", window.shown)
    }

    @Test fun todayCountsAfterASecondInSight() {
        val window = window(opens = false)
        window.isInSight = false
        window.rows.opened()
        window.aSecondPasses()
        assertEquals("the keys are elsewhere", 0, kept.size)
        window.isInSight = true
        assertEquals(0, kept.size)
        window.aSecondPasses()
        assertEquals(1, kept.lastOrNull()?.daysSeen)
        window.isInSight = false
        window.isInSight = true
        window.aSecondPasses()
        assertEquals("one day is one", 1, kept.size)
    }

    /** A second in two halves is none, and being told twice that it is there begins nothing anew. */
    @Test fun theSecondHasNoBreak() {
        val window = window()
        val first = window.second
        window.isInSight = false
        window.second = CompletableDeferred()
        window.isInSight = true
        first.complete(Unit)
        assertEquals(0, kept.size)
        val second = window.second
        window.second = CompletableDeferred()
        window.rows.sightChanged()
        second.complete(Unit)
        assertEquals(1, kept.lastOrNull()?.daysSeen)
    }

    @Test fun aRowWhoseViewWentIsNotSeen() {
        val window = window()
        window.rows.detach(window)
        window.aSecondPasses()
        assertEquals(0, kept.size)
    }

    /** The third day is over, and the role is as it was. */
    @Test fun anAskThatEndsWithItsDayLeavesEveryWindow() {
        for (looks in listOf<() -> Unit>({ reminder.begin() }, { window() })) {
            now += 60.days
            val (one, other) = window() to window()
            repeat(3) {
                if (it > 0) now += 1.days
                reminder.seen()
            }
            reminder.begin()
            assertEquals("its last day is not over", listOf(false, false), listOf(one.shown, other.shown))
            now += 1.days
            looks()
            assertEquals(listOf(null, null, 1, 1), listOf(one.shown, other.shown, one.changes, other.changes))
        }
    }

    @Test fun aRowThatLeavesWithinTheSecondWasNotSeen() {
        val window = window()
        window.rows.over()
        window.aSecondPasses()
        assertEquals(0, kept.size)
    }

    @Test fun anotherWindowsYesTakesItAway() {
        val (one, other) = window() to window()
        role.value = BrowserRole.Held
        assertEquals(listOf(null, null), listOf(one.shown, other.shown))
        assertEquals(listOf(0, 0), listOf(one.done, other.done))
    }

    @Test fun aWindowThatIsGoneHearsNothing() {
        val window = window()
        window.rows.end()
        // A row that it still had would go.
        window.rows.opened()
        val changes = window.changes
        reminder.end()
        assertEquals(changes, window.changes)
    }

    /** Kept at the look: it would begin anew at each of them. */
    @Test fun afterTheClockWasSetBackTheWaitHasAnEnd() {
        window().rows.dismissed()
        // By a field that opens in a window in use, and by nothing else.
        fun look() = Window().also { it.rows.opened() }.shown
        now -= 300.days
        assertNull(look())
        now += 14.days
        assertEquals(false, look())
    }

    @Test fun withoutItsDatesItStaysAway() {
        file = CompletableDeferred<DefaultBrowserAsks>().apply { completeExceptionally(IllegalStateException("no file")) }
        assertNull(window().shown)
        assertNull(reminder.asks)
        role.value = BrowserRole.Held
        assertEquals("nothing that would end the app", emptyList<Throwable>(), lost)
    }

    @Test fun aWriteThatFailsStopsNoLaterOne() {
        val written = ArrayList<Int>()
        var fails = true
        val other = BrowserReminder(scope, role, { now }, EarlyResult(), { file.await() }) {
            if (fails) error("full")
            written += it.ended
        }
        other.begin()
        other.end()
        assertFalse(other.isWritten)
        fails = false
        now += 20.days
        other.end()
        assertEquals(listOf(2) to true, written to other.isWritten)
        assertFalse(other.mayShow())
        now += 30.days
        assertTrue(other.mayShow())
    }

    /** A window that leaves writes what is owed, without another change. */
    @Test fun whatWasNotSavedIsWrittenLater() = runBlocking {
        val written = ArrayList<DefaultBrowserAsks>()
        var fails = true
        val other = BrowserReminder(scope, role, { now }, EarlyResult(), { file.await() }) {
            if (fails) error("full")
            written += it
        }
        other.begin()
        assertTrue("nothing is owed", other.isWritten && other.write())
        other.end()
        assertFalse(other.write())
        fails = false
        assertTrue(other.write() && other.isWritten && other.write())
        assertEquals(listOf(other.asks), written)
    }

    /** One write at a time, and the newest dates are the last. */
    @Test fun whatChangesDuringAWriteIsWrittenAfterIt() {
        val written = ArrayList<DefaultBrowserAsks>()
        val disk = CompletableDeferred<Unit>()
        val other = BrowserReminder(scope, role, { now }, EarlyResult(), { file.await() }) {
            disk.await()
            written += it
        }
        other.begin()
        other.seen()
        other.end()
        disk.complete(Unit)
        assertEquals(listOf(1 to 0, 0 to 1), written.map { it.daysSeen to it.ended })
        assertTrue(other.isWritten)
    }

    /** The disk was slow, the start's own read came, and the person closed the row before the disk answered. */
    @Test fun whatIsReadLateBringsNoAskBack() {
        val dates = DefaultBrowserAsks(metAt = now - 3.days)
        val read = EarlyResult<DefaultBrowserAsks>()
        val disk = CompletableDeferred<DefaultBrowserAsks>()
        val start = BrowserReminder(scope, role, { now }, read, { disk.await() }) { kept += it }
        start.begin()
        read.give(dates)
        val window = Window(start)
        window.rows.opened()
        window.rows.dismissed()
        disk.complete(dates)
        window.rows.opened()
        assertEquals(null to 1, window.shown to start.asks?.ended)
        assertEquals(1, kept.lastOrNull()?.ended)
    }

    @Test fun theRowsOfOneFieldAreOneAnother() = assertEquals(SearchRow.DefaultBrowser(true).identity, SearchRow.DefaultBrowser(false).identity)
}

package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.WindowTable.Changes
import com.plainbrowser.core.browsercore.WindowTable.Stored
import com.plainbrowser.core.browsercore.WindowTable.Take
import com.plainbrowser.core.browsercore.WindowTable.Task
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

/** Which window has which tabs (docs/plan/03, 2.3 item 7), with tasks and a clock of the test's own. */
class WindowTableTests {
    private val table = WindowTable()
    private val a = newID()
    private val b = newID()
    private val c = newID()
    private val fresh = newID()
    private val other = newID()
    private val nothing = Changes()

    /** Two windows stand, each in its own task; everything is read and settled. */
    private fun twoWindows() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = b, isNewWindow = false, task = 2, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        expect(table.settle(both, 0.seconds) == nothing && table.withoutTask.isEmpty())
    }

    private val both = listOf(Task(1), Task(2))

    /** A look whose answer the store carries out at once. */
    private fun WindowTable.settle(tasks: List<Task>, now: Duration) = look(tasks, now).also(::commit)

    // MARK: Claim and restore

    @Test fun aWindowClaimsAtOnce() {
        expect(table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh) == a)
        expect(table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh) == fresh)
        expect(table.claim(saved = null, isNewWindow = true, task = 3, fresh = other) == other)
        expect(!table.mayWrite && table.settle(both + Task(3), 0.seconds) == nothing, "nothing happens before the read")
    }

    @Test fun aKnownIdKeepsItsOwnTabs() {
        table.claim(saved = b, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a), Stored(b)))
        expect(table.mayWrite)
        expect(table.settle(listOf(Task(1)), 0.seconds) == Changes(joins = listOf(a), into = b), "and nobody will come for the other")
    }

    @Test fun theFirstUnboundWindowTakesTheFirstStoredOne() {
        table.claim(saved = null, isNewWindow = false, task = 9, fresh = fresh)
        table.readDone(listOf(Stored(a), Stored(b)))
        expect(table.settle(listOf(Task(9)), 0.seconds) == Changes(takes = listOf(Take(fresh, a)), joins = listOf(b), into = fresh))
        expect(table.settle(listOf(Task(9)), 1.seconds) == nothing, "once")
    }

    /** One no other open task is named for: by its intent, by the record's task, by a launch under way. */
    @Test fun aWindowOfAnotherTaskIsNotTaken() {
        fun taken(tasks: List<Task>, stored: List<Stored>, launching: WindowID? = null): Changes {
            val table = WindowTable()
            table.claim(saved = null, isNewWindow = false, task = 9, fresh = fresh)
            if (launching != null) table.launching(launching, 0.seconds)
            table.readDone(stored)
            return table.settle(tasks + Task(9), 0.seconds)
        }
        val takesB = Changes(takes = listOf(Take(fresh, b)))
        expect(taken(listOf(Task(1, a)), listOf(Stored(a), Stored(b))) == takesB)
        expect(taken(listOf(Task(1)), listOf(Stored(a, 1), Stored(b, 2))) == takesB)
        expect(taken(emptyList(), listOf(Stored(a), Stored(b)), launching = a) == takesB)
        expect(taken(listOf(Task(1, a)), listOf(Stored(a), Stored(b, 1))) == nothing, "either may be its own")
        expect(taken(listOf(Task(1, a), Task(2, b)), listOf(Stored(a), Stored(b))) == nothing)
    }

    @Test fun ofTwoUnboundWindowsTheFirstTakes() {
        for ((first, second) in listOf(fresh to other, other to fresh)) {
            val table = WindowTable()
            table.claim(saved = null, isNewWindow = false, task = 8, fresh = first)
            table.claim(saved = null, isNewWindow = false, task = 9, fresh = second)
            table.readDone(listOf(Stored(a), Stored(b)))
            expect(table.settle(listOf(Task(8), Task(9)), 0.seconds) == Changes(listOf(Take(first, a)), joins = listOf(b), into = first))
        }
    }

    @Test fun aNewWindowTakesNothing() {
        table.claim(saved = null, isNewWindow = true, task = 9, fresh = fresh)
        table.readDone(listOf(Stored(a)))
        expect(table.settle(listOf(Task(9)), 0.seconds) == Changes(joins = listOf(a), into = fresh))
    }

    /** The ids are joined around tabs opened meanwhile: the window keeps the id it claimed, so what it holds stays its own. */
    @Test fun aSlowReadComesToTheWindowThatIsThere() {
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
        for (second in 0..2) expect(table.settle(listOf(Task(1)), second.seconds) == nothing && !table.mayWrite)
        table.readDone(listOf(Stored(a)))
        expect(table.settle(listOf(Task(1)), 3.seconds) == Changes(takes = listOf(Take(fresh, a))) && table.mayWrite)
    }

    /** A Plain task that nobody can name may be the one of any of them. */
    @Test fun storedWindowsAreOfferedWhileATaskHasNoName() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a), Stored(b), Stored(c)))
        expect(table.settle(listOf(Task(1), Task(7)), 0.seconds) == nothing)
        expect(table.withoutTask == setOf(b, c), "they join nobody, and each can be reached")
        table.claim(saved = c, isNewWindow = false, task = 7, fresh = fresh)
        expect(table.settle(listOf(Task(1), Task(7)), 1.seconds) == Changes(joins = listOf(b), into = a))
    }

    /** The number may be another task's by now, so it names nobody: the task without a name may be the one of C. */
    @Test fun aNumberNamesNoTask() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b, 2), Stored(c)))
        expect(table.settle(both, 0.seconds) == nothing && table.withoutTask == setOf(b, c))
        expect(table.settle(listOf(Task(1), Task(2, b)), 1.seconds) == Changes(joins = listOf(c), into = a))
    }

    @Test fun aStoredWindowWithATaskStaysItsOwn() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        expect(table.settle(both, 0.seconds) == nothing && table.withoutTask == setOf(b), "a number is a hint: it is offered all the while")
        // Its task goes without a word: it joins nobody.
        expect(table.settle(listOf(Task(1)), 1.seconds) == nothing && table.withoutTask == setOf(b))
    }

    // MARK: Who owns a window

    /** A saved id that is on screen in another task: the second task gets a window of its own, whichever goes first. */
    @Test fun twoTasksNeverHaveOneWindow() {
        for ((first, second) in listOf(a to b, b to a)) {
            val table = WindowTable()
            table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
            table.readDone(listOf(Stored(a, 1)))
            table.settle(listOf(Task(1)), 0.seconds)
            expect(table.claim(saved = a, isNewWindow = false, task = 2, fresh = b) == b)
            expect(table.settle(both, 1.seconds) == nothing)
            table.destroyed(first, isFinishing = false, byApp = false)
            expect(table.settle(listOf(Task(if (second == a) 1 else 2)), 2.seconds) == nothing && table.withoutTask == setOf(first))
            expect(table.claim(saved = second, isNewWindow = false, task = 3, fresh = other) == other, "the other one is still on screen")
        }
    }

    /** Before the read as after it. The task that got a window of its own finds it again after the process ends, whatever its first intent says. */
    @Test fun aSecondClaimBeforeTheRead() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        expect(table.claim(saved = a, isNewWindow = false, task = 2, fresh = b) == b)
        table.readDone(listOf(Stored(a, 1), Stored(c)))
        expect(table.settle(listOf(Task(1), Task(2, a)), 0.seconds) == Changes(joins = listOf(c), into = a), "its own takes nothing")
        val next = WindowTable()
        next.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        next.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        expect(next.settle(listOf(Task(1), Task(2, a)), 0.seconds) == nothing)
        expect(next.claim(saved = b, isNewWindow = false, task = 2, fresh = fresh) == b)
    }

    /** Closed before the read, a window closes itself and nothing stored: the person never saw those tabs. */
    @Test fun anUnboundWindowClosedBeforeTheReadClosesNothingStored() {
        for (isProvenBefore in listOf(false, true)) {
            val table = WindowTable()
            table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
            table.claim(saved = b, isNewWindow = false, task = 2, fresh = other)
            table.destroyed(fresh, isFinishing = true, byApp = false)
            val joins = Changes(joins = listOf(a), into = b)
            if (isProvenBefore) for (second in 0..1) expect(table.settle(listOf(Task(2)), second.seconds) == nothing)
            table.readDone(listOf(Stored(a), Stored(b)))
            if (isProvenBefore) {
                expect(table.settle(listOf(Task(2)), 2.seconds) == joins.copy(closes = listOf(fresh)))
            } else {
                expect(table.settle(listOf(Task(2)), 2.seconds) == joins)
                expect(table.settle(listOf(Task(2)), 3.seconds) == Changes(closes = listOf(fresh)))
            }
            expect(table.withoutTask.isEmpty() && table.settle(listOf(Task(2)), 9.seconds) == nothing)
        }
    }

    /** The only window, closed before the read and followed by the next: that one takes the stored tabs, and those opened in the first join it. */
    @Test fun theLastWindowGoesBeforeTheRead() {
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
        table.destroyed(fresh, isFinishing = true, byApp = false)
        table.settle(emptyList(), 0.seconds)
        table.claim(saved = null, isNewWindow = false, task = 2, fresh = other)
        table.readDone(listOf(Stored(a), Stored(b)))
        val changes = table.settle(listOf(Task(2)), 1.seconds)
        expect(changes == Changes(takes = listOf(Take(other, a)), joins = listOf(b, fresh), into = other), "$changes")
        expect(table.settle(listOf(Task(2)), 9.seconds) == nothing)
    }

    /** One that was claimed keeps its tabs, although its task is gone and the only window on screen came before it. */
    @Test fun aClaimedWindowIsNotTaken() {
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = b, isNewWindow = false, task = 2, fresh = other)
        table.destroyed(b, isFinishing = false, byApp = false)
        table.readDone(listOf(Stored(b, 2)))
        expect(table.settle(listOf(Task(1)), 0.seconds) == nothing && table.withoutTask == setOf(b))
    }

    /** While stored windows wait for a task without a name, one of them comes and goes: it has been somebody's, so it joins nobody. */
    @Test fun aWindowThatCameBackJoinsNobody() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a), Stored(b), Stored(c)))
        table.settle(listOf(Task(1), Task(7), Task(8)), 0.seconds)
        table.claim(saved = c, isNewWindow = false, task = 7, fresh = fresh)
        expect(table.settle(listOf(Task(1), Task(7), Task(8)), 1.seconds) == nothing)
        table.destroyed(c, isFinishing = false, byApp = false)
        expect(table.settle(listOf(Task(1), Task(8)), 2.seconds) == nothing)
        table.claim(saved = b, isNewWindow = false, task = 8, fresh = fresh)
        expect(table.settle(listOf(Task(1), Task(8)), 3.seconds) == nothing && table.withoutTask == setOf(c))
    }

    /** What the Activity claimed counts, also while no Activity is there: not the first intent, which names another window. */
    @Test fun aTaskKeepsTheWindowItClaimed() {
        table.claim(saved = b, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = c, isNewWindow = false, task = 2, fresh = fresh)
        val tasks = listOf(Task(1, a), Task(2))
        table.readDone(listOf(Stored(a), Stored(b), Stored(c)))
        table.settle(tasks, 0.seconds)
        table.destroyed(b, isFinishing = false, byApp = false)
        expect(table.settle(tasks, 1.seconds) == nothing && table.withoutTask.isEmpty(), "${table.withoutTask}")
        expect(table.claim(saved = b, isNewWindow = false, task = 1, fresh = fresh) == b)
    }

    /** A task whose Activity ended with all it had saved comes back to its window, in this process and in the next. */
    @Test fun aTaskComesBackWithoutItsState() {
        twoWindows()
        table.destroyed(b, isFinishing = true, byApp = true)
        table.settle(both, 1.seconds)
        expect(table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh) == b)
        expect(table.claim(saved = null, isNewWindow = true, task = 2, fresh = other) == other, "a New Window is new")
        val next = WindowTable()
        next.claim(saved = null, isNewWindow = false, task = 9, fresh = other)
        next.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh)
        next.readDone(listOf(Stored(b, 2), Stored(a, 1)))
        expect(next.settle(listOf(Task(9), Task(2)), 0.seconds) == Changes(takes = listOf(Take(other, a), Take(fresh, b))))
    }

    /** The next Activity of a task is there before the last one is destroyed: the window stays on screen. */
    @Test fun aWindowIsMadeAgain() {
        twoWindows()
        expect(table.claim(saved = b, isNewWindow = false, task = 2, fresh = fresh) == b)
        table.destroyed(b, isFinishing = true, byApp = false)
        for (second in 1..3) expect(table.settle(listOf(Task(1)), second.seconds) == nothing && table.withoutTask.isEmpty())
        expect(table.claim(saved = b, isNewWindow = false, task = 3, fresh = other) == other)
    }

    /** All of them at once: nothing closes. */
    @Test fun everyWindowClosedAtOnce() {
        twoWindows()
        for (window in listOf(a, b)) table.destroyed(window, isFinishing = true, byApp = false)
        for (second in 1..3) expect(table.settle(both.takeIf { second == 1 }.orEmpty(), second.seconds) == nothing)
        expect(table.withoutTask == setOf(a, b) && table.nextLook == null)
    }

    // MARK: A read that fails

    @Test fun aReadThatFailsIsTriedAgain() {
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
        expect(!table.retryRead(), "it still runs")
        repeat(2) {
            table.readFailed()
            expect(table.settle(listOf(Task(1)), it.seconds) == nothing && !table.mayWrite, "nothing is written")
            expect(table.retryRead() && !table.retryRead(), "one at a time")
        }
        table.readDone(listOf(Stored(a)))
        expect(table.mayWrite && !table.retryRead())
        expect(table.settle(listOf(Task(1)), 5.seconds) == Changes(takes = listOf(Take(fresh, a))))
        table.readFailed()
        table.readDone(listOf(Stored(b)))
        expect(table.mayWrite && table.settle(listOf(Task(1)), 6.seconds) == nothing, "what is read is read")
    }

    // MARK: A window that goes

    @Test fun aWindowThePersonClosesIsClosedAfterTwoLooks() {
        twoWindows()
        table.destroyed(b, isFinishing = true, byApp = false)
        expect(table.settle(listOf(Task(1)), 10.seconds) == nothing && table.nextLook == 11.seconds)
        expect(table.settle(listOf(Task(1)), 10_999.milliseconds) == nothing && table.withoutTask == setOf(b), "it can be reached until it closes")
        expect(table.settle(listOf(Task(1)), 11.seconds) == Changes(closes = listOf(b)))
        expect(table.nextLook == null && table.withoutTask.isEmpty() && table.settle(listOf(Task(1)), 12.seconds) == nothing)
    }

    @Test fun aTaskSeenInBetweenStartsTheProofAgain() {
        twoWindows()
        table.destroyed(b, isFinishing = true, byApp = false)
        table.settle(listOf(Task(1)), 10.seconds)
        expect(table.settle(both, 10.5.seconds) == nothing && table.nextLook == 11.5.seconds)
        expect(table.settle(listOf(Task(1)), 11.seconds) == nothing && table.nextLook == 12.seconds)
        expect(table.settle(listOf(Task(1)), 12.seconds) == Changes(closes = listOf(b)))
    }

    /** Nobody says when the task goes. While Android still names it the looks go on, each after as long as it has taken by then, a second at least. */
    @Test fun aClosedWindowIsLookedForUntilItsTaskGoes() {
        twoWindows()
        table.destroyed(b, isFinishing = true, byApp = false)
        expect(table.settle(both, 10.seconds) == nothing && table.nextLook == 11.seconds)
        expect(table.settle(both, 11.seconds) == nothing && table.nextLook == 12.seconds)
        expect(table.settle(both, 12.seconds) == nothing && table.nextLook == 14.seconds)
        expect(table.settle(both, 14.seconds) == nothing && table.nextLook == 18.seconds)
        expect(table.settle(listOf(Task(1)), 18.seconds) == nothing && table.nextLook == 19.seconds, "the first look without it")
        expect(table.settle(listOf(Task(1)), 19.seconds) == Changes(closes = listOf(b)) && table.nextLook == null)
    }

    /** Every other reason keeps every tab, and the window is offered. */
    @Test fun withoutTheWholeProofNothingCloses() {
        for ((isFinishing, byApp) in listOf(false to false, false to true, true to true)) {
            val table = WindowTable()
            table.claim(a, false, 1, fresh)
            table.claim(b, false, 2, fresh)
            table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
            table.settle(both, 0.seconds)
            table.destroyed(b, isFinishing, byApp)
            for (second in 1..5) expect(table.settle(listOf(Task(1)), second.seconds) == nothing, "$isFinishing $byApp")
            expect(table.withoutTask == setOf(b) && table.nextLook == null)
        }
    }

    @Test fun theTaskComesBackAndClaims() {
        twoWindows()
        table.destroyed(b, isFinishing = false, byApp = false)
        table.settle(listOf(Task(1)), 1.seconds)
        expect(table.withoutTask == setOf(b))
        table.claim(saved = b, isNewWindow = false, task = 5, fresh = fresh)
        expect(table.withoutTask.isEmpty())
        expect(table.settle(listOf(Task(1), Task(5)), 2.seconds) == nothing && table.withoutTask.isEmpty())
    }

    /** One picked in the list: its tab goes before its launch shows, or 10 s later it is offered again. */
    @Test fun aLaunchCountsAsOpenForTenSeconds() {
        twoWindows()
        table.destroyed(b, isFinishing = false, byApp = false)
        table.settle(listOf(Task(1)), 1.seconds)
        table.launching(b, 2.seconds)
        table.settle(listOf(Task(1)), 11_999.milliseconds)
        expect(table.withoutTask.isEmpty() && table.nextLook == 12.seconds)
        table.settle(listOf(Task(1)), 12.seconds)
        expect(table.withoutTask == setOf(b) && table.nextLook == null)
    }

    /** The last window closed: nothing closes, and the next one goes on with its tabs. */
    @Test fun theLastWindowsTabsGoToTheNext() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a, 1)))
        table.settle(listOf(Task(1)), 0.seconds)
        table.destroyed(a, isFinishing = true, byApp = false)
        expect(table.settle(emptyList(), 1.seconds) == nothing && table.settle(emptyList(), 2.seconds) == nothing)
        expect(table.withoutTask == setOf(a))
        table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh)
        expect(table.settle(listOf(Task(2)), 3.seconds) == Changes(takes = listOf(Take(fresh, a))))
        expect(table.withoutTask.isEmpty())
    }

    /** Closed, and Plain opened again within the second of the proof. */
    @Test fun theNextWindowComesBeforeTheProof() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a, 1)))
        table.settle(listOf(Task(1)), 0.seconds)
        table.destroyed(a, isFinishing = true, byApp = false)
        table.settle(emptyList(), 1.seconds)
        table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh)
        expect(table.settle(listOf(Task(2)), 1.2.seconds) == Changes(takes = listOf(Take(fresh, a))))
        expect(table.settle(listOf(Task(2)), 5.seconds) == nothing)
    }

    /** With another window open, a new one from the launcher does not take a closed one's tabs. */
    @Test fun aNewWindowBesideAnotherStartsEmpty() {
        twoWindows()
        table.destroyed(b, isFinishing = false, byApp = false)
        table.settle(listOf(Task(1)), 1.seconds)
        table.claim(saved = null, isNewWindow = false, task = 3, fresh = fresh)
        expect(table.settle(listOf(Task(1), Task(3)), 2.seconds) == nothing && table.withoutTask == setOf(b))
    }

    // MARK: A task's number is a hint

    /** The number is another task's by now: one that claimed for itself and was closed. The stored window it once meant is not touched. */
    @Test fun aNumberUsedAgainClosesNothing() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh)
        table.destroyed(fresh, isFinishing = true, byApp = false)
        table.settle(listOf(Task(1)), 0.seconds)
        table.settle(listOf(Task(1)), 1.seconds)
        table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        expect(table.settle(listOf(Task(1)), 2.seconds) == Changes(closes = listOf(fresh), joins = listOf(b), into = a))
    }

    /** The task is there no more when the session comes in, so its number means nothing: the window on screen takes the first free one. */
    @Test fun aNumberCountsOnlyWhileAndroidNamesTheTask() {
        for (tasks in listOf(listOf(Task(1), Task(2)), listOf(Task(1)))) {
            val table = WindowTable()
            table.claim(saved = c, isNewWindow = false, task = 1, fresh = fresh)
            table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh)
            table.readDone(listOf(Stored(a), Stored(b, 2), Stored(c, 1)))
            val (own, rest) = if (tasks.size == 2) b to a else a to b
            expect(table.settle(tasks, 0.seconds) == Changes(listOf(Take(fresh, own)), joins = listOf(rest), into = c), "$tasks")
        }
    }

    /** The first intent names one window and the record another: neither is the task's. Both are offered, and nobody gets or loses a tab. */
    @Test fun whereTheHintsDifferNobodyOwnsTheWindow() {
        for (isUnnamedThere in listOf(false, true)) {
            val table = WindowTable()
            val tasks = listOf(Task(2, a), Task(3)) + if (isUnnamedThere) listOf(Task(4)) else emptyList()
            table.claim(saved = c, isNewWindow = false, task = 3, fresh = fresh)
            table.readDone(listOf(Stored(a), Stored(b, 2), Stored(c, 3)))
            for (second in 0..2) expect(table.settle(tasks, second.seconds) == nothing && table.withoutTask == setOf(a, b), "${table.withoutTask}")
            // It comes, and what its Activity says counts.
            expect(table.claim(saved = b, isNewWindow = false, task = 2, fresh = fresh) == b)
            expect(table.settle(tasks, 3.seconds).closes.isEmpty() && b !in table.withoutTask)
        }
    }

    /** The number says B is the launcher's; another task's first intent names it too, and that task's number says C. So B is nobody's. */
    @Test fun aWindowThatAnotherTasksIntentNamesIsNotTaken() {
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a), Stored(b, 1), Stored(c, 2)))
        expect(table.settle(listOf(Task(1), Task(2, b)), 0.seconds) == Changes(takes = listOf(Take(fresh, a))))
        expect(table.withoutTask == setOf(b, c))
    }

    /** As long as the first intent of an open task names it, its task is not missing: it does not close, and it is offered. */
    @Test fun aWindowThatAnIntentNamesDoesNotClose() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = b, isNewWindow = false, task = 3, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b, 3), Stored(c, 2)))
        val tasks = listOf(Task(1), Task(2, b))
        expect(table.settle(tasks + Task(3), 0.seconds) == nothing && table.withoutTask == setOf(c))
        table.destroyed(b, isFinishing = true, byApp = false)
        for (second in 1..3) expect(table.settle(tasks, second.seconds) == nothing && table.withoutTask == setOf(b, c), "${table.withoutTask}")
        table.settle(listOf(Task(1)), 4.seconds)
        expect(table.settle(listOf(Task(1)), 5.seconds).closes == listOf(b))
    }

    /** Another task has the window that this one claimed first, so the number offers its window to the one that it claimed since. */
    @Test fun aNumberCountsForTheWindowItsTaskHasNow() {
        table.claim(saved = null, isNewWindow = false, task = 1, fresh = fresh)
        table.destroyed(fresh, isFinishing = false, byApp = false)
        table.claim(saved = fresh, isNewWindow = false, task = 2, fresh = other)
        expect(table.claim(saved = null, isNewWindow = false, task = 1, fresh = other) == other)
        table.readDone(listOf(Stored(a), Stored(b, 1)))
        expect(table.settle(listOf(Task(1), Task(2)), 0.seconds) == Changes(takes = listOf(Take(fresh, a), Take(other, b))))
    }

    /**
     * Before the read a task's window gets a new id, and Android stops naming the task for a moment. The number then stands for two windows, the stored one and
     * the new one, and speaks for both: neither closes, neither joins.
     */
    @Test fun aNumberSpeaksForEachWindowOfItsTask() {
        for (closes in listOf(false, true)) repeat(20) {
            val table = WindowTable()
            val (stored, new, beside) = List(3) { newID() }
            table.claim(saved = beside, isNewWindow = false, task = 1, fresh = fresh)
            table.claim(saved = null, isNewWindow = false, task = 2, fresh = new)
            table.destroyed(new, isFinishing = closes, byApp = false)
            expect(table.settle(listOf(Task(1)), 0.seconds) == nothing)
            table.readDone(listOf(Stored(stored, 2), Stored(beside, 1)))
            // Where the first intent names a window the task has a name, and others may join.
            val named = listOf(Task(1), Task(2, stored.takeIf { !closes }))
            for (time in 1..5) expect(table.settle(named, time.seconds) == nothing, "closes: $closes")
            expect(new in table.withoutTask, "it is offered")
            // Named no more, it speaks for none. What it spoke for joins nobody.
            val _ = table.settle(listOf(Task(1)), 6.seconds)
            val last = table.settle(listOf(Task(1)), 7.seconds)
            expect(if (closes) last.closes == listOf(new) else last == nothing && table.withoutTask == setOf(stored, new))
        }
    }

    /** In the same process too: once Android does not name a task, its number may come back for another one, which has no window. */
    @Test fun aNumberUsedAgainHidesNothing() {
        twoWindows()
        table.destroyed(b, isFinishing = false, byApp = false)
        table.settle(listOf(Task(1)), 1.seconds)
        expect(table.settle(both, 2.seconds) == nothing && table.withoutTask == setOf(b))
    }

    /** A new window does not take what may be a task's that is still in Recents. */
    @Test fun anotherWindowDoesNotTakeAnOfferedOne() {
        table.claim(saved = null, isNewWindow = false, task = 9, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b)))
        expect(table.settle(listOf(Task(9), Task(1)), 0.seconds) == Changes(takes = listOf(Take(fresh, b))))
        expect(table.withoutTask == setOf(a))
    }

    /** The first window is back and everything is read before the second task comes, without its state: it still gets what it had. */
    @Test fun aTaskThatComesAfterTheReadGetsItsWindow() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        expect(table.settle(both, 0.seconds) == nothing && table.withoutTask == setOf(b))
        expect(table.claim(saved = null, isNewWindow = false, task = 2, fresh = fresh) == fresh)
        expect(table.settle(both, 1.seconds) == Changes(takes = listOf(Take(fresh, b))))
        expect(table.tasks == mapOf(a to 1, fresh to 2) && table.withoutTask.isEmpty())
    }

    /** Only one that asks for nothing is offered it. */
    @Test fun aNewWindowInThatTaskGetsNothing() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        table.settle(both, 0.seconds)
        table.claim(saved = null, isNewWindow = true, task = 2, fresh = fresh)
        expect(table.tasks == mapOf(a to 1, fresh to 2))
        expect(table.settle(both, 1.seconds).takes.isEmpty())
    }

    // MARK: Nothing on old grounds

    /** Until the session is read a proof is only noted. */
    @Test fun nothingClosesOrJoinsBeforeTheRead() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = null, isNewWindow = true, task = 2, fresh = other)
        table.destroyed(other, isFinishing = true, byApp = false)
        for (second in 0..2) expect(table.look(listOf(Task(1)), second.seconds) == nothing && !table.mayWrite)
        table.readDone(listOf(Stored(a, 1), Stored(b)))
        expect(table.look(listOf(Task(1)), 3.seconds) == Changes(closes = listOf(other), joins = listOf(b), into = a) && table.mayWrite)
    }

    /** Whoever still names a closed window means one that is gone. */
    @Test fun aClosedWindowsIdIsNotGivenAgain() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = null, isNewWindow = true, task = 2, fresh = b)
        table.readDone(listOf(Stored(a, 1)))
        table.destroyed(b, isFinishing = true, byApp = false)
        val _ = table.settle(listOf(Task(1)), 0.seconds)
        expect(table.settle(listOf(Task(1)), 1.seconds).closes == listOf(b))
        expect(table.claim(saved = b, isNewWindow = false, task = 3, fresh = fresh) == fresh)
        expect(table.settle(listOf(Task(1), Task(3, b)), 2.seconds) == nothing && table.withoutTask.isEmpty())
    }

    /** What a look says is done only with [WindowTable.commit]. Until then the next look says it again, or no more. */
    @Test fun aCloseHoldsAsLongAsItsReasons() {
        val closes = Changes(closes = listOf(b))
        fun due() = WindowTable().apply {
            claim(a, false, 1, fresh)
            claim(b, false, 2, fresh)
            readDone(listOf(Stored(a, 1), Stored(b, 2)))
            settle(both, 0.seconds)
            destroyed(b, isFinishing = true, byApp = false)
            look(listOf(Task(1)), 1.seconds)
            for (second in 2..3) expect(look(listOf(Task(1)), second.seconds) == closes && withoutTask == setOf(b) && nextLook == null)
        }
        due().run {
            expect(look(listOf(Task(1), Task(5, b)), 4.seconds) == nothing, "a task is named for it")
            expect(look(listOf(Task(1)), 5.seconds) == nothing && look(listOf(Task(1)), 6.seconds) == closes, "and the proof begins again")
        }
        due().run {
            destroyed(a, isFinishing = false, byApp = false)
            expect(look(emptyList(), 4.seconds) == nothing, "the last one went, so nobody closed anything")
            claim(a, false, 1, fresh)
            expect(look(listOf(Task(1)), 9.seconds) == nothing && withoutTask == setOf(b))
        }
        due().run {
            launching(b, 3.seconds)
            for (second in 4..15) expect(look(listOf(Task(1)), second.seconds) == nothing, "picked in the list, and its launch fails")
            expect(withoutTask == setOf(b))
        }
        due().run {
            expect(claim(b, false, 2, fresh) == b)
            destroyed(b, isFinishing = false, byApp = false)
            for (second in 4..6) expect(look(listOf(Task(1)), second.seconds) == nothing, "nobody closed its next Activity")
        }
    }

    @Test fun aJoinHoldsAsLongAsItsReasons() {
        fun due() = WindowTable().apply {
            claim(a, false, 1, fresh)
            readDone(listOf(Stored(a, 1), Stored(b)))
            repeat(2) { expect(look(listOf(Task(1)), it.seconds) == Changes(joins = listOf(b), into = a) && withoutTask == setOf(b)) }
        }
        due().run {
            expect(look(both, 2.seconds) == nothing, "a task without a name")
            expect(look(listOf(Task(1)), 3.seconds).joins == listOf(b))
        }
        due().run {
            claim(b, false, 2, fresh)
            expect(look(both, 2.seconds) == nothing)
        }
        due().run {
            claim(c, true, 3, c)
            destroyed(a, isFinishing = false, byApp = false)
            expect(look(listOf(Task(3)), 2.seconds) == Changes(joins = listOf(b), into = c), "the window it would have joined is gone")
        }
    }

    // MARK: Closed before the read

    /** Its tabs of this process go. The stored ones nobody has seen: they stay in the window, and it is offered. */
    @Test fun aWindowClosedBeforeTheReadLeavesTheStoredOneOfItsName() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = b, isNewWindow = false, task = 2, fresh = fresh)
        table.destroyed(b, isFinishing = true, byApp = false)
        table.settle(listOf(Task(1)), 1.seconds)
        expect(table.settle(listOf(Task(1)), 2.seconds) == nothing, "seen, and carried out later")
        table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
        expect(table.settle(listOf(Task(1)), 3.seconds) == Changes(closes = listOf(b)))
        for (second in 4..6) expect(table.settle(listOf(Task(1)), second.seconds) == nothing && table.withoutTask == setOf(b))
    }

    /** One opened and closed before the read had tabs of its own: they close like any other's. */
    @Test fun aWindowOnlyMemoryKnowsClosesToo() {
        table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = null, isNewWindow = true, task = 2, fresh = other)
        table.destroyed(other, isFinishing = true, byApp = false)
        table.settle(listOf(Task(1)), 1.seconds)
        table.readDone(listOf(Stored(a, 1)))
        expect(table.settle(listOf(Task(1)), 2.seconds) == Changes(closes = listOf(other)))
    }

    // MARK: After the process ends

    /** A window without a task, the process ends: a task that comes back claims it, else its tabs join the first window. */
    @Test fun aWindowWithoutATaskAfterAStart() {
        fun start(tasks: List<Task>, claim: (WindowTable) -> Unit = {}): Pair<Changes, Set<WindowID>> {
            val table = WindowTable()
            table.claim(saved = a, isNewWindow = false, task = 1, fresh = fresh)
            claim(table)
            table.readDone(listOf(Stored(a, 1), Stored(b, 2)))
            return table.settle(tasks, 0.seconds) to table.withoutTask
        }
        expect(start(both) == nothing to setOf(b))
        expect(start(listOf(Task(1), Task(2, b))) == nothing to emptySet<WindowID>(), "its task names it")
        expect(start(listOf(Task(1), Task(4))) { it.claim(b, false, 4, fresh) } == nothing to emptySet<WindowID>())
        expect(start(listOf(Task(1))) == Changes(joins = listOf(b), into = a) to emptySet<WindowID>())
    }

    /** The table's answers carried out on the tabs: 26 closes later the window's tabs are still there, private ones too. */
    @Test fun theTabsOfAWindowWithoutATaskOutliveAnyNumberOfCloses() {
        val store = TabStore()
        val first = store.windows[0].id
        val second = store.addWindow(b)
        val kept = store.open("https://example.com/", window = second)
        val hidden = store.open("https://example.org/", isPrivate = true, window = second)
        table.claim(saved = first, isNewWindow = false, task = 1, fresh = fresh)
        table.claim(saved = second, isNewWindow = false, task = 2, fresh = fresh)
        table.readDone(listOf(Stored(first, 1), Stored(second, 2)))
        table.settle(both, 0.seconds)
        table.destroyed(second, isFinishing = false, byApp = false)
        repeat(26) { store.close(store.open("https://example.net/$it", window = first)) }
        val changes = table.settle(listOf(Task(1)), 5.seconds)
        changes.closes.forEach(store::closeWindow)
        expect(store.window(second)?.tabIDs == listOf(kept) && store.window(second)?.privateTabIDs == listOf(hidden))
        expect(table.withoutTask == setOf(second))
    }
}

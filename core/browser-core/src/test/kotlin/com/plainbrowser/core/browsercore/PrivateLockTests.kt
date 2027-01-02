package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.PrivateLock.Outcome
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The lock of the private tabs (docs/plan/04, D8; iOS: ShellUI/PrivateLock.swift). */
class PrivateLockTests {
    private class Phone(scope: CoroutineScope) : OwnerCheck {
        override var canAsk = true
        var hasPages = true
        var plays = false

        /** What the engine says when it is asked. */
        var playsReally = false
        var asked = 0
        var changes = 0
        val answer = CompletableDeferred<OwnerCheck.Answer>()
        val turns = ArrayDeque<() -> Unit>()
        override suspend fun ask(): OwnerCheck.Answer { asked += 1; return answer.await() }
        val a: WindowID = UUID.randomUUID()
        val b: WindowID = UUID.randomUUID()
        val lock = PrivateLock(scope, this, { turns.addLast(it) }, { hasPages }, { plays }, { plays = playsReally }).also { it.onChange = { changes += 1 } }
        fun endTurn() { while (turns.isNotEmpty()) turns.removeFirst()() }
    }

    private fun test(body: suspend Phone.(CoroutineScope) -> Unit) = runBlocking { Phone(this).body(this) }

    @Test fun leavingTheAppLocks() = test {
        assertFalse(lock.isLocked)
        lock.appLeft()
        assertTrue(lock.isLocked)
        lock.appLeft()
        assertEquals(1, changes)
    }

    @Test fun withNothingToHideOrNobodyToAskThereIsNoLock() = test {
        hasPages = false
        lock.appLeft()
        assertFalse(lock.isLocked)
        hasPages = true
        canAsk = false
        lock.appLeft()
        assertFalse(lock.isLocked)
    }

    /** The last private page closes: there is nothing to unlock any more, and a new one is open. */
    @Test fun theLockEndsWithTheLastPrivatePage() = test {
        lock.appLeft()
        hasPages = false
        assertFalse(lock.isLocked)
        hasPages = true
        assertFalse(lock.isLocked)
    }

    @Test fun leavingPrivateTabsLocksOnceTheTurnIsOver() = test {
        lock.window(a, true)
        lock.window(b, true)
        lock.window(a, false)
        endTurn()
        assertFalse(lock.isLocked, "another window shows them")
        // Closing one tab and showing the next.
        lock.window(b, false)
        lock.window(b, true)
        endTurn()
        assertFalse(lock.isLocked)
        assertFalse(lock.closesOnLeaving)
        lock.window(b, false)
        assertFalse(lock.isLocked)
        assertTrue(lock.closesOnLeaving)
        endTurn()
        assertTrue(lock.isLocked)
    }

    /** Sound holds the lock off. It closes as soon as Plain or a private tab comes back after the sound ended. */
    @Test fun soundHoldsTheLockOff() = test {
        plays = true
        playsReally = true
        lock.appLeft()
        lock.appReturns()
        yield()
        assertFalse(lock.isLocked)
        // The engine's last word was that it plays, and it does not any more.
        playsReally = false
        lock.appReturns()
        assertFalse(lock.isLocked)
        yield()
        assertTrue(lock.isLocked)
    }

    /** The lock that sound held off closed for another reason. It is not owed any more: a yes counts, and nothing locks again by itself. */
    @Test fun aLockThatClosedAfterAllIsNotOwed() = test {
        plays = true
        playsReally = true
        lock.appLeft()
        lock.restoring { }
        assertTrue(lock.isLocked)
        answer.complete(OwnerCheck.Answer.Confirmed)
        assertEquals(Outcome.Unlocked, lock.unlock())
        plays = false
        lock.appReturns()
        lock.window(a, true)
        yield()
        assertFalse(lock.isLocked)
    }

    /** The same while the owner is being asked. */
    @Test fun aReturnWhileTheOwnerIsAskedCostsNoYes() = test { scope ->
        plays = true
        playsReally = true
        lock.appLeft()
        lock.restoring { }
        val outcome = scope.async { lock.unlock() }
        yield()
        lock.appReturns()
        yield()
        answer.complete(OwnerCheck.Answer.Confirmed)
        assertEquals(Outcome.Unlocked, outcome.await())
        assertFalse(lock.isLocked)
    }

    /** The screen lock was taken off in Settings meanwhile. */
    @Test fun aPhoneWithoutAScreenLockLocksNobodyOut() = test {
        lock.appLeft()
        canAsk = false
        // Asked all the same, it ends here and does not wait for ever.
        answer.complete(OwnerCheck.Answer.Failed)
        assertEquals(Outcome.Unlocked, lock.unlock())
        assertEquals(0, asked, "there is nobody to ask")
        assertFalse(lock.isLocked)
    }

    /** The window went on to something else while the owner was asked. */
    @Test fun aYesThatNobodyWantsAnyMoreOpensNothing() = test {
        lock.appLeft()
        answer.complete(OwnerCheck.Answer.Confirmed)
        assertEquals(Outcome.Cancelled, lock.unlock { assertTrue(lock.isLocked, "closed until it is wanted"); false })
        assertTrue(lock.isLocked)
        assertEquals(Outcome.Cancelled, lock.unlock { lock.appLeft(); true }, "left once more meanwhile")
        assertTrue(lock.isLocked)
        assertEquals(Outcome.Unlocked, lock.unlock())
    }

    /** A tap that stood in line before the check that the last window left. Its own question is not lost to that check. */
    @Test fun whoComesBackBeforeTheTurnIsOverIsAskedToo() = test {
        lock.window(a, true)
        lock.window(a, false)
        assertTrue(lock.isLockedOnEntering())
        answer.complete(OwnerCheck.Answer.Confirmed)
        val outcome = lock.unlock { endTurn(); true }
        assertEquals(PrivateLock.Outcome.Unlocked, outcome)
        assertFalse(lock.isLocked)
    }

    /** One private tab closed and the next shown, and a wish in the same turn. A real leaving after that still counts. */
    @Test fun whoOnlyWentToTheNextTabIsNotAsked() = test {
        lock.window(a, true)
        lock.window(a, false)
        lock.window(a, true)
        assertFalse(lock.isLockedOnEntering())
        lock.window(a, false)
        endTurn()
        assertTrue(lock.isLocked)
        assertEquals(0, asked)
    }

    /** Another window's button waits for the question. */
    @Test fun aQuestionThatEndsWithoutAYesIsTold() = test {
        lock.appLeft()
        answer.complete(OwnerCheck.Answer.Cancelled)
        lock.onChange = { changes += 1; assertFalse(lock.isUnlocking) }
        val _ = lock.unlock()
        assertEquals(2, changes)
    }

    /** The sound ended while nothing private was on the screen. */
    @Test fun enteringClosesALockThatSoundHeldOff() = test {
        plays = true
        lock.appLeft()
        plays = false
        assertTrue(lock.isLockedOnEntering())
    }

    @Test fun aWindowAboutToLeaveKnowsWhetherItLocks() = test {
        lock.window(a, true)
        assertTrue(lock.closes(leaving = a))
        lock.window(b, true)
        assertFalse(lock.closes(leaving = a), "another window shows them")
    }

    @Test fun aReturnWithoutAnOwedLockLocksNothing() = test {
        lock.appReturns()
        lock.window(a, true)
        yield()
        assertFalse(lock.isLocked)
    }

    /** Nobody who hears of the tabs finds the lock open, sound or not. */
    @Test fun tabsOfAnEarlierStartComeBehindTheLock() = test {
        hasPages = false
        plays = true
        lock.restoring { assertTrue(lock.isLocked); hasPages = true }
        assertTrue(lock.isLocked)
        lock.restoring { }
        assertEquals(1, changes)
    }

    @Test fun aStartWithoutTabsLeavesNoLock() = test {
        hasPages = false
        lock.restoring { }
        assertFalse(lock.isLocked)
    }

    @Test fun lateTabsWaitForWhoeverIsInPrivateTabs() = test {
        assertFalse(lock.mayRestoreLate)
        lock.appLeft()
        assertTrue(lock.mayRestoreLate)
        hasPages = false
        assertTrue(lock.mayRestoreLate)
        hasPages = true
        canAsk = false
        assertTrue(lock.mayRestoreLate)
    }

    @Test fun theOwnerOpensIt() = test { scope ->
        lock.appLeft()
        val first = scope.async { lock.unlock() }
        yield()
        assertTrue(lock.isUnlocking)
        val second = scope.async { lock.unlock() }
        yield()
        assertEquals(1, asked, "a second tap asks nothing")
        assertTrue(lock.isLocked)
        answer.complete(OwnerCheck.Answer.Confirmed)
        assertEquals(Outcome.Unlocked, first.await())
        assertEquals(Outcome.Cancelled, second.await())
        assertFalse(lock.isLocked || lock.isUnlocking)
        assertEquals(1, asked)
        assertEquals(Outcome.Unlocked, lock.unlock())
        assertEquals(1, asked)
    }

    @Test fun aNoLeavesItLocked() = runBlocking {
        for ((answer, outcome) in listOf(OwnerCheck.Answer.Cancelled to Outcome.Cancelled, OwnerCheck.Answer.Failed to Outcome.Failed)) Phone(this).run {
            lock.appLeft()
            this.answer.complete(answer)
            assertEquals(outcome, lock.unlock())
            assertTrue(lock.isLocked && !lock.isUnlocking)
        }
    }

    /** Plain left while the sheet was up: the yes belongs to a lock from before, and no window is asked about it. */
    @Test fun aYesFromBeforeAnotherLockOpensNothing() = test { scope ->
        lock.appLeft()
        var windowsAsked = 0
        val first = scope.async { lock.unlock { windowsAsked += 1; true } }
        yield()
        lock.appLeft()
        answer.complete(OwnerCheck.Answer.Confirmed)
        assertEquals(Outcome.Cancelled, first.await())
        assertEquals(0, windowsAsked)
        assertTrue(lock.isLocked)
    }

    @Test fun aCheckThatFailsLeavesTheLockUsable() = runBlocking {
        Phone(this).run {
            lock.appLeft()
            answer.completeExceptionally(IllegalStateException())
            assertTrue(runCatching { lock.unlock() }.isFailure)
            assertTrue(lock.isLocked && !lock.isUnlocking)
        }
    }
}

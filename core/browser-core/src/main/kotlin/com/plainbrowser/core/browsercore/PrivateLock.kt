package com.plainbrowser.core.browsercore

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Asks the phone's owner, for the private tabs and for hidden messages (docs/plan/03, FE-310). */
interface OwnerCheck {
    enum class Answer { Confirmed, Cancelled, Failed }

    /** The phone has a screen lock (`KeyguardManager.isDeviceSecure`). */
    val canAsk: Boolean

    /** Returns when the system's sheet is gone. */
    suspend fun ask(): Answer
}

/**
 * The lock of the private tabs, one for the app, as the private tabs are the app's (docs/plan/04, D8; iOS: ShellUI/PrivateLock.swift). It closes when Plain
 * leaves the front, when no window shows private tabs any more, and after a start that brings some back; only while a private tab has an address, and the
 * phone has a screen lock. Each window draws its own cover from [isLocked].
 *
 * It belongs to the main thread.
 *
 * @param scope the main thread's
 * @param afterThisTurn runs its block once what runs now on the main thread has ended (`Handler.post`)
 * @param hasPrivatePages a private tab has an address, or shows one whose page is not there yet or never came
 * @param mediaPlays a private tab can be heard, or plays in a small window. It may be out of date
 * @param refreshMedia asks the engine what plays now, for [mediaPlays]
 */
class PrivateLock(
    private val scope: CoroutineScope,
    private val owner: OwnerCheck,
    private val afterThisTurn: (() -> Unit) -> Unit,
    private val hasPrivatePages: () -> Boolean,
    private val mediaPlays: () -> Boolean,
    private val refreshMedia: suspend () -> Unit,
    /** What happened, in a few fixed words, for the trace. */
    private val note: (String) -> Unit = {},
) {
    enum class Outcome { Unlocked, Cancelled, Failed }

    /** [isLocked] is another now, or a question ended and it is still closed. */
    var onChange: () -> Unit = {}

    /** The owner is being asked. A second tap waits for that. */
    var isUnlocking = false
        private set

    private var locked = false

    /** A lock that sound held off: tried again when Plain or a private tab comes back. */
    private var isOwed = false

    /** The windows whose screen shows private tabs. */
    private val showing = HashSet<WindowID>()
    private var isLeaveCheckDue = false

    /** Private tabs are about to be in the store. */
    private var isRestoring = false

    /** Raised by everything that locks. An answer to a question from before that is worth nothing. */
    private var number = 0

    /**
     * Locked, and still with something to hide: when the last private page closes, the lock ends. It ends too when the phone has no screen lock any more: nobody
     * could open it, and whoever took that off has proved who they are.
     */
    val isLocked: Boolean
        get() {
            if (locked && (!hasPages() || !owner.canAsk)) set(false)
            return locked
        }

    private fun hasPages() = isRestoring || hasPrivatePages()

    /**
     * [window] shows private tabs now, or no more. The last one to stop closes the lock, once the main thread has done what it does now: closing one private
     * tab and showing the next passes through a moment with none, and is not leaving.
     */
    fun window(window: WindowID, showsPrivate: Boolean) {
        if (showsPrivate) {
            if (showing.add(window) && !isLeaveCheckDue) retry()
        } else if (showing.remove(window) && showing.isEmpty() && !isLeaveCheckDue) {
            isLeaveCheckDue = true
            afterThisTurn(::checkLeaving)
        }
    }

    private fun checkLeaving() {
        if (!isLeaveCheckDue) return
        isLeaveCheckDue = false
        if (showing.isEmpty()) lock("left private")
    }

    /**
     * Asked before anything private shows: a leaving that is not looked at yet counts now, and a lock that sound held off closes, if nothing plays any more.
     * Only for a person's wish, which is a turn of its own: between two tabs of one change it would take the moment with none for a leaving.
     */
    fun isLockedOnEntering(): Boolean {
        checkLeaving()
        if (showing.isEmpty()) retry()
        return isLocked
    }

    /** Whether the lock is on for this person, now that the last window left private. Also when no private page is left. */
    val closesOnLeaving: Boolean get() = closes(leaving = null)

    /** The same while [leaving] still shows private tabs and is about to go. */
    fun closes(leaving: WindowID?): Boolean = (showing - setOfNotNull(leaving)).isEmpty() && !(FixedChoices.privateLockWaitsForMedia && mediaPlays()) && owner.canAsk

    /** No window of Plain is on the screen any more. */
    fun appLeft() = lock("left app")

    /** Before the first frame back. */
    fun appReturns() = retry()

    /** [restore] puts private tabs of an earlier start into the store. The lock is closed before, so nothing that hears of them shows them. */
    fun restoring(restore: () -> Unit) {
        isRestoring = true
        try {
            lock("relaunch", waitsForMedia = false)
            restore()
        } finally {
            isRestoring = false
        }
    }

    /** Whether tabs that come late may join now: not in front of somebody who has private tabs open and in use. */
    val mayRestoreLate: Boolean get() = isLocked || !hasPages() || !owner.canAsk

    /**
     * Asks the owner. The lock opens for all windows.
     *
     * @param isWanted asked after a yes, and may wait. Until it says so the lock stays closed, and on a no it is as if nobody had answered
     */
    suspend fun unlock(isWanted: suspend () -> Boolean = { true }): Outcome {
        if (!isLocked) return Outcome.Unlocked
        if (isUnlocking) return Outcome.Cancelled
        isUnlocking = true
        try { return ask(isWanted) } finally {
            isUnlocking = false
            // The locked screen of another window may have put its button to sleep for this question.
            if (locked) onChange()
        }
    }

    private suspend fun ask(isWanted: suspend () -> Boolean): Outcome {
        val asked = number
        val answer = owner.ask()
        val outcome = when (answer) {
            OwnerCheck.Answer.Confirmed -> Outcome.Unlocked
            OwnerCheck.Answer.Cancelled -> Outcome.Cancelled
            OwnerCheck.Answer.Failed -> Outcome.Failed
        }
        note(outcome.name.lowercase())
        // Plain left, or the last window left private, while the sheet was up: that lock stands.
        if (asked != number) return Outcome.Cancelled
        if (outcome != Outcome.Unlocked) return outcome
        if (!isWanted() || asked != number || !locked) return Outcome.Cancelled
        set(false)
        return outcome
    }

    /** If something still seems to play, the engine is asked, and then it is tried once more. */
    private fun retry() {
        if (!isOwed) return
        isOwed = false
        lock("after media")
        if (!isOwed) return
        val _ = scope.launch {
            refreshMedia()
            if (!isOwed) return@launch
            isOwed = false
            lock("after media")
        }
    }

    private fun lock(reason: String, waitsForMedia: Boolean = FixedChoices.privateLockWaitsForMedia) {
        number += 1
        if (locked) return
        if (waitsForMedia && mediaPlays() && hasPages()) {
            isOwed = true
            note("held by media")
            return
        }
        // It closes now, or there is nothing to close it for. Nothing is left to be tried again.
        isOwed = false
        if (!PrivateLockRules.locks(hasPages(), owner.canAsk)) return
        note(reason)
        set(true)
    }

    private fun set(value: Boolean) {
        if (locked == value) return
        locked = value
        onChange()
    }
}

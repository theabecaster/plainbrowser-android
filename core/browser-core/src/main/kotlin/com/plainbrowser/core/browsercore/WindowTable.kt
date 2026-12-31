package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * Which window has which tabs, across starts and tasks that go (docs/plan/03, 2.3 item 7; iOS: `claim`, `performLoad`, `discard` and `adoptOrphans`
 * in ShellUI/AppTabs.swift). It holds ids only; [TabStore] holds the tabs, and `WindowRegistry` carries out what [look] answers.
 *
 * A window is one task of Android's. The system says nothing when a task goes, and a task can be missing for other reasons than the person's, so
 * tabs are closed only on a proof; without one the window keeps every tab and is offered ([withoutTask]). Nothing closes or joins before the
 * session is read; until then a claim and a close are wishes. [look] says what is due, and [commit] that it is done. A moment is the time since the
 * phone started.
 */
class WindowTable {
    /** A window of the stored session, and the task it last claimed from. */
    data class Stored(val id: WindowID, val task: Int? = null)

    /** An open task of Plain's. [window]: the one its first intent names (`plain-window:<id>`); the launcher's task names none. */
    data class Task(val id: Int, val window: WindowID? = null)

    /** What to do with the tabs, in this order. [takes] are done; the rest waits for [commit]. */
    data class Changes(
        /** A window that claimed without an id gets the tabs of a stored one and keeps the id it claimed. */
        val takes: List<Take> = emptyList(),
        /** Closed by the person: one batch in recently closed, and its private tabs go. */
        val closes: List<WindowID> = emptyList(),
        /** Windows nobody can open again: their tabs join the end of [into]. */
        val joins: List<WindowID> = emptyList(),
        val into: WindowID? = null,
    )

    data class Take(val window: WindowID, val stored: WindowID)

    /** A window's first claim, until the read says what it gets. */
    private class Claim(val task: Int, val isUnbound: Boolean)

    /** A window on screen: its task, and how many Activities. One that is finishing may still be there beside the next of its task. */
    private class Live(val task: Int) {
        var activities = 0
    }

    /** A window whose Activity was destroyed by the person's own act. [hasStored]: that was before the session was in, and the session has it. */
    private class Closing {
        var missingSince: Duration? = null
        /** The first look at it. */
        var since: Duration? = null
        var hasStored = false
    }

    private enum class Read { Running, Failed, Done }

    private var read = Read.Running
    private val live = LinkedHashMap<WindowID, Live>()
    private val claims = LinkedHashMap<WindowID, Claim>()
    private val launches = HashMap<WindowID, Duration>()
    private val closing = LinkedHashMap<WindowID, Closing>()

    /** Closed in this process. No window gets such an id again: whoever still names it means one that is gone. */
    private val over = HashSet<WindowID>()

    /** The window each task claimed in this process, as long as Android names the task: a number that is used again is another task. */
    private val claimedFrom = HashMap<Int, WindowID>()

    /**
     * The task each window last claimed from, in this process or before it, the last claim last. Of a task that has claimed nothing it is only a hint. Until the read
     * a task may have two: the stored one, and one that it got a new id for.
     */
    private val lastTasks = LinkedHashMap<WindowID, Int>()

    /** The windows with tabs, in the store's order, and in the first look after the read those still to be given to somebody. */
    private val known = mutableListOf<WindowID>()

    /** Those of [known] that join another once nothing speaks for a task of theirs. */
    private val orphans = LinkedHashSet<WindowID>()
    private var hasTaker = false
    private var hasClaimed = false

    /** The windows on screen, on their way or a task's, at the last look. */
    private val owned = HashSet<WindowID>()
    private var lastLook = -Duration.INFINITE

    /** The task each window last claimed from, one window for a task: what is stored for the next start. */
    val tasks: Map<WindowID, Int> get() = lastTasks

    /** Windows with tabs and no task: they are offered in the list of windows, and a tap opens a new task for them. None before a window came. */
    val withoutTask: Set<WindowID> get() = known.filterTo(LinkedHashSet()) { hasClaimed && it !in owned }

    /** The stored session has been read, and every window has its tabs. Before that nothing is written, or the stored tabs would be lost. */
    val mayWrite: Boolean get() = read == Read.Done

    /** The person has closed it, and it is still there. */
    fun isClosing(window: WindowID): Boolean = window in closing

    /**
     * When [look] is due by itself; null: only as something happens. Android does not say when the task of a closed window goes. While it still names
     * the task, each look waits as long as they have taken by then: a task that stays costs less and less.
     */
    val nextLook: Duration?
        get() = (closing.values.mapNotNull { proof -> proof.missingSince?.plus(FixedChoices.windowGoneLook) ?: proof.since?.let { lastLook + maxOf(FixedChoices.windowGoneLook, lastLook - it) } } + launches.values.map { it + FixedChoices.windowLaunchWait })
            .filter { it > lastLook }.minOrNull()

    /**
     * An Activity is created. It claims at once and never waits for the store. The answer is its [saved] id; without one the window its [task]
     * already had; else the [fresh] one, also where the saved id is on screen in another task, as on the iPhone: a window has one owner; and where
     * that window was closed in this process. A window with a fresh id that nobody asked for as a New Window is unbound: it may take a stored window. Call [look] next.
     */
    fun claim(saved: WindowID?, isNewWindow: Boolean, task: Int, fresh: WindowID): WindowID {
        val wanted = saved ?: claimedFrom[task]?.takeIf { !isNewWindow && (it in known || it in claims) }
        val owner = live[wanted]?.task
        val id = wanted?.takeIf { (owner == null || owner == task) && it !in over } ?: fresh
        if (id !in known && id !in claims) claims[id] = Claim(task, isUnbound = saved == null && !isNewWindow)
        live.getOrPut(id) { Live(task) }.activities += 1
        hasClaimed = true
        claimedFrom[task] = id
        // An unbound one may still get the window that this task had: `settle` offers it, and forgets the number then.
        if (claims[id]?.isUnbound != true) lastTasks.values.removeAll { it == task }
        lastTasks -= id
        lastTasks[id] = task
        orphans -= id
        launches -= id
        closing -= id
        owned += id
        return id
    }

    /** A task for [window] was asked for: it counts as open until its Activity claims, or [FixedChoices.windowLaunchWait] has passed. One on its way to close is wanted again. */
    fun launching(window: WindowID, now: Duration) {
        closing -= window
        launches[window] = now
    }

    /**
     * An Activity was destroyed. Call [look] next.
     *
     * @param isFinishing `Activity.isFinishing()`
     * @param byApp Plain's own side ended it: `finish()`, a request of Plain's, or Back on the last step
     */
    fun destroyed(window: WindowID, isFinishing: Boolean, byApp: Boolean) {
        val was = live[window] ?: return
        was.activities -= 1
        if (was.activities > 0) return
        live -= window
        if (isFinishing && !byApp) closing[window] = Closing()
    }

    /** The stored session could not be read: the windows go on in memory. */
    fun readFailed() {
        if (read == Read.Running) read = Read.Failed
    }

    /** Plain is at the front again, or about to leave it. True: read the stored session again. */
    fun retryRead(): Boolean {
        if (read != Read.Failed) return false
        read = Read.Running
        return true
    }

    /** The stored session is in. Call [look] next, in the same step. */
    fun readDone(stored: List<Stored>) {
        if (read == Read.Done) return
        read = Read.Done
        val claimed = lastTasks.toMap()
        lastTasks.clear()
        for (window in stored) {
            known += window.id
            orphans += window.id
            if (window.task != null && window.id !in claimed) lastTasks[window.id] = window.task
            closing[window.id]?.hasStored = true
        }
        lastTasks += claimed
    }

    /** Looks at Plain's open [tasks]: after a claim, a read, an `onStart`, a destroyed Activity, at [nextLook], and before a [commit]. */
    fun look(tasks: List<Task>, now: Duration): Changes {
        lastLook = now
        launches.values.removeAll { now - it >= FixedChoices.windowLaunchWait }
        claimedFrom.entries.removeAll { (task, window) -> window !in live && tasks.none { it.id == task } }
        val named = Named(tasks)
        // The last window went, or all of them at once: nothing closes, and the next window takes the tabs.
        if (closing.keys.containsAll(owned)) closing.clear()
        for ((window, proof) in closing) {
            if (proof.since == null) proof.since = now
            if (window in owned || window in named.hinted) proof.missingSince = null else if (proof.missingSince == null) proof.missingSince = now
        }
        if (!mayWrite) return Changes()
        val takes = settle(named)
        val closes = closing.filterValues { proof -> proof.missingSince?.let { now - it >= FixedChoices.windowGoneLook } == true }.keys.toList()
        orphans.removeAll { it in owned || it in named.hinted || it in closing }
        val into = live.keys.firstOrNull()
        // A task that cannot be named may be the one of any of them.
        if (into == null || named.hasUnnamed) return Changes(takes, closes)
        return Changes(takes, closes, orphans.toList(), into.takeIf { orphans.isNotEmpty() })
    }

    /** The store has done what the last [look] said. */
    fun commit(changes: Changes) {
        // One closed before the read closes with the tabs of this process. The stored window of its name stays, and is offered.
        val closed = changes.closes.filter { closing.remove(it)?.hasStored == false }
        val gone = changes.joins + closed
        over += closed
        known -= gone.toSet()
        orphans -= gone.toSet()
        lastTasks -= gone.toSet()
    }

    /**
     * What the open [tasks] say of the windows. What a task's Activity claimed in this process is its window; before that, the one its first intent
     * names. The task's number is a hint: it offers the window that last claimed from it, and as long as it may, nobody else takes the window and
     * its tabs join nobody. It closes nothing, and the window is offered in the list too. Where intent and number differ, neither window is the task's.
     */
    private inner class Named(tasks: List<Task>) {
        val hinted = HashSet<WindowID>()

        /** By the number, for a task whose Activity came without an id. */
        val offers = HashMap<Int, WindowID>()
        var hasUnnamed = false
            private set

        init {
            owned.clear()
            owned += launches.keys + live.keys
            val disputed = HashSet<WindowID>()
            for (task in tasks) {
                val claimed = claimedFrom[task.id]
                if (claimed != null) owned += claimed else if (task.window == null) hasUnnamed = true
                // Its Activity has said which window it wants, or has one by now.
                if (claimed != null && !(claimed in live && claims[claimed]?.isUnbound == true)) continue
                val all = lastTasks.filter { it.value == task.id && it.key != claimed }.keys
                val last = task.window?.takeIf { it in all } ?: all.lastOrNull()
                hinted += all
                val isAgreed = last == null || task.window == null || last == task.window
                if (!isAgreed) disputed += listOfNotNull(last, task.window) else if (last != null) offers[task.id] = last
                if (claimed == null && task.window != null && isAgreed) owned += task.window else hinted += listOfNotNull(task.window)
            }
            offers.values.removeAll(disputed)
        }
    }

    /** Every claim since the last look gets its window, in the order they came. */
    private fun settle(named: Named): List<Take> {
        val takes = mutableListOf<Take>()
        val claimed = claims.keys.toSet()
        while (claims.isNotEmpty()) {
            val (window, claim) = claims.entries.first().toPair()
            claims -= window
            orphans -= window
            if (window in known) continue
            val stored = if (claim.isUnbound && window in live) storedFor(window, claim.task, named, claimed) else null
            if (stored == null) {
                known += window
                // Gone before the read: what was opened in it goes on in the next window. One the person closed closes with that, and with nothing stored.
                if (claim.isUnbound && window !in live) orphans += window
                continue
            }
            takes += Take(window, stored)
            known[known.indexOf(stored)] = window
            orphans -= stored
            lastTasks -= stored
        }
        if (claimed.isNotEmpty()) hasTaker = true
        // A task has one window: the one it claimed.
        lastTasks.entries.removeAll { (window, task) -> claimedFrom[task].let { it != null && it != window } }
        return takes
    }

    /** The stored window an unbound one takes: the one offered to its task, or the first one free. */
    private fun storedFor(window: WindowID, task: Int, named: Named, claimed: Set<WindowID>): WindowID? {
        // With no other window open it goes on where the last left off, whichever window that was.
        val isAlone = (owned + named.hinted).none { it != window }
        val free = known.filter { it !in owned && it !in closing && it !in claims && (isAlone || it !in claimed) }
        if (claimedFrom[task] == window) named.offers[task]?.takeIf { it in free }?.let { return it }
        if (hasTaker && !isAlone) return null
        hasTaker = true
        return free.firstOrNull { it !in named.hinted }
    }
}

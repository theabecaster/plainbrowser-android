package com.plainbrowser.core.browsercore

import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

/**
 * Who owns a window, on random walks over everything that happens to one. The watcher keeps its own books from what it does and what the table
 * answers, and never asks the table what it holds. After each step: a window has at most one owner on screen; a task keeps the window it had; what
 * the person closed closes, its private tabs are gone and never join another window; no tab goes that nobody closed.
 */
class WindowTableWalkTests {
    @Test fun aWindowHasOneOwnerAndNoTabIsLost() {
        val seen = mutableMapOf<String, Int>()
        for (seed in 0 until 4000) {
            val walk = Walk(seed)
            repeat(50) { walk.step() }
            for ((what, count) in walk.seen) seen.merge(what, count, Int::plus)
        }
        // The walks came by every kind of thing, or they prove nothing.
        for (what in listOf("take", "close", "join", "private tab closed", "saved id on screen", "back without its state", "closed before the read",
            "without a task", "process ended", "read failed", "a hint", "offered after the read")) {
            expect(seen.getOrDefault(what, 0) >= 100, "$what: ${seen[what]}")
        }
    }

    /** A task as the system has it. [saved]: what its Activity wrote down, which the table hears only from a claim. */
    private class AppTask(val id: Int, val intent: WindowID?) {
        var saved: WindowID? = null
        var onScreen: WindowID? = null
        var claimedHere: WindowID? = null
        val isLive get() = onScreen != null
    }

    private class Kept(val task: Int?, val tabs: List<String>)

    private class Walk(private val seed: Int) {
        val seen = mutableMapOf<String, Int>()
        private val random = Random(seed)
        private val story = mutableListOf<String>()
        private val names = mutableMapOf<WindowID, String>()
        private var number = 0

        private var table = WindowTable()
        private var now = Duration.ZERO
        private val tasks = linkedMapOf<Int, AppTask>()

        /** The windows with their tabs as the app holds them, and as the store does. A private tab's name begins with "private". */
        private val windows = linkedMapOf<WindowID, MutableList<String>>()
        private var stored = linkedMapOf<WindowID, Kept>()
        private val lastTask = mutableMapOf<WindowID, Int>()
        private var isRead = false
        private var hasFailed = false

        private val alive = mutableSetOf<String>()
        private val gone = mutableSetOf<String>()

        /** Finished by the person and claimed by nobody since. The second ones had another window on screen all the time, so they have to close. */
        private val mayClose = mutableSetOf<WindowID>()
        private val mustClose = mutableSetOf<WindowID>()

        /** The stored tabs of a window that the person closed before the read: they stay. */
        private val unseen = mutableMapOf<WindowID, List<String>>()

        /** The claims without an id of this process, before the read. */
        private val unbound = mutableListOf<Pair<AppTask, WindowID>>()
        private val claimed = mutableSetOf<WindowID>()

        /** When a window of the list was asked for. */
        private val asked = mutableMapOf<WindowID, Duration>()
        private var isChecking = false

        /** What the window that has just claimed has to have after the next look. */
        private var heir: Pair<WindowID, List<String>>? = null

        fun step() {
            when (random.nextInt(18)) {
                0, 1 -> start(newTask(null), saved = null)
                2 -> start(newTask(newID()), saved = null, isNewWindow = true)
                3, 4 -> tasks.values.filter { !it.isLive }.randomOrNull(random)?.let { start(it, it.saved) }
                5 -> tasks.values.filter { !it.isLive }.randomOrNull(random)?.let { start(it, it.intent.takeIf { _ -> it.claimedHere == null }) }
                6 -> live().randomOrNull(random)?.let { start(newTask(it.onScreen), saved = it.onScreen) }
                7 -> live().randomOrNull(random)?.let(::recreate)
                8 -> pick()
                9, 10 -> live().randomOrNull(random)?.let { destroy(it, isFinishing = true, byApp = false, leaves = random.nextBoolean()) }
                11 -> live().randomOrNull(random)?.let { destroy(it, random.nextBoolean(), byApp = true, leaves = random.nextBoolean()) }
                12 -> live().randomOrNull(random)?.let { destroy(it, isFinishing = false, byApp = false, leaves = random.nextInt(4) == 0) }
                13 -> tasks.values.filter { !it.isLive }.randomOrNull(random)?.let { say("task ${it.id} goes"); tasks -= it.id }
                14, 15 -> read()
                16 -> if (random.nextInt(3) == 0) endProcess() else pause()
                else -> pause()
            }
            look(listOfNotNull(heir))
            heir = null
            repeat(random.nextInt(3)) { live().randomOrNull(random)?.let { open(checkNotNull(it.onScreen)) } }
            write()
        }

        private fun live() = tasks.values.filter { it.isLive }

        private fun name(window: WindowID?) = if (window == null) "none" else names.getOrPut(window) { "W${names.size}" }

        private fun say(line: String) {
            story += line
        }

        private fun note(what: String) = seen.merge(what, 1, Int::plus)

        private fun check(holds: Boolean, what: String) {
            if (!holds) expect(false, "$what (seed $seed)\n" + story.joinToString("\n"))
        }

        private fun newTask(intent: WindowID?) = AppTask(++number, intent).also { tasks[it.id] = it }

        private fun start(task: AppTask, saved: WindowID?, isNewWindow: Boolean = false) {
            val fresh = if (isNewWindow) checkNotNull(task.intent) else newID()
            val owner = live().firstOrNull { it.onScreen == saved && saved != null }
            val before = task.claimedHere?.takeIf { old -> old in windows && live().none { it.onScreen == old } }
            val had = if (saved == null && !isNewWindow && isRead) offered(task) else null
            val window = table.claim(saved, isNewWindow, task.id, fresh)
            if (had != null && window == fresh) {
                note("offered after the read")
                heir = window to windows.getValue(had).toList()
            }
            say("task ${task.id} claims ${name(window)}, saved ${name(saved)}, first intent ${name(task.intent)}, new window $isNewWindow")
            check(live().none { it.onScreen == window }, "${name(window)} has two owners")
            if (owner != null) note("saved id on screen")
            if (saved != null && owner == null) check(window == saved, "task ${task.id} lost ${name(saved)}")
            if (saved == null && !isNewWindow && before != null) {
                note("back without its state")
                check(window == before, "task ${task.id} had ${name(before)}")
            }
            if (saved == null && !isNewWindow && window == fresh && !isRead) unbound += task to window
            if (!isRead) claimed += window
            task.onScreen = window
            task.saved = window
            task.claimedHere = window
            lastTask.values.removeAll { it == task.id }
            lastTask[window] = task.id
            val _ = windows.getOrPut(window) { mutableListOf() }
            mayClose -= window
            mustClose -= window
            unseen -= window
        }

        /** The window that the record names for [task], which has claimed none yet, if nobody else may have it. */
        private fun offered(task: AppTask): WindowID? {
            if (task.claimedHere != null) return null
            val had = lastTask.entries.firstOrNull { it.value == task.id && it.key in windows }?.key ?: return null
            val isFree = (task.intent ?: had) == had && had !in mayClose && live().none { it.onScreen == had } && had !in asked &&
                tasks.values.none { it !== task && (it.claimedHere ?: it.intent) == had }
            return had.takeIf { isFree }
        }

        /** The next Activity of a task is there before the last one is destroyed. */
        private fun recreate(task: AppTask) {
            val window = checkNotNull(task.onScreen)
            check(table.claim(window, false, task.id, newID()) == window, "task ${task.id} keeps ${name(window)}")
            table.destroyed(window, isFinishing = random.nextBoolean(), byApp = false)
            say("task ${task.id} makes its Activity again")
        }

        /** A window from the list of windows; its launch may fail. */
        private fun pick() {
            val window = table.withoutTask.randomOrNull(random) ?: return
            table.launching(window, now)
            asked[window] = now
            for (books in listOf(mayClose, mustClose, unseen.keys)) books -= window
            say("${name(window)} is asked for")
            if (random.nextInt(4) > 0) start(newTask(window), saved = window)
        }

        private fun destroy(task: AppTask, isFinishing: Boolean, byApp: Boolean, leaves: Boolean) {
            val window = checkNotNull(task.onScreen)
            table.destroyed(window, isFinishing, byApp)
            say("task ${task.id} loses ${name(window)}: finishing $isFinishing, by the app $byApp, task leaves $leaves")
            task.onScreen = null
            if (leaves) tasks -= task.id
            if (!isFinishing || byApp) return
            mayClose += window
            if (leaves) mustClose += window
            if (!isRead) note("closed before the read")
        }

        private fun open(window: WindowID) {
            val tab = (if (random.nextBoolean()) "private" else "tab") + " ${++number}"
            windows.getValue(window) += tab
            alive += tab
        }

        private fun read() {
            if (isRead) return
            if (hasFailed) {
                check(table.retryRead(), "a failed read is tried again")
                hasFailed = false
            }
            if (random.nextInt(3) == 0) {
                table.readFailed()
                hasFailed = true
                note("read failed")
                say("the read fails")
                return
            }
            say("the read is in: " + stored.entries.joinToString { "${name(it.key)} of task ${it.value.task} with ${it.value.tabs}" })
            table.readDone(stored.map { WindowTable.Stored(it.key, it.value.task) })
            for (window in mayClose) stored[window]?.let { unseen[window] = it.tabs }
            val meanwhile = LinkedHashMap(windows)
            windows.clear()
            for ((window, kept) in stored) windows[window] = (kept.tabs + meanwhile.remove(window).orEmpty()).toMutableList()
            windows += meanwhile
            isRead = true
            val heirs = heirs()
            look(heirs)
        }

        /** Whose tabs an unbound window on screen has to have after the read: those of the window its task had, else the first one nobody is named for. */
        private fun heirs(): List<Pair<WindowID, List<String>>> {
            fun isFree(window: WindowID, but: AppTask) = window !in claimed && tasks.values.none { other ->
                other !== but && (if (other.claimedHere != null) other.claimedHere == window
                else other.intent == window || stored[window]?.task == other.id)
            }
            val unbound = unbound.filter { (task, window) -> task.onScreen == window }
            val own = unbound.mapNotNull { (task, window) ->
                val had = stored.entries.firstOrNull { it.value.task == task.id && isFree(it.key, task) } ?: return@mapNotNull null
                window to had.value.tabs
            }
            if (own.isNotEmpty() || unbound.isEmpty()) return own
            // The only one on screen goes on with a window that went before the read, not with the first of the store.
            if (live().size < 2 && claimed.size > 1) return emptyList()
            val (task, window) = unbound.first()
            val first = stored.keys.firstOrNull { isFree(it, task) } ?: return emptyList()
            return listOf(window to stored.getValue(first).tabs)
        }

        private fun pause() {
            now += listOf(200.milliseconds, 1.seconds, 11.seconds).random(random)
            say("$now")
        }

        private fun endProcess() {
            say("the process ends")
            note("process ended")
            table = WindowTable()
            for (task in tasks.values) {
                task.onScreen = null
                task.claimedHere = null
            }
            windows.clear()
            lastTask.clear()
            for ((window, kept) in stored) if (kept.task != null) lastTask[window] = kept.task
            alive.retainAll(stored.values.flatMap { it.tabs }.toSet())
            listOf(mayClose, mustClose, claimed).forEach { it.clear() }
            unseen.clear()
            unbound.clear()
            asked.clear()
            isRead = false
            hasFailed = false
        }

        private fun write() {
            check(table.mayWrite == isRead, "written only after the read")
            if (!isRead) return
            stored = LinkedHashMap(windows.mapValues { (window, tabs) -> Kept(lastTask[window], tabs.toList()) })
        }

        private fun look(heirs: List<Pair<WindowID, List<String>>> = emptyList()) {
            if (live().isEmpty()) mustClose.clear()
            val changes = table.look(tasks.values.map { WindowTable.Task(it.id, it.intent) }, now)
            table.commit(changes)
            if (changes != WindowTable.Changes()) {
                say("takes ${changes.takes.map { name(it.window) + " from " + name(it.stored) }}, closes ${changes.closes.map(::name)}, " +
                    "${changes.joins.map(::name)} join ${name(changes.into)}")
            }
            check(isRead || changes == WindowTable.Changes(), "nothing before the read")
            for ((window, from) in changes.takes) {
                note("take")
                checkIsNobodys(from)
                check(from !in mustClose, "${name(from)} was closed, and its tabs go on")
                move(from, to = window)
            }
            for ((window, tabs) in heirs) {
                // One that is gone already gave its tabs on, with the only window that is there.
                windows[window]?.let { check(it.containsAll(tabs), "${name(window)} has not its tabs $tabs") }
            }
            for (window in changes.closes) {
                note("close")
                checkIsNobodys(window)
                check(window in mayClose, "nobody closed ${name(window)}")
                check(tasks.values.any { it.saved != window } || asked.values.any { now - it < 10.seconds }, "the last window closes")
                val stays = unseen.remove(window)
                val tabs = windows.remove(window).orEmpty() - stays.orEmpty().toSet()
                if (stays == null) lastTask -= window else windows[window] = stays.toMutableList()
                alive -= tabs.toSet()
                gone += tabs
                if (tabs.any { it.startsWith("private") }) note("private tab closed")
                mayClose -= window
                mustClose -= window
            }
            for (window in changes.joins) {
                note("join")
                checkIsNobodys(window)
                check(window !in mustClose, "${name(window)} was closed, and its tabs join")
                check(live().any { it.onScreen == changes.into }, "they join a window on screen")
                move(window, to = need(changes.into))
            }
            checkTabs()
        }

        private fun move(from: WindowID, to: WindowID) {
            check(from in windows && to in windows, "${name(from)} and ${name(to)} are there")
            windows.getValue(to) += windows.remove(from).orEmpty()
            lastTask -= from
            mayClose -= from
            unseen -= from
        }

        /** What the table can know of a task that was not on screen in this process: its first intent and the store's record. */
        private fun isHad(window: WindowID) = tasks.values.any {
            if (it.claimedHere != null) it.claimedHere == window else it.intent == window || lastTask[window] == it.id
        }

        /** The record alone says so, or says something else than the intent. */
        private fun isOnlyHinted(window: WindowID) = tasks.values.none { it.claimedHere == window } && tasks.values.filter { it.claimedHere == null }.let { waiting ->
            fun record(task: AppTask) = lastTask.entries.firstOrNull { it.value == task.id && it.key in windows }?.key
            waiting.any { record(it) == window || it.intent == window } && waiting.none { it.intent == window && record(it).let { had -> had == null || had == window } }
        }

        private fun checkIsNobodys(window: WindowID) {
            check(window in windows, "${name(window)} is there")
            check(live().none { it.onScreen == window }, "${name(window)} is on screen")
            check(!isHad(window), "a task has ${name(window)}")
        }

        private fun checkTabs() {
            val held = windows.values.flatten()
            check(held.size == held.toSet().size, "a tab is there twice")
            check(held.none { it in gone }, "a closed tab is back")
            val kept = if (isRead) held else held + stored.values.flatMap { it.tabs }
            check(kept.toSet().containsAll(alive), "tabs are lost: ${alive - kept.toSet()}")
            if (!isRead || live().isEmpty()) return
            if (table.withoutTask.isNotEmpty()) note("without a task")
            for (window in windows.keys) {
                val isHad = isHad(window)
                val isOffered = window in table.withoutTask
                if (isOnlyHinted(window)) {
                    note("a hint")
                    val isAsked = asked[window]?.let { now - it < 10.seconds } == true
                    check(isOffered || isAsked, "a number hides ${name(window)}")
                    continue
                }
                check(!(isHad && isOffered), "${name(window)} has a task and is offered")
                if (isHad || isOffered) continue
                check(asked[window]?.let { now - it < 10.seconds } == true, "nobody can reach ${name(window)}")
            }
            checkClosed()
        }

        /** Two looks a second apart, with nothing else in between, and each window the person closed beside another one has closed. */
        private fun checkClosed() {
            if (isChecking || random.nextInt(3) > 0) return
            isChecking = true
            now += 1.seconds
            look()
            for (window in mustClose) check(window !in windows || isHad(window), "${name(window)} was closed and is still there")
            isChecking = false
        }
    }
}

package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.BackgroundWork
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PrivateLock
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabStoreChange
import com.plainbrowser.core.browsercore.WindowDelta
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable
import com.plainbrowser.core.browsercore.privateFilesAside
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseValue
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.questionMarks
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * The windows and their tabs, regular and private, on random walks over everything that happens to them, through many starts.
 *
 * The walk keeps the person's truth: which tabs are open, and which are together in one window. It learns that from what it does itself, from what the public
 * [TabStore] tells everybody, and from the rules of docs/plan/03 (2.3 item 7), which it holds against each change that it did not make. It never asks a file, a
 * row or a flag of the code.
 *
 * - **After each step** the store shows the truth, but for private tabs that did not open yet.
 * - **After a death** a start in which everything works is asked what is there. Windows, regular and private tabs must all be as they were at ONE moment, and none
 *   older than the last flush that was answered as done. Only a private tab that no such flush has written may be missing.
 * - **After a loss of power** the same, but the moment may be older: any since the last commit that was synced. No private tab may be there that was closed
 *   before the last flush.
 * - **After each flush in which all worked** no file holds a tab that was closed before it, or a page older than the last.
 * - **Once all is quiet** the files hold the private tabs that are open and no others.
 *
 * Where a private tab is that nobody saw yet cannot always be known. Then the walk keeps the windows that it may be in, and does not give the tab up.
 */
class TabsWalkTests {
    @Timeout(900)
    @Test fun aStartIsAlwaysOneMomentOfThePersons() {
        val seeds = Integer.getInteger("plain.walkSeeds", 1500)
        val first = Integer.getInteger("plain.walkFrom", 0)
        val seen = HashMap<String, Int>()
        val wrong = LinkedHashMap<String, Pair<Int, List<String>>>()
        onMain {
            val sql = WalkSQL(this)
            for (seed in first until first + seeds) {
                val walk = Walk(seed, sql, this)
                val found = walk.go()
                for ((what, count) in walk.seen) seen.merge(what, count, Int::plus)
                if (found != null) wrong[found] = (wrong[found]?.first ?: 0) + 1 to listOfNotNull(wrong[found]?.second, walk.story).minBy { it.size }
            }
            sql.database.end()
        }
        println("MET " + MET.joinToString { "$it ${seen[it]}" })
        assertEquals("", wrong.entries.joinToString("\n\n") { (what, one) -> "WRONG $what, in ${one.first} of $seeds walks:\n${one.second.joinToString("\n")}" })
        for (what in MET) assertTrue(seen.getOrDefault(what, 0) >= maxOf(1, seeds / 300), "$what: ${seen[what]}, or the walks prove nothing")
    }

    /** A seed is one story, or it would be no witness. */
    @Test fun aSeedIsOneStory() {
        val differ = ArrayList<String>()
        onMain {
            val sql = WalkSQL(this)
            for (seed in 0 until maxOf(1, Integer.getInteger("plain.walkSeeds", 1500) / 5)) {
                val (one, two) = List(2) { Walk(seed, sql, this).let { walk -> walk.go(); walk.story.toList() } }
                val at = one.zip(two).indexOfFirst { (a, b) -> a != b }
                if (at >= 0 || one.size != two.size) differ += "DIFFER $seed at $at: ${one.drop(maxOf(at - 3, 0)).take(5)} and ${two.drop(maxOf(at - 3, 0)).take(5)}"
            }
            sql.database.end()
        }
        assertEquals("", differ.joinToString("\n"))
    }

    /** No random walk has met this one, so its steps are played: the walk's own hands, model and verdict, over the ways in which the starts can go. */
    @Test fun aWindowJoinsOneThatWasClosedAndClaimedAgain() {
        val wrong = ArrayList<String>()
        var whole = 0
        onMain {
            val sql = WalkSQL(this)
            for (seed in 0 until 100) {
                val walk = Walk(seed, sql, this)
                val found = walk.go(Walk::joinsOneThatWasClosed)
                if (found != null) wrong += "WRONG $found\n" + walk.story.joinToString("\n")
                whole += walk.seen["all the steps"] ?: 0
            }
            sql.database.end()
        }
        assertEquals("", wrong.joinToString("\n\n"))
        assertTrue(whole >= 10, "$whole of 100 went to the end")
    }

    private companion object {
        val MET = listOf(
            "a take", "a take at the start", "a join", "a window closes", "a window closes with tabs nobody saw", "a window of private tabs alone closes", "closed before the read", "claimed before the read",
            "a closed window is claimed again", "the session is not read", "a write of the session fails", "a file is not written", "a file is not read", "the Keystore is down", "a key is lost",
            "three files aside", "tabs come late", "late tabs wait for the lock", "close all", "close all with tabs nobody saw", "a split comes back", "a death", "a death during a write",
            "a death before the read", "a loss of power", "a loss of power takes a commit back", "a file nobody names", "a link before the read", "a link of a tab that nobody saw yet", "a link of a closed tab", "a link of a stored regular tab", "a link makes a private tab a regular one", "an empty private tab",
            "a list of pages comes back", "files looked at in the middle", "an older moment", "number used again", "task without a name", "launch failed", "closed tabs open again",
        )
    }
}

/** The database of all walks. Its batches run on the test's own thread, its timers when a walk says so, and its reads and writes can fail or wait. */
private class WalkSQL(test: CoroutineScope) {
    var isDown = false
    var before: suspend (isWrite: Boolean) -> Unit = {}
    var busy = 0

    /** A process has begun, and not asked for its session yet: it is on another thread for a moment. */
    @Volatile var isStarting = false

    /** The process ends: what waits here never comes to its end. */
    var isEnding = false

    /** What the disk may hold after a loss of power: what the last synced commit left, and each one since. */
    val commits = ArrayList<List<List<DatabaseValue>>>()
    val timers = ArrayList<CompletableDeferred<Unit>>()
    lateinit var database: AppDatabase
    private lateinit var plain: DatabaseWriter

    private val open = test.launch {
        database = AppDatabase.inMemory({ writer ->
            // Between two tries nobody waits here.
            val pause: suspend (Duration) -> Unit = { wait -> if (wait != FixedChoices.tabWriteRetryDelay) CompletableDeferred<Unit>().also(timers::add).await() }
            TabSessionWriter(writer, pause = pause, context = test.coroutineContext.minusKey(Job))
        }) { Faulty(it.also { real -> plain = real }) }
    }

    suspend fun opened() = open.join()

    private inner class Faulty(private val real: DatabaseWriter) : DatabaseWriter by real {
        override suspend fun <T> read(body: (Database) -> T): T {
            isStarting = false
            before(false)
            return counted { real.read(body) }
        }

        override suspend fun <T> write(body: (Database) -> T): T {
            before(true)
            return counted { real.write(body).also { commits += picture() } }
        }

        /** The process may end between the commit and its sync. Where nothing changed SQLite writes nothing, and so syncs nothing. */
        override suspend fun <T> writeDurably(body: (Database) -> T): T {
            before(true)
            val last = commits.last()
            return counted { real.writeDurably(body).also { commits += picture() } }.also {
                val isNew = commits.last() != last
                try {
                    before(true)
                } catch (error: IOException) {
                    // A sync that fails takes its commit back, so what fails after a commit fails after its sync. Only the end of the process stands between them.
                    if (isNew && !isEnding) synced()
                    throw error
                }
                if (isNew) synced()
            }
        }

        override suspend fun makeDurable() {
            before(true)
            synced()
        }

        private fun synced() { commits.subList(0, commits.size - 1).clear() }
    }

    private suspend fun picture() = plain.read { db -> TABLES.map { table -> db.fetchAll("SELECT * FROM $table") { row -> List(row.columnCount, row::value) }.flatten() } }

    suspend fun rows() = plain.read(::readPrivateRows)

    /** The power goes. */
    suspend fun lose(random: Random): Boolean {
        val left = commits.random(random)
        val isOlder = left != commits.last()
        put(left)
        return isOlder
    }

    suspend fun clear() = put(TABLES.map { emptyList() })

    private suspend fun put(content: List<List<DatabaseValue>>) {
        plain.writeWithoutTransaction { db ->
            for ((table, values) in TABLES.zip(content)) {
                db.execute("DELETE FROM $table")
                val columns = db.fetchAll("SELECT name FROM pragma_table_info('$table')") { it.text(0) }.size
                for (row in values.chunked(columns)) db.execute("INSERT INTO $table VALUES (${questionMarks(columns)})", StatementArguments.of(row))
            }
        }
        commits.clear()
        commits += content
    }

    private companion object {
        val TABLES = listOf("tab", "tabWindow", "closedTab", "setting", "androidWindowWithoutTask", "androidPrivateTab")
    }

    private inline fun <T> counted(work: () -> T): T {
        busy += 1
        try {
            return work()
        } finally {
            busy -= 1
        }
    }
}

/** What the person knows as one window. [window] is its id by now; null: it went on in another, and nothing of it is to be seen that would say which. */
private class Group(var window: WindowID?, val isStored: Boolean = false) {
    /** Then it is one of these. Null: any. */
    var maybe: Set<WindowID>? = null

    /** 03 2.3 item 7, step 4: a window without an id "takes the first stored window", so each of those has one such group at most. */
    var isTaken = false
    val windows get() = window?.let(::setOf) ?: maybe
}

private class Tab(val isPrivate: Boolean, var group: Group, val isStored: Boolean) {
    var isClosed = false

    /** Seen in this process: from now on it has to be there. */
    var isSeen = false

    /** A flush has written it, or a start found it, and no key was lost since. */
    var isSafe = false

    /** Only a flush says this, and no start: 04 D8, "those that a loss of power leaves too". What a start finds may be a commit that is not synced. */
    var isSynced = false

    /** The pages it has shown, the newest last, by their numbers. A start may find any since the last flush. None: it is empty, and no file has it. */
    val pages = ArrayList<Int>()

    /** The file that its row named at the start of the process. */
    var file: Int? = null

    /** A link opened it before the session was read, and it is a stored one: "It is one tab, in its stored place" (`TabStore.joining`). */
    var home: Group? = null

    fun lost() {
        isSafe = false
        isSynced = false
    }
}

/** Two private tabs side by side. */
private class Pair2(val tabs: Set<TabID>) {
    var isSafe = false
    var isSynced = false
}

/** A private tab at one moment. [windows]: where it may be; null: anywhere. */
private class Place(val tab: Tab, val windows: Set<WindowID>?)

private class Moment(
    val regular: Map<WindowID, List<TabID>>, val addresses: Map<TabID, Int>, val private: Map<TabID, Place>, val pairs: Set<Set<TabID>>, val closed: List<Set<TabID>>, val step: Int,
)

/** A task as Android has it. [claimed]: the window its Activity had in this process. */
private class AppTask(val number: Int, val intent: WindowID?, val isReused: Boolean) {
    var saved: WindowID? = null
    var onScreen: WindowID? = null
    var claimed: WindowID? = null

    /** Android did not name it for a while since it claimed: from then on its number may be another task's. */
    var wasAway = false
    val window get() = claimed ?: intent
}

/** The person closed a window. [since]: from then on no task of it is there. [isOff]: no other window was open. */
private class Finish(val isEarly: Boolean) {
    var since: Duration? = null
    var isOff = false

    /** 03 2.3 item 7: a task's number "is a hint and no proof". Then only a task spoke for another that Android did not name for a while, whose number was another's before, or whose number and intent name two windows: Plain cannot know whose it is. */
    var isDoubtful = false
}

private class Wrong(what: String) : Exception(what)

private class Walk(private val seed: Int, private val sql: WalkSQL, private val test: CoroutineScope) {
    val story = arrayListOf("seed $seed")
    val seen = HashMap<String, Int>()
    private val random = Random(seed)

    /** Links have dice of their own. */
    private val dice = Random(seed + 1)
    private val linked = ArrayList<TabID>()
    private val names = HashMap<UUID, String>()
    private var wrong: String? = null
    private var step = 0

    // The person's truth.
    private val tabs = LinkedHashMap<TabID, Tab>()
    private val groups = ArrayList<Group>()
    private val pairs = ArrayList<Pair2>()
    private val moments = ArrayList<Moment>()

    /** The same for a loss of power: they go back to the last synced commit, through as many deaths as there were. */
    private val older = ArrayList<Moment>()

    /** Private tabs that were open at the last flush or since. */
    private val lately = HashSet<TabID>()

    /** What the walk is doing itself right now. */
    private val acting = HashSet<TabID>()

    // The phone.
    private var disk = PrivateFile()
    private var now = 0.seconds
    private val tasks = ArrayList<AppTask>()
    private val away = ArrayList<AppTask>()
    private val usedNumbers = HashSet<Int>()
    private val held = ArrayList<Pair<String, CompletableDeferred<Boolean>>>()
    private var isCalm = false

    /** In some walks the database or the files never fail, so that what needs many steps is met before a fault ends them. */
    private val sqlWorks = seed % 3 == 0
    private val diskWorks = seed % 4 == 0

    /** Every window that was closed, in any process. */
    private val closedOnce = ArrayList<WindowID>()

    /** Something was refused, by the database, by a delete, by anything. */
    private var sqlFaults = 0
    private var deleteFaults = 0
    private var faults = 0
    private var lastPage = 0

    /** One window of these closed, and the private tabs of one group at most with it: nobody can see whose. */
    private val doubts = ArrayList<MutableSet<Group>>()

    /** Two private tabs of a window in their order, with the change in which they last stood so. [firm]: as the last flush wrote them. */
    private val orders = HashMap<Pair<TabID, TabID>, Int>()
    private var firm = emptySet<Pair<TabID, TabID>>()
    private var changes = 0

    // The process.
    private lateinit var scope: CoroutineScope
    private lateinit var app: AppTabs
    private lateinit var lock: PrivateLock
    private lateinit var files: PrivateTabsFiles

    /** The lists of the pages, for the tabs that have an engine. */
    private val engine = HashMap<TabID, TabRestorationState>()

    /** Files that did not open in this process although the Keystore works. */
    private val refused = HashSet<Int>()
    private val finished = HashMap<WindowID, Finish>()
    private val asked = HashMap<WindowID, Duration>()
    private val unbound = HashSet<WindowID>()
    private val overIDs = HashSet<WindowID>()
    private var nextID: UUID? = null
    private var flushes = 0

    suspend fun go(play: suspend Walk.() -> Unit = { repeat(70) { step += 1; act(); link(); look() } }): String? {
        sql.opened()
        sql.isDown = false
        sql.clear()
        try {
            rebase(Left(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptySet(), emptyList(), emptyMap()), isPower = true)
            begin()
            play()
            settle()
        } catch (error: Wrong) {
            wrong = wrong ?: error.message
        }
        if (::scope.isInitialized) drop()
        return wrong
    }

    /** A window closes while the file with its private tab does not open, somebody claims it again, and another window joins it. Then the file opens. */
    suspend fun joinsOneThatWasClosed() {
        isCalm = true
        look()
        val first = checkNotNull(tasks.single().onScreen)
        repeat(2) { open(first, mayBeEmpty = false) }
        val second = newID("W")
        claim(newTask(second), saved = null, newWindow = second)
        open(second, mayBeEmpty = false)
        app.savePrivateTabs()
        flush()
        look()
        // The first window's task goes without a word, and one is there that nobody can name.
        destroy(tasks.first { it.onScreen == first }, isFinishing = false, byApp = false, leaves = true)
        val unknown = newTask(null)
        die()
        disk.refused += disk.files.keys
        say("the files do not open")
        begin()
        look()
        // It got a window: then it can be named.
        if (unknown.onScreen != null) return
        tasks.find { it.window == second }?.let { if (it.onScreen == null) claim(it, second) } ?: return
        val third = newID("W")
        claim(newTask(third), saved = null, newWindow = third)
        look()
        destroy(tasks.first { it.onScreen == second }, isFinishing = true, byApp = false, leaves = true)
        repeat(2) { now += 1.seconds; looks(); look() }
        app.flush()
        claim(newTask(second), saved = second)
        look()
        tasks.find { it.onScreen == third }?.let { destroy(it, isFinishing = false, byApp = false, leaves = false) }
        say("task ${unknown.number} is gone")
        tasks -= unknown
        looks()
        look()
        app.flush()
        look()
        note("all the steps")
    }

    // MARK: What happens

    private suspend fun act() {
        if (keysBreak && random.nextInt(8) == 0) return nextDay()
        when (random.nextInt(48)) {
            0 -> claim(newTask(null), saved = null)
            1, 2 -> newID("W").let { claim(newTask(it), saved = null, newWindow = it) }
            3, 4 -> waiting()?.let { claim(it, it.saved ?: it.intent) }
            // Android has a task that nobody thought of any more.
            5 -> closedOnce.randomOrNull(random)?.let { claim(newTask(it), saved = it) }
            6 -> waiting()?.let { task -> claim(task, task.intent.takeIf { task.claimed == null }) }
            7 -> live()?.let { task -> checkNotNull(task.onScreen).let { claim(task, it); app.destroyed(it, isFinishing = random.nextBoolean(), byApp = false); tick() } }
            8 -> pick()
            9, 10, 11 -> live()?.let { destroy(it, isFinishing = true, byApp = false, leaves = random.nextInt(4) > 0) }
            12 -> live()?.let { destroy(it, isFinishing = true, byApp = true, leaves = true) }
            13 -> live()?.let { destroy(it, isFinishing = false, byApp = false, leaves = random.nextBoolean()) }
            14 -> forgetTask()
            15 -> nameAgain()
            16 -> if (random.nextInt(3) == 0) { val _ = newTask(null); note("task without a name"); looks() }
            17, 18, 19 -> pause()
            20, 21 -> back()
            22, 23, 24, 25, 26 -> live()?.let { open(checkNotNull(it.onScreen)) }
            27 -> close()
            28 -> live()?.let { closeAll(checkNotNull(it.onScreen)) }
            29 -> reopen()
            30 -> pair()
            31 -> { say("save"); app.savePrivateTabs() }
            32, 33 -> flush()
            34, 35, 36 -> release()
            37 -> timer()
            38 -> if (!sqlWorks) { sql.isDown = !sql.isDown; sqlFaults += 1; fault("the database is ${if (sql.isDown) "down" else "up"}") }
            39 -> { disk.isLocked = !disk.isLocked; fault("the Keystore is ${if (disk.isLocked) "down" else "up"}"); if (disk.isLocked) note("the Keystore is down") }
            40, 41 -> keys()
            43, 44, 45, 46 -> visit()
            42 -> live()?.let { lock.window(checkNotNull(it.onScreen), showsPrivate = random.nextInt(3) > 0) }
            else -> if (random.nextInt(2) == 0) { die(); begin() }
        }
    }

    /** Something new is saved, and the process ends. */
    private suspend fun nextDay() {
        live()?.let {
            val (id, window) = newID("p") to checkNotNull(it.onScreen)
            say("${name(id)} opens in ${name(window)}, and the day ends")
            opens(id, Tab(true, groupOf(window), isStored = false), ++lastPage, window)
        }
        flush()
        look()
        die()
        begin()
    }

    private fun live() = tasks.filter { it.onScreen != null }.randomOrNull(random)
    private fun waiting() = tasks.filter { it.onScreen == null }.randomOrNull(random)

    private fun newTask(intent: WindowID?): AppTask {
        val taken = (tasks + away).map { it.number }
        val number = ((1..9) - taken.toSet()).randomOrNull(random) ?: (taken.max() + 1)
        val isReused = !usedNumbers.add(number)
        if (isReused) note("number used again")
        say("task $number, first intent ${name(intent)}")
        return AppTask(number, intent, isReused).also { tasks += it }
    }

    private fun claim(task: AppTask, saved: WindowID?, newWindow: WindowID? = null) {
        nextID = newWindow
        if (saved != null && !app.isLoaded) note("claimed before the read")
        if (saved != null && saved in closedOnce) note("a closed window is claimed again")
        val wasUnbound = saved == null && newWindow == null
        claiming = task
        isUnbound = wasUnbound
        val window = app.claim(saved, isNewWindow = newWindow != null, task.number)
        claiming = null
        nextID = null
        say("task ${task.number} claims ${name(window)}, saved ${name(saved)}${if (newWindow != null) ", a New Window" else ""}")
        check(tasks.none { it !== task && it.onScreen == window }, "a window is on screen twice")
        if (wasUnbound) unbound += window
        task.onScreen = window
        task.claimed = window
        task.wasAway = false
        for (other in tasks + away) if (other !== task && other.wasAway && other.claimed == window) other.claimed = null
        task.saved = window
        finished -= window
        asked -= window
        tick()
    }

    /** Its window is on screen, and nobody knows its id yet. */
    private var claiming: AppTask? = null
    private var isUnbound = false

    private fun pick() {
        val window = app.withoutTask.sorted().randomOrNull(random) ?: return
        say("${name(window)} is asked for")
        asked[window] = now
        finished -= window
        app.launching(window)
        if (random.nextInt(3) > 0) claim(newTask(window), saved = window) else note("launch failed")
    }

    private fun destroy(task: AppTask, isFinishing: Boolean, byApp: Boolean, leaves: Boolean) {
        val window = checkNotNull(task.onScreen)
        say("task ${task.number} loses ${name(window)}: " + (if (byApp) "by the app" else if (isFinishing) "closed" else "by the system") + if (leaves) ", and goes" else "")
        task.onScreen = null
        if (leaves) tasks -= task
        if (isFinishing && !byApp) {
            finished[window] = Finish(isEarly = !app.isLoaded)
            if (!app.isLoaded) note("closed before the read")
        }
        tick()
        app.destroyed(window, isFinishing, byApp)
        lock.window(window, showsPrivate = false)
    }

    private fun forgetTask() {
        val task = waiting() ?: return
        say("task ${task.number} is not named")
        tasks -= task
        task.wasAway = true
        if (random.nextBoolean()) away += task
        looks()
    }

    private fun nameAgain() {
        val task = away.randomOrNull(random) ?: return
        away -= task
        if (tasks.any { it.number == task.number }) return
        say("task ${task.number} is named again")
        tasks += task
        looks()
    }

    private fun looks() {
        tick()
        app.look()
    }

    private fun pause() {
        now += listOf(200.milliseconds, 1.seconds, 1.seconds, 11.seconds).random(random)
        say("$now")
        if (app.nextLook?.let { it <= now } == true) looks()
    }

    private fun back() {
        say("back")
        if (random.nextInt(3) > 0) lock.appLeft()
        if (sql.isDown && !app.isLoaded) note("the session is not read")
        job { app.load() }
        looks()
    }

    private fun address(number: Int) = page("x$number")
    private fun title(number: Int) = "t$number"
    private fun history(number: Int) = TabRestorationState(address(number), title(number), entries = listOf(PageEntry(address(number), title(number))))

    /** The number of the page that all of this speaks of; -1: they speak of more than one, or of none. */
    private fun number(tab: TabEntry, state: TabRestorationState? = null): Int {
        val number = tab.url?.removePrefix("https://x")?.removeSuffix(".example/")?.toIntOrNull() ?: return -1
        return if (tab.title == title(number) && (state == null || state == history(number))) number else -1
    }

    private fun open(window: WindowID, mayBeEmpty: Boolean = true) {
        val isPrivate = random.nextInt(3) > 0
        val number = if (isPrivate && mayBeEmpty && random.nextInt(6) == 0) null else ++lastPage
        val id = newID(if (isPrivate) "p" else "r")
        say("${name(id)} opens in ${name(window)}" + if (number == null) ", empty" else "")
        if (number == null) note("an empty private tab")
        opens(id, Tab(isPrivate, groupOf(window), isStored = false), number, window)
    }

    private fun opens(id: TabID, tab: Tab, number: Int?, window: WindowID) {
        tab.isSeen = true
        tabs[id] = tab
        number?.let(tab.pages::add)
        // Whoever makes the page of a private tab asks for its list.
        if (tab.isPrivate) check(files.takeState(id) == null, "a new tab has the pages of one that was closed") { name(id) }
        if (tab.isPrivate && number != null) engine[id] = history(number)
        mine(id) { val _ = app.store.open(number?.let(::address), number?.let(::title), window = window, isPrivate = tab.isPrivate, id = id) }
    }

    /** A tab shows, and mostly goes to another page. */
    private fun visit() {
        val id = onScreen().flatMap { it.tabIDs + it.privateTabIDs }.randomOrNull(random) ?: return
        val tab = tabs.getValue(id)
        val entry = app.store.tabs.getValue(id)
        if (tab.isPrivate) files.takeState(id)?.let { state ->
            note("a list of pages comes back")
            check(number(entry, state) in tab.pages && id !in engine, "a tab has the pages of another moment") { name(id) }
            engine[id] = state
        }
        if (random.nextInt(4) == 0) return
        val number = ++lastPage
        say("${name(id)} goes to page $number")
        tab.pages += number
        if (tab.isPrivate) engine[id] = history(number)
        mine(id) { app.store.updatePage(id, address(number), title(number)) }
    }

    /**
     * A link from another app comes into a window, often before the stored tabs are read. Android may deliver one again, with the same id (`WindowRegistry.perform`),
     * also after its tab was closed: `CommandQueue` knows only the last hundred.
     */
    fun link() {
        if (dice.nextInt(if (app.isLoaded) 12 else 4) > 0) return
        val window = tasks.mapNotNull { it.onScreen }.randomOrNull(dice) ?: return
        val isPrivate = dice.nextInt(3) > 0
        val again = linked.randomOrNull(dice)?.takeIf { dice.nextInt(3) > 0 }
        val id = again ?: UUID(dice.nextLong(), dice.nextLong()).also { names[it] = "p${names.size}"; linked += it }
        if (app.store.tabs[id] != null) return say("the link of ${name(id)} comes again: it is there")
        val was = tabs[id]?.takeIf { !it.isClosed }
        // What a private one does to a stored regular tab, and any to a closed one that can be opened again, is `TabStore.joining`'s and has its tests there.
        if (was?.isPrivate == false && isPrivate || (closed(app.store) + moments.last().closed).any { id in it }) return
        say("a link opens ${name(id)} in ${name(window)}" + (if (isPrivate) "" else ", a regular tab") + if (again != null) ", again" else "")
        if (!app.isLoaded) note("a link before the read")
        val tab = Tab(isPrivate, groupOf(window), isStored = false)
        if (was != null) {
            note(if (!was.isPrivate) "a link of a stored regular tab" else if (isPrivate) "a link of a tab that nobody saw yet" else "a link makes a private tab a regular one")
            if (!was.isPrivate) tab.home = was.group
            if (isPrivate) {
                // 04 D8, "A link that comes again": until it is written it has its old file, and the split that this names.
                for (pair in pairs.filter { id in it.tabs }) loose += pair.tabs
                // One that may have closed with its window has no old file for sure.
                val isSure = doubts.none { was.group in it }
                tab.isSafe = was.isSafe && isSure
                tab.isSynced = was.isSynced && isSure
                tab.pages += was.pages
            }
            pairs.removeAll { id in it.tabs }
        } else if (again != null) note("a link of a closed tab")
        orders.keys.removeAll { it.first == id || it.second == id }
        firm = firm.filterTo(HashSet()) { it.first != id && it.second != id }
        opens(id, tab, ++lastPage, window)
    }

    private val loose = HashSet<Set<TabID>>()

    private fun onScreen() = app.store.windows.filter { window -> tasks.any { it.onScreen == window.id } }

    private fun close() {
        val id = onScreen().flatMap { it.tabIDs + it.privateTabIDs }.randomOrNull(random) ?: return
        say("${name(id)} closes")
        ends(listOf(id))
        mine(id) { app.store.close(id) }
    }

    /** All that this window shows, and all that nobody can see. What other windows show stays. */
    private fun closeAll(window: WindowID) {
        val stay = app.store.windows.filter { it.id != window }.flatMap { it.privateTabIDs }.toSet()
        val taken = tabs.filter { (id, tab) -> tab.isPrivate && !tab.isClosed && id !in stay }.keys.toList()
        say("close all of ${name(window)}: ${taken.map(::name)}")
        if (taken.isNotEmpty()) note("close all")
        if (taken.any { app.store.windowID(it) == null }) note("close all with tabs nobody saw")
        ends(taken)
        // Said before the stored tabs are read, it is meant for the old page of one that a link has opened again, too.
        if (!app.isLoaded) for (tab in tabs.values) if (tab.isPrivate) tab.lost()
        mine(*taken.toTypedArray()) { app.closeAllPrivateTabs(window) }
        // Of those that nobody saw the store says nothing.
        change { }
    }

    private fun reopen() {
        if (live() == null) return
        val batch = app.store.recentlyClosed.lastOrNull()?.tabs?.map { it.entry.id }.orEmpty()
        val opened = mine(*batch.toTypedArray()) { app.store.reopenLastClosed() }
        for (id in opened) {
            say("${name(id)} opens again in ${name(app.store.windowID(id))}")
            note("closed tabs open again")
        }
        change { }
    }

    private fun pair() {
        val paired = pairs.flatMap { it.tabs }
        val window = onScreen().filter { window -> window.privateTabIDs.count { it !in paired } > 1 }.randomOrNull(random) ?: return
        val (one, two) = window.privateTabIDs.filter { it !in paired }.shuffled(random)
        say("${name(one)} and ${name(two)} side by side")
        pairs += Pair2(setOf(one, two))
        val _ = app.store.pair(one, two, 0, window.id, show = false, id = newID("S"))
    }

    /** What was done before this is written when it ends, if nothing failed. What needs no file is written also where no file can be. */
    private fun flush() {
        val number = ++flushes
        say("flush $number")
        val (sqlBefore, deletesBefore, before) = Triple(sqlFaults, deleteFaults, faults)
        val from = moments.last()
        val open = tabs.values.filter { it.isPrivate && it.isSeen && !it.isClosed && it.pages.isNotEmpty() }.associateWith { it.pages.last() }
        val ended = tabs.filterValues { it.isClosed }.keys.toSet()
        val sides = pairs.filter { pair -> pair.tabs.all { tabs.getValue(it) in open } }
        val (change, order) = changes to app.store.windows.flatMap { inOrder(it.privateTabIDs) }.toSet()
        val works = !sql.isDown
        job {
            app.flush()
            if (!works || sqlFaults != sqlBefore || !app.isLoaded || !wasIn(from)) return@job say("flush $number ended, and something failed")
            val isWhole = faults == before && !disk.isLocked
            say("flush $number ended" + if (isWhole) "" else ", without the files")
            moments.subList(0, moments.indexOf(from)).let { past ->
                older += past
                past.clear()
            }
            lately.clear()
            for (moment in moments) lately += moment.private.keys
            if (sql.commits.size == 1) older.clear()
            if (isWhole) {
                // 04 D8: "A private tab that is in no file yet has no row." One that is closed by now may never have come into one.
                for ((tab, page) in open) if (!tab.isClosed) {
                    tab.isSafe = true
                    tab.isSynced = true
                    tab.pages.subList(0, tab.pages.indexOf(page).coerceAtLeast(0)).clear()
                }
                for (side in sides) if (side in pairs) side.run { isSafe = true; isSynced = true }
                firm = order
                orders.values.removeAll { it < change }
            }
            if (deleteFaults == deletesBefore) files(ended, isWhole)
        }
    }

    private fun inOrder(ids: List<TabID>) = ids.flatMapIndexed { at, one -> ids.drop(at + 1).map { one to it } }

    /** The files that did not open and still have a tab that nobody sees. */
    private fun aside(from: Collection<Int>) = from.filter { number -> tabs.values.any { it.isUnseen && it.file == number } }.sortedDescending()
    private val Tab.isUnseen get() = isPrivate && !isSeen && !isClosed

    /**
     * After a flush. [ended]: the tabs that were closed before it. 04 D8: a file that no row names goes, and to delete one needs neither a key nor room. Where one could
     * be written "a closed tab's address stands in a sealed file until the save that follows at once has replaced that file".
     */
    private fun files(ended: Set<TabID>, isWhole: Boolean) {
        note("files looked at in the middle")
        val kept = aside(disk.files.keys)
        for ((number, file) in disk.files) if (number !in kept && number !in disk.lost) {
            val (gone, here) = file.tabs.partition { tab -> tabs[tab.id].let { it == null || it.isClosed && tab.id in ended } }
            check(here.isNotEmpty(), "a file is left behind") { "file $number ${gone.map { name(it.id) }}" }
            if (!isWhole) continue
            check(gone.isEmpty(), "a closed tab stands in a file") { "file $number ${gone.map { name(it.id) }}" }
            for (tab in here) check(tabs.getValue(tab.id).let { !it.isPrivate || it.isClosed || number(tab, file.states[tab.id]) in it.pages }, "an old page stands in a file") { "file $number ${name(tab.id)}" }
        }
    }

    /** 04 D8: "A third time the one that was left longest ago goes, once today's tabs are written". */
    private fun wrote() {
        for (old in aside(refused).drop(FixedChoices.privateFilesAside)) {
            note("three files aside")
            for (tab in tabs.values) if (tab.isUnseen && tab.file == old) tab.lost()
        }
    }

    /** Another flush may have ended first. */
    private fun wasIn(moment: Moment) = moment in moments

    // MARK: The world's faults

    private fun fault(what: String) {
        faults += 1
        say(what)
    }

    /** A phone whose Keystore loses one key after the other. */
    private val keysBreak = seed % 4 == 1

    private fun keys() {
        val files = disk.files.keys - disk.lost
        val refused = disk.refused.intersect(files)
        when (random.nextInt(8)) {
            in if (keysBreak) 1..1 else 1..3 -> refused.randomOrNull(random)?.let { number ->
                disk.refused -= number
                say("file $number opens again")
            }
            else -> (files - refused).maxOrNull()?.let { number ->
                disk.refused += number
                say("file $number does not open")
            }
        }
    }

    private suspend fun atDatabase(isWrite: Boolean) {
        if (isCalm) return
        val what = if (isWrite) "a write of the session" else "the read of the session"
        if (!sql.isDown && (sqlWorks || !waits(what))) return
        faults += 1
        sqlFaults += 1
        say("$what fails")
        note(if (isWrite) "a write of the session fails" else "the session is not read")
        throw IOException("not now")
    }

    private suspend fun atDisk(step: PrivateFile.Step) {
        if (isCalm) return
        if (disk.isLocked && step == PrivateFile.Step.Write) faults += 1
        if (diskWorks && step != PrivateFile.Step.Read || !waits("$step")) return
        faults += 1
        if (step == PrivateFile.Step.Delete) deleteFaults += 1
        say("$step fails")
        note(if (step == PrivateFile.Step.Read) "a file is not read" else "a file is not written")
        throw IOException("not now")
    }

    /** At once, later, or never: true. */
    private suspend fun waits(what: String): Boolean = when (random.nextInt(7)) {
        0 -> true
        1, 2 -> CompletableDeferred<Boolean>().let { gate ->
            held += what to gate
            say("$what waits")
            !gate.await()
        }
        else -> false
    }

    private fun release() {
        if (held.isEmpty()) return
        held.removeAt(random.nextInt(held.size)).second.complete(random.nextInt(5) > 0)
    }

    private fun timer() {
        if (sql.timers.isEmpty()) return
        say("a timer of the writer ends")
        sql.timers.removeAt(random.nextInt(sql.timers.size)).complete(Unit)
    }

    // MARK: Starts and ends

    private fun makeApp(process: CoroutineScope, disk: PrivateFile): AppTabs {
        val app = AppTabs(process, { sql.database }, { THIS_START }, { tasks.map { WindowTable.Task(it.number, it.intent) } }, { now }, { nextID ?: newID("W") }) { session, writer ->
            TabStore(session, writer, background = BackgroundWork.InPlace)
        }
        files = PrivateTabsFiles(disk)
        lock = PrivateLock(process, StandInOwner(), { it() }, { app.store.hasPrivatePages }, { false }, {})
        keeper = PrivateTabsKeeper(process, app, files, lock)
        return app
    }

    private lateinit var keeper: PrivateTabsKeeper

    private fun begin() {
        if (keysBreak && random.nextInt(8) > 0) (disk.files.keys - disk.refused - disk.lost).maxOrNull()?.let { number ->
            disk.refused += number
            say("file $number does not open")
        }
        sql.isEnding = false
        engine.clear()
        refused.clear()
        scope = CoroutineScope(test.coroutineContext + SupervisorJob() + CoroutineExceptionHandler { _, error -> check(false, "a job ended with $error") })
        isIn = false
        for (book in listOf(unbound, overIDs)) book.clear()
        finished.clear()
        asked.clear()
        sql.before = ::atDatabase
        disk.before = ::atDisk
        disk.refuses = refused::add
        disk.wrote = ::wrote
        app = makeApp(scope, disk)
        files.stateNow = engine::get
        for (window in app.store.windows) groups += Group(window.id)
        val _ = app.store.observe(::heard)
        app.onLoaded = {
            keeper.watch(it)
            loaded(it)
            val _ = it.observe(::heard)
        }
        say("start")
        sql.isStarting = true
        // Android brings back what it likes, and in any order with the read.
        if (random.nextBoolean()) job { app.load() }
        for (task in tasks.toList()) if (random.nextInt(3) > 0) claim(task, (task.saved ?: task.intent).takeIf { random.nextInt(4) > 0 })
        if (tasks.none { it.onScreen != null }) claim(newTask(null), saved = null)
        job { app.load() }
    }

    private suspend fun die() {
        val isPower = random.nextInt(3) == 0
        say(if (isPower) "the power goes" else "death")
        note(if (isPower) "a loss of power" else "a death")
        if (held.isNotEmpty()) note("a death during a write")
        if (!app.isLoaded) note("a death before the read")
        drop()
        // One that was on its way may be there whole.
        val left = disk.onItsWay
        disk = disk.copy()
        if (left != null && random.nextBoolean()) {
            disk.files += left
            note("a file nobody names")
        }
        if (isPower && sql.lose(random)) note("a loss of power takes a commit back")
        for (task in tasks + away) {
            task.onScreen = null
            task.claimed = null
            task.wasAway = false
        }
        val found = left()
        judge(found, isPower)
        wrong?.let { throw Wrong(it) }
        rebase(found, isPower)
        if (random.nextInt(6) == 0) (disk.files.keys - disk.lost).randomOrNull(random)?.let { number ->
            say("the key of file $number is lost")
            for ((id, tab) in tabs) if (tab.file == number) {
                note("a key is lost")
                tab.lost()
            } else if (disk.files.getValue(number).tabs.any { it.id == id }) {
                // A loss of power may still bring back the rows that name this one.
                tab.isSynced = false
            }
            disk.lost += number
        }
    }

    /** What is on its way never lands. */
    private suspend fun drop() {
        scope.cancel()
        sql.isEnding = true
        sql.isStarting = false
        val cut = held.toList()
        held.clear()
        sql.before = { throw IOException("dead") }
        for ((_, gate) in cut) gate.complete(false)
        sql.database.tabs.queue.after({ true }) {}
        sql.timers.clear()
        idle()
    }

    /** What a start finds in which everything works. It writes nothing. */
    private class Left(
        val regular: Map<WindowID, List<TabID>>, val addresses: Map<TabID, Int>, val private: Map<TabID, WindowID>, val pages: Map<TabID, Int>, val pairs: Set<Set<TabID>>,
        val closed: List<Set<TabID>>, val rows: PrivateRows,
    )

    private suspend fun left(): Left {
        val probe = CoroutineScope(test.coroutineContext + SupervisorJob())
        sql.before = { isWrite -> if (isWrite) throw IOException("this start only looks") }
        val calm = disk.copy().also { it.refused.clear() }
        val (lockNow, filesNow) = lock to files
        val app = makeApp(probe, calm)
        app.onLoaded = keeper::watch
        app.load()
        idle()
        check(app.isLoaded, "a start in which all works reads nothing")
        val windows = app.store.windows
        val left = Left(
            regular(app.store), addresses(app.store), windows.flatMap { window -> window.privateTabIDs.map { it to window.id } }.toMap(),
            windows.flatMap { it.privateTabIDs }.associateWith { id -> files.takeState(id).let { state -> if (state == null) -1 else number(app.store.tabs.getValue(id), state) } },
            windows.flatMap { it.splits }.map { it.tabs.toSet() }.filter { side -> side.all { app.store.tabs[it]?.isPrivate == true } }.toSet(), closed(app.store), sql.rows(),
        )
        val all = windows.flatMap { it.tabIDs + it.privateTabIDs }
        check(all.size == all.toSet().size, "a tab is there twice")
        lock = lockNow
        files = filesNow
        probe.cancel()
        sql.before = { throw IOException("dead") }
        sql.database.tabs.queue.after({ true }) {}
        sql.timers.clear()
        return left
    }

    private fun regular(store: TabStore) = store.windows.filter { it.tabIDs.isNotEmpty() }.associate { it.id to it.tabIDs }
    private fun addresses(store: TabStore) = store.windows.flatMap { it.tabIDs }.associateWith { number(store.tabs.getValue(it)) }
    private fun closed(store: TabStore) = store.recentlyClosed.map { batch -> batch.tabs.mapTo(HashSet<TabID>()) { it.entry.id } }

    /** From now on this is the truth. */
    private fun rebase(left: Left, isPower: Boolean) {
        val synced = tabs.filterValues { it.isSynced }.keys.toSet()
        val syncedPairs = pairs.filter { it.isSynced }.map { it.tabs }
        if (isPower) older.clear() else older += moments
        if (isPower) lately.clear()
        lately += left.private.keys
        tabs.clear()
        groups.clear()
        pairs.clear()
        moments.clear()
        doubts.clear()
        for ((window, ids) in left.regular) for (id in ids) tabs[id] = Tab(false, stored(window), isStored = true)
        for ((id, window) in left.private) tabs[id] = Tab(true, stored(window), isStored = true).also { it.isSafe = true; it.isSynced = isPower || id in synced; it.pages += left.pages.getValue(id); it.file = left.rows[id]?.file }
        for (side in left.pairs) pairs += Pair2(side).also { it.isSafe = true; it.isSynced = isPower || side in syncedPairs }
        moments += Moment(left.regular, left.addresses, left.private.mapValues { (id, window) -> Place(tabs.getValue(id), setOf(window)) }, left.pairs, left.closed, step)
        // Files that open at different times have no order among them.
        firm = orderOf(left).filterTo(HashSet()) { (one, two) -> left.rows[one]?.file == left.rows[two]?.file }
        orders.clear()
        for (two in firm) orders[two] = changes
    }

    private fun orderOf(left: Left) = left.private.keys.groupBy(left.private::getValue).values.flatMap(::inOrder)
    private fun stored(window: WindowID) = groups.find { it.window == window } ?: Group(window, isStored = true).also(groups::add)

    // MARK: The truth, as the store changes

    /** The session is in. Each stored window is where it was in the list, under the id it has now, and has what was opened in it before. */
    private fun loaded(store: TabStore) {
        for (tab in tabs.values) tab.home?.let { home ->
            tab.group = home
            tab.home = null
        }
        val base = groups.filter { it.isStored }
        val early = groups.filter { !it.isStored }
        val ids = base.mapNotNull { it.window }.toSet()
        for (group in base) {
            val there = tabs.entries.firstOrNull { (id, tab) -> tab.group === group && !tab.isPrivate && store.windowID(id) != null }?.key?.let(store::windowID)
                ?: group.window.takeIf { store.window(checkNotNull(it)) != null }
            // Its private tabs do not show yet. It was taken by one that asked for none.
            val takers = store.windows.map { it.id }.filterTo(HashSet()) { it !in ids && it in unbound }
            val here = there ?: takers.singleOrNull()
            if (here != null && here != group.window) {
                note("a take at the start")
                check(here in unbound, "takes: that window has an id of its own")
            }
            group.window = here
            if (here == null) {
                group.maybe = takers.ifEmpty { null }
                group.isTaken = true
            }
        }
        for (group in early) {
            val here = tabs.entries.firstOrNull { (id, tab) -> tab.group === group && !tab.isClosed && store.windowID(id) != null }?.key?.let(store::windowID) ?: group.window
            // Gone before the read: what was opened in it goes on in the next one that asks for none.
            if (here != group.window) check(here in unbound && !isOwned(checkNotNull(group.window)), "takes: its own task is there")
            val with = (base + early).find { it !== group && it.window == here && it in groups } ?: continue
            for (tab in tabs.values) if (tab.group === group) tab.group = with
            groups -= group
        }
        for (window in store.windows) if (groups.none { it.window == window.id }) groups += Group(window.id)
        isIn = true
        for (tab in tabs.values) if (!tab.isPrivate) tab.isSeen = true
        change { }
    }

    private var isIn = false

    private fun <T> mine(vararg ids: TabID, work: () -> T): T {
        acting += ids
        try {
            return work()
        } finally {
            acting -= ids.toSet()
        }
    }

    private fun ends(ids: Collection<TabID>) {
        for (id in ids) tabs.getValue(id).isClosed = true
        engine -= ids.toSet()
        pairs.removeAll { pair -> pair.tabs.any { it in ids } }
    }

    private fun heard(store: TabStore, change: TabStoreChange) {
        if (store !== app.store) return
        change {
            val gone = change.windows.filter { it.after == null }
            val new = change.windows.filter { it.before == null }
            if (gone.size == 1 && new.size == 1) return@change taken(gone[0].id, new[0].id)
            for (window in new) if (current().none { it.window == window.id }) groups += Group(window.id)
            for (window in gone) went(store, window)
            // The last window of the store is emptied instead, and one that was closed before the read loses what was opened in it.
            for (window in change.windows) if (window.after != null) {
                val lost = window.before?.let { it.tabIDs + it.privateTabIDs }.orEmpty().filter { it !in acting && store.tabs[it] == null && tabs[it]?.isClosed == false }
                if (lost.isNotEmpty()) closed(window.id, lost)
            }
            for (tab in change.tabs) if (tab.opened && tab.id !in acting) {
                note("tabs come late")
                check(lock.isLocked, "private tabs show before the lock")
            } else if (tab.opened && tab.id !in tabs || tab.opened && tabs[tab.id]?.isClosed == true) {
                // Open again.
                tabs[tab.id] = Tab(false, groupOf(checkNotNull(store.windowID(tab.id))), isStored = false).also { it.home = tabs[tab.id]?.home }
            }
        }
    }

    /** Before the session is in, what is stored stands beside this. */
    private fun current() = if (app.isLoaded || isIn) groups else groups.filter { !it.isStored }
    private fun groupOf(window: WindowID) = current().firstOrNull { it.window == window } ?: Group(window).also(groups::add)

    private fun taken(from: WindowID, to: WindowID) {
        note("a take")
        say("${name(to)} takes ${name(from)}")
        check(to in unbound || claiming != null && isUnbound, "takes: that window has an id of its own")
        check(tasks.none { it.onScreen != to && it !== claiming && it.window == from }, "takes: its own task is there")
        val group = groupOf(from)
        // It had nothing by then.
        groups.removeAll { it.window == to && it !== group && tabs.values.none { tab -> tab.group === it } }
        group.window = to
        goesOn(from, setOf(to))
    }

    /** What may have been in [from] may be in one of [into] now. */
    private fun goesOn(from: WindowID, into: Set<WindowID>?) {
        for (group in groups) if (group.window == null) group.maybe = group.maybe?.let { if (from in it) into?.plus(it - from) else it }
    }

    /** The person closed [window]. Private tabs that nobody saw may have been in it. */
    private fun mayHaveClosed(window: WindowID) {
        val inIt = groups.filter { it.window == null && it.maybe?.contains(window) != false }
        val (taken, joined) = inIt.partition { it.isTaken }
        for (tab in tabs.values) if (tab.group in joined || taken.size == 1 && tab.group in taken) tab.lost()
        if (taken.size > 1) doubts += taken.toHashSet()
        for (group in inIt) group.maybe = group.maybe?.minus(window)
    }

    private fun onScreenIDs() = tasks.mapNotNullTo(HashSet()) { it.onScreen }.takeIf { claiming == null }

    private fun went(store: TabStore, window: WindowDelta) {
        val group = current().firstOrNull { it.window == window.id } ?: return
        val before = checkNotNull(window.before).let { it.tabIDs + it.privateTabIDs }
        val places = before.mapNotNull(store::windowID).toSet()
        val inside = tabs.filterValues { it.group === group && !it.isClosed }
        when {
            inside.isEmpty() -> {
                groups -= group
                // An empty one that joined another leaves its id free.
                if (!mayClose(window.id)) return goesOn(window.id, onScreenIDs())
                mayHaveClosed(window.id)
                overIDs += window.id
            }
            before.isNotEmpty() && places.isEmpty() || before.isEmpty() && mayClose(window.id) -> closed(window.id, before)
            else -> joined(group, places.firstOrNull())
        }
    }

    private fun closed(window: WindowID, shown: List<TabID>) {
        val group = groupOf(window)
        val finish = finished[window]
        say("${name(window)} is closed")
        note("a window closes")
        overIDs += window
        closedOnce += window
        if (finish == null) return check(false, "closes: nobody closed it")
        check(mayClose(window), "closes: its task is there, no other window is open, or it is too early")
        mayHaveClosed(window)
        val inside = tabs.filterValues { it.group === group && !it.isClosed }
        val unseen = inside.keys - shown.toSet()
        if (finish.isEarly) {
            check(shown.none { tabs.getValue(it).isStored }, "closes: stored tabs that nobody saw")
            ends(shown)
            // Where they are now nobody can see.
            if (app.store.window(window) == null) {
                group.window = null
                group.maybe = null
            }
            return
        }
        if (unseen.isNotEmpty()) note("a window closes with tabs nobody saw")
        if (inside.values.all { it.isPrivate }) note("a window of private tabs alone closes")
        ends(inside.keys)
    }

    private fun joined(group: Group, into: WindowID?) {
        note("a join")
        val window = checkNotNull(group.window)
        say("${name(window)} joins ${name(into)}")
        check(!isOwned(window), "joins: its own task is there")
        check(tasks.none { it !== claiming && it.window == null }, "joins: a task without a name may be its own")
        if (into == null) {
            // Which one it was nobody can see where there are more.
            val one = tasks.mapNotNull { it.onScreen }.singleOrNull()?.takeIf { claiming == null }
            goesOn(window, onScreenIDs())
            val with = groups.firstOrNull { it !== group && it.window == one && one != null } ?: return run {
                group.window = one
                group.maybe = onScreenIDs()
                group.isTaken = false
            }
            for (tab in tabs.values) if (tab.group === group) tab.group = with
            groups -= group
            return
        }
        check(claiming != null || tasks.any { it.onScreen == into }, "joins: into a window that is not on screen")
        goesOn(window, setOf(into))
        val with = groupOf(into)
        for (tab in tabs.values) if (tab.group === group) tab.group = with
        groups -= group
    }

    /** Does it, and holds what the store shows against the truth. */
    private fun change(work: () -> Unit) {
        work()
        val store = app.store
        // The last window of the store is emptied, and where nobody saw its tabs the store says nothing.
        if (isIn) for ((window, finish) in finished) if (!finish.isEarly && store.window(window)?.run { tabIDs.isEmpty() && privateTabIDs.isEmpty() } == true && mayClose(window)) {
            val unseen = tabs.values.filter { it.group.window == window && !it.isClosed }
            if (unseen.isNotEmpty() && files.rows().values.none { it.window == window }) closed(window, emptyList())
        }
        for (window in store.windows) for (id in window.tabIDs + window.privateTabIDs) {
            val tab = tabs[id]
            if (tab == null || tab.isClosed) return check(false, if (id in window.privateTabIDs) "a closed private tab shows" else "a closed tab shows") { name(id) }
            check(tab.isPrivate == (id in window.privateTabIDs), "a private tab is among the regular ones") { name(id) }
            tab.isSeen = true
            val group = tab.group
            if (group.window == null) {
                check(group.maybe?.contains(window.id) != false, "a tab is in another window") { "${name(id)} in ${name(window.id)}" }
                val with = groupOf(window.id)
                for (other in tabs.values) if (other.group === group) other.group = with
                groups -= group
                for (doubt in doubts) doubt -= group
            }
            check(tab.group.window == window.id, "a tab is in another window") { "${name(id)} in ${name(window.id)}, not in ${name(tab.group.window)}" }
        }
        for ((id, tab) in tabs) if (tab.isSeen && !tab.isClosed && store.windowID(id) == null) check(false, "a tab is lost") { name(id) }
        if (!isIn) return
        changes += 1
        for (window in store.windows) for (two in inOrder(window.privateTabIDs)) orders[two] = changes
        val private = tabs.filterValues { it.isPrivate && !it.isClosed }.mapValues { (_, tab) -> Place(tab, tab.group.windows) }
        moments += Moment(regular(store), addresses(store), private, pairs.map { it.tabs }.toSet(), closed(store), step)
        lately += private.keys
    }

    // MARK: The rules of docs/plan/03

    private fun isOwned(window: WindowID) = tasks.any { it.window == window } || isAsked(window)
    private fun isAsked(window: WindowID) = asked[window]?.let { now - it < 10.seconds } == true
    private fun hasOther(window: WindowID, isSure: Boolean = false) = claiming != null || tasks.any { task ->
        val other = task.window
        val speaks = !task.wasAway && (task.claimed != null || !task.isReused && (task.saved == null || task.saved == task.intent))
        val finish = finished[other]
        other != null && other != window && (finish == null || finish.isOff || other in overIDs || finish.isDoubtful && !isSure) && (speaks || !isSure)
    } || asked.keys.any { it != window && isAsked(it) }

    private fun mayClose(window: WindowID): Boolean {
        val finish = finished[window] ?: return false
        return !finish.isOff && !isOwned(window) && hasOther(window) && finish.since?.let { now - it >= 1.seconds } == true
    }

    /** What Plain could see now, if it looked. */
    private fun tick() {
        for ((window, finish) in finished) if (isOwned(window)) finish.since = null else if (finish.since == null) finish.since = now
        finished.filterKeys { !hasOther(it, isSure = true) }.values.forEach { it.isDoubtful = true }
        finished.filterKeys { !hasOther(it) }.values.forEach { it.isOff = true }
    }

    // MARK: What has to hold

    private suspend fun idle() {
        // Counted from the end of the last work of another thread, or a seed would be another story each time.
        var quiet = 0
        while (quiet < 30) {
            yield()
            quiet = if (sql.busy > 0 || sql.isStarting) 0 else quiet + 1
        }
    }

    private suspend fun look() {
        idle()
        change { }
        wrong?.let { throw Wrong(it) }
        if (!isIn || tasks.none { it.onScreen != null }) return
        for (window in app.store.windows) {
            if (window.tabIDs.isEmpty() && window.privateTabIDs.isEmpty()) continue
            check(isOwned(window.id) || window.id in app.withoutTask, "a window is out of reach") { name(window.id) }
        }
        if (app.isLoaded && tabs.values.any { it.isPrivate && !it.isSeen && !it.isClosed } && !lock.mayRestoreLate) note("late tabs wait for the lock")
    }

    private fun judge(left: Left, isPower: Boolean) {
        if (isPower) for (id in left.private.keys) check(id in lately, "a private tab closed before the last flush is there") { name(id) }
        val whys = (if (isPower) older + moments else moments).map { it to why(it, left, isPower) }
        val fits = whys.firstOrNull { it.second == null }
        if (fits != null) {
            if (fits.first !== moments.last()) note("an older moment")
            if (left.pairs.isNotEmpty()) note("a split comes back")
            // An older commit may name an older file.
            if (!isPower) for (two in orderOf(left)) check(two in orders || two.second to two.first !in firm, "private tabs change places") { "${name(two.first)} before ${name(two.second)}" }
            return say("that is the moment of step ${fits.first.step}" + if (left.rows.isEmpty()) "" else ", ${rows(left)}")
        }
        check(false, "a start is no moment of the person's: ${whys.last().second?.substringBefore(':')}") {
            whys.joinToString("\n") { (moment, why) -> "  step ${moment.step}: $why" } + "\n  there: ${left.regular.map { (window, ids) -> name(window) + ids.map(::name) }}, private " +
                left.private.map { (id, window) -> "${name(id)} in ${name(window)}" } + ", closed ${left.closed.map { it.map(::name) }}" +
                "\n  ${rows(left)}"
        }
    }

    private fun rows(left: Left) = "rows: ${left.rows.map { (id, row) -> "${name(id)} in ${name(row.window)}, file ${row.file}" }}, files ${disk.files.map { (number, file) -> "$number${file.tabs.map { name(it.id) }}" }}"

    /** Why the start is not [moment]; null: it is. */
    private fun why(moment: Moment, left: Left, isPower: Boolean): String? {
        if (moment.regular != left.regular) return "the regular tabs differ: ${moment.regular.map { (window, ids) -> name(window) + ids.map(::name) }}"
        if (moment.closed != left.closed) return "the closed tabs differ: ${moment.closed.map { it.map(::name) }}"
        if (moment.addresses != left.addresses) return "a regular tab shows another page"
        for ((id, window) in left.private) {
            val place = moment.private[id] ?: return "a private tab is there: ${name(id)}"
            if (place.windows?.contains(window) == false) return "a private tab is in another window: ${name(id)} in ${name(window)}, not in ${place.windows.map(::name)}"
            if (left.pages[id] !in place.tab.pages) return "a private tab shows another page: ${name(id)} ${left.pages[id]}, not ${place.tab.pages}"
        }
        fun Tab.isKept() = if (isPower) isSynced else isSafe
        val missing = moment.private.filter { (id, place) -> id !in left.private && place.tab.isKept() && tabs[id]?.isKept() == true }.keys
        for (id in missing) if (doubts.none { tabs.getValue(id).group in it }) return "a private tab is missing: ${name(id)}"
        if (missing.isNotEmpty()) note("one of two windows closed")
        for (doubt in doubts) if (missing.mapTo(HashSet()) { tabs.getValue(it).group }.count { it in doubt } > 1) return "a private tab is missing: of two windows, and one closed"
        for (side in left.pairs) if (side !in moment.pairs && side !in loose) return "two tabs are side by side: ${side.map(::name)}"
        for (side in pairs) if ((if (isPower) side.isSynced else side.isSafe) && side.tabs in moment.pairs && side.tabs !in left.pairs && side.tabs.all { it in left.private }) return "a split is gone: ${side.tabs.map(::name)}"
        return null
    }

    /** Everything works from now on: all that is open shows, what the person closed is closed, and the disk has nothing else. */
    private suspend fun settle() {
        say("all works")
        isCalm = true
        sql.isDown = false
        disk.isLocked = false
        disk.refused.clear()
        while (held.isNotEmpty()) { held.removeAt(0).second.complete(true); idle() }
        // Android forgets the tasks that never came back.
        tasks.removeAll { it.onScreen == null }
        looks()
        if (tasks.isEmpty()) claim(newTask(null), saved = null)
        repeat(3) {
            lock.appLeft()
            app.load()
            now += 1.seconds
            looks()
            look()
        }
        for (window in finished.keys.toList()) if (mayClose(window) && !finished.getValue(window).isDoubtful) check(app.store.window(window).let { it == null || it.tabIDs.isEmpty() && it.privateTabIDs.isEmpty() || finished.getValue(window).isEarly }, "a closed window stays") { name(window) }
        for ((id, tab) in tabs) if (!tab.isClosed && !tab.isSeen && tab.isSafe && doubts.none { tab.group in it }) check(false, "in the end a tab does not show") { name(id) }
        wrong?.let { throw Wrong(it) }
        repeat(2) {
            flush()
            idle()
            while (app.store.windows.isEmpty()) yield()
        }
        app.flush()
        idle()
        val open = tabs.filterValues { it.isPrivate && it.isSeen && !it.isClosed && it.pages.isNotEmpty() }.keys
        files(tabs.filterValues { it.isClosed }.keys, isWhole = true)
        val files = disk.files.values.flatMap { file -> file.tabs.map { it.id } }
        check(files.toSet() == open && files.size == open.size, "in the end the files hold something else") { "more ${(files - open).map(::name)}, less ${(open - files).map(::name)}" }
        for (id in open) tabs.getValue(id).run { isSafe = true; isSynced = true }
        moments.subList(0, moments.size - 1).clear()
        die()
    }

    private fun job(work: suspend () -> Unit): Job = scope.launch { work() }

    private fun check(holds: Boolean, what: String, detail: () -> String = { "" }) {
        if (holds || wrong != null) return
        wrong = what
        story += "WRONG: $what ${detail()}"
        story += app.store.windows.map { "${name(it.id)} ${(it.tabIDs + it.privateTabIDs).map(::name)}" }
    }

    private fun newID(kind: String) = UUID(random.nextLong(), random.nextLong()).also { names[it] = "$kind${names.size}" }
    private fun name(id: UUID?) = if (id == null) "none" else names.getOrPut(id) { "?${names.size}" }
    private fun note(what: String) = seen.merge(what, 1, Int::plus)
    private fun say(line: String) { if (wrong == null) story += line }
}

package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable.Task
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.storage.PrivateFile.Step
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Windows without a task, closed windows and the tasks' ids, across the death of the process (docs/plan/04, D8; docs/plan/03, 2.3 item 7). */
class StoredWindowsTests {

    private suspend fun AppDatabase.taskText() = rows { db -> db.texts("SELECT value FROM setting WHERE key = 'androidWindowTasks'").singleOrNull() }

    /** Two windows in the tasks 1 and 2, each with two tabs, written. */
    private class Two(val process: AppProcess, val a: WindowID, val b: WindowID, val inA: List<TabID>, val inB: List<TabID>)

    private suspend fun CoroutineScope.two(database: AppDatabase, file: PrivateFile = PrivateFile()): Two {
        val process = AppProcess(this, database, file = file)
        val a = process.claim(1)
        val b = process.claim(2, isNewWindow = true)
        process.app.load()
        fun open(window: WindowID, name: String) = List(2) { process.store.open(page("$name$it"), window = window) }
        val two = Two(process, a, b, open(a, "a"), open(b, "b"))
        process.app.flush()
        return two
    }

    /** The case that lost tabs on paper: 25 closed batches is all there is room for, so nothing may depend on them. */
    @ParameterizedTest @ValueSource(booleans = [true, false])
    fun aMissingWindowKeepsItsTabsThrough26ClosesAndADeath(comesBack: Boolean) = withTabs { database ->
        val two = two(database)
        val process = two.process
        process.lose(2, two.b)
        assertEquals(setOf(two.b), process.app.withoutTask)
        repeat(26) { process.store.close(process.store.open(page("closed$it"), window = two.a)) }
        process.app.flush()
        process.end()
        assertEquals(listOf(two.b.iosText), database.marks())

        val next = AppProcess(this, database)
        next.tasks = if (comesBack) listOf(Task(1), Task(2, two.b)) else listOf(Task(1))
        next.claim(1, saved = two.a)
        next.app.load()
        if (comesBack) next.claim(2, saved = two.b)
        next.app.flush()
        assertEquals((two.inA + two.inB).sorted(), next.openTabs().sorted(), "every tab, once")
        val windows = database.session().windows.associate { it.id to it.tabIDs }
        val expected = if (comesBack) mapOf(two.a to two.inA, two.b to two.inB) else mapOf(two.a to two.inA + two.inB)
        assertEquals(expected, windows)
        assertEquals(emptyList<String>(), database.marks())
        assertEquals(25, database.session().recentlyClosed.size)
    }

    @Test fun aWindowWithoutATaskIsClaimedFromTheListOfWindows() = withTabs { database ->
        val two = two(database)
        two.process.lose(2, two.b)
        two.process.app.flush()
        assertTrue(database.session().windows.single { it.id == two.b }.isWithoutTask)
        two.process.app.launching(two.b)
        assertEquals(two.b, two.process.claim(7, saved = two.b, intent = two.b))
        two.process.app.flush()
        assertEquals(emptyList<String>(), database.marks())
        assertEquals(two.inB, database.session().windows.single { it.id == two.b }.tabIDs)
        assertEquals(7, database.session().windows.single { it.id == two.b }.task)
    }

    @Test fun aProvenCloseIsOneBatch() = withTabs { database ->
        val two = two(database)
        val private = two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.close(2, two.b)
        two.process.app.flush()
        val saved = database.session()
        assertEquals(listOf(two.a), saved.windows.map { it.id })
        assertEquals(listOf(two.inB), saved.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
        assertFalse(private in two.process.store.tabs)
        assertTrue(database.kept(two.process.file).isEmpty())
    }

    /** A file is on its way, and its window goes on under another id meanwhile: the rows name that one. */
    @Test fun aFileOnItsWayFindsAWindowThatWentOn() = withTabs { database ->
        val process = AppProcess(this, database)
        val window = process.claim(1)
        process.app.load()
        val private = process.store.open(page("private"), window = window, isPrivate = true)
        val (begun, ended) = List(2) { CompletableDeferred<Unit>() }
        process.file.before = { step -> if (step == Step.Write && begun.complete(Unit)) ended.await() }
        process.app.savePrivateTabs()
        begun.await()
        process.lose(1, window)
        val next = process.claim(2)
        assertTrue(next != window)
        ended.complete(Unit)
        process.app.flush()
        assertEquals(mapOf(next to listOf(private)), database.kept(process.file))
    }

    /** A save names a new file, and the old one goes only after that is on the disk. */
    @Test fun aDeathDuringASaveHasTheOldTabsOrTheNewOnes() = withTabFile { database, folder ->
        val process = AppProcess(this, database)
        val window = process.claim(1)
        process.app.load()
        val old = process.store.open(page("old"), window = window, isPrivate = true)
        process.app.savePrivateTabs()
        process.app.flush()
        val new = process.store.open(page("new"), window = window, isPrivate = true)
        val deaths = deathsIn(database, folder, process.file) {
            process.app.savePrivateTabs()
            process.app.flush()
        }
        val seen = HashSet<Map<WindowID, List<TabID>>>()
        for ((left, file) in deaths) {
            seen += left.kept(file)
            left.end()
        }
        assertEquals(setOf(mapOf(window to listOf(old)), mapOf(window to listOf(old, new))), seen)
        assertEquals(1, process.file.files.size)
    }

    /** A private tab that came back while a file was made without it keeps the file it is in. */
    @Test fun aTabThatComesBackDuringASaveKeepsItsRow() = withTabs { database ->
        val first = AppProcess(this, database)
        val window = first.claim(1)
        first.app.load()
        val old = first.store.open(page("old"), window = window, isPrivate = true)
        first.app.savePrivateTabs()
        first.app.flush()
        first.end()
        val next = AppProcess(this, database, file = first.file)
        next.file.isLocked = true
        next.claim(1, saved = window)
        next.app.load()
        next.file.isLocked = false
        val new = next.store.open(page("new"), window = window, isPrivate = true)
        val (begun, ended) = List(2) { CompletableDeferred<Unit>() }
        next.file.before = { step -> if (step == Step.Write && begun.complete(Unit)) ended.await() }
        next.app.savePrivateTabs()
        begun.await()
        next.app.load()
        ended.complete(Unit)
        next.app.flush()
        assertEquals(mapOf(window to setOf(old, new)), database.kept(next.file).mapValues { it.value.toSet() })
        assertEquals(1, next.file.files.size)
    }

    /** Closed with a saved id before the session could be read: what was opened in it since closes, and nobody has seen the stored tabs. */
    @Test fun aWindowClosedBeforeTheReadClosesOnlyItsOwnTabs() = withTabs { database ->
        val two = two(database)
        val private = two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        database.makeUnreadable()
        val next = AppProcess(this, database, file = two.process.file)
        next.claim(1, saved = two.a)
        next.claim(2, saved = two.b)
        next.app.load()
        val own = next.store.open(page("own"), window = two.b)
        val ownPrivate = next.store.open(page("own"), window = two.b, isPrivate = true)
        next.close(2, two.b)
        database.makeReadable()
        next.app.load()
        next.app.flush()
        val saved = database.session()
        assertEquals(mapOf(two.a to two.inA, two.b to two.inB), saved.windows.associate { it.id to it.tabIDs })
        assertEquals(listOf(listOf(own)), saved.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
        assertEquals(setOf(two.b), next.app.withoutTask)
        assertTrue(ownPrivate !in next.store.tabs)
        assertEquals(listOf(private), next.store.window(two.b)?.privateTabIDs)
        assertEquals(mapOf(two.b to listOf(private)), database.kept(next.file))
    }

    /** The same window, opened again before that close was due, and closed once more: now the person has seen its tabs. */
    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun aWindowSeenSinceTheReadClosesWhole(isFileLate: Boolean) = withTabs { database ->
        val two = two(database)
        two.process.end()
        database.makeUnreadable()
        val next = AppProcess(this, database)
        next.file.isLocked = isFileLate
        next.claim(1, saved = two.a)
        next.claim(2, saved = two.b)
        next.app.load()
        val own = next.store.open(page("own"), window = two.b)
        next.tasks = listOf(Task(1))
        next.app.destroyed(two.b, isFinishing = true, byApp = false)
        database.makeReadable()
        next.app.load()
        next.claim(2, saved = two.b)
        next.close(2, two.b)
        next.file.isLocked = false
        next.app.flush()
        val saved = database.session()
        assertEquals(listOf(two.a), saved.windows.map { it.id })
        assertEquals(listOf(two.inB + own), saved.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
    }

    /** No key and no file is needed for a close. It is on the disk before the writer's delay is over, and also while a save hangs at the Keystore. */
    @Test fun aCloseWaitsForNoFile() = onMain {
        val database = AppDatabase.inMemory({ TabSessionWriter(it, pause = { awaitCancellation() }) })
        val two = two(database)
        val process = two.process
        val _ = process.store.open(page("private"), window = two.b, isPrivate = true)
        process.app.savePrivateTabs()
        process.app.flush()
        process.file.isFull = true
        process.file.isLocked = true
        val gate = CompletableDeferred<Unit>()
        process.file.before = { step -> if (step == Step.Write) gate.await() }
        val _ = process.store.open(page("another"), window = two.a, isPrivate = true)
        process.app.savePrivateTabs()
        process.close(2, two.b)
        val isThere = withTimeoutOrNull(30.seconds) { while (database.rows(::readPrivateRows).isNotEmpty()) yield() }
        assertTrue(isThere != null, "it never happened")
        assertEquals(listOf(two.a), database.session().windows.map { it.id })
        gate.complete(Unit)
        // As `PrivateTabsKeeper` does.
        process.app.privateTabsChanged()
        process.app.look()
        process.app.flush()
        assertEquals(0, process.file.files.size)
        database.end()
    }

    /** A save hangs at the Keystore, and the writer's delay is not over: Close All is on the disk all the same. */
    @Test fun closeAllWaitsForNoFile() = onMain {
        val database = AppDatabase.inMemory({ TabSessionWriter(it, pause = { awaitCancellation() }) })
        val two = two(database)
        val app = two.process.app
        val _ = two.process.store.open(page("private"), window = two.a, isPrivate = true)
        app.savePrivateTabs()
        app.flush()
        val gate = CompletableDeferred<Unit>()
        two.process.file.before = { step -> if (step == Step.Write) gate.await() }
        val _ = two.process.store.open(page("another"), window = two.a, isPrivate = true)
        app.savePrivateTabs()
        app.closeAllPrivateTabs(two.a)
        val isThere = withTimeoutOrNull(30.seconds) { while (database.rows(::readPrivateRows).isNotEmpty()) yield() }
        assertTrue(isThere != null, "it never happened")
        gate.complete(Unit)
        app.flush()
        assertEquals(0, two.process.file.files.size)
        database.end()
    }

    /** Close All before the session is read means the stored ones too. */
    @Test fun closeAllBeforeTheReadTakesTheStoredOnes() = withTabs { database ->
        val two = two(database)
        val _ = two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file)
        next.app.closeAllPrivateTabs(next.claim(1, saved = two.a))
        next.app.load()
        assertEquals(emptyList<TabID>(), next.store.windows.flatMap { it.privateTabIDs })
        next.app.flush()
        assertEquals(0, next.file.files.size)
    }

    /** The process ended before the file was made anew without a closed tab: the next start does it. */
    @Test fun aClosedTabLeavesTheFileAtTheNextStart() = withTabs { database ->
        val two = two(database)
        val (stays, goes) = List(2) { two.process.store.open(page("private$it"), window = two.a, isPrivate = true) }
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.file.isFull = true
        two.process.store.close(goes)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file.copy())
        val _ = next.claim(1, saved = two.a)
        next.app.load()
        next.app.flush()
        assertEquals(listOf(stays), next.file.files.values.single().tabs.map { it.id })
    }

    /** A link opened a private tab, and Android delivers it again before the stored tabs are read, or while their file does not open. It is one tab, where it opened now. */
    @ParameterizedTest @ValueSource(booleans = [true, false])
    fun aLinkThatComesAgainIsOneTab(isBeforeTheRead: Boolean) = withTabs { database ->
        val two = two(database)
        val (tab, other) = List(2) { two.process.store.open(page("stored$it"), window = two.a, isPrivate = true) }
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        for (end in listOf("stays", "closes", "is a regular one")) {
            val next = AppProcess(this, database.also { it.tabs.flush() }, file = two.process.file.copy())
            val rows = database.rows(::readPrivateRows)
            val _ = next.claim(1, saved = two.a)
            val _ = next.claim(2, saved = two.b)
            next.file.isLocked = true
            if (!isBeforeTheRead) next.app.load()
            next.store.open(page("now"), window = two.b, isPrivate = end != "is a regular one", id = tab)
            if (end == "closes") next.store.close(tab)
            next.app.load()
            next.app.savePrivateTabs()
            next.app.flush()
            assertEquals(if (end == "stays") two.b else null, database.rows(::readPrivateRows)[tab]?.window, "$end, while no file opens")
            next.file.isLocked = false
            next.app.load()
            next.app.flush()
            assertEquals(if (end == "stays") listOf(tab) else emptyList(), next.store.window(two.b)?.privateTabIDs, end)
            assertEquals(listOf(other), next.store.window(two.a)?.privateTabIDs, end)
            if (end == "stays") assertEquals(page("now"), next.store.tabs[tab]?.url)
            assertEquals(if (end == "stays") setOf(tab, other) else setOf(other), next.file.files.values.single().tabs.map { it.id }.toSet(), end)
            // As it was, for the next one.
            next.store.close(tab)
            next.app.flush()
            next.end()
            database.writer.write { writePrivateRows(rows, readPrivateRows(it), it) }
        }
    }

    /** Half of a split came again by a link, in another window. Once the file opens the other half is alone, where it was. */
    @Test fun halfOfASplitThatMovedAwayLeavesTheOther() = withTabs { database ->
        val two = two(database)
        val (tab, other) = List(2) { two.process.store.open(page("stored$it"), window = two.a, isPrivate = true) }
        val _ = two.process.store.pair(tab, other, 0, two.a, show = false)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file.copy())
        val _ = next.claim(1, saved = two.a)
        val _ = next.claim(2, saved = two.b)
        next.file.isLocked = true
        next.app.load()
        next.store.open(page("now"), window = two.b, isPrivate = true, id = tab)
        next.app.look()
        next.app.flush()
        next.end()
        // The next start: the file holds both and their split, the rows say two windows.
        val last = AppProcess(this, database, file = next.file.copy().also { it.isLocked = false })
        val _ = last.claim(1, saved = two.a)
        val _ = last.claim(2, saved = two.b)
        last.app.load()
        assertEquals(listOf(other) to listOf(tab), last.store.window(two.a)?.privateTabIDs to last.store.window(two.b)?.privateTabIDs)
        assertEquals(emptyList<Any>(), last.store.windows.flatMap { it.splits })
    }

    /** The app starts with the two windows, and what the last process left. */
    private suspend fun CoroutineScope.again(database: AppDatabase, two: Two, file: PrivateFile, load: Boolean = true) = AppProcess(this, database, file = file.copy()).also {
        val _ = it.claim(1, saved = two.a)
        val _ = it.claim(2, saved = two.b)
        if (load) it.app.load()
    }

    /** A private tab that is stored, alone in its file. */
    private suspend fun stored(two: Two, window: WindowID, state: TabRestorationState? = null): TabID {
        two.process.app.privateTabs?.stateNow = { state }
        val tab = two.process.store.open(page("stored"), window = window, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        return tab
    }

    /** Three files do not open, and the tab of the newest closes with its window or opens again by its link. Then two are aside, and none has to go. */
    @ParameterizedTest @ValueSource(booleans = [true, false])
    fun aFileThatNobodyWaitsForIsNotAside(closes: Boolean) = withTabs { database ->
        val two = two(database)
        val tabs = arrayListOf(stored(two, two.a))
        var file = two.process.file
        for (window in listOf(two.a, two.b)) {
            file.refused += file.files.keys
            val next = again(database, two, file)
            tabs += next.store.open(page("next"), window = window, isPrivate = true)
            next.app.savePrivateTabs()
            next.app.flush()
            next.end()
            file = next.file
        }
        file.refused += file.files.keys
        assertEquals(3, file.refused.size)
        val last = again(database, two, file)
        if (closes) last.close(2, two.b) else last.store.open(page("now"), window = two.b, isPrivate = true, id = tabs[2])
        val _ = last.store.open(page("new"), window = two.a, isPrivate = true)
        last.app.savePrivateTabs()
        last.app.flush()
        assertTrue(database.rows(::readPrivateRows).keys.containsAll(tabs.take(2)), "a tab of the oldest file is gone")
    }

    /** A tab that came back is closed, and its link opens a new one under its id before anything is written. Nothing of the closed one belongs to it. */
    @Test fun aClosedTabLeavesNothingToItsLink() = withTabs { database ->
        val two = two(database)
        val tab = stored(two, two.a, TabRestorationState(page("stored"), "stored"))
        val next = again(database, two, two.process.file)
        next.file.isFull = true
        next.store.close(tab)
        next.store.open(page("now"), window = two.b, isPrivate = true, id = tab)
        assertNull(next.app.privateTabs?.takeState(tab), "the pages of the closed one")
        next.app.flush()
        assertEquals(emptyMap<TabID, PrivateRow>(), database.rows(::readPrivateRows), "the row names the file of the closed one")
        assertEquals(emptySet<Int>(), next.file.files.keys)
    }

    /** The same while the file of the closed one is being written. */
    @Test fun aTabClosedDuringItsSaveLeavesNothingToItsLink() = withTabs { database ->
        val process = AppProcess(this, database)
        val window = process.claim(1)
        process.app.load()
        val tab = process.store.open(page("a"), window = window, isPrivate = true)
        var writes = 0
        process.file.before = { step ->
            if (step == PrivateFile.Step.Write && writes++ == 0) {
                process.store.close(tab)
                process.store.open(page("now"), window = window, isPrivate = true, id = tab)
                process.file.isFull = false
            } else if (step == PrivateFile.Step.Write) throw IOException("full")
        }
        process.app.savePrivateTabs()
        process.app.flush()
        assertTrue(writes > 1, "what the file has is not what is open")
        assertEquals(emptyMap<TabID, PrivateRow>(), database.rows(::readPrivateRows))
        assertEquals(emptySet<Int>(), process.file.files.keys)
    }

    /** On a full disk nothing new is written, and what nobody needs goes all the same. */
    @ParameterizedTest @ValueSource(strings = ["it closes", "all close, and it is not seen", "it is a regular one now"])
    fun aFullDiskKeepsNoFileOfClosedTabs(how: String) = withTabs { database ->
        val two = two(database)
        val tab = stored(two, two.a)
        if (how != "it closes") two.process.file.refused += two.process.file.files.keys
        val next = again(database, two, two.process.file)
        next.app.flush()
        next.file.isFull = true
        val _ = next.store.open(page("new"), window = two.b, isPrivate = true)
        when (how) {
            "it closes" -> next.store.close(tab)
            "it is a regular one now" -> next.store.open(page("now"), window = two.a, id = tab)
            else -> next.app.closeAllPrivateTabs(two.a)
        }
        next.app.savePrivateTabs()
        next.app.flush()
        assertEquals(emptySet<Int>(), next.file.files.keys)
    }

    /** A tab closes while the row that names its file is being written. The disk is full after that. */
    @Test fun aTabClosedWhileItsRowIsWrittenTakesItsFile() = withTabs { database ->
        val process = AppProcess(this, database)
        val window = process.claim(1)
        process.app.load()
        process.app.flush()
        val (holds, goOn) = List(2) { CountDownLatch(1) }
        val holding = launch(Dispatchers.IO) { database.writer.write { holds.countDown(); goOn.await() } }
        try {
            while (holds.count > 0) yield()
            val tab = process.store.open(page("a"), window = window, isPrivate = true)
            process.app.savePrivateTabs()
            while (process.file.files.isEmpty()) yield()
            repeat(20) { yield() }
            process.file.isFull = true
            process.store.close(tab)
            val _ = process.store.open(page("b"), window = window, isPrivate = true)
        } finally {
            goOn.countDown()
        }
        holding.join()
        process.app.savePrivateTabs()
        process.app.flush()
        assertEquals(emptySet<Int>(), process.file.files.keys)
    }

    /** The file could not be asked at the start. Asked later, its key is gone: so are its rows, and it. */
    @Test fun aFileFoundLostLaterGoes() = withTabs { database ->
        val two = two(database)
        val _ = stored(two, two.a)
        val next = again(database, two, two.process.file, load = false)
        next.file.isLocked = true
        next.app.load()
        next.app.flush()
        next.file.lost += next.file.files.keys
        next.app.load()
        next.app.flush()
        assertEquals(emptyMap<TabID, PrivateRow>(), database.rows(::readPrivateRows))
        assertEquals(emptySet<Int>(), next.file.files.keys)
    }

    /** The session could not be read at first. The private tabs that come with it later are those of the start: the lock closes before them. */
    @Test fun aReadThatFailedIsNoStartForPrivateTabs() = withTabs { database ->
        val two = two(database)
        val tab = stored(two, two.a)
        val next = AppProcess(this, database, file = two.process.file.copy())
        val late = ArrayList<Boolean>()
        next.app.restorePrivate = { isLate, restore ->
            late += isLate
            restore()
            true
        }
        next.askStart = { throw IOException("not now") }
        next.app.load()
        next.askStart = { THIS_START }
        next.app.load()
        assertEquals(listOf(false), late)
        assertEquals(two.a, next.store.windowID(tab))
    }

    /** The row names a window that the session does not have. Its tabs get that window, and do not come among those of another. */
    @Test fun aWindowThatOnlyARowNamesIsThere() = withTabs { database ->
        val two = two(database)
        val tab = stored(two, two.b)
        database.writer.write { it.execute("DELETE FROM tabWindow WHERE id = ?", arguments(two.b.iosText)) }
        val next = AppProcess(this, database, file = two.process.file.copy())
        next.app.load()
        assertEquals(two.b, next.store.windowID(tab))
    }

    /** A file lies there that no row names, and a loss of power may give it its rows back. No other is written in its place. */
    @Test fun aFileThatLiesThereKeepsItsNumber() = withTabs { database ->
        val process = AppProcess(this, database)
        val left = KeptPrivateTabs(emptyList())
        process.file.files[1] = left
        process.file.before = { if (it == PrivateFile.Step.Delete) throw IOException("not now") }
        val window = process.claim(1)
        process.app.load()
        val _ = process.store.open(page("a"), window = window, isPrivate = true)
        process.app.savePrivateTabs()
        process.app.flush()
        assertEquals(setOf(1, 2), process.file.files.keys)
        assertSame(left, process.file.files[1])
    }

    /** Files are being deleted as a window closes whose tabs nobody has seen: theirs goes too. */
    @Test fun aCloseDuringADeleteTakesItsFile() = withTabs { database ->
        val two = two(database)
        val _ = two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file.copy())
        next.file.files[9] = KeptPrivateTabs(emptyList())
        next.file.isLocked = true
        val (reached, goOn) = List(2) { CompletableDeferred<Unit>() }
        next.file.before = { step ->
            if (step == PrivateFile.Step.Delete) {
                reached.complete(Unit)
                goOn.await()
            }
        }
        val _ = next.claim(1, saved = two.a)
        val _ = next.claim(2, saved = two.b)
        next.app.load()
        reached.await()
        next.close(2, two.b)
        goOn.complete(Unit)
        next.app.flush()
        assertEquals(emptySet<Int>(), next.file.files.keys)
    }

    /** The other window is that of a task whose Activity has not come, so the store has only this one and keeps it, empty. The next one takes its place. */
    @Test fun theStoresOnlyWindowClosesAndLeavesNoneBehind() = withTabs { database ->
        val process = AppProcess(this, database)
        val window = process.claim(1)
        process.app.load()
        val tab = process.store.open(page("a"), window = window)
        process.tasks = process.tasks + Task(2, UUID.randomUUID())
        process.close(1, window)
        assertEquals(emptyList<TabID>(), process.openTabs())
        val next = process.claim(3)
        assertEquals(listOf(next), process.store.windows.map { it.id })
        assertEquals(listOf(tab), process.store.reopenLastClosed())
        assertEquals(next, process.store.windowID(tab))
    }

    // MARK: A death at every step of D8's table

    private suspend fun CoroutineScope.afterDeath(database: AppDatabase, file: PrivateFile, body: suspend (AppProcess) -> Unit) = try {
        val process = AppProcess(this, database, file = file)
        body(process)
        process.end()
    } finally {
        database.end()
    }

    /** Rows 1 and 2: the mark goes on, and off. */
    @Test fun aDeathAroundTheMarkLosesNoTab() = withTabFile { database, folder ->
        val two = two(database)
        val all = (two.inA + two.inB).sorted()
        two.process.tasks = listOf(Task(1))
        two.process.app.destroyed(two.b, isFinishing = false, byApp = false)
        val on = deathsIn(database, folder, two.process.file, "on") { two.process.app.flush() }
        two.process.claim(2, saved = two.b)
        val off = deathsIn(database, folder, two.process.file, "off") { two.process.app.flush() }
        val seen = HashSet<Int>()
        for ((left, file) in on + off) afterDeath(left, file) { process ->
            seen += left.marks().size
            process.claim(1, saved = two.a)
            process.app.load()
            process.app.flush()
            assertEquals(all, process.openTabs().sorted())
            assertEquals(emptyList<String>(), left.marks(), "a mark on a window that joined, or never went, is gone")
        }
        assertEquals(setOf(0, 1), seen)
    }

    private suspend fun deathsIn(database: AppDatabase, folder: File, file: PrivateFile, name: String = "deaths", body: suspend () -> Unit) =
        database.deaths(folder.resolve(name).also { it.mkdirs() }, folder.resolve("a"), { file.copy() }, body).map { (path, private) -> AppDatabase.open(path) to private }

    /** Row 3: no task is named for the window, and its tabs join the first one claimed, all in one step. */
    @Test fun aDeathWhileTabsJoinAnotherWindowLosesNoneAndDoublesNone() = withTabFile { database, folder ->
        val two = two(database)
        val private = two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file)
        next.app.flush()
        val deaths = deathsIn(database, folder, next.file) {
            next.claim(1, saved = two.a)
            next.app.flush()
        }
        assertEquals(setOf(two.a), database.kept(next.file).keys)
        val steps = HashSet<Boolean>()
        for ((left, file) in deaths) afterDeath(left, file) { process ->
            val hasJoined = left.session().windows.size == 1
            steps += hasJoined
            assertEquals(mapOf((if (hasJoined) two.a else two.b) to listOf(private)), left.kept(file))
            process.claim(1, saved = two.a)
            process.app.flush()
            assertEquals((two.inA + two.inB + private).sorted(), process.openTabs().sorted())
            assertEquals(listOf(two.a), left.session().windows.map { it.id })
        }
        assertEquals(setOf(false, true), steps)
    }

    /** Row 4: the window becomes one batch, and its private tabs are gone in the same step. */
    @Test fun aDeathDuringAProvenCloseLeavesItWholeOrClosed() = withTabFile { database, folder ->
        val two = two(database)
        two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        val deaths = deathsIn(database, folder, two.process.file) {
            two.process.close(2, two.b)
            two.process.app.flush()
        }
        val steps = HashSet<Boolean>()
        for ((left, file) in deaths) afterDeath(left, file) { process ->
            val saved = left.session()
            val isClosed = saved.windows.none { it.id == two.b }
            steps += isClosed
            assertEquals(!isClosed, two.b in left.kept(file))
            val batches = saved.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } }
            assertEquals(if (isClosed) listOf(two.inB) else emptyList(), batches)
            process.claim(1, saved = two.a)
            process.app.load()
            process.app.flush()
            assertEquals(if (isClosed) two.inA else two.inA + two.inB, process.store.tabs(two.a).map { it.id })
            assertEquals(if (isClosed) listOf(two.inB) else emptyList(), left.session().recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
        }
        assertEquals(setOf(false, true), steps)
    }

    // MARK: Marks

    @Test fun aMarkWhoseWindowIsGoneGoesOnceTheSessionIsRead() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val lost = UUID.randomUUID()
        database.writer.write { it.execute("INSERT INTO androidWindowWithoutTask VALUES (?)", arguments(lost.iosText)) }
        val next = AppProcess(this, database)
        next.claim(1, saved = two.a)
        next.tasks = next.tasks + Task(2, two.b)
        next.app.flush()
        assertFalse(lost.iosText in database.marks())
    }

    @Test fun aMarkStaysWhileTheSessionIsUnread() = withTabs { database ->
        val two = two(database)
        two.process.lose(2, two.b)
        two.process.app.flush()
        two.process.end()
        database.makeUnreadable()
        val next = AppProcess(this, database)
        next.claim(1, saved = two.a)
        next.app.flush()
        database.tabs.flush()
        assertEquals(listOf(two.b.iosText), database.marks())
    }

    /** The session cannot be read, or the private file: private tabs show once both are in, each in its window, and the file is not touched before. */
    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun privateTabsFindTheirWindowsOnceBothAreRead(isSessionLate: Boolean) = withTabs { database ->
        val two = two(database)
        val (inA, inB) = listOf(two.a, two.b).map { two.process.store.open(page("private"), window = it, isPrivate = true) }
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val lost = UUID.randomUUID()
        database.writer.write { it.execute("INSERT INTO androidWindowWithoutTask VALUES (?)", arguments(lost.iosText)) }
        if (isSessionLate) database.makeUnreadable()
        val next = AppProcess(this, database, file = two.process.file)
        next.file.isLocked = !isSessionLate
        next.tasks = listOf(Task(1), Task(2, two.b))
        // The launcher's task without its state: it gets the first window under an id of its own.
        val window = next.claim(1)
        val own = next.store.open(page("own"), window = window, isPrivate = true)
        next.app.savePrivateTabs()
        next.app.load()
        assertEquals(setOf(listOf(inA), listOf(inB)), database.kept(next.file).values.toSet())
        assertEquals(listOf(own), next.store.windows.flatMap { it.privateTabIDs })
        if (isSessionLate) database.makeReadable() else next.file.isLocked = false
        next.app.flush()
        val expected = mapOf(window to listOf(own, inA), two.b to listOf(inB))
        assertEquals(expected, next.store.windows.associate { it.id to it.privateTabIDs })
        assertEquals(expected, database.kept(next.file))
        assertFalse(lost.iosText in database.marks(), "the mark of a window that neither has is gone")
        assertEquals(two.inA, database.session().windows.single { it.id == window }.tabIDs)
    }

    /** Read before any window came. Then the second stored window goes on under another id, before the private file is in or after it. */
    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun privateTabsFollowAWindowThatIsTaken(isFileLate: Boolean) = withTabs { database ->
        val two = two(database)
        val private = two.process.store.open(page("private"), window = two.b, isPrivate = true)
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file)
        next.file.isLocked = isFileLate
        next.app.load()
        next.tasks = listOf(Task(1, two.a), Task(2))
        val window = next.claim(2)
        next.claim(1, saved = two.a)
        next.file.isLocked = false
        next.app.flush()
        assertEquals(mapOf(two.a to two.inA, window to two.inB + private), next.store.windows.associate { it.id to it.tabIDs + it.privateTabIDs })
        assertEquals(mapOf(window to listOf(private)), database.kept(next.file), "a start after this finds them together")
    }

    /** A file that could not be written is written at the next look, and one that was read is not read again. */
    @Test fun thePrivateFileIsReadOnceAndWrittenUntilItIsThere() = withTabs { database ->
        val two = two(database)
        val process = two.process
        val private = process.store.open(page("private"), window = two.b, isPrivate = true)
        process.app.savePrivateTabs()
        process.app.flush()
        process.store.close(private)
        process.file.isFull = true
        process.app.savePrivateTabs()
        process.app.load()
        assertTrue(private !in process.store.tabs)
        process.file.isFull = false
        process.app.look()
        process.app.flush()
        assertEquals(emptyMap<Any, Any>(), database.kept(process.file))
    }

    /** A window closed before the private file was read closes with its private tabs, also if the process ends at any point of it. */
    @Test fun privateTabsOfAClosedWindowDoNotComeBack() = withTabFile { database, folder ->
        val two = two(database)
        val (inA, inB) = listOf(two.a, two.b).map { two.process.store.open(page("private"), window = it, isPrivate = true) }
        two.process.app.savePrivateTabs()
        two.process.app.flush()
        two.process.end()
        val next = AppProcess(this, database, file = two.process.file)
        next.file.isLocked = true
        next.claim(1, saved = two.a)
        next.claim(2, saved = two.b)
        next.app.load()
        val deaths = deathsIn(database, folder, next.file) {
            next.close(2, two.b)
            next.app.flush()
            next.file.isLocked = false
            next.app.flush()
        }
        assertTrue(inA in next.store.tabs && inB !in next.store.tabs)
        assertEquals(listOf(two.a), database.session().windows.map { it.id })
        for ((left, file) in deaths) {
            val isClosed = left.session().windows.none { it.id == two.b }
            assertEquals(!isClosed, two.b in left.kept(file))
            left.end()
        }
    }

    // MARK: The tasks' ids: a hint, and no proof

    /** The launcher's task has no address, so the stored id alone says which window was its own. */
    @Test fun aTaskGetsTheWindowItLastClaimed() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val next = AppProcess(this, database)
        next.tasks = listOf(Task(1), Task(2))
        val window = next.claim(2)
        next.app.load()
        assertEquals(two.inB, next.store.tabs(window).map { it.id })
        assertEquals(two.inA, next.store.tabs(two.a).map { it.id }, "the other waits for its own task")
        assertEquals(setOf(two.a), next.app.withoutTask, "and is offered until then: a number hides nothing")
        next.app.flush()
        assertEquals(mapOf(two.a to 1, window to 2), database.session().windows.associate { it.id to it.task })
    }

    /** The start of the phone is asked for by the read, once: no claim waits for it, and a read that is tried again has the same. */
    @Test fun aLateStartOfThePhoneHoldsUpNoClaim() = withTabs { database ->
        val two = two(database)
        two.process.end()
        database.makeUnreadable()
        val next = AppProcess(this, database)
        val (asked, known) = List(2) { CompletableDeferred<Unit>() }
        val main = Thread.currentThread()
        val askedOn = ArrayList<Thread>()
        next.askStart = {
            askedOn += Thread.currentThread()
            asked.complete(Unit)
            known.await()
            if (askedOn.size == 1) THIS_START else "another"
        }
        next.tasks = listOf(Task(1), Task(2))
        val load = launch(start = CoroutineStart.UNDISPATCHED) { next.app.load() }
        asked.await()
        val window = next.claim(2)
        val own = next.store.open(page("own"), window = window)
        known.complete(Unit)
        load.join()
        database.makeReadable()
        next.app.load()
        assertEquals(two.inB + own, next.store.tabs(window).map { it.id }, "the number still counts")
        assertTrue(askedOn.size == 1 && askedOn[0] !== main, "$askedOn")
    }

    /** Condition 1, first half: Android does not name the task any more. */
    @Test fun anIdOfATaskThatIsGoneCountsForNothing() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val next = AppProcess(this, database)
        val window = next.claim(9)
        next.app.load()
        assertEquals(two.inA + two.inB, next.store.tabs(window).map { it.id }, "the first stored window, and the other joins it")
        assertEquals(1, next.store.windows.size)
    }

    /** The number is another task's now, which claimed for itself and was closed while the session could not be read: B keeps every tab. */
    @Test fun aNumberUsedAgainClosesNoStoredWindow() = withTabs { database ->
        val two = two(database)
        two.process.end()
        database.makeUnreadable()
        val next = AppProcess(this, database)
        next.claim(1, saved = two.a)
        val x = next.claim(2)
        next.app.load()
        val own = next.store.open(page("own"), window = x)
        next.close(2, x)
        database.makeReadable()
        next.app.load()
        next.app.flush()
        val saved = database.session()
        assertEquals((two.inA + two.inB).sorted(), saved.tabs.map { it.id }.sorted())
        assertEquals(listOf(listOf(own)), saved.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
    }

    /** The task's first intent names A and its number B, and its Activity is not there: both windows stand in Other Windows, and no tab moves. */
    @Test fun whereTheHintsDifferBothWindowsAreOffered() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val next = AppProcess(this, database)
        next.tasks = listOf(Task(2, two.a))
        val c = next.claim(3, isNewWindow = true)
        next.app.load()
        next.app.look()
        next.app.flush()
        assertEquals(setOf(two.a, two.b), next.app.withoutTask)
        assertEquals(mapOf(two.a to two.inA, two.b to two.inB, c to emptyList()), database.session().windows.associate { it.id to it.tabIDs })
    }

    /** Condition 1, second half: the task has claimed another window, by its saved id. */
    @Test fun anIdOfATaskThatClaimedAnotherWindowCountsForNothing() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val next = AppProcess(this, database)
        next.claim(2, saved = two.a)
        next.app.load()
        next.app.flush()
        assertEquals(two.inA + two.inB, next.store.tabs(two.a).map { it.id })
        assertEquals(listOf(two.a to 2), database.session().windows.map { it.id to it.task })
    }

    /** Condition 2: the phone has restarted, or the database came from another one. The same number is another task now. */
    @ParameterizedTest @ValueSource(strings = ["start 8", "other phone, start 7", ""])
    fun anIdOfAnotherStartGivesNoWindowAway(phoneStart: String) = withTabs { database ->
        val two = two(database)
        two.process.end()
        val next = AppProcess(this, database, phoneStart)
        next.tasks = listOf(Task(1, two.b), Task(2))
        // By the old ids it would get the tabs of the second window, whose own task is still to come.
        val window = next.claim(2)
        next.app.load()
        assertEquals(two.inA, next.store.tabs(window).map { it.id })
        assertEquals(two.b, next.claim(1, saved = two.b))
        assertEquals(two.inB, next.store.tabs(two.b).map { it.id })
        next.app.flush()
        assertEquals(mapOf(window to 2, two.b to 1), database.session(phoneStart).windows.associate { it.id to it.task })
        assertTrue(database.session().windows.all { it.task == null }, "and the old start's reader finds none")
    }

    /** Condition 3. */
    @Test fun aDamagedValueIsNoIds() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val good = checkNotNull(database.taskText())
        assertEquals(mapOf(two.a to 1, two.b to 2), WindowTasks.decode(good, THIS_START))
        val damaged = listOf(
            "", "\n", THIS_START, "$THIS_START\n", "$good\n", "$good\nnobody 3", "$good\n${two.a.iosText}", "$good\n${two.a.iosText} many",
            "$good\n${two.a.iosText} 99999999999", good.dropLast(1), "$good\n${two.a.iosText} 3", "$good\n${UUID.randomUUID().iosText} 2",
            "$good\n${UUID.randomUUID().iosText} -1", good.replace(" ", "  "), """{"version":2}""", "\u0000",
        )
        for (text in damaged) {
            database.writer.write { it.execute("UPDATE setting SET value = ? WHERE key = 'androidWindowTasks'", arguments(text)) }
            val session = database.session()
            assertTrue(session.windows.all { it.task == null }, "'$text'")
            assertEquals(two.inA + two.inB, session.windows.flatMap { it.tabIDs })
        }
        val next = AppProcess(this, database)
        next.claim(1, saved = two.a)
        next.tasks = next.tasks + Task(2, two.b)
        next.app.load()
        next.app.flush()
        assertEquals(1, database.session().windows.single { it.id == two.a }.task, "the next write makes it good again")
    }

    /** The settings that iOS's `SettingsStore` takes from the table at the pin. It reads all rows and passes over every other name. */
    private val iosKeys = setOf(
        "searchEngine", "customSearchEngine", "tabLayout", "archiveAfter", "appearance", "pageAppearance", "openedBlockedPages", "popupsAllowedSites",
    )

    /** Condition 4: an iPhone's database has no such value, and with it nothing of the iPhone's changes. */
    @Test fun anIPhonesDatabaseOpensAndItsSettingsStayAsTheyAre() = withTabs { database ->
        val two = two(database)
        two.process.end()
        database.sql("DELETE FROM setting")
        database.sql("INSERT INTO setting (key, value) VALUES ('tabLayout', 'cards'), ('archiveAfter', 'week')")
        val session = database.session()
        assertEquals(two.inA + two.inB, session.windows.flatMap { it.tabIDs })
        assertTrue(session.windows.all { it.task == null && !it.isWithoutTask })
        val next = AppProcess(this, database)
        next.claim(1, saved = two.a)
        next.app.flush()
        val settings = database.rows { db -> db.fetchAll("SELECT key, value FROM setting") { it.text(0)!! to it.text(1)!! }.toMap() }
        assertEquals(mapOf("tabLayout" to "cards", "archiveAfter" to "week"), settings.filterKeys { it in iosKeys })
        assertEquals(setOf("androidWindowTasks"), settings.keys - iosKeys)
    }

    @Test fun theIdsChangeInTheTransactionOfTheirWindow() = withTabFile { database, folder ->
        val two = two(database)
        val deaths = deathsIn(database, folder, two.process.file) {
            two.process.close(2, two.b)
            two.process.app.flush()
        }
        val ids = deaths.map { (left, _) ->
            val session = left.session()
            assertEquals(session.windows.map { it.id }.toSet(), WindowTasks.decode(checkNotNull(left.taskText()), THIS_START).keys)
            left.end()
            session.windows.size
        }
        assertEquals(setOf(1, 2), ids.toSet())
    }

    @Test fun theIdsGoWithTheLastOfThem() = withTabs { database ->
        val two = two(database)
        two.process.end()
        val session = database.session()
        database.tabs.enqueue(TabChange.Session(session.copy(windows = session.windows.map { it.copy(task = null) })))
        database.tabs.flush()
        assertEquals(null, database.taskText())
    }

    /** With the sync's triggers on: what is this phone's alone leaves no mark for a send. */
    @Test fun nothingOfTheWindowsGoesIntoASync() = withTabs { database ->
        database.syncFlags.isTracking = true
        val two = two(database)
        two.process.lose(2, two.b)
        database.tabPosts.note(two.inA[0], isPrivate = false, TabPost("{}", showsPost = true))
        database.tabPosts.note(two.inA[0], isPrivate = false, TabPostOpener("c", "m")) { true }
        two.process.app.flush()
        assertTrue(database.taskText() != null && database.marks().isNotEmpty())
        val outbox = database.rows { it.texts("SELECT kind || ' ' || key FROM syncOutbox") }
        assertEquals(emptyList<String>(), outbox.filter { "android" in it || two.a.iosText in it || two.b.iosText in it })
    }

    /** iOS's tables stay as its own file of version 21 has them, whatever is written, and Plain's six as they were made. */
    @Test fun theSchemaStaysThatOfVersion21() = withTabs { database ->
        val before = database.rows(SchemaSnapshot::read)
        val two = two(database)
        two.process.lose(2, two.b)
        two.process.app.flush()
        assertEquals("", database.rows(SchemaTests()::drift).joinToString("\n"))
        assertEquals(before, database.rows(SchemaSnapshot::read))
    }
}

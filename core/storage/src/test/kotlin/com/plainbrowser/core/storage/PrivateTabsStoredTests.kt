package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.storage.KeyRefusal.Reason
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Private tabs in their sealed files, from one start of the app to the next (docs/plan/04, D8). */
class PrivateTabsStoredTests {
    private inner class Fixture(val scope: CoroutineScope, val database: AppDatabase, val phone: Phone) {
        /** Starts the app. Its window is that of Task 1. */
        suspend fun start(saved: WindowID? = null, load: Boolean = true): PrivateProcess =
            PrivateProcess(scope, database, phone).also {
                it.window = it.process.claim(1, saved)
                if (load) it.app.load()
            }

        /** The same with a second task, which had [other]. */
        suspend fun startBoth(saved: WindowID, other: WindowID?): PrivateProcess = start(saved, load = false).also {
            second = it.process.claim(2, saved = other)
            it.app.load()
        }

        /** The window of Task 2. */
        lateinit var second: WindowID

        fun file(number: Int): File = phone.folder.resolve("PrivateTabs/tabs-$number")
        fun key(number: Int) = "plain.private-tabs.$number"

        /** An app that opened [names] as private tabs, and ended. Returns its window. */
        suspend fun earlier(vararg names: String): WindowID = start().run {
            for (name in names) { val _ = open(name) }
            finish()
            window
        }
    }

    private fun test(body: suspend Fixture.() -> Unit) = withTabFile { database, folder -> Fixture(this, database, Phone(folder.resolve("phone").also { it.mkdirs() })).body() }

    private suspend fun PrivateProcess.finish() {
        app.flush()
        process.end()
    }

    private fun PrivateProcess.open(name: String, window: WindowID = this.window): TabID = store.open(page(name), name, window = window, isPrivate = true)
    private fun PrivateProcess.names() = store.windows.flatMap { it.privateTabIDs }.map { store.tabs.getValue(it).title }

    @Test fun privateTabsComeBackBehindTheirLock() = test {
        val first = start()
        val tabs = listOf(first.open("one"), first.open("two"), first.open("three"))
        assertTrue(first.store.pair(tabs[0], tabs[1], 1, first.window, show = false))
        first.finish()
        assertEquals(setOf("tabs-1"), phone.privateFiles())
        val next = start(first.window)
        assertEquals(mapOf(first.window to tabs), next.privateTabs())
        assertEquals(listOf(listOf(tabs[0], tabs[1])), next.store.windows.flatMap { it.splits }.map { it.tabs })
        assertTrue(next.lock.isLocked)
        assertEquals(emptyList<Int>(), next.seenUnlocked.filter { it > 0 }, "nobody hears of them before the lock is closed")
        assertEquals(0, next.owner.asks)
        next.finish()
    }

    /** What the engine knew of a page comes with its tab; what a website kept does not. */
    @Test fun aPrivateTabBringsItsListWithoutSiteData() = test {
        val state = TabRestorationState(page("one"), "one", entries = listOf(PageEntry(page("zero"), null), PageEntry(page("one"), "one")), current = 1)
        val first = start()
        val tab = first.open("one")
        first.files.stateNow = { state.copy(storage = PageStorage(page("one"), "secret")) }
        first.finish()
        val next = start(first.window)
        assertEquals(state, next.files.takeState(tab))
        assertNull(next.files.takeState(tab))
        next.finish()
    }

    /** Whoever uses no private tabs waits for no Keystore. */
    @Test fun withoutPrivateTabsNoKeyIsAskedFor() = test {
        val first = start()
        val _ = first.store.open(page("regular"), window = first.window)
        first.process.close(2, first.process.claim(2, isNewWindow = true))
        first.finish()
        start(first.window).finish()
        assertEquals(emptySet<String>(), phone.keys.there.keys)
    }

    @Test fun withoutPrivatePagesThereIsNoFile() = test {
        val first = start()
        val tab = first.open("one")
        val _ = first.store.open(window = first.window, isPrivate = true)
        first.app.flush()
        assertEquals(setOf("tabs-1"), phone.privateFiles())
        first.store.close(tab)
        first.app.flush()
        assertEquals(emptySet<String>(), phone.privateFiles())
        first.finish()
        val next = start(first.window)
        assertEquals(emptyList<String>(), next.names())
        assertFalse(next.lock.isLocked)
        next.finish()
    }

    /** The phone is locked, or its Keystore is down: nothing is lost, and what is opened meanwhile is kept with the rest. */
    @Test fun aFileThatCannotBeReadNowIsReadLater() = test {
        val window = earlier("old")
        phone.keys.isDown = true
        val next = start(window)
        assertEquals(emptyList<String>(), next.names())
        val _ = next.open("new")
        next.app.flush()
        phone.keys.isDown = false
        next.lock.appLeft()
        next.app.load()
        assertEquals(setOf("old", "new"), next.names().toSet())
        next.finish()
        assertEquals(setOf("old", "new"), start(window).names().toSet())
        assertEquals(1, phone.privateFiles().size)
    }

    /** A window goes missing with private tabs, 26 others close, the process dies. At the next start its tabs are there once, with its task and without. */
    @Test fun aMissingWindowKeepsItsPrivateTabs() = test {
        val first = start()
        val lost = first.process.claim(2, isNewWindow = true)
        val tab = first.open("one", lost)
        for (task in 3..28) {
            val window = first.process.claim(task, isNewWindow = true)
            val _ = first.open("other$task", window)
            if (task == 3) first.process.lose(2, lost)
            first.process.close(task, window)
        }
        first.finish()
        assertEquals(1, database.rows { it.long("SELECT count(*) FROM androidWindowWithoutTask") })
        val back = PrivateProcess(scope, database, phone)
        back.process.claim(1, first.window)
        assertEquals(lost, back.process.claim(2, lost))
        back.app.load()
        assertEquals(mapOf(lost to listOf(tab)), back.privateTabs())
        assertTrue(back.lock.isLocked)
        back.finish()
        val without = start(first.window)
        without.app.flush()
        assertEquals(mapOf(first.window to listOf(tab)), without.privateTabs())
        assertTrue(without.lock.isLocked)
        without.finish()
    }

    // A file aside

    /** Its key does nothing more. Today's tabs go into a file of their own, and both are there again as soon as it answers. */
    @Test fun todaysTabsAreKeptBesideAFileThatDoesNotOpen() = test {
        val window = earlier("old")
        val bytes = file(1).readBytes()
        phone.keys.refusals[key(1)] = Reason.NotNow
        val second = start(window)
        assertFalse(second.lock.isLocked)
        val _ = second.open("new")
        second.finish()
        assertArrayEquals(bytes, file(1).readBytes())
        assertEquals(setOf("tabs-1", "tabs-2"), phone.privateFiles())
        val third = start(window)
        assertEquals(listOf<String?>("new"), third.names())
        third.finish()
        phone.keys.refusals.clear()
        val fourth = start(window)
        assertEquals(setOf<String?>("old", "new"), fourth.names().toSet())
        assertTrue(fourth.lock.isLocked)
        assertEquals(emptyList<Int>(), fourth.seenUnlocked.filter { it > 0 })
        fourth.finish()
        assertEquals(1, phone.privateFiles().size)
        assertEquals(setOf<String?>("old", "new"), start(window).names().toSet())
    }

    /** Not refused: the Keystore did nothing at the start. For the person who uses private tabs by now that is as late. */
    @Test fun tabsAreLateAlsoWhenTheKeystoreWasDown() = test {
        val window = earlier("old")
        phone.keys.isDown = true
        val next = start(window)
        val _ = next.open("new")
        next.lock.window(window, showsPrivate = true)
        phone.keys.isDown = false
        next.app.load()
        assertEquals(listOf<String?>("new"), next.names())
        assertFalse(next.lock.isLocked)
        next.lock.appLeft()
        next.app.load()
        assertEquals(setOf<String?>("old", "new"), next.names().toSet())
        assertTrue(next.lock.isLocked)
        next.finish()
    }

    /** What only came back is on the disk already. */
    @Test fun aStartWithoutAChangeWritesNothing() = test {
        val window = earlier("old")
        val files = phone.privateFiles()
        val next = start(window)
        next.app.flush()
        assertEquals(listOf<String?>("old"), next.names())
        assertEquals(files, phone.privateFiles())
        val _ = next.open("new")
        next.app.flush()
        assertTrue(files != phone.privateFiles())
        next.finish()
    }

    /** The key answers while the app runs. Tabs join only behind the lock, never before somebody's eyes. */
    @Test fun lateTabsJoinBehindTheLock() = test {
        val window = earlier("old")
        phone.keys.refusals[key(1)] = Reason.NotNow
        val next = start(window)
        val _ = next.open("new")
        next.app.flush()
        next.lock.window(window, showsPrivate = true)
        phone.keys.refusals.clear()
        next.app.load()
        assertEquals(listOf<String?>("new"), next.names(), "the person uses private tabs")
        next.lock.appLeft()
        next.app.load()
        assertEquals(setOf<String?>("old", "new"), next.names().toSet())
        assertTrue(next.lock.isLocked)
        assertTrue(next.seenUnlocked.max() < 2)
        next.finish()
        assertEquals(1, phone.privateFiles().size)
    }

    /** A tab that joined and is closed then does not come back from the file it came from, even if that could not be deleted. */
    @Test fun aClosedTabDoesNotComeBackFromAnOldFile() = test {
        val window = earlier("old")
        phone.keys.refusals[key(1)] = Reason.NotNow
        start(window).run { val _ = open("new"); finish() }
        phone.keys.refusals.clear()
        val next = start(window)
        val old = next.store.windows.flatMap { it.privateTabIDs }.first { next.store.tabs.getValue(it).title == "old" }
        phone.failsToDelete = true
        next.app.flush()
        next.store.close(old)
        next.finish()
        assertTrue(file(1).exists(), "it could not be deleted")
        val last = start(window)
        assertEquals(listOf<String?>("new"), last.names())
        phone.failsToDelete = false
        last.finish()
        start(window).finish()
        assertEquals(1, phone.privateFiles().size)
    }

    /** Close All Private Tabs means those too that nobody can see now. */
    @Test fun closingAllEndsTheFilesAsideToo() = test {
        for (reads in listOf(false, true)) {
            val window = earlier("old")
            val number = phone.privateFiles().single().removePrefix("tabs-").toInt()
            val keyName = phone.keys.there.keys.filter { it.startsWith("plain.private-tabs") }.maxOf { it }
            phone.keys.refusals[keyName] = Reason.NotNow
            val next = start(window)
            val _ = next.open("new")
            next.app.flush()
            assertTrue(file(number).exists())
            if (reads) phone.keys.refusals.clear()
            next.app.closeAllPrivateTabs(window)
            next.finish()
            phone.keys.refusals.clear()
            assertEquals(emptySet<String>(), phone.privateFiles())
            assertEquals(emptyList<String>(), start(window).names())
        }
    }

    /** Before the file was read: nothing of it comes back. */
    @Test fun closingAllBeforeTheFileIsReadEndsIt() = test {
        val window = earlier("old")
        phone.keys.isDown = true
        val next = start(window)
        next.app.closeAllPrivateTabs(window)
        next.app.flush()
        phone.keys.isDown = false
        next.app.load()
        assertEquals(emptyList<String>(), next.names())
        next.finish()
        assertEquals(emptyList<String>(), start(window).names())
        assertEquals(emptySet<String>(), phone.privateFiles())
    }

    @Test fun closingAllWhileTheFileIsReadEndsIt() = test {
        val window = earlier("old")
        val next = start(window, load = false)
        val (reached, goOn) = CompletableDeferred<Unit>() to CompletableDeferred<Unit>()
        phone.keys.before = { val _ = reached.complete(Unit); runBlocking { goOn.await() } }
        val load = scope.launch { next.app.load() }
        reached.await()
        next.app.closeAllPrivateTabs(window)
        goOn.complete(Unit)
        load.join()
        assertEquals(emptyList<String>(), next.names())
        next.finish()
        assertEquals(emptyList<String>(), start(window).names())
        assertEquals(emptySet<String>(), phone.privateFiles())
    }

    /** File 1 has a window that was closed as file 2 was today's. Both are aside then, and open at different returns. */
    @Test fun aClosedWindowStaysClosedWhenFilesOpenOneAfterTheOther() = test {
        val first = start()
        val other = first.process.claim(2, isNewWindow = true)
        val _ = first.open("theirs", other)
        first.finish()
        phone.keys.refusals[key(1)] = Reason.NotNow
        val second = startBoth(first.window, other)
        val _ = second.open("mine")
        second.app.flush()
        second.process.close(2, other)
        second.finish()
        phone.keys.refusals[key(2)] = Reason.NotNow
        val third = start(first.window)
        val _ = third.open("today")
        third.app.flush()
        for (number in listOf(2, 1)) {
            phone.keys.refusals -= key(number)
            third.lock.appLeft()
            third.app.load()
            third.app.flush()
            assertEquals(setOf<String?>("mine", "today"), third.names().toSet(), "after file $number")
        }
        third.finish()
        assertEquals(setOf<String?>("mine", "today"), start(first.window).names().toSet())
    }

    /** What other windows have stays, also if the process dies in between. */
    @Test fun closingAllOfOneWindowKeepsTheOthersPrivateTabs() = test {
        val first = start()
        val _ = first.open("mine")
        val other = first.process.claim(2, isNewWindow = true)
        val _ = first.open("theirs", other)
        first.app.flush()
        val results = HashSet<Set<String?>>()
        val _ = afterEachDeath({ first.app.closeAllPrivateTabs(first.window); first.finish() }) { results += it.names().toSet() }
        assertEquals(setOf(setOf("mine", "theirs"), setOf("theirs")), results)
    }

    /** Closing the last private tab that shows is a wish for that tab. */
    @Test fun closingOneTabKeepsTheFileAside() = test {
        val window = earlier("old")
        phone.keys.refusals[key(1)] = Reason.NotNow
        val next = start(window)
        next.store.close(next.open("new"))
        next.finish()
        phone.keys.refusals.clear()
        assertEquals(listOf<String?>("old"), start(window).names())
    }

    /** What the file has of a window that the person closed meanwhile does not come back. */
    @Test fun aWindowClosedMeanwhileStaysClosed() = test {
        val first = start()
        val _ = first.open("mine")
        val other = first.process.claim(2, isNewWindow = true)
        val _ = first.open("theirs", other)
        first.finish()
        phone.keys.refusals[key(1)] = Reason.NotNow
        val second = startBoth(first.window, other)
        second.app.flush()
        second.process.close(2, other)
        second.finish()
        start(first.window).finish()
        phone.keys.refusals.clear()
        val last = start(first.window)
        assertEquals(listOf<String?>("mine"), last.names())
        last.finish()
        assertEquals(listOf<String?>("mine"), start(first.window).names())
    }

    /** At most two are aside. As a third one would be, the oldest goes, and only once today's tabs are written. */
    @Test fun theOldestOfThreeFilesAsideGoes() = test {
        val window = earlier("a")
        for ((number, name) in listOf(1 to "b", 2 to "c")) {
            phone.keys.refusals[key(number)] = Reason.NotNow
            start(window).run { val _ = open(name); finish() }
        }
        phone.keys.refusals[key(3)] = Reason.NotNow
        assertEquals(setOf("tabs-1", "tabs-2", "tabs-3"), phone.privateFiles())
        var next = start(window)
        next.finish()
        assertEquals(setOf("tabs-1", "tabs-2", "tabs-3"), phone.privateFiles(), "a start alone changes nothing")
        val lines = logged {
            next = start(window)
            val _ = next.open("d")
            next.finish()
        }
        assertEquals(setOf("tabs-2", "tabs-3", "tabs-4"), phone.privateFiles())
        assertEquals(1, lines.count { "tabs.private" in it }, "$lines")
        assertFalse(lines.any { "example" in it || "tabs-" in it })
        phone.keys.refusals.clear()
        assertEquals(setOf<String?>("b", "c", "d"), start(window).names().toSet())
    }

    /** The key is gone for good, as after an update of some phones. The first start changes nothing, the second gives the tabs up, and new ones are kept. */
    @Test fun aLostKeyIsGivenUpAtTheSecondStart() = test {
        val window = earlier("old")
        phone.keys.there.clear()
        val bytes = file(1).readBytes()
        start(window).run { assertEquals(emptyList<String>(), names()); finish() }
        assertArrayEquals(bytes, file(1).readBytes())
        start(window).run { val _ = open("new"); finish() }
        assertEquals(1, database.rows(::readPrivateRows).size, "nobody asks for the lost ones again")
        assertEquals(listOf<String?>("new"), start(window).names())
        assertFalse(file(1).exists())
    }

    /** Something stands where the next files would go, so none can be written. */
    private fun Fixture.walls() = (2..20).map { phone.folder.resolve("PrivateTabs/tabs-$it.new") }.onEach { assertTrue(it.mkdirs() && it.resolve("x").createNewFile()) }

    /** Saving fails: the tabs are written at the next chance. */
    @Test fun aFailedSaveIsTriedAgain() = test {
        val window = earlier("old")
        val next = start(window)
        val _ = next.open("new")
        val walls = walls()
        next.app.flush()
        assertEquals(listOf(1), database.rows(::readPrivateRows).values.map { it.file })
        for (wall in walls) assertTrue(wall.deleteRecursively())
        next.finish()
        assertEquals(setOf<String?>("old", "new"), start(window).names().toSet())
    }

    // A window closed while the Keystore does nothing

    /** A window with a regular and a private tab beside the first one. */
    private suspend fun Fixture.twoWindows(): Pair<WindowID, WindowID> {
        val first = start()
        val _ = first.open("mine")
        val other = first.process.claim(2, isNewWindow = true)
        val _ = first.store.open(page("regular"), "regular", window = other)
        val _ = first.open("theirs", other)
        first.finish()
        return first.window to other
    }

    private fun PrivateProcess.regular() = store.windows.associate { it.id to it.tabIDs.map { tab -> store.tabs.getValue(tab).title } }.filterValues { it.isNotEmpty() }

    /** It stays closed through starts that cannot tell the file, and when the Keystore is back nothing of it turns up, there or in another window. */
    @Test fun aWindowClosedWithoutAKeystoreTurnsUpNowhere() = test {
        val (window, other) = twoWindows()
        phone.keys.isDown = true
        val second = startBoth(window, other)
        second.app.flush()
        second.process.close(2, other)
        second.finish()
        // Without an id of its own, its Activity would take a free window.
        val third = start(saved = null)
        third.app.flush()
        assertEquals(emptySet<WindowID>(), third.app.withoutTask)
        assertFalse("regular" in third.store.windows.first { it.id == third.window }.tabIDs.map { third.store.tabs.getValue(it).title })
        third.finish()
        phone.keys.isDown = false
        val last = start(third.window)
        last.app.flush()
        assertEquals(listOf<String?>("mine"), last.names())
        assertEquals(emptyMap<WindowID, List<String?>>(), last.regular())
        assertEquals(listOf<String?>("regular"), database.session().recentlyClosed.flatMap { batch -> batch.tabs.map { it.entry.title } }, "it can be opened again, as after any close")
        last.finish()
        start(third.window).run { assertEquals(listOf<String?>("mine"), names()); finish() }
    }

    /** The Keystore stops after the file was read, or the disk is full: the same. */
    @Test fun aWindowClosedWhenTheFileCannotBeWrittenTurnsUpNowhere() = test {
        val (window, other) = twoWindows()
        val second = startBoth(window, other)
        second.app.flush()
        val walls = walls()
        second.process.close(2, other)
        second.finish()
        for (wall in walls) assertTrue(wall.deleteRecursively())
        val last = start(window)
        last.app.flush()
        assertEquals(listOf<String?>("mine"), last.names())
        assertEquals(emptyMap<WindowID, List<String?>>(), last.regular())
        last.finish()
    }

    /** The Keystore comes back while Plain runs: the close is done then. */
    @Test fun theCloseIsDoneAsSoonAsTheFileIsRead() = test {
        val (window, other) = twoWindows()
        phone.keys.isDown = true
        val next = startBoth(window, other)
        next.app.flush()
        next.process.close(2, other)
        next.app.flush()
        phone.keys.isDown = false
        next.app.load()
        next.app.flush()
        assertEquals(listOf<String?>("mine"), next.names())
        assertNull(next.store.window(other))
        next.finish()
    }

    /** The Keystore holds a read or a write for ever: a window that closes, and Close All, are on the disk all the same. */
    @ValueSource(booleans = [true, false])
    @ParameterizedTest fun aKeyThatNeverAnswersHoldsUpNoClose(isRead: Boolean) = test {
        val (window, other) = twoWindows()
        val gate = CountDownLatch(1)
        val next = start(window, load = false)
        try {
            assertEquals(other, next.process.claim(2, saved = other))
            if (isRead) phone.keys.before = { gate.await() }
            val load = scope.launch { next.app.load() }
            while (!next.app.isLoaded || !isRead && !load.isCompleted) yield()
            phone.keys.before = { gate.await() }
            if (!isRead) { val _ = next.open("new") }
            next.app.savePrivateTabs()
            next.process.close(2, other)
            while (database.rows(::readPrivateRows).values.any { it.window == other }) yield()
            next.app.closeAllPrivateTabs(window)
            while (database.rows(::readPrivateRows).isNotEmpty()) yield()
        } finally {
            gate.countDown()
        }
        next.process.end()
        phone.keys.before = {}
        start(window).run { assertEquals(emptyList<String>(), names()); assertEquals(emptyMap<WindowID, List<String?>>(), regular()); finish() }
    }

    /** The window goes on under another id while its file does not open. The file opens, and then the window closes: its tabs find it, and close with it. */
    @Test fun lateTabsFindAWindowThatWasTakenAndCloseWithIt() = test {
        val (window, other) = twoWindows()
        for (closes in listOf(false, true)) {
            phone.keys.isDown = true
            val next = startBoth(window, other = null)
            val taker = second
            next.app.flush()
            assertEquals(listOf<String?>("regular"), next.regular()[taker])
            if (closes) next.process.close(2, taker)
            next.app.flush()
            phone.keys.isDown = false
            next.app.load()
            next.app.flush()
            assertEquals(if (closes) setOf<String?>("mine") else setOf("mine", "theirs"), next.names().toSet())
            if (!closes) assertEquals(taker, next.store.windows.single { it.privateTabIDs.isNotEmpty() && it.id != window }.id)
            assertEquals(if (closes) null else taker, taker.takeIf { next.store.window(it) != null })
            assertFalse(other == taker)
            next.finish()
        }
        start(window).run { assertEquals(listOf<String?>("mine"), names()); finish() }
    }

    // The rows

    /** Without the rows no file counts, whoever took them away. Nothing shows, and the files go. */
    @Test fun withoutTheRowsNoFileCounts() = test {
        val window = earlier("old")
        database.sql("DELETE FROM androidPrivateTab")
        val next = start(window)
        assertEquals(emptyList<String>(), next.names())
        next.app.flush()
        assertEquals(emptySet<String>(), phone.privateFiles())
        val _ = next.open("new")
        next.finish()
        assertEquals(listOf<String?>("new"), start(window).names())
    }

    /** One that could not be sealed yet is on the disk nowhere, not even as a row without a file. */
    @Test fun aTabInNoFileHasNoRow() = test {
        phone.keys.isDown = true
        val first = start()
        val _ = first.open("one")
        val _ = first.store.open(page("regular"), window = first.window)
        first.app.flush()
        assertEquals(emptyMap<Any, Any>(), database.rows(::readPrivateRows))
        phone.keys.isDown = false
        first.finish()
        assertEquals(1, database.rows(::readPrivateRows).size)
    }

    /** Nothing else in the database says which private tabs there were, and what goes into a sync neither. */
    @Test fun theIdOfAPrivateTabStandsInItsOwnTableAlone() = test {
        database.syncFlags.isTracking = true
        val first = start()
        val _ = first.store.open(page("regular"), window = first.window)
        val tabs = listOf(first.open("one"), first.open("two"))
        assertTrue(first.store.pair(tabs[0], tabs[1], 0, first.window, show = false))
        first.app.flush()
        first.store.close(tabs[0])
        first.finish()
        val seen = database.rows { db ->
            val tables = db.texts("SELECT name FROM sqlite_master WHERE type = 'table'")
            tables.filter { table -> db.fetchAll("SELECT * FROM $table") { row -> (0..<row.columnCount).any { at -> tabs.any { it.iosText in row.value(at).toString().uppercase() } } }.any { it } }
        }
        assertEquals(listOf("androidPrivateTab"), seen)
        assertEquals(setOf(tabs[1]), database.rows(::readPrivateRows).keys)
    }

    /** A key that no file needs goes at the start, but never the newest. */
    @Test fun keysOfNoFileGoAtTheStart() = test {
        val window = earlier("old")
        phone.keys.make(key(2))
        phone.keys.make(key(3))
        start(window).finish()
        assertEquals(setOf(key(1), key(3)), phone.keys.there.keys.toSet())
    }

    /** Whatever moves, closes and gets a file in one step, the table says what it is to say. */
    @Test fun theRowsAreWhatTheyAreToBe() = test {
        val random = Random(7)
        val (tabs, windows) = List(12) { UUID.randomUUID() } to List(3) { UUID.randomUUID() }
        var before: PrivateRows = emptyMap()
        repeat(400) {
            val rows = tabs.filter { random.nextInt(5) > 0 }.associateWith { tab ->
                val was = before[tab]
                // As a save does it, or anyhow.
                PrivateRow(if (was != null && random.nextInt(4) > 0) was.window else windows.random(random), if (random.nextBoolean()) 1 + (was?.file ?: 0) else random.nextInt(1, 5))
            }
            database.writer.write { writePrivateRows(rows, before, it) }
            assertEquals(rows, database.rows(::readPrivateRows))
            before = rows
        }
    }

    /** What is synced is a change of the private tabs, and no other. */
    @Test fun onlyAPrivateChangeIsSynced() = test {
        var synced = 0
        val counting = object : DatabaseWriter by database.writer {
            override suspend fun <T> writeDurably(body: (Database) -> T): T {
                synced += 1
                return database.writer.writeDurably(body)
            }
        }
        val writer = TabSessionWriter(counting)
        val session = writer.load(THIS_START)
        var rows: PrivateRows = emptyMap()
        writer.privateRows = { rows }
        suspend fun save() {
            writer.enqueue(listOf(TabChange.Session(session)), emptySet())
            writer.flush()
        }
        save()
        assertEquals(0, synced)
        rows = mapOf(UUID.randomUUID() to PrivateRow(UUID.randomUUID(), 1))
        repeat(2) { save() }
        assertEquals(1, synced)
        assertEquals(rows, database.rows(::readPrivateRows))
    }

    /** The process before may have died between a commit and its sync. So the first question for the rows syncs them, and no other. */
    @Test fun rowsThatWereReadAreSyncedBeforeAFileGoes() = test {
        var synced = 0
        val counting = object : DatabaseWriter by database.writer {
            override suspend fun makeDurable() {
                synced += 1
                database.writer.makeDurable()
            }
        }
        val writer = TabSessionWriter(counting)
        val _ = writer.load(THIS_START)
        assertEquals(0, synced)
        repeat(2) { assertEquals(emptyMap<Any, Any>(), writer.safePrivateRows()) }
        assertEquals(1, synced)
    }

    /** A new file is whole on the disk before a row can name it. */
    @Test fun aFileIsOnTheDiskWhenItsWriteReturns() {
        val folder = Isolated.folder()
        val steps = Collections.synchronizedList(ArrayList<String>())
        diskWatch = { step, file -> if (file.startsWith(folder)) steps += "$step ${file.relativeTo(folder)}" }
        try {
            val phone = Phone(folder)
            val kept = KeptPrivateTabs(listOf(TabEntry(url = page("x"), isPrivate = true, createdAt = Instant.fromEpochSeconds(1))))
            runBlocking { SealedPrivateTabs(phone.Start().privateSealed).run { write(1, kept); delete(1) } }
        } finally {
            diskWatch = null
        }
        val write = listOf("Sync PrivateTabs/tabs-1.new", "Write PrivateTabs/tabs-1.new", "Move PrivateTabs/tabs-1", "SyncFolder PrivateTabs")
        assertEquals(listOf("MakeFolder ", "MakeFolder PrivateTabs", "SyncFolder ") + write + listOf("Delete PrivateTabs/tabs-1", "SyncFolder PrivateTabs"), steps)
        assertTrue(folder.deleteTree())
    }

    // Deaths

    /** Dies before every statement, and starts again each time. */
    private suspend fun Fixture.afterEachDeath(body: suspend () -> Unit, look: suspend (PrivateProcess) -> Unit): Int {
        val live = phone.folder.resolveSibling("a")
        val copies = phone.folder.resolveSibling("deaths").also { it.mkdirs() }
        val deaths = database.deaths(copies, live, { phone.copy(it) }, body)
        for ((path, left) in deaths) {
            val then = AppDatabase.open(path)
            val next = PrivateProcess(scope, then, left)
            next.window = next.process.claim(1)
            next.app.load()
            look(next)
            next.finish()
            then.end()
        }
        return deaths.size
    }

    /** Between the new file and the end of the old one, and everywhere else: each tab is there, and once. */
    @Test fun aDeathWhileAnOldFileJoinsLosesNoTab() = test {
        val window = earlier("old")
        phone.keys.refusals[key(1)] = Reason.NotNow
        start(window).run { val _ = open("new"); finish() }
        phone.keys.refusals.clear()
        val seen = HashSet<Set<String>>()
        val count = afterEachDeath({ start(window).finish() }) {
            seen += it.phone.privateFiles()
            assertEquals(listOf<String?>("new", "old"), it.names().sortedBy { name -> name })
        }
        assertTrue(count > 5, "$count")
        assertEquals(1, phone.privateFiles().size)
    }

    /** Two are aside, and all are closed. Wherever the process dies, both come back or none does. */
    @Test fun aDeathWhileAllIsClosedBringsNotOneOfThemBack() = test {
        val window = earlier("a")
        phone.keys.refusals[key(1)] = Reason.NotNow
        start(window).run { val _ = open("b"); finish() }
        phone.keys.refusals[key(2)] = Reason.NotNow
        val second = start(window)
        val results = ArrayList<Set<String?>>()
        val _ = afterEachDeath({ second.app.closeAllPrivateTabs(window); second.finish() }) { next ->
            next.phone.keys.refusals.clear()
            next.lock.appLeft()
            next.app.load()
            results += next.names().toSet()
        }
        assertEquals(setOf("a", "b"), results.first())
        assertEquals(emptySet<String?>(), results.last())
        assertEquals(setOf(setOf("a", "b"), emptySet()), results.toSet())
    }

    // Privacy

    @Test fun nothingPrivateIsReadableOnTheDiskOrInTheLog() = test {
        val lines = logged {
            val window = earlier("very-secret-word")
            phone.keys.refusals[key(1)] = Reason.Broken
            start(window).run { val _ = open("very-secret-word"); finish() }
            start(window).finish()
        }
        database.tabs.flush()
        val root = phone.folder.parentFile
        for (file in root.walk().filter { it.isFile }) {
            assertFalse("secret-word" in file.readBytes().toString(Charsets.ISO_8859_1), file.name)
            assertFalse("secret" in file.name)
        }
        assertFalse(lines.any { "secret" in it })
    }

    /** The write follows a change by itself. */
    @Test fun aChangeIsWrittenAMomentLater() = test {
        val first = start()
        val _ = first.open("one")
        val isThere = withTimeoutOrNull(30.seconds) { while (database.rows(::readPrivateRows).isEmpty()) yield() }
        assertTrue(isThere != null, "it never happened")
        first.process.end()
        assertEquals(setOf("tabs-1"), phone.privateFiles())
        assertEquals(listOf<String?>("one"), start(first.window).names())
    }
}

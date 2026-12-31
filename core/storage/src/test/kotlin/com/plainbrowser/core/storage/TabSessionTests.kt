package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ArchiveAfter
import com.plainbrowser.core.browsercore.ClosedTab
import com.plainbrowser.core.browsercore.ClosedTabBatch
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabPersistence
import com.plainbrowser.core.browsercore.TabSession
import com.plainbrowser.core.browsercore.TabSplit
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabThumbnail
import com.plainbrowser.core.browsercore.WindowSession
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.DatabaseFunction
import com.plainbrowser.core.sqlite.arguments
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** The writer of the tabs and what it reads back (iOS: `TabSessionTests`, `TabsScenarios`). What they say of state files comes with E6. */
class TabSessionTests {
    private val clock = Clock()
    private val t0 = clock.now
    private val pauses = Pauses()

    private fun tab(name: String, profile: UUID = Profile.defaultID) = TabEntry(url = page(name), createdAt = t0, profileID = profile)

    /** A writer whose waits end by hand. */
    private fun AppDatabase.writer(archiveLimit: Int = 1000) = TabSessionWriter(writer, archiveLimit = archiveLimit, pause = pauses::wait)

    private fun sessionOf(vararg tabs: TabEntry, window: UUID) =
        TabSession(listOf(WindowSession(window, tabs.map { it.id }, listOf(tabs.firstOrNull()?.id), 0)), tabs.toList(), profiles = listOf(Profile.personal))

    @Test fun sessionRoundTripsThroughTheDatabase() = withTabs { database ->
        val store = database.store()
        val window = store.windows[0].id
        val a = store.open(page("a"), title = "A")
        val b = store.open(page("b"), inBackground = true)
        store.setPinned(true, b)
        val child = store.open(page("c"), opener = a, inBackground = true)
        val closed = store.open(page("closed"), inBackground = true)
        store.close(closed)
        store.open(page("private"), isPrivate = true)
        store.split(window, showing = child)
        store.updatePage(a, page("a2"), "A2")
        store.setThumbnail(TabThumbnail("x.jpg", 3), a)
        val second = store.addWindow()
        store.open(page("w2"), window = second)
        store.flush()

        val restored = TabStore(database.session())
        assertEquals(store.session, restored.session)
        assertEquals(listOf(b, a, child), restored.windows[0].tabIDs)
        assertTrue(restored.windows[0].privateTabIDs.isEmpty(), "private tabs are never written")
        assertEquals(listOf(child), restored.windows[0].panes, "a private and a regular page never share the screen")
        assertEquals(TabThumbnail("x.jpg", 3), restored.tabs[a]?.thumbnail)
        assertEquals(a, restored.tabs[child]?.openerID)
        assertEquals(listOf(listOf(closed)), restored.recentlyClosed.map { batch -> batch.tabs.map { it.entry.id } })
        assertEquals(listOf(closed), restored.reopenLastClosed())
        assertEquals(listOf(b, a, child, closed), restored.windows[0].tabIDs)
    }

    @Test fun splitEntriesRoundTripThroughTheDatabase() = withTabs { database ->
        val store = database.store()
        val window = store.windows[0].id
        val (a, b, c) = listOf("a", "b", "c").map { store.open(page(it)) }
        store.select(a)
        store.split(window, showing = b)
        store.focusPane(0, window)
        store.select(c)
        store.split(window, showing = null)
        val empty = checkNotNull(store.windows[0].panes[1])
        store.flush()

        val restored = database.store()
        assertEquals(store.entries(window), restored.entries(window))
        assertEquals(listOf(listOf(a, b), listOf(c, empty)), restored.entries(window).map { it.tabIDs })
        assertEquals(0, restored.windows[0].splits.first { it.tabs == listOf(a, b) }.focused, "the parked split keeps its focus")
        assertEquals(listOf(c, empty), restored.windows[0].panes)
        assertEquals(setOf(empty), restored.emptyHalfTabIDs)
    }

    @Test fun aClosedSplitsFocusRoundTripsThroughTheDatabase() = withTabs { database ->
        val store = database.store()
        val window = store.windows[0].id
        val (a, b, c) = listOf("a", "b", "c").map { store.open(page(it)) }
        store.select(a)
        store.split(window, showing = b)
        store.select(c)
        store.closeAllTabs(window)
        store.flush()

        val restored = database.store()
        val closed = restored.recentlyClosed.last().tabs.associate { it.entry.id to it.splitFocused }
        assertEquals(mapOf(a to false, b to true, c to false), closed)
        restored.reopenLastClosed()
        assertEquals(1, restored.windows[0].splits.first { it.tabs == listOf(a, b) }.focused)
    }

    @Test fun laterChangesUpdateAndRemoveRows() = withTabs { database ->
        val store = database.store()
        val (a, b, c) = listOf("a", "b", "c").map { store.open(page(it)) }
        store.flush()
        store.move(c, to = 0)
        store.close(b)
        store.closeAllTabs(store.windows[0].id)
        store.flush()
        val loaded = database.session()
        assertTrue(loaded.tabs.isEmpty())
        assertEquals(2, loaded.recentlyClosed.size)

        val restored = TabStore(loaded, database.tabs)
        assertEquals(listOf(c, a), restored.reopenLastClosed())
        restored.clearRecentlyClosed()
        restored.flush()
        assertEquals(listOf(c, a), database.session().windows[0].tabIDs)
        assertTrue(database.session().recentlyClosed.isEmpty())
    }

    @Test fun manyQuickChangesAreOneConsistentWrite() = withTabs { database ->
        val store = database.store()
        val ids = List(50) { store.open(page("t$it")) }
        ids.forEachIndexed { index, id -> store.updatePage(id, page("t$index"), "Title $index") }
        store.flush()
        val loaded = database.session()
        assertEquals(ids, loaded.windows[0].tabIDs)
        assertEquals(List(50) { "Title $it" }.toSet(), loaded.tabs.map { it.title }.toSet())
    }

    @Test fun aTitleChangeWritesOneRow() = withTabs { database ->
        val store = database.store()
        repeat(100) { store.open(page("t$it"), inBackground = true) }
        val before = store.session
        store.updatePage(store.windows[0].tabIDs[0], page("new"), "New")
        val after = store.session
        val (full, diff) = database.writer.write { db ->
            fun changesOf(session: TabSession, old: TabSession?): Int {
                val start = db.totalChangesCount
                val _ = TabSessionWriter.apply(listOf(TabSessionWriter.Change.Tabs(TabChange.Session(session))), old, 10, THIS_START, db)
                return db.totalChangesCount - start
            }
            changesOf(before, null) to changesOf(after, before)
        }
        assertTrue(full >= 100, "$full")
        assertTrue(diff in 1..9, "one row, and the triggers of the search table: $diff")
    }

    /** The rows are those that iOS's `ClosedTabs` scenario leaves: batches kept in place, dropped from either end, and put in another order. */
    @Test fun theClosedStackKeepsItsOrderThroughEveryChange() = withTabs { database ->
        val open = tab("open")
        val window = UUID.randomUUID()
        fun batch(name: String, second: Int, count: Int = 1) = ClosedTabBatch(UUID.randomUUID(), t0 + second.seconds, List(count) {
            ClosedTab(
                tab("$name$it"), window, index = it, previousTabID = open.id.takeIf { _ -> it > 0 }, pane = it, wasFocused = it == 0,
                splitID = window, splitSide = it, splitFocused = it == 1,
            )
        })
        val (b1, b2, b3) = listOf(batch("one", 1), batch("two", 2, count = 2), batch("three", 3))
        suspend fun rowIDs() = database.rows { db -> db.fetchAll("SELECT rowID FROM closedTab ORDER BY rowID") { it.long(0) } }
        var rows = emptyList<Long>()
        val steps = listOf(listOf(b1), listOf(b1, b2), listOf(b2, b3), listOf(b2), listOf(b3, b2), listOf(b3.copy(tabs = b1.tabs), b2), emptyList())
        for (stack in steps) {
            database.tabs.enqueue(TabChange.Session(sessionOf(open, window = window).copy(recentlyClosed = stack)))
            database.tabs.flush()
            assertEquals(stack, database.rows { readTabSession(it, THIS_START) }.recentlyClosed)
            if (stack == listOf(b2, b3)) assertEquals(rows.takeLast(2), rowIDs().take(2), "the rows of a batch that stays are left alone")
            rows = rowIDs()
        }
    }

    // MARK: Archive

    @Test fun archivedTabsAreSearchableAndRestorable() = withTabs { database ->
        val store = database.store(clock)
        val soup = store.open("https://recipes.example/soup", title = "Tomato soup at the Café", inBackground = true)
        val news = store.open(page("news"), title = "Morning news", inBackground = true)
        val open = store.open(page("open"), title = "Open soup")
        clock.advance(2.days)
        store.select(open)
        assertEquals(setOf(soup, news), store.archiveIdle(ArchiveAfter.OneDay).toSet())

        val tabs = database.tabs
        suspend fun found(text: String) = tabs.searchArchivedTabs(text).map { it.id }
        assertEquals(2, tabs.archivedTabCount())
        assertEquals(listOf(soup), found("cafe"), "accents do not count")
        assertEquals(listOf(soup), found("tom so"), "beginnings of words")
        assertEquals(listOf(soup), found("recipes.ex"), "the address")
        assertEquals(listOf(soup), found("soup"), "an open tab is not in the archive")
        assertEquals(emptyList<UUID>(), found("caf\" OR \"news"), "what is typed is text, not a query")
        assertEquals(setOf(soup, news), found("  ").toSet())
        assertEquals(setOf(soup, news), found("- \"").toSet(), "nothing to search for")
        val archived = tabs.archivedTabs().first { it.id == soup }
        assertEquals(clock.now, archived.archivedAt)
        assertEquals("Tomato soup at the Café", archived.entry.title)

        val _ = store.restoreArchived(archived.entry)
        assertEquals(emptyList<UUID>(), found("soup"), "what waits is written first")
        assertEquals(listOf(news), tabs.archivedTabs().map { it.id })
        assertEquals(listOf(open, soup), database.session().windows[0].tabIDs)
    }

    @Test fun archiveOverTheCapDropsTheOldest() = withTabs { database ->
        val writer = database.writer(archiveLimit = 2)
        val entries = List(3) { tab("t$it") }
        entries.forEachIndexed { index, entry -> writer.enqueue(TabChange.Archive(listOf(entry), t0 + index.seconds)) }
        assertEquals(listOf(entries[2].id, entries[1].id), writer.archivedTabs().map { it.id })
        assertEquals(setOf(entries[2].id, entries[1].id), writer.referencedTabIDs(), "whose files may stay")
    }

    /** While an archive pass waits after a failed write nobody can say how much room there is: a pass that trusted the rows would push out the oldest. */
    @Test fun aCountAfterAFailedWriteIsNone() = withTabs { database ->
        val writer = database.writer(archiveLimit = 2)
        val (first, second) = List(2) { tab("t$it") }
        writer.enqueue(TabChange.Archive(listOf(first), t0))
        assertEquals(1, writer.archivedTabCount())
        database.refuse("INSERT ON tab")
        writer.enqueue(TabChange.Archive(listOf(second), t0 + 1.seconds))
        val count = async { writer.archivedTabCount() }
        repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
        assertNull(count.await())
        database.accept()
        assertEquals(2, writer.archivedTabCount())
        assertEquals(listOf(second.id, first.id), writer.archivedTabs().map { it.id })
    }

    /** The number of the app itself, not one of the test's: 1,000, and the oldest goes. */
    @Test fun theArchiveKeepsAThousandTabs() = withTabs { database ->
        val entries = List(1_001) { tab("t$it") }
        database.tabs.enqueue(TabChange.Archive(entries.drop(1), t0 + 1.days))
        database.tabs.enqueue(TabChange.Archive(entries.take(1), t0))
        assertEquals(1_000, database.tabs.archivedTabCount())
        assertTrue(entries[0].id !in database.tabs.referencedTabIDs())
    }

    @Test fun deletingArchivedTabsRemovesRows() = withTabs { database ->
        val store = database.store()
        val entries = List(3) { tab("t$it") }
        database.tabs.enqueue(TabChange.Archive(entries, t0))
        store.deleteArchived(listOf(entries[0].id))
        assertEquals(setOf(entries[1].id, entries[2].id), database.tabs.archivedTabs().map { it.id }.toSet())
        store.clearArchive()
        assertEquals(0, database.tabs.archivedTabCount())
    }

    @Test fun archivedTabsLeaveAfter30Days() = withTabs { database ->
        val store = database.store(clock)
        val (old, kept) = listOf(tab("old"), tab("kept"))
        database.tabs.enqueue(TabChange.Archive(listOf(old), t0))
        database.tabs.enqueue(TabChange.Archive(listOf(kept), t0 + 2.days))
        clock.advance(FixedChoices.archivedTabLifetime - 1.minutes)
        store.pruneArchive()
        assertEquals(2, database.tabs.archivedTabCount(), "a minute short of 30 days nothing goes")
        clock.advance(2.minutes)
        store.pruneArchive()
        assertEquals(listOf(kept.id), database.tabs.archivedTabs().map { it.id })
    }

    @Test fun pruningClearsEveryProfilesExpiredTabsOnly() = withTabs { database ->
        val store = database.store(clock)
        val work = checkNotNull(store.addProfile("Work"))
        val new = tab("w-new", work)
        database.tabs.enqueue(TabChange.Archive(listOf(tab("p-old"), tab("w-old", work)), t0))
        database.tabs.enqueue(TabChange.Archive(listOf(new), t0 + 10.days))
        clock.advance(FixedChoices.archivedTabLifetime + 1.seconds)
        store.pruneArchive()
        assertEquals(0, database.tabs.archivedTabCount(Profile.defaultID))
        assertEquals(listOf(new.id), database.tabs.archivedTabs(work).map { it.id })
        assertEquals(listOf(new.id), database.tabs.searchArchivedTabs("w", work).map { it.id })
        assertEquals(emptyList<ArchivedTab>(), database.tabs.searchArchivedTabs("w", Profile.defaultID))
    }

    /** iOS's `Tabs` scenario: a deleted profile takes its archived tabs along, and no other's. */
    @Test fun aDeletedProfilesArchiveGoes() = withTabs { database ->
        val store = database.store()
        val work = checkNotNull(store.addProfile("Work"))
        val mine = tab("mine")
        database.tabs.enqueue(TabChange.Archive(listOf(mine, tab("theirs", work)), t0))
        store.deleteProfile(work)
        store.flush()
        assertEquals(listOf(mine.id), database.tabs.archivedTabs().map { it.id })
        assertEquals(listOf(Profile.defaultID), database.session().profiles.map { it.id })
    }

    @Test fun closedTabsAreNamedUntilTheyLeaveTheStack() = withTabs { database ->
        val store = database.store()
        val first = store.open(page("first"))
        store.close(first)
        assertTrue(first in database.tabs.referencedTabIDs(), "Reopen Closed Tab still needs it")
        repeat(FixedChoices.recentlyClosedLimit) { store.close(store.open(page("t$it"))) }
        assertTrue(first !in database.tabs.referencedTabIDs())
    }

    enum class Act { Archive, Restore, DeleteProfile }

    /**
     * A write begins after every step that the store hands over, and the phone dies before each statement: the tab is open or in the archive, never
     * both and never neither. The same when the first write failed and a newer session came: they are written together.
     */
    @ParameterizedTest @CsvSource("Archive, false", "Archive, true", "Restore, false", "Restore, true", "DeleteProfile, false", "DeleteProfile, true")
    fun aDeathLeavesATabInOnePlace(act: Act, failsFirst: Boolean) = withTabFile { database, folder ->
        val writer = database.writer()
        val session = writer.load(THIS_START)
        val scope = this
        val eager = object : TabPersistence {
            override fun enqueue(changes: List<TabChange>, ended: Set<UUID>) {
                writer.enqueue(changes, ended)
                scope.launch(start = CoroutineStart.UNDISPATCHED) { writer.flush() }
            }

            override suspend fun flush() = writer.flush()
        }
        val store = TabStore(session, eager, now = { clock.now })
        val work = checkNotNull(store.addProfile("Work"))
        val tab = store.open(page("tab"), profile = work.takeIf { act == Act.DeleteProfile } ?: Profile.defaultID, inBackground = true)
        val gone = tab("gone", work)
        if (act == Act.DeleteProfile) writer.enqueue(TabChange.Archive(listOf(gone), clock.now))
        store.open(page("shown"))
        clock.advance(2.days)
        val entry = checkNotNull(store.tabs[tab])
        if (act == Act.Restore) assertEquals(listOf(tab), store.archiveIdle(ArchiveAfter.OneDay))
        store.flush()
        suspend fun places(of: AppDatabase): Pair<Set<UUID>, Set<UUID>> =
            of.session().tabs.map { it.id }.toSet().intersect(setOf(tab, gone.id)) to of.tabs.archivedTabs().map { it.id }.toSet()
        val before = places(database)
        val deaths = database.deaths(folder, folder.resolve("a"), {}) {
            if (failsFirst) database.sql("CREATE TRIGGER refused BEFORE ${if (act == Act.DeleteProfile) "DELETE" else "INSERT"} ON tab BEGIN SELECT RAISE(ABORT, 'refused'); END")
            when (act) {
                Act.Archive -> assertEquals(listOf(tab), store.archiveIdle(ArchiveAfter.OneDay))
                Act.Restore -> assertEquals(tab, store.restoreArchived(entry, inBackground = true))
                Act.DeleteProfile -> store.deleteProfile(work)
            }
            if (failsFirst) {
                repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
                until { FixedChoices.storeWriteRetryDelay in pauses.open }
                database.accept()
                store.open(page("newer"), inBackground = true)
            }
            store.flush()
        }
        val after = places(database)
        assertEquals(setOf(before, after), deaths.map { (file, _) -> AppDatabase.open(file).let { left -> places(left).also { left.end() } } }.toSet())
        val open = setOf(tab) to emptySet<UUID>()
        val archived = emptySet<UUID>() to setOf(tab)
        val expected = when (act) {
            Act.Archive -> open to archived
            Act.Restore -> archived to open
            Act.DeleteProfile -> (setOf(tab) to setOf(gone.id)) to (emptySet<UUID>() to emptySet<UUID>())
        }
        assertEquals(expected, before to after)
    }

    @Test fun aRestoredTabClosedBeforeTheWriteLeavesTheArchive() = withTabs { database ->
        val store = database.store()
        for (isLeft in listOf(true, false)) {
            val entry = tab("old")
            database.tabs.enqueue(TabChange.Archive(listOf(entry), t0))
            database.tabs.flush()
            val _ = store.restoreArchived(entry)
            store.close(entry.id)
            // Even when nothing about it is left in the session.
            if (!isLeft) store.clearRecentlyClosed()
            assertEquals(0, database.tabs.archivedTabCount())
            val closed = database.session().recentlyClosed.flatMap { batch -> batch.tabs.map { it.entry.id } }
            assertEquals(if (isLeft) listOf(entry.id) else emptyList(), closed)
        }
    }

    // MARK: Writes that fail

    /** The first write of a window fails, and none after it. */
    private suspend fun AppDatabase.failOnce(): AtomicInteger {
        val calls = AtomicInteger()
        writer.write { db ->
            db.add(DatabaseFunction("fail_once", 0) { if (calls.incrementAndGet() == 1) throw DatabaseException("a failure of the test") else null })
            db.execute("CREATE TEMP TRIGGER failOnce BEFORE INSERT ON tabWindow BEGIN SELECT fail_once(); END")
        }
        return calls
    }

    @Test fun aRetriedBatchLandsBeforeTheBatchesBehindIt() = withTabs { database ->
        val calls = database.failOnce()
        val writer = database.writer()
        val window = UUID.randomUUID()
        val first = tab("a").copy(title = "first")
        writer.enqueue(TabChange.Session(sessionOf(first, window = window)))
        pauses.end(FixedChoices.tabSaveDelay)
        until { FixedChoices.tabWriteRetryDelay in pauses.open }
        writer.enqueue(TabChange.Session(sessionOf(first.copy(title = "second"), window = window)))
        pauses.end(FixedChoices.tabWriteRetryDelay)
        writer.flush()
        assertEquals("second", database.session().tabs.single().title)
        assertEquals(2, calls.get(), "the window was written with the first one, and stayed")
    }

    @Test fun aFailedWriteIsRetriedInOrder() = withTabs { database ->
        val calls = database.failOnce()
        val store = database.store()
        val archived = tab("archived")
        database.tabs.enqueue(TabChange.Archive(listOf(archived), t0))
        val a = store.open(page("a"))
        assertEquals(emptyList<String>(), logged { store.flush() }, "the second try worked")
        assertEquals(2, calls.get())
        assertEquals(listOf(archived.id), database.tabs.archivedTabs().map { it.id })
        assertEquals(listOf(a), database.session().windows.first().tabIDs)
    }

    /** iOS: `WriteFailureStorageTests`. */
    @Test fun anArchiveThatFailsToWriteIsKeptForTheNextWrite() = withTabs { database ->
        val writer = database.writer()
        val entry = tab("kept")
        database.refuse("INSERT ON tab")
        writer.enqueue(TabChange.Archive(listOf(entry), t0))
        val log = logged {
            val flushed = launch { writer.flush() }
            repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
            flushed.join()
        }
        assertEquals(listOf("write failed at tabs.session: SQLite 1811"), log)
        assertEquals(0, database.rows { it.long("SELECT count(*) FROM tab") })
        database.accept()
        writer.flush()
        assertEquals(listOf(entry.id), writer.archivedTabs().map { it.id })
    }

    @Test fun aTabFromBeforeWindowsClosedBeforeTheFirstSaveIsDeleted() = withTabs { database ->
        val ids = List(2) { UUID.randomUUID() }
        database.writer.write { db -> ids.forEachIndexed { index, id -> insertOld(db, id, index) } }
        val store = database.store()
        assertEquals(ids, store.windows[0].tabIDs, "they join the first window, in their order")
        assertEquals(t0, store.tabs[ids[1]]?.createdAt)
        store.close(ids[0])
        store.flush()
        assertEquals(listOf(ids[1]), database.session().windows.first().tabIDs)
        assertEquals(listOf(ids[1]), database.session().tabs.map { it.id })
    }

    private fun insertOld(db: Database, id: UUID, position: Int) = db.execute(
        "INSERT INTO tab (id, url, title, position, lastActiveAt, isArchived) VALUES (?, ?, ?, ?, ?, 0)",
        arguments(id.iosText, page("old$position"), "Old $position", position, t0),
    )

    /** Two spellings of the same JSON, and one that is none: the tabs and the window load all the same. */
    @Test fun aWindowLoadsWithTheIPhonesSplitsAndWithDamagedOnes() = withTabs { database ->
        val store = database.store()
        val (a, b) = listOf("a", "b").map { store.open(page(it)) }
        store.split(store.windows[0].id, showing = a)
        store.flush()
        val split = store.windows[0].splits.single()
        val text = """[{"focused":1, "tabs":["${b.iosText}","${a.iosText}"],"id":"${split.id.iosText}"}]"""
        database.writer.write { it.execute("UPDATE tabWindow SET splits = ?", arguments(text)) }
        assertEquals(listOf(TabSplit(split.id, listOf(b, a), 1)), database.session().windows.single().splits)
        database.sql("UPDATE tabWindow SET splits = '[{'")
        val damaged = database.session().windows.single()
        assertEquals(emptyList<TabSplit>(), damaged.splits)
        assertEquals(listOf(b, a), damaged.tabIDs, "the tab beside a goes before it, as the split was made")
    }

    /** Whoever reads the session once more gets what waits too: the read stands behind what has begun, and the next write compares with it. */
    @Test fun aReadBetweenTwoWritesLosesNeither() = withTabs { database ->
        val store = database.store()
        val a = store.open(page("a"))
        store.flush()
        val b = store.open(page("b"))
        assertEquals(listOf(a), database.session().windows[0].tabIDs, "not written yet")
        store.flush()
        assertEquals(listOf(a, b), database.session().windows[0].tabIDs)
        assertNotNull(store.tabs[b])
        assertNull(store.tabs[b]?.title)
    }

    // MARK: Nothing is lost

    /**
     * A session with a closed tab fails, a newer one takes its place, and one more follows with other closes: every closed tab is in the
     * database, once, while the stack has room.
     */
    @Test fun aNewerSessionLosesNoClosedTabOfAKeptOne() = withTabs { database ->
        val store = TabStore(database.session(), database.writer(), now = { t0 })
        val closed = ArrayList<UUID>()
        fun close(name: String) = store.open(page(name)).also { closed += it; store.close(it) }
        database.refuse()
        close("one")
        pauses.end(FixedChoices.tabSaveDelay)
        repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
        until { FixedChoices.storeWriteRetryDelay in pauses.open }
        close("two")
        close("three")
        assertEquals(emptyList<ClosedTabBatch>(), database.rows { readTabSession(it, THIS_START) }.recentlyClosed)
        database.accept()
        close("four")
        store.flush()
        assertEquals(closed, database.session().recentlyClosed.map { it.tabs.single().entry.id })
    }

    /** The same with an archive in between: the archived tab is in the archive and nowhere else. */
    @Test fun aKeptArchiveAndANewerSessionLeaveATabOnce() = withTabs { database ->
        val writer = database.writer()
        val window = UUID.randomUUID()
        val (a, b) = listOf(tab("a"), tab("b"))
        writer.enqueue(TabChange.Session(sessionOf(a, b, window = window)))
        writer.flush()
        database.refuse("UPDATE ON tab")
        writer.enqueue(TabChange.Archive(listOf(a), t0))
        writer.enqueue(TabChange.Session(sessionOf(b, window = window)))
        pauses.end(FixedChoices.tabSaveDelay)
        repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
        until { FixedChoices.storeWriteRetryDelay in pauses.open }
        assertEquals(setOf(a.id, b.id), database.session().tabs.map { it.id }.toSet(), "rolled back whole")
        database.accept()
        writer.enqueue(TabChange.Session(sessionOf(b.copy(title = "later"), window = window)))
        writer.flush()
        assertEquals(listOf("later"), database.session().tabs.map { it.title })
        assertEquals(listOf(a.id), writer.archivedTabs().map { it.id })
    }

    /** What the database holds is not known after a write that failed: the next one makes the rows equal to the session, whatever they are. */
    @Test fun afterAFailureTheRowsThemselvesAreCompared() = withTabs { database ->
        val writer = database.writer()
        val window = UUID.randomUUID()
        val (a, b) = listOf(tab("a"), tab("b"))
        writer.enqueue(TabChange.Session(sessionOf(a, window = window)))
        writer.flush()
        database.failOnce()
        database.sql("DELETE FROM tab")
        // The row of A is as the first session had it, so only the rows can say that it is gone.
        val next = sessionOf(a, b, window = window)
        writer.enqueue(TabChange.Session(next.copy(windows = next.windows.map { it.copy(panes = listOf(b.id)) })))
        pauses.end(FixedChoices.tabSaveDelay)
        pauses.end(FixedChoices.tabWriteRetryDelay)
        writer.flush()
        assertEquals(setOf(a.id, b.id), database.session().tabs.map { it.id }.toSet())
    }

    /** After a read only what changes is written: no row of a tab that stays is touched. */
    @Test fun aReadSessionIsNotWrittenAgain() = withTabs { database ->
        val store = database.store()
        store.open(page("a"))
        store.flush()
        // As in the next process, which has written nothing yet.
        val writer = TabSessionWriter(database.writer, pause = {})
        val session = writer.load(THIS_START)
        database.refuse("INSERT ON tab")
        writer.enqueue(TabChange.Session(session.copy(profiles = listOf(Profile(Profile.defaultID, "Home")))))
        writer.flush()
        assertEquals(listOf("Home"), database.session().profiles.map { it.name })
    }

    /** Of the sessions that wait only the newest is written. */
    @Test fun aSessionThatANewerOneReplacedIsNeverWritten() = withTabs { database ->
        val window = UUID.randomUUID()
        val (skipped, newest) = listOf(tab("skipped"), tab("newest"))
        database.sql("CREATE TRIGGER skipped BEFORE INSERT ON tab WHEN NEW.id = '${skipped.id.iosText}' BEGIN SELECT RAISE(ABORT, 'refused'); END")
        for (tab in listOf(skipped, newest)) database.tabs.enqueue(TabChange.Session(sessionOf(tab, window = window)))
        database.tabs.flush()
        assertEquals(listOf(newest.id), database.session().tabs.map { it.id })
    }

    /** Archived, written, and restored just as it was: it is an open row again. */
    @Test fun aRestoredTabIsAnOpenRowAgain() = withTabs { database ->
        val session = sessionOf(tab("a"), window = UUID.randomUUID())
        database.tabs.enqueue(TabChange.Session(session))
        database.tabs.flush()
        database.tabs.enqueue(TabChange.Archive(session.tabs, t0))
        database.tabs.flush()
        assertEquals(emptyList<Any>(), database.rows { readTabSession(it, THIS_START) }.tabs)
        database.tabs.enqueue(listOf(TabChange.Unarchive(listOf(session.tabs[0].id)), TabChange.Session(session)), emptySet())
        database.tabs.flush()
        assertEquals(session.tabs, database.session().tabs)
    }

    /** A read waits for a write that has begun, also while that one waits for its next try. */
    @Test fun aReadWaitsForTheWriteBeforeIt() = withTabs { database ->
        val session = sessionOf(tab("a"), window = UUID.randomUUID())
        val (failed, again) = List(2) { CompletableDeferred<Unit>() }
        val writer = TabSessionWriter(database.writer, pause = { wait ->
            if (wait == FixedChoices.tabWriteRetryDelay) failed.complete(Unit)
            again.await()
        })
        database.refuse()
        writer.enqueue(TabChange.Session(session))
        val write = launch(start = CoroutineStart.UNDISPATCHED) { writer.flush() }
        failed.await()
        database.accept()
        val read = async(start = CoroutineStart.UNDISPATCHED) { writer.load(THIS_START) }
        // One that does not wait is done before this.
        repeat(3) { database.session() }
        again.complete(Unit)
        write.join()
        assertEquals(session.tabs, read.await().tabs)
    }

    /** Before each statement of a write the phone may die: what is stored is the session before it or the one after it, whole. */
    @Test fun aDeathDuringAWriteLeavesOneOfTheTwoSessions() = withTabFile { database, folder ->
        val store = database.store()
        val ids = listOf("a", "b", "c", "d").map { store.open(page(it)) }
        store.split(store.windows[0].id, showing = ids[0])
        store.close(ids[1])
        store.flush()
        val before = store.session
        store.addProfile("Work")
        store.close(ids[2])
        store.updatePage(ids[0], page("a2"), "A2")
        store.open(page("w2"), window = store.addWindow())
        val deaths = database.deaths(folder, folder.resolve("a"), {}) { store.flush() }
        val seen = deaths.map { (file, _) ->
            val left = AppDatabase.open(file)
            left.session().also { left.end() }
        }
        // The rows come by their place, and tabs of two windows have the same ones.
        fun ordered(session: TabSession) = session.copy(tabs = session.tabs.sortedBy { it.id })
        assertEquals(setOf(ordered(before), ordered(store.session)), seen.map(::ordered).toSet())
        assertTrue(seen.count { ordered(it) == ordered(before) } >= 8, "it died in the middle: ${seen.size}")
    }
}

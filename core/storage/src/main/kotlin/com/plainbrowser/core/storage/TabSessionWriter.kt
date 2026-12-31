package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ClosedTabBatch
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabPersistence
import com.plainbrowser.core.browsercore.TabSession
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowSession
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.questionMarks
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

/**
 * The one writer of tabs (iOS: Storage/TabSessionWriter.swift). `TabStore` hands it every change, and it writes them in their order, off the main
 * thread, through [KeptBatches]: 500 ms after the first change, three tries, and what failed goes first in the next batch. A batch is one
 * transaction. Of the sessions that wait only the newest is written, compared with the one written last, and only the rows that differ are touched.
 *
 * What hangs on a tab or a window is written here too, so it changes in the same transaction: the mark of a window without a task, the windows'
 * last tasks, a tab's post and chat ([TabPosts]), and where the private tabs are ([PrivateRow]).
 *
 * A write that changes where a private tab is survives a loss of power once it has returned, with all that was written before it. A sealed file is deleted
 * after that, and what the person closed stays closed.
 *
 * A database has one: [AppDatabase.tabs]. Only the main one's is used.
 */
class TabSessionWriter internal constructor(
    internal val database: DatabaseWriter,
    delay: Duration = FixedChoices.tabSaveDelay,
    private val archiveLimit: Int = FixedChoices.archivedTabLimit,
    pause: suspend (Duration) -> Unit = { delay(it) },
    context: CoroutineContext = Dispatchers.Default,
) : TabPersistence {
    /** A change of the store, or of what goes with a tab. */
    internal sealed interface Change {
        /** [private]: the private tabs' rows as they were when a session was handed over. Null: they stay as they are. */
        class Tabs(val change: TabChange, val private: PrivateRows? = null) : Change
        class Rows(val write: (Database) -> Unit) : Change

        /** Which chat a tab's post came from. Sign Out takes those out that wait. */
        class Opener(val write: (Database) -> Unit) : Change
    }

    internal val queue = KeptBatches(
        WriteSites.tabSession, delay, attempts = FixedChoices.tabWriteAttempts,
        replaces = { it is Change.Tabs && it.change is TabChange.Session }, pause = pause, context = context, write = ::write,
    )

    /** The session as the database holds it. Null is not known: the next write compares with the rows. Only the queue's turns use it. */
    @Volatile private var written: TabSession? = null
    @Volatile private var phoneStart = ""

    /** The private tabs' rows as the database holds them. Null: not known now. */
    @Volatile internal var storedPrivate: PrivateRows? = null
        private set

    /** A loss of power takes nothing of [storedPrivate] back. */
    private var isSafe = false

    /** What they are to be. It is asked with each session, on the caller's thread. */
    internal var privateRows: (() -> PrivateRows)? = null

    /** Set by [TabPosts]: forgets what it knows of these tabs, and runs the second argument in the same step. */
    internal var endNotes: (Set<TabID>, () -> Unit) -> Unit = { _, add -> add() }

    override fun enqueue(changes: List<TabChange>, ended: Set<TabID>) {
        val steps = changes.map { Change.Tabs(it, if (it is TabChange.Session) privateRows?.invoke() else null) }
        if (ended.isEmpty()) return queue.add(steps)
        // A change of its own, so it stays when a newer session has the tab again: that one begins with no post and no chat.
        endNotes(ended) { queue.add(listOf(Change.Rows { TabPosts.delete(it, ended) }) + steps) }
    }

    override suspend fun flush() = queue.flush()

    /** The database holds every change so far. */
    internal val isDone: Boolean get() = queue.isEmpty

    /** The private tabs' rows as the disk holds them for good. Null: not known now. */
    internal suspend fun safePrivateRows(): PrivateRows? = queue.after {
        if (!isSafe) database.makeDurable()
        isSafe = true
        storedPrivate
    }

    /**
     * The stored session, read after every write that has begun, so none lands between the read and what the next write compares with.
     *
     * @param phoneStart names this start of this phone, in one line: another after each restart, and on another phone ([WindowTasks])
     */
    suspend fun load(phoneStart: String): TabSession = queue.after {
        Signposter.interval(Signposts.tabSessionLoad) {
            this.phoneStart = phoneStart
            val (session, private) = database.read { readTabSession(it, phoneStart) to readPrivateRows(it) }
            written = session
            storedPrivate = private
            // The process that wrote them may have died before the disk had them for good.
            isSafe = false
            session
        }
    }

    /** Deletes the marks of windows that are gone. For the start, once the session has been read. */
    fun forgetLostMarks() = queue.add(Change.Rows { db -> db.execute("DELETE FROM androidWindowWithoutTask WHERE windowID NOT IN (SELECT id FROM tabWindow)") })

    private suspend fun write(batch: List<Change>) = Signposter.interval(Signposts.tabSave) {
        val before = written
        val rows = batch.firstNotNullOfOrNull { (it as? Change.Tabs)?.private }
        val storedRows = storedPrivate
        // Not known until the commit: after a write that failed the rows are asked.
        written = null
        if (rows == null || rows == storedRows) {
            written = database.write { db -> apply(batch, before, archiveLimit, phoneStart, db) }
        } else {
            storedPrivate = null
            written = database.writeDurably { db ->
                apply(batch, before, archiveLimit, phoneStart, db).also { writePrivateRows(rows, storedRows ?: readPrivateRows(db), db) }
            }
            storedPrivate = rows
            // Where nothing was to be changed nothing was written, and so nothing synced.
            isSafe = storedRows != null
        }
    }

    internal companion object {
        /** Returns the session that is stored now, null when that is not known. */
        fun apply(batch: List<Change>, before: TabSession?, archiveLimit: Int, phoneStart: String, db: Database): TabSession? {
            var written = before
            for (change in batch) when (change) {
                is Change.Rows -> change.write(db)
                is Change.Opener -> change.write(db)
                is Change.Tabs -> written = apply(change.change, written, archiveLimit, phoneStart, db)
            }
            // Last, so that it counts for whatever this batch noted of a tab that closed in it.
            if (batch.any { it is Change.Tabs && it.change is TabChange.Session }) TabPosts.deleteOrphans(db)
            return written
        }

        private fun apply(change: TabChange, written: TabSession?, archiveLimit: Int, phoneStart: String, db: Database): TabSession? {
            when (change) {
                is TabChange.Session -> {
                    writeSession(change.session, written, phoneStart, db)
                    return change.session
                }
                is TabChange.Archive -> {
                    for (tab in change.tabs) TabRecord.upsert(db, TabRecord(tab, position = 0, isArchived = true, archivedAt = change.at))
                    deleteArchived(db, "SELECT id FROM tab WHERE isArchived ORDER BY archivedAt DESC LIMIT -1 OFFSET ?", arguments(archiveLimit))
                    // They are no open rows any more: a session that has left them must not delete them.
                    val archived = change.tabs.mapTo(HashSet()) { it.id }
                    return written?.copy(tabs = written.tabs.filter { it.id !in archived })
                }
                // Open again, or closed again since: a later session says which. It is not in the archive.
                is TabChange.Unarchive -> deleteTabs(db, change.ids.map { it.iosText }, isArchived = true)
                is TabChange.DeleteArchived -> change.ids?.let { ids -> deleteTabs(db, ids.map { it.iosText }, isArchived = true) }
                    ?: deleteArchived(db, "SELECT id FROM tab WHERE isArchived")
                is TabChange.PruneArchive -> deleteArchived(
                    db, "SELECT id FROM tab WHERE isArchived AND (archivedAt < ? OR (archivedAt IS NULL AND lastActiveAt < ?))",
                    arguments(change.archivedBefore, change.archivedBefore),
                )
                is TabChange.DeleteProfile -> deleteArchived(
                    db, "SELECT id FROM tab WHERE isArchived AND profileID = ?", arguments(change.id.iosText),
                )
            }
            return written
        }

        private fun deleteArchived(db: Database, sql: String, values: StatementArguments = StatementArguments.none) =
            deleteTabs(db, db.fetchAll(sql, values) { it.text(0)!! }, isArchived = true)

        private fun deleteTabs(db: Database, ids: Collection<String>, isArchived: Boolean) {
            for (some in ids.chunked(500)) db.execute(
                "DELETE FROM tab WHERE isArchived = ? AND id IN (${questionMarks(some.size)})", StatementArguments.of(listOf(isArchived) + some),
            )
        }

        private fun writeSession(session: TabSession, old: TabSession?, phoneStart: String, db: Database) {
            val rows = openTabs(session)
            val before = old?.let(::openTabs)
            for ((id, row) in rows) if (before == null || before[id] != row) TabRecord.upsert(db, row)
            val stored = before?.keys?.map { it.iosText } ?: db.fetchAll("SELECT id FROM tab WHERE NOT isArchived") { it.text(0)!! }
            val open = rows.keys.mapTo(HashSet()) { it.iosText }
            deleteTabs(db, stored.filter { it !in open }, isArchived = false)
            if (old?.profiles != session.profiles) writeProfiles(session, db)
            writeWindows(session.windows, old?.windows, phoneStart, db)
            if (old?.recentlyClosed != session.recentlyClosed) writeClosed(session.recentlyClosed, old?.recentlyClosed, db)
        }

        private fun openTabs(session: TabSession): Map<TabID, TabRecord> {
            val entries = HashMap<TabID, TabEntry>()
            for (entry in session.tabs) entries.putIfAbsent(entry.id, entry)
            val rows = LinkedHashMap<TabID, TabRecord>()
            for (window in session.windows) window.tabIDs.forEachIndexed { position, id ->
                val entry = entries[id]
                if (entry != null) rows.putIfAbsent(id, TabRecord(entry, position, windowID = window.id))
            }
            // Rows from before there were windows.
            session.tabs.forEachIndexed { position, entry -> rows.putIfAbsent(entry.id, TabRecord(entry, position)) }
            return rows
        }

        /** Row by row and only what changed: the triggers of a sync then see a new name as that profile's change alone. */
        private fun writeProfiles(session: TabSession, db: Database) {
            val ids = session.profiles.map { it.id.iosText }
            db.execute("DELETE FROM profile WHERE id NOT IN (${questionMarks(ids.size)})", StatementArguments.of(ids))
            session.profiles.forEachIndexed { position, profile ->
                db.cachedStatement(
                    "INSERT INTO profile (id, name, position) VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET name = excluded.name, " +
                        "position = excluded.position WHERE name IS NOT excluded.name OR position IS NOT excluded.position",
                ).execute(arguments(profile.id.iosText, profile.name, position))
            }
        }

        private fun writeWindows(windows: List<WindowSession>, old: List<WindowSession>?, phoneStart: String, db: Database) {
            // The mark of a window goes with its row, and one that lost its row before this has none to go with (forgetLostMarks).
            val marked = windows.filter { it.isWithoutTask }.mapTo(HashSet()) { it.id.iosText }
            val wereMarked = old?.filter { it.isWithoutTask }?.mapTo(HashSet()) { it.id.iosText }
                ?: db.fetchAll("SELECT windowID FROM androidWindowWithoutTask WHERE windowID IN (SELECT id FROM tabWindow)") { it.text(0)!! }.toHashSet()
            for (window in wereMarked - marked) db.execute("DELETE FROM androidWindowWithoutTask WHERE windowID = ?", arguments(window))
            for (window in marked - wereMarked) db.execute("INSERT OR IGNORE INTO androidWindowWithoutTask VALUES (?)", arguments(window))

            if (old == null || records(old) != records(windows)) {
                db.execute("DELETE FROM tabWindow")
                for (record in records(windows)) TabWindowRecord.insert(db, record)
            }
            if (old == null || tasks(old) != tasks(windows)) WindowTasks.write(db, tasks(windows), phoneStart)
        }

        private fun records(windows: List<WindowSession>) = windows.mapIndexed { position, window ->
            TabWindowRecord(window.copy(tabIDs = emptyList(), task = null, isWithoutTask = false), position)
        }

        private fun tasks(windows: List<WindowSession>): Map<WindowID, Int> =
            buildMap { for (window in windows) window.task?.let { put(window.id, it) } }

        /** Usually a batch came on top or one went from an end: the others keep their rows, and so their order. */
        private fun writeClosed(batches: List<ClosedTabBatch>, old: List<ClosedTabBatch>?, db: Database) {
            val known = old?.mapTo(HashSet()) { it.id }.orEmpty()
            val kept = batches.takeWhile { it.id in known }
            val keptIDs = kept.mapTo(HashSet()) { it.id }
            val isInOrder = old != null && old.filter { it.id in keptIDs } == kept
            if (isInOrder) {
                val gone = known - keptIDs
                db.execute("DELETE FROM closedTab WHERE batchID IN (${questionMarks(gone.size)})", StatementArguments.of(gone.map { it.iosText }))
            } else {
                db.execute("DELETE FROM closedTab")
            }
            for (batch in if (isInOrder) batches.drop(kept.size) else batches) batch.tabs.forEachIndexed { position, tab ->
                ClosedTabRecord.insert(db, ClosedTabRecord(batch.id, position, batch.closedAt, tab))
            }
        }
    }
}

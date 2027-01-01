package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseFile
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.InMemoryDatabase
import com.plainbrowser.core.sqlite.Migrator
import com.plainbrowser.core.sqlite.RestingDatabase
import com.plainbrowser.core.sqlite.migrated
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.sync.Mutex

/**
 * One of Plain's databases: the main one, or the one that holds the history and the favorites of a profile. Only this module writes SQL for
 * it. What it stores is split by feature, as extensions of this class (docs/plan/04, E4 and E5).
 *
 * [Databases] opens it. Nothing here runs on the caller's thread.
 */
class AppDatabase private constructor(
    internal val writer: DatabaseWriter, internal val syncFlags: SyncFlags, makeTabs: (DatabaseWriter) -> TabSessionWriter = ::TabSessionWriter,
) {
    internal val maintenance = DatabaseMaintenance(writer)

    /** The one writer of history. */
    val history = HistoryRecorder(writer, onEmptied = maintenance::scheduleCompaction)

    /** [sitePermissionClears]. */
    internal val permissionClears = AtomicInteger()

    /** [downloadClears]. */
    internal val listClears = AtomicInteger()

    /** Saves for later, one after another: [saveForLater]. */
    internal val saves = Mutex()

    /** The one writer of the tabs, and what goes with a tab. The main database's alone is used. */
    val tabs = makeTabs(writer)
    val tabPosts = TabPosts(tabs).also { tabs.endNotes = it::end }

    /** Which migrations it holds, the iPhone's too. Reading them opens a database that rests. */
    suspend fun migrations(): Set<String> = writer.read { Migrator().appliedIdentifiers(it) }

    /** Gives back what SQLite can spare. The next read works, only a little slower. */
    internal suspend fun releaseMemory() = writer.releaseMemory()

    /** Runs [work] if the file is open. One that rests stays closed, and [work] does not keep it from its rest for longer than it takes. */
    internal suspend fun whileOpen(work: suspend (DatabaseWriter) -> Unit) = if (writer is RestingDatabase) writer.whileOpen(work) else work(writer)

    /** For good. A read or write that has begun ends first. */
    internal suspend fun close() = writer.close()

    internal companion object {
        /** Opens or makes the file, and brings it up to date. It stays open. */
        suspend fun open(file: File): AppDatabase {
            val flags = SyncFlags()
            return AppDatabase(openWriter(file, flags), flags)
        }

        /** Opens when it is used, with [open], and closes when nobody has used it until [idle] returns. */
        fun resting(idle: suspend () -> Unit, onOpened: () -> Unit = {}, open: suspend (SyncFlags) -> DatabaseWriter): AppDatabase {
            val flags = SyncFlags()
            return AppDatabase(RestingDatabase(idle, onOpened) { open(flags) }, flags)
        }

        /** An empty one without a file, for tests. [wrap]: what stands before it from then on. */
        suspend fun inMemory(makeTabs: (DatabaseWriter) -> TabSessionWriter = ::TabSessionWriter, wrap: (DatabaseWriter) -> DatabaseWriter = { it }): AppDatabase {
            val flags = SyncFlags()
            return AppDatabase(wrap(InMemoryDatabase.open(prepare = flags::register).migrated(Migrator().also(::registerMigrations))), flags, makeTabs)
        }

        suspend fun openWriter(file: File, flags: SyncFlags): DatabaseWriter {
            return DatabaseFile(file, Migrator().also(::registerMigrations), iosMigrations).open(flags::register)
        }
    }
}

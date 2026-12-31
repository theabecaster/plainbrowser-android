package com.plainbrowser.core.sqlite

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A newer version of Plain has changed this database. Nothing was written. A later screen says that Plain needs an update. */
class NewerDatabaseException : Exception("a newer version of Plain made this database")

/** One of Plain's databases: a file, and the migrations that bring it up to date. [others] are names that a baseline wrote down as done. */
class DatabaseFile(private val file: File, private val migrator: Migrator, private val others: Collection<String>) {
    /**
     * Opens or makes the file, and brings it up to date. Refused, with nothing written: a database of a newer version, and one whose file is
     * gone while its log is not. [prepare] is [DatabasePool.open]'s.
     */
    suspend fun open(prepare: (Database) -> Unit): DatabasePool {
        withContext(Dispatchers.IO) {
            val folder = file.absoluteFile.parentFile
            if (!folder.mkdirs() && !folder.isDirectory) throw IOException("the folder of a database cannot be made")
            refuseLost()
        }
        var isKnown = false
        return DatabasePool.open(file.path) { db ->
            // The first connection is the writer, and this is before it writes anything.
            if (!isKnown) refuseNewer(db)
            isKnown = true
            prepare(db)
        }.migrated(migrator)
    }

    /**
     * SQLite takes a missing or empty file for a new database, and deletes the log beside it: with it would go commits that may still be
     * saved. Nothing of Plain's leads here: a new database has its first page before it has a log, and what deletes one deletes the log first.
     */
    private fun refuseLost() {
        if (size(file) == 0L && size(File("${file.path}-wal")) > 0L) {
            throw DatabaseException(ResultCode.CORRUPT, "the database is missing or empty, and its log is not")
        }
    }

    /** 0 also for a file that is not there. One that cannot be asked is not empty: that throws, and is no damage. */
    private fun size(file: File) = try { Files.size(file.toPath()) } catch (_: NoSuchFileException) { 0L }

    /** Its tables may mean something else by now. */
    private fun refuseNewer(db: Database) {
        if (!(others + migrator.identifiers).toSet().containsAll(migrator.appliedIdentifiers(db))) throw NewerDatabaseException()
    }
}

/** This one, brought up to date. One whose migration failed is closed again: its file must be free for the next try. */
suspend fun <D : DatabaseWriter> D.migrated(migrator: Migrator): D = apply {
    try {
        migrator.migrate(this)
    } catch (error: Throwable) {
        withContext(NonCancellable) { runCatching { close() }.onFailure(error::addSuppressed) }
        throw error
    }
}

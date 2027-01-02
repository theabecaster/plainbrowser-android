package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.Records
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.longOrNull
import com.plainbrowser.core.sqlite.questionMarks
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Instant

/** A finished download in the Downloads list, kept across launches (iOS: Storage/Downloads.swift). [of] makes one. */
@ConsistentCopyVisibility
data class DownloadEntry internal constructor(
    val id: UUID,
    /** The file's name in Plain's folder. */
    val fileName: String,
    val sourceURL: String?,
    val bytes: Long,
    val finishedAt: Instant,
    /** The file's id in the system's list of downloads. Null when nobody could read it: then no file is ever deleted for this row. */
    val fileNumber: Long?,
) {
    override fun toString() = "DownloadEntry"

    /** What the system says of a file in its list of downloads. */
    data class SystemFile(val number: Long, val owner: String?, val name: String, val bytes: Long) {
        override fun toString() = "SystemFile"
    }

    /**
     * Whether [found], what the system has under this row's number now, is the file of this row. [owner] is Plain's package. The system may number its
     * files anew, so the number alone proves nothing (docs/plan/04, D15). Only such a file may be deleted; else only the row goes.
     */
    fun isFile(found: SystemFile?, owner: String): Boolean =
        found != null && fileNumber != null && found == SystemFile(fileNumber, owner, fileName, bytes)

    companion object {
        /** The row of a download that ended. Null, and so none, for one of a private tab and for a file that another app took over. */
        fun of(
            id: UUID, fileName: String, sourceURL: String?, bytes: Long, finishedAt: Instant, fileNumber: Long?, isPrivate: Boolean, isHandedOff: Boolean,
        ): DownloadEntry? = if (isPrivate || isHandedOff) null else DownloadEntry(id, fileName, sourceURL, bytes, finishedAt, fileNumber)
    }
}

/** The phone's own folder of downloads. Every call may wait for the disk. */
interface DownloadPlace {
    /** Plain's package: whose files are its own. */
    val owner: String

    /**
     * Puts a copy of [staged] there, under [name] or the next free one like it. Nobody sees it before it is whole.
     *
     * @param isWanted asked again and again while it copies. False: nothing stays there
     */
    @Throws(IOException::class)
    fun keep(staged: File, name: String, type: String?, isWanted: () -> Boolean): DownloadEntry.SystemFile

    /** Those that are there, by their number. @throws IOException it cannot be said */
    @Throws(IOException::class)
    fun find(numbers: Collection<Long>): Map<Long, DownloadEntry.SystemFile>

    /** What the phone takes a file of this name for. */
    fun type(name: String): String

    /** Takes away what the end of the process left half copied. */
    fun clearLeft()

    /** Deletes [file] and no other that has its number by now. @return it is not there any more */
    fun delete(file: DownloadEntry.SystemFile): Boolean
}

internal object DownloadRecords : Records<DownloadEntry>(
    RecordTable(
        "downloadEntry", listOf("id", "fileName", "sourceURL", "bytes", "finishedAt", "fileNumber"), listOf("id"),
        listOf("fileName", "sourceURL", "bytes", "finishedAt", "fileNumber"),
    ),
) {
    override fun decode(row: Row) = DownloadEntry(
        row.decode(DatabaseType.uuid, 0), row.decode(DatabaseType.text, 1), row.text(2), row.decode(DatabaseType.long, 3),
        row.decode(DatabaseType.instant, 4), row.longOrNull(5),
    )

    override fun encode(record: DownloadEntry) = record.run { listOf(id.iosText, fileName, sourceURL, bytes, finishedAt, fileNumber) }
}

/** The oldest first. */
suspend fun AppDatabase.downloadEntries(): List<DownloadEntry> =
    writer.read { DownloadRecords.fetchAll(it, """SELECT ${DownloadRecords.table.projection} FROM "downloadEntry" ORDER BY "finishedAt"""") }

/** Saved again, it takes the place of its row. */
suspend fun AppDatabase.saveDownload(entry: DownloadEntry) = writer.write { db -> val _ = DownloadRecords.save(db, entry) }

/** Only the rows. The files are the caller's. */
suspend fun AppDatabase.deleteDownloads(ids: Collection<UUID>) {
    if (ids.isEmpty()) return
    writer.write { it.execute("DELETE FROM downloadEntry WHERE id IN (${questionMarks(ids.size)})", StatementArguments.of(ids.map(UUID::iosText))) }
}

/** Every row goes, and the files stay. Only a download that ended has a row. Its caller keeps the order of this and of [saveDownload]. */
suspend fun AppDatabase.clearDownloads() = writer.write { clearDownloads(it, null) }

/** In the caller's transaction. */
internal fun clearDownloads(db: Database, end: Instant?) = clearDated(db, "downloadEntry", "finishedAt", end)

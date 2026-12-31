package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PackageCarrier
import com.plainbrowser.core.browsercore.PackageCode
import com.plainbrowser.core.browsercore.packagesLimit
import com.plainbrowser.core.browsercore.swiftTrimmed
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.decodeOrNull
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * A package the person saved (iOS: Storage/Packages.swift): browser data of a profile, as the reading list is. The triggers of the table mark every
 * change for the sync. Where a package was mentioned in Messages is never stored here.
 */
data class SavedPackage(
    val id: Long,
    /** In capitals, without spaces and dashes (`PackageCodes.key`): one package, however it is written. */
    val key: String,
    /** As it was first seen. */
    val code: String,
    val carrier: PackageCarrier,
    val name: String,
    val savedAt: Instant,
    /** Null while it is on its way. */
    val receivedAt: Instant? = null,
    /** The page it was saved from. */
    val sourceURL: String? = null,
    val sourceTitle: String? = null,
) {
    override fun toString() = "SavedPackage"

    val isReceived: Boolean get() = receivedAt != null
}

private const val COLUMNS = "id, key, code, carrier, name, savedAt, receivedAt, sourceURL, sourceTitle"

private fun savedPackage(row: Row) = SavedPackage(
    row.decode(DatabaseType.long, 0), row.decode(DatabaseType.text, 1), row.decode(DatabaseType.text, 2), PackageCarrier(row.decode(DatabaseType.text, 3)),
    row.decode(DatabaseType.text, 4), row.decode(DatabaseType.instant, 5), row.decodeOrNull(DatabaseType.instant, 6), row.text(7), row.text(8),
)

private fun savedPackage(db: Database, key: String) = db.fetchOne("SELECT $COLUMNS FROM package WHERE key = ?", arguments(key), ::savedPackage)

/**
 * Saves [code]. If it is saved already it only gets the new [name], and all else stays. Without a name a new one is called [unnamed]: its carrier's name
 * in the person's language, which this module cannot look up.
 */
@IgnorableReturnValue
suspend fun AppDatabase.savePackage(
    code: PackageCode, name: String, unnamed: String, sourceURL: String? = null, sourceTitle: String? = null, date: Instant = Clock.System.now(),
): SavedPackage = writer.write { db ->
    val given = name.swiftTrimmed()
    val known = savedPackage(db, code.key)
    if (known == null) {
        db.execute(
            "INSERT INTO package (key, code, carrier, name, savedAt, sourceURL, sourceTitle) VALUES (?, ?, ?, ?, ?, ?, ?)",
            arguments(code.key, code.written, code.carrier.id, given.ifEmpty { unnamed }, date, sourceURL, sourceTitle),
        )
    } else if (given.isNotEmpty() && given != known.name) {
        db.execute("UPDATE package SET name = ? WHERE id = ?", arguments(given, known.id))
    }
    savedPackage(db, code.key)!!
}

/** Those on their way first, the last saved on top; then the received ones, the last received on top. */
suspend fun AppDatabase.packages(limit: Int = FixedChoices.packagesLimit): List<SavedPackage> = writer.read { db ->
    db.fetchAll("SELECT $COLUMNS FROM package ORDER BY receivedAt IS NOT NULL, receivedAt DESC, savedAt DESC LIMIT ?", arguments(maxOf(limit, 0)), ::savedPackage)
}

/** An empty name changes nothing. */
suspend fun AppDatabase.renamePackage(id: Long, name: String) {
    val given = name.swiftTrimmed().ifEmpty { return }
    writer.write { it.execute("UPDATE package SET name = ? WHERE id = ?", arguments(given, id)) }
}

/** Received at [date], or on its way again with null. */
suspend fun AppDatabase.setPackageReceived(id: Long, date: Instant?) =
    writer.write { it.execute("UPDATE package SET receivedAt = ? WHERE id = ?", arguments(date, id)) }

suspend fun AppDatabase.removePackage(id: Long) = writer.write { it.execute("DELETE FROM package WHERE id = ?", arguments(id)) }

/**
 * Removes the packages received before [date]. Reading the list does it ([PackagesModel.reload]), never the daily pass. Each one is marked as deleted
 * for the sync, as one that the person removes.
 */
suspend fun AppDatabase.pruneReceivedPackages(date: Instant) = writer.write { it.execute("DELETE FROM package WHERE receivedAt < ?", arguments(date)) }

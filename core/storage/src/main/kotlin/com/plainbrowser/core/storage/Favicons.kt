package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.Records
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.questionMarks
import kotlin.time.Instant

/** The icon of a site (iOS: Storage/Favicons.swift). The host is kept in small letters. */
class Favicon(host: String, /** The picture's bytes as they are drawn from. */ val data: ByteArray, val updatedAt: Instant) {
    val host: String = host.lowercase()

    internal companion object : Records<Favicon>(RecordTable("favicon", listOf("host", "data", "updatedAt"), listOf("host"), listOf("data", "updatedAt"))) {
        override fun decode(row: Row) = Favicon(row.decode(DatabaseType.text, 0), row.decode(DatabaseType.blob, 1), row.decode(DatabaseType.instant, 2))
        override fun encode(record: Favicon) = record.run { listOf(host, data, updatedAt) }

        /** For Clear History and Data. */
        fun clear(db: Database, end: Instant?) = clearDated(db, "favicon", "updatedAt", end)
    }
}

/** Tells one stored icon from another without its bytes. */
data class FaviconMetadata(val updatedAt: Instant, val byteCount: Int)

suspend fun AppDatabase.favicon(host: String): Favicon? = writer.read { Favicon.fetchByKey(it, host.lowercase()) }

/** The stored icons of [hosts], by host in small letters. */
suspend fun AppDatabase.favicons(hosts: Collection<String>): Map<String, Favicon> =
    ofHosts(hosts, """SELECT ${Favicon.table.projection} FROM "favicon"""") { row -> Favicon.decode(row).let { it.host to it } }.toMap()

/** Which of [hosts] have an icon. Reads only the index of the hosts. */
suspend fun AppDatabase.cachedFaviconHosts(hosts: Collection<String>): Set<String> = ofHosts(hosts, "SELECT host FROM favicon") { it.text(0).orEmpty() }.toSet()

/** The same for the icons' dates and sizes. */
suspend fun AppDatabase.faviconMetadata(hosts: Collection<String>): Map<String, FaviconMetadata> =
    ofHosts(hosts, "SELECT host, updatedAt, length(data) FROM favicon", ::metadata).toMap()

private fun metadata(row: Row) = row.text(0).orEmpty() to FaviconMetadata(row.decode(DatabaseType.instant, 1), row.decode(DatabaseType.int, 2))

/** A few hundred hosts in one query, all from one state of the database. */
private suspend fun <T> AppDatabase.ofHosts(hosts: Collection<String>, select: String, read: (Row) -> T): List<T> {
    val keys = hosts.mapTo(LinkedHashSet()) { it.lowercase() }
    if (keys.isEmpty()) return emptyList()
    return writer.read { db ->
        keys.chunked(FixedChoices.faviconHostQueryChunkSize).flatMap { part ->
            db.fetchAll("$select WHERE host IN (${questionMarks(part.size)})", StatementArguments.of(part), read)
        }
    }
}

suspend fun AppDatabase.saveFavicon(favicon: Favicon) = writer.write { Favicon.upsert(it, favicon) }

/**
 * Stores the icons whose host has none yet, all in one transaction: one that a visit stored meanwhile wins. Returns those that were stored, as
 * [faviconMetadata] would tell them.
 */
@IgnorableReturnValue
suspend fun AppDatabase.insertMissingFavicons(favicons: List<Favicon>): Map<String, FaviconMetadata> {
    if (favicons.isEmpty()) return emptyMap()
    return writer.write { db ->
        val insert = db.cachedStatement("INSERT OR IGNORE INTO favicon (host, data, updatedAt) VALUES (?, ?, ?)")
        val stored = favicons.filter { icon ->
            insert.execute(arguments(icon.host, icon.data, icon.updatedAt))
            db.changesCount > 0
        }
        // Read again, for the date as it is kept.
        val read = db.cachedStatement("SELECT host, updatedAt, length(data) FROM favicon WHERE host = ?")
        stored.mapNotNull { read.fetchOne(arguments(it.host), ::metadata) }.toMap()
    }
}

suspend fun AppDatabase.removeFavicon(host: String) = writer.write { db -> val _ = Favicon.deleteByKey(db, host.lowercase()) }

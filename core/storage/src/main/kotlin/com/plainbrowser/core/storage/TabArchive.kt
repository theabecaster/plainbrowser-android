package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ArchiveSearch
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode

// What is read of the archive (iOS: Storage/Tabs.swift). Each writes first what waits. [profile] null: every profile's.

/** The last archived first, a page at a time. */
suspend fun TabSessionWriter.archivedTabs(profile: ProfileID? = null, limit: Int = FixedChoices.archiveSearchLimit, offset: Int = 0): List<ArchivedTab> {
    flush()
    val filter = ArchiveFilter(profile)
    return database.read { db ->
        TabRecord.fetchAll(
            db, """SELECT ${TabRecord.table.projection} FROM "tab" WHERE ${filter.sql} ORDER BY "archivedAt" DESC LIMIT $limit OFFSET $offset""",
            filter.arguments,
        ).map(::archived)
    }
}

/** Those whose title or address has a word beginning with each typed one. An empty text lists the archive. */
suspend fun TabSessionWriter.searchArchivedTabs(
    text: String, profile: ProfileID? = null, limit: Int = FixedChoices.archiveSearchLimit,
): List<ArchivedTab> {
    val pattern = ArchiveSearch.pattern(text) ?: return archivedTabs(profile, limit)
    flush()
    return database.read { db ->
        TabRecord.fetchAll(
            db,
            "SELECT ${TabRecord.table.projection("tab")} FROM tab JOIN tabSearch ON tabSearch.rowid = tab.rowid " +
                "WHERE tabSearch MATCH ? AND tab.isArchived AND (? IS NULL OR tab.profileID = ?) ORDER BY tab.archivedAt DESC LIMIT ?",
            arguments(pattern, profile?.iosText, profile?.iosText, limit),
        ).map(::archived)
    }
}

/** Null while a write that failed waits: the archive is then not what it will be, so nobody can say how much room it has. The pass comes later. */
suspend fun TabSessionWriter.archivedTabCount(profile: ProfileID? = null): Int? {
    flush()
    val filter = ArchiveFilter(profile)
    return queue.after {
        if (queue.holdsFailed) return@after null
        database.read { db -> db.fetchOne("""SELECT COUNT(*) FROM "tab" WHERE ${filter.sql}""", filter.arguments) { it.long(0).toInt() } ?: 0 }
    }
}

/** Every tab that a row names: open, archived or recently closed. Files of other tabs may go. */
suspend fun TabSessionWriter.referencedTabIDs(): Set<TabID> {
    flush()
    return database.read { db -> db.fetchAll("SELECT id FROM tab UNION SELECT id FROM closedTab") { it.decode(DatabaseType.uuid, 0) }.toSet() }
}

private fun archived(row: TabRecord) = ArchivedTab(row.entry, row.archivedAt ?: row.entry.lastActiveAt)

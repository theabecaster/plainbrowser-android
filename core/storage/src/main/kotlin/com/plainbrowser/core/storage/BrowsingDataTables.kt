package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import kotlin.time.Instant

/** On which side of Clear History and Data each table stands (docs/plan/04, D15). A test reads the schema and fails when one is missing here. */
internal object BrowsingDataTables {
    /** Cleared by [HistoryRecorder], the one writer of the first four. The others are the search indexes. */
    val history = setOf("historyVisit", "historyPlace", "inputHistory", "trackerBlock", "historyRanked", "historyLead")

    val choices = setOf(
        "sitePermission", "siteContentMode", "sitePageZoom", "sitePageAppearance", "cookieBannersOff", "blockingAllowList", "siteHiddenItems",
    )

    val others = setOf("favicon", "downloadEntry")

    /** Of the table `setting`, what [SettingKey] says. */
    val kept = setOf(
        "setting", "tab", "closedTab", "tabWindow", "tabSearch", "favorite", "profile", "package", "readingListItem", "readingListCopy", "readingListSearch",
        "androidAddress", "androidHints", "androidWindowWithoutTask", "androidPrivateTab", "androidPostFrame", "androidPostOpener", "grdb_migrations", "sqlite_sequence",
        // Empty in this version (docs/plan/04, D4).
        "syncDevice", "syncExcluded", "syncHistoryClear", "syncLoser", "syncOutbox", "syncRecord", "syncState",
    )
}

/**
 * Everything of this database that Clear History and Data takes, in one transaction. With [end], what has a date goes only up to it: a clear that is finished
 * at a later start leaves what came after. A site's choices have none and go.
 *
 * Another profile's database has the same tables. The choices, the values and the downloads stand in the main one only.
 */
internal suspend fun AppDatabase.clearBrowsingData(end: Instant?) = history.clear(end) { db ->
    Favicon.clear(db, end)
    clearDownloads(db, end)
    SiteChoices.clear(db)
    clearSitePermissions(db)
    for (key in SettingKey.entries) if (key.isCleared) key.delete(db)
}

/** Every profile but Personal, as the main database names them. */
suspend fun AppDatabase.otherProfiles(): List<ProfileID> = writer.read { db -> db.fetchAll("SELECT id FROM profile") { it.decode(DatabaseType.uuid, 0) } } - Profile.defaultID

/**
 * For a table that is cleared by the date in [column]. With [end] only what is surely later stays: a date that is not written as Plain writes them says
 * nothing, and could stop whoever reads the row.
 */
internal fun clearDated(db: Database, table: String, column: String, end: Instant?) = if (end == null) db.execute("DELETE FROM $table") else {
    db.execute("DELETE FROM $table WHERE (typeof($column) = 'text' AND $column > ? AND $column GLOB '$DATE') IS NOT TRUE", arguments(end))
}

/** `yyyy-MM-dd HH:mm:ss.SSS`. */
private val DATE = "nnnn-nn-nn nn:nn:nn.nnn".replace("n", "[0-9]")

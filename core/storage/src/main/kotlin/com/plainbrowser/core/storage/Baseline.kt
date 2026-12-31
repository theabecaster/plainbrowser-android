package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.quotedIdentifier

/** The iPhone's migrations up to the one that this app starts from. A new database holds what they lead to, so each counts as done. */
internal val iosMigrations get() = listOf(
    "v1.history", "v2.historyPlaces", "v2.favorites", "v2.tabs", "v2.favicons", "v2.settings", "v3.visitKind", "v3.inputHistory",
    "v3.siteIndex", "v4.tabSession", "v5.siteSettings", "v6.sitePageZoom", "v7.darkPagesOff", "v8.cookieBannersOff", "v9.profiles",
    "v10.readingList", "v11.sitePageAppearance", "v12.historyRanked", "v13.tabSplits", "v14.downloads", "v15.closedSplitFocus",
    "v16.siteHiddenItems", "v16.trackerBlock", "v16.historyImport", "v16.sync", "v17.packages", "v17.packagesSync",
    "v18.syncExcludedRelease", "v19.downloadFileNumber", "v20.requeuePackages", "v21.archiveOneWeek",
)

/**
 * The iPhone's database as its migration `v21.archiveOneWeek` leaves it, in one step (docs/plan/04, D7). SQLite keeps the text of each
 * statement, and it is the iPhone's to the letter: columns that came later stand at the end of their table. Never change it: what comes
 * after it is a migration of its own ([registerMigrations]).
 *
 * `v20.requeuePackages` and `v21.archiveOneWeek` repair what older versions left. A new database has nothing of it, so they only
 * count as done.
 */
internal fun createBaseline(db: Database) {
    for (statement in tables() + searchTables() + indexes() + triggers()) db.execute(statement)
    for (migration in iosMigrations) db.execute("INSERT INTO grdb_migrations (identifier) VALUES (?)", arguments(migration))
}

// Functions, not values: the texts are needed once in the life of a database, and need not stay in memory after it.
private fun tables() = listOf(
    """CREATE TABLE "historyVisit" ("id" INTEGER PRIMARY KEY AUTOINCREMENT, "url" TEXT NOT NULL, "title" TEXT, "visitedAt" DATETIME NOT NULL, "kind" INTEGER NOT NULL DEFAULT 0, "count" INTEGER)""",
    """CREATE TABLE "historyPlace" ("id" INTEGER PRIMARY KEY AUTOINCREMENT, "url" TEXT NOT NULL UNIQUE, "address" TEXT NOT NULL, "title" TEXT, "visitCount" INTEGER NOT NULL, "lastVisitedAt" DATETIME NOT NULL, "frecency" DOUBLE NOT NULL, "searchOrder" INTEGER)""",
    """CREATE TABLE "inputHistory" ("input" TEXT NOT NULL, "url" TEXT NOT NULL, "useCount" DOUBLE NOT NULL, "lastUsedAt" DATETIME NOT NULL, PRIMARY KEY ("input", "url"))""",
    """CREATE TABLE "trackerBlock" ("day" INTEGER NOT NULL, "site" TEXT NOT NULL, "tracker" TEXT NOT NULL, "lastBlockedAt" DATETIME NOT NULL, PRIMARY KEY ("day", "site", "tracker"))""",
    """CREATE TABLE "favorite" ("id" INTEGER PRIMARY KEY AUTOINCREMENT, "url" TEXT NOT NULL UNIQUE, "title" TEXT, "position" INTEGER NOT NULL)""",
    """CREATE TABLE "tab" ("id" TEXT PRIMARY KEY NOT NULL, "url" TEXT, "title" TEXT, "position" INTEGER NOT NULL, "lastActiveAt" DATETIME NOT NULL, "isArchived" BOOLEAN NOT NULL DEFAULT 0, "archivedAt" DATETIME, "windowID" TEXT, "openerID" TEXT, "isPinned" BOOLEAN NOT NULL DEFAULT 0, "createdAt" DATETIME, "thumbnailFile" TEXT, "thumbnailRevision" INTEGER, "profileID" TEXT NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001')""",
    """CREATE TABLE "tabWindow" ("id" TEXT PRIMARY KEY NOT NULL, "position" INTEGER NOT NULL, "panes" TEXT NOT NULL, "focusedPane" INTEGER NOT NULL, "profileID" TEXT NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001', "splits" TEXT NOT NULL DEFAULT '')""",
    """CREATE TABLE "closedTab" ("rowID" INTEGER PRIMARY KEY AUTOINCREMENT, "batchID" TEXT NOT NULL, "tabPosition" INTEGER NOT NULL, "closedAt" DATETIME NOT NULL, "id" TEXT NOT NULL, "windowID" TEXT NOT NULL, "windowIndex" INTEGER NOT NULL, "previousTabID" TEXT, "pane" INTEGER, "wasFocused" BOOLEAN NOT NULL, "url" TEXT, "title" TEXT, "openerID" TEXT, "isPinned" BOOLEAN NOT NULL, "createdAt" DATETIME NOT NULL, "lastActiveAt" DATETIME NOT NULL, "thumbnailFile" TEXT, "thumbnailRevision" INTEGER, "profileID" TEXT NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001', "splitID" TEXT, "splitSide" INTEGER, "splitFocused" BOOLEAN NOT NULL DEFAULT 0)""",
    """CREATE TABLE "profile" ("id" TEXT PRIMARY KEY NOT NULL, "name" TEXT NOT NULL, "position" INTEGER NOT NULL)""",
    """CREATE TABLE "favicon" ("host" TEXT PRIMARY KEY NOT NULL, "data" BLOB NOT NULL, "updatedAt" DATETIME NOT NULL)""",
    """CREATE TABLE "setting" ("key" TEXT PRIMARY KEY NOT NULL, "value" TEXT NOT NULL)""",
    """CREATE TABLE "downloadEntry" ("id" TEXT PRIMARY KEY NOT NULL, "fileName" TEXT NOT NULL, "sourceURL" TEXT, "bytes" INTEGER NOT NULL, "finishedAt" DATETIME NOT NULL, "fileNumber" INTEGER)""",
    """CREATE TABLE "readingListItem" ("id" INTEGER PRIMARY KEY AUTOINCREMENT, "url" TEXT NOT NULL UNIQUE, "address" TEXT NOT NULL, "title" TEXT, "siteName" TEXT, "excerpt" TEXT, "addedAt" DATETIME NOT NULL, "readAt" DATETIME, "copyLength" INTEGER)""",
    """CREATE TABLE "readingListCopy" ("itemID" INTEGER PRIMARY KEY REFERENCES "readingListItem"("id") ON DELETE CASCADE, "data" BLOB NOT NULL)""",
    """CREATE TABLE "package" ("id" INTEGER PRIMARY KEY AUTOINCREMENT, "key" TEXT NOT NULL UNIQUE, "code" TEXT NOT NULL, "carrier" TEXT NOT NULL, "name" TEXT NOT NULL, "savedAt" DATETIME NOT NULL, "receivedAt" DATETIME, "sourceURL" TEXT, "sourceTitle" TEXT)""",
    """CREATE TABLE "sitePermission" ("site" TEXT NOT NULL, "permission" TEXT NOT NULL, "allowed" BOOLEAN NOT NULL, PRIMARY KEY ("site", "permission"))""",
    """CREATE TABLE "siteContentMode" ("site" TEXT PRIMARY KEY NOT NULL, "mode" TEXT NOT NULL)""",
    """CREATE TABLE "blockingAllowList" ("site" TEXT PRIMARY KEY NOT NULL)""",
    """CREATE TABLE "sitePageZoom" ("site" TEXT PRIMARY KEY NOT NULL, "zoom" DOUBLE NOT NULL)""",
    """CREATE TABLE "sitePageAppearance" ("site" TEXT PRIMARY KEY NOT NULL, "appearance" TEXT NOT NULL)""",
    """CREATE TABLE "cookieBannersOff" ("site" TEXT PRIMARY KEY NOT NULL)""",
    """CREATE TABLE "siteHiddenItems" ("site" TEXT PRIMARY KEY NOT NULL, "selectors" TEXT NOT NULL, "changed" DOUBLE NOT NULL)""",
    """CREATE TABLE "syncOutbox" ("revision" INTEGER PRIMARY KEY AUTOINCREMENT, "kind" TEXT NOT NULL, "key" TEXT NOT NULL, "changedAt" DATETIME NOT NULL, UNIQUE ("kind", "key") ON CONFLICT REPLACE)""",
    """CREATE TABLE "syncRecord" ("kind" TEXT NOT NULL, "key" TEXT NOT NULL, "recordName" TEXT NOT NULL UNIQUE, "systemFields" BLOB, "lastHash" TEXT, "modifiedAt" DATETIME, PRIMARY KEY ("kind", "key"))""",
    """CREATE TABLE "syncLoser" ("recordName" TEXT PRIMARY KEY NOT NULL, "winnerName" TEXT NOT NULL)""",
    """CREATE TABLE "syncHistoryClear" ("id" TEXT PRIMARY KEY NOT NULL, "url" TEXT, "fromDate" DATETIME, "toDate" DATETIME NOT NULL)""",
    """CREATE TABLE "syncExcluded" ("kind" TEXT NOT NULL, "key" TEXT NOT NULL, PRIMARY KEY ("kind", "key"))""",
    """CREATE TABLE "syncDevice" ("id" TEXT PRIMARY KEY NOT NULL, "name" TEXT NOT NULL, "kind" TEXT NOT NULL, "updatedAt" DATETIME NOT NULL, "tabs" BLOB NOT NULL)""",
    """CREATE TABLE "syncState" ("key" TEXT PRIMARY KEY NOT NULL, "value" BLOB NOT NULL)""",
)

/** Content of the two history indexes, as FTS5 would read it back. */
private fun searchTables() = listOf(
    "CREATE VIEW historyRankedContent AS\nSELECT searchOrder, title, address, ${HistorySearchIndex.lead("address")} AS lead FROM historyPlace",
    """
    |CREATE VIRTUAL TABLE historyRanked USING fts5(
    |    title, address, content='historyRankedContent', content_rowid='searchOrder',
    |    tokenize='unicode61 remove_diacritics 2', prefix='1 2 3 4')
    """.trimMargin(),
    """
    |CREATE VIRTUAL TABLE historyLead USING fts5(
    |    lead, content='historyRankedContent', content_rowid='searchOrder',
    |    tokenize='unicode61 remove_diacritics 2', prefix='1 2 3 4 5 6 7 8')
    """.trimMargin(),
    """CREATE VIRTUAL TABLE "readingListSearch" USING fts5(title, address, tokenize='''unicode61'' ''remove_diacritics'' ''2''', content='readingListItem', content_rowid='id', prefix='1 2')""",
    """CREATE VIRTUAL TABLE "tabSearch" USING fts5(title, url, tokenize='''unicode61'' ''remove_diacritics'' ''2''', content='tab', prefix='2')""",
)

private fun indexes() = listOf(
    """CREATE INDEX "historyVisit_on_url" ON "historyVisit"("url")""",
    """CREATE INDEX "historyVisit_on_visitedAt" ON "historyVisit"("visitedAt")""",
    """CREATE INDEX historyPlace_on_address ON historyPlace(address COLLATE NOCASE)""",
    """CREATE INDEX "historyPlace_on_frecency" ON "historyPlace"("frecency")""",
    """CREATE UNIQUE INDEX historyPlace_on_searchOrder ON historyPlace(searchOrder)""",
    "CREATE INDEX historyPlace_sites ON historyPlace(address)\n" +
        "WHERE instr(address, '/') = 0 AND instr(address, '?') = 0",
    """CREATE INDEX "inputHistory_on_url" ON "inputHistory"("url")""",
    """CREATE INDEX "trackerBlock_on_lastBlockedAt" ON "trackerBlock"("lastBlockedAt")""",
    """CREATE INDEX "favorite_on_position" ON "favorite"("position")""",
    """CREATE INDEX "tab_on_isArchived_archivedAt" ON "tab"("isArchived", "archivedAt")""",
    """CREATE INDEX "tab_on_isArchived_position" ON "tab"("isArchived", "position")""",
    """CREATE INDEX "closedTab_on_batchID" ON "closedTab"("batchID")""",
    """CREATE INDEX "favicon_on_updatedAt" ON "favicon"("updatedAt")""",
    """CREATE INDEX "downloadEntry_on_finishedAt" ON "downloadEntry"("finishedAt")""",
    """CREATE INDEX "readingListItem_on_readAt_addedAt" ON "readingListItem"("readAt", "addedAt")""",
    """CREATE INDEX "package_on_receivedAt_savedAt" ON "package"("receivedAt", "savedAt")""",
    """CREATE INDEX "syncLoser_on_winnerName" ON "syncLoser"("winnerName")""",
)

private fun triggers() = historyTriggers() +
    searchTriggers("readingListSearch", content = "readingListItem", rowID = "id", columns = listOf("title", "address")) +
    searchTriggers("tabSearch", content = "tab", rowID = "rowid", columns = listOf("title", "url")) +
    syncTriggers()

/** They keep `searchOrder` and the two indexes in step with every write to `historyPlace`. */
private fun historyTriggers(): List<String> {
    fun add(id: String) = """
        |INSERT INTO historyRanked(rowid, title, address) SELECT searchOrder, title, address FROM historyPlace WHERE id = $id;
        |INSERT INTO historyLead(rowid, lead) SELECT searchOrder, ${HistorySearchIndex.lead("address")} FROM historyPlace WHERE id = $id;
    """.trimMargin()
    // `old` holds the values that the entries were made from.
    val remove = """
        |INSERT INTO historyRanked(historyRanked, rowid, title, address)
        |    SELECT 'delete', old.searchOrder, old.title, old.address WHERE old.searchOrder IS NOT NULL;
        |INSERT INTO historyLead(historyLead, rowid, lead)
        |    SELECT 'delete', old.searchOrder, ${HistorySearchIndex.lead("old.address")} WHERE old.searchOrder IS NOT NULL;
    """.trimMargin()
    val place = "UPDATE historyPlace SET searchOrder = ${HistorySearchIndex.order("new.frecency")} WHERE id = new.id;"
    return listOf(
        "CREATE TRIGGER historyRanked_ai AFTER INSERT ON historyPlace BEGIN\n    $place\n    ${add("new.id")}\nEND",
        "CREATE TRIGGER historyRanked_ad AFTER DELETE ON historyPlace WHEN old.searchOrder IS NOT NULL BEGIN\n    $remove\nEND",
        // One of these two runs for a change of the title, the address or the frecency, never both.
        "CREATE TRIGGER historyRanked_frecency AFTER UPDATE OF frecency ON historyPlace\n" +
            "WHEN new.frecency IS NOT old.frecency BEGIN\n    $remove\n    $place\n    ${add("new.id")}\nEND",
        "CREATE TRIGGER historyRanked_text AFTER UPDATE OF title, address ON historyPlace\n" +
            "WHEN new.frecency IS old.frecency AND old.searchOrder IS NOT NULL BEGIN\n    $remove\n    ${add("new.id")}\nEND",
    )
}

/** They keep the search table [name] in step with the table [content]. */
private fun searchTriggers(name: String, content: String, rowID: String, columns: List<String>): List<String> {
    val search = quotedIdentifier(name)
    val source = listOf(rowID) + columns
    val into = (listOf("rowid") + columns).joinToString(transform = ::quotedIdentifier)
    val add = "INSERT INTO $search($into) VALUES (${source.joinToString { "new." + quotedIdentifier(it) }});"
    val remove = "INSERT INTO $search($search, $into) VALUES('delete', ${source.joinToString { "old." + quotedIdentifier(it) }});"
    fun trigger(end: String, event: String, body: String) =
        "CREATE TRIGGER ${quotedIdentifier("__${name}_$end")} AFTER $event ON ${quotedIdentifier(content)} BEGIN\n    $body\nEND"
    return listOf(trigger("ai", "INSERT", add), trigger("ad", "DELETE", remove), trigger("au", "UPDATE", "$remove\n    $add"))
}

/**
 * Each marks one thing for the next send, in `syncOutbox`: only while this database syncs ([SyncFlags]). The last three run always: what is
 * deleted here is no longer kept from the account, so when it is added again it is a new thing.
 */
private fun syncTriggers(): List<String> {
    fun mark(kind: String, key: String) =
        "INSERT OR REPLACE INTO syncOutbox (kind, key, changedAt) VALUES ('$kind', $key, strftime('%Y-%m-%d %H:%M:%f', 'now'));"
    fun trigger(name: String, event: String, table: String, body: String, condition: String? = null) =
        "CREATE TRIGGER sync_$name AFTER $event ON $table WHEN plain_sync_tracking()${condition?.let { " AND ($it)" }.orEmpty()} BEGIN $body END"
    fun release(name: String, table: String, kind: String, key: String) =
        "CREATE TRIGGER sync_excluded_${name}_ad AFTER DELETE ON ${quotedIdentifier(table)} BEGIN " +
            "DELETE FROM syncExcluded WHERE kind = '$kind' AND key = old.$key; END"
    val order = mark("favoritesOrder", "''")
    val device = mark("device", "''")
    return listOf(
        trigger("favorite_ai", "INSERT", "favorite", mark("favorite", "new.url") + order),
        trigger("favorite_ad", "DELETE", "favorite", mark("favorite", "old.url") + order),
        trigger("favorite_title", "UPDATE OF title", "favorite", mark("favorite", "new.url")),
        trigger("favorite_position", "UPDATE OF position", "favorite", order, "old.position IS NOT new.position"),
        trigger("reading_ai", "INSERT", "readingListItem", mark("readingItem", "new.url")),
        trigger("reading_ad", "DELETE", "readingListItem", mark("readingItem", "old.url")),
        trigger("reading_au", "UPDATE OF title, siteName, excerpt, addedAt, readAt", "readingListItem", mark("readingItem", "new.url")),
        trigger("visit_ai", "INSERT", "historyVisit", mark("historyPage", "new.url")),
        trigger("visit_ad", "DELETE", "historyVisit", mark("historyPage", "old.url")),
        trigger("visit_title", "UPDATE OF title", "historyVisit", mark("historyPage", "new.url")),
        trigger("profile_ai", "INSERT", "profile", mark("profile", "new.id")),
        trigger("profile_ad", "DELETE", "profile", mark("profile", "old.id")),
        trigger("profile_au", "UPDATE OF name, position", "profile", mark("profile", "new.id")),
        // The open tabs of this phone: any change of one, and one that comes or goes.
        trigger("tab_ai", "INSERT", "tab", device, "NOT new.isArchived"),
        trigger("tab_ad", "DELETE", "tab", device, "NOT old.isArchived"),
        trigger("tab_au", "UPDATE OF url, title, isArchived, lastActiveAt, profileID", "tab", device, "NOT new.isArchived OR NOT old.isArchived"),
        trigger("package_ai", "INSERT", "\"package\"", mark("package", "new.key")),
        trigger("package_ad", "DELETE", "\"package\"", mark("package", "old.key")),
        trigger("package_au", "UPDATE OF code, carrier, name, savedAt, receivedAt, sourceURL, sourceTitle", "\"package\"", mark("package", "new.key")),
        release("favorite", "favorite", "favorite", "url"),
        release("reading", "readingListItem", "readingItem", "url"),
        release("package", "package", "package", "key"),
    )
}

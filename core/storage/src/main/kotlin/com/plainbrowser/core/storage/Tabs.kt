package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ClosedTab
import com.plainbrowser.core.browsercore.ClosedTabBatch
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.SplitsJson
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabSession
import com.plainbrowser.core.browsercore.TabThumbnail
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowSession
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.uuidOrNull
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.RecordTable
import com.plainbrowser.core.sqlite.Records
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.decodeOrNull
import java.util.TreeMap
import java.util.UUID
import kotlin.time.Instant

// The rows of the tabs, as iOS has them (Storage/Tabs.swift). Ids are text in capitals.

/** A tab: an open one, or one in the archive. */
internal data class TabRecord(
    val entry: TabEntry,
    /** Its place among the window's open tabs. */
    val position: Int,
    val isArchived: Boolean = false,
    val archivedAt: Instant? = null,
    /** Null in the archive, and in rows from before there were windows. */
    val windowID: WindowID? = null,
) {
    companion object : Records<TabRecord>(
        RecordTable(
            "tab",
            listOf("id", "url", "title", "position", "lastActiveAt", "isArchived", "archivedAt", "windowID", "openerID", "isPinned", "createdAt",
                "thumbnailFile", "thumbnailRevision", "profileID"),
            listOf("id"),
            listOf("url", "title", "position", "lastActiveAt", "isArchived", "archivedAt", "windowID", "openerID", "isPinned", "createdAt",
                "thumbnailFile", "thumbnailRevision", "profileID"),
        ),
    ) {
        override fun decode(row: Row): TabRecord {
            val lastActiveAt = row.decode(DatabaseType.instant, 4)
            return TabRecord(
                TabEntry(
                    id = row.decode(DatabaseType.uuid, 0), url = row.text(1), title = row.text(2), openerID = row.decodeOrNull(DatabaseType.uuid, 8),
                    isPinned = row.decode(DatabaseType.boolean, 9), profileID = row.decode(DatabaseType.uuid, 13),
                    createdAt = row.decodeOrNull(DatabaseType.instant, 10) ?: lastActiveAt, lastActiveAt = lastActiveAt, thumbnail = row.thumbnail(11),
                ),
                position = row.decode(DatabaseType.int, 3), isArchived = row.decode(DatabaseType.boolean, 5),
                archivedAt = row.decodeOrNull(DatabaseType.instant, 6), windowID = row.decodeOrNull(DatabaseType.uuid, 7),
            )
        }

        override fun encode(record: TabRecord) = record.entry.run {
            listOf(
                id.iosText, url, title, record.position, lastActiveAt, record.isArchived, record.archivedAt, record.windowID?.iosText, openerID?.iosText,
                isPinned, createdAt, thumbnail?.fileName, thumbnail?.revision, profileID.iosText,
            )
        }
    }
}

/** The picture's file and its revision, from [column] and the one after it. */
private fun Row.thumbnail(column: Int) =
    text(column)?.let { TabThumbnail(it, decodeOrNull(DatabaseType.int, column + 1) ?: 0) }

internal data class ProfileRecord(val profile: Profile, val position: Int) {
    companion object : Records<ProfileRecord>(RecordTable("profile", listOf("id", "name", "position"), listOf("id"), listOf("name", "position"))) {
        override fun decode(row: Row) =
            ProfileRecord(Profile(row.decode(DatabaseType.uuid, 0), row.decode(DatabaseType.text, 1)), row.decode(DatabaseType.int, 2))

        override fun encode(record: ProfileRecord) = listOf(record.profile.id.iosText, record.profile.name, record.position)
    }
}

/** What a window shows. Its tabs are in their own rows. */
internal data class TabWindowRecord(val window: WindowSession, val position: Int) {
    companion object : Records<TabWindowRecord>(
        RecordTable(
            "tabWindow", listOf("id", "position", "panes", "focusedPane", "profileID", "splits"), listOf("id"),
            listOf("position", "panes", "focusedPane", "profileID", "splits"),
        ),
    ) {
        override fun decode(row: Row) = TabWindowRecord(
            WindowSession(
                id = row.decode(DatabaseType.uuid, 0), tabIDs = emptyList(), panes = row.decode(DatabaseType.text, 2).split(",").map(::uuidOrNull),
                focusedPane = row.decode(DatabaseType.int, 3), profileID = row.decode(DatabaseType.uuid, 4),
                splits = SplitsJson.decode(row.decode(DatabaseType.text, 5)),
            ),
            row.decode(DatabaseType.int, 1),
        )

        override fun encode(record: TabWindowRecord) = record.window.run {
            listOf(id.iosText, record.position, panes.joinToString(",") { it?.iosText.orEmpty() }, focusedPane, profileID.iosText, SplitsJson.encode(splits))
        }
    }
}

/** One tab of a closed batch. The rows' own order is that of the batches. */
internal data class ClosedTabRecord(val batchID: UUID, val position: Int, val closedAt: Instant, val tab: ClosedTab, val rowID: Long? = null) {
    companion object : Records<ClosedTabRecord>(
        RecordTable(
            "closedTab",
            listOf("rowID", "batchID", "tabPosition", "closedAt", "id", "windowID", "windowIndex", "previousTabID", "pane", "wasFocused", "splitID",
                "splitSide", "splitFocused", "url", "title", "openerID", "isPinned", "createdAt", "lastActiveAt", "thumbnailFile", "thumbnailRevision",
                "profileID"),
            listOf("rowID"),
            listOf("batchID", "tabPosition", "closedAt", "id", "windowID", "windowIndex", "previousTabID", "pane", "wasFocused", "url", "title",
                "openerID", "isPinned", "createdAt", "lastActiveAt", "thumbnailFile", "thumbnailRevision", "profileID", "splitID", "splitSide",
                "splitFocused"),
        ),
    ) {
        override fun decode(row: Row) = ClosedTabRecord(
            row.decode(DatabaseType.uuid, 1), row.decode(DatabaseType.int, 2), row.decode(DatabaseType.instant, 3),
            ClosedTab(
                TabEntry(
                    id = row.decode(DatabaseType.uuid, 4), url = row.text(13), title = row.text(14), openerID = row.decodeOrNull(DatabaseType.uuid, 15),
                    isPinned = row.decode(DatabaseType.boolean, 16), profileID = row.decode(DatabaseType.uuid, 21),
                    createdAt = row.decode(DatabaseType.instant, 17), lastActiveAt = row.decode(DatabaseType.instant, 18), thumbnail = row.thumbnail(19),
                ),
                windowID = row.decode(DatabaseType.uuid, 5), index = row.decode(DatabaseType.int, 6),
                previousTabID = row.decodeOrNull(DatabaseType.uuid, 7), pane = row.decodeOrNull(DatabaseType.int, 8),
                wasFocused = row.decode(DatabaseType.boolean, 9), splitID = row.decodeOrNull(DatabaseType.uuid, 10),
                splitSide = row.decodeOrNull(DatabaseType.int, 11), splitFocused = row.decode(DatabaseType.boolean, 12),
            ),
            row.long(0),
        )

        override fun encode(record: ClosedTabRecord) = record.tab.run {
            listOf(
                record.rowID, record.batchID.iosText, record.position, record.closedAt, entry.id.iosText, windowID.iosText, index, previousTabID?.iosText,
                pane, wasFocused, splitID?.iosText, splitSide, splitFocused, entry.url, entry.title, entry.openerID?.iosText, entry.isPinned,
                entry.createdAt, entry.lastActiveAt, entry.thumbnail?.fileName, entry.thumbnail?.revision, entry.profileID.iosText,
            )
        }
    }
}

/**
 * The stored session: windows, their open tabs, the recently closed batches and the profiles. The archive is not read. [phoneStart] is that of
 * [WindowTasks]. One row that cannot be read fails the whole read: a session with a hole in it would be written back.
 */
internal fun readTabSession(db: Database, phoneStart: String): TabSession {
    val tabs = TabRecord.fetchAll(
        db, """SELECT ${TabRecord.table.projection} FROM "tab" WHERE "isArchived" = ? ORDER BY "position"""", arguments(false),
    )
    val tabsOf = HashMap<WindowID, MutableList<TabID>>()
    for (tab in tabs) if (tab.windowID != null) tabsOf.getOrPut(tab.windowID, ::ArrayList) += tab.entry.id
    val tasks = WindowTasks.read(db, phoneStart)
    val marked = db.fetchAll("SELECT windowID FROM androidWindowWithoutTask") { uuidOrNull(it.text(0).orEmpty()) }.toSet()
    val windows = TabWindowRecord.fetchAll(db, """SELECT ${TabWindowRecord.table.projection} FROM "tabWindow" ORDER BY "position"""").map {
        it.window.copy(tabIDs = tabsOf[it.window.id].orEmpty(), task = tasks[it.window.id], isWithoutTask = it.window.id in marked)
    }
    val profiles = ProfileRecord.fetchAll(db, """SELECT ${ProfileRecord.table.projection} FROM "profile" ORDER BY "position"""").map { it.profile }
    val batches = ArrayList<ClosedTabBatch>()
    for (row in ClosedTabRecord.fetchAll(db, """SELECT ${ClosedTabRecord.table.projection} FROM "closedTab" ORDER BY "rowID"""")) {
        val last = batches.lastOrNull()
        if (last?.id == row.batchID) batches[batches.lastIndex] = last.copy(tabs = last.tabs + row.tab)
        else batches += ClosedTabBatch(row.batchID, row.closedAt, listOf(row.tab))
    }
    return TabSession(windows, tabs.map { it.entry }, batches, profiles)
}

/** Where the private tabs are. A row that cannot be read fails the read, like one of the session. */
internal fun readPrivateRows(db: Database): PrivateRows {
    val rows = HashMap<TabID, PrivateRow>()
    // One answer for each window and file, not one for each tab.
    val groups = db.fetchAll("SELECT windowID, file, group_concat(tabID) FROM androidPrivateTab GROUP BY windowID, file") {
        PrivateRow(it.decode(DatabaseType.uuid, 0), it.decode(DatabaseType.int, 1)) to it.text(2)!!
    }
    for ((row, tabs) in groups) for (tab in tabs.split(',')) rows[UUID.fromString(tab)] = row
    return rows
}

/** Only those that changed. A save puts all tabs of a file into a new one: that is one statement. */
internal fun writePrivateRows(rows: PrivateRows, before: PrivateRows, db: Database) {
    // Where all tabs of a file are now, the highest number first: what has moved to a higher one is not moved again. 0: not in one.
    val moves = TreeMap<Int, Int>(reverseOrder())
    for ((tab, was) in before) {
        val row = rows[tab]
        if (row != null) moves.merge(was.file, row.file) { one, other -> if (one == other) one else 0 }
        else db.execute("DELETE FROM androidPrivateTab WHERE tabID = ?", arguments(tab.iosText))
    }
    moves.entries.removeAll { (file, next) -> next <= file }
    for ((file, next) in moves) db.cachedStatement("UPDATE androidPrivateTab SET file = ? WHERE file = ?").execute(arguments(next, file))
    for ((tab, row) in rows) {
        val was = before[tab]
        if (was?.window == row.window && (moves[was.file] ?: was.file) == row.file) continue
        db.cachedStatement("INSERT OR REPLACE INTO androidPrivateTab VALUES (?, ?, ?)").execute(arguments(tab.iosText, row.window.iosText, row.file))
    }
}

/** A tab in the archive, for its screen and its search. */
data class ArchivedTab(val entry: TabEntry, val archivedAt: Instant) {
    val id: TabID get() = entry.id
}

/** [profile] null: of every profile. */
internal class ArchiveFilter(profile: ProfileID?) {
    val sql = if (profile == null) """"isArchived" = ?""" else """("isArchived" = ?) AND ("profileID" = ?)"""
    val arguments = if (profile == null) arguments(true) else arguments(true, profile.iosText)
}

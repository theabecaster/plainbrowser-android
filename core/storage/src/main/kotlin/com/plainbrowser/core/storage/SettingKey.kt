package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.ColumnType
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

/**
 * Every name in the table `setting`: one text each. Nothing reads or writes the table but through these, so each name has said on which side of
 * Clear History and Data it stands (docs/plan/04, D15).
 */
internal enum class SettingKey(val text: String, val isCleared: Boolean = false) {
    SearchEngine("searchEngine"),
    CustomEngine("customSearchEngine"),
    TabLayout("tabLayout"),
    ArchiveAfter("archiveAfter"),
    Appearance("appearance"),
    PageAppearance("pageAppearance"),

    /** Sites that may open pop-ups by themselves, one on each line. */
    PopupSites("popupsAllowedSites", isCleared = true),

    /** Sites where the person chose Open Anyway on a page that Plain blocked, one on each line. */
    OpenedPages("openedBlockedPages", isCleared = true),

    /** The link of a friend that still has to be opened. Messages brings its use. */
    PendingFriend("PlainPendingFriend", isCleared = true),

    /** The install referrer of the store was read, so it is never asked again. Its step brings its use. */
    InstallReferrerRead("PlainInstallReferrerRead"),

    /** When the last pass of maintenance was, in seconds since 1970. */
    LastMaintenance("maintenance.lastRun"),

    /** When the picks of the address bar aged last, in the same way. Without it [LastMaintenance] says it. */
    PicksAged("androidPicksAged"),

    /** There while a compaction is due. The iPhone passes over the names it does not know. */
    CompactionDue("androidCompactionDue"),

    /** [WindowTasks]. */
    WindowTasks("androidWindowTasks");

    /** Null when there is none, or something else than a text. */
    fun read(db: Database): String? = db.cachedStatement("SELECT value FROM setting WHERE key = ?")
        .fetchOne(arguments(text)) { row -> if (row.type(0) == ColumnType.TEXT) row.text(0) else null }

    fun write(db: Database, value: String) =
        db.cachedStatement("INSERT INTO setting (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value")
            .execute(arguments(text, value))

    fun delete(db: Database) = db.cachedStatement("DELETE FROM setting WHERE key = ?").execute(arguments(text))
}

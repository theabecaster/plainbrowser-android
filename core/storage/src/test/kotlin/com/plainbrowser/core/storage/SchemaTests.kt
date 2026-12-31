package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * iOS's `SchemaGoldenTests` over iOS's own file. Every table of the iPhone is here, so nothing is taken out of that file; only the tables of
 * Android and its two migrations are taken out of ours, by name (docs/plan/04, D7).
 */
class SchemaTests {
    /** What only Android has, written down a second time on purpose. */
    private val androidTables = mapOf(
        "androidHints" to """CREATE TABLE "androidHints" ("name" TEXT PRIMARY KEY NOT NULL, "value" TEXT NOT NULL, "date" DATETIME)""",
        "androidWindowWithoutTask" to """CREATE TABLE "androidWindowWithoutTask" ("windowID" TEXT PRIMARY KEY NOT NULL)""",
        "androidPrivateTab" to """CREATE TABLE "androidPrivateTab" ("tabID" TEXT PRIMARY KEY NOT NULL, "windowID" TEXT NOT NULL, "file" INTEGER NOT NULL)""",
        "androidPostFrame" to
            """CREATE TABLE "androidPostFrame" ("number" INTEGER PRIMARY KEY AUTOINCREMENT, "tabID" TEXT NOT NULL UNIQUE, "post" TEXT NOT NULL, "showsPost" BOOLEAN NOT NULL)""",
        "androidPostOpener" to
            """CREATE TABLE "androidPostOpener" ("tabID" TEXT PRIMARY KEY NOT NULL, "conversationID" TEXT NOT NULL, "messageID" TEXT NOT NULL)""",
        "androidAddress" to """CREATE TABLE "androidAddress" ("id" TEXT PRIMARY KEY NOT NULL, "fields" TEXT NOT NULL, "changedAt" DATETIME NOT NULL)""",
    )
    private val androidMigrations = setOf("android.baseline.v21", "android.1.tables", "android.2.privateTabs")

    private val searches = listOf("historyRanked", "historyLead", "tabSearch", "readingListSearch")

    internal fun drift(db: Database) = SchemaSnapshot.ofIOS().differences(SchemaSnapshot.read(db).without(androidTables.keys, androidMigrations))

    @Test
    fun freshSchemaMatchesTheGolden() = withDatabase { database ->
        val ios = SchemaSnapshot.ofIOS()
        assertEquals(129 to 31, ios.objects.size to ios.migrations.size)
        assertEquals("", database.writer.read(::drift).joinToString("\n"))
    }

    @Test
    fun aProfilesDatabaseHasTheSameSchema() = withFolder { folder ->
        val databases = Databases(RestoreGate.NothingToRestore) { folder }
        val profile = databases.database(UUID.randomUUID())!!
        assertEquals("", profile.writer.read(::drift).joinToString("\n"))
        assertEquals(databases.main().writer.read(SchemaSnapshot::read), profile.writer.read(SchemaSnapshot::read))
    }

    @Test
    fun androidHasSixTablesOfItsOwn() = withDatabase { database ->
        val ours = database.writer.read(SchemaSnapshot::read)
        val own = ours.objects.filter { it.name.startsWith("android") }
        assertEquals(androidTables, own.associate { it.name to it.sql })
        assertTrue(own.all { it.type == "table" })
        assertEquals(ours.migrations, SchemaSnapshot.ofIOS().migrations + androidMigrations)
    }

    /** The comparison itself: each kind of drift is seen, and its line names the table. */
    @Test
    fun aDriftIsSeenAndNamesItsTable() {
        val drifts = mapOf(
            "DROP INDEX favorite_on_position" to "table favorite: the index favorite_on_position is missing",
            "ALTER TABLE package ADD COLUMN extra TEXT" to "table package: the table package differs",
            "ALTER TABLE tab RENAME COLUMN isPinned TO pinned" to "table tab: the table tab differs",
            "CREATE INDEX more ON setting(value)" to "table setting: the index more is not iOS's",
            "CREATE TABLE stranger (x)" to "table stranger: the table stranger is not iOS's",
            "DROP TRIGGER sync_visit_ai" to "table historyVisit: the trigger sync_visit_ai is missing",
            "DROP TABLE syncLoser" to "table syncLoser: the table syncLoser is missing",
            "DELETE FROM grdb_migrations WHERE identifier = 'v20.requeuePackages'" to "the migrations differ",
        )
        for ((sql, line) in drifts) withDatabase { database ->
            database.writer.write { it.execute(sql) }
            val seen = database.writer.read(::drift)
            assertTrue(seen.any { it.startsWith(line) }, "$sql: $seen")
        }
    }

    /** One-time repairs of older versions count as done and did not run: there is no row in a new database. */
    @Test
    fun aNewDatabaseIsEmpty() = withDatabase { database ->
        database.writer.read { db ->
            val tables = db.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND sql NOT LIKE '%WITHOUT ROWID%'")
                .filter { name -> searches.none { name.startsWith(it) } && name != "grdb_migrations" && name != "sqlite_sequence" }
            assertEquals(35, tables.size)
            assertEquals(emptyList<String>(), tables.filter { db.long("SELECT count(*) FROM \"$it\"") > 0 })
        }
    }

    /** iOS's `everyIndexIsConsistentAfterWrites`, over rows that every trigger of the search tables has written, changed and removed. */
    @Test
    fun everyIndexIsConsistentAfterWrites() = withDatabase { database ->
        database.writer.write { db ->
            db.execute(
                """
                INSERT INTO historyPlace (url, address, title, visitCount, lastVisitedAt, frecency) VALUES
                    ('https://github.com/a', 'github.com/a', 'Café', 1, '2026-01-01 00:00:00.000', 230.5),
                    ('https://b.example/', 'b.example', 'Second', 1, '2026-01-01 00:00:00.000', 230.5),
                    ('https://c.example/', 'c.example', NULL, 1, '2026-01-01 00:00:00.000', 231.0),
                    ('https://d.example/', '-.-', 'No word', 1, '2026-01-01 00:00:00.000', 229.0);
                UPDATE historyPlace SET frecency = 232.0 WHERE address = 'b.example';
                UPDATE historyPlace SET title = 'Gone away' WHERE address = 'c.example';
                DELETE FROM historyPlace WHERE address = '-.-';
                INSERT INTO tab (id, url, title, position, lastActiveAt) VALUES ('a', 'https://t.example/', 'Tab', 0, '2026-01-01 00:00:00.000'), ('b', NULL, 'Other', 1, '2026-01-01 00:00:00.000');
                UPDATE tab SET title = 'Recipes' WHERE id = 'a';
                DELETE FROM tab WHERE id = 'b';
                INSERT INTO readingListItem (url, address, title, addedAt) VALUES ('https://r.example/', 'r.example', 'Read', '2026-01-01 00:00:00.000'), ('https://s.example/', 's.example', 'Skip', '2026-01-01 00:00:00.000');
                UPDATE readingListItem SET title = 'Later' WHERE address = 'r.example';
                DELETE FROM readingListItem WHERE address = 's.example';
                """,
            )
            // With `rank` 1 the content is compared too.
            for (search in searches) db.execute("INSERT INTO $search($search, rank) VALUES ('integrity-check', 1)")
            fun addresses(search: String, words: String) =
                db.texts("SELECT address FROM historyPlace JOIN (SELECT rowid AS place FROM $search WHERE $search MATCH '$words') ON searchOrder = place ORDER BY searchOrder")
            // The highest frecency first, and a page that got a higher one moved up.
            assertEquals(listOf("b.example", "c.example"), addresses("historyRanked", "example"))
            assertEquals(listOf("github.com/a"), addresses("historyRanked", "cafe"))
            // Its first word alone, not those behind it.
            assertEquals(listOf("github.com/a"), addresses("historyLead", "github"))
            assertEquals(emptyList<String>(), addresses("historyLead", "com"))
            assertEquals(1, db.long("SELECT count(*) FROM tabSearch WHERE tabSearch MATCH 'recipes'"))
            assertEquals(1, db.long("SELECT count(*) FROM readingListSearch WHERE readingListSearch MATCH 'later'"))
        }
    }

    /** iOS's `TriggerWrites`, in SQL: what each write marks while the database syncs. Without sync the same writes mark nothing. */
    @Test
    fun everySyncTriggerMarksOnlyWhileTheDatabaseSyncs() {
        val now = "'2026-01-01 00:00:00.000'"
        val writes = listOf(
            "INSERT INTO favorite (url, position) VALUES ('f', 0)" to listOf("favorite f", "favoritesOrder "),
            "UPDATE favorite SET title = 'T'" to listOf("favorite f"),
            "UPDATE favorite SET position = 3" to listOf("favoritesOrder "),
            "UPDATE favorite SET position = 3" to emptyList(),
            "DELETE FROM favorite" to listOf("favorite f", "favoritesOrder "),
            "INSERT INTO readingListItem (url, address, addedAt) VALUES ('r', 'r', $now)" to listOf("readingItem r"),
            "UPDATE readingListItem SET readAt = $now" to listOf("readingItem r"),
            "UPDATE readingListItem SET copyLength = 1" to emptyList(),
            "DELETE FROM readingListItem" to listOf("readingItem r"),
            "INSERT INTO historyVisit (url, visitedAt) VALUES ('v', $now)" to listOf("historyPage v"),
            "UPDATE historyVisit SET title = 'T'" to listOf("historyPage v"),
            "DELETE FROM historyVisit" to listOf("historyPage v"),
            "INSERT INTO profile (id, name, position) VALUES ('p', 'Work', 1)" to listOf("profile p"),
            "UPDATE profile SET name = 'Home'" to listOf("profile p"),
            "DELETE FROM profile" to listOf("profile p"),
            "INSERT INTO tab (id, position, lastActiveAt) VALUES ('t', 0, $now)" to listOf("device "),
            "UPDATE tab SET position = 1" to emptyList(),
            "UPDATE tab SET isArchived = 1" to listOf("device "),
            "UPDATE tab SET title = 'T'" to emptyList(),
            "DELETE FROM tab" to emptyList(),
            "INSERT INTO package (key, code, carrier, name, savedAt) VALUES ('k', 'c', 'ups', 'Shoes', $now)" to listOf("package k"),
            "UPDATE package SET name = 'Boots'" to listOf("package k"),
            "DELETE FROM package" to listOf("package k"),
        )
        for (syncs in listOf(true, false)) withDatabase { database ->
            database.syncFlags.isTracking = syncs
            for ((sql, marks) in writes) database.writer.write { db ->
                db.execute("DELETE FROM syncOutbox")
                db.execute(sql)
                assertEquals(if (syncs) marks else emptyList(), db.texts("SELECT kind || ' ' || key FROM syncOutbox ORDER BY kind, key"), "$sql, syncs: $syncs")
            }
        }
    }

    /** iOS's `v18.syncExcludedRelease`: what is deleted here is no longer kept from the account, also while nothing syncs. */
    @Test
    fun whatIsDeletedIsNoLongerExcluded() = withDatabase { database ->
        database.writer.write { db ->
            db.execute(
                """
                INSERT INTO favorite (url, position) VALUES ('x', 0);
                INSERT INTO readingListItem (url, address, addedAt) VALUES ('x', 'x', '2026-01-01 00:00:00.000');
                INSERT INTO package (key, code, carrier, name, savedAt) VALUES ('x', 'x', 'ups', 'x', '2026-01-01 00:00:00.000');
                INSERT INTO syncExcluded (kind, key) VALUES ('favorite', 'x'), ('readingItem', 'x'), ('package', 'x'), ('profile', 'x');
                """,
            )
            for ((table, left) in listOf("favorite" to 3L, "readingListItem" to 2L, "package" to 1L)) {
                db.execute("DELETE FROM $table")
                assertEquals(left, db.long("SELECT count(*) FROM syncExcluded"), table)
            }
        }
    }

    /** Whoever notes a tab's post again makes it the newest, and there is one row for a tab. */
    @Test
    fun aNotedPostReplacesTheTabsLastOne() = withDatabase { database ->
        database.writer.write { db ->
            for (tab in listOf("a", "b", "a")) db.execute("INSERT OR REPLACE INTO androidPostFrame (tabID, post, showsPost) VALUES ('$tab', '{}', 1)")
            assertEquals(listOf("b", "a"), db.texts("SELECT tabID FROM androidPostFrame ORDER BY number"))
        }
    }
}

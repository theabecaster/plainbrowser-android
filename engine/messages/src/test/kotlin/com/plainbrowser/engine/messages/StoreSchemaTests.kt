package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.DatabasePool
import com.plainbrowser.core.sqlite.NewerDatabaseException
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A store in a folder of its own, for one test. */
internal fun withStoreFolder(body: suspend (File) -> Unit) {
    val folder = Files.createTempDirectory("messages-store").toFile()
    try { runBlocking { body(folder.resolve("Messages")) } } finally { folder.deleteRecursively() }
}

internal fun withStore(body: suspend (MessagesStore) -> Unit) = withStoreFolder { folder ->
    val store = MessagesStore.open(folder)
    try { body(store) } finally { store.close() }
}

internal fun Database.texts(sql: String) = fetchAll(sql) { it.text(0) }
internal fun Database.long(sql: String) = fetchOne(sql) { it.long(0) }

/** The store against the recorded end of the iPhone's migrations, `contract/vectors/messages/store/`. */
class StoreSchemaTests {
    private val recorded = Recorded.file("vectors/messages/store/schema.json")
    private val androidMigrations = listOf("android.baseline.m28", "android.1.notifications", "android.2.failures", "android.3.queue", "android.4.waiting")
    /** What only Android has, by name and nothing else. */
    private val androidTables = setOf("android_row", "android_row_gone", "android_countdown", "android_deadline", "android_held_commit", "android_held_envelope", "android_queue", "android_held_commit_for", "android_held_envelope_for", "android_held_envelope_version", "android_held_by", "android_unopened")
    /** Its indexes and triggers of the iPhone's tables. */
    private val androidIndexes = setOf("android_receive_failure_on_sender", "android_receive_failure_on_unseen", "android_held_envelope_on_chat", "android_held_envelope_on_name", "android_held_envelope_in", "android_held_envelope_out", "android_receive_failure_unseen")
    private val ownIndexes = setOf("android_held_commit_for_on_account", "android_held_envelope_for_on_account", "android_held_envelope_version_in_chat", "android_unopened_on_message")

    private fun Database.schema() =
        fetchAll("SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name") { row -> List(4) { row.text(it) } }

    @Test fun aNewStoreIsTheIPhones() = withStore { store ->
        val expected = recorded.lists("objects")
        assertEquals(148 to 33, expected.size to recorded.texts("migrations").size)
        store.read { db ->
            val (own, found) = db.schema().partition { it[2] in androidTables || it[1] in androidIndexes }
            assertEquals((androidIndexes + ownIndexes + androidTables).sorted(), own.map { it[1]!! }.sorted(), "nothing else")
            assertEquals(emptyList<Any>(), expected - found.toSet(), "missing or different")
            assertEquals(emptyList<Any>(), found - expected.toSet(), "not the iPhone's")
            assertEquals(recorded.texts("migrations") + androidMigrations, db.texts("SELECT identifier FROM grdb_migrations ORDER BY rowid"))
        }
    }

    /**
     * What the pinned migrations write into a database that was empty. The recorded files do not hold it; it was read from
     * `MessagesSchema.initial` (`trust_state`, and `secure-delete` of the index). Every other row there comes from rows of older versions.
     */
    @Test fun aNewStoreHasTheIPhonesTwoRows() = withStore { store ->
        store.read { db ->
            val tables = db.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'message_search%' AND name != 'grdb_migrations'")
            assertEquals(62 + androidTables.size, tables.size)
            assertEquals(1L, db.long("SELECT beginning FROM android_queue"))
            assertEquals(listOf("android_queue", "trust_state"), tables.sortedBy { it }.filter { db.long("SELECT count(*) FROM \"$it\"") != 0L })
            assertEquals(listOf(1L to 0L), db.fetchAll("SELECT id, generation FROM trust_state") { it.long(0) to it.long(1) })
            assertEquals(1L, db.long("SELECT v FROM message_search_config WHERE k = 'secure-delete'"))
        }
    }

    @Test fun openedAgainItIsTheSame() = withStoreFolder { folder ->
        val seen = List(2) {
            val store = MessagesStore.open(folder)
            store.read { it.schema() to it.texts("SELECT identifier FROM grdb_migrations") }.also { store.close() }
        }
        assertEquals(seen[0], seen[1])
    }

    /** [SecureDeleteTests] of `:core:sqlite` asks the same of a bare database. */
    @Test fun everyConnectionOverwritesWhatIsDeleted() = withStore { store ->
        val asks = listOf("PRAGMA secure_delete" to 1L, "PRAGMA foreign_keys" to 1L)
        for ((ask, answer) in asks) {
            assertEquals(answer, store.write { it.long(ask) }, ask)
            assertEquals(answer, store.read { it.long(ask) }, ask)
        }
        assertEquals("wal", store.write { it.texts("PRAGMA journal_mode") }.single())
        assertEquals(2L, store.write { it.long("PRAGMA synchronous") }, "FULL")
    }

    @Test fun aNewerStoreIsRefusedAndStaysAsItIs() = withStoreFolder { folder ->
        MessagesStore.open(folder).run {
            write { it.execute("INSERT INTO grdb_migrations (identifier) VALUES ('m29.later')") }
            close()
        }
        val before = files(folder)
        assertThrows(NewerDatabaseException::class.java) { runBlocking { val _ = MessagesStore.open(folder) } }
        assertEquals(before, files(folder))
    }

    /** SQLite would take the empty file for a new database and delete the log, with the commits that only it holds. */
    @Test fun aStoreThatLostItsFileIsRefusedAndKeepsItsLog() = withStoreFolder { folder ->
        assertTrue(folder.mkdirs())
        folder.resolve("messages.sqlite-wal").writeText("commits")
        assertThrows(DatabaseException::class.java) { runBlocking { val _ = MessagesStore.open(folder) } }
        assertEquals(mapOf("messages.sqlite-wal" to "commits"), files(folder))
    }

    /** A process that died in the first opening leaves a database without tables. The next one makes them. */
    @Test fun aStoreWithoutItsTablesGetsThem() = withStoreFolder { folder ->
        assertTrue(folder.mkdirs())
        DatabasePool.open(folder.resolve("messages.sqlite").path).close()
        val store = MessagesStore.open(folder)
        assertEquals(1L, store.read { it.long("SELECT count(*) FROM trust_state") })
        store.close()
    }

    private fun files(folder: File) = folder.listFiles().orEmpty().filter { it.length() > 0 }.associate { it.name to it.readText(Charsets.ISO_8859_1) }
}

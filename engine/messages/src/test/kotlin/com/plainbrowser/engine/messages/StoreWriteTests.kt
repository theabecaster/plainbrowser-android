package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.Database
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** How a write reaches the disk, and how a text leaves it. */
class StoreWriteTests {
    /** 1 is NORMAL, 2 is FULL. */
    @Test fun onlyALightWriteIsLight() = withStore { store ->
        val level = { db: Database -> db.long("PRAGMA synchronous") }
        assertEquals(listOf(2L, 1L, 2L, 2L), listOf(Write.LASTING, Write.LIGHT, Write.WIPING, Write.LASTING).map { store.write(it, level) })
        // Also after one that failed.
        assertThrows<IllegalStateException> { runBlocking { store.write(Write.LIGHT) { error("no") } } }
        assertEquals(2L, store.write(body = level))
    }

    /** Whole or not at all, of each kind. */
    @Test fun aWriteThatFailsLeavesNothing() = withStore { store ->
        for (kind in Write.entries) assertThrows<IllegalStateException> {
            runBlocking { store.write(kind) { db -> db.execute("INSERT INTO friend VALUES ('a', 'h')"); error("no") } }
        }
        assertEquals(0L, store.read { it.long("SELECT count(*) FROM friend") })
    }

    private val steps = Recorded.file("vectors/messages/store/secure-delete.json")
    private val words = steps.texts("words")

    private fun found(folder: File): List<String> {
        val all = folder.walk().filter { it.isFile }.joinToString("") { it.readText(Charsets.ISO_8859_1) }
        return words.filter { it in all }
    }

    /** The recorded steps of the iPhone's store, each looked at the moment its write returns: in the database, its log and its shared memory. */
    @Test fun aRemovedTextIsInNoFileWhenItsWriteReturns() = withStoreFolder { folder ->
        val store = MessagesStore.open(folder)
        for (step in steps.rows("steps")) {
            store.write(Write.WIPING) { db -> step.texts("sql").forEach(db::execute) }
            assertEquals(step.texts("file_holds"), found(folder), step.text("name"))
            val finds = words.filter { word -> store.read { db -> db.long("SELECT count(*) FROM message_search WHERE message_search MATCH '$word'") } != 0L }
            assertEquals(step.texts("search_finds"), finds, step.text("name"))
        }
        store.close()
    }

    private suspend fun MessagesStore.fill() = steps.rows("steps").first().let { first -> write { db -> first.texts("sql").forEach(db::execute) } }
    private val unsend = "UPDATE message SET body = NULL, state = 4"

    /** Without the wipe the old page stands in the log: this is what the kind is for. */
    @Test fun anOrdinaryWriteLeavesItInTheLog() = withStoreFolder { folder ->
        val store = MessagesStore.open(folder)
        store.fill()
        store.write { it.execute(unsend) }
        assertTrue(words.first() in found(folder))
        store.close()
    }

    /** A reader with an older view may go on reading the old text. The write returns all the same, and the next one wipes. */
    @Test fun aReaderThatStandsInTheWayOnlyDelaysIt() = withStoreFolder { folder -> coroutineScope {
        val store = MessagesStore.open(folder)
        store.fill()
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val reader = async { store.read { db -> val _ = db.long("SELECT count(*) FROM message"); val _ = inside.complete(Unit); go.await() } }
        inside.await()
        store.write(Write.WIPING) { it.execute(unsend) }
        assertTrue(words.first() in found(folder))
        go.countDown()
        reader.await()
        store.write { it.execute("INSERT INTO friend VALUES ('a', 'h')") }
        assertEquals(listOf("jasperomark"), found(folder), "the one word that is a title")
        store.close()
    } }

    /** The process died after the commit and before the wipe. A copy of the files is what the next process finds. */
    @Test fun theNextStartWipesWhatWasOwed() = withStoreFolder { folder ->
        val store = MessagesStore.open(folder)
        store.fill()
        store.write { it.execute(unsend) }
        val after = folder.resolveSibling("After")
        assertTrue(folder.copyRecursively(after))
        assertTrue(words.first() in found(after))
        // Closing would empty the log as well.
        val next = MessagesStore.open(after)
        assertEquals(listOf("jasperomark"), found(after))
        next.close()
        store.close()
    }

    /** That opening could not empty the log either, because of a reader in the way: the next write does it. */
    @Test fun aWipeThatFailedAtTheStartIsStillOwed() = withStoreFolder { folder -> coroutineScope {
        val before = MessagesStore.open(folder)
        before.fill()
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val reader = async(Dispatchers.IO) { before.read { db -> val _ = db.long("SELECT count(*) FROM message"); val _ = inside.complete(Unit); go.await() } }
        inside.await()
        before.write { it.execute(unsend) }
        val after = MessagesStore.open(folder)
        assertTrue(words.first() in found(folder), "the reader stands in the way")
        go.countDown()
        reader.await()
        after.write { it.execute("INSERT INTO friend VALUES ('a', 'h')") }
        assertEquals(listOf("jasperomark"), found(folder))
        after.close()
        before.close()
    } }
}

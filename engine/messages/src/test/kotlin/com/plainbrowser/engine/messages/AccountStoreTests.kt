package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** A session that is over writes nothing more (MS-622). */
class AccountStoreTests {
    private fun add(name: String) = { db: Database -> db.execute("INSERT INTO friend VALUES (?, 'h')", arguments(name)) }
    private suspend fun MessagesStore.friends() = read { it.texts("SELECT account_id FROM friend ORDER BY account_id") }

    @Test fun afterItsEndNothingIsReadOrWritten() = withStore { store ->
        val session = AccountStore(store)
        session.write(body = add("a"))
        session.retire()
        for (kind in Write.entries) assertThrows<StoreRetired> { runBlocking { session.write(kind, add("b")) } }
        assertThrows<StoreRetired> { runBlocking { session.read { } } }
        assertEquals(listOf("a"), store.friends())
        // The next session of the same store is not touched by it.
        AccountStore(store).write(body = add("c"))
        assertEquals(listOf("a", "c"), store.friends())
    }

    /** The session ends while a write is in its transaction: the end waits for it, and nothing of it stays. */
    @Test fun aWriteUnderWayLeavesNothing() = withStore { store ->
        for (kind in Write.entries) coroutineScope {
            val session = AccountStore(store)
            val inside = CompletableDeferred<Unit>()
            val go = CountDownLatch(1)
            val write = async { runCatching { session.write(kind) { db -> add("x")(db); val _ = inside.complete(Unit); go.await() } } }
            inside.await()
            val end = async(start = CoroutineStart.UNDISPATCHED) { session.retire() }
            assertFalse(end.isCompleted)
            go.countDown()
            end.await()
            assertEquals(emptyList<String?>(), store.friends(), "$kind")
            assertTrue(write.await().exceptionOrNull() is StoreRetired, "$kind")
        }
    }

    /** The copy of a damaged store goes with the first removal of a text, and one that is refused has removed nothing. */
    @Test fun aRetiredSessionLeavesTheCopy() = withStoreFolder { folder ->
        val store = MessagesStore.open(folder)
        val copy = folder.resolve("damaged/messages.sqlite").also { val _ = it.parentFile.mkdirs(); it.writeText("text") }
        val session = AccountStore(store)
        session.retire()
        assertThrows<StoreRetired> { runBlocking { session.write(Write.WIPING) { } } }
        assertTrue(copy.exists())
        AccountStore(store).write(Write.WIPING) { }
        assertFalse(copy.parentFile.exists())
        store.close()
    }
}

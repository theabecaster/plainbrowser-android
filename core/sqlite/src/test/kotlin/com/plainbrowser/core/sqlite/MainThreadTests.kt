package com.plainbrowser.core.sqlite

import com.plainbrowser.core.signposts.CodedError
import com.plainbrowser.core.signposts.ErrorDomain
import com.plainbrowser.core.signposts.MainThreadGuard
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** What this layer has of `:core:signposts`: the guard of the main thread, and errors with a number for the log of failed writes. */
class MainThreadTests {
    /** Whether this thread plays the main one. The guard stays installed for the other tests, whose threads never do. */
    private val isMain = ThreadLocal.withInitial { false }

    private fun <T> onMain(call: () -> T): String? {
        isMain.set(true)
        try {
            return runCatching(call).exceptionOrNull()?.message
        } finally {
            isMain.set(false)
        }
    }

    @Test
    @Tag("host") // In the phone's test app the real guard is installed already, and the first one counts.
    fun whatBlocksIsRefusedOnTheMainThread() = TestFolder().use { folder ->
        MainThreadGuard.install(isMain::get)
        val path = folder.file("db.sqlite")
        val refused = "blocking work on the main thread"
        assertEquals(refused, onMain { DatabasePool.bootstrapOpen(path) })
        assertEquals(refused, onMain { InMemoryDatabase.bootstrapOpen() })
        // The last one was never used, so there is no database yet that could refuse.
        val writers = listOf(DatabasePool.bootstrapOpen(path), InMemoryDatabase.bootstrapOpen(), RestingDatabase { DatabasePool.open(folder.file("rests.sqlite")) })
        for (writer in writers) {
            assertEquals(refused, onMain { writer.bootstrapWrite {} })
            assertEquals(refused, onMain { writer.bootstrapRead {} })
            assertEquals(refused, onMain { writer.bootstrapClose() })
            // Nothing was closed.
            assertEquals(1, writer.bootstrapRead { it.long("SELECT 1") })
            writer.bootstrapClose()
        }
    }

    @Test
    fun anErrorHasItsNumberForTheLog() = withDatabase(WriterKind.MEMORY, "CREATE TABLE t (x PRIMARY KEY); INSERT INTO t VALUES (1)") { database ->
        val error: Throwable = assertThrowsSuspending<DatabaseException> { database.writer.write { it.execute("INSERT INTO t VALUES (1)") } }
        val coded = error as? CodedError
        assertEquals(ErrorDomain.sqlite to 1555, coded?.domain to coded?.code)
    }
}

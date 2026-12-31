package com.plainbrowser.core.signposts

import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class WriteFailuresTests {
    private class DatabaseError : Exception("INSERT INTO visits VALUES ('https://example.com/secret')"), CodedError {
        override val domain get() = ErrorDomain.sqlite
        override val code get() = 13
    }

    private val sink = RecordingSink()
    private val lines = mutableListOf<String>()

    @BeforeEach fun listen() {
        Signposter.install(sink)
        WriteFailures.install { line, failed -> lines += "$failed $line" }
        ReadFailures.install { line, failed -> lines += "$failed $line" }
        QueueFailures.install { line, failed -> lines += "$failed $line" }
    }

    @AfterEach fun nobodyListens() {
        Signposter.install(SignpostSink.None)
        WriteFailures.install { _, _ -> }
        ReadFailures.install { _, _ -> }
        QueueFailures.install { _, _ -> }
    }

    @Test fun aFailureIsLoggedMarkedAndCounted() {
        val before = WriteFailures.count
        WriteFailures.note(WriteSites.historyBatch, DatabaseError())
        assertEquals(listOf("true write failed at history.batch: SQLite 13"), lines)
        assertEquals(listOf("event db.writeFailed (history.batch SQLite 13)"), sink.said)
        assertEquals(before + 1, WriteFailures.count)
    }

    /** An error's words can hold an address or a value, and so could a domain that anybody may write: what is not on the list is "other". */
    @Test fun anErrorWithoutACodeIsNamedFromTheList() {
        WriteFailures.note(WriteSites.historyBatch, IOException("/data/https://example.com"))
        WriteFailures.note(WriteSites.historyBatch, IllegalStateException("https://example.com"))
        assertEquals(listOf("true write failed at history.batch: IO 0", "true write failed at history.batch: other 0"), lines)
    }

    /** The work stopped and its write went back on purpose. */
    @Test fun aCancelledWriteIsNoFailure() {
        val before = WriteFailures.count
        WriteFailures.note(WriteSites.historyBatch, CancellationException("https://example.com"))
        assertEquals(listOf("false write cancelled at history.batch"), lines)
        assertEquals(emptyList<String>(), sink.said)
        assertEquals(before, WriteFailures.count)
    }

    /** iOS's `LaunchRead` logs it, and marks nothing. A read that was cancelled read nothing: it is a failure too. */
    @Test fun aFailedReadIsLoggedAndNotCounted() {
        val before = WriteFailures.count
        ReadFailures.note(ReadSites.pageZooms, DatabaseError())
        ReadFailures.note(ReadSites.settings, CancellationException("https://example.com"))
        assertEquals(listOf("true read failed at siteChoices.readZooms: SQLite 13", "true read failed at settings.read: other 0"), lines)
        assertEquals(emptyList<String>(), sink.said)
        assertEquals(before, WriteFailures.count)
    }
}

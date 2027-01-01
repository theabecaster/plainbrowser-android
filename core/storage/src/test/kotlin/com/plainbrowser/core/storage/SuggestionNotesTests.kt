package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.DarkPagesSuggestionRecord
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val A = "a.example"

/** The remembered answer to the suggestion of a page appearance. */
class SuggestionNotesTests {
    private class Launch(scope: CoroutineScope, database: AppDatabase) {
        val reads = Pauses()
        val writes = Pauses()
        val notes = SuggestionNotes({ database }, scope, SiteChoices.Pauses({ reads.wait(5.seconds) }, { if (it > Duration.ZERO) writes.wait(it) }))
    }

    private suspend fun AppDatabase.stored() = writer.read { HintKey.PageAppearanceSuggestion.read(it) }

    @Test fun eachAnswerComesBack() {
        val states = listOf(DarkPagesSuggestion.NeverAsked, DarkPagesSuggestion.Declined, DarkPagesSuggestion.Accepted, DarkPagesSuggestion.Ignored(A, 6))
        for (state in states) DarkPagesSuggestionRecord(state, session = 7).let { assertEquals(it, SuggestionNotes.decode(SuggestionNotes.encode(it))) }
    }

    @Test fun whatCannotBeReadWasNeverAsked() {
        assertEquals(DarkPagesSuggestionRecord(), SuggestionNotes.decode(null))
        assertEquals(DarkPagesSuggestionRecord(), SuggestionNotes.decode("heron"))
        for (damaged in listOf("7", "7\nheron", "7\naccepted\n", "7\nignored\nsix\n$A", "7\nignored\n6", "7\nignored\n6\n$A\nheron")) {
            assertEquals(DarkPagesSuggestionRecord(session = 7), SuggestionNotes.decode(damaged), damaged)
        }
    }

    @Test fun theNextLaunchKnowsTheAnswerAndCountsOn() = inMemory { database ->
        val first = Launch(this, database).notes
        first.load()
        assertEquals(DarkPagesSuggestionRecord(), first.record.value)
        first.update { it.beginSession() }
        first.update { it.shown(A) }
        assertEquals(DarkPagesSuggestionRecord(DarkPagesSuggestion.Ignored(A, 1), session = 1), first.record.value, "at once")
        first.flush()
        val next = Launch(this, database).notes
        next.load()
        next.update { it.beginSession() }
        next.update { it.answer(accepted = false) }
        next.flush()
        val third = Launch(this, database).notes
        third.load()
        assertEquals(DarkPagesSuggestionRecord(DarkPagesSuggestion.Declined, session = 2), third.record.value)
    }

    /** The launch counts its session before anything is read. */
    @Test fun whatComesBeforeTheReadWaitsForIt() = inMemory { database ->
        database.writer.write { HintKey.PageAppearanceSuggestion.write(it, "4\ndeclined") }
        val notes = Launch(this, database).notes
        notes.update { it.beginSession() }
        notes.update { it.answer(accepted = true) }
        assertNull(notes.record.value)
        notes.flush()
        assertEquals("4\ndeclined", database.stored(), "nothing is written for what nobody has read")
        notes.load()
        assertEquals(DarkPagesSuggestionRecord(DarkPagesSuggestion.Declined, session = 5), notes.record.value)
        notes.flush()
        assertEquals("5\ndeclined", database.stored())
        database.writer.write { HintKey.PageAppearanceSuggestion.write(it, "9\naccepted") }
        notes.load()
        assertEquals(DarkPagesSuggestionRecord(DarkPagesSuggestion.Declined, session = 5), notes.record.value, "what is known here outlives a second read")
    }

    @Test fun aReadThatFailsSuggestsNothingAndGoesAgain() = inMemory { database ->
        database.writer.write { HintKey.PageAppearanceSuggestion.write(it, "4\naccepted") }
        database.writer.write { it.execute("ALTER TABLE androidHints RENAME TO away") }
        val launch = Launch(this, database)
        assertEquals(1, logged { launch.notes.load() }.size)
        assertNull(launch.notes.record.value)
        database.writer.write { it.execute("ALTER TABLE away RENAME TO androidHints") }
        launch.reads.end(5.seconds)
        assertTrue(withTimeoutOrNull(limit) { launch.notes.record.first { it?.state == DarkPagesSuggestion.Accepted } } != null, "it is read after its rest")
    }

    @Test fun anAnswerThatFailsToWriteHoldsForThisSessionAndGoesAgain() = inMemory { database ->
        val notes = Launch(this, database).notes
        notes.load()
        database.writer.write { it.execute("CREATE TEMP TRIGGER broken BEFORE INSERT ON main.androidHints BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        val lines = logged {
            notes.update { it.answer(accepted = false) }
            notes.flush()
        }
        // The change begins to write by itself. Where that has failed before the flush begins, the flush is a second try.
        assertTrue(lines.size in 1..2, "${lines.size} lines")
        assertEquals(DarkPagesSuggestion.Declined, notes.record.value?.state)
        database.writer.write { it.execute("DROP TRIGGER temp.broken") }
        notes.flush()
        assertEquals("0\ndeclined", database.stored())
    }

    /** The site goes by [SuggestionNotes.forgetSite]. */
    @Test fun aClearOfTheTablesLeavesTheAnswer() = inMemory { database ->
        database.writer.write { HintKey.PageAppearanceSuggestion.write(it, "4\ndeclined") }
        database.clearBrowsingData(end = null)
        assertEquals("4\ndeclined", database.stored())
    }

    @Test fun aClearTakesTheSiteAndKeepsTheSession() = inMemory { database ->
        val notes = Launch(this, database).notes
        notes.load()
        notes.update { it.beginSession().shown(A) }
        notes.forgetSite()
        assertEquals(DarkPagesSuggestionRecord(DarkPagesSuggestion.Ignored("", 1), session = 1), notes.record.value)
        assertEquals("1\nignored\n1\n", database.stored())
        notes.forgetSite()
        val next = Launch(this, database).notes
        next.load()
        assertEquals(notes.record.value, next.record.value, "it comes back without a site")
        next.update { it.answer(accepted = false) }
        next.forgetSite()
        assertEquals("1\ndeclined", database.stored(), "an answer stays")
    }

    /** As at a start that finishes a clear. */
    @Test fun aClearBeforeTheReadTakesTheSiteToo() = inMemory { database ->
        database.writer.write { HintKey.PageAppearanceSuggestion.write(it, "4\nignored\n3\n$A") }
        val notes = Launch(this, database).notes
        notes.update { it.beginSession() }
        notes.forgetSite()
        assertNull(notes.record.value)
        assertEquals("4\nignored\n3\n", database.stored())
        notes.load()
        notes.flush()
        assertEquals("5\nignored\n3\n", database.stored())
    }

    @Test fun aClearWithNothingStoredWritesNothing() = inMemory { database ->
        Launch(this, database).notes.forgetSite()
        assertNull(database.stored())
    }

    /** What cannot be read counts as never asked, but the site may still stand in it. */
    @Test fun aClearTakesADamagedRecordToo() = inMemory { database ->
        for (isRead in listOf(false, true)) for (damaged in listOf("4\nignored\nsix\n$A", "4\nignored\n3\n$A\nheron", "4\n$A")) {
            database.writer.write { HintKey.PageAppearanceSuggestion.write(it, damaged) }
            val notes = Launch(this, database).notes
            if (isRead) notes.load()
            notes.forgetSite()
            assertEquals("4\nnever", database.stored(), damaged)
        }
        for (isRead in listOf(false, true)) {
            database.writer.write { it.execute("INSERT OR REPLACE INTO androidHints (name, value) VALUES ('pageAppearanceSuggestion', CAST('$A' AS BLOB))") }
            val notes = Launch(this, database).notes
            if (isRead) notes.load()
            notes.forgetSite()
            assertEquals(0L, database.writer.read { db -> db.cachedStatement("SELECT count(*) FROM androidHints").fetchOne(arguments()) { it.long(0) } }, "no text at all")
        }
    }

    /** The site waits in a write that failed: it must not come behind the clear. */
    @Test fun aWriteThatFailedBringsNoSiteBack() = inMemory { database ->
        val notes = Launch(this, database).notes
        notes.load()
        database.writer.write { it.execute("CREATE TEMP TRIGGER broken BEFORE INSERT ON main.androidHints BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        val _ = logged {
            notes.update { it.beginSession().shown(A) }
            notes.flush()
        }
        assertTrue(runCatching { notes.forgetSite() }.isFailure, "the clear hears that it failed")
        database.writer.write { it.execute("DROP TRIGGER temp.broken") }
        notes.forgetSite()
        notes.flush()
        assertEquals("1\nignored\n1\n", database.stored())
    }
}

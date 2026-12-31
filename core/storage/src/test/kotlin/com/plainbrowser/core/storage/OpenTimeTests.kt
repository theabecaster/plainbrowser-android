package com.plainbrowser.core.storage

import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTimedValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * How long the first open takes, until the first row is read. The numbers go to standard output, and from there to docs/perf-log.md. The
 * limits are wide: they catch an open that grows with the database, not a slow machine.
 */
@Tag("timing")
class OpenTimeTests {
    private suspend fun openAndRead(file: File): Duration {
        val (database, time) = measureTimedValue {
            AppDatabase.open(file).also { opened -> opened.writer.read { it.long("SELECT count(*) FROM setting") } }
        }
        database.close()
        return time
    }

    private fun List<Duration>.median() = sorted()[size / 2]

    @Test
    fun theFirstOpen() = withFolder { folder ->
        val first = openAndRead(folder.resolve("0/plain.sqlite"))
        val made = List(30) { openAndRead(folder.resolve("${it + 1}/plain.sqlite")) }.median()
        val empty = List(30) { openAndRead(folder.resolve("0/plain.sqlite")) }.median()
        val large = folder.resolve("large/plain.sqlite")
        AppDatabase.open(large).run {
            writer.write { db ->
                db.execute(
                    """
                    WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c LIMIT 100000)
                    INSERT INTO historyPlace (url, address, title, visitCount, lastVisitedAt, frecency)
                    SELECT 'https://site' || (x % 5000) || '.example/page/' || x, 'site' || (x % 5000) || '.example/page/' || x,
                        'The page number ' || x, 1, '2026-01-01 00:00:00.000', 200 + x / 5000.0 FROM c;
                    INSERT INTO historyVisit (url, title, visitedAt)
                    SELECT url, title, '2026-01-01 00:00:00.000' FROM historyPlace, (SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3);
                    """,
                )
                assertEquals(300_000, db.long("SELECT count(*) FROM historyVisit"))
            }
            close()
        }
        val full = List(30) { openAndRead(large) }.median()
        println(
            "OPEN first in the process $first, new file $made, empty file $empty, " +
                "100,000 pages with 300,000 visits (${large.length() / 1_000_000} MB) $full",
        )
        assertTrue(made < 250.milliseconds, "a new file: $made")
        assertTrue(full < empty * 5 + 20.milliseconds, "an empty file $empty, a large one $full")
    }
}

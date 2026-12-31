package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.KeptCounts
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.keptCounts
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** From the file to the person's data. */
class BrowserImporterTests {
    private val bookmarks = """<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF="https://a.example/">A</A><DT><A HREF="https://b.example/">B</A>
        <DT><H3 id="com.apple.ReadingList">Later</H3><DL><DT><A HREF="https://later.example/">C</A></DL></DL>"""

    private fun inDatabase(use: suspend (AppDatabase) -> Unit) = inFolder { folder ->
        runBlocking { use(Databases(RestoreGate.NothingToRestore) { folder }.main()) }
    }

    private fun visits(count: Int) = safari((0 until count).joinToString(",") { """{"url":"https://p$it.example/","time_usec":${ago(1) - it},"visits_count":2}""" })
    private val both = arrayOf(picked("Bookmarks.html", bookmarks), picked("History.json", visits(1_200)))

    @Test fun everythingIsWrittenOnceAndTheSameAgainAddsNothing() = inDatabase { database ->
        val contents = read(*both)
        val shares = ArrayList<Double>()
        val result = BrowserImporter.run(contents, contents.defaultHistorySource(null), database) { shares += it }
        assertEquals(ImportResult(favorites = 2, historyPages = 1_200, readingList = 1, offered = 1_203), result)
        assertEquals(KeptCounts(2, 1_200, 1), database.keptCounts())
        assertEquals(shares.sorted(), shares)
        assertEquals(1.0, shares.last())
        assertEquals(ImportResult(offered = 1_203), BrowserImporter.run(contents, 0, database))
        assertEquals(KeptCounts(2, 1_200, 1), database.keptCounts())
    }

    @Test fun withoutAHistoryPickedTheRestIsWritten() = inDatabase { database ->
        assertEquals(ImportResult(favorites = 2, readingList = 1, offered = 3), BrowserImporter.run(read(*both), null, database))
    }

    @Test fun aStopKeepsWhatIsWrittenAndSaysSo() = inDatabase { database ->
        val contents = read(*both)
        assertEquals(ImportResult(offered = 1_203, stopped = true), BrowserImporter.run(contents, 0, database, isStopped = { true }))
        assertEquals(KeptCounts(0, 0, 0), database.keptCounts())
        var isStopped = false
        val result = BrowserImporter.run(contents, 0, database, isStopped = { isStopped }) { isStopped = it > 0.4 }
        assertEquals(ImportResult(favorites = 2, historyPages = 500, readingList = 1, offered = 1_203, stopped = true), result)
        assertEquals(KeptCounts(2, 500, 1), database.keptCounts())
    }

    /** Files are read to their end before the first is written. */
    @Test fun aBrokenFileLeavesThePersonsDataAsItWas() = inDatabase { database ->
        val _ = BrowserImporter.run(read(picked("a", bookmarks)), null, database)
        val before = database.keptCounts()
        val zipped = zip(Packed("a.html", bookmarks.replace("a.example", "new.example").toByteArray()), Packed("History.json", visits(10).toByteArray(), saysSize = 5))
        assertEquals(ImportFailure.Unreadable, refusal(picked("a.zip", zipped)))
        assertEquals(before, database.keptCounts())
    }
}

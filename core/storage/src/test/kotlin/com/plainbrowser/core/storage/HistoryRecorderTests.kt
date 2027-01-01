package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PrivacyReportSummary.Entry
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `HistoryRecorderTests`, `PrivacyReportTests`, and what `WriteFailureStorageTests` says of history. The clock stands at [t0]. */
class HistoryRecorderTests {
    private class Recording(val database: AppDatabase, batchSize: Int = 100) {
        val pauses = Pauses()
        var now = t0
        val recorder = HistoryRecorder(database.writer, 2.seconds, batchSize, { now }, pauses::wait)

        suspend fun urls() = database.recentVisits(100).map { it.url }

        suspend fun failInserts() = database.writer.write {
            it.execute("CREATE TEMP TRIGGER broken BEFORE INSERT ON main.historyVisit BEGIN SELECT RAISE(ABORT, 'no room'); END")
        }

        suspend fun heal() = database.writer.write { it.execute("DROP TRIGGER temp.broken") }
    }

    private fun recording(batchSize: Int = 100, body: suspend (Recording) -> Unit) = inMemory { body(Recording(it, batchSize)) }

    @Test fun flushWritesBufferedChangesInOrder() = recording {
        it.recorder.record(visit("https://example.com"))
        it.recorder.recordTitle("Example Domain", "https://example.com")
        assertEquals(emptyList<String>(), it.urls())
        it.recorder.flush()
        assertEquals(listOf("Example Domain"), it.database.searchHistory("example").map { page -> page.title })
    }

    @Test fun aFullBufferIsWrittenWithoutAFlush() = recording(batchSize = 3) {
        repeat(3) { index -> it.recorder.record(visit("https://e.example/$index")) }
        while (it.urls().size < 3) kotlinx.coroutines.yield()
        assertEquals(emptyList<Any>(), it.pauses.open)
    }

    @Test fun theTimerWritesAfterTheInterval() = recording {
        it.recorder.record(visit("https://e.example"))
        it.pauses.end(2.seconds)
        while (it.urls().isEmpty()) kotlinx.coroutines.yield()
    }

    @Test fun clearDropsBufferedAndInFlightVisits() = recording(batchSize = 2) {
        repeat(3) { index -> it.recorder.record(visit("https://e.example/$index")) }
        it.recorder.recordTitle("E", "https://e.example/2")
        it.recorder.clearHistory()
        it.recorder.flush()
        assertEquals(emptyList<String>(), it.urls())
        it.now += 1.seconds
        it.recorder.record(visit("https://after.example", at = 1))
        it.recorder.flush()
        assertEquals(listOf("https://after.example"), it.urls())
    }

    @Test fun clearSinceDropsBufferedRecentVisitsOnly() = recording {
        it.recorder.record(visit("https://before.example", at = -100))
        it.recorder.recordTitle("Before", "https://before.example")
        it.recorder.record(visit("https://after.example", at = 100))
        it.recorder.recordPick("a", "https://after.example", t0 + 100.seconds)
        it.recorder.recordTrackers(listOf("t.example"), "after.example", t0 + 100.seconds)
        it.recorder.clearHistory(t0)
        it.recorder.flush()
        assertEquals(listOf("Before"), it.database.recentVisits(9).map { visit -> visit.title })
        assertEquals(0, it.database.count("inputHistory") + it.database.count("trackerBlock"))
    }

    @Test fun deleteDropsBufferedChangesForThatPageOnly() = recording {
        val gone = "https://gone.example"
        it.recorder.record(visit(gone))
        it.recorder.flush()
        it.recorder.record(visit(gone, at = 10))
        it.recorder.recordTitle("Gone", gone)
        it.recorder.recordPick("g", gone)
        it.recorder.record(visit("https://kept.example", at = 20))
        it.recorder.deleteHistory(gone)
        it.recorder.flush()
        assertEquals(listOf("https://kept.example"), it.urls())
        assertEquals(0, it.database.count("inputHistory"))
        assertEquals(listOf("https://kept.example"), it.database.places().map { place -> place.url })
    }

    /** What happened before a delete and is told only after it, as by a page whose load ended meanwhile. */
    @Test fun whatIsToldLateNeverBringsBackWhatWasDeleted() = recording {
        val (page, other) = listOf("https://news.test/a", "https://other.test/a")
        fun tell(at: Int) {
            for (url in listOf(page, other)) {
                it.recorder.record(visit(url, at = at))
                it.recorder.recordPick("a", url, t0 + at.seconds)
                it.recorder.recordTrackers(listOf("late.example"), url.substring(8, url.length - 2), t0 + at.seconds)
            }
        }
        suspend fun counts() = it.recorder.flush().let { _ -> listOf("historyVisit", "inputHistory", "trackerBlock").map { table -> it.database.count(table) } }
        it.recorder.deleteHistory(page)
        tell(at = -10)
        assertEquals(listOf(1L, 1L, 1L), counts(), "the other page is no part of it")
        it.recorder.clearHistory(t0 - 60.seconds)
        tell(at = -10)
        tell(at = 0)
        assertEquals(listOf(0L, 0L, 0L), counts())
        tell(at = -61)
        assertEquals(listOf(1L, 1L, 1L), counts(), "before the time that was cleared, and not of the deleted page")
        it.recorder.clearHistory()
        tell(at = -100)
        assertEquals(listOf(0L, 0L, 0L), counts())
        it.now = t0 + 60.seconds
        tell(at = 1)
        assertEquals(listOf(2L, 2L, 2L), counts())
    }

    /** A pick of a page that is gone would offer its address again. It is older than what is cleared, so its date does not tell. */
    @Test fun noPickBringsBackAPageThatAPartialClearEnded() = recording {
        val (gone, kept) = listOf("https://a.test/gone", "https://a.test/kept")
        fun pick() = listOf(gone, kept).forEach { url -> it.recorder.recordPick("a", url, t0 - 60.seconds) }
        suspend fun picked() = it.recorder.flush().let { _ -> it.database.writer.read { db -> db.uses().keys } }
        for (url in listOf(gone, kept)) it.recorder.record(visit(url, at = 100))
        it.recorder.record(visit(kept, at = -100))
        it.recorder.flush()
        it.database.writer.write { db -> db.execute("CREATE TEMP TRIGGER broken BEFORE INSERT ON main.inputHistory BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        pick()
        it.recorder.flush()
        it.heal()
        pick()
        it.recorder.clearHistory(t0)
        assertEquals(setOf(kept), picked(), "one that failed, and one that waited")
        pick()
        assertEquals(setOf(kept), picked(), "one that is told late")
        assertEquals(listOf(kept), it.database.addressBarCandidates("a").history.urls)
        it.now = t0 + 1.seconds
        it.recorder.recordPick("a", gone, it.now)
        assertEquals(setOf(gone, kept), picked(), "one from after the clear, of a page without a visit")
    }

    /** Two visits closer together than the iPhone tells apart. */
    @Test fun aTitleNamesOnlyTheVisitOfItsDate() = recording {
        val url = "https://a.example"
        val (first, second) = listOf(t0, t0 + 1.milliseconds)
        fun tell() = it.recorder.recordTitle("Second", url, second)
        suspend fun titles() = it.recorder.flush().let { _ -> it.database.recentVisits(9).map { visit -> visit.title } }
        it.now = t0 + 1.seconds
        for (date in listOf(first, second)) it.recorder.record(HistoryVisit(url, null, date))
        tell()
        assertEquals(listOf("Second", null), titles())
        tell()
        it.recorder.clearHistory(second)
        tell()
        assertEquals(listOf(null), titles())
        assertEquals(listOf(null), it.database.places().map { place -> place.title })
    }

    @Test fun aVisitThatWasReadIsANewOneWhenItIsToldAgain() = recording {
        it.recorder.record(visit("https://a.example"))
        it.recorder.flush()
        it.recorder.record(it.database.recentVisits(1).single().copy(visitedAt = t0 + 1.seconds))
        it.recorder.record(visit("https://b.example", at = 2))
        it.recorder.flush()
        assertEquals(listOf("https://b.example", "https://a.example", "https://a.example"), it.urls())
    }

    @Test fun aListOfTrackersIsTakenAsItIsWhenTold() = recording {
        val trackers = mutableListOf("a.example")
        it.recorder.recordTrackers(trackers, "news.test")
        trackers[0] = "b.example"
        it.recorder.flush()
        assertEquals(listOf("a.example"), it.database.privacyReport(t0).trackers.map { entry -> entry.name })
    }

    /** The clock of the phone goes back an hour after the clear. History goes on at once, and what is dated later than now was before the clear. */
    @Test fun aClockThatWasSetBackStopsNoHistory() = recording {
        fun tell(host: String, at: Int) {
            it.recorder.record(visit("https://$host/", at = at))
            it.recorder.recordPick("a", "https://$host/", t0 + at.seconds)
            it.recorder.recordTrackers(listOf("t.example"), host, t0 + at.seconds)
        }
        it.recorder.clearHistory()
        it.now = t0 - 3540.seconds
        tell("new.test", at = -3541)
        tell("late.test", at = -30)
        it.recorder.flush()
        assertEquals(listOf("https://new.test/"), it.urls())
        assertEquals(setOf("https://new.test/"), it.database.writer.read { db -> db.uses().keys })
        assertEquals(listOf("new.test"), it.database.privacyReport(it.now).sites.map { entry -> entry.name })
    }

    /** The clock was set back before the clear: what was told on its way then has a later date than the clear itself. */
    @Test fun whatIsDatedInATimeToComeWasBeforeTheClear() = recording {
        it.now = t0 - 3600.seconds
        it.recorder.clearHistory()
        it.recorder.record(visit("https://late.test/"))
        it.recorder.recordPick("a", "https://late.test/", t0)
        it.recorder.recordTrackers(listOf("t.example"), "late.test", t0)
        it.now += 1.seconds
        it.recorder.record(visit("https://new.test/", at = -3599))
        it.recorder.flush()
        assertEquals(listOf("https://new.test/"), it.urls())
        assertEquals(0, it.database.count("inputHistory") + it.database.count("trackerBlock"))
    }

    /** Deletes are remembered for what is told late, and only so many of them. */
    @Test fun aLongSessionRemembersItsLastDeletes() = recording {
        val first = "https://first.test/"
        suspend fun comesBack(): Boolean {
            it.recorder.record(visit(first, at = -10))
            it.recorder.flush()
            return first in it.urls()
        }
        it.recorder.deleteHistory(first)
        repeat(150) { _ ->
            it.recorder.deleteHistory("https://again.test/")
            it.recorder.clearHistory(t0 - 5.seconds)
        }
        assertFalse(comesBack(), "a delete that says the same again takes no place")
        repeat(99) { index -> it.recorder.deleteHistory("https://other.test/$index") }
        assertTrue(comesBack())
    }

    @Test fun aHistoryBatchThatFailsIsWrittenWithTheNextOne() = recording {
        it.failInserts()
        val lines = logged {
            it.recorder.record(visit("https://first.example"))
            it.recorder.flush()
        }
        assertTrue(lines.single().contains("history.batch"), "$lines")
        assertEquals(0, it.database.count("historyPlace"))
        assertFalse(it.recorder.isAllWritten, "it failed, and is kept")
        it.heal()
        it.recorder.record(visit("https://second.example", at = 1))
        it.recorder.flush()
        assertTrue(it.recorder.isAllWritten)
        assertEquals(listOf("https://second.example", "https://first.example"), it.urls())
    }

    @Test fun aFailedHistoryBatchDoesNotComeBackAfterAClear() = recording {
        it.failInserts()
        it.recorder.record(visit("https://first.example"))
        it.recorder.flush()
        it.heal()
        it.recorder.clearHistory()
        it.recorder.flush()
        assertEquals(emptyList<String>(), it.urls())
    }

    @Test fun deletingOnePageKeepsTheOtherVisitsOfAFailedBatch() = recording {
        it.failInserts()
        it.recorder.record(visit("https://gone.example/"))
        it.recorder.record(visit("https://kept.example/", at = 1))
        it.recorder.flush()
        it.heal()
        it.recorder.deleteHistory("https://gone.example/")
        it.recorder.flush()
        assertEquals(listOf("https://kept.example/"), it.urls())
    }

    /** The app may tell it on the main thread, and nothing is written there. */
    @Test fun tellingIsAllowedOnTheMainThread() = recording {
        Isolated.onMainThread {
            it.recorder.record(visit("https://a.example"))
            it.recorder.recordTitle("A", "https://a.example")
            it.recorder.recordPick("a", "https://a.example")
            it.recorder.recordTrackers(listOf("t.example"), "a.example")
        }
        it.recorder.flush()
        assertEquals(1, it.database.count("trackerBlock"))
    }

    @Test fun aggregatesDistinctTrackersAndSites() = recording {
        it.recorder.recordTrackers(listOf("a.example", "b.example", "a.example"), "WWW.News.test")
        it.recorder.recordTrackers(listOf("a.example"), "news.test", t0 + 60.seconds)
        for (site in listOf("shop.test", "news.test")) it.recorder.recordTrackers(listOf("a.example"), site, t0 - 1.days)
        it.recorder.recordTrackers(emptyList(), "empty.test")
        it.recorder.flush()
        assertEquals(4, it.database.count("trackerBlock"), "the same tracker on the same site and day is one row")
        val report = it.database.privacyReport(t0)
        assertEquals(2 to 2, report.trackerCount to report.siteCount)
        assertEquals(listOf(Entry("a.example", 2), Entry("b.example", 1)), report.trackers)
        assertEquals(listOf(Entry("news.test", 2), Entry("shop.test", 1)), report.sites)
    }

    @Test fun theReportHasWhatWaits() = inMemory { database ->
        database.history.recordTrackers(listOf("a.example"), "news.test", t0)
        assertEquals(listOf("news.test"), database.privacyReport(t0).sites.map { it.name })
    }

    @Test fun keepsThirtyDaysOnly() = recording {
        it.recorder.recordTrackers(listOf("old.example"), "a.test", t0 - FixedChoices.privacyReportDays.days)
        it.recorder.recordTrackers(listOf("kept.example"), "a.test", t0 - (FixedChoices.privacyReportDays - 1).days)
        it.recorder.flush()
        assertEquals(listOf("kept.example"), it.database.privacyReport(t0).trackers.map { entry -> entry.name })
        it.database.writer.write { db -> PrivacyReportRows.prune(db, t0) }
        assertEquals(1, it.database.count("trackerBlock"))
    }

    @Test fun clearHistoryRemovesTheReport() = recording {
        it.recorder.recordTrackers(listOf("early.example", "late.example"), "a.test", t0 - 2.hours)
        it.recorder.recordTrackers(listOf("late.example"), "a.test")
        it.recorder.flush()
        it.recorder.clearHistory(t0 - 1.hours)
        assertEquals(listOf("early.example"), it.database.privacyReport(t0).trackers.map { entry -> entry.name })
        it.recorder.clearHistory()
        assertEquals(0, it.database.count("trackerBlock"))
    }

    /** Whoever shows what was read before reads again. */
    @Test fun eachDeleteIsToldOnceItIsDoneAndNothingElseIs() = recording {
        suspend fun told(act: suspend HistoryRecorder.() -> Unit): Int {
            val before = it.recorder.deletes.value
            it.recorder.act()
            return it.recorder.deletes.value - before
        }
        suspend fun stops() { it.recorder.recordTrackers(listOf("t.example"), "a.test"); it.recorder.flush() }
        assertEquals(0, told { stops() })
        assertEquals(1, told { deleteHistory("https://a.test/") })
        assertEquals(1, told { clearHistory(t0 - 1.hours) })
        assertEquals(1, told { clearHistory() })
        assertEquals(1, told { clear(null) {} })
        assertEquals(1, told { clear(t0) {} })
        it.now += 1.seconds
        stops()
        it.database.writer.write { db -> db.execute("CREATE TEMP TRIGGER kept BEFORE DELETE ON main.trackerBlock BEGIN SELECT RAISE(ABORT, 'no'); END") }
        assertEquals(0, told { val _ = assertThrowsSuspending<Exception> { clearHistory() } }, "one that failed has deleted nothing")
    }

    @Test fun aBatchWithTrackersIsToldOnceItIsWritten() = recording {
        suspend fun told(act: HistoryRecorder.() -> Unit): Int {
            val before = it.recorder.trackerWrites.value
            it.recorder.act()
            assertEquals(before, it.recorder.trackerWrites.value, "not before it is in the database")
            it.recorder.flush()
            return it.recorder.trackerWrites.value - before
        }
        assertEquals(1, told { for (host in listOf("a.test", "b.test")) recordTrackers(listOf("t.example"), host) })
        assertEquals(0, told { recordTitle("A", "https://a.test/") }, "no page brings the reports to read again")
        assertEquals(0, told { }, "nor does a read that found nothing to write")
    }

    @Test fun deletingAPageRemovesItsSite() = recording {
        for (host in listOf("news.test", "other.test")) it.recorder.recordTrackers(listOf("a.example"), host)
        it.recorder.flush()
        it.recorder.deleteHistory("https://www.news.test/story")
        assertEquals(listOf("other.test"), it.database.privacyReport(t0).sites.map { entry -> entry.name })
    }
}

package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.PageReport
import com.plainbrowser.core.browsercore.PageTrackers
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class PrivacyReportModelTests {
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    @After fun end() = scope.cancel()

    private fun summary(trackers: Int) = PrivacyReportSummary(trackers, 1, emptyList(), emptyList())
    private val answers = ArrayDeque<CompletableDeferred<PrivacyReportSummary>>()
    private val changes = Channel<Int>(Channel.UNLIMITED)
    private var deletes = 0
    private var listensAtOnce = true
    private val model = PrivacyReportModel(
        object : PrivacyReportStore {
            // As a read that SQLite has begun: nothing cuts it short.
            override suspend fun report() = withContext(NonCancellable) { CompletableDeferred<PrivacyReportSummary>().also { answers += it }.await() }
            override fun changes() = flow {
                if (listensAtOnce) emit(deletes)
                emitAll(this@PrivacyReportModelTests.changes.receiveAsFlow())
            }
        },
        scope,
    )
    private fun added() { val _ = changes.trySend(deletes) }
    private fun deleted() { deletes++; added() }
    private val now get() = model.state.value

    @Test fun whatWasReadStaysUntilTheNextAnswer() {
        model.load()
        assertEquals("nothing is said before the first answer", PrivacyReportState(), now)
        answers[0].complete(summary(2))
        model.load()
        assertEquals(summary(2), now.summary)
        answers[1].complete(summary(3))
        assertEquals(summary(3), now.summary)
    }

    @Test fun aReadThatFailsIsNoEmptyReportAndCanBeTriedAgain() {
        model.load()
        answers[0].complete(summary(2))
        model.load()
        answers[1].completeExceptionally(IOException())
        assertEquals("old rows under a failure would be taken for new ones", PrivacyReportState(hasFailed = true), now)
        model.load()
        answers[2].complete(summary(1))
        assertEquals(PrivacyReportState(summary(1)), now)
    }

    @Test fun anOlderAnswerAndOneAfterTheEndSayNothing() {
        model.load()
        model.load()
        answers[1].complete(summary(3))
        answers[0].complete(summary(2))
        assertEquals(summary(3), now.summary)
        model.load()
        model.close()
        answers[2].complete(summary(4))
        assertEquals(PrivacyReportState(summary(3)), now)
    }

    /** The old rows go at once, and a read that began before the delete says nothing any more. */
    @Test fun whatWasDeletedIsNotShownWhileTheNextReadRuns() {
        model.load()
        answers[0].complete(summary(2))
        deleted()
        assertEquals(PrivacyReportState(), now)
        deleted()
        assertEquals("each delete is followed by a read", 3, answers.size)
        answers[1].complete(summary(2))
        assertEquals("it may still have what is gone", PrivacyReportState(), now)
        answers[2].complete(summary(1))
        assertEquals(PrivacyReportState(summary(1)), now)
        model.close()
        deleted()
        assertEquals(3, answers.size)
    }

    /** From any window: what is there stays until the newest answer, and goes when that one fails. */
    @Test fun whatWasAddedIsReadWithoutEmptyingTheScreen() {
        model.load()
        answers[0].complete(summary(1))
        added()
        added()
        assertEquals("each is followed by a read", 3, answers.size)
        assertEquals(PrivacyReportState(summary(1)), now)
        answers[1].complete(summary(2))
        assertEquals("only the newest read counts", PrivacyReportState(summary(1)), now)
        answers[2].complete(summary(3))
        assertEquals(PrivacyReportState(summary(3)), now)
        added()
        answers[3].completeExceptionally(IOException())
        assertEquals(PrivacyReportState(hasFailed = true), now)
    }

    /** A change between the two would be heard by nobody. */
    @Test fun itListensBeforeItReads() {
        listensAtOnce = false
        model.load()
        assertEquals(0, answers.size)
        deleted()
        assertEquals(1, answers.size)
    }

    private fun report(hosts: Map<String, Set<String>>, isPrivate: Boolean = false) = PageTrackersReport(PageReport("news.test", PageTrackers(hosts), isPrivate)) { model }

    /** The page alone decides: the window may show a regular tab by the time the report opens. */
    @Test fun aPrivatePagesReportNeverLeadsToTheDays() {
        val hosts = mapOf("t.example" to setOf("t.example"))
        assertEquals(model, report(hosts).days)
        assertEquals(null, report(hosts, isPrivate = true).days)
        assertEquals(null, PageTrackersReport(PageReport("news.test", PageTrackers(hosts), isPrivate = true)) { error("nobody asks for them") }.days)
    }

    /** A page can ask a hundred hosts of one tracker, each as long as it likes, and a sheet lays them out before it shows. */
    @Test fun aRowNamesOnlySoManyHosts() {
        fun others(count: Int) = report(mapOf("t.example" to List(count) { "%030d.t.example".format(it) }.toSet())).rows.single().others!!
        assertEquals(List(20) { "%030d.t.example".format(it) }.joinToString(", "), others(20))
        val cut = others(100)
        assertEquals(1001, cut.length)
        assertEquals(listOf(true, true, true), listOf(cut.startsWith("0".repeat(30) + ".t"), "…" in cut, cut.endsWith("99.t.example")))
    }

    @Test fun aRowNamesTheHostsThatSayMoreThanItsTracker() {
        val page = report(mapOf("b.example" to setOf("www.b.example", "b.example"), "a.example" to setOf("x.a.example", "a.example", "cdn.a.example")))
        assertEquals(listOf("a.example" to "cdn.a.example, x.a.example", "b.example" to null), page.rows.map { it.tracker to it.others })
    }
}

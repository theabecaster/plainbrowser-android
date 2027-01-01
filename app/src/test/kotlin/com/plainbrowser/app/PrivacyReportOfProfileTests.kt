package com.plainbrowser.app

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.ui.feature.sheets.PrivacyReportModel
import com.plainbrowser.ui.feature.sheets.PrivacyReportState
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Open reports of one profile and of another, each with its own store over the real files. */
class PrivacyReportOfProfileTests {
    @get:Rule val folder = TemporaryFolder()
    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(main + Job())

    @After fun end() {
        scope.cancel()
        main.close()
    }

    private inner class Report(private val profile: ProfileID) {
        val reads = AtomicInteger()
        val model = PrivacyReportModel(PrivacyReportOfProfile({ val _ = reads.incrementAndGet(); databases.database(profile)?.history?.flush() }) { databases.database(profile) }, scope)
        suspend fun open() = withContext(main) { model.load() }
        suspend fun until(holds: (PrivacyReportState) -> Boolean) = withTimeout(10_000) { model.state.first(holds) }
        suspend fun shows(vararg sites: String) { val _ = until { it.summary?.sites?.map { site -> site.name } == sites.toList() } }
    }

    private suspend fun stopped(profile: ProfileID, vararg sites: String) {
        val history = databases.database(profile)!!.history
        for (site in sites) history.recordTrackers(listOf("t.example"), site)
        history.flush()
    }

    @Test fun whatWasDeletedLeavesEveryOpenReportOfItsProfileAndNoOther() = runBlocking {
        val birds = Profile(name = "Birds").id
        stopped(Profile.defaultID, "a.example", "b.example", "c.example")
        stopped(birds, "a.example")
        val (here, there, other) = listOf(Report(Profile.defaultID), Report(Profile.defaultID), Report(birds))
        for (report in listOf(here, there, other)) report.open()
        other.shows("a.example")
        for (report in listOf(here, there)) report.shows("a.example", "b.example", "c.example")
        val history = databases.main().history
        history.deleteHistory("https://a.example/story")
        for (report in listOf(here, there)) report.shows("b.example", "c.example")
        history.clearHistory(Clock.System.now() - 1.hours)
        for (report in listOf(here, there)) report.shows()
        assertEquals(1, other.reads.get())
        other.shows("a.example")
    }

    /** Also by the page that somebody reads in another window; each read writes what waits first, and that ends. */
    @Test fun whatIsStoppedMeanwhileComesIntoEveryOpenReportOfItsProfile() = runBlocking {
        val birds = Profile(name = "Birds").id
        for (profile in listOf(Profile.defaultID, birds)) stopped(profile, "a.example")
        val (here, there, other) = listOf(Report(Profile.defaultID), Report(Profile.defaultID), Report(birds))
        for (report in listOf(here, there, other)) { report.open(); report.shows("a.example") }
        stopped(Profile.defaultID, "b.example")
        for (report in listOf(here, there)) report.shows("a.example", "b.example")
        assertEquals(listOf(2, 2, 1), listOf(here, there, other).map { it.reads.get() })
        databases.main().history.recordTrackers(listOf("t.example"), "c.example")
        here.open()
        for (report in listOf(here, there)) report.shows("a.example", "b.example", "c.example")
    }

    @Test fun theReportOfADeletedProfileIsEmpty() = runBlocking {
        val birds = Profile(name = "Birds").id
        stopped(birds, "a.example")
        val report = Report(birds)
        report.open()
        report.shows("a.example")
        assertEquals(true, databases.remove(birds))
        report.shows()
    }
}

package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.HistoryVisit
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.visits
import com.plainbrowser.platform.android.storeFolder
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The app's own start brings the daily upkeep of every database. It needs a process of its own, whose store it fills first: `scripts/first-window-phone.sh`. */
@RunWith(AndroidJUnit4::class)
class DailyUpkeepTest {
    private val heron = "https://heron.example/"
    private val egret = "https://egret.example/"
    private val profiles = listOf(Profile.defaultID, UUID.fromString("0b2f6a1e-0000-4000-8000-00000000abcd"))

    private fun addresses(databases: Databases) = runBlocking { profiles.map { id -> databases.database(id)!!.visits("", 10).map { it.url } } }

    @Test fun whatIsTooOldGoesAfterTheStart() {
        val context = instrumentation.targetContext
        val arguments = listOf(TestIsolation.TEST_STORE)
        TestIsolation.start(arguments, context.cacheDir, restored = false)
        // What the case before left.
        val _ = checkNotNull(TestIsolation.directory).deleteTree()
        val before = Databases(RestoreGate.NothingToRestore) { storeFolder(context) }
        val now = Clock.System.now()
        runBlocking {
            for (id in profiles) before.database(id)!!.history.run {
                record(HistoryVisit(heron, "Heron", now, VisitKind.Typed))
                record(HistoryVisit(egret, "Egret", now - FixedChoices.historyMaxAge - 1.days, VisitKind.Typed))
                flush()
            }
        }
        assertEquals(List(2) { listOf(heron, egret) }, addresses(before))

        val _ = start("TestEntry", flags = 0, arguments)
        val databases = runBlocking { (context.applicationContext as PlainApplication).services.core().databases }
        val fresh = List(2) { listOf(heron) }
        // The app waits 20 seconds, and a look lasts ten.
        val _ = (1..6).firstOrNull { waitFor { true.takeIf { addresses(databases) == fresh } } != null }
        assertEquals(fresh, addresses(databases))
    }
}

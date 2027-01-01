package com.plainbrowser.app

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.SavedPage
import com.plainbrowser.core.storage.readingList
import com.plainbrowser.core.storage.saveForLater
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Over the real files. */
class ReadingListOfProfileTests {
    @get:Rule val folder = TemporaryFolder()

    @Test fun anOpenedPageKeepsItsFirstDateAndStaysUnreadElsewhere() = runBlocking {
        val databases = Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") }
        val birds = Profile(name = "Birds").id
        val lists = listOf(Profile.defaultID, birds).map { profile -> ReadingListOfProfile { databases.database(profile) } }
        val heron = "https://heron.example/"
        for (profile in listOf(Profile.defaultID, birds)) { val _ = databases.database(profile)!!.saveForLater(SavedPage(heron, "Heron")) }
        val date = Instant.fromEpochSeconds(1_000)
        lists[0].opened(heron, date)
        lists[0].opened(heron, date + 1.minutes)
        assertEquals(listOf(date, null), lists.map { it.items("", 10).single().readAt })
    }
}

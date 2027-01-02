package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ContentMode
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.SitePermission
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val A = "a.example"
private const val B = "b.example"

/** iOS's `SiteSettingsTests`, `SiteSettingsClearTests` and what `LaunchReadTests` says of each store. */
class SiteChoicesTests {
    /** One launch over a database. Its writes begin at once; its other waits end when the test says so. */
    private class Launch(val scope: CoroutineScope, val database: AppDatabase) {
        val reads = Pauses()
        val writes = Pauses()
        var now = t0
        val choices = SiteChoices({ database }, scope, SiteChoices.Pauses({ reads.wait(5.seconds) }, { if (it > Duration.ZERO) writes.wait(it) }, { now }))
    }

    private fun CoroutineScope.launch(database: AppDatabase) = Launch(this, database)

    /** Once with a value in each kind. */
    private fun choose(choices: SiteChoices, site: String) {
        choices.contentModes.set(site, ContentMode.Desktop)
        choices.setPageZoom(site, 1.25)
        choices.pageAppearances.set(site, PageAppearance.Off)
        choices.hiddenItems.set(site, listOf("#promo", "a \"b\" \\ é"))
        for (list in listOf(choices.cookieBannersOff, choices.blockingOff, choices.openedPages, choices.popups)) list.setIn(site, true)
    }

    private fun all(choices: SiteChoices, site: String) = choices.run {
        listOf(contentModes[site], pageZooms[site], pageAppearances[site], hiddenItems[site], cookieBannersOff[site], blockingOff[site], openedPages[site], popups[site])
    }

    private suspend fun AppDatabase.fails(table: String, where: String = "1") = writer.write {
        for (step in listOf("INSERT", "UPDATE")) {
            it.execute("CREATE TEMP TRIGGER broken$step BEFORE $step ON main.$table WHEN $where BEGIN SELECT RAISE(ABORT, 'no room'); END")
        }
    }

    private suspend fun AppDatabase.heals() = writer.write { db -> for (step in listOf("INSERT", "UPDATE")) db.execute("DROP TRIGGER temp.broken$step") }

    /** The first page of a launch waits for these. */
    @Test fun theChoicesOfTheFirstPageCanBeReadAlone() = inMemory { database ->
        val first = launch(database).choices
        choose(first, A)
        first.load()
        first.flush()
        val next = launch(database).choices
        assertTrue(next.loadFirst())
        assertEquals(listOf(ContentMode.Desktop, null, PageAppearance.Off, null) + all(first, A).drop(4), all(next, A))
        next.load()
        assertEquals(all(first, A), all(next, A))
    }

    /** One that failed rests: the second read must not ask it again, or the pages would wait for the same failure twice. */
    @Test fun theSecondReadTakesOnlyWhatIsLeft() = inMemory { database ->
        val first = launch(database).choices
        choose(first, A)
        first.flush()
        val next = launch(database)
        database.writer.write { it.execute("ALTER TABLE blockingAllowList RENAME TO away") }
        val _ = logged { assertFalse(next.choices.loadFirst()) }
        until { next.reads.open == listOf(5.seconds) }
        database.writer.write { it.execute("ALTER TABLE away RENAME TO blockingAllowList") }
        assertTrue(next.choices.loadOthers())
        assertFalse(next.choices.blockingOff.isLoaded, "it still rests")
        assertEquals(1.25, next.choices.pageZooms[A])
        next.reads.end(5.seconds)
        // The store tells of itself, and not to `until`.
        assertTrue(withTimeoutOrNull(limit) { next.choices.blockingOff.choices.first { A in it } } != null, "it is read after its rest")
        assertEquals(1, next.reads.lengths.size)
    }

    @Test fun choicesAreRememberedAcrossARelaunch() = inMemory { database ->
        val first = launch(database).choices
        assertTrue(first.load())
        choose(first, A)
        first.setPageZoom(B, 0.9)
        first.popups.setIn("c.example", true)
        first.popups.setIn("c.example", false)
        first.flush()
        val next = launch(database).choices
        // What is chosen before the stored ones are there wins.
        next.setPageZoom(B, 1.5)
        next.popups.setIn(B, true)
        next.contentModes.set(A, null)
        assertEquals(1.5, next.pageZooms[B])
        next.load()
        assertEquals(listOf(null) + all(first, A).drop(1), all(next, A))
        assertEquals(1.5, next.pageZooms[B])
        assertEquals(setOf(A, B), next.popups.choices.value.keys)
        next.flush()
        val third = launch(database).choices
        third.load()
        assertEquals(all(next, A) + all(next, B), all(third, A) + all(third, B))
        assertEquals("$A\n$B", database.writer.read { it.texts("SELECT value FROM setting WHERE key = 'popupsAllowedSites'") }.single(), "sorted, one on each line")
    }

    /** The first word of each value is what the iPhone writes. */
    @Test fun valuesAreStoredAsOnTheIPhone() = inMemory { database ->
        val launch = launch(database)
        launch.now = t0 + 0.123.seconds
        choose(launch.choices, A)
        launch.choices.flush()
        val stored = database.writer.read { db ->
            listOf("mode FROM siteContentMode", "zoom FROM sitePageZoom", "appearance FROM sitePageAppearance", "selectors FROM siteHiddenItems", "changed FROM siteHiddenItems")
                .map { db.texts("SELECT $it").single() }
        }
        assertEquals(listOf("desktop", "1.25", "off", """["#promo","a \"b\" \\ é"]""", "4000000000.123"), stored)
    }

    @Test fun aChoiceTakenBackLeavesNoRow() = inMemory { database ->
        val choices = launch(database).choices
        choices.load()
        choose(choices, A)
        choices.flush()
        for (store in listOf(choices.cookieBannersOff, choices.blockingOff, choices.openedPages, choices.popups)) store.setIn(A, false)
        choices.contentModes.set(A, null)
        choices.setPageZoom(A, 1.0)
        choices.pageAppearances.set(A, null)
        choices.hiddenItems.set(A, emptyList())
        choices.flush()
        for (table in TABLES) assertEquals(0, database.count(table), table)
        assertEquals(listOf("", ""), database.writer.read { it.texts("SELECT value FROM setting") })
    }

    /** From before a change of the steps, and damaged ones. */
    @Test fun aStoredZoomSnapsToTheNearestStep() = inMemory { database ->
        database.writer.write { db ->
            for ((site, zoom) in listOf("between" to 1.26, "actual" to 1.01, "small" to 0.01, "endless" to "9e999", "text" to "'abc'", "blob" to "x'00'")) {
                db.execute("INSERT INTO sitePageZoom (site, zoom) VALUES ('$site', $zoom)")
            }
        }
        val choices = launch(database).choices
        choices.load()
        assertEquals(mapOf("between" to 1.25, "small" to FixedChoices.pageZoomSteps.first()), choices.pageZooms.choices.value)
    }

    @Test fun aDamagedChoiceSpoilsNoOther() = inMemory { database ->
        database.writer.write { db ->
            db.execute("INSERT INTO siteContentMode VALUES ('$A', 'tablet'), ('$B', 'mobile')")
            db.execute("INSERT INTO sitePageAppearance VALUES ('$A', 'sepia'), ('$B', 'light')")
            db.execute("INSERT INTO siteHiddenItems VALUES ('$A', '{', 1), ('c.example', '[1]', 1), ('$B', '[\"#b\"]', 2)")
            db.execute("INSERT INTO setting VALUES ('popupsAllowedSites', x'FF'), ('openedBlockedPages', '$A' || char(10) || char(10) || '$B')")
        }
        val choices = launch(database).choices
        assertTrue(choices.load())
        assertEquals(mapOf(B to ContentMode.Mobile), choices.contentModes.choices.value)
        assertEquals(mapOf(B to PageAppearance.Light), choices.pageAppearances.choices.value)
        assertEquals(mapOf(B to listOf("#b")), choices.hiddenItems.choices.value.sites)
        assertEquals(setOf(A, B), choices.openedPages.choices.value.keys)
        assertEquals(emptySet<String>(), choices.popups.choices.value.keys)
        choices.popups.setIn(A, true)
        choices.flush()
        assertEquals(setOf(A), database.writer.read { SettingRows.lines(it, SettingKey.PopupSites) })
    }

    /** iOS's five tests, one for each store: it stays unread, says nothing false, and what was chosen meanwhile wins. */
    @Test fun aReadThatFailsGoesAgain() = inMemory { database ->
        val stored = launch(database).choices
        choose(stored, A)
        stored.flush()
        for (table in TABLES + "setting") {
            val launch = launch(database)
            val choices = launch.choices
            database.writer.write { it.execute("ALTER TABLE $table RENAME TO away") }
            val lines = logged { assertFalse(choices.load()) }
            assertEquals(if (table == "setting") 2 else 1, lines.size, "$lines")
            choices.contentModes.set(A, null)
            database.writer.write { it.execute("ALTER TABLE away RENAME TO $table") }
            launch.reads.end(5.seconds)
            if (table == "setting") launch.reads.end(5.seconds)
            while (choices.run { listOf(contentModes, pageZooms, pageAppearances, hiddenItems, cookieBannersOff, blockingOff, openedPages, popups) }.any { !it.isLoaded }) yield()
            assertNull(choices.contentModes[A], "a choice taken back while it was not read")
            assertEquals(all(stored, A).drop(1), all(choices, A).drop(1), table)
            choices.contentModes.set(A, ContentMode.Desktop)
            choices.flush()
        }
    }

    /** Chosen before the read, and not written yet. */
    @Test fun whatWasChosenBeforeTheReadWins() = inMemory { database ->
        launch(database).choices.run {
            choose(this, A)
            flush()
        }
        database.fails("sitePageZoom")
        val choices = launch(database).choices
        choices.setPageZoom(A, 1.5)
        choices.flush()
        assertTrue(choices.load())
        assertEquals(1.5, choices.pageZooms[A])
        assertEquals(1.25, database.writer.read(ChoiceKinds.pageZooms::read)[A])
    }

    /** Private tabs and open pages follow a list that came late. */
    @Test fun whoWatchesSeesTheStoredOnesArrive() = inMemory { database ->
        launch(database).choices.run {
            cookieBannersOff.setIn(A, true)
            flush()
        }
        val choices = launch(database).choices
        val seen = choices.cookieBannersOff.choices
        assertEquals(0, seen.value.size)
        choices.load()
        assertEquals(setOf(A), seen.first { it.isNotEmpty() }.keys)
    }

    @Test fun aChoiceThatFailsToWriteGoesAgain() = inMemory { database ->
        val launch = launch(database)
        launch.choices.load()
        database.fails("setting")
        val lines = logged {
            launch.choices.popups.setIn(A, true)
            // The write goes out as it is chosen. Only once it has failed does flush try it a second time, and not beside it.
            until { FixedChoices.storeWriteRetryDelay in launch.writes.open }
            launch.choices.flush()
        }
        assertTrue(lines.size == 2 && lines.all { "siteChoices.popups" in it }, "$lines")
        assertTrue(A in launch.choices.popups, "it holds for this launch")
        database.heals()
        launch.writes.end(FixedChoices.storeWriteRetryDelay)
        while (database.writer.read { SettingRows.lines(it, SettingKey.PopupSites) } != setOf(A)) yield()
    }

    /** One site that cannot be written holds up no other, neither its neighbours in the batch nor what comes later. */
    @Test fun aChoiceThatCannotBeWrittenHoldsUpNoOther() = inMemory { database ->
        val choices = launch(database).choices
        choices.load()
        database.fails("sitePageZoom", "NEW.site = '$A'")
        for ((site, zoom) in listOf(A to 1.25, B to 1.5, B to 0.85)) choices.setPageZoom(site, zoom)
        choices.flush()
        suspend fun zooms() = database.writer.read(ChoiceKinds.pageZooms::read)
        assertEquals(mapOf(B to 0.85), zooms())
        choices.setPageZoom("c.example", 1.5)
        choices.setPageZoom(B, 1.5)
        choices.contentModes.set(A, ContentMode.Mobile)
        choices.flush()
        assertEquals(mapOf(B to 1.5, "c.example" to 1.5), zooms())
        assertEquals(1, database.count("siteContentMode"))
        database.heals()
        choices.flush()
        assertEquals(mapOf(A to 1.25, B to 1.5, "c.example" to 1.5), zooms())
    }

    /** Past the limit the site changed longest ago goes, here and in the table, also after a launch. */
    @Test fun hiddenItemsLetGoOfTheOldestSite() = inMemory { database ->
        val big = List(FixedChoices.hiddenItemsPerSite) { "#" + "a".repeat(200) + it }
        val first = launch(database)
        first.choices.load()
        val sites = FixedChoices.hiddenItemsTotalLimit / (big.size * 200)
        for (site in 0 until sites) {
            first.choices.hiddenItems.set("s$site.example", big)
            first.now += 1.seconds
        }
        first.choices.hiddenItems.set("s0.example", listOf("#again"))
        first.choices.flush()
        val next = launch(database)
        next.now = first.now + 60.seconds
        next.choices.load()
        assertEquals(first.choices.hiddenItems.choices.value.order, next.choices.hiddenItems.choices.value.order)
        val oldest = next.choices.hiddenItems.choices.value.order.first()
        next.choices.hiddenItems.set("new.example", big)
        next.choices.hiddenItems.set("newer.example", big)
        assertFalse(oldest in next.choices.hiddenItems)
        next.choices.flush()
        assertEquals(next.choices.hiddenItems.choices.value.sites.keys, database.writer.read { it.texts("SELECT site FROM siteHiddenItems") }.toSet())
    }

    /** Each kind writes to its own table: nothing of another is touched. */
    @Test fun aClearForgetsEverySiteInMemoryAndInTheDatabase() = inMemory { database ->
        val launch = launch(database)
        val choices = launch.choices
        choices.load()
        choose(choices, A)
        choices.flush()
        // Two that wait, one of them failed.
        database.fails("siteContentMode")
        choices.contentModes.set(B, ContentMode.Mobile)
        choices.contentModes.flush()
        database.heals()
        choices.setPageZoom(B, 1.5)
        choices.clear()
        choices.flush()
        assertEquals(all(choices, "none"), all(choices, A))
        for (table in TABLES + "setting") assertEquals(0, database.count(table), table)
        choices.cookieBannersOff.setIn(B, true)
        choices.flush()
        val next = launch(database).choices
        next.load()
        assertEquals(setOf(B), next.cookieBannersOff.choices.value.keys)
        assertEquals(0, next.pageZooms.choices.value.size)
    }

    /** The stored ones must not come back with a read that began before it and ends after it. */
    @Test fun aClearDuringTheReadIsTheWholeTruth() = inMemory { database ->
        launch(database).choices.run {
            pageZooms.set(A, 1.25)
            flush()
        }
        val reading = Signal()
        val release = Signal()
        database.writer.writeWithoutTransaction { db ->
            db.trace {
                if ("site FROM sitePageZoom" in it.sql && !reading.isFired) {
                    reading.fire()
                    release.await()
                }
            }
        }
        val zooms = launch(database).choices.pageZooms
        zooms.set(B, 1.5)
        val load = launch(Dispatchers.IO) { zooms.load() }
        reading.await()
        // It forgets before it waits for the database, which the read still holds.
        val clear = launch(Dispatchers.IO) { zooms.clear() }
        while (!zooms.isLoaded) yield()
        release.fire()
        load.join()
        clear.join()
        assertEquals(emptyMap<String, Double>(), zooms.choices.value)
        assertEquals(0, database.count("sitePageZoom"))
    }

    /** One kind that fails keeps no other from its turn. */
    @Test fun aClearGoesThroughEveryKind() = inMemory { database ->
        val choices = launch(database).choices
        choices.load()
        choose(choices, A)
        choices.flush()
        database.writer.write { it.execute("CREATE TEMP TRIGGER stays BEFORE DELETE ON main.sitePageZoom BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        assertTrue(runCatching { choices.clear() }.isFailure)
        assertEquals(all(choices, "none"), all(choices, A))
        for (table in TABLES + "setting") assertEquals(if (table == "sitePageZoom") 1 else 0, database.count(table), table)
    }

    /** The rows are still there, and go with the next try. */
    @Test fun aClearThatFailsForgetsAllTheSame() = inMemory { database ->
        launch(database).choices.run {
            choose(this, A)
            flush()
        }
        val choices = launch(database).choices
        database.writer.write { it.execute("CREATE TEMP TRIGGER stays BEFORE DELETE ON main.sitePageZoom BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        assertTrue(runCatching { choices.clear() }.isFailure)
        choices.pageZooms.load()
        assertNull(choices.pageZooms[A])
    }

    /** Whoever hears of a choice may answer with another at once. */
    @Test fun theLastChoiceIsTheStoredOne() = inMemory { database ->
        val choices = launch(database).choices
        choices.load()
        val answer = launch(Dispatchers.Unconfined) {
            val _ = choices.pageZooms.choices.first { it[A] == 1.25 }
            choices.pageZooms.set(A, 1.5)
        }
        choices.pageZooms.set(A, 1.25)
        answer.join()
        choices.flush()
        assertEquals(1.5, choices.pageZooms[A])
        assertEquals(mapOf(A to 1.5), database.writer.read(ChoiceKinds.pageZooms::read))
    }

    /** Between the step in memory and the place that the delete gets among the writes. */
    @Test fun whatIsChosenInTheMiddleOfAClearStays() = inMemory { database ->
        val choices = launch(database).choices
        choices.load()
        choices.pageZooms.set(A, 1.25)
        val meanwhile = launch(Dispatchers.Unconfined) {
            val _ = choices.pageZooms.choices.first { it.isEmpty() }
            choices.pageZooms.set(B, 1.5)
        }
        choices.clear()
        meanwhile.join()
        choices.flush()
        assertEquals(mapOf(B to 1.5), choices.pageZooms.choices.value)
        assertEquals(mapOf(B to 1.5), database.writer.read(ChoiceKinds.pageZooms::read))
    }

    /** Also when the delete fails, and in the order in which they were chosen. */
    @Test fun whatIsChosenInTheMiddleOfAClearHasItsOwnWrite() = inMemory { database ->
        val launch = launch(database)
        val items = launch.choices.hiddenItems
        launch.choices.load()
        items.set("old.example", listOf("#old"))
        launch.choices.flush()
        database.writer.write { it.execute("CREATE TEMP TRIGGER stays BEFORE DELETE ON main.siteHiddenItems BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        val meanwhile = launch(Dispatchers.Unconfined) {
            val _ = items.choices.first { it.sites.isEmpty() }
            for (site in listOf(B, A)) {
                launch.now += 1.seconds
                items.set(site, listOf("#new"))
            }
        }
        assertTrue(runCatching { launch.choices.clear() }.isFailure)
        meanwhile.join()
        items.flush()
        database.writer.write { it.execute("DROP TRIGGER stays") }
        assertEquals(listOf("old.example", B, A), database.writer.read(HiddenItemsKind::read).order)
    }

    @Test fun clearingTheRowsTakesEveryKind() = inMemory { database ->
        launch(database).choices.run {
            choose(this, A)
            flush()
        }
        database.clearBrowsingData(null)
        for (table in TABLES) assertEquals(0, database.count(table), table)
        assertEquals(listOf(SettingKey.CompactionDue.text), database.writer.read { it.texts("SELECT key FROM setting") })
    }

    @Test fun permissionsAreRememberedPerSite() = inMemory { database ->
        val site = "https://a.example"
        assertNull(database.sitePermission(SitePermission.Camera, site))
        database.setSitePermissions(true, listOf(SitePermission.Camera), site)
        database.setSitePermissions(false, listOf(SitePermission.Microphone, SitePermission.Location), site)
        database.setSitePermissions(false, listOf(SitePermission.Camera), site)
        val answers = mapOf(SitePermission.Camera to false, SitePermission.Microphone to false, SitePermission.Location to false)
        assertEquals(answers, database.sitePermissions(site))
        assertEquals(emptyMap<Any, Any>(), database.sitePermissions("http://a.example"))
        assertEquals(listOf("camera", "location", "microphone"), database.writer.read { it.texts("SELECT permission FROM sitePermission ORDER BY 1") })
    }

    /** A prompt was up while the person cleared. */
    @Test fun anAnswerFromBeforeAClearIsNotRemembered() = inMemory { database ->
        val site = "https://a.example"
        val before = database.sitePermissionClears
        database.setSitePermissions(true, listOf(SitePermission.Camera), site)
        database.writer.write { database.clearSitePermissions(it) }
        database.setSitePermissions(true, listOf(SitePermission.Camera), site, before)
        assertEquals(emptyMap<Any, Any>(), database.sitePermissions(site))
        // One that failed did not clear anything.
        val _ = runCatching {
            database.writer.write {
                database.clearSitePermissions(it)
                error("no")
            }
        }
        database.setSitePermissions(true, listOf(SitePermission.Camera), site, before + 1)
        assertEquals(1, database.sitePermissions(site).size)
    }

    private companion object {
        val TABLES = listOf("siteContentMode", "sitePageZoom", "sitePageAppearance", "siteHiddenItems", "cookieBannersOff", "blockingAllowList")
    }
}

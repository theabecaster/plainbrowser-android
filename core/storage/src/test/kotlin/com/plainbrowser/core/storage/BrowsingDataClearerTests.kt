package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ContentMode
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.Database
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Clear History and Data, with real files and databases. What later steps bring stands here as files, so that a copy of the folder has all of it. */
class BrowsingDataClearerTests {
    private val other: ProfileID = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val site = "secret.example"

    /** One Keystore for all processes and copies of a test. */
    private val keys = StandInKeys()
    private val openTab = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val openPage = TabRestorationState("https://$site/", "Secret", storage = PageStorage("https://$site/", "words"))

    /** One process with its data in [folder]. */
    private inner class Phone(val folder: File, private val now: Instant = t0) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val databases = Databases(RestoreGate.NothingToRestore) { folder.resolve("databases") }
        val choices = SiteChoices(databases::main, scope)

        /** Called when a number that cannot be read is raised. */
        var atRaise: () -> Unit = {}
        val generation = ClearGeneration({ atRaise().let { now } }) { folder.resolve("own") }
        val mark = folder.resolve("own/clear-in-progress")

        /** The real files of the tabs, as [generation] lets them be seen. */
        fun tabFiles(generation: ClearGeneration = this.generation) =
            TabStateFiles(SealedFiles("tab-state", keys, KeyLosses { folder.resolve("own") }) { folder.resolve("own/TabState") }, generation)
        private val tabStates = tabFiles()

        /** The mark of a clear that was reported as failed. */
        val failed = folder.resolve("own/clear-failed")
        fun owed(): ClearMark = ClearMark.of(failed.readText())!!.also { assertFalse(mark.exists()) }

        /** Names of the parts outside that fail. */
        val failing = HashSet<String>()
        val steps: MutableList<String> = Collections.synchronizedList(ArrayList())

        /** Called before each step outside, in its middle and after it. */
        var at: (String) -> Unit = {}

        private fun step(name: String, vararg files: String) {
            steps += name
            at("before $name")
            if (name in failing) throw IOException(name)
            for (file in files) {
                Files.deleteIfExists(folder.resolve(file).toPath())
                at("in $name")
            }
        }

        private val elsewhere = ClearedElsewhere(
            otherProfiles = { databases.main().writer.read { db -> db.texts("SELECT id FROM profile") }.map(UUID::fromString) - Profile.defaultID },
            stopIconFetches = { step("stop icons") },
            clearLaunchRecords = { step("launch", "launch") },
            forgetCopies = { step("copies") },
            clearWebsiteData = { profiles ->
                steps += "websites"
                profiles.filterTo(HashSet()) { profile -> runCatching { step("website $profile", "website-$profile") }.isFailure }
            },
            rewriteTabFiles = { step("tabs", "tab-1", "tab-2"); tabStates.clearSiteData() },
            eraseHearts = { step("hearts", "hearts") },
            clearCommentMentions = { step("mentions", "mentions") },
            forgetAppealWords = { step("appeals", "appeals") },
            fetchIconsAgain = { step("icons again") },
        )
        val clearer = BrowsingDataClearer(databases, choices, generation, elsewhere, { now }) { folder.resolve("own") }

        suspend fun all() = listOf(databases.main(), databases.database(other)!!)

        /** Something in every place that a clear knows. */
        suspend fun fill() {
            val main = databases.main()
            main.writer.write { db ->
                for (id in listOf(Profile.defaultID, other)) db.execute("INSERT OR REPLACE INTO profile (id, name, position) VALUES ('${id.iosText}', 'p', 0)")
            }
            for (database in all()) {
                database.apply(
                    change("https://$site/", "Secret words"), HistoryChange.Pick("a", "https://$site/", t0), HistoryChange.Trackers(listOf("t.example"), site, t0),
                )
                database.saveFavicon(Favicon(site, byteArrayOf(1), t0))
                database.addFavorite("https://kept.example/", "Kept")
            }
            val tab = TabEntry(url = "https://kept.example/", title = "Kept", createdAt = t0, profileID = Profile.defaultID)
            main.tabs.enqueue(listOf(TabChange.Archive(listOf(tab), t0)))
            main.tabs.flush()
            main.saveDownload(DownloadEntry(UUID.randomUUID(), "a.pdf", null, 1, t0, 1), main.downloadClears)
            main.setSitePermissions(true, listOf(SitePermission.Camera), "https://$site")
            choices.load()
            choices.contentModes.set(site, ContentMode.Desktop)
            choices.setPageZoom(site, 1.5)
            choices.popups.setIn(site, true)
            choices.openedPages.setIn(site, true)
            choices.flush()
            main.writer.write { db ->
                SettingKey.PendingFriend.write(db, "https://friend.example/")
                SettingKey.TabLayout.write(db, "left")
            }
            for (name in files) folder.resolve(name).writeText("x")
            tabStates.save(openTab, isPrivate = false, openPage, generation.load())
            tabStates.flush()
        }

        /** Every place of [fill] that still has something of before [t0]. */
        suspend fun left(): Set<String> = buildSet {
            for ((name, database) in listOf("main", "other").zip(all())) {
                database.history.flush()
                database.writer.read { db ->
                    for (table in cleared.keys) if (db.long("SELECT count(*) FROM $table WHERE ${cleared[table]}") > 0) add("$name.$table")
                    for (index in listOf("historyRanked", "historyLead")) if (db.long("SELECT count(*) FROM $index WHERE $index MATCH 'secret'") > 0) add("$name.$index")
                    for (key in SettingKey.entries) if (key.isCleared && key.read(db) != null) add(key.text)
                }
            }
            addAll(files.filter { folder.resolve(it).exists() })
            // As before any clear, so it is the file that says what is in it and not the number beside it.
            val state = tabFiles(ClearGeneration { folder.resolve("no-clear-yet") }.also { it.load() }).read(openTab)
            if (state == TabStateFiles.Read.Found(openPage)) add("site data") else assertEquals(TabStateFiles.Read.Found(openPage.withoutSiteData()), state)
        }

        suspend fun assertKept(why: String) {
            for (database in all()) assertEquals(1, database.count("favorite"), why)
            assertEquals(1, databases.main().count("tab"), why)
            assertEquals("left", databases.main().writer.read(SettingKey.TabLayout::read), why)
        }

        suspend fun end() {
            scope.cancel()
            // One that never opened, or whose profile is gone, has nothing to close.
            for (id in listOf(Profile.defaultID, other)) { val _ = runCatching { databases.database(id)?.close() } }
        }
    }

    private val files = listOf("website-${Profile.defaultID}", "website-$other", "tab-1", "tab-2", "hearts", "mentions", "appeals", "launch")
    private val before = "<= '2096-10-02 07:06:40.000'"
    private val cleared = BrowsingDataTables.choices.associateWith { "1" } + mapOf(
        "historyVisit" to "visitedAt $before", "historyPlace" to "lastVisitedAt $before", "inputHistory" to "lastUsedAt $before",
        "trackerBlock" to "lastBlockedAt $before", "favicon" to "updatedAt $before", "downloadEntry" to "finishedAt $before",
    )

    private fun inFolder(body: (File) -> Unit) {
        val folder = Isolated.folder()
        try {
            body(folder)
        } finally {
            folder.deleteTree()
        }
    }

    private fun phone(body: suspend (Phone) -> Unit) = inFolder { phone(it, body = body) }

    private fun phone(folder: File, now: Instant = t0, body: suspend (Phone) -> Unit) = runBlocking(Dispatchers.Default) {
        folder.resolve("own").mkdirs()
        val phone = Phone(folder, now)
        try {
            body(phone)
        } finally {
            phone.end()
        }
    }

    @Test fun everythingGoesAndTheRestStays() = phone { phone ->
        phone.fill()
        val all = phone.left()
        assertEquals(2 * 6 - 1 + 3 + 3 + 2 * 2 + files.size + 1, all.size, "$all")
        // One visit still waits.
        phone.databases.main().history.record(visit("https://$site/late"))
        assertTrue(phone.clearer.clear())
        assertEquals(emptySet<String>(), phone.left())
        phone.assertKept("cleared")
        assertNull(phone.choices.contentModes[site])
        assertFalse(phone.mark.exists() || phone.failed.exists())
        assertEquals(1L, phone.generation.current)
        assertEquals(
            listOf("stop icons", "launch", "copies", "websites", "website ${Profile.defaultID}", "website $other", "tabs", "hearts", "mentions", "appeals", "icons again"),
            phone.steps,
        )
        for (database in phone.all()) {
            database.maintenance.idle()
            assertNull(database.writer.read(SettingKey.CompactionDue::read))
        }
        // Nothing is owed.
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(1L, phone.generation.current)
    }

    /** The process may end before any statement and in every step outside. Then the next start does the rest, or nothing had begun. */
    @Test fun aKillAnywhereIsFinishedAtTheNextStart() = inFolder { folder ->
        val kills = LinkedHashMap<String, File>()
        // The clock was set back before the clear: what goes is dated later.
        phone(folder.resolve("live"), now = t0 - 3600.seconds) { phone ->
            phone.fill()
            phone.databases.main().history.record(visit("https://$site/late"))
            val copy = { why: String ->
                synchronized(kills) {
                    val name = "${kills.size}"
                    phone.folder.copyRecursively(folder.resolve(name))
                    kills["$name $why"] = folder.resolve(name)
                }
            }
            copy("before all")
            phone.at = copy
            for (database in phone.all()) database.writer.writeWithoutTransaction { db -> db.trace { copy(it.sql) } }
            // No compaction meanwhile: a copy must not be made while another thread writes.
            val (main, others) = phone.all()
            main.maintenance.run {
                others.maintenance.run {
                    assertTrue(phone.clearer.clear())
                    for (database in listOf(main, others)) database.writer.writeWithoutTransaction { db -> db.trace(null) }
                    copy("after all")
                }
            }
        }
        assertTrue(kills.size > 50, "${kills.size}")
        var finished = 0
        for ((why, copy) in kills) phone(copy, now = t0 + 60.seconds) { phone ->
            val isOwed = phone.mark.exists()
            val all = phone.left().size
            assertTrue(phone.clearer.finishAtStart(), why)
            val left = phone.left()
            if (isOwed) finished++
            // Without a mark it is all there or all gone.
            assertEquals(if (isOwed) 0 else all, left.size, "$why: $left")
            assertTrue(isOwed || all == 0 || why.startsWith("0 "), "$why: $all")
            phone.assertKept(why)
            assertFalse(phone.mark.exists(), why)
            if (isOwed) assertTrue(phone.generation.load()!! >= 1, why)
        }
        assertTrue(finished > 50, "$finished")
    }

    /** Each part alone fails: the clear says so, the others are done, and the next start does that one. */
    @Test fun aPartThatFailsIsDoneAtTheNextStart() = inFolder { folder ->
        val parts = mapOf(
            "copies" to emptySet(), "website $other" to setOf("website-$other"), "tabs" to setOf("tab-1", "tab-2", "site data"), "hearts" to setOf("hearts"),
            "mentions" to setOf("mentions"), "appeals" to setOf("appeals"), "launch" to setOf("launch"),
        )
        for ((part, rest) in parts) {
            val place = folder.resolve(part.replace(' ', '-'))
            phone(place) { phone ->
                phone.fill()
                phone.failing += part
                assertFalse(phone.clearer.clear(), part)
                assertEquals(rest, phone.left(), part)
                assertEquals(1, phone.owed().parts.size, part)
                // It fails again.
                assertFalse(phone.clearer.finishAtStart(), part)
                assertEquals(1, phone.owed().parts.size, part)
            }
            phone(place, now = t0 + 60.seconds) { phone ->
                phone.databases.main().apply(change("https://later.example/", at = 30))
                assertTrue(phone.clearer.finishAtStart(), part)
                assertEquals(emptySet<String>(), phone.left(), part)
                assertEquals(1, phone.databases.main().places().size, part)
                assertEquals(3L, phone.generation.current, part)
                assertFalse(phone.mark.exists() || phone.failed.exists(), part)
            }
        }
    }

    @Test fun aDatabaseThatFailsKeepsItsPart() = phone { phone ->
        phone.fill()
        val database = phone.databases.database(other)!!
        database.writer.write { it.execute("ALTER TABLE favicon RENAME TO away") }
        assertFalse(phone.clearer.clear())
        assertEquals(listOf(ClearPart(ClearPart.Kind.ProfileDatabase, other)), phone.owed().parts)
        database.writer.write { it.execute("ALTER TABLE away RENAME TO favicon") }
        assertEquals(setOf("historyVisit", "historyPlace", "inputHistory", "trackerBlock", "favicon", "historyRanked", "historyLead").map { "other.$it" }.toSet(), phone.left())
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(emptySet<String>(), phone.left())
    }

    /** The disk is full, or the number cannot be written: nothing is removed, now or later. */
    @Test fun withoutAMarkOrANumberNothingGoes() = inFolder { folder ->
        for (name in listOf(ClearMark.RUNNING + ".new", ClearGeneration.FILE + ".new")) phone(folder.resolve(name)) { phone ->
            phone.fill()
            val all = phone.left()
            // A folder where the file should come.
            val wall = phone.folder.resolve("own/$name").also { it.mkdirs() }
            assertFalse(phone.clearer.clear())
            assertEquals(all, phone.left())
            assertEquals(emptyList<String>(), phone.steps)
            assertFalse(phone.mark.exists() || phone.failed.exists())
            wall.delete()
            assertTrue(phone.clearer.finishAtStart())
            assertEquals(all, phone.left())
        }
    }

    /** The earlier clear removed something already, so the rest of it is still owed when the next one cannot begin. */
    @Test fun aClearThatCannotBeginLeavesTheEarlierOne() = phone { phone ->
        phone.fill()
        phone.failing += "hearts"
        assertFalse(phone.clearer.clear())
        val owed = phone.owed()
        val wall = phone.folder.resolve("own/${ClearGeneration.FILE}.new").also { it.mkdirs() }
        assertFalse(phone.clearer.clear())
        assertEquals(owed, phone.owed())
        // The start cannot raise the number either: all of it waits.
        phone.failing.clear()
        assertFalse(phone.clearer.finishAtStart())
        assertEquals(owed, phone.owed())
        wall.delete()
        assertTrue(phone.clearer.finishAtStart())
    }

    /** There is no room to write anything back. */
    @Test fun aFullDiskLosesNoEarlierMark() = phone { phone ->
        phone.fill()
        phone.failing += "hearts"
        assertFalse(phone.clearer.clear())
        val earlier = listOf(phone.mark, phone.failed).first(File::exists)
        val owed = earlier.readText()
        phone.folder.resolve("own/${ClearGeneration.FILE}").writeText("x")
        val walls = listOf(phone.mark, phone.failed).map { File("$it.new") }
        phone.atRaise = {
            walls.forEach { it.mkdirs() }
            throw IOException("no room")
        }
        assertFalse(phone.clearer.clear())
        assertEquals(owed, earlier.readText())
        phone.atRaise = {}
        walls.forEach { it.delete() }
        phone.failing.clear()
        phone.choices.contentModes.set("new.example", ContentMode.Desktop)
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(ContentMode.Desktop, phone.choices.contentModes["new.example"])
    }

    /** The commit is there, but a loss of power could still take it back. */
    @Test fun aClearThatIsNotDurableIsOwed() = phone { phone ->
        phone.fill()
        for ((database, part) in phone.all().zip(listOf(ClearPart(ClearPart.Kind.MainDatabase), ClearPart(ClearPart.Kind.ProfileDatabase, other)))) {
            val reading = Signal()
            val release = Signal()
            val long = CoroutineScope(Dispatchers.IO).async {
                database.writer.read {
                    val _ = it.long("SELECT count(*) FROM historyVisit")
                    reading.fire()
                    release.await()
                }
            }
            reading.await()
            assertFalse(phone.clearer.clear())
            assertEquals(listOf(part), phone.owed().parts)
            release.fire()
            long.await()
            assertTrue(phone.clearer.finishAtStart())
        }
    }

    /** The process ended in the later one, which owes all that the earlier one did. */
    @Test fun ofTwoMarksTheOneThatRunsCounts() = phone { phone ->
        phone.fill()
        phone.failed.writeText(ClearMark(t0 - 60.seconds, listOf(ClearPart(ClearPart.Kind.Hearts))).text)
        phone.mark.writeText(ClearMark(t0, listOf(ClearPart(ClearPart.Kind.MainDatabase), ClearPart(ClearPart.Kind.Hearts))).text)
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(0, phone.databases.main().places().size)
        assertFalse(phone.mark.exists() || phone.failed.exists())
    }

    /** An icon that is still being fetched would come back. */
    @Test fun withoutAStopOfTheIconsNoDatabaseIsDone() = phone { phone ->
        phone.fill()
        phone.failing += "stop icons"
        assertFalse(phone.clearer.clear())
        assertEquals(listOf(ClearPart(ClearPart.Kind.MainDatabase), ClearPart(ClearPart.Kind.ProfileDatabase, other)), phone.owed().parts)
        assertEquals("icons again", phone.steps.last())
        phone.failing.clear()
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(emptySet<String>(), phone.left())
    }

    /** From then on somebody browses, and what has a later date stays. */
    @Test fun aStartThatCannotFinishLetsTheTimeCount() = phone { phone ->
        phone.fill()
        val database = phone.databases.main()
        val wall = phone.folder.resolve("own/${ClearGeneration.FILE}.new")
        for (cannotBegin in listOf(true, false)) {
            phone.failed.delete()
            phone.mark.writeText(ClearMark(t0, listOf(ClearPart(ClearPart.Kind.MainDatabase))).text)
            if (cannotBegin) wall.mkdirs() else database.writer.write { it.execute("ALTER TABLE favicon RENAME TO away") }
            assertFalse(phone.clearer.finishAtStart())
            assertTrue(phone.failed.exists())
            assertEquals(ClearMark(t0, listOf(ClearPart(ClearPart.Kind.MainDatabase))), phone.owed())
            wall.delete()
        }
        database.writer.write { it.execute("ALTER TABLE away RENAME TO favicon") }
        database.apply(change("https://later.example/", at = 30))
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(listOf("https://later.example/"), database.places().map { it.url })
    }

    /** Dates are kept in milliseconds, the nearest: both are 00.001 there. */
    @Test fun theTimeOfAClearIsRoundedAsTheDates() = inFolder { folder ->
        phone(folder, now = t0 + 0.0009.seconds) { phone ->
            phone.fill()
            val database = phone.databases.main()
            database.apply(HistoryChange.Visit(visit("https://fraction.example/").copy(visitedAt = t0 + 0.0006.seconds)))
            database.writer.write { it.execute("ALTER TABLE favicon RENAME TO away") }
            assertFalse(phone.clearer.clear())
            database.writer.write { it.execute("ALTER TABLE away RENAME TO favicon") }
            assertTrue(phone.clearer.finishAtStart())
            assertEquals(0, database.places().size)
        }
    }

    /** Everything that lies outside goes all the same, and so does the other profile's database, which the mark names. */
    @Test fun aMainDatabaseThatDoesNotOpenHoldsUpNothingElse() = inFolder { folder ->
        val main = ClearPart(ClearPart.Kind.MainDatabase)
        for (isDamaged in listOf(false, true)) {
            val place = folder.resolve("$isDamaged")
            phone(place) { phone ->
                phone.fill()
                assertTrue(phone.left().containsAll(files))
            }
            for (end in listOf("-wal", "-shm")) place.resolve("databases/plain.sqlite$end").delete()
            place.resolve("databases/plain.sqlite").writeText("no database ".repeat(1000))
            phone(place) { phone ->
                val parts = ClearPart.Kind.entries.filter { !it.hasProfile }.map { ClearPart(it) } + ClearPart(ClearPart.Kind.ProfileDatabase, other) +
                    listOf(Profile.defaultID, other).map { ClearPart(ClearPart.Kind.WebsiteData, it) }
                phone.mark.writeText(if (isDamaged) "?" else ClearMark(t0, parts).text)
                assertFalse(phone.clearer.finishAtStart())
                assertEquals(1L, phone.generation.current)
                // Nobody knows the other profile when neither the mark nor the database names it. Then the mark stays as it is.
                assertEquals(if (isDamaged) listOf("website-$other") else emptyList(), files.filter { place.resolve(it).exists() })
                if (isDamaged) assertEquals("?", phone.failed.readText()) else assertEquals(listOf(main), phone.owed().parts)
                assertEquals(if (isDamaged) 1 else 0, phone.databases.database(other)!!.places().size)
            }
        }
    }

    /** Its files go with it. */
    @Test fun aProfileThatIsDeletedMeanwhileIsDone() = phone { phone ->
        phone.fill()
        val database = phone.databases.database(other)!!
        val gone = CompletableDeferred<Boolean>()
        database.writer.writeWithoutTransaction { db ->
            db.trace { event ->
                if (event.sql == "DELETE FROM historyVisit" && !gone.isCompleted) {
                    CoroutineScope(Dispatchers.IO).launch { val _ = gone.complete(phone.databases.remove(other)) }
                    while (runBlocking { phone.databases.database(other) } != null) Thread.yield()
                }
            }
        }
        assertTrue(phone.clearer.clear())
        assertTrue(gone.await())
        assertFalse(phone.mark.exists() || phone.failed.exists())
    }

    @Test fun aDamagedMarkMeansAllParts() = inFolder { folder ->
        for ((at, text) in listOf("", "1\n5\nmain", "1\n5\nmain\nnew part\nend", "2\n5\nend", "1\nx\nend").withIndex()) phone(folder.resolve("$at")) { phone ->
            phone.fill()
            phone.mark.writeText(text)
            assertTrue(phone.clearer.finishAtStart(), text)
            assertEquals(emptySet<String>(), phone.left(), text)
        }
    }

    @Test fun aProfileThatIsGoneIsNotMadeAnew() = phone { phone ->
        phone.fill()
        val gone = UUID.randomUUID()
        phone.mark.writeText(ClearMark(t0, listOf(ClearPart(ClearPart.Kind.ProfileDatabase, gone), ClearPart(ClearPart.Kind.WebsiteData, gone))).text)
        assertTrue(phone.clearer.finishAtStart())
        assertEquals(1, phone.folder.resolve("databases/Profiles").list()!!.size)
        assertFalse("websites" in phone.steps)
    }

    @Test fun theMarkComesBackAsItWasWritten() {
        val mark = ClearMark(t0, ClearPart.Kind.entries.map { ClearPart(it, other.takeIf { _ -> it.hasProfile }) })
        assertEquals(mark, ClearMark.of(mark.text))
        for (damaged in listOf("main x", "profile", "profile x", "website ${other.iosText} ", "nothing")) assertNull(ClearPart.of(damaged), damaged)
    }

    /** Two windows. */
    @Test fun oneRunsAfterAnother() = phone { phone ->
        phone.fill()
        assertEquals(listOf(true, true), List(2) { async(phone) }.awaitAll())
        assertEquals(phone.steps.take(11), phone.steps.drop(11))
        assertEquals(2L, phone.generation.current)
    }

    private fun async(phone: Phone) = CoroutineScope(Dispatchers.Default).async { phone.clearer.clear() }

    @Test fun theNumberOnlyGoesUp() = inFolder { folder ->
        runBlocking {
            val file = folder.resolve(ClearGeneration.FILE)
            val generation = ClearGeneration({ t0 }) { folder }
            assertNull(generation.current)
            assertEquals(0L, generation.load())
            generation.raise()
            generation.raise()
            assertEquals(2L, ClearGeneration { folder }.load())
            for ((at, damaged) in listOf("", "x", "-1", "${Long.MAX_VALUE}").withIndex()) {
                file.writeText(damaged)
                assertNull(generation.load(), damaged)
                assertNull(generation.current)
                generation.raise()
                assertEquals(4_000_000_000_000 + at, generation.load(), damaged)
            }
        }
    }

    /** Whether it was read or raised first. */
    @Test fun theFirstNumberStays() = inFolder { folder ->
        runBlocking {
            for (isRead in listOf(true, false)) {
                val generation = ClearGeneration { folder }
                val before = ClearGeneration { folder }.load()
                if (isRead) generation.load()
                generation.raise()
                generation.load()
                assertEquals(before to before!! + 1, generation.first to generation.current)
            }
        }
    }

    /** The clock was set back, and the file is damaged once more. */
    @Test fun theNumberNeverGoesBelowTheLastOne() = inFolder { folder ->
        runBlocking {
            folder.mkdirs()
            var now = t0
            val file = folder.resolve(ClearGeneration.FILE).also { it.writeText("x") }
            val generation = ClearGeneration({ now }) { folder }
            generation.raise()
            assertEquals(4_000_000_000_000, generation.current)
            for ((at, clock) in listOf(t0, t0 - 3600.seconds, Instant.fromEpochMilliseconds(-5)).withIndex()) {
                now = clock
                file.writeText("x")
                assertNull(generation.load())
                generation.raise()
                assertEquals(4_000_000_000_001 + at, generation.current)
            }
            ClearGeneration({ Instant.fromEpochMilliseconds(-5) }) { folder.also { file.writeText("x") } }.raise()
            assertEquals(1L, ClearGeneration { folder }.load())
        }
    }

    /** Whoever reads the number while it is raised must not put the old one back, and none may be given twice. */
    @Test fun eachRaiseHasItsTurn() = inFolder { folder ->
        runBlocking(Dispatchers.Default) {
            val generation = ClearGeneration { folder }
            for (round in 1L..50) {
                val works = listOf<suspend () -> Unit>({ generation.load() }, { generation.raise() }, { generation.raise() }, { generation.load() })
                val failures = works.map { async { runCatching { it() }.exceptionOrNull() } }.awaitAll().filterNotNull()
                assertEquals(emptyList<Throwable>(), failures)
                assertEquals(2 * round, generation.current)
            }
        }
    }

    // The sides

    private fun Database.tables() = texts(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND (sql LIKE 'CREATE VIRTUAL%' OR NOT EXISTS (SELECT 1 FROM sqlite_master s " +
            "WHERE s.sql LIKE 'CREATE VIRTUAL%' AND sqlite_master.name LIKE replace(s.name, '_', '\\_') || '\\_%' ESCAPE '\\'))",
    )

    /** A new table must say whether it goes. */
    @Test fun everyTableHasASide() = inMemory { database ->
        val goes = BrowsingDataTables.run { history + choices + others }
        assertEquals(emptySet<String>(), goes intersect BrowsingDataTables.kept)
        assertEquals((goes + BrowsingDataTables.kept).sorted(), database.writer.read { it.tables() }.sorted())
        assertEquals(setOf("popupsAllowedSites", "openedBlockedPages", "PlainPendingFriend"), SettingKey.entries.filter { it.isCleared }.map { it.text }.toSet())
    }

    /** What the sides say is what the statements do. */
    @Test fun aClearTouchesNoTableThatStays() = inMemory { database ->
        val statements = Collections.synchronizedList(ArrayList<String>())
        database.writer.writeWithoutTransaction { db -> db.trace { statements += it.sql } }
        // The compaction waits for its turn: it is no part of this.
        database.maintenance.run { for (end in listOf(null, t0)) database.clearBrowsingData(end) }
        fun isWritten(table: String) = statements.any { Regex("(DELETE FROM|INTO|UPDATE) \"?$table\\b").containsMatchIn(it) }
        for (table in BrowsingDataTables.kept - "setting") assertFalse(isWritten(table), table)
        for (table in BrowsingDataTables.run { history + choices + others }) assertTrue(isWritten(table), table)
    }

    /** What came after [t0] stays, with a rank that knows nothing of before, and no word of what went is left in the index. */
    @Test fun upToAMomentOnly() = inMemory { database ->
        database.apply(
            change("https://both.example/", "Old words"), change("https://both.example/", "New", at = 60), change("https://old.example/", "Secret"),
            HistoryChange.Pick("b", "https://both.example/", t0 + 60.seconds), HistoryChange.Pick("o", "https://old.example/", t0),
            HistoryChange.Trackers(listOf("t.example"), "new.example", t0 + 60.seconds),
        )
        for (pick in 0..3) database.apply(HistoryChange.Pick("n", "https://both.example/", t0 + if (pick < 3) 0.seconds else 60.seconds))
        database.saveFavicon(Favicon("new.example", byteArrayOf(1), t0 + 60.seconds))
        suspend fun wordsLeft() = database.count("historyRanked_data WHERE instr(block, CAST('secret' AS BLOB)) > 0")
        assertTrue(wordsLeft() > 0)
        database.clearBrowsingData(t0)
        assertEquals(0, wordsLeft())
        val place = database.places().single()
        assertEquals("https://both.example/", place.url)
        assertEquals(1, place.visitCount)
        for (table in listOf("historyVisit", "trackerBlock", "favicon")) assertEquals(1, database.count(table), table)
        assertEquals(listOf("1.0", "1.0"), database.writer.read { it.texts("SELECT useCount FROM inputHistory") }, "a pick counts no older ones")
        assertEquals(1, database.count("historyRanked_docsize"))
        inMemory { fresh ->
            fresh.apply(change("https://both.example/", "New", at = 60))
            assertEquals(fresh.places().single().frecency, place.frecency)
        }
    }

    /** Nobody can say that such a row is new. And none may stop the others for good. */
    @Test fun aRowWithADamagedDateIsOld() = inMemory { database ->
        val page = "https://new.example/"
        val dates = listOf("'zzzz'", "x'FF'", "'9999-12'", "9e99", "CAST('9999-12-31 00:00:00.000' AS BLOB)")
        for (at in dates.indices) database.apply(change("https://orphan$at.example/"), change("https://damaged$at.example/"), change(page, at = 60))
        database.apply(change(page, at = 61))
        database.writer.write { db ->
            for ((at, date) in dates.withIndex()) {
                db.execute("UPDATE historyVisit SET visitedAt = $date WHERE url IN ('https://orphan$at.example/', 'https://damaged$at.example/')")
                db.execute("UPDATE historyVisit SET visitedAt = $date WHERE id = (SELECT id FROM historyVisit WHERE url = '$page' ORDER BY id LIMIT 1 OFFSET $at)")
                db.execute("UPDATE historyPlace SET lastVisitedAt = $date WHERE url = 'https://damaged$at.example/'")
                db.execute("INSERT INTO inputHistory VALUES ('a$at', '$page', 1, $date)")
                db.execute("INSERT INTO favicon VALUES ('a$at.example', x'01', $date)")
            }
            db.execute("UPDATE historyPlace SET lastVisitedAt = 'zzzz' WHERE url = '$page'")
        }
        assertNull(runCatching { database.clearBrowsingData(t0) }.exceptionOrNull())
        assertEquals(listOf(page to 1L), database.places().map { it.url to it.visitCount })
        for ((table, rows) in listOf("historyVisit" to 1L, "inputHistory" to 0L, "favicon" to 0L)) assertEquals(rows, database.count(table), table)
    }

    /** Nothing of this step writes for a sync that does not exist (docs/plan/04, D4). */
    @Test fun theSyncTablesStayEmpty() = phone { phone ->
        phone.fill()
        val sync = BrowsingDataTables.kept.filter { it.startsWith("sync") }
        assertEquals(7, sync.size)
        suspend fun assertEmpty(why: String) = phone.all().forEach { for (table in sync) assertEquals(0, it.count(table), "$table after $why") }
        assertEmpty("what a person does")
        phone.databases.main().history.deleteHistory("https://$site/")
        phone.clearer.clear()
        assertEmpty("a clear")
        phone.databases.main().tabs.enqueue(listOf(TabChange.DeleteProfile(other)))
        phone.databases.main().tabs.flush()
        assertEmpty("a profile's delete")
    }
}

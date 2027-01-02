package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.downloadsAtOnce
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.core.storage.DownloadEntry
import com.plainbrowser.core.storage.DownloadEntry.SystemFile
import com.plainbrowser.core.storage.DownloadPlace
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** iOS's `DownloadListTests`, and what is Android's own. The loop of each case is the main thread. */
class DownloadsTests {
    @TempDir lateinit var staging: File
    private val time = Instant.fromEpochSeconds(1_800_000_000)

    private class MemoryStore : DownloadStore {
        val rows = CopyOnWriteArrayList<DownloadEntry>()
        var failingReads = 0
        var reads = 0
        var failsClear = false
        var saving: CompletableDeferred<Unit>? = null
        override suspend fun entries(): List<DownloadEntry> {
            reads++
            if (failingReads-- > 0) throw IOException("busy")
            return rows.toList()
        }
        override suspend fun save(entry: DownloadEntry) {
            saving?.await()
            rows += entry
        }
        override suspend fun delete(ids: Collection<UUID>) { rows.removeAll { it.id in ids } }
        var hasCleared = false
        override suspend fun clear() {
            if (failsClear) throw IOException("full")
            hasCleared = true
            rows.clear()
        }
    }

    private class MemoryPlace : DownloadPlace {
        override val owner = "plain"
        val files = ConcurrentHashMap<Long, SystemFile>()
        private val next = AtomicLong(100)
        @Volatile var isSilent = false
        @Volatile var isStuck = false
        @Volatile var isFull = false
        /** False: the copy was at its last byte already. */
        @Volatile var asksWhileCopying = true
        var kept = 0
        /** Runs in the middle of a copy. */
        @Volatile var copying: () -> Unit = {}
        override fun keep(staged: File, name: String, type: String?, isWanted: () -> Boolean): SystemFile {
            copying()
            if (isFull) throw IOException("full")
            if (asksWhileCopying && !isWanted()) throw IOException("nobody wants it")
            val number = next.getAndIncrement()
            val taken = files.values.map { it.name }
            val free = generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name.substringBeforeLast('.')} ($it).${name.substringAfterLast('.')}" }.first { it !in taken }
            return SystemFile(number, owner, free, staged.length()).also { files[number] = it; kept++ }
        }
        /** Runs before each answer. */
        @Volatile var finding: () -> Unit = {}
        override fun find(numbers: Collection<Long>): Map<Long, SystemFile> = finding().let { if (isSilent) throw IOException("no answer") else files.filterKeys { it in numbers } }
        val typesAskedOn = ConcurrentHashMap.newKeySet<Thread>()
        override fun type(name: String) = "a ${name.substringAfterLast('.')}".also { typesAskedOn += Thread.currentThread() }
        override fun clearLeft() = Unit
        override fun delete(file: SystemFile) = !isSilent && (files[file.number] != file || !isStuck && files.remove(file.number) != null)
    }

    private val store = MemoryStore()
    private val place = MemoryPlace()
    private val open = mutableSetOf<TabID>()
    private val tab = UUID.randomUUID().also { open += it }
    private val said = mutableListOf<String>()
    /** Whether the list still had the file when its end was told. */
    private val listed = mutableListOf<Boolean>()
    private lateinit var all: Downloads
    private var working = 0

    /** Files that wait in the middle, by their address. */
    private val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val flaky = ConcurrentHashMap.newKeySet<String>()
    private val brought = CopyOnWriteArrayList<String>()

    /** What runs for the list. */
    private val jobs = SupervisorJob()

    /** The sessions that files hold, one for each. */
    private val sessions = CopyOnWriteArrayList<ClientGroup>()
    private val source = DownloadSource { wish ->
        sessions += wish.group
        object : DownloadSource.Bringing {
            override fun close() { sessions -= wish.group }
            override suspend fun bring(into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) = bring(wish, into, begun, moved)
        }
    }
    private val asksForServed = CountDownLatch(2)
    /** Said to both who ask at the same moment, the row and its end: else the row may have it in time by luck, and nobody sees whether the end asks. */
    private fun servedName(): String {
        asksForServed.countDown()
        val _ = asksForServed.await(5, TimeUnit.SECONDS)
        return "served.txt"
    }
    private suspend fun bring(wish: DownloadWish, into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) {
        if (wish.address.endsWith("/none")) throw IOException("no answer")
        begun(DownloadHead("text/plain", 5) { it ?: if (wish.address == SERVED) servedName() else wish.address.substringAfterLast('/') })
        into.writeText("no")
        moved(2)
        brought += wish.address
        if (wish.address.endsWith("/huge")) throw OutOfMemoryError("no room for it")
        gates[wish.address]?.await()
        if (flaky.remove(wish.address)) throw IOException("cut")
        into.writeText("notes")
        moved(5)
    }

    private fun run(body: suspend (Downloads) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + jobs)
        val events = object : DownloadEvents {
            override fun started(download: Download) { said += "started ${download.name}" }
            override fun ended(download: Download) {
                said += "${download.state} ${download.name}"
                listed += all.list.value.any { it.id == download.id }
            }
        }
        val work = object : UnseenWork {
            override fun begins(work: Any) { working++ }
            override fun ends(work: Any) { working-- }
        }
        try {
            withTimeout(10.seconds) { body(Downloads(scope, store, place, source, { staging }, work, events, { it in open }) { time }.also { all = it }) }
        } catch (_: TimeoutCancellationException) {
            fail("what the case waited for did not come")
        } finally { scope.cancel() }
    }

    private fun wish(address: String, linkName: Deferred<String?>? = null) = DownloadWish(address, ClientGroup.Profile("one"), WebSource(null, "agent") { _, _ -> null }, linkName = linkName)
    // The interval of a wait that the case's own time bounds.
    private suspend fun until(what: () -> Boolean) { while (!what()) delay(1) }
    /** All that was begun has ended, and whoever watches the list has heard of it. */
    private suspend fun untilAllIsDone() { until { jobs.children.none() }; yield() }
    /** No file but those that were brought is asked for. Nothing reports that, so this is a pause in which it would come. */
    private suspend fun noneFollows() = delay(50)
    private fun Downloads.start(address: String, isPrivate: Boolean = false, mayAsk: Boolean = true) = start(wish(address), tab, isPrivate, mayAsk)
    private suspend fun Downloads.ends(address: String, isPrivate: Boolean = false): Download {
        start(address, isPrivate)
        val id = list.value.last().id
        until { list.value.none { it.id == id && it.state == Download.State.Running } }
        return list.value.first { it.id == id }
    }
    private fun entry(number: Long?, name: String = "kept.txt", bytes: Long = 4) = DownloadEntry.of(UUID.randomUUID(), name, null, bytes, time, number, isPrivate = false, isHandedOff = false)!!.also { store.rows += it }
    private fun file(number: Long, name: String = "kept.txt", bytes: Long = 4, owner: String = "plain") = SystemFile(number, owner, name, bytes).also { place.files[number] = it }

    /** Its tab is closed while the page is being asked: the page says nothing then. */
    @Test fun aFileIsThereThoughItsPageSaysNoName() = run { downloads ->
        val name = CompletableDeferred<String?>()
        downloads.start(wish(NOTES, name), tab, isPrivate = false)
        assertEquals(1, working)
        assertEquals(listOf("started notes.txt"), said)
        open -= tab
        downloads.tabHasClosed(tab)
        until { brought.isNotEmpty() }
        // The server's word is on its way to the list since before that.
        yield()
        assertEquals(emptyList<Download>(), downloads.list.value)
        name.complete(null)
        until { store.rows.isNotEmpty() }
        assertEquals("notes.txt", downloads.list.value.single().name)
        assertEquals(listOf("notes.txt"), place.files.values.map { it.name })
        assertEquals(0, working)
    }

    /** It has its place in the line from the beginning, and in the list too. */
    @Test fun aFileWithoutItsNameKeepsItsPlace() = run { downloads ->
        val addresses = List(FixedChoices.downloadsAtOnce + 1) { "https://a.com/f$it.txt" }
        for (address in addresses) gates[address] = CompletableDeferred()
        addresses.dropLast(2).forEach { downloads.start(it) }
        val name = CompletableDeferred<String?>()
        downloads.start(wish(addresses[addresses.size - 2], name), tab, isPrivate = false)
        downloads.start(addresses.last())
        until { brought.size == FixedChoices.downloadsAtOnce }
        noneFollows()
        assertEquals(addresses.dropLast(1).toSet(), brought.toSet())
        assertEquals(listOf("f0.txt", "f1.txt", "f3.txt"), downloads.list.value.map { it.name })
        name.complete("mine.txt")
        until { downloads.list.value.size == addresses.size }
        assertEquals(listOf("f0.txt", "f1.txt", "mine.txt", "f3.txt"), downloads.list.value.map { it.name })
        gates.values.forEach { it.complete(Unit) }
        until { store.rows.size == addresses.size }
        assertEquals("mine.txt", place.files.values.single { it.name.startsWith("m") }.name)
    }

    @Test fun whatFailsBeforeItsNameIsToldWithIt() = run { downloads ->
        val name = CompletableDeferred<String?>()
        downloads.start(wish("https://a.com/none", name), tab, isPrivate = false)
        until { sessions.isEmpty() }
        assertEquals(listOf("started none"), said)
        name.complete("mine.txt")
        until { said.size == 2 }
        assertEquals("Failed mine.txt", said.last())
        assertEquals("mine.txt" to Download.State.Failed, downloads.list.value.single().run { this.name to state })
    }

    /** The page says no name, and the server had said one before it failed. */
    @Test fun whatFailsBeforeItsNameHasTheServers() = run { downloads ->
        val name = CompletableDeferred<String?>()
        flaky += SERVED
        downloads.start(wish(SERVED, name), tab, isPrivate = false)
        until { sessions.isEmpty() }
        name.complete(null)
        until { said.size == 2 }
        assertEquals("Failed served.txt", said.last())
        assertEquals("served.txt" to 5L, downloads.list.value.single().run { this.name to size })
    }

    @Test fun nobodySeesARowWhoseNameChanges() = run { downloads ->
        val seen = CopyOnWriteArrayList<Pair<String, Download.State>>()
        coroutineScope {
            val watch = launch(start = CoroutineStart.UNDISPATCHED) { downloads.list.collect { rows -> seen += rows.map { it.name to it.state } } }
            val (name, other, form) = List(3) { CompletableDeferred<String?>() }
            downloads.start(wish(NOTES, name), tab, isPrivate = false)
            flaky += "https://a.com/cut"
            downloads.start(wish("https://a.com/cut", other), tab, isPrivate = false)
            downloads.start(wish("https://a.com/form", form), tab, isPrivate = false, mayAsk = false)
            until { brought.size == 2 && sessions.size == 1 }
            yield()
            assertEquals(emptyList<Any>(), seen.toList())
            assertEquals(2, said.size)
            name.complete("mine.txt")
            other.complete("its.txt")
            form.complete("sent.txt")
            until { store.rows.isNotEmpty() && said.size == 5 }
            untilAllIsDone()
            watch.cancel()
        }
        assertEquals(setOf("mine.txt", "its.txt", "sent.txt"), seen.map { it.first }.toSet())
        assertEquals(listOf("mine.txt" to Download.State.Finished, "its.txt" to Download.State.Failed, "sent.txt" to Download.State.OnlyInPage), downloads.list.value.map { it.name to it.state })
        assertTrue("OnlyInPage sent.txt" in said && "Failed its.txt" in said, "$said")
    }

    @Test fun aFinishedFileIsInThePhonesFolderAndKept() = run { downloads ->
        gates[NOTES] = CompletableDeferred()
        downloads.start(NOTES)
        assertEquals(1, working)
        until { downloads.list.value.single().size == 5L }
        assertEquals(Download.State.Running, downloads.list.value.single().state)
        until { downloads.list.value.single().bytes == 2L }
        assertEquals(1, staging.list()!!.size)
        gates.getValue(NOTES).complete(Unit)
        until { store.rows.isNotEmpty() }
        val row = downloads.list.value.single()
        assertEquals(Download(row.id, "notes.txt", tab, false, Download.State.Finished, 5, 5, place.files.values.single(), canDeleteFile = true, type = "a txt"), row)
        assertFalse(Thread.currentThread() in place.typesAskedOn, "the list's own thread reads no disk")
        assertEquals(row.file!!.number, store.rows.single().fileNumber)
        assertEquals("notes.txt" to 5L, store.rows.single().run { fileName to bytes })
        assertEquals(NOTES, store.rows.single().sourceURL)
        assertEquals(0, staging.list()!!.size)
        assertEquals(listOf("started notes.txt", "Finished notes.txt"), said)
        assertEquals(0, working)
    }

    @Test fun theKeptListComesBackWhileItsFilesAreThere() = run { downloads ->
        val kept = entry(file(1).number)
        val _ = entry(2)
        // The system gave the number to another file, or the file has changed.
        file(3, name = "other.txt")
        val _ = entry(3)
        file(4, owner = "another")
        val _ = entry(4)
        val old = entry(null, "old.pdf")
        staging.resolve("left").writeText("part")
        staging.resolve("left").setLastModified(1000)
        downloads.load()
        assertEquals(listOf(kept.id, old.id), downloads.list.value.map { it.id })
        assertEquals(listOf(true, false), downloads.list.value.map { it.canDeleteFile })
        assertEquals(listOf("a txt", "a pdf"), downloads.list.value.map { it.type })
        assertFalse(Thread.currentThread() in place.typesAskedOn, "the list's own thread reads no disk")
        until { store.rows.size == 2 }
        assertEquals(0, staging.list()!!.size)
        // Deleted outside of Plain.
        place.files.remove(1)
        downloads.look()
        assertEquals(listOf(old.id), downloads.list.value.map { it.id })
        until { store.rows.size == 1 }
        assertEquals(setOf(3L, 4L), place.files.keys.toSet(), "nobody else's file goes")
    }

    @Test fun aPhoneThatDoesNotSayTakesNoRow() = run { downloads ->
        val _ = entry(1)
        place.isSilent = true
        downloads.load()
        assertEquals(1, downloads.list.value.size)
        downloads.look()
        downloads.deleteFile(downloads.list.value.single().id)
        untilAllIsDone()
        assertEquals(1, downloads.list.value.size)
        assertEquals(1, store.rows.size)
    }

    @Test fun nobodyReadsTheRowsBeforeAnOwedClearHasTakenThem() = run { downloads ->
        val _ = entry(file(1).number)
        var later: UUID? = null
        downloads.untilItMayRead = {
            store.rows.clear()
            later = entry(file(2).number).id
        }
        downloads.load()
        assertEquals(listOf(later), downloads.list.value.map { it.id })
    }

    @Test fun aReadThatFailedGoesAgain() = run { downloads ->
        val kept = entry(file(1).number)
        store.failingReads = 1
        downloads.load()
        assertEquals(emptyList<Download>(), downloads.list.value)
        assertEquals(false, downloads.isRead.value, "nobody knows that it is empty")
        until { downloads.list.value.map { it.id } == listOf(kept.id) }
        assertEquals(true, downloads.isRead.value)
        assertEquals(1, store.rows.size)
    }

    /** What is kept is of before the clear, and a clear that could not be written is one. */
    @Test fun aClearBeforeTheFirstReadCounts() = run { downloads ->
        val _ = entry(file(1).number)
        store.failsClear = true
        downloads.clear()
        untilAllIsDone()
        downloads.load()
        assertEquals(emptyList<Download>() to true, downloads.list.value to downloads.isRead.value)
        assertEquals(1, store.rows.size, "the clear could not write")
    }

    /** The screen is opened once more: that does not wait for the next try. */
    @Test fun whoAsksAfterAFailedReadReadsAtOnce() = run { downloads ->
        val kept = entry(file(1).number)
        store.failingReads = 2
        downloads.load()
        downloads.load()
        assertEquals(false, downloads.isRead.value)
        downloads.load()
        assertEquals(listOf(kept.id), downloads.list.value.map { it.id })
        assertEquals(true, downloads.isRead.value)
        val reads = store.reads
        downloads.load()
        assertEquals(reads, store.reads, "once it has worked")
    }

    /** Plain may be left before the page has said the name, and Android begins no job after that. */
    @Test fun oneWithoutANameRunsAlready() = run { downloads ->
        val name = CompletableDeferred<String?>()
        downloads.start(wish("https://a.example/a", name), null, isPrivate = false)
        assertEquals(emptyList<Download>(), downloads.list.value)
        assertEquals(RunningDownloads(null, emptySet(), null, null), downloads.runs.value)
        name.complete("a.txt")
        until { downloads.list.value.isNotEmpty() }
    }

    @Test fun aClearWhileTheReadWaitsLeavesTheListEmpty() = run { downloads ->
        val _ = entry(file(1).number)
        store.failingReads = 1
        store.failsClear = true
        downloads.load()
        downloads.clear()
        assertEquals(1, jobs.children.count(), "the read that goes again")
        untilAllIsDone()
        assertEquals(emptyList<Download>(), downloads.list.value)
        assertEquals(1, store.reads)
        assertEquals(1, store.rows.size, "the clear could not write")
    }

    /** The screen comes while the read after the start is on its way: it must not take the list for empty. */
    @Test fun whoAsksAgainWaitsForTheFirstRead() = run { downloads ->
        val kept = entry(file(1).number)
        val asked = CompletableDeferred<Unit>()
        val goOn = java.util.concurrent.CountDownLatch(1)
        place.finding = { asked.complete(Unit); goOn.await() }
        coroutineScope {
            launch { downloads.load() }
            asked.await()
            val second = async { downloads.load(); downloads.list.value.map { it.id } }
            yield()
            assertEquals(false, second.isCompleted)
            goOn.countDown()
            assertEquals(listOf(kept.id), second.await())
        }
        downloads.load()
        assertEquals(1, store.reads)
    }

    /** The rows are read, and the phone is being asked for their files. */
    @Test fun aClearWhileThePhoneIsAskedLeavesTheListEmpty() = run { downloads ->
        val _ = entry(file(1).number)
        val asked = CompletableDeferred<Unit>()
        val goOn = CountDownLatch(1)
        place.finding = { asked.complete(Unit); goOn.await() }
        coroutineScope {
            launch { downloads.load() }
            asked.await()
            downloads.clear()
            goOn.countDown()
        }
        assertEquals(emptyList<Download>(), downloads.list.value)
    }

    /** The whole file stands in such an address. */
    @Test fun anAddressThatIsTheFileIsNotKept() = run { downloads ->
        val _ = downloads.ends("data:text/plain,hello")
        until { store.rows.isNotEmpty() }
        assertEquals(null, store.rows.single().sourceURL)
    }

    @Test fun whatIsOfThisLaunchStandsBehindTheKept() = run { downloads ->
        val kept = entry(file(1).number)
        val new = downloads.ends(NOTES)
        until { store.rows.size == 2 }
        downloads.load()
        assertEquals(listOf(kept.id, new.id), downloads.list.value.map { it.id }, "each once")
    }

    /** Whatever the phone's clock says of either. */
    @Test fun aFileThatBeganBeforeTheLoadStays() = run { downloads ->
        gates[NOTES] = CompletableDeferred()
        downloads.start(NOTES)
        until { staging.list()!!.isNotEmpty() }
        val ours = staging.listFiles()!!.single().apply { setLastModified(1000) }
        staging.resolve("left").writeText("")
        staging.resolve("left").setLastModified(System.currentTimeMillis() + 60_000)
        downloads.load()
        assertEquals(listOf(ours.name), staging.list()!!.toList())
    }

    @Test fun someComeAtATimeAndTheRestInItsOrder() = run { downloads ->
        val all = List(FixedChoices.downloadsAtOnce + 2) { "https://a/$it" }
        for (address in all) gates[address] = CompletableDeferred()
        all.forEach { downloads.start(it) }
        until { brought.size == FixedChoices.downloadsAtOnce }
        noneFollows()
        assertEquals(all.take(FixedChoices.downloadsAtOnce).toSet(), brought.toSet())
        assertEquals(all.size, downloads.list.value.count { it.state == Download.State.Running })
        // One that waits needs no turn to be cancelled, and leaves its place to the next.
        downloads.cancel(downloads.list.value[FixedChoices.downloadsAtOnce].id)
        until { downloads.list.value[FixedChoices.downloadsAtOnce].state == Download.State.Cancelled }
        gates.getValue(all.first()).complete(Unit)
        until { brought.size == FixedChoices.downloadsAtOnce + 1 }
        assertEquals(all.last(), brought.last())
        all.drop(1).forEach { gates.getValue(it).complete(Unit) }
        until { working == 0 }
        assertEquals(all.size - 1, place.files.size)
    }

    /** As the phone asks for it by its own button: those that wait go too, and what has ended stays as it ended. */
    @Test fun allAreCancelledAtOnce() = run { downloads ->
        assertEquals(Download.State.Finished, downloads.ends(NOTES).state)
        val all = List(FixedChoices.downloadsAtOnce + 1) { "https://a/$it" }
        for (address in all + "https://a/secret") gates[address] = CompletableDeferred()
        all.forEach { downloads.start(it) }
        downloads.start("https://a/secret", isPrivate = true)
        downloads.privateTabsAreLocked = true
        downloads.cancelAll()
        until { working == 0 }
        assertEquals(null, downloads.runs.value, "also what the list hides")
        assertEquals(listOf(Download.State.Finished) + all.map { Download.State.Cancelled }, downloads.list.value.map { it.state })
    }

    @Test fun aFileThatDoesNotFitEndsItselfAlone() = run { downloads ->
        assertEquals(Download.State.Failed, downloads.ends("https://a/huge").state)
        assertEquals(Download.State.Finished, downloads.ends(NOTES).state)
    }

    /** The page may let go of its file as soon as the click is over, and holds it no longer than it has to. */
    @Test fun aPagesOwnFileIsHeldWhileItWaitsForItsTurn() = run { downloads ->
        val said = CopyOnWriteArrayList<String>()
        fun pieces(name: String) = object : PagePieces {
            override suspend fun open() = PagePieces.Made(1, null).also { if ("open $name" !in said) said += "open $name" }
            override suspend fun read(from: Long): ByteArray? = null
            override fun close() { said += "close $name" }
        }
        val busy = List(FixedChoices.downloadsAtOnce) { "https://a/$it" }
        for (address in busy) { gates[address] = CompletableDeferred(); downloads.start(address) }
        until { brought.size == busy.size }
        val address = "blob:https://a/1"
        downloads.start(DownloadWish(address, ClientGroup.Profile("one"), wish(NOTES).source, inPage = pieces("one")), tab, isPrivate = false)
        until { said.toList() == listOf("open one") }
        assertFalse(address in brought)
        flaky += address
        busy.forEach { gates.getValue(it).complete(Unit) }
        until { downloads.list.value.last().state == Download.State.Failed }
        assertEquals(listOf("open one", "close one"), said.toList())
        assertFalse(downloads.canRetry(downloads.list.value.last()), "its page has let go of it")
    }

    /** A page that is slow to hold on to its file, and one that has let go of it. */
    @Test fun aPagesOwnFileHasTheTurnOfItsClick() = run { downloads ->
        fun pieces(made: suspend () -> PagePieces.Made?) = object : PagePieces {
            override suspend fun open() = made()
            override suspend fun read(from: Long): ByteArray? = null
            override fun close() = Unit
        }
        fun start(address: String, made: suspend () -> PagePieces.Made?) = downloads.start(DownloadWish(address, ClientGroup.Profile("one"), wish(NOTES).source, inPage = pieces(made)), tab, isPrivate = false)
        val busy = List(FixedChoices.downloadsAtOnce) { "https://a/$it" }
        for (address in busy) { gates[address] = CompletableDeferred(); downloads.start(address) }
        until { brought.size == busy.size }
        val opens = CompletableDeferred<Unit>()
        start("blob:https://a/slow") { opens.await(); PagePieces.Made(1, null) }
        downloads.start("https://a/after")
        start("blob:https://a/gone") { null }
        until { downloads.list.value.last().state == Download.State.Failed }
        assertEquals(busy.size, brought.size, "it waited for no turn")
        assertTrue(downloads.isReadFrom(tab))
        gates["blob:https://a/slow"] = CompletableDeferred()
        gates.getValue(busy[0]).complete(Unit)
        until { brought.size > busy.size }
        opens.complete(Unit)
        assertEquals("blob:https://a/slow", brought.last())
        gates.getValue("blob:https://a/slow").complete(Unit)
        until { brought.last() == "https://a/after" }
        until { !downloads.isReadFrom(tab) }
        assertTrue(downloads.isRunning(tab))
        busy.drop(1).forEach { gates.getValue(it).complete(Unit) }
        until { working == 0 }
    }

    /** The last private tab may close while it waits. */
    @Test fun aFileHoldsItsSessionFromItsClickToItsEnd() = run { downloads ->
        val all = List(FixedChoices.downloadsAtOnce + 2) { "https://a/$it" }
        for (address in all) { gates[address] = CompletableDeferred(); downloads.start(address, isPrivate = true) }
        assertEquals(all.size, sessions.size)
        downloads.cancel(downloads.list.value.last().id)
        until { sessions.size == all.size - 1 }
        flaky += all.first()
        all.forEach { gates.getValue(it).complete(Unit) }
        until { working == 0 }
        assertEquals(0, sessions.size)
    }

    /** It may be a whole file, written into its address. */
    @Test fun whatCanBeTriedAgainGoesWithItsTab() = run { downloads ->
        fun hasWish(id: UUID): Boolean = open.add(tab).let { downloads.canRetry(downloads.list.value.first { it.id == id }) }
        flaky += NOTES
        val failed = downloads.ends(NOTES)
        downloads.tabHasClosed(UUID.randomUUID())
        assertTrue(hasWish(failed.id))
        downloads.tabHasClosed(tab)
        assertFalse(hasWish(failed.id))
        // One that runs then has none to leave behind.
        gates["https://a/slow"] = CompletableDeferred()
        flaky += "https://a/slow"
        downloads.start("https://a/slow")
        downloads.tabHasClosed(tab)
        gates.getValue("https://a/slow").complete(Unit)
        until { downloads.list.value.last().state == Download.State.Failed }
        assertFalse(hasWish(downloads.list.value.last().id))
    }

    @Test fun aTabWithAFileOnItsWayIsKnown() = run { downloads ->
        gates[NOTES] = CompletableDeferred()
        assertFalse(downloads.isRunning(tab))
        downloads.start(NOTES)
        assertTrue(downloads.isRunning(tab))
        assertFalse(downloads.isRunning(UUID.randomUUID()))
        gates.getValue(NOTES).complete(Unit)
        until { downloads.list.value.single().state == Download.State.Finished }
        assertFalse(downloads.isRunning(tab))
    }

    /** It ends after the list was cleared, while the clear still waits for the disk: it is new, and stays. */
    @Test fun oneThatEndsBesideAClearIsKept() = run { downloads ->
        gates[NOTES] = CompletableDeferred()
        store.saving = CompletableDeferred()
        val _ = downloads.ends("https://a/first.txt")
        downloads.start(NOTES)
        downloads.clear()
        gates.getValue(NOTES).complete(Unit)
        until { downloads.list.value.single().state == Download.State.Finished }
        store.saving!!.complete(Unit)
        until { store.hasCleared && store.rows.isNotEmpty() }
        assertEquals(listOf("notes.txt"), store.rows.map { it.fileName })
    }

    @Test fun clearKeepsTheFilesAndDeleteTakesOne() = run { downloads ->
        val first = downloads.ends(NOTES)
        val second = downloads.ends("https://a/archive.zip")
        gates["https://a/slow"] = CompletableDeferred()
        downloads.start("https://a/slow")
        downloads.deleteFile(second.id)
        until { downloads.list.value.size == 2 }
        assertEquals(setOf(first.file!!.number), place.files.keys.toSet())
        downloads.clear()
        assertEquals(listOf(Download.State.Running), downloads.list.value.map { it.state })
        until { store.rows.isEmpty() }
        assertEquals(1, place.files.size)
    }

    @Test fun aFileThatCannotBeDeletedKeepsItsRow() = run { downloads ->
        val row = downloads.ends(NOTES)
        place.isStuck = true
        downloads.deleteFile(row.id)
        untilAllIsDone()
        assertEquals(1, downloads.list.value.size)
        place.isStuck = false
        // Another file is under its number by now.
        place.files[row.file!!.number] = row.file!!.copy(bytes = 6)
        downloads.deleteFile(row.id)
        until { downloads.list.value.isEmpty() }
        assertEquals(1, place.files.size)
        until { store.rows.isEmpty() }
    }

    @Test fun aRowWithoutANumberNeverDeletesAFile() = run { downloads ->
        file(1, "old.pdf")
        val _ = entry(null, "old.pdf")
        downloads.load()
        downloads.deleteFile(downloads.list.value.single().id)
        until { downloads.list.value.isEmpty() && store.rows.isEmpty() }
        assertEquals(1, place.files.size)
    }

    @Test fun aClearIsNotUndoneByASaveOnItsWay() = run { downloads ->
        store.saving = CompletableDeferred()
        val _ = downloads.ends(NOTES)
        downloads.clear()
        store.saving!!.complete(Unit)
        until { store.hasCleared }
        assertEquals(0, store.rows.size)
    }

    /** Clear History and Data takes the rows itself, and then says so here. What ended between the two goes, and what ends after them is kept: the list and the disk say the same. */
    @Test fun whatEndsBesideAClearOfAllHasOneOrder() = run { downloads ->
        gates["https://a/running"] = CompletableDeferred()
        downloads.start("https://a/running")
        store.rows.clear()
        val _ = downloads.ends(NOTES)
        until { store.rows.size == 1 }
        // One more that is on its way to the disk.
        store.saving = CompletableDeferred()
        val _ = downloads.ends("https://a/late.txt")
        coroutineScope {
            val clear = launch(start = CoroutineStart.UNDISPATCHED) { downloads.forget() }
            assertEquals(listOf(Download.State.Running), downloads.list.value.map { it.state })
            gates.getValue("https://a/running").complete(Unit)
            until { downloads.list.value.single().state == Download.State.Finished }
            assertFalse(clear.isCompleted, "it is done when the rows are gone")
            store.saving!!.complete(Unit)
        }
        until { store.rows.isNotEmpty() }
        untilAllIsDone()
        assertEquals(listOf("running"), store.rows.map { it.fileName })
        store.failsClear = true
        assertTrue(runCatching { downloads.forget() }.exceptionOrNull() is IOException, "the clear has to come again")
    }

    @Test fun aFailureLeavesNoFileAndRetryAsksAgain() = run { downloads ->
        flaky += NOTES
        val failed = downloads.ends(NOTES)
        assertEquals(Download.State.Failed, failed.state)
        assertEquals(0, staging.list()!!.size + place.files.size + store.rows.size)
        assertEquals(0, working)
        assertTrue(downloads.canRetry(failed))
        open -= tab
        assertFalse(downloads.canRetry(failed))
        downloads.retry(failed.id)
        assertEquals(listOf(failed), downloads.list.value, "its tab is closed")
        open += tab
        downloads.retry(failed.id)
        assertTrue(downloads.list.value.single().id != failed.id)
        until { downloads.list.value.single().state == Download.State.Finished }
        assertFalse(downloads.canRetry(downloads.list.value.single()))
    }

    @Test fun aFullPhoneIsAFailure() = run { downloads ->
        place.isFull = true
        assertEquals(Download.State.Failed, downloads.ends(NOTES).state)
        assertEquals(0, staging.list()!!.size)
    }

    @Test fun oneThatIsCancelledLeavesNothing() = run { downloads ->
        gates[NOTES] = CompletableDeferred()
        downloads.start(NOTES)
        val id = downloads.list.value.single().id
        downloads.cancel(id)
        until { downloads.list.value.single().state == Download.State.Cancelled }
        assertEquals(0, staging.list()!!.size + place.files.size + store.rows.size)
        assertTrue(downloads.canRetry(downloads.list.value.single()))
        assertEquals(0, working)
        downloads.cancel(id)
        assertEquals(listOf("started notes.txt", "Cancelled notes.txt"), said)
    }

    @Test fun aCancelInTheMiddleOfTheCopyTakesTheFileBack() = run { downloads ->
        val copying = CompletableDeferred<Unit>()
        val goOn = CountDownLatch(1)
        place.copying = { copying.complete(Unit); goOn.await() }
        downloads.start(NOTES)
        copying.await()
        downloads.cancel(downloads.list.value.single().id)
        goOn.countDown()
        until { downloads.list.value.single().state != Download.State.Running }
        assertEquals(Download.State.Cancelled, downloads.list.value.single().state)
        assertEquals(0, place.files.size + store.rows.size)
        assertEquals(0, place.kept, "the copy asks")
        downloads.clear()
        // Too late for that.
        place.asksWhileCopying = false
        val main = currentCoroutineContext()[ContinuationInterceptor]!!
        place.copying = { runBlocking(main) { downloads.cancel(downloads.list.value.last().id) } }
        assertEquals(Download.State.Cancelled, downloads.ends(NOTES).state)
        assertEquals(1 to 0, place.kept to place.files.size + store.rows.size)
        // And one that the phone does not give back has its row, else nobody could delete it.
        place.isStuck = true
        val row = downloads.ends("https://a/kept.txt")
        assertEquals(Download.State.Finished to true, row.state to row.canDeleteFile)
        until { store.rows.size == 1 }
    }

    @Test fun privateOnesAreNeverKeptAndLeaveWithTheSession() = run { downloads ->
        gates["https://a/slow"] = CompletableDeferred()
        val row = downloads.ends(NOTES, isPrivate = true)
        downloads.start("https://a/slow", isPrivate = true)
        assertTrue(row.isPrivate)
        downloads.endPrivateSession()
        assertEquals(listOf(Download.State.Running), downloads.list.value.map { it.state })
        assertEquals(1, place.files.size, "the person asked for the file")
        gates.getValue("https://a/slow").complete(Unit)
        until { downloads.list.value.isEmpty() }
        assertEquals("Finished slow", said.last())
        assertEquals(listOf(true, false), listed, "nobody names it after its session")
        assertEquals(2, place.files.size)
        assertEquals(0, store.rows.size)
        assertEquals(1, downloads.ends(NOTES, isPrivate = true).let { downloads.list.value.size }, "the next session has its own")
    }

    /** What the lock hides is hidden in the list, in what is said of it and from Clear List. Nothing stops, and nothing is forgotten. */
    @Test fun whileThePrivateTabsAreLockedTheirFilesAreNotThere() = run { downloads ->
        gates["https://a/slow"] = CompletableDeferred()
        val seen = downloads.ends("https://a/seen.txt")
        val secret = downloads.ends(NOTES, isPrivate = true)
        downloads.start("https://a/slow", isPrivate = true)
        val slow = downloads.list.value.last().id
        assertEquals(setOf(slow), downloads.runs.value?.files)
        downloads.privateTabsAreLocked = true
        assertEquals(listOf(seen.id), downloads.list.value.map { it.id })
        assertEquals(RunningDownloads(null, emptySet(), null, null), downloads.runs.value, "it still runs")
        assertEquals(null, downloads.withFile(secret.id), "a way that was begun before leads nowhere")
        downloads.deleteFile(secret.id)
        downloads.clear()
        assertEquals(emptyList<Download>(), downloads.list.value)
        gates.getValue("https://a/slow").complete(Unit)
        until { downloads.runs.value == null }
        assertEquals("Finished slow" to false, said.last() to listed.last())
        downloads.privateTabsAreLocked = false
        assertEquals(listOf(secret.id, slow), downloads.list.value.map { it.id })
        assertEquals(3, place.files.size)
        downloads.privateTabsAreLocked = true
        downloads.endPrivateSession()
        downloads.privateTabsAreLocked = false
        assertEquals(emptyList<Download>(), downloads.list.value)
    }

    @Test fun onlyTheFileOfTheRowIsHandedOn() = run { downloads ->
        val row = downloads.ends(NOTES)
        assertEquals(row, downloads.withFile(row.id))
        place.isSilent = true
        assertThrows(IOException::class.java) { runBlocking { downloads.withFile(row.id) } }
        assertEquals(listOf(row), downloads.list.value, "nobody knows that it is gone")
        place.isSilent = false
        place.files[row.file!!.number] = row.file!!.copy(bytes = 6)
        assertEquals(null, downloads.withFile(row.id))
        assertEquals(emptyList<Download>(), downloads.list.value)
        until { store.rows.isEmpty() }
        assertEquals(1, place.files.size, "the other one is somebody's")
        entry(null)
        downloads.load()
        assertEquals(null, downloads.withFile(downloads.list.value.single().id), "one without a number")
        assertEquals(1, downloads.list.value.size)
    }

    @Test fun retryGoesWithItsTab() = run { downloads ->
        flaky += "https://a/cut"
        assertTrue(downloads.ends("https://a/cut").canRetry)
        val other = UUID.randomUUID().also { open += it }
        flaky += "https://a/cut"
        downloads.start(wish("https://a/cut"), other, isPrivate = false)
        until { downloads.list.value.last().state == Download.State.Failed }
        downloads.tabHasClosed(UUID.randomUUID())
        assertEquals(listOf(true, true), downloads.list.value.map { it.canRetry })
        downloads.tabHasClosed(tab)
        assertEquals(listOf(false, true), downloads.list.value.map { it.canRetry })
        assertFalse(downloads.ends(NOTES).canRetry)
    }

    /** The screen draws a row anew when it is another one. */
    @Test fun aRowIsTheSameUntilItsOwnFileMoves() = run { downloads ->
        gates["https://a/slow"] = CompletableDeferred()
        val still = downloads.ends(NOTES)
        downloads.start("https://a/slow")
        until { downloads.list.value.last().bytes == 2L }
        assertSame(still, downloads.list.value.first())
        gates.getValue("https://a/slow").complete(Unit)
        until { downloads.list.value.last().state == Download.State.Finished }
        assertSame(still, downloads.list.value.first())
    }

    @Test fun aFileOfAFormIsAskedOfNobody() = run { downloads ->
        downloads.start(NOTES, mayAsk = false)
        val row = downloads.list.value.single()
        assertEquals(Download.State.OnlyInPage, row.state)
        assertEquals("notes.txt", row.name)
        assertFalse(downloads.canRetry(row))
        downloads.retry(row.id)
        assertEquals(listOf("OnlyInPage notes.txt"), said)
        assertEquals(0, working + place.files.size + store.rows.size)
    }

    @Test fun nothingOfAFileIsReadableInALog() = run { downloads ->
        assertEquals("Download(Finished)", downloads.ends(NOTES).toString())
        assertEquals("DownloadWish", wish(NOTES).toString())
    }

    private companion object {
        const val NOTES = "https://a/notes.txt"

        /** Its server says another name than its address. */
        const val SERVED = "https://a.com/served"
    }
}

package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.EngineState
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.ScrollPlace
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.tabStateFileLimit
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.TabStateFiles.Read
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a regular tab comes back with (docs/plan/04, D8). */
class TabStateFilesTests {
    private val tab: TabID = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val other: TabID = UUID.fromString("00000000-0000-4000-8000-0000000000bb")

    private fun state(name: String, siteData: Boolean = true) = TabRestorationState(
        page(name), name, ScrollPlace(0.0, 120.5, 4000.0),
        listOf(PageEntry(page("first"), null), PageEntry(page(name), name, PageEntry.Kind.Form), PageEntry("blob:x", "x", PageEntry.Kind.Local)), 1,
        PageStorage(page(name), "stored words").takeIf { siteData }, EngineState("1", byteArrayOf(1, 2, 3)).takeIf { siteData },
    )

    private class Process(phone: Phone, largest: Long = LARGEST) {
        private val start = phone.Start(largest)
        val generation = start.generation
        val files = TabStateFiles(start.sealed, generation)
        suspend fun save(tab: TabID, state: TabRestorationState) {
            files.save(tab, isPrivate = false, state, generation.current)
            files.flush()
        }
    }

    private fun withPhone(body: suspend (Phone) -> Unit) = withFolder { body(Phone(it)) }
    private suspend fun Phone.process() = Process(this).also { it.generation.load() }
    private fun Phone.file(tab: TabID) = folder.resolve("TabState/${tab.iosText}")

    @Test fun aStateComesBackWhole() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        val next = phone.process()
        assertEquals(Read.Found(state("one")), next.files.read(tab))
        assertEquals(Read.None, next.files.read(other))
        assertEquals(TabRestorationState(null, null), TabRestorationState(null, null).also { next.save(other, it) }.let { (next.files.read(other) as Read.Found).state })
    }

    /** Why a file does not open, and whether the next start gives it up. Only what is wrong in the file itself can be a loss: the rest may be over at any time. */
    private enum class Cause(val isLoss: Boolean) {
        Content(true), KeyInTheFile(true), Empty(true), TooLarge(true), LaterPlain(false), Disk(false), Folder(false), PhoneIsLocked(false), KeystoreIsDown(false),
        KeySaysNotNow(false), KeyIsGone(false), KeyIsBroken(false),
    }

    private fun Phone.fails(cause: Cause) {
        val (file, key) = file(tab) to "plain.tab-state.1"
        val bytes = file.readBytes()
        when (cause) {
            Cause.Content -> file.writeBytes(bytes.also { it[it.size - 20]++ })
            Cause.KeyInTheFile -> file.writeBytes(bytes.also { it[40]++ })
            Cause.Empty -> file.writeBytes(ByteArray(0))
            Cause.TooLarge -> RandomAccessFile(file, "rw").use { it.setLength(LARGEST + 1) }
            Cause.LaterPlain -> file.writeBytes(bytes.also { it[4] = 2 })
            Cause.Disk -> assertTrue(file.delete() && file.mkdir())
            Cause.Folder -> isFolderGone = true
            Cause.PhoneIsLocked -> keys.isPhoneUnlocked = false
            Cause.KeystoreIsDown -> keys.isDown = true
            Cause.KeySaysNotNow -> keys.refusals[key] = Reason.NotNow
            Cause.KeyIsGone -> keys.there -= key
            Cause.KeyIsBroken -> keys.refusals[key] = Reason.Broken
        }
    }

    @Test fun onlyADamagedFileIsEverGivenUp() {
        for (cause in Cause.entries) withPhone { phone ->
            phone.process().save(tab, state("one"))
            phone.fails(cause)
            val starts = List(4) { Process(phone).files.read(tab) }
            assertEquals(if (cause.isLoss) listOf(Read.Unreadable, Read.None, Read.None, Read.None) else List(4) { Read.Unreadable }, starts, "$cause")
            phone.isFolderGone = false
            assertEquals(!cause.isLoss, phone.file(tab).exists(), "$cause")
        }
    }

    /** What stood in its way is over, also in the same process. */
    @Test fun whatOpensAgainIsReadWhole() {
        for (cause in listOf(Cause.Folder, Cause.PhoneIsLocked, Cause.KeystoreIsDown, Cause.KeySaysNotNow)) withPhone { phone ->
            phone.process().save(tab, state("one"))
            phone.fails(cause)
            val process = Process(phone)
            assertEquals(Read.Unreadable, process.files.read(tab), "$cause")
            phone.isFolderGone = false
            phone.keys.isPhoneUnlocked = true
            phone.keys.isDown = false
            phone.keys.refusals.clear()
            assertEquals(Read.Found(state("one")), process.files.read(tab), "$cause")
        }
    }

    /** The tab asks at each of its saves. A file that stays shut costs nothing by that, and goes with its tab. */
    @Test fun aFileThatStaysShutIsAskedOnceAndGoesWithItsTab() {
        for (cause in listOf(Cause.KeyIsGone, Cause.KeyIsBroken, Cause.LaterPlain, Cause.Content)) withPhone { phone ->
            phone.process().run { save(tab, state("one")); save(other, state("two")) }
            phone.fails(cause)
            val process = phone.process()
            assertEquals(Read.Unreadable, process.files.read(tab), "$cause")
            var looks = 0
            phone.beforeDisk = { looks++ }
            phone.keys.before = { looks++ }
            repeat(3) { assertEquals(Read.Unreadable, process.files.read(tab), "$cause") }
            process.files.prepare()
            looks = 0
            assertEquals(Read.Unreadable, process.files.read(tab), "$cause")
            assertEquals(0, looks, "$cause")
            assertTrue(phone.file(tab).exists(), "$cause")
            // The tab was closed, and is not among those that can be opened again.
            phone.process().files.removeOrphans(setOf(other))
            assertFalse(phone.file(tab).exists(), "$cause")
        }
    }

    /** Whether it may is the tab's to say, and it has. */
    @Test fun aSaveReplacesAFileThatDoesNotOpen() {
        for (cause in listOf(Cause.Content, Cause.TooLarge, Cause.LaterPlain, Cause.KeySaysNotNow, Cause.KeyIsGone, Cause.KeyIsBroken)) withPhone { phone ->
            phone.process().save(tab, state("one"))
            phone.fails(cause)
            val process = phone.process()
            assertEquals(Read.Unreadable, process.files.read(tab), "$cause")
            process.save(tab, state("on"))
            assertEquals(Read.Found(state("on")), process.files.read(tab), "$cause")
            assertEquals(Read.Found(state("on")), phone.process().files.read(tab), "$cause")
        }
    }

    /** Whoever waited for the key is gone, and what he does next does not happen. */
    @Test fun aCancelledWaitForTheKeyEndsThere() = withPhone { phone ->
        val files = phone.process().files
        val (asked, answer) = List(2) { CountDownLatch(1) }
        phone.keys.before = { asked.countDown(); answer.await() }
        var wentOn = false
        coroutineScope {
            val job = launch(Dispatchers.IO) {
                files.prepare()
                wentOn = true
            }
            withContext(Dispatchers.IO) { asked.await() }
            job.cancel()
            answer.countDown()
            job.join()
        }
        assertFalse(wentOn)
    }

    @Test fun aPrivateTabHasNoFile() = withPhone { phone ->
        val process = phone.process()
        process.files.save(tab, isPrivate = true, state("one"), process.generation.current)
        process.files.flush()
        assertEquals(Read.None, process.files.read(tab))
        assertFalse(phone.folder.resolve("TabState").exists())
    }

    /** Whoever reads sees what was saved, written or not, and the newest is what stays. */
    @Test fun theNewestSaveWins() = withPhone { phone ->
        val process = phone.process()
        for (n in 1..20) process.files.save(tab, false, state("page$n"), process.generation.current)
        assertEquals(Read.Found(state("page20")), process.files.read(tab))
        process.files.flush()
        assertEquals(Read.Found(state("page20")), phone.process().files.read(tab))
    }

    /** Saved before the clear and written after it, or written before and read after: what the website kept is over, the list is not. */
    @Test fun whatWasCapturedBeforeAClearBringsNoSiteData() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        val captured = process.generation.current
        process.generation.raise()
        assertEquals(Read.Found(state("one", siteData = false)), process.files.read(tab))
        process.files.save(other, false, state("two"), captured)
        process.files.flush()
        assertEquals(Read.Found(state("two", siteData = false)), phone.process().files.read(other))
        process.save(other, state("three"))
        assertEquals(Read.Found(state("three")), phone.process().files.read(other))
    }

    /** With a number that nobody can read nothing captured counts on the disk. */
    @Test fun withoutTheGenerationNoSiteDataCounts() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.folder.resolve(ClearGeneration.FILE).writeText("damaged")
        val process = Process(phone)
        assertEquals(Read.Found(state("one", siteData = false)), process.files.read(tab))
        process.save(other, state("two"))
        assertEquals(Read.Found(state("two", siteData = false)), phone.process().files.read(other))
    }

    /** Saved before anybody had asked for the number, which the first one who comes reads. */
    @Test fun whatWasCapturedWithoutANumberIsOfTheFirst() = withPhone { phone ->
        val process = Process(phone)
        process.save(tab, state("one"))
        assertEquals(Read.Found(state("one")), phone.process().files.read(tab))
        process.generation.raise()
        process.files.save(other, false, state("two"), capturedAt = null)
        process.files.flush()
        assertEquals(Read.Found(state("two", siteData = false)), phone.process().files.read(other))
    }

    /** The part of the clear: no file holds site data any more, also those that nobody opens. */
    @Test fun aClearRewritesEveryFile() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        process.save(other, state("two", siteData = false))
        val left = phone.file(tab).copyTo(phone.folder.resolve("TabState/${UUID.randomUUID().iosText}.new"))
        val untouched = phone.file(other).readBytes()
        process.generation.raise()
        process.files.clearSiteData()
        assertFalse(left.exists())
        assertArrayEquals(untouched, phone.file(other).readBytes())
        // Even if the number were lost, nothing would come back.
        assertTrue(phone.folder.resolve(ClearGeneration.FILE).delete())
        assertEquals(Read.Found(state("one", siteData = false)), phone.process().files.read(tab))
    }

    /** The file of a tab that was closed since says nothing else, and nobody would write it again. */
    @Test fun whatCameAfterTheClearStaysInItsFile() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        process.generation.raise()
        process.save(other, state("two"))
        process.files.clearSiteData()
        assertEquals(listOf(Read.Found(state("one", false)), Read.Found(state("two"))), listOf(process.files.read(tab), process.files.read(other)))
    }

    /** One file cannot be read now: the others are done, and the part is still owed. */
    @Test fun aClearThatCannotReadAFileSaysSo() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        val process = phone.process()
        process.save(other, state("two"))
        process.generation.raise()
        val bytes = phone.file(tab).readBytes()
        assertTrue(runCatching { process.files.clearSiteData() }.isFailure)
        assertArrayEquals(bytes, phone.file(tab).readBytes())
        assertEquals(Read.Found(state("two", siteData = false)), process.files.read(other))
        phone.keys.refusals.clear()
        val next = phone.process()
        assertEquals(Read.Found(state("one", siteData = false)), next.files.read(tab))
        next.files.clearSiteData()
    }

    /** Dies before every look at the disk while the clear runs. Wherever that is, the next start gives no site data back, and the clear can be done again. */
    @Test fun aDeathDuringAClearBringsNoSiteDataBack() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        process.save(other, state("two"))
        process.generation.raise()
        val copies = phone.folder.resolveSibling(phone.folder.name + "-deaths")
        val deaths = ArrayList<Phone>()
        phone.beforeDisk = { deaths += phone.copy(copies.resolve("${deaths.size}")) }
        process.files.clearSiteData()
        phone.beforeDisk = {}
        assertTrue(deaths.size > 4)
        for (death in deaths) {
            val next = death.process()
            assertEquals(listOf(Read.Found(state("one", false)), Read.Found(state("two", false))), listOf(next.files.read(tab), next.files.read(other)))
            next.files.clearSiteData()
        }
        assertTrue(copies.deleteRecursively())
    }

    // Size

    private suspend fun Phone.found(): TabRestorationState {
        val read = process().files.read(tab)
        assertTrue(read is Read.Found, "$read")
        return (read as Read.Found).state
    }

    /** Plain never writes what it would not read. */
    @Test fun aListThatIsTooLongLosesItsFarthestPages() = withPhone { phone ->
        fun long(n: Int) = PageEntry("https://$n.example/" + "é".repeat(1000), null)
        val whole = state("one").copy(entries = List(40, ::long), current = 30)
        phone.process().save(tab, whole)
        val found = phone.found()
        assertTrue(found.entries.size in 10..30, "${found.entries.size}")
        assertEquals(whole.entries[30], found.entries[found.current])
        assertTrue(whole.entries.windowed(found.entries.size).any { it == found.entries })
        assertEquals(whole.storage, found.storage)
        assertTrue(phone.file(tab).length() <= LARGEST)
    }

    @Test fun whatDoesNotFitAtAllGoesWithoutSiteData() = withPhone { phone ->
        phone.process().save(tab, state("one").copy(storage = PageStorage(page("one"), "漢".repeat(LARGEST.toInt() / 3))))
        assertEquals(state("one", siteData = false), phone.found().copy(entries = state("one").entries, current = 1))
        assertTrue(phone.file(tab).length() <= LARGEST)
    }

    /** The engine gives no address over 2 MB and no title over 4096 characters. The page that the tab is on goes into a file of Plain's size with the longest of both. */
    @Test fun theLongestAddressAndTitleFit() = withPhone { phone ->
        val long = PageEntry("https://a.example/".padEnd(2 * 1024 * 1024, 'x'), "漢".repeat(4096))
        val state = TabRestorationState(long.address, long.title, entries = List(3) { long }, current = 1, storage = PageStorage(page("one"), "漢".repeat(1_000_000)))
        val largest = FixedChoices.tabStateFileLimit
        Process(phone, largest).save(tab, state)
        assertTrue(phone.file(tab).length() <= largest)
        assertEquals(long, (Process(phone, largest).files.read(tab) as Read.Found).state.run { entries[current] })
    }

    @Test fun whatFitsIsLeftAsItIs() {
        val state = state("one")
        assertTrue(state === state.fitting(10_000))
    }

    // Writes

    /** A disk without room for one of them: the newest state of that one waits, the others are not held up, and nobody tries over and over. */
    @Test fun aFailedWriteWaitsAndIsTriedAgain() {
        val third = UUID.randomUUID()
        val occasions = mapOf<String, suspend (Process) -> Unit>(
            "the next save" to { it.files.save(third, false, state("three"), 0) },
            "a flush" to { it.files.flush() },
            "the window comes back" to { it.files.prepare() },
            "a read that works" to { val _ = it.files.read(third) },
        )
        for ((occasion, comes) in occasions) withPhone { phone ->
            val process = phone.process()
            val blocked = phone.folder.resolve("TabState/${tab.iosText}.new")
            assertTrue(blocked.mkdirs() && blocked.resolve("x").createNewFile())
            val lines = logged {
                process.save(tab, state("one"))
                process.save(other, state("two"))
            }
            assertTrue(lines.isNotEmpty() && lines.none { "example" in it || tab.iosText in it }, "$lines")
            assertFalse(process.files.isAllWritten)
            assertEquals(Read.Found(state("two")), phone.process().files.read(other))
            assertEquals(Read.Found(state("one")), process.files.read(tab), "it is given from where it waits")
            assertEquals(Read.None, phone.process().files.read(tab))
            assertTrue(blocked.deleteRecursively())
            comes(process)
            withTimeout(20.seconds) { while (!process.files.isAllWritten) yield() }
            assertEquals(Read.Found(state("one")), phone.process().files.read(tab), occasion)
        }
    }

    /** Does one thing after the other, when it is told to. */
    private class ByHand(private val steps: ArrayDeque<Runnable> = ArrayDeque()) : CoroutineDispatcher() {
        /** Another one, so that going to the disk is a step of its own. */
        fun disk() = ByHand(steps)
        override fun dispatch(context: CoroutineContext, block: Runnable) { steps += block }
        fun step(): Boolean = steps.removeFirstOrNull()?.run() != null
        fun isStill() { while (step()) { /* the next one */ } }
    }

    /** At every moment of a pass that fails: whoever says that it may work again is heard, and another one that keeps failing holds nobody up. */
    @Test fun aWishToTryAgainIsNeverLost() {
        val third = UUID.randomUUID()
        val occasions = mapOf<String, suspend (TabStateFiles) -> Unit>(
            "the same again" to { it.triesAgain() },
            "a save" to { it.save(third, false, state("three", false), 0) },
            "a flush" to { it.flush() },
            "the window comes back" to { it.prepare() },
            "a read that works" to { val _ = it.read(third) },
        )
        for ((occasion, comes) in occasions) for (isOtherBlocked in listOf(false, true)) {
            var moment = 0
            var isOver = false
            while (!isOver) withPhone { phone ->
                val hand = ByHand()
                val start = phone.Start(LARGEST, hand.disk())
                val files = TabStateFiles(start.sealed, start.generation, hand)
                if (isOtherBlocked) assertTrue(phone.folder.resolve("TabState/${other.iosText}.new/x").mkdirs())
                phone.isFolderGone = true
                files.save(tab, false, state("one", false), 0)
                files.save(other, false, state("two", false), 0)
                repeat(moment) { if (!hand.step()) isOver = true }
                phone.isFolderGone = false
                CoroutineScope(hand).launch { comes(files) }
                hand.isStill()
                assertEquals(!isOtherBlocked, files.isAllWritten, "$occasion after $moment steps, $isOtherBlocked")
                assertEquals(Read.Found(state("one", false)), phone.process().files.read(tab), "$occasion after $moment steps, $isOtherBlocked")
                moment++
            }
            assertTrue(moment > 8, "$occasion has $moment moments")
        }
    }

    /** The first one fails for a moment, and the second one is written: then the first one has another try, also in a flush. */
    @Test fun aWriteThatWorksWakesTheOthers() = withPhone { phone ->
        val files = phone.process().files
        val blocked = phone.folder.resolve("TabState/${tab.iosText}.new")
        assertTrue(blocked.resolve("x").mkdirs())
        phone.isFolderGone = true
        files.save(tab, false, state("one", false), 0)
        files.save(other, false, state("two", false), 0)
        files.flush()
        phone.isFolderGone = false
        // As the second one is being written.
        phone.beforeDisk = { if (!phone.file(other).exists()) Unit else { val _ = blocked.deleteRecursively() } }
        files.flush()
        assertTrue(files.isAllWritten)
        assertEquals(Read.Found(state("one", false)), phone.process().files.read(tab))
    }

    /** While nothing works nobody tries by itself. */
    @Test fun nobodyTriesOverAndOver() = withPhone { phone ->
        val hand = ByHand()
        val start = phone.Start(LARGEST, hand.disk())
        val files = TabStateFiles(start.sealed, start.generation, hand)
        phone.isFolderGone = true
        files.save(tab, false, state("one"), 0)
        files.save(other, false, state("two"), 0)
        var steps = 0
        while (hand.step()) assertTrue(++steps < 100)
        assertFalse(files.isAllWritten)
    }

    // The number of the clear

    /** Nobody can read the number, or nobody has yet. Without one nothing of a website counts, also of what waits here. */
    @Test fun whatWaitsWithoutANumberIsGivenWithoutSiteData() = withPhone { phone ->
        phone.isFolderGone = true
        val process = Process(phone)
        process.save(tab, state("one"))
        assertEquals(Read.Found(state("one", siteData = false)), process.files.read(tab))
    }

    /** The engine may give a state before anybody has asked for the number. Whoever comes first, the reader or the writer, asks for it. */
    @Test fun aStateFromBeforeTheNumberKeepsItsSiteData() {
        withPhone { phone -> assertEquals(Read.Found(state("one")), Process(phone).run { files.save(tab, false, state("one"), null); files.read(tab) }) }
        withPhone { phone ->
            val process = Process(phone)
            process.files.save(tab, false, state("one"), null)
            process.files.flush()
            assertTrue(process.files.isAllWritten)
            assertEquals(Read.Found(state("one")), process.files.read(tab), "in the same process")
            assertEquals(Read.Found(state("one")), phone.process().files.read(tab), "and in the next one")
        }
    }

    /** What is read says up to which clear it is right: another one may come before anybody uses it. */
    @Test fun whatIsReadCarriesItsNumber() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        val process = Process(phone)
        suspend fun at() = (process.files.read(tab) as Read.Found).at
        assertEquals(0L, at())
        process.generation.raise()
        assertEquals(1L, at())
        process.files.save(tab, false, state("two"), 1)
        assertEquals(1L, at())
    }

    @Test fun theNumberIsThereBeforeThePagesSpeak() = withPhone { phone ->
        val process = Process(phone)
        process.files.prepare()
        assertEquals(0L, process.generation.current)
    }

    /** The clear has deleted the file whose key is gone, and the tab may be written again. */
    @Test fun whatAClearDeletedIsShutNoMore() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.there -= "plain.tab-state.1"
        assertTrue(runCatching { phone.process().files.clearSiteData() }.isFailure)
        val process = phone.process()
        assertEquals(Read.Unreadable, process.files.read(tab))
        process.files.clearSiteData()
        assertFalse(phone.file(tab).exists())
        assertEquals(Read.None, process.files.read(tab))
    }

    /** The clear deleted one file and broke off at the other. */
    @Test fun whatAClearDeletedIsShutNoMoreAlsoWhenItBreaksOff() {
        val ends = mutableListOf<String>()
        // In which order the folder names them is the disk's: by their names, or by when they were made.
        for ((gone, stays) in listOf(tab to other, other to tab)) for (isNewer in listOf(false, true)) withPhone { phone ->
            phone.process().save(gone, state("one"))
            phone.keys.there -= "plain.tab-state.1"
            phone.process().save(stays, state("two"))
            assertTrue(runCatching { phone.process().files.clearSiteData() }.isFailure)
            val process = phone.process()
            process.save(stays, state("three"))
            if (isNewer) phone.file(gone).run {
                val bytes = readBytes()
                assertTrue(delete())
                writeBytes(bytes)
            }
            assertEquals(Read.Unreadable, process.files.read(gone))
            process.generation.raise()
            phone.beforeDisk = { if (!phone.file(gone).exists() && Throwable().stackTrace.any { it.methodName == "write" }) throw IOException("no room") }
            ends += runCatching { process.files.clearSiteData() }.toString()
            phone.beforeDisk = {}
            assertFalse(phone.file(gone).exists())
            assertEquals(Read.None, process.files.read(gone))
        }
        assertTrue(ends.any { "no room" in it }, "$ends")
    }

    /** The person went on from a file that stays shut, and that could not be written yet. Nobody can read the number of the clear. */
    @Test fun whatWaitsComesBeforeAFileThatStaysShut() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.there -= "plain.tab-state.1"
        assertTrue(phone.folder.resolve("clear-generation").run { !exists() || delete() } && phone.folder.resolve("clear-generation").mkdir())
        val process = Process(phone)
        assertEquals(Read.Unreadable, process.files.read(tab))
        phone.isFolderGone = true
        process.save(tab, state("two"))
        assertEquals(Read.Found(state("two", siteData = false)), process.files.read(tab))
    }

    /** One after the other, each newer one in the place of the older one that failed. */
    @Test fun onlyTheNewestOfWhatFailedIsWritten() = withPhone { phone ->
        val process = phone.process()
        phone.isFolderGone = true
        for (n in 1..3) process.save(tab, state("page$n"))
        assertFalse(process.files.isAllWritten)
        phone.isFolderGone = false
        process.files.flush()
        assertTrue(process.files.isAllWritten)
        assertEquals(Read.Found(state("page3")), phone.process().files.read(tab))
    }

    /** It waits over a clear. What the website kept is over then, wherever it stood. */
    @Test fun whatFailedBeforeAClearIsWrittenWithoutSiteData() = withPhone { phone ->
        val process = phone.process()
        phone.isFolderGone = true
        process.save(tab, state("one"))
        phone.isFolderGone = false
        process.generation.raise()
        assertEquals(Read.Found(state("one", siteData = false)), process.files.read(tab))
        process.files.flush()
        assertEquals(Read.Found(state("one", siteData = false)), phone.process().files.read(tab))
    }

    @Test fun orphansGoAndWhatThisProcessSavedStays() = withPhone { phone ->
        phone.process().run { save(tab, state("one")); save(other, state("two")) }
        val process = phone.process()
        val new = UUID.randomUUID()
        process.save(new, state("new"))
        process.files.removeOrphans(setOf(tab))
        assertEquals(setOf(tab.iosText, new.iosText), phone.folder.resolve("TabState").list()!!.toSet())
    }

    /** Whatever the bytes are, reading them gives a state or a loss, never a crash. */
    @Test fun randomDamageNeverCrashes() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        val whole = phone.file(tab).readBytes()
        val random = Random(6)
        repeat(300) {
            phone.file(tab).writeBytes(whole.copyOf(random.nextInt(1, whole.size + 9)).also { bytes -> bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() })
            val answer = phone.process().files.read(tab)
            assertTrue(answer is Read.Found && answer.state == state("one") || answer !is Read.Found)
            if (!phone.file(tab).exists()) assertEquals(Read.None, answer)
        }
    }

    private companion object {
        const val LARGEST = 40_000L
    }
}

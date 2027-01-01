package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.iosText
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.SupervisorJob
import kotlin.coroutines.CoroutineContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The rules of [TabPictures] over a real folder. Each thread is a queue that a case lets go on by itself, so what comes in between is said and not hoped for. */
open class TabPicturesTests {
    @TempDir lateinit var disk: File
    private val folder get() = disk.resolve("cache/TabPictures")

    /** The main thread begins at once what is asked of it there, as `Dispatchers.Main.immediate` does. */
    protected open val isImmediate = false

    /** The line whose work runs. Null: the case itself, which is the main thread. */
    private var runs: Line? = null

    private var steps = 0

    /** Work that waits until the case lets it go on. */
    private inner class Line(private val isMain: Boolean = false) : CoroutineDispatcher() {
        val all = ArrayDeque<Runnable>()
        override fun isDispatchNeeded(context: CoroutineContext) = !(isMain && isImmediate && runs.let { it == null || it === this })
        override fun dispatch(context: CoroutineContext, block: Runnable) { all += block }
        fun one(): Boolean {
            val next = all.removeFirstOrNull() ?: return false
            // Work that asks for itself again and again.
            if (++steps > 10_000) throw AssertionError("the work never ends")
            val before = runs
            runs = this
            try { next.run() } finally { runs = before }
            return true
        }
    }

    /** Pictures are words. A blank one is of dots alone, and each letter takes one byte in memory. */
    private class Words : PictureForm<String> {
        var fails = false
        var reads = 0
        /** When half of a picture is written. */
        var halfway = {}
        override fun bytes(picture: String) = picture.length.toLong()
        override fun isBlank(picture: String, isNearly: Boolean) = picture.all { it == '.' || isNearly && it == ',' }
        override fun ready(picture: String) = picture
        override fun write(picture: String, to: OutputStream) {
            to.write(picture.take(picture.length / 2).toByteArray())
            halfway()
            if (fails) throw IOException("no room")
            to.write(picture.drop(picture.length / 2).toByteArray())
        }
        override fun read(file: File) = file.readText().also { reads++ }.takeIf { it != "damaged" }
    }

    private val main = Line(isMain = true); private val work = Line(); private val files = Line(); private val readers = Line()
    private val words = Words()
    private val changes = mutableListOf<TabID>()
    /** As long as the app lives. */
    private var life = SupervisorJob()
    private fun pictures(most: Long = 1000) = TabPictures(words, CoroutineScope(main + life), { folder }, { changes += it }, most, work, files, readers)
    private var all = pictures()

    private fun goes() { while (main.one() || work.one() || files.one() || readers.one()) Unit }
    private fun tab(n: Int) = UUID(0, n.toLong())
    private val one = tab(1); private val two = tab(2)
    private fun begin(id: TabID, isPrivate: Boolean = false, keepsOld: Boolean = false, address: String = PAGE) = all.begin(id, isPrivate, address, keepsOld)
    private fun take(capture: TabPictures.Capture, picture: String?, isCopy: Boolean = true) = all.take(capture, picture, isCopy)
    private fun draws(id: TabID, picture: String, address: String = PAGE, isPrivate: Boolean = false) { take(begin(id, isPrivate, address = address), picture, isCopy = false); goes() }
    private fun takes(id: TabID, picture: String?, isPrivate: Boolean = false) { take(begin(id, isPrivate), picture); goes() }
    /** It can be had, and no file work goes on. */
    private fun publishes(id: TabID, picture: String) { take(begin(id, isPrivate = false), picture); while (main.one() || work.one()) Unit }
    private fun asked(id: TabID): String? {
        val answer = asks(id)
        goes()
        return answer.now()
    }

    /** As a click does: not within a coroutine that runs. */
    private fun asks(id: TabID) = CoroutineScope(main).async(start = CoroutineStart.UNDISPATCHED) { all.picture(id) }
    private fun Deferred<String?>.now(): String? {
        assertTrue(isCompleted, "whoever asked has an answer")
        return runBlocking { await() }
    }
    private fun begins() { all = pictures() }
    private fun onDisk() = disk.walk().filter { it.isFile }.associate { it.name to it.readText() }

    @Test fun aPictureIsThereAtOnceAndAfterTheNextStart() {
        takes(one, "page")
        assertEquals("page" to listOf(one), all.cached(one) to changes.toList())
        assertEquals(mapOf("${one.iosText}.jpg" to "page"), onDisk())
        begins()
        assertEquals(listOf(null, "page", "page"), listOf(all.cached(one), asked(one), all.cached(one)))
        assertEquals(null, asked(two))
        assertTrue(all.known.isEmpty())
    }

    /** The number of a tab goes up only when the new picture can be had. */
    @Test fun aChangeIsToldWhenThePictureIsThere() {
        val told = mutableListOf<String?>()
        all = TabPictures(words, CoroutineScope(main + SupervisorJob()), { folder }, { told += all.cached(it) }, 1000, work, files, readers)
        for (picture in listOf("page", "next", "....")) takes(one, picture)
        assertEquals(listOf("page", "next", null), told)
    }

    @Test fun aBarePageTakesItsPictureAway() {
        takes(one, "page"); takes(one, "....")
        assertEquals(listOf(null, null), listOf(all.cached(one), asked(one)))
        assertEquals(emptyMap<String, String>(), onDisk())
        assertTrue(all.known.isEmpty())
    }

    @Test fun oneThatCouldNotBeTakenLeavesTheOneBefore() {
        takes(one, "page"); takes(one, null)
        assertEquals("page" to listOf(one), all.cached(one) to changes.toList())
        assertTrue(all.known.isEmpty())
    }

    /** The window had given its surface away: its copy is bare, and the page is not. */
    @Test fun aBareLastOneLeavesTheOneOfBefore() {
        takes(one, "old")
        take(begin(one, isPrivate = false, keepsOld = true), "...."); goes()
        assertEquals("old" to listOf("old"), all.cached(one) to onDisk().values.toList())
        take(begin(one, isPrivate = false, keepsOld = true), "new"); goes()
        assertEquals("new" to listOf("new"), all.cached(one) to onDisk().values.toList())
        assertTrue(all.known.isEmpty())
    }

    /** A page that draws itself may lack parts of itself. A copy of the same page has them all. */
    @Test fun aDrawnOneNeverReplacesACopyOfItsPage() {
        for (isPrivate in listOf(false, true)) {
            val id = if (isPrivate) two else one
            draws(id, "drawn", isPrivate = isPrivate)
            assertEquals("drawn", all.cached(id), "there is no copy")
            takes(id, "copy", isPrivate)
            for (picture in listOf("drawn", "....", ",,")) draws(id, picture, isPrivate = isPrivate)
            assertEquals("copy", all.cached(id))
            takes(id, "next", isPrivate)
            assertEquals("next", all.cached(id), "another copy does")
            draws(id, "other", "https://other.example/", isPrivate)
            assertEquals("other", all.cached(id), "another page does")
            draws(id, "again", isPrivate = isPrivate)
            assertEquals("again", all.cached(id), "the copy of this page is gone by then")
        }
        assertEquals(mapOf("${one.iosText}.jpg" to "again"), onDisk())
    }

    /** What is left of a map or a game: nearly nothing. A copy is taken as it is. */
    @Test fun aDrawnOneOfNearlyOneColourIsNone() {
        draws(one, "drawn"); draws(one, ",,")
        assertEquals(null to emptyMap<String, String>(), all.cached(one) to onDisk())
        takes(one, ",,")
        assertEquals(",,", all.cached(one))
    }

    @Test fun aCopyThatIsGoneHoldsNoneBack() {
        val goes = mapOf("closed" to { all.forget(one) }, "another page" to { all.remove(one) }, "the session ends" to { all.endPrivateSession() }, "memory is short" to { all.giveBackMemory() })
        for ((how, go) in goes) {
            begins()
            takes(one, "copy", isPrivate = true)
            go(); goes()
            draws(one, "drawn", isPrivate = true)
            assertEquals("drawn", all.cached(one), how)
        }
        for (how in listOf("closed", "another page")) {
            begins()
            takes(one, "copy")
            goes.getValue(how)(); goes()
            draws(one, "drawn")
            assertEquals("drawn", all.cached(one), "$how, a regular one")
        }
        begins()
        // The file of the first is being written, and the second waits for its own.
        publishes(two, "page"); publishes(one, "copy"); all.giveBackMemory(); goes()
        draws(one, "drawn")
        assertEquals("drawn", all.cached(one), "memory is short before it is in its file")
    }

    /** Android may take a file of the cache away, and a disk may have no room for one. */
    @Test fun aCopyWhoseFileIsGoneHoldsNoneBack() {
        takes(one, "copy"); all.giveBackMemory()
        assertTrue(all.hasCopy(one, isPrivate = false, PAGE), "it is in its file")
        assertTrue(folder.resolve("${one.iosText}.jpg").delete())
        assertEquals(null, asked(one))
        draws(one, "drawn")
        assertEquals("drawn", all.cached(one))
    }

    @Test fun aCopyOnItsWayComesOverADrawnOneOfItsPage() {
        for ((address, left) in listOf(PAGE to "copy", "https://other.example/" to "drawn")) {
            begins()
            val copy = begin(one)
            draws(one, "drawn", address)
            assertEquals("drawn", all.cached(one))
            take(copy, "copy"); goes()
            assertEquals(left, all.cached(one))
            assertTrue(all.known.isEmpty())
        }
    }

    /** The first picture comes after the second one was begun, or its blank check ends after it. Whatever its way, the second counts. */
    @Test fun anOlderOneNeverTakesThePlaceOfANewer() { for (step in 0..5) {
        begins()
        val first = begin(one, isPrivate = false)
        val steps = listOf({ take(first, "old") }, { main.one() }, { work.one() }, { main.one() }, { main.one() })
        steps.take(step).forEach { val _ = it() }
        val second = begin(one, isPrivate = false)
        steps.drop(step).forEach { val _ = it() }
        take(second, "new"); goes()
        assertEquals("new" to listOf("new"), all.cached(one) to onDisk().values.toList(), "$step")
        assertTrue(all.known.isEmpty(), "$step")
    } }

    /** Two of one page, and the older one answers last. */
    @Test fun anOlderOneThatAnswersLastDoesNotCount() {
        val first = begin(one, isPrivate = false); val second = begin(one, isPrivate = false)
        take(second, "new"); goes()
        take(first, "old"); goes()
        assertEquals("new" to listOf("new"), all.cached(one) to onDisk().values.toList())
        assertEquals(listOf(one), changes.toList())
        assertTrue(all.known.isEmpty())
    }

    /** The newer one comes to nothing, before the older one has answered or after it. The older one is of the same page. */
    @Test fun aNewerOneThatFailsLeavesTheOlderOneOnItsWay() { for (step in 0..5) {
        begins()
        val first = begin(one, isPrivate = false); val second = begin(one, isPrivate = false)
        val steps = listOf({ take(first, "page $step") }, { main.one() }, { work.one() }, { main.one() }, { main.one() })
        steps.take(step).forEach { val _ = it() }
        take(second, null)
        steps.drop(step).forEach { val _ = it() }
        goes()
        assertEquals("page $step" to listOf("page $step"), all.cached(one) to onDisk().values.toList(), "$step")
        assertTrue(all.known.isEmpty(), "$step")
    } }

    /** The older one is bare, and the page was drawn when the newer one was begun. */
    @Test fun aBareOneLeavesTheNewerOneOnItsWay() {
        val first = begin(one, isPrivate = false); val second = begin(one, isPrivate = false)
        take(first, "...."); goes()
        assertEquals(emptyList<TabID>(), changes.toList())
        take(second, "page"); goes()
        assertEquals("page", all.cached(one))
        assertTrue(all.known.isEmpty())
    }

    /** All that are on their way are of the page that the tab has left. */
    @Test fun aTabThatGoesOnEndsAllOfThem() {
        val three = List(3) { begin(one, isPrivate = false) }
        all.remove(one)
        three.forEach { take(it, "old"); goes() }
        assertEquals(null to emptyMap<String, String>(), all.cached(one) to onDisk())
        assertTrue(all.known.isEmpty())
    }

    /** It went on, was closed before its next picture, and comes back: in the file there is none of the page before. */
    @Test fun aTabThatWentOnAndIsClosedComesBackWithoutOne() { for (isWritten in listOf(true, false)) {
        begins()
        if (isWritten) takes(one, "page") else publishes(one, "page")
        all.remove(one)
        val _ = begin(one, isPrivate = false)
        all.forget(one)
        assertEquals(null, asked(one), "$isWritten: at once")
        assertEquals(emptyMap<String, String>(), onDisk(), "$isWritten")
        begins()
        assertEquals(null, asked(one), "$isWritten: after the next start")
    } }

    /** The tab goes at every step of its picture's way. Nothing comes back, in memory or on the disk. */
    @Test fun aClosedTabGetsNoneAnyMore() { for (step in 0..8) {
        begins()
        take(begin(one, isPrivate = false), "page")
        repeat(step) { val _ = main.one() || work.one() || files.one() }
        all.remove(one); goes()
        assertEquals(Triple(null, null, emptyMap<String, String>()), Triple(all.cached(one), asked(one), onDisk()), "$step")
        assertTrue(all.known.isEmpty(), "$step")
    } }

    /** Between the word and the deletion the file is still there. */
    @Test fun aPictureThatWasTakenAwayIsNotReadAgain() {
        takes(one, "page"); begins()
        all.remove(one)
        val asked = asks(one)
        while (main.one() || readers.one()) Unit
        assertEquals(null, asked.now())
        assertEquals(1, onDisk().size)
        goes()
        assertEquals(0, onDisk().size)
    }

    @Test fun oneThatIsReadWhileItIsTakenAwayDoesNotCount() { for (isNew in listOf(false, true)) {
        words.reads = 0
        begins(); takes(one, "page"); begins()
        val asked = asks(one)
        main.one(); main.one(); readers.one()
        assertEquals(1, words.reads)
        if (isNew) { val next = begin(one, isPrivate = false); take(next, "next"); while (main.all.size > 1 || work.one()) { val last = main.all.removeLast(); last.run() } } else all.remove(one)
        goes()
        assertEquals(if (isNew) "next" else null, asked.now())
        assertEquals(if (isNew) "next" else null, all.cached(one))
    } }

    /** A tab that may come back keeps its file. */
    @Test fun aForgottenTabComesBackFromItsFile() {
        takes(one, "page"); all.forget(one)
        assertEquals(null, all.cached(one))
        assertTrue(all.known.isEmpty())
        assertEquals("page", asked(one))
    }

    /** Whoever waits has none, and nothing of it comes into memory again. The file is for a tab that comes back. */
    @Test fun aTabThatIsClosedWhileItIsReadHasNone() { for (step in 0..4) {
        takes(one, "page"); begins()
        val asked = asks(one)
        repeat(step) { val _ = main.one() || readers.one() }
        // From here on the answer is given, though nobody has heard it yet.
        val isRead = all.cached(one) != null
        all.forget(one)
        goes()
        assertEquals(if (isRead) "page" else null, asked.now(), "$step")
        assertEquals(null, all.cached(one), "$step")
        assertTrue(all.known.isEmpty(), "$step")
        assertEquals("page", asked(one), "$step: a new question")
        all.forget(one)
    } }

    /** What reads ends with the app's own life. Whoever waits is of another one. */
    @Test fun whoWaitsHasAnAnswerWhenTheReadingEndsEarly() { for (step in 0..4) {
        life = SupervisorJob()
        begins(); takes(one, "page"); begins()
        val asked = asks(one)
        repeat(step) { val _ = main.one() || readers.one() }
        val isRead = all.cached(one) != null
        life.cancel()
        goes()
        assertEquals(if (isRead) "page" else null, asked.now(), "$step")
        assertTrue(all.known.isEmpty(), "$step")
    } }

    @Test fun allWhoAskShareOneReading() {
        takes(one, "page"); begins()
        val scope = CoroutineScope(main)
        val asked = List(3) { scope.async { all.picture(one) } }
        repeat(3) { val _ = main.one() }
        asked[0].cancel(CancellationException("scrolled away"))
        goes()
        assertEquals(listOf("page", "page") to 1, asked.drop(1).map { it.now() } to words.reads)
        assertTrue(asked[0].isCancelled)
    }

    /** Room for two in memory and one on its way. */
    @Test fun whatIsInItsFileTakesNoMoreRoom() {
        all = pictures(most = 12)
        for (n in 1..2) takes(tab(n), "aaaa")
        assertEquals(listOf("aaaa", "aaaa"), (1..2).map { all.cached(tab(it)) })
    }

    /** Closed, or given back when memory was short. */
    @Test fun whatIsGoneTakesNoMoreRoom() {
        all = pictures(most = 10)
        takes(tab(1), "aaaa", isPrivate = true); takes(tab(2), "bbbb", isPrivate = true)
        all.forget(tab(1))
        takes(tab(3), "cccc", isPrivate = true)
        assertEquals(listOf("bbbb", "cccc"), (2..3).map { all.cached(tab(it)) })
        all.giveBackMemory()
        takes(tab(4), "dddd", isPrivate = true); takes(tab(5), "eeee", isPrivate = true)
        assertEquals(listOf("dddd", "eeee"), (4..5).map { all.cached(tab(it)) })
    }

    /** Private ones, for which no file is written meanwhile. */
    @Test fun memoryHoldsTheOnesThatWereUsedLast() {
        all = pictures(most = 10)
        takes(tab(1), "aaaa", isPrivate = true); takes(tab(2), "bbbb", isPrivate = true)
        assertEquals("aaaa", all.cached(tab(1)))
        takes(tab(3), "cccc", isPrivate = true)
        assertEquals(listOf("aaaa", null, "cccc"), (1..3).map { all.cached(tab(it)) })
        // A new one of the same tab takes the room of the old one.
        takes(tab(3), "ccc", isPrivate = true); takes(tab(4), "ddd", isPrivate = true)
        assertEquals(listOf("aaaa", null, "ccc", "ddd"), (1..4).map { all.cached(tab(it)) })
        // One that is too large for all is there alone.
        takes(tab(5), "e".repeat(20), isPrivate = true)
        assertEquals(listOf(null, null, null, null, "e".repeat(20)), (1..5).map { all.cached(tab(it)) })
        all.giveBackMemory()
        assertEquals(null, all.cached(tab(5)))
        takes(tab(1), "aaaaaaaaaa", isPrivate = true)
        assertEquals("aaaaaaaaaa", all.cached(tab(1)))
    }

    @Test fun aFailedWriteLeavesNoOtherPagesPicture() {
        takes(one, "page"); words.fails = true; takes(one, "next")
        assertEquals("next" to emptyMap<String, String>(), all.cached(one) to onDisk())
        words.fails = false
        begins()
        assertEquals(null, asked(one))
    }

    /** Until the new picture is in its file, that file holds the one of before. */
    @Test fun theFileOfBeforeIsNotReadWhileANewPictureWaits() { for (way in listOf("memory is short", "others need the room")) {
        begins()
        if (way != "memory is short") all = pictures(most = 13)
        takes(one, "page")
        // Of the other one the file is being written, so that this one waits.
        if (way == "memory is short") publishes(two, "others")
        publishes(one, "next")
        if (way == "memory is short") all.giveBackMemory() else publishes(two, "others")
        assertEquals(null, all.cached(one), way)
        val asked = asks(one)
        while (main.one() || readers.one()) Unit
        goes()
        assertEquals(if (way == "memory is short") null else "next", asked.now(), way)
        assertEquals(if (way == "memory is short") null else "next", asked(one), way)
        assertTrue(all.known.isEmpty(), way)
    } }

    /** The file of another one is being written, and the tab was closed meanwhile. */
    @Test fun whoAsksForAClosedTabWaitsForItsNewPicture() {
        takes(one, "page"); publishes(two, "others"); publishes(one, "next")
        all.forget(one)
        val asked = asks(one)
        while (main.one() || readers.one()) Unit
        goes()
        assertEquals("next", asked.now())
    }

    /** A deletion stands in the line between two files, and whoever asks for the last one does so at any step. */
    @Test fun filesAreWrittenOneAfterTheOther() { for (step in 0..12) {
        begins()
        val three = tab(3)
        publishes(two, "others"); publishes(one, "next"); all.remove(tab(4)); publishes(three, "third $step")
        repeat(step) { val _ = main.one() || files.one() }
        all.forget(three)
        val asked = asks(three)
        while (main.one() || readers.one()) Unit
        goes()
        assertEquals("third $step", asked.now(), "$step")
    } }

    /** The process may end there. */
    @Test fun aHalfWrittenPictureIsNotInItsFile() {
        takes(one, "page")
        var held: String? = null
        words.halfway = { held = onDisk()["${one.iosText}.jpg"] }
        takes(one, "next")
        assertEquals("page" to listOf("next"), held to onDisk().values.toList())
    }

    /** Somebody waits for the picture that waits for its file, and short memory takes it. */
    @Test fun whoWaitsForAPictureThatHasToGoGetsNone() {
        takes(one, "page"); publishes(two, "others"); publishes(one, "next")
        all.forget(one)
        val asked = asks(one)
        while (main.one()) Unit
        all.giveBackMemory()
        // The file of the other one is written; that of this one is still there, and is deleted after it.
        files.one()
        while (main.one() || readers.one()) Unit
        goes()
        assertEquals(null to null, asked.now() to all.cached(one))
        assertEquals(listOf("others"), onDisk().values.toList())
        assertTrue(all.known.isEmpty())
    }

    /** The second one comes to nothing: what is in memory gets into the file all the same. */
    @Test fun oneThatWaitsForItsFileOutlivesAFailure() {
        takes(one, "page"); publishes(one, "next")
        take(begin(one, isPrivate = false), null); goes()
        assertEquals("next" to listOf("next"), all.cached(one) to onDisk().values.toList())
    }

    /** What is told of it is that there is none. */
    @Test fun aTabThatLostItsPictureToShortMemorySaysSo() {
        publishes(two, "others"); publishes(one, "next"); changes.clear()
        all.giveBackMemory()
        assertEquals(listOf(one), changes.toList())
        goes()
        assertEquals(listOf("others"), onDisk().values.toList())
    }

    /** A tab is closed while its picture waits, and opened again. */
    @Test fun aForgottenTabsPictureStillGetsIntoItsFile() {
        takes(one, "page"); publishes(two, "others"); publishes(one, "next")
        all.forget(one)
        assertEquals("next", asked(one))
    }

    /** The first is being written, and the last is in memory. For those between them there is no room. */
    @Test fun whatWaitsForItsFileTakesOfTheRoom() {
        all = pictures(most = 12)
        for (n in 1..5) publishes(tab(n), "page")
        goes()
        assertEquals(listOf(1, 5).map { "${tab(it).iosText}.jpg" }.toSet(), onDisk().keys)
        assertEquals(listOf("page", null, null, null, "page"), (1..5).map { asked(tab(it)) })
        assertTrue(all.known.isEmpty())
    }

    @Test fun aDamagedFileIsNoPicture() {
        takes(one, "page"); folder.resolve("${one.iosText}.jpg").writeText("damaged"); begins()
        assertEquals(null, asked(one))
    }

    /** After a start: files of tabs that are gone, and one that was half written when the process ended. What is newer than the start is not touched. */
    @Test fun onlyFilesOfTabsStay() {
        takes(one, "page"); takes(two, "gone")
        folder.resolve("${one.iosText}.jpg.new").writeText("ha")
        for (file in folder.listFiles()!!) check(file.setLastModified(1_000_000))
        begins(); takes(tab(3), "new")
        all.prune(setOf(one), Instant.fromEpochMilliseconds(2_000_000)); goes()
        assertEquals(setOf("${one.iosText}.jpg", "${tab(3).iosText}.jpg"), onDisk().keys)
    }

    // --- Private tabs: one case for each way out ---

    @Test fun aPrivatePictureIsInMemoryAlone() {
        takes(one, "secret", isPrivate = true)
        assertEquals("secret", all.cached(one))
        assertEquals("secret", asked(one))
        assertEquals(emptyMap<String, String>(), onDisk())
        // A process that is killed leaves nothing either.
        begins()
        assertEquals(null, asked(one))
        assertFalse(folder.exists())
    }

    /** Memory is short, or others need the room: it is gone, and nobody looks for a file. */
    @Test fun aPrivatePictureThatHasToGoIsNotWrittenFirst() { for (way in listOf("memory is short", "others need the room")) {
        all = pictures(most = 10); words.reads = 0
        folder.mkdirs(); folder.resolve("${one.iosText}.jpg").writeText("other")
        takes(one, "secret", isPrivate = true)
        if (way == "memory is short") all.giveBackMemory() else takes(two, "page page", isPrivate = true)
        assertEquals(Triple(null, null, 0), Triple(all.cached(one), asked(one), words.reads), way)
        assertEquals(listOf("other"), onDisk().values.toList(), way)
    } }

    /** The session ends at every step of a picture's way. */
    @Test fun nothingComesAfterThePrivateSession() { for (step in 0..6) {
        begins(); changes.clear()
        takes(two, "page")
        val capture = begin(one, isPrivate = true)
        val steps = listOf({ take(capture, "secret") }, { main.one() }, { work.one() }, { main.one() }, { main.one() }, { files.one() })
        steps.take(step).forEach { val _ = it() }
        all.endPrivateSession()
        steps.drop(step).forEach { val _ = it() }
        goes()
        assertEquals(Triple(null, null, "page"), Triple(all.cached(one), asked(one), all.cached(two)), "$step")
        assertEquals(listOf("page"), onDisk().values.toList(), "$step")
        assertTrue(all.known.isEmpty(), "$step")
    } }

    /** What a crash report or a log may hold: the names of these classes, and no picture, tab or address. */
    @Test fun nothingOfItIsInAnErrorsText() {
        val capture = begin(one, isPrivate = true)
        assertEquals("Capture", "$capture")
        val write = TabPictures::class.java.declaredMethods.single { it.name == "write" }.apply { isAccessible = true }
        val error = assertThrows(java.lang.reflect.InvocationTargetException::class.java) { val _ = write.invoke(all, capture, "secret") }.targetException
        assertEquals(IllegalStateException::class.java to "a private picture is never a file", error.javaClass to error.message)
        assertFalse(folder.exists())
    }

    private companion object { const val PAGE = "https://page.example/" }
}

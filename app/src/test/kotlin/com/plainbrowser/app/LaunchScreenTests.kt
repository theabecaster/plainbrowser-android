package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.signposts.LaunchIntervals
import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.measureTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchScreenTests {
    @get:Rule val folder = TemporaryFolder()
    private val window = UUID.randomUUID()
    private val left = Instant.fromEpochMilliseconds(1_798_000_000_000)
    private val hint = LaunchHint(UUID.randomUUID(), window, "$window-1.webp", "https://heron.example/", left)
    private val ended = mutableListOf<String>()
    /** What would have ended the process, had it been thrown on the thread that reads. */
    private var failure: Throwable? = null
    private val memory by lazy { LaunchMemory(folder.root) }

    @Before fun record() = Signposter.install(object : SignpostSink {
        override val isRecording get() = true
        override fun begin(name: String, cookie: Int) = Unit
        /** The launch's own alone: the sink is the whole process's, and a writer of the test before may still save. */
        override fun end(name: String, cookie: Int, detail: String?) { if (name.startsWith("launch")) ended += listOfNotNull(name, detail).joinToString(" ") }
        override fun event(name: String, detail: String?) = Unit
    })

    @After fun stop() {
        Signposter.install(SignpostSink.None)
        assertNull(failure)
    }

    private fun screen(
        window: UUID? = this.window, isPrivate: Boolean = false, away: Duration = 1.minutes, memory: () -> LaunchMemory = { this.memory },
        decode: (File) -> String? = { it.readText() }, besideSearch: () -> Unit = {}, run: (() -> Unit) -> Unit = { act -> runCatching(act).onFailure { failure = it } },
    ) = LaunchScreen(LaunchIntervals().apply { begin() }, window, isPrivate, memory, decode, left + away, besideSearch, run)

    private fun leave(record: LaunchRecord = LaunchRecord.LastTab(hint), picture: String? = "heron's picture") {
        memory.write(window, record)
        picture?.let { folder.root.resolve(hint.picture).writeText(it) }
    }

    @Test fun theLastTabWithItsPicture() {
        leave()
        val screen = screen()
        assertEquals("heron's picture", screen.picture { error("it was there") })
        assertFalse(screen.opensToSearch || screen.isCoal)
        assertTrue(screen.isOf(hint.tabID))
        assertFalse(screen.isOf(UUID.randomUUID()) || screen.isOf(null))
        ended.clear()
        screen.firstFrame()
        assertEquals(listOf("launch.firstFrame", "launch lastTab"), ended)
    }

    private val launch = LaunchIntervals()
    private val asked = mutableListOf<UUID?>()
    private val screens = LaunchScreens(launch) { intervals, saved, isPrivate ->
        LaunchScreen(intervals, saved, isPrivate, { memory }, { it.readText() }, left + 1.minutes, run = { it() }).also { asked += saved }
    }

    /** Each by its own record. */
    @Test fun everyWindowHasItsOwnLaunch() {
        leave()
        val other = UUID.randomUUID()
        memory.write(other, LaunchRecord.LastTab(hint.copy(windowID = other, leftAt = left - FixedChoices.freshSearchAfter)))
        launch.begin()
        val first = screens.of(window, Kept.Own, isPrivate = false, hasCommand = false)!!
        val second = screens.of(other, Kept.Own, isPrivate = false, hasCommand = false)
        assertNotNull(second)
        assertEquals(false to true, first.opensToSearch to second!!.opensToSearch)
        ended.clear()
        second.firstFrame()
        second.keys(true)
        assertEquals("the process's launch is the first window's", emptyList<String>(), ended)
        first.firstFrame()
        assertEquals(listOf("launch.firstFrame", "launch lastTab"), ended)
    }

    /** Android may make the Activity anew at any moment of it. */
    @Test fun aLaunchOutlivesItsActivity() {
        val begun = screens.of(window, Kept.Nothing, isPrivate = false, hasCommand = false)
        assertTrue(begun === screens.of(window, Kept.Own, isPrivate = false, hasCommand = false))
        assertFalse(begun!!.hasOpenedSearch)
        begun.search { true }
        assertTrue(begun.hasOpenedSearch)
        screens.ended(window)
        assertNull("it is over", screens.of(window, Kept.Own, isPrivate = false, hasCommand = false))
        assertEquals(listOf<UUID?>(null), asked)
    }

    /** What was left last may be the page of a window that is open. */
    @Test fun aNewWindowBesideOthersTakesNoPage() {
        val _ = screens.of(window, Kept.Own, isPrivate = false, hasCommand = false)
        assertNull(screens.of(UUID.randomUUID(), Kept.Nothing, isPrivate = false, hasCommand = false))
        assertEquals(listOf<UUID?>(window), asked)
    }

    /** Its task names a window that is on the screen in another one. Neither that one's page nor its private word is this one's, nor what was left last. */
    @Test fun aWindowThatCameWithAnothersNameReadsNothing() {
        for (record in listOf(LaunchRecord.LastTab(hint), LaunchRecord.Private)) for (isFirst in listOf(true, false)) {
            leave(record)
            val screens = LaunchScreens(launch) { intervals, saved, isPrivate -> LaunchScreen(intervals, saved, isPrivate, { memory }, { it.readText() }, left + 1.minutes, run = { it() }) }
            if (!isFirst) assertNotNull(screens.of(window, Kept.Own, isPrivate = false, hasCommand = false))
            assertNull("$record, $isFirst", screens.of(UUID.randomUUID(), Kept.Anothers, isPrivate = false, hasCommand = false))
        }
    }

    @Test fun aWindowWithACommandHasNone() {
        launch.begin()
        assertNull(screens.of(window, Kept.Own, isPrivate = false, hasCommand = true))
        assertNull("nor later", screens.of(window, Kept.Own, isPrivate = false, hasCommand = false))
        assertEquals(emptyList<UUID?>(), asked)
    }

    @Test fun whatWasTypedComesBackOnlyWithoutAPage() {
        assertTrue(screen().keepsWords)
        leave()
        assertFalse(screen(away = FixedChoices.freshSearchAfter).keepsWords)
        leave(LaunchRecord.Private)
        assertFalse(screen().keepsWords)
    }

    @Test fun aFreshSearchOverTheLastTab() {
        leave()
        val screen = screen(away = FixedChoices.freshSearchAfter)
        assertTrue(screen.opensToSearch)
        assertEquals("heron's picture", screen.picture { })
        ended.clear()
        screen.firstFrame()
        screen.keys(true)
        assertEquals(listOf("launch.firstFrame", "launch searchOverLastTab"), ended)
    }

    /** What the search needs is read where a search opens, and nowhere else. A failure there is the search's alone. */
    @Test fun whatTheSearchNeedsIsReadForASearch() {
        fun reads(away: Duration = 1.minutes, isPrivate: Boolean = false): Int {
            var reads = 0
            val screen = screen(away = away, isPrivate = isPrivate, besideSearch = { reads++ })
            if (reads > 0) assertTrue(screen.opensToSearch)
            return reads
        }
        assertEquals("no record", 1, reads())
        leave()
        assertEquals("the last tab", 0, reads())
        assertEquals("over the last tab", 1, reads(FixedChoices.freshSearchAfter))
        assertEquals(0, reads(isPrivate = true))
        leave(LaunchRecord.Private)
        assertEquals(0, reads())
        leave(LaunchRecord.Search)
        assertTrue(screen(besideSearch = { error("no dates") }).opensToSearch)
    }

    /** A start never pays with its picture for what the search reads. */
    @Test fun thePictureComesWhileTheSearchsReadHangs() {
        val end = CountDownLatch(1)
        try { assertEquals("heron's picture", pictureBeside { end.await() }) } finally { end.countDown() }
    }

    @Test fun thePictureComesWhenTheSearchsReadFails() = assertEquals("heron's picture", pictureBeside { error("no dates") })

    /** In time or late, as a slow machine has it. Null: it never came. */
    private fun pictureBeside(read: () -> Unit): String? {
        leave()
        val there = CompletableFuture<String>()
        val screen = screen(away = FixedChoices.freshSearchAfter, besideSearch = read, run = { act -> val _ = thread { runCatching(act).onFailure { failure = it } } })
        assertTrue(screen.opensToSearch)
        screen.picture { val _ = there.complete(it) }?.let(there::complete)
        return try { there.get(10, TimeUnit.SECONDS) } catch (_: TimeoutException) { null }
    }

    /** A field that gets the keys late makes the one time longer and not the other. */
    @Test fun searchIsReadyWithItsKeys() {
        val screen = screen()
        assertTrue(screen.opensToSearch)
        assertNull(screen.picture { error("there is none") })
        assertFalse(screen.isOf(null))
        screen.firstFrame()
        assertEquals(listOf("launch.firstFrame"), ended)
        screen.settled()
        screen.keys(false)
        assertEquals(listOf("launch.firstFrame"), ended)
        screen.keys(true)
        screen.keys(true)
        screen.firstFrame()
        assertEquals(listOf("launch.firstFrame", "launch search"), ended)
    }

    /** A sheet that comes back keeps the field closed: the launch is over with the first frame, and not with a tap that may never come. */
    @Test fun searchIsReadyWithoutKeysWhereTheFieldStaysClosed() {
        val screen = screen()
        screen.search { false }
        assertEquals("not before it is seen", emptyList<String>(), ended)
        screen.firstFrame()
        assertEquals(listOf("launch.firstFrame", "launch search"), ended)

        ended.clear()
        val open = screen()
        open.search { true }
        open.firstFrame()
        assertEquals("an open field is waited for", listOf("launch.firstFrame"), ended)
        open.keys(true)
        assertEquals(listOf("launch.firstFrame", "launch search"), ended)

        ended.clear()
        leave(LaunchRecord.Private)
        val coal = screen(window = null)
        coal.firstFrame()
        coal.search { false }
        assertEquals("its mode is not known yet", listOf("launch.firstFrame"), ended)
        coal.settled()
        assertEquals(listOf("launch.firstFrame", "launch search"), ended)
    }

    /** What has the keys before it is seen is not ready. */
    @Test fun nothingIsReadyBeforeTheFirstFrame() {
        val screen = screen()
        screen.keys(true)
        assertEquals(emptyList<String>(), ended)
        screen.firstFrame()
        assertEquals(listOf("launch.firstFrame", "launch search"), ended)
    }

    /** Android's word is enough, and then nobody asks whether there is a record. */
    @Test fun aPrivateWindowReadsNothing() {
        leave()
        var asked = 0
        val screen = screen(isPrivate = true, memory = { asked += 1; memory }, run = { asked += 1; it() })
        assertEquals(0, asked)
        assertTrue(screen.isCoal)
        assertNull(screen.hint)
        assertNull(screen.picture { error("no picture") })
    }

    @Test fun aRecordOfPrivateTabsIsBareCoal() {
        leave(LaunchRecord.Private)
        val screen = screen(window = null, decode = { error("no picture") })
        assertTrue(screen.isCoal)
        assertFalse(screen.opensToSearch)
        assertNull(screen.hint)
        assertNull(screen.picture { error("no picture") })
        screen.firstFrame()
        screen.keys(true)
        assertEquals("the mode is not known yet", listOf("launch.firstFrame"), ended)
        screen.settled()
        assertEquals(listOf("launch.firstFrame", "launch search"), ended)
    }

    @Test fun aRecordThatIsLateOpensToSearch() {
        leave(LaunchRecord.Private)
        val gate = CountDownLatch(1)
        val screen = screen(memory = { gate.await(); memory }, run = { val _ = thread(block = it) })
        gate.countDown()
        assertTrue(screen.opensToSearch)
        assertTrue(screen.isLate)
    }

    @Test fun aPictureThatIsLateComesLater() {
        leave()
        val gate = CountDownLatch(1)
        val screen = screen(decode = { gate.await(); it.readText() }, run = { val _ = thread(block = it) })
        var late: String? = null
        val told = CountDownLatch(1)
        assertNull(screen.picture { late = it; told.countDown() })
        assertFalse("not known before it is there", screen.isLate)
        ended.clear()
        screen.firstFrame()
        assertEquals("the paper stands for it", listOf("launch.firstFrame", "launch lastTab"), ended)
        gate.countDown()
        assertTrue(told.await(10, TimeUnit.SECONDS))
        assertEquals("heron's picture", late)
        assertTrue(screen.isLate)
    }

    @Test fun aPictureThatCannotBeReadIsNone() {
        leave(picture = null)
        val screen = screen()
        // The best of a few: a busy machine may hold up one.
        val waited = List(5) { measureTime { assertNull(screen.picture { error("there is none") }) } }.min()
        assertTrue("nobody waits for it: $waited", waited < FixedChoices.launchPictureWait)
        assertTrue("its tab is known all the same", screen.isOf(hint.tabID))
        assertFalse("nothing was late", screen.isLate)
    }

    @Test fun aMemoryThatCannotBeReadOpensToSearch() {
        val screen = screen(memory = { throw IOException("no folder") })
        assertTrue(screen.opensToSearch)
        assertNull(screen.picture { error("there is none") })
    }

    @Test fun aRecordThatDoesNotComeIsNotWaitedFor() {
        leave()
        val screen = screen(run = { })
        assertTrue(screen.opensToSearch)
        assertNull(screen.hint)
    }
}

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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.measureTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        decode: (File) -> String? = { it.readText() }, run: (() -> Unit) -> Unit = { failure = runCatching(it).exceptionOrNull() },
    ) = LaunchScreen(LaunchIntervals().apply { begin() }, window, isPrivate, memory, decode, left + away, run)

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

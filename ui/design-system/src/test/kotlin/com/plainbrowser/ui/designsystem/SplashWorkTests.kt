package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.LaunchDecision.Pictures
import com.plainbrowser.ui.designsystem.SplashCache.Kind
import java.lang.ref.WeakReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the splash's pictures are made, and by whom. */
class SplashWorkTests {
    private val log = mutableListOf<String>()
    private val disk = mutableSetOf<String>()
    private val threads = mutableListOf<Pair<Boolean, () -> Unit>>()
    private var fails: Kind? = null
    private var unwanted: Kind? = null
    private var keepFails: Kind? = null
    private var failure: () -> Throwable = { IllegalStateException() }

    private inner class Painter(private val icon: String) : SplashPainter<String> {
        override fun wants(kind: Kind) = kind != unwanted
        override fun read(kind: Kind) = isKept(kind).also { log += "read $kind" }.let { if (it) listOf("kept $icon $kind") else null }
        override fun isKept(kind: Kind) = "$icon $kind" in disk
        override fun draw(kind: Kind): List<String> {
            log += "draw $icon $kind"
            if (kind == fails) throw failure()
            return listOf("$icon $kind")
        }
        override fun keep(kind: Kind, pictures: List<String>) {
            log += "keep $icon $kind"
            if (kind == keepFails) throw failure()
            disk += "$icon $kind"
        }
        override fun free(picture: String) { log += "free $picture" }
    }

    private val work = SplashWork<String, String>(::Painter) { isWaitedFor, body -> threads += isWaitedFor to body }

    private fun runNext() = threads.removeAt(0).second()
    private fun said() = log.toList().also { log.clear() }
    private fun begin(reads: Boolean = false) = work.begin("dawn", Kind.entries, reads)

    @Test fun `what is prepared is drawn by one thread, and only what is missing`() {
        disk += "dawn Fold"
        work.prepare("dawn", Kind.entries)
        assertEquals(listOf(false), threads.map { it.first })
        assertEquals(Pictures.Missing, work.state)
        runNext()
        assertEquals(listOf(Kind.Art, Kind.Grain, Kind.Imprint).flatMap { listOf("draw dawn $it", "keep dawn $it", "free dawn $it") }, said())
        work.atIdle()
        assertEquals(0, threads.size)
    }

    /** The window went before its first frame: nobody took them. */
    @Test fun `a set that nobody took is kept and freed`() {
        begin()
        work.atIdle()
        work.atIdle()
        runNext()
        runNext()
        said()
        assertEquals(1, threads.size)
        runNext()
        assertEquals(Kind.entries.map { "keep dawn $it" } + Kind.entries.map { "free dawn $it" }, said())
    }

    @Test fun `a splash waits for two threads that share what is dear`() {
        begin()
        assertEquals(listOf(true, true), threads.map { it.first })
        runNext()
        assertEquals(listOf("draw dawn Art", "draw dawn Fold"), said())
        assertEquals(Pictures.Missing, work.state)
        assertNull(work.take())
        runNext()
        assertEquals(Pictures.Ready, work.state)
        assertEquals(Kind.entries.associateWith { listOf("dawn $it") }, work.take())
    }

    @Test fun `a first run reads nothing`() {
        begin()
        runNext()
        runNext()
        assertEquals(Kind.entries.map { "draw dawn $it" }, said())
    }

    @Test fun `what is on the disk is neither drawn nor written again`() {
        disk += Kind.entries.map { "dawn $it" }
        begin(reads = true)
        runNext()
        runNext()
        assertEquals(listOf("read Art", "read Fold", "read Grain", "read Imprint"), said())
        assertEquals(Pictures.Ready, work.state)
        work.atIdle()
        assertEquals("nothing is written or freed on the main thread", emptyList<String>(), said())
        runNext()
        assertEquals(Kind.entries.map { "free kept dawn $it" }, said())
        assertNull("they are gone", work.take())
        work.atIdle()
        assertEquals(0, threads.size)
    }

    /** The first page has the processor to itself: what is missing is drawn when nobody waits. */
    @Test fun `one that is not on the disk is too late, and nothing is drawn for this launch`() {
        disk += listOf("dawn Art", "dawn Grain", "dawn Imprint")
        begin(reads = true)
        runNext()
        assertEquals(Pictures.TooLate, work.state)
        runNext()
        assertEquals("the other thread stops too", listOf("read Art", "read Fold"), said())
        assertNull(work.take())
        work.atIdle()
        work.prepare("dawn", Kind.entries)
        runNext()
        runNext()
        assertEquals(listOf("free kept dawn Art", "draw dawn Fold", "keep dawn Fold", "free dawn Fold"), said())
    }

    /** Battery Saver: the splash opens with the mark. */
    @Test fun `a picture that this launch does not want is not missed`() {
        unwanted = Kind.Imprint
        disk += listOf("dawn Art", "dawn Fold", "dawn Grain")
        begin(reads = true)
        runNext()
        runNext()
        assertEquals(setOf(Kind.Art, Kind.Fold, Kind.Grain), work.take()?.keys)
    }

    /** They play no part in this launch any more, and the next one has them. */
    @Test fun `pictures that come too late are for the next start`() {
        begin()
        runNext()
        assertEquals(Pictures.TooLate, work.giveUp())
        work.atIdle()
        assertEquals("one thread still draws", 1, threads.size)
        said()
        runNext()
        assertEquals(Pictures.TooLate, work.state)
        assertNull(work.take())
        said()
        assertEquals(listOf(false), threads.map { it.first })
        runNext()
        assertEquals(Kind.entries.map { "keep dawn $it" } + Kind.entries.map { "free dawn $it" }, said())
    }

    @Test fun `pictures that came in the last moment play`() {
        begin()
        runNext()
        runNext()
        assertEquals(Pictures.Ready, work.giveUp())
        assertEquals(Kind.entries.size, work.take()!!.size)
    }

    /** No memory or a fault while drawing: the launch goes on without a splash, and what was made is kept and freed. */
    @Test fun `a picture that cannot be drawn is not waited for any longer`() {
        failure = { OutOfMemoryError() }
        fails = Kind.Imprint
        begin()
        runNext()
        runNext()
        assertEquals(Pictures.TooLate, work.state)
        assertNull(work.take())
        said()
        work.atIdle()
        runNext()
        assertEquals(listOf("keep dawn Art", "keep dawn Fold", "keep dawn Grain", "free dawn Art", "free dawn Fold", "free dawn Grain"), said())
    }

    /** Every bitmap is let go, and the thread ends as always: a throw here would end the app. */
    @Test fun `a set that cannot be kept is freed all the same`() {
        for (error in listOf(IllegalStateException(), OutOfMemoryError())) {
            failure = { error }
            keepFails = Kind.Fold
            val work = SplashWork<String, String>(::Painter) { isWaitedFor, body -> threads += isWaitedFor to body }
            work.begin("dawn", Kind.entries, reads = false)
            runNext()
            runNext()
            said()
            work.atIdle()
            assertNull("it ends the app", runCatching { runNext() }.exceptionOrNull())
            assertEquals(listOf("keep dawn Art", "keep dawn Fold") + Kind.entries.map { "free dawn $it" }, said())
            work.prepare("night", listOf(Kind.Fold, Kind.Grain))
            assertNull("it ends the app", runCatching { runNext() }.exceptionOrNull())
            assertEquals(listOf("draw night Fold", "keep night Fold", "free night Fold"), said())
        }
    }

    /** Between the idle moment and the thread that frees them they are nobody's to show. */
    @Test fun `a set that is on its way out is not given`() {
        begin()
        runNext()
        runNext()
        assertEquals(Kind.entries.size, work.take()!!.size)
        work.atIdle()
        assertNull(work.take())
        work.atIdle()
        assertEquals("one thread frees them, once", 1, threads.size)
    }

    @Test fun `nothing holds a set that has been freed`() {
        begin()
        runNext()
        runNext()
        val set = WeakReference(work.take()!!.getValue(Kind.Art))
        work.atIdle()
        runNext()
        for (i in 1..50) if (set.get() != null) System.gc()
        assertNull(set.get())
        assertEquals("it is the set that is gone, not its owner", Pictures.Ready, work.state)
    }

    @Test fun `only the last icon that was picked is drawn`() {
        work.prepare("night", Kind.entries)
        work.prepare("coral", listOf(Kind.Art, Kind.Grain))
        runNext()
        assertEquals(emptyList<String>(), said())
        runNext()
        assertEquals(listOf("draw coral Art", "keep coral Art", "free coral Art", "draw coral Grain", "keep coral Grain", "free coral Grain"), said())
        fails = Kind.Art
        work.prepare("paper", Kind.entries)
        runNext()
        assertEquals("a fault ends it", listOf("draw paper Art"), said())
    }
}

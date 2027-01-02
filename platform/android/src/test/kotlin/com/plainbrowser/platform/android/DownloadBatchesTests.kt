package com.plainbrowser.platform.android

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone is a few lines here: what it does with a job, and when, is its own choice, and so each order of it is tried. */
class DownloadBatchesTests {
    private class Shown(val batch: Int, val button: Int, val files: Set<UUID>)

    private class Phone : DownloadBatches.Phone {
        var isSeen = true
        var waits: Int? = null
        var works: Int? = null
        var shows: Shown? = null
        val shown = mutableListOf<Shown>()
        /** Jobs that are over, of which Android may still tell. */
        var gone = 0
        override fun schedule(batch: Int): Boolean {
            if (!isSeen) return false
            waits = batch
            return true
        }
        override fun unschedule() { gone = waits!!; waits = null }
        override fun finish() { gone = works!!; works = null; shows = null }
        override fun post(notice: DownloadNotice, cancel: Int) { shows = Shown(checkNotNull(works) { "shown without a job" }, cancel, notice.files).also { shown += it } }
    }

    private class Run {
        val phone = Phone()
        val cancelled = mutableListOf<Set<UUID>>()
        private val files = LinkedHashSet<UUID>()
        /** They run, and the list does not show them. */
        private val hidden = HashSet<UUID>()
        private val seen get() = files - hidden
        val batches: DownloadBatches = DownloadBatches(phone, { cancelled += it }) {
            files.clear()
            hidden.clear()
            tell()
        }
        private var next = 0L
        private var batch = 0
        private var isDue = false

        private fun tell(): Unit = batches.show(if (files.isEmpty()) null else DownloadNotice("", null, null, if (seen.isEmpty()) null else "", seen))

        fun does(what: Step) {
            when (what) {
                Step.Begins -> { if (files.isEmpty()) batch++; files += UUID(0, next++); tell() }
                Step.FirstEnds -> if (files.isNotEmpty()) { files -= files.first(); tell() }
                Step.LastEnds -> if (files.isNotEmpty()) { files -= files.last(); tell() }
                Step.Hides -> if (files.isNotEmpty()) { if (hidden.isEmpty()) hidden += files.first() else hidden.clear(); tell() }
                Step.Left -> phone.isSeen = false
                Step.Came -> { phone.isSeen = true; batches.windowCame() }
                Step.Starts -> phone.waits?.let { phone.waits = null; isDue = false; if (batches.started(it)) phone.works = it }
                Step.Stops -> phone.works?.let { phone.works = null; phone.shows = null; if (batches.stopped(it, byPerson = false)) phone.waits = it }
                Step.IsEnded -> phone.works?.let { phone.works = null; phone.shows = null; check(!batches.stopped(it, byPerson = true) && files.isEmpty()) { "it comes again after the person ended it" } }
                Step.IsGone -> phone.works?.let { phone.works = null; phone.shows = null; batches.gone(it) }
                Step.Due -> { if (phone.works != null) isDue = true; batches.due(phone.works ?: phone.gone) }
                Step.StartsLate -> if (phone.gone > 0) check(!batches.started(phone.gone)) { "a job that is over began" }
                Step.StopsLate -> if (phone.gone > 0) check(!batches.stopped(phone.gone, byPerson = false)) { "a job that is over comes again" }
                Step.PressesFirst -> phone.shown.firstOrNull()?.let(::press)
                Step.PressesLast -> phone.shown.lastOrNull()?.let(::press)
            }
            holds(what)
        }

        private fun press(shown: Shown) {
            cancelled.clear()
            batches.pressed(shown.button)
            val hit = cancelled.flatten().filter { it in files }.toSet()
            val meant = if (shown.batch == batch) shown.files.filter { it in files }.toSet() else emptySet()
            check(hit == meant) { "it cancels ${hit.size} files and not the ${meant.size} that were shown" }
        }

        private fun holds(after: Step) {
            if (files.isEmpty()) check(phone.waits == null && phone.works == null && phone.shows == null) { "something stays after the last file" }
            check(phone.waits == null || phone.works == null) { "two jobs" }
            check(phone.shows == null || isDue) { "shown before its time" }
            phone.shows?.let { check(it.batch == batch && it.files == seen) { "it says what was" } }
            for (job in listOfNotNull(phone.waits, phone.works)) check(job == batch) { "a job of before" }
            if (after == Step.Came && files.isNotEmpty()) check(phone.waits != null || phone.works != null) { "no job though a window is seen" }
            if (after == Step.Due && phone.works != null) check(phone.shows != null) { "nothing is shown" }
        }
    }

    private enum class Step { Begins, FirstEnds, LastEnds, Hides, Left, Came, Starts, Stops, IsEnded, IsGone, Due, StartsLate, StopsLate, PressesFirst, PressesLast }

    /** @return how many orders */
    private fun everyOrder(before: List<Step>, length: Int): Int {
        val steps = Step.entries
        var tried = 0
        val order = IntArray(length)
        while (true) {
            val run = Run()
            var at = 0
            try {
                for (step in before) run.does(step)
                while (at < length) run.does(steps[order[at++]])
            } catch (error: IllegalStateException) {
                throw AssertionError("${error.message}: ${before + order.take(at).map(steps::get)}", error)
            }
            tried++
            var place = length - 1
            while (place >= 0 && ++order[place] == steps.size) order[place--] = 0
            if (place < 0) return tried
        }
    }

    @Test fun everyOrderEndsWithNothingLeft() = assertEquals(759_375, everyOrder(emptyList(), 5))

    /** What can go wrong once the notification is there. */
    @Test fun everyOrderOnceItIsShown() = assertEquals(759_375, everyOrder(listOf(Step.Begins, Step.Starts, Step.Due), 5))

    /** Begun while no window was seen. */
    @Test fun everyOrderAfterARefusal() = assertEquals(50_625, everyOrder(listOf(Step.Left, Step.Begins), 4))

    private val a = UUID(1, 1)
    private val b = UUID(1, 2)
    private fun notice(vararg files: UUID, percent: Int = 0) = DownloadNotice("", null, percent, "", files.toSet())

    @Test fun aRefusedJobIsNotAskedForWithEachByte() {
        val phone = Phone().apply { isSeen = false }
        val batches = DownloadBatches(phone, {}, {})
        batches.show(notice(a))
        phone.isSeen = true
        batches.show(notice(a, percent = 5))
        assertEquals(null, phone.waits)
        batches.windowCame()
        assertEquals(1, phone.waits)
    }

    /** The list tells of its files a moment later, and only of the last state. */
    @Test fun aFileRightAfterThePersonsEndHasAJob() {
        val phone = Phone()
        var ends = 0
        val batches = DownloadBatches(phone, {}) { ends++ }
        batches.show(notice(a))
        assertTrue(batches.started(1))
        assertFalse(batches.stopped(1, byPerson = true))
        assertEquals(1, ends)
        phone.waits = null
        batches.windowCame()
        batches.show(notice(a, percent = 5))
        assertEquals("what was ended has none", null, phone.waits)
        batches.show(notice(b))
        assertEquals(2, phone.waits)
    }

    @Test fun progressKeepsItsButton() {
        val phone = Phone()
        val batches = DownloadBatches(phone, {}, {})
        batches.show(notice(a))
        assertTrue(batches.started(1))
        phone.works = 1
        batches.due(1)
        batches.show(notice(a, percent = 5))
        batches.show(notice(a, b))
        batches.show(notice(b))
        assertEquals(listOf(1, 1, 2, 3), phone.shown.map { it.button })
        assertFalse(batches.started(2))
    }
}

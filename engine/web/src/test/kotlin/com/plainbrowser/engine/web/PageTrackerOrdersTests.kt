package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.Answers
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.Closes
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.Comes
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.ComesAroundAWord
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.ComesElsewhere
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.Fails
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.GoesBack
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.Hears
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.LateWord
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.RedirectsAway
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.RedirectsAroundAStop
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.RedirectsHere
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.StartsAway
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.StartsHere
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.StopAhead
import com.plainbrowser.engine.web.PageTrackerOrdersTests.Step.StopHere
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Every short order of what can happen to a view's pages, in a regular and in a private tab, beside a [Life] that says by itself whose each stop is. */
class PageTrackerOrdersTests {
    enum class Step { StartsHere, StartsAway, GoesBack, RedirectsHere, RedirectsAway, RedirectsAroundAStop, Comes, ComesAroundAWord, ComesElsewhere, Fails, StopHere, StopAhead, Hears, LateWord, Answers, Closes }

    private class Page(val number: Int, val site: String) { val trackers = mutableListOf<String>() }

    /** The navigation and the site that a stop was told for. No navigation: for the page that is there. */
    private data class Loader(val navigation: Int?, val site: String)

    private class Life(val isPrivate: Boolean) {
        private val time = FakeTime()
        private val besides = ArrayDeque<() -> Unit>()
        private val mains = ArrayDeque<() -> Unit>()
        private val told = mutableListOf<TrackersOfPage>()
        private val recorded = mutableListOf<String>()
        private var judged = 0
        private val lineage = PageLineage()
        private val count = PageTrackerCount<Int>(
            lineage, isPrivate, time, { besides += it }, { mains += it },
            { loads, _ -> judged += loads.size; loads.map { load -> name(load.address).let { BlockedTracker(it, it) } } },
            { Instant.fromEpochMilliseconds(0) }, { told += it }, { of -> recorded += of.trackers.keys.map { "$it on ${of.host}" } },
        )

        // --- What is so ---

        private val first = Page(0, "a")
        private var here = first
        private var coming: Loader? = null
        private var isBack = false
        private var pages = 1
        private var navigations = 0
        private val pending = mutableListOf<Pair<Loader, String>>()
        private val owned = mutableListOf<Pair<Page, String>>()
        private val expected = mutableListOf<String>()
        private var isOver = false
        private var heard: Triple<Loader, PageLineage.Loader, String>? = null
        private var stops = 0

        private fun address(site: String) = "https://$site.example/"
        private fun name(address: String) = address.removePrefix("https://").substringBefore('/')
        private fun load(tracker: String) = BlockedLoad("https://$tracker/x", "script")

        init {
            count.committed(address("a"), 0)
            val _ = lineage.committed(address("a"))
            count.judged(true)
        }

        private fun owns(loader: Loader, tracker: String) { if (loader.site == here.site) owned += here to tracker }

        private fun tells(loader: Loader, tracker: String) {
            if (isOver) return
            if (loader == coming) pending += loader to tracker else owns(loader, tracker)
        }

        private fun heads(to: Loader?) {
            coming = to
            pending.filter { it.first != to }.also(pending::removeAll).forEach { owns(it.first, it.second) }
        }

        private fun starts(site: String, isBack: Boolean = false) {
            if (!isOver) heads(Loader(++navigations, site))
            coming = Loader(navigations, site)
            this.isBack = isBack
            lineage.began(address(site))
        }

        private fun comes(site: String, between: () -> Unit = {}) {
            val loader = checkNotNull(coming)
            val page = if (isBack && site == "a") first else Page(pages++, site)
            count.committed(address(site), page.number)
            val (ofIt, others) = pending.toList().partition { page !== first && it.first.site == site }
            pending.clear()
            others.forEach { owns(it.first, it.second) }
            here = page
            ofIt.forEach { owns(it.first, it.second) }
            between()
            val _ = lineage.committed(address(site))
            heads(null)
            check(loader.navigation == navigations)
            count.judged(true)
        }

        private fun stop(names: String) {
            val tracker = "t${++stops}.example"
            val loader = coming?.takeIf { it.site == names } ?: Loader(null, names)
            val before = mains.size + besides.size + time.waits
            lineage.pageOf(mapOf("Referer" to address(names)))?.let { count.stopped(load(tracker), it) }
            if (isOver) assertEquals(before, mains.size + besides.size + time.waits)
            tells(loader, tracker)
        }

        private fun word() {
            val (loader, of, tracker) = checkNotNull(heard)
            heard = null
            count.stopped(load(tracker), of, Instant.fromEpochMilliseconds(0))
            tells(loader, tracker)
        }

        /** False: it cannot happen now, or says nothing new. */
        fun can(step: Step) = when (step) {
            StartsAway, StopHere, Answers -> true
            StopAhead -> coming.let { it != null && it.site != here.site }
            LateWord -> heard != null
            StartsHere, Closes -> !isOver
            GoesBack -> !isOver && here !== first
            Hears -> !isOver && heard == null
            RedirectsHere -> !isOver && coming.let { it != null && it.site != here.site }
            RedirectsAway, RedirectsAroundAStop, Comes, ComesElsewhere, Fails -> !isOver && coming != null
            ComesAroundAWord -> !isOver && coming != null && heard != null
        }

        fun does(step: Step) {
            when (step) {
                StartsHere -> starts(here.site)
                StartsAway -> starts(if (here.site == "b") "c" else "b")
                GoesBack -> starts("a", isBack = true)
                RedirectsHere -> redirects(here.site)
                RedirectsAway -> redirects("d")
                RedirectsAroundAStop -> {
                    val own = lineage.moved
                    lineage.moved = {
                        heads(Loader(navigations, "d"))
                        stop("d")
                        own()
                    }
                    redirects("d")
                    lineage.moved = own
                }
                Comes -> comes(checkNotNull(coming).site)
                ComesAroundAWord -> comes(checkNotNull(coming).site, ::word)
                ComesElsewhere -> comes("e")
                Fails -> {
                    lineage.ended()
                    heads(null)
                }
                StopHere -> stop(here.site)
                StopAhead -> stop(checkNotNull(coming).site)
                Hears -> {
                    val site = coming?.site ?: here.site
                    heard = Triple(coming ?: Loader(null, site), checkNotNull(lineage.pageOf(mapOf("Referer" to address(site)))), "t${++stops}.example")
                }
                LateWord -> word()
                Answers -> answers()
                Closes -> {
                    count.close()
                    heads(null)
                    isOver = true
                    if (isPrivate) owned.clear()
                }
            }
        }

        private fun redirects(site: String) {
            isBack = false
            lineage.hop(address(site))
            heads(Loader(navigations, site))
        }

        private fun answers() {
            val before = judged
            do {
                while (mains.isNotEmpty()) mains.removeFirst()()
                time.pass(FixedChoices.blockedLoadBatchDelay)
                while (besides.isNotEmpty()) besides.removeFirst()()
            } while (mains.size + time.waits > 0)
            if (isOver && isPrivate) assertEquals(before, judged)
            for ((page, tracker) in owned) {
                expected += "$tracker on ${page.site}.example"
                page.trackers += tracker
            }
            owned.clear()
        }

        fun holds(steps: List<Step>) {
            answers()
            assertEquals(expected.sorted(), recorded.sorted()) { "private: $isPrivate, $steps" }
            if (!isOver) assertEquals(here.trackers.sorted(), told.last().all.hosts.keys.sorted()) { "shown, private: $isPrivate, $steps" }
        }
    }

    @Test fun eachStopIsOfOnePageAndRecordedOnce() {
        var all = 0
        fun goesOn(steps: List<Step>, left: Int) {
            for (isPrivate in listOf(false, true)) Life(isPrivate).also { life -> steps.forEach(life::does) }.holds(steps)
            all++
            if (left == 0) return
            val life = Life(isPrivate = false).also { steps.forEach(it::does) }
            for (step in Step.entries) if (life.can(step)) goesOn(steps + step, left - 1)
        }
        for (start in listOf(listOf(), listOf(StartsHere), listOf(StartsAway), listOf(StartsAway, Comes), listOf(StartsAway, Hears))) goesOn(start, STEPS)
        assertTrue(all > 1_000) { "$all orders" }
    }

    private companion object { const val STEPS = 4 }
}

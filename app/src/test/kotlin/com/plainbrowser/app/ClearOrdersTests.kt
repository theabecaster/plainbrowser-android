package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.UnflushedFolders
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.SiteChoices
import com.plainbrowser.core.storage.SuggestionNotes
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.engine.web.PagePlace
import java.io.File
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nothing that a page kept before Clear History and Data comes after it: every order of what can happen to its tab, at every step of a clear, with the app's own clear, pool, tabs and files. What a page of the
 * new profile keeps stays.
 */
class ClearOrdersTests : TabPagesCase() {
    private enum class Event { Tells, GivesUpItsView, Shows, Closes, OpensAgain, Saves }

    /** Where in a clear something happens: before it, at each of its steps that the app does, and after it. */
    private enum class Step { Before, Visits, Records, Websites, Raised, Files, Picture, After }

    /** What fails in the clear, which is then finished later. */
    private enum class Fault { Number, Profile }

    private val most = Integer.getInteger("plain.tabOrders", 3)
    private val folders = UnflushedFolders()
    @After fun flushesAgain() = folders.close()

    private inner class Run(private val place: File, private val events: List<Pair<Event, Step>>, private var fault: Fault? = null) {
        private val store = TabStore()
        private val window = store.windows[0].id
        private val job = Job()
        private val scope = CoroutineScope(Dispatchers.Unconfined + job)
        private val generation = ClearGeneration(on = Dispatchers.Unconfined) { place }
        private val files = TabStateFiles(SealedFiles("tab-state", TestKeys(), KeyLosses { place }, on = Dispatchers.Unconfined) { place.resolve("TabState") }, generation, Dispatchers.Unconfined)
        private val states = TabStates(scope, generation, files, wait = {})
        private val pages = TabPages(pool, scope, visits, links, states) { _, _ -> true }.also { it.follow(store) }
        private val a = store.open(url = "https://a.example/", window = window)
        private val b = store.open(url = "https://b.example/", window = window)
        private val broken = fault
        private var isTurned = false

        /** What the site has in the profile of each page. */
        private var kept: String? = null

        private fun show(tab: TabID) {
            store.select(tab)
            val before = Engine.pages.size
            shown.show(pages.shownIn(store.window(window)))
            comes(before)
        }

        /** The pages that were made since then are there. */
        private fun comes(since: Int) {
            for (page in Engine.pages.drop(since)) {
                assertTrue("an old page's storage comes back $events", !isTurned || "old" !in page.given?.storage?.values.orEmpty())
                page.isAt(page.address!!.removePrefix("https://"), isAsked = true)
            }
        }

        private fun happens(event: Event) {
            val isOpen = a in store.tabs
            when (event) {
                Event.Tells -> if (isOpen) Engine.pages.lastOrNull { !it.isClosed && it.address == "https://a.example/" }?.let {
                    kept = if (isTurned) "new" else "old"
                    it.events.placed(PagePlace.of("[0,900,5000,[[\"k\",\"$kept\"]]]")!!, "https://a.example", isAsked = false)
                }
                Event.GivesUpItsView -> if (isOpen) {
                    show(b)
                    pool.giveBackMemory()
                }
                Event.Shows -> if (isOpen) show(a)
                Event.Closes -> if (isOpen) store.close(a)
                Event.OpensAgain -> if (!isOpen) {
                    store.reopenLastClosed(window = window)
                    show(a)
                }
                Event.Saves -> runBlocking { states.flush() }
            }
        }

        private val passed = HashSet<Step>()

        /** Each step once: what finishes the clear later goes by them again. */
        private fun at(step: Step) { if (passed.add(step)) events.filter { it.second == step }.forEach { happens(it.first) } }

        fun plays() = runBlocking {
            // The tabs belong to the thread of the test.
            val main = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            generation.load()
            // The profile is from before the clear, by the clock too.
            val now = System.currentTimeMillis()
            while (System.currentTimeMillis() == now) Thread.onSpinWait()
            show(b)
            show(a)
            val memory = object : ClearedInMemory {
                override suspend fun launchRecords() = at(Step.Records)
                override suspend fun copies() = Unit
                override suspend fun websites(profiles: Set<ProfileID>, end: Instant?, raise: suspend () -> Boolean): Set<ProfileID> {
                    at(Step.Websites)
                    // What is thrown here would count as a profile that is not clear.
                    return runCatching {
                        val before = Engine.pages.size
                        TabPagesCase.Profiles.wipesWork = fault != Fault.Profile
                        pool.clearWebsites(profiles, end, { fault != Fault.Number && raise().also { at(Step.Raised) } }).also {
                            TabPagesCase.Profiles.wipesWork = true
                            isTurned = it.isEmpty()
                            comes(before)
                            show(store.window(window)!!.selectedTabID!!)
                            at(Step.Files)
                        }
                    }.getOrElse { throw AssertionError("$events", it) }
                }
            }
            val clear = ClearOfApp(
                databases, SiteChoices(databases::main, scope), SuggestionNotes(databases::main, scope), generation, files, memory,
                { at(Step.Visits) }, { runBlocking(main) { at(Step.Picture) } }, WorkUnseen(), main,
            ) { place }
            at(Step.Before)
            val isDone = clear.clear()
            assertEquals("$events ${place.resolve("clear-failed").takeIf(File::exists)?.readText()}", fault == null, isDone)
            at(Step.After)
            if (fault != null) {
                fault = null
                clear.finishAtStart()
                assertTrue("$events", isTurned)
            }
            states.flush()
            val said = "$events, $broken"
            val open = pages.tab(a)?.restoration()?.storage?.values.orEmpty()
            val stored = (files.read(a) as? TabStateFiles.Read.Found)?.state?.storage?.values.orEmpty()
            assertTrue("in memory $said: $open", "old" !in open)
            assertTrue("on the disk $said: $stored", "old" !in stored)
            if (kept == "new" && a in store.tabs) assertTrue("what came after it is lost $said", "new" in open)
            if (kept == "new") assertTrue("what came after it is not on the disk $said", "new" in stored)
            store.closeAllTabs(window)
            pages.follow(TabStore())
            job.cancel()
            Engine.pages.clear()
        }
    }

    private fun steps(count: Int, from: Int = 0): List<List<Step>> = if (count == 0) listOf(emptyList()) else
        Step.entries.drop(from).flatMap { step -> steps(count - 1, step.ordinal).map { listOf(step) + it } }

    private fun events(count: Int): List<List<Event>> = if (count == 0) listOf(emptyList()) else events(count - 1).flatMap { before -> Event.entries.map { before + it } }

    @Test fun nothingOfAPageFromBeforeComesAfterAClear() {
        var runs = 0
        // The page tells something first: without it there is nothing to forget.
        for (events in events(most - 1)) for (steps in steps(most)) Run(folder.newFolder(), (listOf(Event.Tells) + events).zip(steps)).plays().also { runs++ }
        assertTrue("$runs", runs > 1000)
    }

    /** Until it is finished the old page goes on, and what it keeps meanwhile is old as well. */
    @Test fun nothingOfAPageFromBeforeComesAfterAClearThatFailedFirst() {
        for (fault in Fault.entries) for (event in Event.entries) for (steps in steps(2)) Run(folder.newFolder(), listOf(Event.Tells, event).zip(steps), fault).plays()
    }
}

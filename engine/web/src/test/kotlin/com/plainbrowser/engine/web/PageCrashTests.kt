package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.crashReloadLimit
import com.plainbrowser.core.browsercore.crashWindow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The process of a page ends. iOS: `webContentProcessDidTerminate` and `PageCrashLoopTests`. */
class PageCrashTests {
    private class World {
        val engine = FakeEngine()
        val time = FakeTime()
        val clock = TestTimeSource()
        val pool = EnginePool(engine, time, FakeShell(), FakeProfiles().gate, clock = clock)
        val window = pool.window(FakeWindow("A", engine.said)).also { it.isSeen = true }

        init {
            pool.prepare()
            engine.isThere()
        }

        fun tab(name: String, isPrivate: Boolean = false) = pool.makeTab(address = "https://$name.example/", title = name, isPrivate = isPrivate)
        fun pageOf(tab: EngineTab) = pool.viewOf(tab) as FakePage?
        fun frameEnds() = time.frameEnds()

        fun ends(tab: EngineTab) {
            pageOf(tab)!!.events.died()
            frameEnds()
        }
    }

    private val world = World()
    private val pool get() = world.pool
    private val window get() = world.window

    @AfterEach fun end() = pool.end()

    @Test fun aPageOnScreenLoadsAgainTwiceAndThenSaysSo() {
        val a = world.tab("a")
        window.show(listOf(a))
        repeat(FixedChoices.crashReloadLimit) {
            world.ends(a)
            assertEquals("https://a.example/" to false, world.pageOf(a)?.address to a.hasDied.value, "end $it")
        }
        world.ends(a)
        assertNull(world.pageOf(a))
        assertTrue(a.hasDied.value)
        assertEquals("https://a.example/" to false, a.state.value.run { address to isLoading }, "Reload has its address")
        // Nothing else starts it: not a settle, not a return, not another tab and back.
        window.isSeen = false
        window.isSeen = true
        window.show(listOf(world.tab("b")))
        window.show(listOf(a))
        assertNull(world.pageOf(a))
        assertTrue(a.hasDied.value)
        a.reload()
        assertEquals("https://a.example/" to false, world.pageOf(a)?.address to a.hasDied.value)
        // The person's Reload begins no new count.
        world.ends(a)
        assertTrue(a.hasDied.value)
    }

    /** Only what follows an end is counted, and not what a choice for the site loads in between. */
    @Test fun aChoiceForTheSiteIsNotCounted() {
        val a = world.tab("a")
        window.show(listOf(a))
        world.pageOf(a)!!.comes()
        repeat(FixedChoices.crashReloadLimit) {
            world.ends(a)
            world.pageOf(a)!!.comes()
            world.engine.heard()
            a.owesReload(PageOrigin.of("https://a.example/"))
            a.reloadOwed()
            assertEquals(1, world.engine.heard().count { it.endsWith(" reloads") }, "end $it")
            world.pageOf(a)!!.comes()
            assertEquals(false, a.hasDied.value, "end $it")
        }
        world.ends(a)
        assertTrue(a.hasDied.value)
    }

    /** Whether it comes again or not: the last end has no load behind it that would say so. */
    @Test fun aPullHearsThatItsPageEnded() {
        val a = world.tab("a")
        window.show(listOf(a))
        val told = mutableListOf<String>()
        a.scrolls = object : PageScrolls {
            override fun scrolled(from: Int, offset: Int, height: Int, width: Int) {}
            override fun pulled(mayReload: Boolean?) {}
            override fun pullAnswered(mayReload: Boolean) {}
            override fun pageLeaves() { told += "leaves" }
            override fun loads(isOn: Boolean) { told += "loads $isOn" }
        }
        repeat(FixedChoices.crashReloadLimit + 1) {
            a.reloadAtTop()
            told.clear()
            world.ends(a)
            assertEquals(listOf("leaves", "loads false"), told.take(2), "end $it")
        }
        assertTrue(a.hasDied.value)
    }

    @Test fun afterAWhileItLoadsAgainByItself() {
        val a = world.tab("a")
        window.show(listOf(a))
        world.ends(a)
        world.clock += 1.seconds
        world.ends(a)
        world.clock += FixedChoices.crashWindow - 1.seconds
        world.ends(a)
        assertEquals(false, a.hasDied.value, "the first is out of the window")
        world.ends(a)
        assertTrue(a.hasDied.value)
    }

    /** The engine tells the pages of one process one after the other. */
    @Test fun noPageBeginsAnewAmongThoseThatAreBeingTold() {
        val (a, b, hidden) = listOf("a", "b", "c").map(world::tab)
        window.show(listOf(hidden))
        window.show(listOf(a, b))
        pool.warmUp()
        world.time.pass(5.seconds)
        val before = world.engine.pages.toList()
        before.filter { !it.isClosed }.forEach { it.events.died() }
        assertEquals(before.size, world.engine.pages.size)
        assertTrue(before.all { it.isClosed })
        world.frameEnds()
        assertEquals(listOf("https://a.example/", "https://b.example/"), world.engine.pages.drop(before.size).map { it.address }, "those on screen alone")
        window.show(listOf(hidden))
        assertEquals("https://c.example/", world.pageOf(hidden)?.address)
    }

    /** Nor does what happens in another window begin it sooner. */
    @Test fun noOtherWindowBringsItBeforeTheFrameIsOver() {
        val (a, b, c) = listOf("a", "b", "c").map(world::tab)
        val other = pool.window(FakeWindow("B", world.engine.said)).also { it.isSeen = true }
        window.show(listOf(a))
        other.show(listOf(b))
        world.pageOf(a)!!.events.died()
        other.show(listOf(c))
        other.isSeen = false
        other.isSeen = true
        assertNull(world.pageOf(a))
        world.frameEnds()
        assertEquals("https://a.example/", world.pageOf(a)?.address)
    }

    /** Who hears that the page has gone asks for the tab's page at once. */
    @Test fun nobodyWhoHearsOfItBringsItSooner() {
        val a = world.tab("a")
        window.show(listOf(a))
        world.pageOf(a)!!.comes()
        var looks = 0
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch {
            a.tier.collect {
                if (it == Tier.Discarded) {
                    looks++
                    window.isSeen = false
                    window.isSeen = true
                }
            }
        }
        world.pageOf(a)!!.events.died()
        assertEquals(1, looks)
        assertNull(world.pageOf(a))
        world.frameEnds()
        assertEquals("https://a.example/" to false, world.pageOf(a)?.address to a.hasDied.value)
        scope.cancel()
    }

    /** The file was late, and says what the page was that ended. */
    @Test fun aFileThatComesBeforeTheFrameIsOverMayKnowBetter() {
        val a = pool.makeTab(address = "https://a.example/", title = "a", isAwaited = true)
        window.show(listOf(a))
        a.waitsNoLonger()
        repeat(FixedChoices.crashReloadLimit) { world.ends(a) }
        world.pageOf(a)!!.events.died()
        val _ = a.comesBack(TabRestorationState("https://a.example/", "a", entries = listOf(PageEntry("https://a.example/", "a", PageEntry.Kind.Form)), current = 0))
        world.frameEnds()
        assertEquals(Triple(null, false, true), Triple(world.pageOf(a), a.hasDied.value, a.state.value.isExpired))
    }

    @Test fun onePageThatEndsTakesNothingFromAnother() {
        val (a, b) = listOf("a", "b").map(world::tab)
        window.show(listOf(a, b))
        repeat(FixedChoices.crashReloadLimit + 1) { world.ends(a) }
        world.ends(b)
        assertEquals(listOf(true, false), listOf(a, b).map { it.hasDied.value })
    }

    /** Also by the system, and the load at the return counts as any other. */
    @Test fun oneThatEndedUnseenLoadsAtTheReframe() {
        val a = world.tab("a")
        window.show(listOf(a))
        repeat(FixedChoices.crashReloadLimit) {
            window.isSeen = false
            world.ends(a)
            assertEquals(null to false, world.pageOf(a) to a.hasDied.value, "nobody sees it")
            window.isSeen = true
            assertEquals("https://a.example/", world.pageOf(a)?.address)
        }
        window.isSeen = false
        world.ends(a)
        assertEquals(false, a.hasDied.value)
        window.isSeen = true
        assertEquals(null to true, world.pageOf(a) to a.hasDied.value)
    }

    /** A turned phone makes its window anew. */
    @Test fun theNextWindowLoadsIt() {
        val a = world.tab("a")
        window.show(listOf(a))
        window.isSeen = false
        world.ends(a)
        window.leave()
        val next = pool.window(FakeWindow("B", world.engine.said))
        next.show(listOf(a))
        assertNull(world.pageOf(a))
        next.isSeen = true
        assertEquals("https://a.example/", world.pageOf(a)?.address)
    }

    /** As iOS reloads it: the page that was there, and before the first page what was asked for. */
    @Test fun aLoadOnItsWayComesAgainOnlyWhereThereWasNoPage() {
        val a = world.tab("a")
        window.show(listOf(a))
        a.load("https://next.example/")
        world.ends(a)
        assertEquals("https://next.example/", world.pageOf(a)?.address)
        world.pageOf(a)!!.comes()
        a.load("https://other.example/")
        world.ends(a)
        assertEquals("https://next.example/", world.pageOf(a)?.address)
    }

    @Test fun theNextWishOfThePersonComesAlone() {
        val a = world.tab("a")
        window.show(listOf(a))
        world.pageOf(a)!!.events.died()
        a.load("https://third.example/")
        val made = world.engine.pages.size
        world.frameEnds()
        assertEquals(made to "https://third.example/", world.engine.pages.size to world.pageOf(a)?.address, "one load, and the person's")
    }

    @Test fun aClosedTabComesNoMore() {
        val a = world.tab("a")
        window.show(listOf(a))
        world.pageOf(a)!!.events.died()
        pool.close(a)
        world.frameEnds()
        assertEquals(1, world.engine.pages.size)
    }

    /** An empty window of a page has no address to load. */
    @Test fun aWindowWithoutAnAddressIsEmptyAgainAfterReload() {
        val a = pool.makeTab()
        window.show(listOf(a))
        repeat(FixedChoices.crashReloadLimit + 1) { world.ends(a) }
        assertTrue(a.hasDied.value)
        a.reload()
        assertEquals(false, a.hasDied.value)
        assertEquals(null, world.pageOf(a)!!.address)
    }

    /** Before its frame is over too, and when the address is one that no page has. */
    @Test fun reloadOfAnEmptyWindowCountsNothing() {
        for (address in listOf(null, "file:///x")) {
            val a = pool.makeTab(address = address)
            window.show(listOf(a))
            repeat(FixedChoices.crashReloadLimit) { world.ends(a) }
            world.pageOf(a)!!.events.died()
            a.reload()
            world.frameEnds()
            assertEquals(true to false, (world.pageOf(a) != null) to a.hasDied.value, "$address")
            world.ends(a)
            assertTrue(a.hasDied.value, "$address")
            a.reload()
            assertEquals(true to false, (world.pageOf(a) != null) to a.hasDied.value, "$address, from the message")
        }
    }

    /** The menu of Back was open as the page ended. */
    @Test fun aRowOfTheListThatWentWithItsPageStillLeadsThere() {
        for (ends in 1..FixedChoices.crashReloadLimit + 1) {
            val a = world.tab("a")
            window.show(listOf(a))
            world.pageOf(a)!!.run { comes(); goesTo("https://b.example/"); comes() }
            val row = a.historySteps(forward = false).single()
            repeat(ends) { world.ends(a) }
            a.go(row)
            assertEquals("https://a.example/" to false, world.pageOf(a)?.address to a.hasDied.value, "$ends")
        }
    }

    /** The list went on meanwhile, and a page of the same address came into the row's place. */
    @Test fun aRowNeverLeadsToAnotherPageOfItsAddress() {
        val a = world.tab("a")
        window.show(listOf(a))
        world.pageOf(a)!!.run { comes(); goesTo("https://b.example/") }
        val row = a.historySteps(forward = false).single()
        world.pageOf(a)!!.run { goesTo("https://a.example/"); goesTo("https://c.example/") }
        world.ends(a)
        a.go(row)
        assertEquals("https://c.example/", world.pageOf(a)?.address)
    }

    /** The file came too late even for the message. */
    @Test fun aFileThatComesAfterTheMessageMayKnowBetter() {
        val a = pool.makeTab(address = "https://a.example/", title = "a", isAwaited = true)
        window.show(listOf(a))
        a.waitsNoLonger()
        repeat(FixedChoices.crashReloadLimit + 1) { world.ends(a) }
        assertTrue(a.hasDied.value)
        val _ = a.comesBack(TabRestorationState("https://a.example/", "a", entries = listOf(PageEntry("https://a.example/", "a", PageEntry.Kind.Form)), current = 0))
        assertEquals(Triple(null, false, true), Triple(world.pageOf(a), a.hasDied.value, a.state.value.isExpired))
    }

    /** Who hears that the first one stopped does something to the second, which the same frame would bring. */
    private fun whenTheFirstStops(act: (EngineTab, WindowEngines) -> Unit, check: (EngineTab, EngineTab, WindowEngines) -> Unit) {
        val (a, b) = listOf("a", "b").map(world::tab)
        val other = pool.window(FakeWindow("B", world.engine.said)).also { it.isSeen = true }
        window.show(listOf(a))
        other.show(listOf(b))
        repeat(FixedChoices.crashReloadLimit) { world.ends(a) }
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { a.hasDied.collect { if (it) act(b, other) } }
        check(a, b, other)
        scope.cancel()
    }

    @Test fun oneThatEndsWhileAnotherIsSaidToHaveStoppedWaitsForItsOwnFrame() {
        whenTheFirstStops({ b, _ -> world.pageOf(b)!!.events.died() }) { a, b, _ ->
            world.ends(a)
            assertNull(world.pageOf(b))
            world.frameEnds()
            assertEquals("https://b.example/", world.pageOf(b)?.address)
        }
    }

    @Test fun oneThatIsHiddenWhileAnotherIsSaidToHaveStoppedComesAtTheReturn() {
        whenTheFirstStops({ _, other -> other.isSeen = false }) { a, b, other ->
            listOf(a, b).map { world.pageOf(it)!! }.forEach { it.events.died() }
            world.frameEnds()
            assertNull(world.pageOf(b), "nobody sees it")
            // None of its two was used up for that.
            other.isSeen = true
            world.ends(b)
            assertEquals("https://b.example/" to false, world.pageOf(b)?.address to b.hasDied.value)
            world.ends(b)
            assertTrue(b.hasDied.value)
        }
    }

    /** Two pages come again in one go, and who hears of the first asks for the second. */
    @Test fun whoHearsOfOneThatStoppedMayLoadTheOther() {
        val (a, b) = listOf("a", "b").map(world::tab)
        window.show(listOf(a, b))
        repeat(FixedChoices.crashReloadLimit) { listOf(a, b).forEach(world::ends) }
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { a.hasDied.collect { if (it) b.load("https://third.example/") } }
        listOf(a, b).map { world.pageOf(it)!! }.forEach { it.events.died() }
        world.frameEnds()
        assertEquals("https://third.example/" to false, world.pageOf(b)?.address to b.hasDied.value)
        scope.cancel()
    }

    // --- Every order ---

    private enum class Event {
        /** The process of the regular pages ends, and a frame later. */
        Ends,
        /** The same, and the frame is not over. */
        EndsNow, EndsPrivate, FrameEnds, Window, Tab, Reload, Stop, Form, Time
    }

    /** What the rules say of one tab. */
    private class Model(val tab: EngineTab) {
        var hasView = false
        var isForm = false
        var hasDied = false
        var isFallen = false
        val loads = mutableListOf<Duration>()
    }

    /** Short ones behind beginnings in which the pages have used up what they have. */
    @Test fun inEveryOrderATabIsWhereTheRulesSay() {
        pool.end()
        var played = 0
        fun orders(first: List<Event>, events: List<Event>) {
            played++
            play(first + events)
            if (events.size < 4) Event.entries.forEach { orders(first, events + it) }
        }
        orders(emptyList(), emptyList())
        orders(listOf(Event.Ends, Event.Ends, Event.EndsPrivate, Event.EndsPrivate), emptyList())
        println("all orders of 4 events, $played in all")
    }

    private fun play(events: List<Event>) {
        val world = World()
        try {
            val private = world.pool.window(FakeWindow("P", world.engine.said)).also { it.isSeen = true }
            val (a, b) = listOf("a", "b").map { Model(world.tab(it)) }
            val p = Model(world.tab("p", isPrivate = true))
            val all = listOf(a, b, p)
            var shown = a
            var isSeen = true
            var now = Duration.ZERO
            fun isShown(it: Model) = it === p || it === shown
            fun opens(it: Model) { if (!it.hasView && !it.hasDied && !it.isFallen && !it.isForm) it.hasView = true }
            var isTelling = false
            fun comesAgain() = all.filter { !isTelling }.filter { it.isFallen && isShown(it) && (it === p || isSeen) }.forEach {
                it.isFallen = false
                it.loads.removeAll { at -> now - at >= FixedChoices.crashWindow }
                if (it.loads.size == FixedChoices.crashReloadLimit) it.hasDied = true else it.loads += now
                opens(it)
            }
            fun ends(which: List<Model>) = which.filter { it.hasView }.forEach {
                it.hasView = false
                it.isFallen = isShown(it) && !it.isForm
                isTelling = isTelling || isShown(it)
                world.pageOf(it.tab)!!.events.died()
            }
            fun frame() {
                isTelling = false
                comesAgain()
                world.frameEnds()
            }
            world.window.show(listOf(a.tab))
            private.show(listOf(p.tab))
            opens(a)
            opens(p)
            for ((at, event) in events.withIndex()) {
                when (event) {
                    Event.Ends -> { ends(listOf(a, b)); frame() }
                    Event.EndsNow -> ends(listOf(a, b))
                    Event.EndsPrivate -> { ends(listOf(p)); frame() }
                    Event.FrameEnds -> frame()
                    Event.Window -> {
                        isSeen = !isSeen
                        comesAgain()
                        world.window.isSeen = isSeen
                    }
                    Event.Tab -> {
                        shown = if (shown === a) b else a
                        comesAgain()
                        opens(shown)
                        world.window.show(listOf(shown.tab))
                    }
                    Event.Reload -> {
                        shown.hasDied = false
                        shown.isFallen = false
                        opens(shown)
                        shown.tab.reload()
                    }
                    Event.Stop -> shown.tab.stop()
                    Event.Form -> if (shown.hasView) {
                        shown.isForm = true
                        world.pageOf(shown.tab)!!.run { comes(); goesTo("https://form.example/", isForm = true) }
                    }
                    Event.Time -> {
                        now += FixedChoices.crashWindow
                        world.clock += FixedChoices.crashWindow
                    }
                }
                for (one in all) assertEquals(
                    Triple(one.hasView, one.hasDied, isShown(one) && one.isForm && !one.hasView),
                    Triple(world.pageOf(one.tab) != null, one.tab.hasDied.value, isShown(one) && one.tab.state.value.isExpired),
                ) { "${one.tab.state.value.title} after ${events.take(at + 1)}" }
            }
        } finally { world.pool.end() }
    }
}

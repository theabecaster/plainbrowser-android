package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.PageTrackers
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.ScrollPlace
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.engineStartLimit
import com.plainbrowser.core.browsercore.privateTidyLimit
import com.plainbrowser.core.browsercore.privateTidyTurn
import com.plainbrowser.core.browsercore.profileTidyDelay
import com.plainbrowser.core.browsercore.profileTidyRest
import com.plainbrowser.core.browsercore.rewarmRetry
import com.plainbrowser.engine.web.scripts.ScriptView
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

class EnginePoolTests {
    private val engine = FakeEngine()
    private val time = FakeTime()
    private val shell = FakeShell()
    private var pool = EnginePool(engine, time, shell, FakeProfiles().gate)
    private val parent = FakeWindow("A", engine.said)
    private val window by lazy { pool.window(parent).also { it.isSeen = true } }
    /** A window has pages of one mode. */
    private val ofPrivate by lazy { pool.window(FakeWindow("P", engine.said)).also { it.isSeen = true } }

    @AfterEach fun end() = pool.end()

    private fun start() {
        pool.prepare()
        engine.isThere()
    }

    private fun tab(name: String) = pool.makeTab(address = "https://$name.example/", title = name)
    private fun tabs(vararg names: String) = names.map { tab(it) }
    private fun show(vararg tabs: EngineTab?, on: WindowEngines = if (tabs.any { it?.isPrivate == true }) ofPrivate else window) = on.show(tabs.toList())

    /** The pages in the order of their making: a tab's is that of its first showing, as long as no view was made ahead. */
    private fun page(number: Int) = engine.pages[number]

    // --- The private session ---

    private val profiles = FakeProfiles()
    private fun privately() { pool.end(); pool = EnginePool(engine, time, FakeShell(), profiles.gate); start() }
    private fun privateTab(name: String?) = pool.makeTab(address = name?.let { "https://$it.example/" }, isPrivate = true)

    @Test fun allPrivateTabsOfAllWindowsShareOneProfile() {
        privately()
        val second = pool.window(FakeWindow("B", engine.said)).also { it.isSeen = true }
        show(privateTab("a"))
        show(privateTab("b"), on = second)
        show(tab("c"))
        val name = profiles.sessions.single()
        assertEquals(listOf(name, name).map { "$it, with its scripts" }, engine.profiles.take(2))
        assertEquals(engine.profiles[2], profiles.names().single { it.startsWith("regular.") })
        assertTrue(name in profiles.wiped, "emptied before its first page")
    }

    @Test fun withoutAPrivateTabOnScreenThereIsNoSession() {
        privately()
        privateTab("a")
        show(tab("b"))
        pool.warmUp()
        assertEquals(emptyList<String>(), profiles.sessions)
    }

    @Test fun noViewIsMadeAheadForAPrivateTab() {
        privately()
        window
        pool.warmUp()
        show(privateTab("a"))
        assertEquals(2, engine.pages.size, "the one made ahead stays for a regular tab")
        assertNull(engine.pages[0].address)
        assertEquals("https://a.example/", engine.pages[1].address)
    }

    /** What was asked for meanwhile comes once the profile is there, and regular tabs do not wait for it. */
    @Test fun aPrivateTabWaitsForItsProfileAlone() {
        privately()
        val (a, b) = listOf(privateTab("a"), privateTab(null))
        profiles.wiping = CompletableDeferred()
        show(a)
        b.load("https://b.example/")
        tab("c").load("https://c.example/")
        assertEquals(listOf("https://c.example/"), engine.pages.map { it.address })
        assertTrue(b.state.value.isLoading)
        profiles.wiping.complete(Unit)
        assertEquals(setOf("https://a.example/", "https://b.example/", "https://c.example/"), engine.pages.map { it.address }.toSet())
    }

    @Test fun theEndClosesItsViewsAndThenEmptiesTheProfile() {
        privately()
        val a = privateTab("a")
        show(a)
        pool.auxiliaryView(AuxiliarySlot(), ScriptView.READER, isPrivate = true)
        val name = profiles.sessions.single()
        profiles.wiped.clear()
        var openAtTheWipe = -1
        profiles.whenWiped = { openAtTheWipe = engine.pages.count { !it.isClosed } + engine.auxiliaries.count { !it.isClosed } }
        val c = privateTab("c")
        show(c)
        show(tab("b"))
        pool.close(c)
        assertEquals(emptyList<String>(), profiles.wiped, "the pool does not know the tabs that have no page yet")
        assertEquals(2, engine.pages.count { !it.isClosed }, "a is hidden and still open")
        pool.endPrivateSession()
        assertEquals(listOf(name) to 1, profiles.wiped to openAtTheWipe)
        pool.endPrivateSession()
        assertEquals(1, profiles.wiped.size)
    }

    /** A private file waits for its turn while the last private tab closes. */
    @Test fun afterTheEndNobodyAsksTheProfilesCookies() {
        privately()
        val asked = mutableListOf<String>()
        val (old, regular) = listOf(privateTab("a"), tab("b"))
        show(old)
        show(regular)
        val ways = listOf(old, regular).map { pool.cookiesOf(it) { address, _ -> address.also(asked::add) } }
        assertEquals(listOf("1", "1"), ways.map { it.of("1", Asker.ItsSite) })
        pool.endPrivateSession()
        assertEquals(listOf(null, "2"), ways.map { it.of("2", Asker.ItsSite) })
        assertEquals(listOf("1", "1", "2"), asked)
        val next = privateTab("c")
        show(next)
        assertEquals("3", pool.cookiesOf(next) { address, _ -> address }.of("3", Asker.ItsSite))
    }

    /** The profile is emptied after the last one that reads it. */
    @Test fun theWipeWaitsForWhoeverReadsCookies() {
        privately()
        val a = privateTab("a")
        show(a)
        profiles.wiped.clear()
        val (inside, goesOn) = List(2) { CountDownLatch(1) }
        val reader = thread { val _ = pool.cookiesOf(a) { _, _ -> inside.countDown(); goesOn.await(); null }.of("1", Asker.ItsSite) }
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        show(null)
        pool.endPrivateSession()
        assertEquals(emptyList<String>(), profiles.wiped)
        goesOn.countDown()
        reader.join()
        assertEquals(1, profiles.wiped.size)
    }

    /** The reader over a private page fades out: until it is gone it can still write. */
    @Test fun theWipeWaitsForAViewThatFadesOut() {
        privately()
        show(privateTab("a"))
        val slots = List(2) { AuxiliarySlot() }
        slots.forEach { pool.auxiliaryView(it, ScriptView.READER, isPrivate = true) }
        val views = engine.auxiliaries.takeLast(2).onEach { it.isOnScreen = true }
        assertEquals(listOf(true, true), views.map { it.isPrivate })
        profiles.wiped.clear()
        // One was closed before the session ended.
        pool.release(slots[0])
        show(null)
        pool.endPrivateSession()
        assertEquals(emptyList<String>(), profiles.wiped)
        views[0].goes()
        assertEquals(emptyList<String>(), profiles.wiped)
        show(privateTab("b"))
        val next = profiles.wiped.toList()
        views[1].goes()
        assertEquals(1 to 1, next.size to (profiles.wiped - next.toSet()).size, "the next session does not wait, and the one before is emptied")
    }

    @Test fun theNextSessionHasAnotherProfileAlsoWhileTheWipeRuns() {
        privately()
        show(privateTab("a"))
        val before = profiles.sessions.single()
        val held = CompletableDeferred<Unit>()
        profiles.wiping = held
        show(null)
        pool.endPrivateSession()
        profiles.wiping = CompletableDeferred(Unit)
        show(privateTab("b"))
        assertEquals(2, profiles.sessions.size)
        assertTrue(engine.profiles.last().startsWith((profiles.sessions - before).single()))
        held.complete(Unit)
        assertFalse(engine.pages.last().isClosed)
    }

    /** The person closes the tab before its profile is there. It comes all the same, is emptied and shows nothing. */
    @Test fun aSessionThatEndsBeforeItsProfileIsThereLeavesNothing() {
        privately()
        val a = privateTab("a")
        val held = CompletableDeferred<Unit>().also { profiles.wiping = it }
        show(a)
        show(null)
        pool.close(a)
        pool.endPrivateSession()
        val b = privateTab("b")
        show(b)
        profiles.wiping = CompletableDeferred(Unit)
        held.complete(Unit)
        val (first, second) = profiles.sessions
        assertEquals(2, profiles.wiped.count { it == first }, "before its use, and at its end")
        assertEquals(listOf("$second, with its scripts"), engine.profiles)
    }

    /** Never a used profile, and never a regular one. */
    @Test fun withoutAProfileAPrivateTabStaysEmptyAndTheOthersGoOn() {
        privately()
        profiles.wipesWork = false
        val a = privateTab("a")
        show(a)
        a.load("https://b.example/")
        assertTrue(pool.hasNoPrivateProfile.value)
        assertFalse(a.state.value.isLoading)
        assertEquals("https://b.example/", a.state.value.address, "the field keeps it")
        assertTrue(pool.needsNewStart)
        assertEquals(0, engine.pages.size)
        assertNull(pool.trouble.value)
        show(tab("c"))
        assertEquals(1, engine.pages.size)
        profiles.wipesWork = true
        pool.close(a)
        pool.endPrivateSession()
        assertFalse(pool.hasNoPrivateProfile.value)
        assertTrue(pool.needsNewStart, "the person was told to close Plain")
        show(privateTab("d"))
        assertEquals(2, engine.pages.size, "a new session tries again")
        assertFalse(pool.needsNewStart)
        assertTrue(runBlocking { pool.write() })
        assertEquals(listOf(engine.profiles.first().substringBefore(",")), profiles.written, "no private one")
        profiles.writing = CompletableDeferred()
        assertFalse(runBlocking { pool.write() }, "the engine did not answer in time")
    }

    /** What is to be forgotten goes before anything of the engine is touched. */
    @Test fun theEngineStartsOnceTheSitesAreForgotten() {
        pool.end()
        val lost = FakeProfiles()
        val held = CompletableDeferred<Unit>()
        lost.whenItForgets = { held.await() }
        val before = engine.asked
        pool = EnginePool(engine, time, FakeShell(), lost.gate)
        pool.prepare()
        assertEquals(1, lost.forgets)
        assertEquals(before, engine.asked)
        held.complete(Unit)
        assertEquals(before + 1, engine.asked)
    }

    @Test fun aWindowOfAPrivatePageIsPrivate() {
        pool.end()
        lateinit var child: EngineTab
        val shell = object : TabShell by FakeShell() {
            override fun opened(tab: EngineTab, from: EngineTab) = true.also { child = tab }
        }
        pool = EnginePool(engine, time, shell, profiles.gate)
        start()
        show(privateTab("a"))
        page(0).comes()
        page(0).events.tapped()
        assertTrue(page(0).events.opensWindow() != null)
        assertTrue(child.isPrivate)
        assertEquals(engine.profiles[0], engine.profiles[1])
    }

    @Test fun aQuestionThatWaitsEndsWithTheSession() {
        privately()
        show(privateTab("a"))
        page(0).comes()
        val answers = mutableListOf<Boolean>()
        page(0).events.asks(PageQuestion.Confirms("a.example", "Stay?")) { answers += it }
        pool.endPrivateSession()
        assertEquals(listOf(false), answers)
    }

    /** However many there are: none of them holds the main thread for as long as a frame, so they need no rest between them. */
    @Test fun manyOldPrivateProfilesGoTogether() {
        pool.end()
        val before = FakeProfiles(List(50) { "private-0123456789abcdef-$it" } + listOf("regular-search.4.1", "regular-search.4.2"))
        pool = EnginePool(engine, time, FakeShell(), before.gate)
        window
        start()
        time.pass(FixedChoices.privateTidyLimit)
        assertEquals(0, before.sessions.size)
        assertEquals(3, before.names().size, "the others rest between two")
    }

    /** A private one that is not listed is reached step by step, and each step is emptied. The next begins as soon as the one before has its answer. */
    @Test fun aLostPrivateProfileIsReachedWithoutARest() {
        pool.end()
        val before = FakeProfiles(listOf("regular-search.4.1"), lost = setOf("private-0123456789abcdef-8"))
        pool = EnginePool(engine, time, FakeShell(), before.gate)
        window
        start()
        time.pass(7.seconds)
        assertEquals(emptyList<String>(), before.wiped)
        repeat(8) { round ->
            // The answer to one lets the next begin at once, and that one waits for its own.
            val held = before.wiping.takeIf { round > 0 }
            before.wiping = CompletableDeferred()
            held?.complete(Unit)
            time.pass(if (round == 0) 1.seconds else 200.milliseconds)
            assertEquals(round, before.wiped.size, "${before.wiped}")
        }
        assertEquals((2..7).map { "private-0123456789abcdef-$it" }, before.wiped.drop(1).take(6), "${before.wiped}")
        assertFalse("private-0123456789abcdef-8" in before.wiped)
        before.wiping.complete(Unit)
        time.pass(200.milliseconds)
        assertTrue("private-0123456789abcdef-8" in before.wiped, "${before.wiped}")
    }

    /** A page that draws without a pause may leave the main thread no idle turn at all. When each old private profile goes, from the engine's start on. */
    private fun timesOfOldPrivateOnes(idleAfter: Duration, movesFrom: Duration): List<Duration> {
        pool.end()
        val clock = TestTimeSource()
        val time = FakeTime()
        val engine = FakeEngine()
        val before = FakeProfiles(List(3) { "private-0123456789abcdef-$it" } + "regular-search.4.1")
        pool = EnginePool(engine, time, FakeShell(), before.gate, clock = clock)
        val window = pool.window(FakeWindow("A", engine.said)).also { it.isSeen = true }
        val since = clock.markNow()
        val times = mutableListOf<Duration>()
        before.whenDeleted = { times += since.elapsedNow() }
        pool.prepare()
        engine.isThere()
        time.busyFor = idleAfter
        while (since.elapsedNow() < 30.seconds) {
            clock += 10.milliseconds
            if (since.elapsedNow() > movesFrom) window.draws()
            time.pass(10.milliseconds)
        }
        assertTrue("regular-search.4.1" in before.names(), "what is not private waits for a still moment and an idle turn")
        assertEquals(1, time.waits, "each wait takes the other one with it")
        return times
    }

    @Test fun oldPrivateProfilesDoNotWaitForAnIdleTurn() {
        val limit = FixedChoices.privateTidyLimit
        val turn = FixedChoices.privateTidyTurn
        val late = List(3) { limit + turn * (it + 1) }
        assertEquals(late, timesOfOldPrivateOnes(idleAfter = 1.days, movesFrom = Duration.ZERO), "it always moves")
        assertEquals(late, timesOfOldPrivateOnes(idleAfter = 1.days, movesFrom = 6.seconds), "it was still when the wait began")
        assertEquals(late.map { it + turn }, timesOfOldPrivateOnes(idleAfter = 1.days, movesFrom = 1.days), "nothing moves, and the marks have the first turn")
        assertEquals(List(3) { limit + 50.milliseconds * (it + 1) }, timesOfOldPrivateOnes(idleAfter = 50.milliseconds, movesFrom = Duration.ZERO), "an idle turn comes first")
        assertEquals(late, timesOfOldPrivateOnes(idleAfter = turn, movesFrom = Duration.ZERO), "both come together")
    }

    /** In a page that moves without end nothing is quiet, and what is private goes all the same. */
    @Test fun oldPrivateProfilesDoNotWaitForLong() {
        pool.end()
        val clock = TestTimeSource()
        val old = List(3) { "private-0123456789abcdef-$it" }
        val before = FakeProfiles(old + "regular-search.4.1")
        pool = EnginePool(engine, time, FakeShell(), before.gate, clock = clock)
        start()
        window.hasFinger = true
        fun passes(seconds: Int) = repeat(seconds) { clock += 1.seconds; time.pass(1.seconds) }
        passes(9)
        assertEquals(3, before.sessions.size)
        passes(2)
        assertEquals(0, before.sessions.size)
        passes(30)
        assertTrue("regular-search.4.1" in before.names(), "that one has time")
    }

    /** Each begins only once the main thread is idle, also when they have waited for long enough. */
    @Test fun whatPressesTakesOneIdleTurnEach() {
        pool.end()
        val clock = TestTimeSource()
        val before = FakeProfiles(List(3) { "private-0123456789abcdef-$it" })
        pool = EnginePool(engine, time, FakeShell(), before.gate, clock = clock)
        start()
        window.hasFinger = true
        fun passes(some: Duration) { clock += some; time.pass(some) }
        passes(9.seconds)
        time.busyFor = 100.milliseconds
        passes(1.seconds)
        assertEquals(3, before.sessions.size, "it waits for the idle turn")
        val left = List(3) { passes(100.milliseconds); before.sessions.size }
        assertEquals(listOf(2, 1, 0), left)
    }

    /** The page began to move after the marks were written: the next look comes at the limit and not five seconds later. */
    @Test fun theNextLookIsNotLaterThanTheLimit() {
        pool.end()
        val clock = TestTimeSource()
        val before = FakeProfiles(listOf("private-0123456789abcdef-1"))
        pool = EnginePool(engine, time, FakeShell(), before.gate, clock = clock)
        window
        start()
        fun passes(seconds: Int) = repeat(seconds) { clock += 1.seconds; time.pass(1.seconds) }
        passes(6)
        window.hasFinger = true
        passes(3)
        assertEquals(1, before.sessions.size)
        passes(1)
        assertEquals(0, before.sessions.size)
    }

    // --- Beginning ---

    @Test fun thereIsOnePool() {
        assertThrows(IllegalStateException::class.java) { EnginePool(engine, time, FakeShell(), FakeProfiles().gate) }
    }

    @Test fun nothingIsMadeBeforeTheEngineIsThere() {
        val (a, b) = tabs("a", "b")
        assertDoesNotThrow("the names of the profiles are not known yet") {
            show(a)
            b.load("https://late.example/")
            pool.warmUp()
        }
        assertEquals(0, engine.pages.size)
        assertTrue(b.state.value.isLoading)
        start()
        assertEquals(listOf("https://a.example/", "https://late.example/"), engine.pages.map { it.address })
        assertEquals(listOf(Tier.Live, Tier.Hidden), listOf(a, b).map { it.tier.value })
    }

    /** No view of any kind before the marks are read: a warm one, a tab's or one that is no tab's. */
    @Test fun nothingIsMadeBeforeTheProfilesAreSettled() {
        pool.end()
        val profiles = FakeProfiles().apply { readings = CompletableDeferred() }
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        show(tab("a"))
        start()
        pool.warmUp()
        assertNull(pool.auxiliaryView(AuxiliarySlot(), ScriptView.READER))
        assertEquals(0, engine.pages.size)
        profiles.readings.complete(Unit)
        assertEquals(1, engine.pages.size)
        pool.warmUp()
        val name = profiles.names().single { !it.startsWith("regular-search.") }
        assertEquals(listOf(name, name), engine.profiles, "all in the person's own")
    }

    @Test fun aProfileThatCannotBeUsedGetsNoPage() {
        pool.end()
        pool = EnginePool(engine, time, FakeShell(), FakeProfiles().apply { wipesWork = false }.gate)
        show(tab("a"))
        start()
        assertEquals(EngineTrouble.DoesNotStart, pool.trouble.value)
        pool.warmUp()
        assertEquals(0, engine.pages.size)
    }

    /** One for each idle turn, and none while a page comes that somebody waits for. */
    @Test fun oldProfilesGoWhenNobodyWaits() {
        pool.end()
        val old = listOf("regular-search.4.1", "regular-search.4.2", "somebody's")
        val profiles = FakeProfiles(old)
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        show(tab("a"))
        start()
        time.pass(FixedChoices.profileTidyDelay * 3)
        assertEquals(old, old.filter { it in profiles.names() })
        page(0).events.changed(PageState("https://a.example/", "a"))
        time.pass(FixedChoices.profileTidyDelay * 3)
        assertEquals(listOf("somebody's"), old.filter { it in profiles.names() })
    }

    /** The marks have an idle turn of their own, and while the engine writes one, or a clear waits for its profile, none goes. */
    @Test fun noOldProfileGoesWhileTheGateIsBusy() {
        pool.end()
        val profiles = FakeProfiles(listOf("regular-search.4.1", "regular-search.4.2")).apply { writings = CompletableDeferred() }
        fun left() = profiles.names().count { "search" in it }
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        window
        start()
        time.pass(FixedChoices.profileTidyDelay * 5)
        assertEquals(2, left())
        profiles.writings.complete(Unit)
        assertEquals(1, profiles.marks.size)
        time.pass(FixedChoices.profileTidyDelay)
        assertEquals(1, left())
    }

    @Test fun theMarksHaveAnIdleTurnOfTheirOwn() {
        pool.end()
        val profiles = FakeProfiles(listOf("regular-search.4.1"))
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        window
        start()
        time.pass(FixedChoices.profileTidyDelay)
        assertEquals(1 to 2, profiles.marks.size to profiles.names().size)
        time.pass(FixedChoices.profileTidyRest)
        assertEquals(1, profiles.names().size)
    }

    /** The main thread is idle much later than it was asked to say so, and a finger has come meanwhile. */
    @Test fun noOldProfileGoesInAnIdleTurnThatComesLate() {
        pool.end()
        val profiles = FakeProfiles(listOf("regular-search.4.1"))
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        window
        start()
        time.pass(FixedChoices.profileTidyDelay)
        time.busyFor = 1.seconds
        time.pass(FixedChoices.profileTidyRest)
        window.hasFinger = true
        time.pass(20.seconds)
        assertEquals(2, profiles.names().size)
    }

    /** Between two of them a page begins to load, a movement begins, a finger comes. Each holds the next one back until it is over. */
    @Test fun eachOldProfileAsksAnew() {
        pool.end()
        val clock = TestTimeSource()
        val profiles = FakeProfiles(List(5) { "regular-search.4.$it" })
        fun left() = profiles.names().count { it.startsWith("regular-search.4.") }
        pool = EnginePool(engine, time, FakeShell(), profiles.gate, clock = clock)
        fun passes(wait: Duration) { clock += wait; time.pass(wait) }
        fun oneGoes() {
            val before = left()
            var seconds = 0
            while (left() == before && seconds++ < 20) passes(1.seconds)
            assertEquals(before - 1, left())
        }
        fun noneGoes(why: String) {
            val before = left()
            repeat(20) { passes(1.seconds) }
            assertEquals(before, left(), why)
        }
        show(tab("a"))
        start()
        fun loads(isLoading: Boolean) = page(0).events.changed(PageState("https://a.example/", "a", isLoading = isLoading))
        loads(false)
        oneGoes()
        loads(true)
        noneGoes("while a page comes")
        loads(false)
        oneGoes()
        repeat(40) {
            window.draws()
            passes(FixedChoices.profileTidyRest / 2)
        }
        assertEquals(3, left(), "while something moves")
        oneGoes()
        // It rests on the glass, and nothing is drawn.
        window.hasFinger = true
        noneGoes("under a finger")
        window.hasFinger = false
        oneGoes()
        // What an unseen window waits for holds nothing up.
        val other = pool.window(FakeWindow("B", engine.said))
        show(tab("b"), on = other)
        assertTrue(other.isAwaited)
        oneGoes()
    }

    /** Then nobody sees what holds the main thread, and nobody knows how long Plain still runs. */
    @Test fun oldProfilesGoAtOnceWhenPlainIsNotSeen() {
        pool.end()
        val profiles = FakeProfiles(List(5) { "regular-search.4.$it" })
        val clock = TestTimeSource()
        pool = EnginePool(engine, time, FakeShell(), profiles.gate, clock = clock)
        show(tab("a"))
        start()
        window.hasFinger = true
        window.isSeen = false
        assertFalse(window.hasFinger, "Android tells nothing more of a finger")
        clock += FixedChoices.profileTidyDelay
        time.pass(FixedChoices.profileTidyDelay)
        assertEquals(1, profiles.names().size)
    }

    /** The phone is turned: for a moment there is no window, and then the page is there again. */
    @Test fun oldProfilesStayWhileTheActivityIsMadeAnew() {
        for (isStopped in listOf(true, false)) {
            pool.end()
            val profiles = FakeProfiles(List(5) { "regular-search.4.$it" })
            val clock = TestTimeSource()
            pool = EnginePool(engine, time, FakeShell(), profiles.gate, clock = clock)
            fun passes(wait: Duration) { clock += wait; time.pass(wait) }
            val before = pool.window(FakeWindow("before", engine.said)).also { it.isSeen = true }
            start()
            passes(FixedChoices.profileTidyDelay - 1.seconds)
            if (isStopped) before.isSeen = false
            before.leave()
            passes(2.seconds)
            assertEquals(6, profiles.names().size, "stopped first: $isStopped")
            passes(20.seconds)
            assertEquals(1, profiles.names().size)
        }
    }

    /** It waits for the one that is going, and for no other. */
    @Test fun aWindowThatComesBackWaitsForOneOldProfileAtMost() {
        pool.end()
        val profiles = FakeProfiles(List(5) { "regular-search.4.$it" })
        val clock = TestTimeSource()
        pool = EnginePool(engine, time, FakeShell(), profiles.gate, clock = clock)
        start()
        window.isSeen = false
        profiles.whenDeleted = {
            window.isSeen = true
            window.draws()
        }
        clock += FixedChoices.profileTidyDelay
        time.pass(FixedChoices.profileTidyDelay)
        assertEquals(4, profiles.names().count { "search" in it })
    }

    /** The page has come long ago, but its picture has not. */
    @Test fun noOldProfileGoesWhileAPageIsUnderItsCover() {
        for (isCovered in listOf(false, true)) {
            pool.end()
            val profiles = FakeProfiles(listOf("regular-search.4.1"))
            pool = EnginePool(engine, time, FakeShell(), profiles.gate)
            val parent = FakeWindow("covered $isCovered", engine.said)
            val shown = pool.window(parent).also { it.isSeen = true }
            start()
            // The marks have the first idle turn, a deletion only the next. A cover goes by itself after a while, so it comes right before that.
            time.pass(FixedChoices.profileTidyDelay)
            time.pass(FixedChoices.profileTidyRest - 1.milliseconds)
            val tab = tab("a")
            show(tab, on = shown)
            val page = engine.pages.last().also { it.comes() }
            if (!isCovered) page.words.last()()
            assertEquals(false to isCovered, tab.state.value.isLoading to (parent.cover(tab) != null))
            time.pass(1.milliseconds)
            assertEquals(isCovered, "regular-search.4.1" in profiles.names(), "without a cover it has gone by now")
            if (isCovered) page.words.last()()
            time.pass(FixedChoices.profileTidyDelay * 2)
            assertFalse("regular-search.4.1" in profiles.names())
        }
    }

    /** One answer for whoever asks, and one that tidies up. */
    @Test fun whoAsksTwiceWaitsForTheSameEngine() {
        pool.end()
        val profiles = FakeProfiles(List(3) { "regular-search.4.$it" })
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        window
        val told = mutableListOf<Int>()
        pool.prepare { told += 1 }
        pool.prepare { told += 2 }
        assertEquals(1, engine.asked)
        engine.isThere()
        pool.prepare { told += 3 }
        assertEquals(listOf(1, 2, 3), told)
        time.pass(FixedChoices.profileTidyDelay + FixedChoices.profileTidyRest)
        assertEquals(2, profiles.names().count { "search" in it })
    }

    /** At the same rest, once in a start. */
    @Test fun aMarkThatTheEngineDroppedComesBack() {
        pool.end()
        val profiles = FakeProfiles()
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        start()
        val marks = profiles.marks.toMap()
        profiles.marks.clear()
        time.pass(FixedChoices.profileTidyDelay)
        assertEquals(marks, profiles.marks)
    }

    @Test fun aStopBeforeTheEngineIsThereLeavesTheTabAsItWas() {
        val empty = pool.makeTab()
        empty.load("https://late.example/")
        empty.stop()
        start()
        assertEquals(0, engine.pages.size)
        assertEquals(PageState(), empty.state.value)
    }

    @Test fun anEngineThatCannotBeUsedGetsNoPage() {
        show(tab("a"))
        pool.prepare()
        assertNull(pool.trouble.value)
        assertDoesNotThrow("nobody asks for a profile") {
            engine.isThere(EngineTrouble.DoesNotStart)
            pool.warmUp()
        }
        assertEquals(EngineTrouble.DoesNotStart, pool.trouble.value)
        assertEquals(0, engine.pages.size)
    }

    // --- An engine that does not answer ---

    @Test fun anEngineThatNeverAnswersIsToldOnceTheLimitIsOver() {
        show(tab("a"))
        pool.prepare()
        time.pass(FixedChoices.engineStartLimit - 1.seconds)
        assertNull(pool.trouble.value)
        time.pass(1.seconds)
        assertEquals(EngineTrouble.DoesNotStart, pool.trouble.value)
        assertEquals(0, time.waits, "nothing goes on counting")
    }

    /** The words go, the page comes, and so does what else was put off until the engine is there. */
    @Test fun anAnswerThatComesLateCounts() {
        val a = tab("a")
        show(a)
        var isReady = false
        pool.prepare { isReady = true }
        time.pass(FixedChoices.engineStartLimit)
        a.load("https://asked-meanwhile.example/")
        assertTrue(a.state.value.isLoading)
        engine.isThere()
        assertNull(pool.trouble.value)
        assertTrue(isReady)
        assertEquals(listOf("https://asked-meanwhile.example/"), engine.pages.map { it.address })
    }

    @Test fun aLateAnswerCanBeAnotherTrouble() {
        val _ = window
        pool.prepare()
        time.pass(FixedChoices.engineStartLimit)
        engine.isThere(EngineTrouble.TooOld("somebody"))
        assertEquals(EngineTrouble.TooOld("somebody"), pool.trouble.value)
    }

    /** Android may stop a process that nobody sees, and the engine with it. */
    @Test fun onlyTheTimeInWhichPlainIsSeenCounts() {
        window.isSeen = false
        pool.prepare()
        time.pass(1.hours)
        assertNull(pool.trouble.value)
        window.isSeen = true
        time.pass(FixedChoices.engineStartLimit - 1.seconds)
        assertNull(pool.trouble.value)
        time.pass(1.seconds)
        assertEquals(EngineTrouble.DoesNotStart, pool.trouble.value)
    }

    /** The gate has a limit of its own. */
    @Test fun nobodyCountsOnceTheEngineHasAnswered() {
        pool.end()
        pool = EnginePool(engine, time, FakeShell(), FakeProfiles().apply { readings = CompletableDeferred() }.gate)
        show(tab("a"))
        pool.prepare()
        time.pass(3.seconds)
        engine.isThere()
        time.pass(1.hours)
        assertNull(pool.trouble.value)
    }

    // --- Visits ---

    private fun visitsOf(tab: EngineTab) = mutableListOf<String>().also { told ->
        tab.visits = object : TabVisits {
            override fun visited(address: String, title: String) { told += "$address [$title]" }
            override fun named(address: String, title: String) { told += "$address is now [$title]" }
            override fun stopped(trackers: StoppedTrackers) { told += "${trackers.trackers.keys} on ${trackers.host}" }
        }
    }

    private fun trackers(vararg all: String) = TrackersOfPage(PageTrackers(all.associateWith { setOf(it) }), PageOrigin.of("https://a.example/"))
    private fun stopped(vararg all: String) = StoppedTrackers(all.associateWith { Instant.fromEpochMilliseconds(0) }, "a.example")

    @Test fun theTrackersOfAPageAreTheTabsAndGoWithIt() {
        start()
        val (one, other) = tabs("one", "other")
        val told = visitsOf(one)
        show(one)
        one.load("https://a.example/")
        page(0).comes()
        page(0).events.trackers(trackers("t1.example"))
        page(0).events.stopped(stopped("t1.example"))
        assertEquals(1, one.trackers.value?.all?.count)
        show(other)
        pool.giveBackMemory()
        assertEquals(Tier.Discarded, one.tier.value)
        page(0).events.trackers(trackers("t1.example"))
        assertNull(one.trackers.value)
        page(0).events.stopped(stopped("t2.example"))
        assertEquals(listOf("[t1.example] on a.example", "[t2.example] on a.example"), told, "what was judged when the view had gone")
    }

    /** Nothing of a post's page is written down, but its menu can say what was stopped. */
    @Test fun thePageOfAPostTellsNoTracker() {
        start()
        val post = pool.makeTab(isListed = false)
        val told = visitsOf(post)
        show(post)
        post.load("https://post.example/")
        page(0).events.trackers(trackers("t1.example"))
        page(0).events.stopped(stopped("t1.example"))
        assertEquals(emptyList<String>(), told)
        assertEquals(1, post.trackers.value?.all?.count)
    }

    @Test fun thePageOfATabFromBeforeComesBackAndWhatIsAskedForIsNew() {
        start()
        val old = tab("old")
        show(old)
        assertTrue(page(0).wasReturn)
        old.load("https://b.example/")
        assertFalse(page(0).wasReturn)
        val new = pool.makeTab(address = "https://new.example/", isNew = true)
        show(new)
        assertFalse(page(1).wasReturn)
    }

    @Test fun aTabThatGaveItsViewBackHasHadItsVisitOnlyIfItsPageCame() {
        start()
        val (came, waits) = tabs("came", "waits")
        came.load("https://a.example/")
        page(0).events.visited("https://a.example/", "A")
        page(0).comes()
        waits.load("https://b.example/")
        page(1).comesToNothing()
        pool.giveBackMemory()
        assertEquals(listOf(Tier.Discarded, Tier.Discarded), listOf(came, waits).map { it.tier.value })
        came.reload()
        show(waits)
        assertEquals(listOf(true, false), engine.pages.drop(2).map { it.wasReturn })
    }

    @Test fun aPostIsNoVisitBeforeItsPageIsATab() {
        start()
        val post = pool.makeTab(isListed = false)
        val told = visitsOf(post)
        show(post)
        post.load("https://post.example/")
        page(0).events.visited("https://post.example/", "")
        page(0).events.named("https://post.example/", "Post")
        assertEquals(emptyList<String>(), told)
        repeat(2) { post.adopt() }
        page(0).events.named("https://post.example/", "The post")
        assertEquals(listOf("https://post.example/ [Post]", "https://post.example/ is now [The post]"), told)
    }

    @Test fun noTabLoadsAFileOfThePhone() {
        start()
        val a = tab("a")
        val before = a.state.value
        a.load("file:///data/x")
        assertEquals(before, a.state.value)
        show(a)
        a.load("content://com.example/x")
        assertEquals("https://a.example/", page(0).address)
        for (address in listOf("file:///data/x", "intent://x#Intent;end")) {
            show(pool.makeTab(address = address))
            assertNull(engine.pages.last().address)
            assertEquals(setOf(0), parent.covered, "paper over a view that stays empty")
        }
        a.load("intent://x#Intent;end")
        assertEquals("https://a.example/", page(0).address)
    }

    @Test fun otherProfilesAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { pool.makeTab(profile = UUID.randomUUID()) }
        pool.makeTab(profile = Profile.defaultID)
    }

    // --- The warm view ---

    @Test fun theFirstTabTakesTheWarmViewAndNeverShowsItsAddress() {
        start()
        window
        pool.warmUp()
        val a = tab("a")
        page(0).events.changed(PageState())
        show(a)
        page(0).events.changed(PageState())
        assertEquals("https://a.example/", a.state.value.address)
        assertEquals("a", a.state.value.title)
        assertEquals(1, engine.pages.size)
        assertEquals("https://a.example/", page(0).address)
    }

    /** Before it is told to load, a warm view may speak: the tab is on its way all the same. */
    @Test fun aWarmViewSaysNothingOfATabThatLoads() {
        start()
        window
        pool.warmUp()
        val a = pool.makeTab()
        val seen = mutableListOf<PageState>()
        page(0).whenItRests = {
            page(0).events.changed(PageState())
            seen += a.state.value
        }
        a.load("https://a.example/")
        assertEquals(listOf(PageState("https://a.example/", isLoading = true, isOnItsWay = true)), seen)
    }

    @Test fun anotherIsMadeASecondLater() {
        start()
        window
        pool.warmUp()
        show(tab("a"))
        time.pass(999.milliseconds)
        assertEquals(1, engine.pages.size)
        time.pass(1.milliseconds)
        assertEquals(2, engine.pages.size)
        assertEquals(1, pool.pageCount)
    }

    @Test fun itWaitsWhileSomethingMovesButNotForEver() {
        pool.end()
        val clock = TestTimeSource()
        pool = EnginePool(engine, time, FakeShell(), FakeProfiles().gate, clock = clock)
        start()
        window
        pool.warmUp()
        fun moves(frames: Int) = repeat(frames) {
            window.draws()
            clock += 10.milliseconds
            time.pass(10.milliseconds)
        }
        show(tab("a"))
        moves(300)
        assertEquals(1, engine.pages.size)
        moves(101)
        assertEquals(2, engine.pages.size)
        // And soon after it is over.
        show(tab("b"))
        moves(120)
        clock += FixedChoices.rewarmRetry * 2
        time.pass(FixedChoices.rewarmRetry * 2)
        assertEquals(3, engine.pages.size)
    }

    @Test fun noneIsMadeBehindAnotherAppOrAfterMemoryWasShort() {
        start()
        window
        pool.warmUp()
        show(tab("a"))
        window.isSeen = false
        time.pass(5.seconds)
        assertEquals(1, engine.pages.size)
        window.isSeen = true
        pool.warmUp()
        show(tab("b"))
        pool.giveBackMemory()
        time.pass(5.seconds)
        assertEquals(2, engine.pages.size)
    }

    @Test fun aTabWithoutAWarmViewIsFollowedByOneToo() {
        start()
        show(tab("a"))
        time.pass(1.seconds)
        assertEquals(2, engine.pages.size)
        pool.giveBackMemory()
        time.pass(5.seconds)
        assertEquals(2, engine.pages.size)
        show(tab("b"))
        time.pass(1.seconds)
        assertEquals(4, engine.pages.size)
    }

    @Test fun noneIsMadeWhileNobodySeesAWindow() {
        start()
        window.isSeen = false
        pool.warmUp()
        assertEquals(0, engine.pages.size)
    }

    // --- The way in and out ---

    @Test fun aNewPageComesUnderACoverUntilItIsDrawn() {
        start()
        show(tab("a"))
        assertEquals(setOf(0), parent.covered)
        page(0).comes()
        assertEquals(setOf(0), parent.covered)
        page(0).words.last()()
        assertEquals(emptySet<Int>(), parent.covered)
    }

    /** As the shell opens one from the address field: the tab is shown first, and hears its address after that. An empty view shows its own black or white. */
    @Test fun aTabThatIsShownBeforeItLoadsIsCoveredAllTheTime() {
        start()
        val new = pool.makeTab()
        show(new)
        assertEquals(0, parent.cover(new))
        new.load("https://a.example/")
        assertEquals(0, parent.cover(new))
        // Another address before the first page is there: the same cover.
        new.load("https://b.example/")
        assertEquals(0, parent.cover(new))
        assertEquals(0, parent.uncoverings)
        page(0).comes()
        assertEquals(0, parent.cover(new))
        page(0).words.last()()
        assertNull(parent.cover(new))
        // From page to page the view shows the old one until the new one is drawn.
        new.load("https://c.example/")
        assertNull(parent.cover(new))
    }

    /** One beside the tab on screen stands in the window already, unseen. */
    @Test fun aNeighbourThatIsShownBeforeItsPageIsThereHasACover() {
        start()
        val (a, b) = tabs("a", "b")
        window.neighbours = setOf(b.id)
        show(a)
        b.load("https://b.example/")
        assertSame(parent, page(1).parent)
        show(b)
        assertEquals(0, parent.cover(b))
        assertTrue(b in parent.coming, "a page is on its way: its picture may lie there")
        page(1).comes()
        page(1).words.last()()
        assertNull(parent.cover(b))
    }

    /** A load can go on for ever: the page of the tab that is back has its paper until it is drawn, and no longer. */
    @Test fun aPageThatWasNotDrawnBeforeItsTabLeftIsCoveredAgain() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes(isLoading = true)
        show(b)
        assertNull(parent.cover(a))
        show(a)
        time.pass(30.seconds)
        assertEquals(0, parent.cover(a), "it still loads, and nothing is drawn")
        page(0).words.last()()
        assertNull(parent.cover(a))
        show(b)
        show(a)
        assertNull(parent.cover(a), "it was drawn, and it stayed in the window")
    }

    @Test fun aPageThatWasNotDrawnBeforeItsTabLeftHasASecondOnceItsLoadIsOver() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes(isLoading = true)
        show(b)
        page(0).comes()
        show(a)
        time.pass(999.milliseconds)
        assertEquals(0, parent.cover(a))
        time.pass(1.milliseconds)
        assertNull(parent.cover(a))
    }

    /** It came behind another tab, beside it in the window or apart from it, and nobody saw it draw. */
    @Test fun aPageThatCameBehindAnotherTabIsCoveredUntilItIsDrawn() {
        start()
        for (isNeighbour in listOf(true, false)) for (isLoading in listOf(true, false)) {
            val name = "neighbour $isNeighbour, loading $isLoading"
            val (a, b) = tabs("a $name", "b $name")
            window.neighbours = if (isNeighbour) setOf(b.id) else emptySet()
            show(a)
            b.load("https://b.example/")
            val page = engine.pages.last()
            page.comes(isLoading = isLoading)
            time.pass(30.seconds)
            show(b)
            assertEquals(0, parent.cover(b), name)
            time.pass(if (isLoading) 30.seconds else 999.milliseconds)
            assertEquals(0, parent.cover(b), "$name: nothing is drawn")
            page.words.last()()
            assertNull(parent.cover(b), name)
        }
    }

    /**
     * What can happen to a tab and its page. [Window] and [Tab] are each a leaving or a return. [FailsOver] leaves the page before in the view, [FailsHere] puts the engine's
     * error page there, [FallsBack] too while the load goes on and nothing is told, [Empties] an empty document, and [Writes] fills that one. With [Jumps] another document is there and
     * nobody was told of a load.
     */
    private enum class Event { Asks, Reloads, Comes, IsLoaded, FailsOver, FailsHere, FallsBack, Jumps, Empties, Writes, Window, Tab, HalfTheTime, Draws }

    /** Where the page of a tab is that is not before the eyes: in its window, beside it, or in another one, from where it comes back into this. */
    private enum class Away { Kept, Neighbour, OtherWindow }

    /** What was before the first event: a view without a page, a page whose time counts, one that was seen, and one that has just come back. */
    private val beginnings = listOf(emptyList(), listOf(Event.IsLoaded, Event.HalfTheTime), listOf(Event.IsLoaded, Event.Draws), listOf(Event.IsLoaded, Event.Draws, Event.Tab, Event.Tab))

    private class Fault(val kind: String, what: String) : Exception(what)

    /**
     * Every order of a few events. A view that has drawn no page is never seen bare, and gets no key; the one exception is a page whose load did not fail, and that the
     * engine gave no word for in the whole time after it. No cover stays for ever, and a page that draws is shown at once. And each end of a wait is told once.
     */
    @Test fun inNoOrderOfEventsIsAnEmptyViewSeenOrAPageHiddenForEver() {
        // There is one pool in the process.
        pool.end()
        val faults = LinkedHashMap<String, String>()
        var played = 0
        fun plays(first: List<Event>, events: List<Event>, away: Away, endsLoading: Boolean): Boolean {
            played++
            return try { play(first, events, away, endsLoading) } catch (fault: Fault) { true.also { if (fault.kind !in faults) faults[fault.kind] = "${fault.message}, away $away" } }
        }
        for (away in Away.entries) for (first in beginnings) for (endsLoading in listOf(false, true)) orders(emptyList()) { plays(first, it, away, endsLoading) }
        // Longer ones that once went wrong.
        for (away in Away.entries) for (endsLoading in listOf(false, true)) {
            val _ = plays(emptyList(), listOf(Event.Asks, Event.IsLoaded, Event.HalfTheTime, Event.Window, Event.Window), away, endsLoading)
            val _ = plays(emptyList(), listOf(Event.Asks, Event.FailsHere, Event.IsLoaded, Event.FailsHere, Event.HalfTheTime), away, endsLoading)
        }
        println("all orders of $most events, $played in all")
        assertEquals(emptyMap<String, String>(), faults)
    }

    /** Behind the beginnings three find what four do, in a tenth of the time. */
    private val most = Integer.getInteger("plain.eventOrders", 3)

    /** Behind an order whose last event cannot happen there is none. */
    private fun orders(events: List<Event>, play: (List<Event>) -> Boolean) {
        if (play(events) && events.size < most) Event.entries.forEach { orders(events + it, play) }
    }

    /**
     * @return whether all of them can happen
     * @param endsLoading the last load goes on for ever, and its page draws; else it ends, and the engine says nothing
     */
    private fun play(first: List<Event>, events: List<Event>, away: Away, endsLoading: Boolean): Boolean {
        val engine = FakeEngine()
        val time = FakeTime()
        val pool = EnginePool(engine, time, FakeShell(), FakeProfiles().gate)
        pool.prepare()
        engine.isThere()
        val parent = FakeWindow("A", engine.said)
        val window = pool.window(parent).also { it.isSeen = true }
        val elsewhere = pool.window(FakeWindow("B", engine.said))
        val (tab, other) = List(2) { pool.makeTab(address = "https://page$it.example/", title = "") }
        if (away == Away.Neighbour) window.neighbours = setOf(tab.id, other.id)
        window.show(listOf(tab))
        val page = engine.pages.single()
        val done = mutableListOf<Event>()
        var isHere = true
        // Of the document that is in the view: one to look at, one that was drawn, or an empty one.
        var isGood = false
        var isDrawn = false
        var isEmpty = false
        var isLoading = true
        var quiet = 0

        fun holds(isTrue: Boolean, kind: String) { if (!isTrue) throw Fault("$kind at ${done.last()}", "after $done") }

        /** @param isTold who waits hears that nothing comes, though a cover stays */
        fun tells(isTold: Boolean = false, act: () -> Unit) {
            val before = parent.uncoverings(tab)
            val wasCovered = parent.cover(tab) != null
            act()
            val goes = wasCovered && parent.cover(tab) == null
            val times = parent.uncoverings(tab) - before
            holds(times == listOf(goes, isTold).count { it }, "told $times times")
        }

        /** Whatever document was asked for, the engine gives each word in its turn, and that of an older one first. */
        fun draws() {
            for (word in page.words.toList().also { page.words.clear() }) {
                val isOld = word.document != page.documents
                val was = parent.cover(tab) to parent.uncoverings(tab)
                if (isGood && !isOld) isDrawn = true
                tells { word() }
                holds(!isOld || was == parent.cover(tab) to parent.uncoverings(tab), "an old word counts")
                holds(isDrawn || parent.cover(tab) != null, "bare by an old word")
            }
            if (isGood || isDrawn) holds(parent.cover(tab) == null, "covered though it drew")
        }

        fun fails(isOverPage: Boolean) {
            val isWaited = isLoading || isGood || isDrawn
            val failed = PageState("https://bad.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotFound, isOverPage, number = 1))
            isGood = false
            if (!isOverPage) isDrawn = false
            isEmpty = isEmpty && isOverPage
            if (isLoading) {
                // The engine draws its own white before it says that the load is over.
                tells { page.tells(failed.copy(isLoading = true), isAnother = !isOverPage) }
                if (isHere && window.isSeen) draws()
            }
            tells(isTold = parent.cover(tab) != null && isWaited && !isDrawn) { page.tells(failed, isAnother = !isOverPage && !isLoading) }
            isLoading = false
        }

        /** @return whether it can happen now */
        fun does(event: Event): Boolean {
            when (event) {
                Event.Writes -> if (!isEmpty || isLoading) return false
                Event.FallsBack -> if (!isLoading) return false
                Event.Jumps -> if (!isGood || isLoading) return false
                Event.Draws -> if (!isHere || !window.isSeen || page.words.isEmpty()) return false
                else -> Unit
            }
            done += event
            if (event != Event.HalfTheTime && event != Event.Draws && (event != Event.IsLoaded || isLoading || !isGood)) quiet = 0
            when (event) {
                Event.Asks -> {
                    isLoading = true
                    tells { tab.load("https://next.example/") }
                }
                Event.Reloads -> {
                    isLoading = true
                    tells {
                        tab.reload()
                        page.setsOut()
                    }
                }
                Event.Comes, Event.IsLoaded -> {
                    isGood = true
                    isEmpty = false
                    isLoading = event == Event.Comes
                    tells { page.comes(isLoading = isLoading) }
                }
                Event.FailsOver -> fails(isOverPage = true)
                Event.FailsHere -> fails(isOverPage = false)
                Event.FallsBack -> {
                    isGood = false
                    isDrawn = false
                    isEmpty = false
                    tells { page.fallsBack() }
                }
                Event.Jumps -> tells { page.jumps() }
                Event.Empties -> {
                    val isWaited = isLoading || isGood || isDrawn
                    isGood = false
                    isDrawn = false
                    isEmpty = true
                    isLoading = false
                    tells(isTold = parent.cover(tab) != null && isWaited) { page.tells(PageState("about:blank", isEmpty = true), isAnother = true) }
                }
                Event.Writes -> {
                    isGood = true
                    isEmpty = false
                    tells { page.tells(PageState("about:blank"), isAnother = false) }
                }
                Event.Window -> tells { window.isSeen = !window.isSeen }
                Event.Tab -> {
                    isHere = !isHere
                    tells {
                        if (away == Away.OtherWindow) elsewhere.show(listOf(if (isHere) other else tab))
                        window.show(listOf(if (isHere) tab else other))
                    }
                }
                Event.HalfTheTime -> {
                    if (isGood && !isLoading && isHere && window.isSeen && ++quiet == 2) isDrawn = true
                    tells { time.pass(500.milliseconds) }
                }
                Event.Draws -> draws()
            }
            // Nothing is drawn unseen, and the engine loses the word that it owes.
            if (!isHere || !window.isSeen) page.words.clear()
            if (isHere && !isDrawn) {
                holds(parent.cover(tab) == 0, "bare")
                holds(!parent.givesKeys(tab), "keys for what nobody sees")
            }
            return true
        }
        try {
            for (event in first + events) if (!does(event)) return false
            if (!window.isSeen) does(Event.Window)
            if (!isHere) does(Event.Tab)
            (if (endsLoading) listOf(Event.Comes, Event.Draws) else listOf(Event.IsLoaded, Event.HalfTheTime, Event.HalfTheTime)).forEach(::does)
            holds(parent.cover(tab) == null, "covered for ever")
            return true
        } finally { pool.end() }
    }

    /** A page may put another empty document into a window that was written into. It is white, and nobody has seen it drawn. */
    @Test fun aWindowThatIsEmptyAgainLiesUnderPaperAgain() {
        start()
        val a = tab("a")
        show(a)
        val empty = PageState("about:blank", isEmpty = true)
        page(0).tells(empty, isAnother = true)
        page(0).tells(empty.copy(isEmpty = false), isAnother = false)
        page(0).words.last()()
        assertNull(parent.cover(a))
        page(0).tells(empty, isAnother = true)
        assertEquals(0, parent.cover(a))
        assertFalse(parent.givesKeys(a))
    }

    /** A try over https fails, its error page is in the view, and the page comes another way: one load, and the word of the page before is not its own. */
    @Test fun theErrorPageOfATryEndsTheWordBeforeIt() {
        start()
        val (a, b) = tabs("a", "b")
        show(a, b)
        a.load("https://good.example/")
        page(0).comes()
        b.load("https://good.example/")
        page(1).comes()
        page(1).words.last()()
        assertEquals(0 to null, parent.cover(a) to parent.cover(b), "one is not drawn, the other is")
        for ((at, tab) in listOf(a, b).withIndex()) {
            val page = page(at)
            tab.load("https://next.example/")
            val before = parent.uncoverings(tab)
            page.fallsBack()
            page.words.toList().forEach { it() }
            time.pass(30.seconds)
            assertEquals(at to before, parent.cover(tab) to parent.uncoverings(tab), "page $at")
            assertFalse(parent.givesKeys(tab))
            page.comes()
            page.words.last()()
            assertEquals(null to before + 1, parent.cover(tab) to parent.uncoverings(tab), "page $at: the one end of the one load")
        }
    }

    /** The page is back and has not drawn yet: its word comes after the engine's own error page took its place. */
    @Test fun theWordOfAPageThatLostItsPlaceShowsNothing() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).words.last()()
        tabs("b", "c", "d", "e", "f").forEach { show(it) }
        show(a)
        assertTrue(parent.givesKeys(a), "it was drawn")
        fun failure(isOverPage: Boolean) = PageState("https://bad.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotFound, isOverPage, number = 1))
        page(0).tells(failure(isOverPage = true), isAnother = false)
        val before = parent.uncoverings
        page(0).tells(failure(isOverPage = false).copy(isLoading = true), isAnother = true)
        page(0).words.toList().forEach { it() }
        assertEquals(0 to before, parent.cover(a) to parent.uncoverings)
        assertFalse(parent.givesKeys(a))
        repeat(2) { page(0).tells(failure(isOverPage = false), isAnother = false) }
        assertEquals(0 to before + 1, parent.cover(a) to parent.uncoverings, "who waits is told once, at the end of the load")
    }

    /** The engine's error page takes the place of the good one, and the words over it go before the next page is drawn. */
    @Test fun aLoadThatFailsAfterAGoodPageLiesUnderTheGroundUntilTheNextIsDrawn() {
        start()
        for (isOverPage in listOf(true, false)) for (isAway in listOf(true, false)) {
            val name = "over page $isOverPage, another tab meanwhile $isAway"
            val (tab, other) = tabs("a $name", "b $name")
            show(tab)
            tab.load("https://good.example/")
            val page = engine.pages.last()
            page.comes()
            page.words.last()()
            assertNull(parent.cover(tab), name)
            tab.load("https://bad.example/")
            if (isAway) show(other)
            page.events.changed(PageState("https://bad.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotFound, isOverPage, 1)))
            if (isAway) show(tab)
            if (isOverPage) {
                time.pass(1.seconds)
                assertNull(parent.cover(tab), "$name: the good page is still there")
                continue
            }
            time.pass(30.seconds)
            assertEquals(0, parent.cover(tab), name)
            tab.load("https://next.example/")
            page.setsOut()
            page.comes(isLoading = true)
            time.pass(30.seconds)
            assertEquals(0, parent.cover(tab), "$name: the next one is there, not drawn")
            page.words.last()()
            assertNull(parent.cover(tab), name)
        }
    }

    /** Both are drawn in the turn in which the window is back. */
    @Test fun twoCoversGoInTheSameTurn() {
        start()
        val (a, b) = tabs("a", "b")
        show(a, b)
        engine.pages.forEach { it.comes(isLoading = true) }
        window.isSeen = false
        engine.pages.forEach { it.isQuick = true }
        assertNull(runCatching { window.isSeen = true }.exceptionOrNull())
        assertEquals(emptySet<Int>(), parent.covered)
    }

    /** The page before is still in the view, so it is waited for, and it is not hidden when it has drawn. */
    @Test fun aPageThatIsBackIsShownThoughTheNextLoadFails() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).words.last()()
        assertNull(parent.cover(a))
        // So many that it leaves the window.
        tabs("b", "c", "d", "e", "f").forEach { show(it) }
        assertNull(page(0).parent)
        show(a)
        assertEquals(0, parent.cover(a))
        page(0).events.changed(PageState("https://a.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotFound, isOverPage = true, number = 1)))
        assertEquals(0, parent.cover(a), "it has not drawn yet")
        page(0).words.last()()
        assertNull(parent.cover(a))
    }

    @Test fun aNewPageIsNeverPutBack() {
        start()
        val a = tab("a")
        show(a)
        engine.heard()
        time.pass(30.seconds)
        assertEquals(setOf(0), parent.covered)
        assertEquals(0, page(0).words.size, "nobody asks an empty view whether it is drawn")
        page(0).comes()
        time.pass(1.seconds)
        assertEquals(emptySet<Int>(), parent.covered)
        assertEquals(listOf("page 0 draws again"), engine.heard())
    }

    /**
     * Nobody waits for a page that does not come: the bar shows no load, and the launch's picture is told to go. That was once the cover's end, but what lay below
     * was the empty view, black at night. So the paper stays until a page comes after all.
     */
    @Test fun aLoadThatCameToNothingLeavesPaperAndNoWait() {
        start()
        val ends = listOf<(EngineTab, FakePage) -> Unit>({ _, page -> page.comesToNothing() }, { tab, _ -> tab.stop() })
        ends.forEachIndexed { at, end ->
            val tab = pool.makeTab()
            show(tab)
            tab.load("https://file.example/")
            val page = engine.pages.last()
            assertTrue(tab.state.value.isLoading)
            val before = parent.uncoverings
            end(tab, page)
            assertFalse(tab.state.value.isLoading, "end $at")
            assertEquals(before + 1, parent.uncoverings, "who waits is told, end $at")
            assertEquals(0, parent.cover(tab), "end $at")
            assertFalse(tab in parent.coming, "no picture of a page that does not come, end $at")
            // What it says of itself later is no end of a load.
            page.comesToNothing()
            assertEquals(before + 1, parent.uncoverings, "end $at")
            tab.load("https://page.example/")
            page.comes()
            page.words.last()()
            assertNull(parent.cover(tab), "end $at")
        }
    }

    /** Under Plain's words lies the view's own white, and the next load takes the words away before its page is drawn. */
    @Test fun aFirstLoadThatFailedLeavesPaperForTheNextOne() {
        start()
        for (isOverPage in listOf(true, false)) for (leaves in listOf(false, true)) {
            val name = "over page $isOverPage, tab left $leaves"
            val tab = pool.makeTab()
            show(tab)
            tab.load("https://bad.example/")
            val page = engine.pages.last()
            val before = parent.uncoverings
            page.events.changed(PageState("https://bad.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotPrivate, isOverPage, 1)))
            assertEquals(before + 1, parent.uncoverings, "who waits is told, $name")
            assertEquals(0, parent.cover(tab), name)
            assertEquals(0, page.words.size, "$name: nobody asks an empty view whether it is drawn")
            if (leaves) {
                show(tab("other $name"))
                show(tab)
                assertEquals(0, parent.cover(tab), "$name: and back")
                assertEquals(0, page.words.size, "$name: and back")
            }
            tab.load("https://page.example/")
            page.events.changed(PageState("https://page.example/", isLoading = true, isOnItsWay = true))
            assertEquals(0, parent.cover(tab), name)
            page.comes(isLoading = true)
            time.pass(30.seconds)
            assertEquals(0, parent.cover(tab), "$name: it is there, and not drawn")
            page.words.last()()
            assertNull(parent.cover(tab), name)
        }
    }

    /** Try Again, and a way back to a page that was not drawn either: somebody waits for it, and hears when nothing comes again. */
    @Test fun aLoadThatBeginsByItselfAfterAFailedOneIsWaitedFor() {
        start()
        val ways = mapOf<String, (EngineTab) -> Unit>("again" to { it.reload() }, "from the origin" to { it.reloadFromOrigin() }, "back" to { it.goBack() })
        for ((name, way) in ways) {
            val tab = tab(name.replace(' ', '-'))
            show(tab)
            val page = engine.pages.last()
            page.comes(isLoading = true)
            tab.load("https://bad.example/")
            page.fails()
            engine.heard()
            way(tab)
            assertTrue(engine.heard().any { it.startsWith(page.name) }, name)
            val before = parent.uncoverings
            page.setsOut()
            assertTrue(window.isAwaited, name)
            page.fails()
            assertEquals(before + 1, parent.uncoverings, "$name: who waits is told")
            assertEquals(0, parent.cover(tab), name)
            assertFalse(window.isAwaited, name)
        }
    }

    /** It failed before anybody saw its tab: no cover was there that could say so. */
    @Test fun aFirstLoadThatFailedBehindAnotherTabComesUnderPaper() {
        start()
        val tab = pool.makeTab()
        tab.load("https://bad.example/")
        page(0).events.changed(PageState("https://bad.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotPrivate, isOverPage = true, number = 1)))
        show(tab)
        time.pass(30.seconds)
        assertEquals(0, parent.cover(tab))
        assertEquals(0, page(0).words.size, "nobody asks an empty view whether it is drawn")
    }

    /** What was to be seen before it failed is under the words, and nothing covers the next page. */
    @Test fun aLaterLoadThatFailedLeavesNoPaper() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).words.last()()
        page(0).events.changed(PageState("https://bad.example/", failure = PageFailure("https://bad.example/", LoadFailure.NotPrivate, isOverPage = true, number = 1)))
        a.load("https://page.example/")
        page(0).comes()
        assertNull(parent.cover(a))
    }

    @Test fun theCoverOfANewPageGoesWithItsView() {
        start()
        val ends = listOf<(EngineTab, FakePage) -> Unit>({ _, page -> page.events.died() }, { tab, _ -> pool.close(tab) })
        ends.forEachIndexed { at, end ->
            val tab = tab("t$at")
            show(tab)
            val page = engine.pages.last()
            assertEquals(setOf(0), parent.covered)
            // Its first word may be of nothing yet.
            page.events.changed(PageState(isLoading = true))
            assertEquals(setOf(0), parent.covered, "end $at")
            end(tab, page)
            assertEquals(emptySet<Int>(), parent.covered, "end $at")
            time.pass(5.seconds)
        }
    }

    /** It began to load behind another tab. */
    @Test fun oneThatIsShownBeforeItsPageIsThereWaitsForIt() {
        start()
        val a = pool.makeTab()
        a.load("https://a.example/")
        show(a)
        assertEquals(listOf(1, 0), listOf(parent.covered.size, page(0).words.size))
        page(0).comes()
        page(0).words.last()()
        assertEquals(emptySet<Int>(), parent.covered)
        val b = pool.makeTab()
        b.load("https://b.example/file.zip")
        show(b)
        val before = parent.uncoverings
        page(1).comesToNothing()
        assertEquals(before + 1, parent.uncoverings)
        assertEquals(0, parent.cover(b))
        val c = pool.makeTab()
        c.load("https://c.example/file.zip")
        page(2).comesToNothing()
        show(c)
        assertEquals(0, parent.cover(c))
    }

    @Test fun aCoverWaitsForItsWindowToBeSeen() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        window.isSeen = false
        engine.heard()
        time.pass(30.seconds)
        assertEquals(setOf(0), parent.covered)
        assertEquals(emptyList<String>(), engine.heard())
        val b = tab("b")
        show(b)
        page(1).comes()
        time.pass(30.seconds)
        assertEquals(setOf(0), parent.covered)
        window.isSeen = true
        time.pass(1.seconds)
        assertEquals(emptySet<Int>(), parent.covered)
    }

    @Test fun aPageWithoutAWordIsPutBackUnlessItIsInUse() {
        start()
        val act = listOf("page 0 draws again", "page 0 out of A", "page 0 into A, pane 0")
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).words.last()()
        fun comes(use: () -> Unit): List<String> {
            page(0).holdsKeys = false
            show(null)
            tabs("b", "c").forEach { show(it) }
            assertNull(page(0).parent)
            show(a)
            use()
            engine.heard()
            time.pass(1.seconds)
            assertNull(parent.cover(a))
            return engine.heard().filter { it.startsWith("page 0") }
        }
        assertEquals(act, comes {})
        assertEquals(act.take(1), comes { page(0).holdsKeys = true })
        // A finger ends at the cover, and the page knows nothing of it.
        assertEquals(act, comes { window.touched(0) })
    }

    /** Step by step what the probe `drawn` did, for which 60 of 60 returns came without an empty picture. */
    @Test fun theLastTabComesBackAsItWasMeasured() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes()
        page(0).words.last()()
        show(b)
        page(1).comes()
        page(1).words.last()()
        assertEquals(listOf("page 0 in A", "page 0 into A, pane 0", "page 0 stays drawn", "page 0 loads https://a.example/"), engine.heard().filter { "page 0" in it }.take(4))
        show(a)
        assertEquals(listOf("page 0 wakes", "page 0 Shown", "page 0 is drawn", "page 1 Invisible", "page 1 rests"), engine.heard())
        assertEquals(emptySet<Int>(), parent.covered)
        assertEquals(2, page(0).words.size, "its cover and its document asked, and nobody since")
    }

    @Test fun threeStayInTheWindowAndTheOthersLeaveIt() {
        start()
        val all = tabs("a", "b", "c", "d", "e", "f")
        window.neighbours = setOf(all[0].id, all[1].id)
        all.forEach { show(it) }
        assertEquals(listOf(5, 4, 1, 0), listOf(5, 4, 1, 0).filter { page(it) in parent.pages })
        assertEquals(4, parent.pages.size)
        for (number in 2..3) {
            assertNull(page(number).parent)
            assertTrue(page(number).isResting)
        }
        engine.heard()
        show(all[2])
        assertEquals(listOf("page 2 wakes", "page 2 Shown", "page 2 in A", "page 2 into A, pane 0", "page 2 stays drawn"), engine.heard().take(5))
        assertEquals(setOf(0), parent.covered)
    }

    /** The new page is under its cover before the old one goes, and the old one's going must not take it away. */
    @Test fun eachPageHasItsOwnCover() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes()
        show(b)
        page(1).comes()
        assertEquals(listOf(null, 0), listOf(a, b).map(parent::cover))
        page(0).words.last()()
        assertEquals(0, parent.cover(b))
        page(1).words.last()()
        assertEquals(emptySet<Int>(), parent.covered)
    }

    @Test fun aCoverGoesWithItsPageToTheOtherPane() {
        start()
        val (a, b) = tabs("a", "b")
        show(a, b)
        engine.pages.forEach {
            it.comes()
            it.words.last()()
        }
        tabs("c", "d", "e").let { (c, d, e) -> show(c, d); show(e) }
        assertNull(page(0).parent)
        show(a, b)
        page(1).words.last()()
        show(b, a)
        assertEquals(listOf(1, null), listOf(a, b).map(parent::cover))
        engine.heard()
        time.pass(1.seconds)
        assertEquals(listOf("page 0 draws again", "page 0 out of A", "page 0 into A, pane 1"), engine.heard())
        assertNull(parent.cover(a))
    }

    @Test fun aPhoneWithLittleMemoryKeepsNone() {
        pool.end()
        pool = EnginePool(engine, time, FakeShell(), FakeProfiles().gate, mostKept = 0)
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        show(b)
        assertEquals(listOf(page(1)), parent.pages)
        assertFalse(engine.said.any { "drawn" in it })
    }

    @Test fun twoPanesTradePlacesWithoutLeavingTheScreen() {
        start()
        val (a, b) = tabs("a", "b")
        show(a, b)
        engine.heard()
        show(b, a)
        assertEquals(listOf("page 0 to pane 1", "page 1 to pane 0"), engine.heard().sorted())
        show(null, a)
        assertEquals(listOf(Tier.Live, Tier.Hidden), listOf(a, b).map { it.tier.value })
        assertThrows(IllegalArgumentException::class.java) { show(a, a) }
    }

    /** Whether the page under it gets its keys goes along with a cover. */
    @Test fun aCoverThatGoesToTheOtherPaneIsTheSame() {
        start()
        val (a, b) = tabs("a", "b")
        show(a, b)
        show(b, a)
        assertEquals(listOf(1, false, 0, false), listOf(a, b).flatMap { listOf(parent.cover(it), parent.givesKeys(it)) })
    }

    @Test fun liveTabsComeBackAgainAndAgain() {
        start()
        val (a, b) = tabs("a", "b")
        repeat(20) { show(if (it % 2 == 0) a else b) }
        assertEquals(2, engine.pages.size)
        assertEquals(1, engine.said.count { it == "page 0 loads https://a.example/" })
    }

    // --- Tiers ---

    @Test fun tabsUsedLongestAgoGiveTheirViewBack() {
        start()
        val all = (0 until 10).map { tab("t$it") }
        all.forEach { show(it) }
        show(null)
        assertEquals(8, pool.pageCount)
        assertEquals(List(2) { Tier.Discarded } + List(8) { Tier.Hidden }, all.map { it.tier.value })
        assertTrue(page(0).isClosed && page(1).isClosed)
        assertEquals("t0", all[0].state.value.title)

        show(all[0], all[1])
        assertEquals(8, pool.pageCount)
        assertEquals("https://t0.example/", engine.pages[10].address)
        pool.giveBackMemory()
        assertEquals(2, pool.pageCount)
        assertEquals(listOf(Tier.Live, Tier.Live), all.take(2).map { it.tier.value })
    }

    @Test fun aBusyTabNeverGivesItsViewBack() {
        start()
        val all = (0 until 10).map { tab("t$it") }
        show(all[0])
        page(0).tells(PageUse(isCapturing = true))
        all.drop(1).forEach { show(it) }
        pool.giveBackMemory()
        assertEquals(listOf(Tier.Hidden, Tier.Discarded), all.take(2).map { it.tier.value })
        // Its last word counts for a while.
        page(0).tells()
        pool.giveBackMemory()
        assertEquals(Tier.Hidden, all[0].tier.value)
        time.pass(10.seconds)
        pool.giveBackMemory()
        assertEquals(Tier.Discarded, all[0].tier.value)
    }

    @Test fun aBackgroundTabLoadsWithoutBeingShown() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        b.load("https://other.example/")
        assertEquals("https://other.example/", page(1).address)
        assertEquals("https://other.example/", b.state.value.address)
        assertNull(page(1).parent)
        assertEquals(Tier.Hidden, b.tier.value)
    }

    @Test fun aClosedTabLeavesNothing() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        pool.close(a)
        assertTrue(page(0).isClosed)
        assertEquals(emptyList<EngineView>(), parent.pages)
        assertEquals(emptySet<Int>(), parent.covered)
        assertEquals(0, pool.pageCount)
        page(0).events.changed(PageState("https://late.example/"))
        page(0).words.last()()
        assertEquals("https://a.example/", a.state.value.address)
    }

    @Test fun aClosedTabIsClosedForGood() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        pool.close(a)
        engine.heard()
        a.load("https://late.example/")
        a.reload()
        a.stop()
        a.goBack()
        show(a)
        assertEquals(emptyList<String>(), engine.heard())
        assertEquals(listOf(0, 1), listOf(pool.pageCount, engine.pages.size))
        assertEquals("https://a.example/", a.state.value.address)
    }

    /** A form's page sends its form again only the way that [EngineTab.reload] does, and a tab without its page gets that first. */
    @Test fun aPullLoadsAPageAtItsTopButNoForm() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        engine.heard()
        a.reloadAtTop()
        assertEquals(listOf("page 0 reloads at its top"), engine.heard().filter { "reloads" in it })
        page(0).goesTo(address("b"), isForm = true)
        page(0).comes()
        engine.heard()
        a.reloadAtTop()
        assertEquals(listOf("page 0 reloads") to true, engine.heard().filter { "reloads" in it } to page(0).maySendForm)
        // No load comes of it: whoever waits for the end of one hears that.
        val told = mutableListOf<Boolean>()
        a.scrolls = object : PageScrolls {
            override fun scrolled(from: Int, offset: Int, height: Int, width: Int) {}
            override fun pulled(mayReload: Boolean?) {}
            override fun pullAnswered(mayReload: Boolean) {}
            override fun pageLeaves() {}
            override fun loads(isOn: Boolean) { told += isOn }
        }
        page(0).events.reloadsNothing()
        assertEquals(listOf(false), told)
        told.clear()
        page(0).events.changed(PageState(address("b"), isLoading = true))
        page(0).events.changed(PageState(address("b")))
        assertEquals(listOf(true, false), told)
    }

    /** The locked screen takes the page away for a while, and the bar asks afterwards. */
    @Test fun aLoadIsCountedThoughNobodySeesIt() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        show(null)
        val before = a.loadsBegun
        page(0).events.changed(PageState(address("a") + "#next"))
        assertEquals(before, a.loadsBegun, "a move inside the document")
        page(0).events.changed(PageState(address("a"), isLoading = true))
        page(0).events.changed(PageState(address("b")))
        assertEquals(before + 1, a.loadsBegun)
    }

    /** What a choice for the site still owes its page: one load, unless another has begun or the page is of another site. */
    @Test fun anOwedReloadComesOnce() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        val site = PageOrigin.of("https://a.example/")
        fun reloads() = engine.heard().count { it == "page 0 reloads" }
        a.reloadOwed()
        assertEquals(0, reloads(), "nothing is owed")
        a.owesReload(site)
        repeat(2) { a.reloadOwed() }
        assertEquals(1, reloads())
        page(0).isAt(0)
        a.reloadOwed()
        assertEquals(0, reloads(), "its page came")
        a.owesReload(PageOrigin.of("https://a.example:8443/"))
        a.reloadOwed()
        assertEquals(0, reloads(), "another site")
        a.owesReload(site)
        a.load("https://a.example/next")
        page(0).comes()
        a.reloadOwed()
        assertEquals(0, reloads(), "the next page has it already")
        a.owesReload(site)
        page(0).comes(isLoading = true)
        page(0).goesTo("https://a.example/last")
        a.reloadOwed()
        assertEquals(0, reloads(), "also one that the page loads itself")
        page(0).comes(isLoading = true)
        a.owesReload(site)
        page(0).goesTo("https://a.example/before")
        a.reloadOwed()
        assertEquals(1, reloads(), "a page that was on its way before the choice came without it")
    }

    /** The choice is for the page that is to come, and not for the one that is still there. */
    @Test fun anOwedReloadIsOfThePageOnItsWay() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        val there = "https://b.example/"
        for (isLink in listOf(false, true)) {
            if (isLink) page(0).events.changed(PageState(there, isLoading = true, isOnItsWay = true, arrival = 1)) else a.load(there)
            engine.heard()
            a.owesReload(PageOrigin.of(there))
            a.reloadOwed()
            val heard = engine.heard()
            assertTrue(heard.any { there in it } && heard.none { it == "page 0 reloads" }, "link $isLink: $heard")
        }
    }

    /** Nothing is asked of a private page's site behind the lock. The window that shows the page after that asks again. */
    @Test fun anOwedReloadWaitsForTheLock() {
        privately()
        var isLocked = true
        pool.privateTabsAreLocked = { isLocked }
        val (a, b) = listOf(privateTab("a"), tab("b"))
        fun reloads(page: Int) = engine.heard().count { it == "page $page reloads" }
        show(a)
        page(0).comes()
        a.owesReload(PageOrigin.of("https://a.example/"))
        a.reloadOwed()
        assertEquals(0, reloads(0), "locked")
        page(0).comes(isLoading = true)
        isLocked = false
        a.reloadOwed()
        isLocked = true
        page(0).comesToNothing()
        time.frameEnds()
        assertEquals(0, reloads(0), "the load that was on its way ends behind the lock without a page")
        isLocked = false
        a.reloadOwed()
        assertEquals(1, reloads(0), "open")
        isLocked = true
        show(b)
        page(1).comes()
        b.owesReload(PageOrigin.of("https://b.example/"))
        b.reloadOwed()
        assertEquals(1, reloads(1), "an ordinary one has no lock")
    }

    /** A switch in Site Settings is not the person's Reload. */
    @Test fun whatIsOwedToAFormsPageWaitsForItsNextLoad() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).goesTo("https://a.example/form", isForm = true)
        fun reloads() = engine.heard().count { it.startsWith("page 0 reloads") }
        a.owesReload(PageOrigin.of("https://a.example/"))
        a.reloadOwed()
        assertEquals(0, reloads())
        assertFalse(a.state.value.isExpired)
        a.reload()
        assertEquals(1 to true, reloads() to page(0).maySendForm, "the person's")
        a.reloadFromOrigin()
        assertEquals(1, reloads(), "the other one too")
    }

    /** What is said of the Reload that failed stays, since nothing is loaded in its place. */
    @Test fun whatIsOwedToAFormsPageLeavesItsFailure() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).goesTo("https://a.example/form", isForm = true)
        a.reload()
        page(0).begins(isReload = true, isByPage = false)
        page(0).fails(PageFailure("https://a.example/form", LoadFailure.NotPrivate, isOverPage = true, 1))
        a.owesReload(PageOrigin.of("https://a.example/"))
        a.reloadOwed()
        assertEquals(LoadFailure.NotPrivate, a.state.value.failure?.reason)
    }

    /** Nobody may know that the page is a form's: then the engine asks, and has no yes. */
    @Test fun whatIsOwedNeverSendsAForm() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        a.owesReload(PageOrigin.of("https://a.example/"))
        a.reloadOwed()
        assertEquals(false, page(0).maySendForm)
    }

    /** With status 307 the form goes on to the next address, and its answer is what comes. */
    @Test fun aFormThatIsSentOnAtItsReloadStaysAForm() {
        start()
        for (isForm in listOf(true, null)) {
            val a = tab("a")
            show(a)
            val page = engine.pages.last()
            page.comes()
            page.goesTo("https://a.example/form", isForm = true)
            a.reload()
            page.begins(isReload = true, isByPage = false)
            page.replacedBy("https://a.example/next", isForm)
            assertEquals("https://a.example/next" to (isForm == true), a.state.value.address to a.isAtForm)
            pool.close(a)
        }
    }

    /** An answer without a page, a file, a load that broke off: the page before it is there still, without the choice. */
    @Test fun aLoadWithoutAPagePaysNoOwedReload() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        val site = PageOrigin.of("https://a.example/")
        fun reloads() = engine.heard().count { it == "page 0 reloads" }
        fun linkComesToNothing(during: () -> Unit = {}) {
            page(0).comes(isLoading = true)
            during()
            page(0).comesToNothing()
            time.frameEnds()
        }
        a.owesReload(site)
        linkComesToNothing()
        assertEquals(0, reloads(), "nobody asked for it yet")
        a.reloadOwed()
        assertEquals(1, reloads(), "a link")

        linkComesToNothing()
        a.reloadOwed()
        assertEquals(1, reloads(), "the reload itself")
        page(0).isAt(0)

        a.owesReload(site)
        a.load("https://a.example/file")
        page(0).comesToNothing()
        a.reloadOwed()
        assertEquals(1, reloads(), "what the person asked for")
        page(0).isAt(0)

        a.owesReload(site)
        linkComesToNothing(during = a::reloadOwed)
        assertEquals(1, reloads(), "the sheet went during the load: once that has ended")
        page(0).isAt(0)

        a.owesReload(site)
        linkComesToNothing(during = { a.reloadOwed(); a.stop() })
        assertEquals(0, reloads(), "whoever stops a load wants none")
        a.reloadOwed()
        assertEquals(1, reloads(), "and the next window has it")
    }

    /** The load of the one that was opened again waits for the engine still, and its stop leaves it as it was. */
    @Test fun aClosedTabTakesNoWaitingLoadAlong() {
        for (act in listOf<(EngineTab) -> Unit>({ it.stop() }, { pool.close(it) })) {
            val old = pool.makeTab()
            pool.close(old)
            val again = pool.makeTab(old.id)
            again.load("https://late.example/")
            act(old)
            again.stop()
            assertEquals(PageState(), again.state.value)
        }
    }

    /** A tab that is opened again after its closing has the same id. */
    @Test fun aClosedTabHasNoSayInTheOneThatWasOpenedAgain() {
        start()
        val old = tab("a")
        show(old)
        page(0).comes("a")
        page(0).goesTo(address("b"))
        val row = old.historySteps(forward = false).single()
        pool.close(old)
        val again = pool.makeTab(old.id, "https://a.example/", "a")
        show(again)
        page(1).comes("a")
        engine.heard()
        old.load("https://late.example/")
        old.reload()
        old.stop()
        old.goBack()
        old.goForward()
        old.go(row)
        assertNull(old.source(), "the page is another tab's")
        pool.close(old)
        assertEquals(emptyList<String>(), engine.heard())
        assertEquals(PageState("https://a.example/", "a"), again.state.value)
        assertEquals(Tier.Live, again.tier.value)
    }

    @Test fun norInTheLoadThatWaitsForTheEngine() {
        val old = tab("a")
        pool.close(old)
        val again = pool.makeTab(old.id)
        again.load("https://b.example/")
        old.stop()
        pool.close(old)
        start()
        assertEquals("https://b.example/", page(0).address)
    }

    /** Asked for before the engine was there: the newest get a view, and the others load when they are shown. */
    @Test fun moreLoadsThanThereMayBePagesWait() {
        val shown = tab("shown")
        show(shown)
        val all = (0 until 10).map { pool.makeTab() }
        all.forEachIndexed { at, tab -> tab.load("https://t$at.example/") }
        start()
        assertEquals(8, pool.pageCount)
        assertEquals(List(3) { Tier.Discarded } + List(7) { Tier.Hidden }, all.map { it.tier.value })
        assertEquals(PageState("https://t0.example/"), all[0].state.value)
        assertEquals(0, engine.pages.count { it.isClosed })
        show(all[0])
        assertEquals("https://t0.example/", engine.pages.last().address)
    }

    // --- A load that comes to no page ---

    @Test fun aNewTabWhoseLoadComesToNothingIsEmptyAgain() {
        start()
        val a = pool.makeTab()
        a.load("https://a.example/file.zip")
        page(0).events.changed(PageState(isLoading = true))
        assertEquals("https://a.example/file.zip" to true, a.state.value.run { address to isLoading })
        page(0).comesToNothing()
        assertEquals(PageState(), a.state.value)
        a.load("https://a.example/page")
        assertTrue(a.state.value.isLoading)
        a.stop()
        assertEquals(PageState(), a.state.value)
    }

    @Test fun aTabFromBeforeKeepsWhatItWasThen() {
        start()
        val a = tab("a")
        show(a)
        assertEquals("a", a.state.value.title)
        a.stop()
        assertEquals(PageState("https://a.example/", "a"), a.state.value)
        a.reload()
        assertEquals(2, engine.said.count { it == "page 0 loads https://a.example/" }, "a view that never had a page has nothing to load again")
        a.load("https://b.example/file.zip")
        page(0).comesToNothing()
        assertEquals("https://a.example/" to false, a.state.value.run { address to isLoading })
        page(0).goesTo("https://a.example/")
        a.reload()
        assertEquals("page 0 reloads", engine.said.last())
    }

    @Test fun theTitleIsThatOfThePageWhoseAddressShows() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes("A")
        a.load("https://b.example/")
        assertEquals(listOf("https://b.example/", ""), a.state.value.run { listOf(address, title) })
        page(0).comes()
        assertEquals("", a.state.value.title)
        page(0).comes("B")
        a.load("https://c.example/")
        a.stop()
        assertEquals("B", a.state.value.title)
    }

    // --- Its progress, its connection and its list ---

    @Test fun theProgressIsThatOfTheLoadThatIsUnderWay() {
        start()
        val a = pool.makeTab()
        assertEquals(0.0, a.progress.value)
        a.load("https://a.example/")
        page(0).events.progressed(0.4)
        assertEquals(0.4, a.progress.value)
        page(0).comes()
        page(0).events.progressed(1.0)
        assertEquals(1.0, a.progress.value)
        a.load("https://b.example/")
        assertEquals(0.0, a.progress.value)
        page(0).events.progressed(0.3)
        a.stop()
        assertEquals(1.0, a.progress.value)
    }

    /** It may be a place in the page that is coming, and then that page's load goes on. The view knows, and says 0 when it is another one. */
    @Test fun aLoadInPlaceOfAnotherLeavesTheProgressToTheView() {
        start()
        val a = pool.makeTab()
        a.load("https://a.example/")
        page(0).events.progressed(0.4)
        a.load("https://a.example/#place")
        assertEquals(0.4, a.progress.value)
        page(0).events.progressed(0.0)
        assertEquals(0.0, a.progress.value)
    }

    @Test fun aLoadThatWaitsForTheEngineHasNoneAndEndsWithItsStop() {
        val a = pool.makeTab()
        a.stop()
        assertEquals(0.0, a.progress.value, "there was no load to stop")
        a.load("https://a.example/")
        assertEquals(0.0, a.progress.value)
        a.stop()
        assertEquals(1.0, a.progress.value)
    }

    @Test fun aTabWithoutItsViewHasNoProgressAndNoVerdict() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).events.changed(PageState("https://a.example/", security = PageSecurity.Secure, ground = -1))
        page(0).events.progressed(0.5)
        assertEquals(PageSecurity.Secure to 0.5, a.state.value.security to a.progress.value)
        assertEquals(-1, a.state.value.ground)
        show(tab("b"))
        pool.giveBackMemory()
        assertNull(a.state.value.ground)
        assertEquals(PageSecurity.None to 0.0, a.state.value.security to a.progress.value)
    }

    @Test fun aPageTellsItsScrollWhileItIsOnTheScreen() {
        start()
        val a = tab("a")
        show(a)
        val told = mutableListOf<String>()
        a.scrolls = object : PageScrolls {
            override fun scrolled(from: Int, offset: Int, height: Int, width: Int) { told += "$from to $offset of $height by $width" }
            override fun pulled(mayReload: Boolean?) { told += "pulled $mayReload" }
            override fun pullAnswered(mayReload: Boolean) { told += "answered $mayReload" }
            override fun pageLeaves() { told += "leaves" }
            override fun loads(isOn: Boolean) { if (isOn) told += "loads" }
        }
        val events = page(0).events
        events.scrolled(5, 20, 900, 400)
        events.pulled(null)
        events.pullAnswered(false)
        events.pageLeaves()
        assertEquals(listOf("5 to 20 of 900 by 400", "pulled null", "answered false", "leaves"), told)
        // Each command of the person, before any view has heard of it.
        for (way in listOf<EngineTab.() -> Unit>({ load("https://c.example/") }, { reload() }, { stop() }, { goBack() })) {
            told.clear()
            way(a)
            assertEquals("leaves", told.firstOrNull())
        }
        told.clear()
        show(tab("b"))
        events.scrolled(20, 30, 900, 400)
        events.pulled(true)
        events.pullAnswered(true)
        events.pageLeaves()
        assertEquals(emptyList<String>(), told, "another tab is on the screen")
    }

    /** The tab puts the address there itself, before the view has said a word. */
    @Test fun noVerdictAndNoGroundOutliveTheirAddress() {
        start()
        val a = tab("a")
        show(a)
        page(0).events.changed(PageState("https://a.example/", security = PageSecurity.Secure, ground = -1))
        val seen = mutableListOf<PageState>()
        page(0).whenItLoads = { seen += a.state.value }
        a.load("http://b.example/")
        assertEquals(listOf("http://b.example/" to PageSecurity.None), seen.map { it.address to it.security })
        assertEquals(listOf(null), seen.map { it.ground })
    }

    @Test fun aTabWithoutAViewHasNoList() {
        start()
        val a = tab("a")
        assertEquals(0, a.historySteps(forward = false).size)
        val row = HistoryStep("B", "https://b.example/", -1, 1)
        a.go(row)
        assertEquals(emptyList<FakePage>(), engine.pages)
        show(a)
        page(0).comes()
        page(0).steps = listOf(row, HistoryStep("C", "https://c.example/", 1, 2))
        assertSame(row, a.historySteps(forward = false).single())
        assertEquals("C", a.historySteps(forward = true).single().title)
        assertEquals(0, a.historySteps(forward = true, limit = 0).size)
        a.go(row)
        assertEquals("page 0 goes to https://b.example/", engine.said.last())
    }

    @Test fun theMenuHasFifteenRows() {
        start()
        val a = tab("a")
        show(a)
        page(0).steps = List(20) { HistoryStep("", "https://$it.example/", -1 - it, it.toLong()) }
        assertEquals(15, a.historySteps(forward = false).size)
    }

    @Test fun aReloadFromTheOriginLoadsAnewWhateverTheTabHas() {
        start()
        val a = tab("a")
        a.reloadFromOrigin()
        assertEquals(listOf("page 0 loads https://a.example/", "page 0 from the origin"), engine.said.takeLast(2))
        page(0).comes()
        a.reloadFromOrigin()
        assertEquals("page 0 reloads from the origin", engine.said.last())
        a.load("https://b.example/")
        assertEquals("page 0 loads https://b.example/", engine.said.last(), "for one load only")
    }

    @Test fun aLoadAfterOneFromTheOriginIsAnOrdinaryOne() {
        val a = tab("a")
        a.reloadFromOrigin()
        a.load("https://b.example/")
        start()
        assertEquals("page 0 loads https://b.example/", engine.said.last())
    }

    // --- Sound ---

    @Test fun aPageThatIsHeardGoesOnBehindAnotherTab() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        show(b)
        assertFalse(page(0).isResting)
        assertEquals(PageLook.Invisible, page(0).look)
        assertTrue(page(0) in parent.pages)
        // Between two songs.
        page(0).tells()
        time.pass(9.seconds)
        assertFalse(page(0).isResting)
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        time.pass(30.seconds)
        assertFalse(page(0).isResting)
        // Each pause has the whole time, also one that begins while that of the pause before still runs.
        page(0).tells()
        time.pass(5.seconds)
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        page(0).tells()
        time.pass(9.seconds)
        assertFalse(page(0).isResting)
        time.pass(1.seconds)
        assertTrue(page(0).isResting)
    }

    /** Muted, and then paused: each of the two counts its own time. */
    @Test fun whatEndedFirstIsNotForgottenForWhatEndsNext() {
        start()
        show(tab("a"))
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        show(tab("b"))
        page(0).tells(PageUse(isPlaying = true))
        time.pass(5.seconds)
        page(0).tells()
        time.pass(4.seconds)
        assertFalse(page(0).isResting)
        time.pass(1.seconds)
        assertTrue(page(0).isResting)
        pool.giveBackMemory()
        assertFalse(page(0).isClosed)
        time.pass(5.seconds)
        pool.giveBackMemory()
        assertTrue(page(0).isClosed)
    }

    /** A page may do that many times in a second. */
    @Test fun manyPausesLeaveOneWait() {
        start()
        show(tab("a"))
        fun pause() {
            page(0).tells(PageUse(isPlaying = true, isAudible = true))
            page(0).tells()
        }
        pause()
        val waits = time.waits
        repeat(50) { pause() }
        assertEquals(waits, time.waits)
    }

    @Test fun onlyAPageThatNobodySeesOrHearsMayGoFirst() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        assertFalse(page(0).isWaived)
        window.isSeen = false
        assertFalse(page(0).isWaived, "the tab of a window that has stopped")
        window.isSeen = true
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        show(b)
        assertFalse(page(0).isWaived, "a tab that is heard")
        page(0).tells()
        time.pass(10.seconds)
        assertTrue(page(0).isWaived)
        show(a)
        assertEquals(listOf(false, true), engine.pages.take(2).map { it.isWaived })
    }

    @Test fun aCallAndPictureInPictureGoOnToo() {
        start()
        for (use in listOf(PageUse(isCapturing = true), PageUse(isPlaying = true, isInPictureInPicture = true))) {
            val a = tab("a")
            show(a)
            val page = engine.pages.last()
            page.tells(use)
            show(tab("b"))
            assertFalse(page.isResting, "$use")
        }
        // One that plays without a sound rests, and keeps its view.
        val quiet = tab("quiet")
        show(quiet)
        val page = engine.pages.last()
        page.tells(PageUse(isPlaying = true))
        show(tab("c"))
        assertTrue(page.isResting)
        pool.giveBackMemory()
        assertFalse(page.isClosed)
    }

    // --- Timers of the whole app ---

    @Test fun theTimersStopOnlyWhenNoWindowIsSeen() {
        start()
        val other = pool.window(FakeWindow("B", engine.said)).also { it.isSeen = true }
        window
        assertFalse(engine.arePaused)
        window.isSeen = false
        assertFalse(engine.arePaused)
        other.isSeen = false
        assertTrue(engine.arePaused)
        engine.heard()
        window.isSeen = true
        assertEquals("timers go", engine.heard().first())
    }

    @Test fun aTabThatPlaysKeepsTheTimersOfTheWholeApp() {
        start()
        show(tab("a"))
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        window.isSeen = false
        assertFalse(engine.arePaused)
        page(0).tells()
        time.pass(9.seconds)
        assertFalse(engine.arePaused)
        time.pass(1.seconds)
        assertTrue(engine.arePaused)
        // One that begins while nobody sees a window.
        page(0).tells(PageUse(isPlaying = true, isAudible = true))
        assertFalse(engine.arePaused)
    }

    /** A second try needs the tab as it is. The file itself comes without the page. */
    @Test fun aTabWithAFileOnItsWayStays() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        shell.downloading += a.id
        pool.downloadsChanged()
        window.isSeen = false
        assertTrue(engine.arePaused)
        window.isSeen = true
        show(b)
        assertTrue(page(0).isResting)
        pool.giveBackMemory()
        assertEquals(Tier.Hidden, a.tier.value)
        shell.downloading -= a.id
        pool.downloadsChanged()
        pool.giveBackMemory()
        assertEquals(Tier.Discarded, a.tier.value)
    }

    /** It holds the file: paused it would not answer, and without its process the file is gone. */
    @Test fun aPageThatIsReadFromGoesOn() {
        start()
        val (a, b, c) = tabs("a", "b", "c")
        show(a)
        shell.readFrom += a.id
        shell.downloading += a.id
        pool.downloadsChanged()
        window.isSeen = false
        assertEquals(listOf(false, false, false), listOf(engine.arePaused, page(0).isResting, page(0).isWaived))
        window.isSeen = true
        for (other in listOf(b, c)) {
            show(other)
            assertEquals(listOf(false, false), listOf(page(0).isResting, page(0).isWaived))
        }
        shell.readFrom -= a.id
        pool.downloadsChanged()
        assertEquals(listOf(true, true), listOf(page(0).isResting, page(0).isWaived))
    }

    @Test fun whoAsksBesideTheEngineHearsThatATabIsClosed() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        repeat(2) { pool.close(a) }
        assertEquals(listOf(a.id), shell.closed)
        pool.close(b)
        assertEquals(listOf(a.id, b.id), shell.closed, "without a view too")
    }

    /** Nobody would hear or see it: a video without a sound keeps no page of the app awake. */
    @Test fun aVideoWithoutASoundKeepsNoTimers() {
        start()
        show(tab("a"))
        page(0).tells(PageUse(isPlaying = true, isFullscreen = true))
        window.isSeen = false
        assertTrue(engine.arePaused)
    }

    @Test fun thePageOnScreenRestsWithItsWindow() {
        start()
        val other = pool.window(FakeWindow("B", engine.said)).also { it.isSeen = true }
        val (a, b) = tabs("a", "b")
        show(a)
        show(b, on = other)
        engine.heard()
        window.isSeen = false
        assertEquals(listOf(true, false), engine.pages.map { it.isResting })
        assertEquals(listOf("page 0 rests"), engine.heard())
        window.isSeen = true
        assertEquals(listOf("page 0 wakes"), engine.heard())
        for (use in listOf(PageUse(isAudible = true), PageUse(isCapturing = true), PageUse(isInPictureInPicture = true))) {
            page(0).tells(use)
            window.isSeen = false
            assertFalse(page(0).isResting, "$use")
            window.isSeen = true
        }
        page(0).tells()
        window.isSeen = false
        assertFalse(page(0).isResting)
        time.pass(10.seconds)
        assertTrue(page(0).isResting)
    }

    /** Its window stays seen: Android calls `onStop` only when the small window is put away. */
    @Test fun pictureInPictureKeepsThemWhileTheOtherWindowLeaves() {
        start()
        val other = pool.window(FakeWindow("B", engine.said)).also { it.isSeen = true }
        show(tab("a"))
        page(0).tells(PageUse(isPlaying = true, isInPictureInPicture = true))
        other.isSeen = false
        assertFalse(engine.arePaused)
        page(0).tells(PageUse(isPlaying = true))
        window.isSeen = false
        page(0).tells()
        time.pass(10.seconds)
        assertTrue(engine.arePaused)
    }

    // --- Windows ---

    @Test fun aTabGoesToAnotherWindowWithoutALoad() {
        start()
        val second = FakeWindow("B", engine.said)
        val other = pool.window(second).also { it.isSeen = true }
        val a = tab("a")
        show(a)
        engine.heard()
        show(a, on = other)
        assertEquals(listOf<EngineView>(page(0)), second.pages)
        assertEquals(emptyList<EngineView>(), parent.pages)
        assertFalse(engine.heard().any { "loads" in it || "closes" in it })
        assertEquals(emptySet<Int>(), parent.covered)
    }

    @Test fun aDestroyedWindowLeavesItsPagesAliveAndLetsGoOfThem() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        show(b)
        window.leave()
        assertEquals(emptyList<EngineView>(), parent.pages)
        assertTrue(engine.pages.all { it.parent == null && it.isResting && !it.isClosed })
        val again = pool.window(FakeWindow("A again", engine.said)).also { it.isSeen = true }
        engine.heard()
        show(b, on = again)
        assertFalse(engine.heard().any { "loads" in it })
        assertThrows(IllegalStateException::class.java) { show(a) }
    }

    @Test fun shortMemoryTakesNothingThatEitherWindowShows() {
        start()
        val other = pool.window(FakeWindow("B", engine.said)).also { it.isSeen = true }
        val (a, b, c) = tabs("a", "b", "c")
        show(c)
        show(a)
        show(b, on = other)
        pool.giveBackMemory()
        assertEquals(listOf(Tier.Live, Tier.Live, Tier.Discarded), listOf(a, b, c).map { it.tier.value })
    }

    // --- The keys ---

    @Test fun aPageKeepsTheKeysUntilTheNextHolderHasThem() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        assertEquals(PageLook.Clear, page(0).look)
        assertTrue(page(0).holdsKeys)
        assertFalse(page(0).isResting)
        pool.giveBackMemory()
        assertFalse(page(0).isClosed)
        window.releaseKeyHolders()
        assertEquals(PageLook.Invisible, page(0).look)
        assertTrue(page(0).isResting)
        engine.heard()
        time.frameEnds()
        assertEquals(emptyList<String>(), engine.heard())
    }

    @Test fun theyGoToThePageThatComes() {
        start()
        val (a, b) = tabs("a", "b")
        for (pass in listOf<() -> Unit>({ window.releaseKeyHolders() }, { time.frameEnds() })) {
            show(a)
            page(0).holdsKeys = true
            show(b)
            engine.heard()
            pass()
            assertEquals(listOf("page 1 takes the keys", "page 0 Invisible", "page 0 rests"), engine.heard())
            show(null)
            time.frameEnds()
        }
    }

    @Test fun aFieldThatHasThemKeepsThem() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        page(0).holdsKeys = false
        window.releaseKeyHolders()
        assertFalse(page(1).holdsKeys)
        assertEquals(PageLook.Invisible, page(0).look)
    }

    /** The frame of its first leaving may end only when it is on its way out again. */
    @Test fun anEarlierFrameDoesNotEndALaterLeaving() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        show(a)
        assertThrows(IndexOutOfBoundsException::class.java) { time.oneFrameActRuns() }
        show(b)
        assertEquals(PageLook.Clear, page(0).look)
        window.releaseKeyHolders()
        assertThrows(IndexOutOfBoundsException::class.java) { time.oneFrameActRuns() }
    }

    @Test fun withoutANextHolderTheyGoAfterTheFrame() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        time.frameEnds()
        assertEquals(PageLook.Invisible, page(0).look)
    }

    @Test fun aPageThatComesBackWithinTheFrameNeverLostThem() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        show(a)
        time.frameEnds()
        assertEquals(PageLook.Shown, page(0).look)
        assertTrue(page(0).holdsKeys)
        assertFalse(page(0).isResting)
    }

    @Test fun oneThatLeavesTwiceWithinTheFrameIsClearBothTimes() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        show(a)
        show(b)
        assertEquals(PageLook.Clear, page(0).look)
        assertTrue(page(0).holdsKeys)
        time.frameEnds()
        assertEquals(PageLook.Invisible, page(0).look)
    }

    @Test fun aWindowThatIsDestroyedTakesThemAtOnce() {
        start()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).holdsKeys = true
        show(b)
        window.leave()
        assertNull(page(0).parent)
        time.frameEnds()
        assertNull(page(0).parent)
    }

    // --- The one list of a tab ---

    private fun address(name: String) = "https://$name.example/"

    /** [EngineTab] with pages a, b and c in its list, and without its view: at c it was discarded. */
    private fun discarded(isForm: Boolean = false): EngineTab {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).goesTo(address("b"), isForm)
        page(0).goesTo(address("c"))
        show(null)
        pool.giveBackMemory()
        assertTrue(page(0).isClosed)
        engine.heard()
        return a
    }

    private val EngineTab.reach get() = state.value.run { "${address?.substringAfter("//")?.substringBefore('.')} back=$canGoBack forward=$canGoForward" + if (isExpired) " expired" else "" }

    @Test fun insideItsListTheEngineMoves() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        assertEquals("a back=false forward=false", a.reach)
        page(0).goesTo(address("b"))
        engine.heard()
        a.goBack()
        page(0).isAt(0)
        a.goForward()
        assertEquals(listOf("page 0 back", "page 0 forward"), engine.heard())
        assertEquals("a back=false forward=true", a.reach)
        a.goBack()
        assertEquals(emptyList<String>(), engine.heard(), "there is nothing before the first page")
    }

    @Test fun aTabWithoutItsViewKeepsItsList() {
        val a = discarded()
        assertEquals("c back=true forward=false", a.reach)
        assertEquals(listOf("-1 https://b.example/", "-2 https://a.example/"), a.historySteps(forward = false).map { "${it.offset} ${it.address}" })
        show(a)
        assertEquals(address("c"), page(1).address)
        page(1).comes()
        assertEquals("c back=true forward=false", a.reach)
        a.goBack()
        assertEquals(address("b"), page(1).address)
        assertTrue(page(1).wasReturn, "history has it")
        page(1).comes()
        assertEquals("b back=true forward=true", a.reach)
        assertEquals(1, page(1).list.size, "the engine has let go of c")
        a.goForward()
        page(1).comes()
        assertEquals("c back=true forward=false", a.reach)
        page(1).goesTo(address("d"))
        assertEquals(listOf(address("c"), address("b"), address("a")), a.historySteps(forward = false).map { it.address })
    }

    /** Nobody has heard of the engine's error page so far, and the list gets it as the person picks. */
    @Test fun aPickFindsItsPageBehindAnErrorPageThatIsNew() {
        val a = discarded()
        show(a)
        page(1).comes()
        val row = a.historySteps(forward = false).last()
        page(1).whenItSettles = { page(1).goesTo(address("d"), hasFailed = true) }
        a.go(row)
        assertEquals(address("a"), page(1).address)
    }

    @Test fun aPickOfAPageThatTheEngineDoesNotHaveLoadsIt() {
        val a = discarded()
        show(a)
        page(1).comes()
        val row = a.historySteps(forward = false).last()
        page(1).goesTo(address("d"))
        engine.heard()
        a.go(row)
        assertEquals(emptyList<String>(), engine.heard(), "another page is that far away now")
        a.go(a.historySteps(forward = false).last())
        assertEquals(address("a"), page(1).address)
        page(1).comes()
        assertEquals("a back=false forward=true", a.reach)
    }

    @Test fun aPageThatAnsweredAFormIsNeverAskedForAgain() {
        val a = discarded(isForm = true)
        show(a)
        page(1).comes()
        engine.heard()
        a.goBack()
        assertEquals("b back=true forward=true expired", a.reach)
        assertTrue(page(1).isClosed, "nothing of c goes on behind it")
        val told = mutableListOf<Boolean>()
        a.scrolls = object : PageScrolls {
            override fun scrolled(from: Int, offset: Int, height: Int, width: Int) {}
            override fun pulled(mayReload: Boolean?) {}
            override fun pullAnswered(mayReload: Boolean) {}
            override fun pageLeaves() {}
            override fun loads(isOn: Boolean) { told += isOn }
        }
        a.reloadAtTop()
        assertEquals(listOf(false), told, "the arrow of a pull has nothing to wait for")
        a.scrolls = null
        a.reload()
        a.reloadFromOrigin()
        assertEquals("b back=true forward=true expired", a.reach)
        assertEquals(2, engine.pages.size)
        a.goBack()
        assertEquals(address("a"), page(2).address)
        page(2).comes()
        a.goForward()
        assertEquals("b back=true forward=true expired", a.reach)
        a.goForward()
        assertEquals(address("c"), page(3).address)
        assertFalse(a.state.value.isExpired)
        assertTrue(engine.heard().none { "loads ${address("b")}" in it })
    }

    @Test fun aTabThatWasLeftAtAFormShowsThatItExpired() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).goesTo(address("b"), isForm = true)
        show(null)
        pool.giveBackMemory()
        var changes = 0
        a.changes = { changes++ }
        show(a)
        assertEquals("b back=true forward=false expired", a.reach)
        assertEquals(1, engine.pages.size)
        show(null)
        show(a)
        assertEquals(1, changes, "it is told once")
        a.load(address("x"))
        page(1).comes()
        assertEquals("x back=true forward=false", a.reach)
        assertEquals(listOf(address("b"), address("a")), a.historySteps(forward = false).map { it.address })
    }

    @Test fun aDeadPageOfAFormIsNotLoadedByAReload() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).goesTo(address("b"), isForm = true)
        page(0).events.died()
        a.reload()
        assertEquals("b back=true forward=false expired", a.reach)
        assertFalse(a.hasDied.value)
        assertEquals(1, engine.pages.size)
    }

    @Test fun aStepThatIsStoppedLeavesThePageThatIsThere() {
        val a = discarded()
        show(a)
        page(1).comes()
        a.goBack()
        a.goBack()
        assertEquals("a back=false forward=true", a.reach)
        a.stop()
        assertEquals(listOf(address("b"), address("a")), a.historySteps(forward = false).map { it.address })
        a.load(address("x"))
        page(1).comes()
        assertEquals(listOf(address("c"), address("b"), address("a")), a.historySteps(forward = false).map { it.address })
    }

    /** Https has failed it, and the person wants something else before the page comes in the clear. Then it comes after all. */
    @Test fun whatWasToReplaceAnErrorPageTakesItsPlaceAlsoAfterTheNextWish() {
        start()
        val tab = tab("a")
        show(tab)
        val page = page(0)
        page.comes()
        tab.load("http://x.example/")
        page.events.goesOn(page.under)
        page.begins(isAgain = true, isByPage = false)
        val late = page.under
        page.goesTo("https://x.example/", hasFailed = true, by = late)
        tab.load(address("b"))
        val wish = page.under
        page.list = page.list.dropLast(1) + "http://x.example/"
        page.events.listed(page.list.map { PageHistory.Entry("", it) }, page.list.lastIndex, isAnother = true, isForm = false, navigation = late)
        assertEquals(listOf(address("a"), "http://x.example/") to 1, tab.restoration()!!.run { entries.map { it.address } to current })
        page.goesTo(address("b"), isAsked = true, by = wish)
        assertEquals(listOf(address("a"), "http://x.example/", address("b")) to 2, tab.restoration()!!.run { entries.map { it.address } to current })
    }

    /** The engine still has the load of Back, and a link that leads to no page ends before the page is loaded again. */
    @Test fun afterAReloadBackCountsFromThePageThatIsThere() {
        val a = discarded()
        show(a)
        page(1).comes()
        a.goBack()
        a.reload()
        page(1).follows()
        page(1).begins()
        page(1).events.cameToNothing(page(1).under)
        a.goBack()
        assertEquals(2, engine.heard().count { "loads ${address("b")}" in it })
    }

    @Test fun aStopOnTheWayFromAnExpiredPageShowsItAgain() {
        val a = discarded(isForm = true)
        show(a)
        page(1).comes()
        a.goBack()
        a.goBack()
        a.stop()
        time.frameEnds()
        assertEquals("b back=true forward=true expired", a.reach)
        assertTrue(page(2).isClosed)
    }

    @Test fun backWhereTheEngineWillNotGoLoadsThePage() {
        start()
        val a = tab("a")
        show(a)
        page(0).comes()
        page(0).goesTo(address("b"))
        page(0).canGoBack = false
        engine.heard()
        a.goBack()
        assertEquals(listOf("page 0 loads https://a.example/"), engine.heard().filter { "loads" in it })
        page(0).comes()
        assertEquals("a back=false forward=true", a.reach)
    }

    @Test fun anAskedPageOfATabWithoutAViewComesBehindItsList() {
        val a = discarded()
        a.load(address("x"))
        page(1).comes()
        assertEquals("x back=true forward=false", a.reach)
        assertEquals(3, a.historySteps(forward = false).size)
    }

    // --- A tab that comes back from its file ---

    private val first = PageEntry(address("a"), "A")
    private val answer = PageEntry(address("b"), "B", PageEntry.Kind.Form)
    private val last = PageEntry(address("c"), "C")
    private fun stored(entries: List<PageEntry>, current: Int, scroll: ScrollPlace? = null, storage: String? = null) =
        entries[current].run { TabRestorationState(address, title, scroll, entries, current, storage?.let { PageStorage(PageKept.originOf(address)!!, it) }) }

    private fun awaited(at: String = "c"): EngineTab {
        start()
        return pool.makeTab(address = address(at), title = at.uppercase(), isAwaited = true).also(::show)
    }

    @Test fun aTabWaitsForItsFileAndComesBackWhole() {
        val tab = awaited()
        assertEquals(0, engine.pages.size, "nothing loads before its file is read")
        assertNull(tab.restoration(), "and nothing is written over the file")
        tab.reload()
        tab.goBack()
        val file = stored(listOf(first, answer, last), 2, ScrollPlace(0.0, 900.0, 5000.0), """[["k","v"]]""")
        tab.comesBack(file)
        assertEquals(address("c"), page(0).address)
        assertTrue(page(0).wasReturn, "history has it")
        assertEquals(mapOf("address" to address("c"), "scroll" to listOf(0.0, 900.0), "storage" to """[["k","v"]]"""), page(0).given?.script())
        assertEquals("c back=true forward=false", tab.reach)
        assertEquals(file, tab.restoration(), "it is as it was, also before its page is there")
        page(0).comes()
        assertEquals(file.copy(entries = listOf(first, answer, last.copy(title = "Title of ${address("c")}")), title = "Title of ${address("c")}"), tab.restoration())
        tab.goBack()
        assertEquals("b back=true forward=true expired", tab.reach)
        assertEquals(1, tab.restoration()!!.current)
        assertNull(tab.restoration()!!.storage, "nothing of a form is kept")
        tab.comesBack(stored(listOf(first), 0))
        assertEquals("b back=true forward=true expired", tab.reach, "once")
    }

    @Test fun aTabWithoutAFileComesByItsAddress() {
        for (file in listOf(null, TabRestorationState(address("x"), "X"))) {
            val tab = if (engine.pages.isEmpty()) awaited() else pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            tab.comesBack(file)
            assertEquals(address("c"), engine.pages.last().address)
            assertNull(engine.pages.last().given)
        }
    }

    @Test fun aTabThatWasLeftAtAFormAsksForNothing() {
        val tab = awaited("b")
        tab.comesBack(stored(listOf(first, answer), 1))
        assertEquals("b back=true forward=false expired", tab.reach)
        assertEquals(0, engine.pages.size)
    }

    @Test fun whatIsAskedForMeanwhileComesBehindThePageThatWasThere() {
        val tab = awaited()
        tab.load(address("x"))
        assertEquals(0, engine.pages.size)
        tab.comesBack(stored(listOf(first, last), 1, ScrollPlace(0.0, 9.0, 99.0)))
        assertEquals(address("x"), page(0).address)
        assertEquals(1, tab.restoration()!!.current, "the page that it had, until the next is there")
        page(0).comes()
        assertEquals("x back=true forward=false", tab.reach)
        assertEquals(listOf(address("c"), address("a")), tab.historySteps(forward = false).map { it.address })
        assertNull(tab.restoration()!!.scroll, "that was of another page")
    }

    @Test fun whatIsAskedForMeanwhileGetsNothingOfThePageBefore() {
        for (asked in listOf(address("c"), "https://c.example/2")) {
            val tab = if (engine.pages.isEmpty()) awaited() else pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            tab.load(asked)
            tab.comesBack(stored(listOf(first, last), 1, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]"""))
            assertEquals(asked, engine.pages.last().address)
            assertNull(engine.pages.last().given, asked)
            engine.pages.last().comes()
            assertNull(tab.restoration()!!.run { scroll ?: storage }, asked)
        }
    }

    @Test fun aLoadFromAnExpiredPageThatComesToNothingShowsItAgain() {
        for (isStopped in listOf(true, false)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.comesBack(stored(listOf(first, answer), 1))
            tab.load(address("x"))
            if (isStopped) tab.stop() else engine.pages.last().comesToNothing()
            time.frameEnds()
            assertEquals("b back=true forward=false expired", tab.reach)
            tab.reload()
            show(null)
            show(tab)
            assertEquals("b back=true forward=false expired", tab.reach)
            assertTrue(engine.heard().none { "loads ${address("b")}" in it })
        }
    }

    @Test fun aLoadThatComesToNothingLeavesTheListAsItWas() {
        val tab = awaited()
        tab.comesBack(stored(listOf(first, last), 1))
        tab.load(address("x"))
        page(0).comesToNothing()
        tab.reload()
        assertEquals(address("c"), page(0).address)
        page(0).comes()
        assertEquals("c back=true forward=false", tab.reach)
        assertEquals(listOf(address("a")), tab.historySteps(forward = false).map { it.address })
    }

    @Test fun aViewThatGoesWithALoadLeavesThePageOfBefore() {
        val tab = awaited()
        tab.comesBack(stored(listOf(first, last), 1))
        tab.load(address("x"))
        show(null)
        pool.giveBackMemory()
        assertEquals("c back=true forward=false", tab.reach)
        show(tab)
        page(1).comes()
        assertEquals(listOf(address("a")), tab.historySteps(forward = false).map { it.address })
    }

    @Test fun aLoadThatIsStoppedBeforeTheFileIsReadLeavesTheTab() {
        val tab = awaited()
        tab.load(address("x"))
        tab.stop()
        tab.comesBack(stored(listOf(first, last), 1))
        assertEquals(address("c"), page(0).address)
        page(0).comes()
        assertEquals("c back=true forward=false", tab.reach)
        assertEquals(listOf(address("a")), tab.historySteps(forward = false).map { it.address })
    }

    @Test fun aStepThatIsStoppedBeforeTheEngineIsThereLeavesTheTab() {
        val tab = pool.makeTab(address = address("c"), title = "C", isAwaited = true).also(::show)
        tab.comesBack(stored(listOf(first, last), 1))
        tab.goBack()
        assertEquals("a back=false forward=true", tab.reach)
        tab.stop()
        assertEquals(listOf(address("a")), tab.historySteps(forward = false).map { it.address })
    }

    @Test fun aFileThatTakesLongCountsUntilALoadBegins() {
        // The engine is not there yet.
        val tab = pool.makeTab(address = address("b"), title = "B", isAwaited = true).also(::show)
        tab.waitsNoLonger()
        assertFalse(tab.comesBack(stored(listOf(first, answer), 1)))
        start()
        assertEquals("b back=true forward=false expired", tab.reach)
        assertEquals(0, engine.pages.size)
    }

    /** The load goes on as it is: what the page before had kept is not given to it, and nothing loads again. */
    @Test fun aFileThatComesAfterTheLoadHasBegunPutsItsPagesBehind() {
        start()
        val file = stored(listOf(first, answer, last, PageEntry(address("d"), "D")), 2, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]""")
        for (isThere in listOf(false, true)) for ((asked, back) in listOf(null to listOf("b", "a"), address("x") to listOf("c", "b", "a"))) {
            val tab = pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            asked?.let(tab::load)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            assertEquals(asked ?: address("c"), page.address)
            engine.heard()
            if (isThere) page.comes()
            assertEquals(isThere, tab.comesBack(file))
            if (!isThere) page.comes()
            assertEquals(if (asked == null) "c back=true forward=true" else "x back=true forward=false", tab.reach)
            assertEquals(back.map(::address), tab.historySteps(forward = false).map { it.address })
            assertNull(tab.restoration()!!.run { scroll ?: storage })
            assertTrue(engine.heard().none { "loads" in it })
            page.goesTo(address("y"))
            tab.goBack()
            assertTrue(engine.heard().any { it.endsWith(" back") }, "its own pages are the engine's")
            page.isAt(0)
            tab.goBack()
            assertEquals(if (asked == null) "b back=true forward=true expired" else "c back=true forward=true", tab.reach)
        }
    }

    @Test fun aFileThatComesLateAndSaysNothingChangesNothing() {
        val tab = awaited()
        tab.waitsNoLonger()
        assertFalse(tab.comesBack(null))
        assertFalse(tab.comesBack(TabRestorationState(address("x"), "X")))
        page(0).comes()
        assertEquals("c back=false forward=false", tab.reach)
    }

    /** All views are in use, so the page that was asked for waits until its tab shows. */
    @Test fun aFileThatComesLateTakesNoPlaceOfWhatWasAskedFor() {
        pool.end()
        pool = EnginePool(engine, time, FakeShell(), FakeProfiles().gate, mostPages = 1)
        show(tab("a"))
        start()
        val tab = pool.makeTab(address = address("c"), title = "C", isAwaited = true)
        tab.load(address("x"))
        tab.waitsNoLonger()
        assertFalse(tab.state.value.isLoading)
        assertFalse(tab.comesBack(stored(listOf(first, last), 1)))
        assertEquals(address("x"), tab.state.value.address)
        assertEquals(1, tab.restoration()!!.current, "the page that it had, until the next is there")
        show(tab)
        val page = engine.pages.last()
        assertEquals(address("x"), page.address)
        page.comes()
        assertEquals(listOf(address("c"), address("a")), tab.historySteps(forward = false).map { it.address })
    }

    /** As on the iPhone: what stood in for a file that did not open gives way only to a page that the person went to. */
    @Test fun whereThePersonWentOnAndWhereThePageDid() {
        val clock = TestTimeSource()
        pool.end()
        pool = EnginePool(engine, time, FakeShell().apply { owned += "https://app.example/" }, FakeProfiles().gate, clock = clock)
        start()
        val ways = mapOf<String, Pair<Boolean, (EngineTab, FakePage) -> Unit>>(
            "its own script" to (false to { _, page -> page.goesTo(address("b")) }),
            "a page loaded again" to (false to { tab, page -> tab.reload(); page.isAt(page.at) }),
            "a button of the page that loads it again" to (false to { _, page -> page.events.tapped(); page.begins(isReload = true); page.isAt(page.at) }),
            "a button of the page that loads it again, and its server sends it on" to (false to { _, page -> page.events.tapped(); page.begins(isReload = true); page.goesTo(address("b")) }),
            "a tap, and Back at the end of the list, and a script" to (false to { tab, page -> page.events.tapped(); tab.goBack(); page.goesTo(address("b")) }),
            "a link that came to nothing, and a script" to (false to { _, page -> page.follows(); page.begins(); page.comesToNothing(); page.goesTo(address("b")) }),
            "a link to a file while the page still loads, and a script" to (false to { _, page -> page.comes(isLoading = true); page.follows(); page.begins(); page.events.cameToNothing(page.under); page.goesTo(address("b")) }),
            "a link that the rules refuse, and a script" to (false to { _, page -> page.follows(); page.events.refused(address("x"), isThere = false, EngineViewEvents.LINK); page.goesTo(address("b")) }),
            "a load that was stopped, and a script" to (false to { tab, page -> tab.load(address("x")); tab.stop(); page.goesTo(address("b")) }),
            "a load that no page comes of, and a script" to (false to { tab, page -> tab.load("javascript:1"); page.goesTo(address("b")) }),
            "Back at the end of the list, and a script" to (false to { tab, page -> tab.goBack(); tab.goForward(); page.goesTo(address("b")) }),
            "a pick that the page does not follow, and a script" to (false to { tab, page -> tab.go(HistoryStep("B", address("b"), 1, Any())); page.goesTo(address("b")) }),
            "a link to the page itself, whose script goes on before it is all there" to (false to { _, page -> page.follows(); page.begins(); page.isThereAgain(); page.goesTo(address("b")) }),
            "a tap that changes the page, and later a script" to (false to { _, page -> page.events.tapped(); page.rewrites(address("b")); clock += 2.seconds; page.goesTo(address("d")) }),
            "a script whose page comes as a tapped link sets out" to (false to { _, page ->
                page.begins()
                val script = page.under
                page.follows()
                page.begins()
                page.goesTo(address("b"), by = script)
                page.comesToNothing()
            }),
            "a link, and a script that ends before it comes" to (true to { _, page ->
                page.follows()
                page.begins()
                val link = page.under
                page.begins()
                page.events.cameToNothing(page.under)
                page.goesTo(address("b"), by = link)
            }),
            "a link that ends before the engine has begun with it, and a script" to (false to { _, page -> page.follows(); page.events.cameToNothing(); page.goesTo(address("b")) }),
            "a button that leads to no page, and a script" to (false to { _, page -> page.events.tapped(); page.begins(); page.comesToNothing(); page.goesTo(address("b")) }),
            "a script's page that fails beside a tapped link, and is loaded again" to (false to { tab, page ->
                page.begins()
                val script = page.under
                page.follows()
                page.begins()
                page.events.failed(script)
                page.events.cameToNothing(script)
                page.events.changed(PageState(address("x"), failure = failure("x")))
                tab.reload()
                page.comes()
            }),
            "the address bar, and a script before the engine begins with it" to (true to { tab, page ->
                page.beginsAtOnce = false
                tab.load(address("x"))
                page.begins()
                page.beginsWithIt()
                page.comes()
            }),
            "the address bar, which the rules stop, and Reload" to (true to { tab, page ->
                page.beginsAtOnce = false
                tab.load(address("x"))
                page.events.refused(address("x"), isThere = false, EngineViewEvents.ASKED)
                page.events.changed(PageState(address("x"), failure = PageFailure(address("x"), LoadFailure.BlockedByPlain, isOverPage = true, 1)))
                page.beginsAtOnce = true
                tab.reload()
                page.comes()
            }),
            "a load that was stopped, and a script's that the rules stop, and Reload" to (false to { tab, page ->
                page.beginsAtOnce = false
                tab.load(address("x"))
                tab.stop()
                page.events.refused(address("b"), isThere = false)
                page.events.changed(PageState(address("b"), failure = PageFailure(address("b"), LoadFailure.BlockedByPlain, isOverPage = true, 1)))
                page.beginsAtOnce = true
                tab.reload()
                page.comes()
            }),
            "a link to a file beside a script" to (false to { _, page ->
                page.begins()
                val script = page.under
                page.follows()
                page.begins()
                page.events.cameToNothing(page.under)
                page.goesTo(address("b"), by = script)
            }),
            "a link that an app took, and a form that a script sends" to (false to { _, page ->
                page.events.tapped()
                assertTrue(page.events.appTakes("https://app.example/", hasGesture = true, isRedirect = false, isSameLoad = false))
                clock += 2.seconds
                page.events.followsLink()
                page.goesTo(address("b"), isForm = true)
            }),
            "a script's link that is asked for over https" to (false to { _, page -> page.begins(); page.triesOverHttps(hasBegun = true); page.goesTo(address("b")) }),
            "a link that comes to nothing, and a script's that is asked for over https" to (false to { _, page -> page.follows(); page.begins(); page.comesToNothing(); page.triesOverHttps(); page.goesTo(address("b")) }),
            "a script some seconds after a touch" to (false to { _, page -> page.leads(); page.goesTo(address("b")) }),
            "a tap, and Reload that leads elsewhere" to (false to { tab, page -> page.events.tapped(); tab.reload(); page.events.begins(isByPage = false, isReload = true); page.begins(); page.goesTo(address("b")) }),
            "a button of the page that goes back" to (false to { _, page -> page.goesTo(address("b")); page.events.tapped(); page.begins(isStep = true); page.isAt(0) }),
            "the address bar" to (true to { tab, page -> tab.load(address("x")); page.comes() }),
            "the address bar, while the page changes itself" to (true to { tab, page -> tab.load(address("x")); page.events.begins(isByPage = true, isInside = true); page.comes() }),
            "a link" to (true to { _, page -> page.follows(); page.begins(); page.goesTo(address("b")) }),
            "a link that the engine tells after its begin" to (true to { _, page -> page.begins(); page.follows(hasBegun = true); page.goesTo(address("b")) }),
            "a link that is asked for over https" to (true to { _, page -> page.follows(); page.triesOverHttps(); page.goesTo(address("b")) }),
            "one that the engine tells after its begin" to (true to { _, page -> page.events.tapped(); page.begins(); page.leads(hasBegun = true); page.triesOverHttps(hasBegun = true); page.goesTo(address("b")) }),
            "one that comes back from https" to (true to { _, page -> page.follows(); page.triesOverHttps(); page.events.goesOn(page.under); page.begins(isAgain = true); page.goesTo(address("b")) }),
            "one in the place of the engine's error page" to (true to { _, page -> page.follows(); page.triesOverHttps(); page.events.goesOn(page.under); page.begins(isAgain = true, isByPage = false); page.goesTo(address("b")) }),
            "a link whose page first writes its own address anew" to (true to { _, page -> page.events.tapped(); page.rewrites(address("b")); page.leads(); page.goesTo(address("d")) }),
            "a link whose page writes its address anew as it leaves" to (true to { _, page -> page.follows(); page.rewrites(address("b")); page.goesTo(address("d")) }),
            "a button that writes the address anew and sends a form" to (true to { _, page -> page.events.tapped(); page.rewrites(address("b")); page.goesTo(address("d"), isForm = true) }),
            "the address bar, whose page fails and is loaded again" to (true to { tab, page ->
                tab.load(address("x"))
                page.fails(PageFailure(address("x"), LoadFailure.NotPrivate, isOverPage = true, 1))
                tab.reload()
                page.comes()
            }),
            "a link whose page fails and is loaded again" to (true to { tab, page ->
                page.follows()
                page.begins()
                page.fails(PageFailure(address("x"), LoadFailure.NotPrivate, isOverPage = true, 1))
                tab.reload()
                page.comes()
            }),
            "a script's page that fails and is loaded again" to (false to { tab, page ->
                page.begins()
                page.fails(PageFailure(address("x"), LoadFailure.NotPrivate, isOverPage = true, 1))
                tab.reload()
                page.comes()
            }),
            "a form" to (true to { _, page -> page.events.tapped(); page.goesTo(address("b"), isForm = true) }),
            "a form while the page still loads" to (true to { _, page -> page.comes(isLoading = true); page.events.tapped(); page.goesTo(address("b"), isForm = true) }),
            "a form with its own address" to (true to { _, page -> page.events.tapped(); page.answersInPlace() }),
            "Back" to (true to { tab, page -> page.goesTo(address("b")); tab.goBack(); page.isAt(0) }),
        )
        for ((what, way) in ways) {
            val tab = pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            assertFalse(tab.cannotRead())
            val page = engine.pages.last()
            page.comes()
            assertFalse(tab.file.mayWrite, "the page that came back")
            way.second(tab, page)
            assertEquals(way.first, tab.file.mayWrite, what)
        }
        val tab = pool.makeTab(address = address("c"), isAwaited = true).also(::show)
        tab.load(address("x"))
        tab.stop()
        val _ = tab.cannotRead()
        engine.pages.last().comes()
        assertFalse(tab.file.mayWrite, "a load that was stopped before the file was read")
    }

    // --- What a load is stays with it: it stands in for the page of the file, or the person asked for it ---

    private val kinds get() = listOf(PageEntry.Kind.Page, PageEntry.Kind.Form, PageEntry.Kind.Page)
    private fun EngineTab.list() = restoration()!!.run { entries.joinToString("") { it.address.removePrefix("https://").take(1) } + " $current" }
    private fun failure(name: String) = PageFailure(address(name), LoadFailure.NotPrivate, isOverPage = true, 1)

    /** Two pages of the file have its address. Which one it stands for is settled as the file opens, and no step moves that. */
    @Test fun aStandInStaysThatOfItsOwnEntryWhenAStepIsAskedFor() {
        val tab = awaited("a")
        tab.waitsNoLonger()
        val standIn = page(0).under
        assertFalse(tab.comesBack(stored(listOf(first, last, first), 2)))
        tab.goBack()
        page(0).goesTo(address("a"), by = standIn)
        assertEquals("aca 2", tab.list())
    }

    /** The rules stop the link that was tapped, and then a script of the page goes on. */
    @Test fun aTapOnALinkThatWasStoppedIsNoneForAScript() {
        val tab = awaited()
        assertFalse(tab.cannotRead())
        val page = page(0)
        page.comes()
        page.follows()
        page.events.refused(address("x"), isThere = false, EngineViewEvents.LINK)
        page.goesTo(address("y"))
        assertFalse(tab.file.mayWrite)
    }

    @Test fun aTapBeforeAStopIsNoneForAScript() {
        val tab = awaited()
        assertFalse(tab.cannotRead())
        val page = page(0)
        page.comes()
        page.events.tapped()
        tab.stop()
        page.goesTo(address("y"))
        assertFalse(tab.file.mayWrite)
    }

    /** The person touched the page before, and not the one that goes on by itself. */
    @Test fun aTapIsOfThePageThatWasThere() {
        val tab = awaited()
        assertFalse(tab.cannotRead())
        val page = page(0)
        page.comes()
        page.begins()
        page.events.tapped()
        page.goesTo(address("x"))
        page.goesTo(address("y"))
        assertFalse(tab.file.mayWrite)
    }

    /** The engine goes to a place inside the page without a load, and then nothing that was asked for is still to come. */
    @Test fun anAddressInsideThePageIsNotAskedForAgain() {
        start()
        val tab = tab("a")
        show(tab)
        val page = page(0)
        page.comes()
        page.beginsAtOnce = false
        tab.load("${address("a")}#part")
        val inside = Any()
        page.events.begins(isByPage = false, isInside = true, navigation = inside)
        assertEquals(1, tab.file.underWay, "until it is there")
        page.list += "${address("a")}#part"
        page.at++
        page.events.listed(page.list.map { PageHistory.Entry("", it) }, page.at, isAsked = true, navigation = inside)
        assertNull(tab.file.coming)
        assertEquals(0, tab.file.underWay)
    }

    /** Its first page failed, and the view has loaded it again by itself before the file is read. */
    @Test fun aFailedStandInThatIsLoadedAgainStandsInStill() {
        val tab = awaited("b")
        tab.waitsNoLonger()
        page(0).fails(failure("b"))
        tab.reload()
        page(0).comes()
        assertTrue(tab.comesBack(stored(listOf(first, answer, last), 1)))
        assertEquals("abc 1", tab.list())
        assertEquals(kinds, tab.restoration()!!.entries.map { it.kind })
    }

    /** What the person asked for failed, and its view went. It is loaded anew as what it was, also in a tab that never had an address. */
    @Test fun whatThePersonAskedForIsThatAlsoWhenItIsLoadedAgain() {
        start()
        for (name in listOf("c", null)) for (isThere in listOf(false, true)) for (reloads in listOf(false, true)) {
            val tab = pool.makeTab(address = name?.let(::address), isAwaited = true).also(::show)
            tab.load(address("x"))
            tab.waitsNoLonger()
            engine.pages.last().fails(failure("x"))
            show(null)
            pool.giveBackMemory()
            if (reloads) tab.reload()
            show(tab)
            val page = engine.pages.last()
            assertEquals(address("x"), page.address)
            if (isThere) page.comes()
            assertEquals(isThere, tab.comesBack(stored(listOf(first, last), 0)))
            if (!isThere) page.comes()
            assertEquals("ax 1", tab.list(), "$name $isThere $reloads")
        }
    }

    /** The file does not open, and the page is stopped before it comes. Reload alone is no going on, and never takes the place of the file. */
    @Test fun aReloadWithoutATypedAddressLeavesTheUnreadFile() {
        val tab = awaited()
        assertFalse(tab.cannotRead())
        tab.stop()
        tab.reload()
        page(0).comes()
        assertEquals(address("c"), tab.state.value.address)
        assertFalse(tab.file.mayWrite)
    }

    /** The same with the tab's own address typed before the stop: that is over, and the tab is back on what stands in for its file. */
    @Test fun aReloadAfterATypedAddressThatWasStoppedIsOfWhatStandsIn() {
        val tab = awaited()
        assertFalse(tab.cannotRead())
        tab.load(address("c"))
        tab.stop()
        tab.reload()
        page(0).comes()
        assertEquals(address("c"), tab.state.value.address)
        assertFalse(tab.file.mayWrite)
    }

    /** As before, and the file does not open: they have gone on. */
    @Test fun whatThePersonAskedForIsTheirsInTheNextViewToo() {
        start()
        for (reloads in listOf(false, true)) {
            val tab = pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            tab.load(address("x"))
            tab.waitsNoLonger()
            engine.pages.last().fails(failure("x"))
            show(null)
            pool.giveBackMemory()
            if (reloads) tab.reload()
            show(tab)
            engine.pages.last().comes()
            val _ = tab.cannotRead()
            assertTrue(tab.file.mayWrite, "$reloads")
        }
    }

    /** What the person asked for failed, and its view went after the file was read. The next view brings the page of the file, and that is no wish. */
    @Test fun thePageOfTheFileComesInTheNextViewAsItself() {
        start()
        val tab = pool.makeTab(address = address("b"), isAwaited = true).also(::show)
        tab.load(address("x"))
        tab.waitsNoLonger()
        engine.pages.last().fails(failure("x"))
        tab.comesBack(stored(listOf(first, last), 1))
        assertEquals(address("x"), tab.state.value.address, "a failure is said of its own address")
        show(null)
        pool.giveBackMemory()
        show(tab)
        val page = engine.pages.last()
        assertEquals(address("c"), page.address)
        page.comes()
        assertEquals("ac 1", tab.list())
    }

    /** The view went while it was on its way, and then the file came. */
    @Test fun whatThePersonAskedForOutlivesItsView() {
        start()
        val tab = awaited()
        tab.waitsNoLonger()
        tab.load(address("x"))
        show(null)
        pool.giveBackMemory()
        tab.comesBack(stored(listOf(first, last), 0))
        show(tab)
        val page = engine.pages.last()
        assertEquals(address("x"), page.address)
        page.comes()
        assertEquals("ax 1", tab.list())
    }

    /** Not only once everything of the page is there: what comes until then has to go on from it. */
    @Test fun theEngineLetsGoOfItsListAsThePageComes() {
        val tab = awaited()
        tab.comesBack(stored(listOf(first, last), 1))
        engine.heard()
        page(0).comes(isLoading = true)
        assertTrue(engine.heard().any { it.endsWith(" lets go of its list") })
    }

    /** The file says that it is the first one, while it is still on its way. */
    @Test fun aStandInOnItsWayIsAlreadyInItsPlace() {
        val tab = awaited("a")
        tab.waitsNoLonger()
        tab.comesBack(stored(listOf(first, last), 1))
        assertEquals("a back=false forward=true", tab.reach)
    }

    /** The person wants another page just as the first one comes. */
    @Test fun aStandInThatComesAfterAWishStandsInStill() {
        val tab = awaited()
        tab.waitsNoLonger()
        val standIn = page(0).under
        tab.load(address("x"))
        page(0).events.listed(listOf(PageHistory.Entry("C", address("c"))), 0, isAnother = true, isForm = false, navigation = standIn)
        assertTrue(tab.comesBack(stored(listOf(first, last, answer), 1)))
        assertEquals("acb 1", tab.list())
        assertFalse(tab.file.isOwed)
    }

    /** The page is the same one under an address of its own making: a form's answer stays one. A page that it goes on to, or that a server sends on, is another. */
    @Test fun aStandInUnderAnotherAddress() {
        start()
        val ways = mapOf<String, Triple<String, Boolean, (FakePage) -> Unit>>(
            "it writes its address anew" to Triple("adc 1", true) { page -> page.comes(); page.rewrites(address("d")) },
            "and is loaded again under that" to Triple("adc 1", true) { page -> page.comes(); page.rewrites(address("d")); page.begins(isReload = true, isByPage = false); page.isAt(0) },
            "a server sends it on" to Triple("adc 1", false) { page -> page.address = address("d"); page.comes() },
            "another page takes its place" to Triple("adc 1", false) { page -> page.comes(); page.replacedBy(address("d")) },
        )
        for ((what, way) in ways) {
            val tab = pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            way.third(engine.pages.last())
            assertTrue(tab.comesBack(stored(listOf(first, answer, last), 1)))
            assertEquals(way.first to way.second, tab.list() to (tab.restoration()!!.entries[1].kind == PageEntry.Kind.Form), what)
        }
    }

    /** The address of the tab and its file name two places. The failure stands for the one that was asked for. */
    @Test fun aFormThatFailedIsNotAskedForAgainWhereverTheFileStands() {
        val tab = awaited("b")
        tab.waitsNoLonger()
        page(0).fails(failure("b"))
        engine.heard()
        assertFalse(tab.comesBack(stored(listOf(first, answer, last), 2)))
        assertNotNull(tab.state.value.failure)
        tab.reload()
        assertEquals("b back=true forward=true expired", tab.reach)
        assertTrue(engine.heard().none { "loads" in it || "reloads" in it })
    }

    /** The engine has a page at the address of a form that is not its answer, or its own error page. Nothing of Plain's asks for that again. */
    @Test fun aPageOfAFormThatCameByItsAddressIsNotItsAnswer() {
        start()
        for (hasFailed in listOf(false, true)) for (isLate in listOf(false, true)) for (way in listOf("Reload", "without the cache", "Back", "a pick", "a start")) {
            val tab = pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            if (isLate) page.comes(hasFailed = hasFailed)
            assertEquals(isLate, tab.comesBack(stored(listOf(first, answer, last), 1)))
            if (!isLate) page.comes(hasFailed = hasFailed)
            assertEquals("abc 1", tab.list())
            engine.heard()
            when (way) {
                "Reload" -> tab.reload()
                "without the cache" -> tab.reloadFromOrigin()
                "Back" -> { page.goesTo(address("x")); tab.goBack() }
                "a pick" -> { page.goesTo(address("x")); tab.go(tab.historySteps(forward = false).first()) }
                else -> {
                    val stored = tab.restoration()
                    pool.close(tab)
                    val next = pool.makeTab(address = address("b"), isAwaited = true).also(::show)
                    next.comesBack(stored)
                    assertEquals("b back=true forward=true expired", next.reach)
                    continue
                }
            }
            val said = engine.heard()
            assertEquals("b back=true forward=true expired", tab.reach, "$way $hasFailed $isLate")
            assertTrue(said.none { "loads" in it || it.endsWith(" back") || "goes to" in it }, "$way $hasFailed $isLate: $said")
        }
    }

    /** The engine has it, and asks the person itself before it sends a form again. Its error page is none. */
    @Test fun onlyAnAnswerThatTheEngineHasIsLoadedAgain() {
        start()
        for (hasFailed in listOf(false, true)) {
            val tab = tab("a").also(::show)
            val page = engine.pages.last()
            page.comes()
            page.goesTo(address("b"), isForm = true, hasFailed = hasFailed)
            engine.heard()
            tab.reload()
            assertEquals(!hasFailed, engine.heard().any { it.endsWith(" reloads") })
            assertEquals(hasFailed, tab.state.value.isExpired)
        }
    }

    /** The file says where the tab was, and a Reload before that is no wish for its address. */
    @Test fun aReloadBeforeTheFileIsReadAsksForNothing() {
        val tab = awaited("z")
        tab.reload()
        tab.comesBack(stored(listOf(first, last), 1))
        assertEquals(address("c"), page(0).address)
        page(0).comes()
        assertEquals("ac 1", tab.list())
    }

    /** Nobody sees the tab yet, and what the person wants comes as soon as its file is read. */
    @Test fun aWishOfATabInTheBackWaitsForItsFile() {
        start()
        val tab = pool.makeTab(address = address("c"), isAwaited = true)
        assertDoesNotThrow { tab.load(address("x")) }
        assertEquals(0, engine.pages.size)
        tab.comesBack(stored(listOf(first, last), 1))
        assertEquals(listOf(address("x")), engine.pages.map { it.address })
    }

    /** What the person wants next leads to no page, and the page of before still comes. It is the one that the list has. */
    @Test fun aStandInThatComesAfterAWishThatEndedIsNoSecondEntry() {
        start()
        val tab = pool.makeTab(address = address("c"), isAwaited = true)
        window.show(listOf(tab))
        tab.comesBack(stored(listOf(first, last), 1))
        val standIn = page(0).under!!
        tab.load(address("x"))
        page(0).events.cameToNothing(page(0).under)
        page(0).goesTo(last.address, isAsked = true, by = standIn)
        assertEquals(listOf(first.address, last.address) to 1, tab.restoration()!!.run { entries.map { it.address } to current })
    }

    /** The view has begun with what the person wants next, and then the page of before comes, or a page that Back led to. The list goes on with it. */
    @Test fun aPageThatComesAfterAWishIsTheListsOwn() {
        start()
        for (isBack in listOf(false, true)) for (ends in listOf("before", "after")) {
            val tab = pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            tab.comesBack(stored(listOf(first, last), 1))
            val page = engine.pages.last()
            if (isBack) page.comes()
            if (isBack) tab.goBack()
            val one = page.under
            tab.load(address("x"))
            val wish = page.under
            fun ends() {
                page.events.cameToNothing(wish)
                page.events.changed(PageState(page.address))
            }
            if (ends == "before") ends()
            page.goesTo(address(if (isBack) "a" else "c"), by = one)
            if (ends == "after") ends()
            page.goesTo(address("d"))
            assertEquals(if (isBack) "ad 1" else "acd 2", tab.list(), "$isBack $ends")
        }
    }

    /** The page of the file is there, and the load that brought it stands for nothing that comes later. */
    @Test fun aLoadThatNobodyAskedForIsAFurtherPage() {
        val tab = awaited()
        tab.comesBack(stored(listOf(first, last), 1))
        val page = page(0)
        page.comes()
        page.goesTo(address("d"))
        page.begins(isByPage = false)
        page.goesTo(address("e"))
        assertEquals("acde 3", tab.list())
    }

    /** The person lets a stopped page through, and has gone nowhere by that. */
    @Test fun aStoppedPageThatIsLetThroughLeavesTheUnreadFile() {
        for ((isThere, isSentOn) in listOf(false to false, true to false, true to true)) {
            val tab = if (engine.pages.isEmpty()) awaited() else pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            val _ = tab.cannotRead()
            val page = engine.pages.last()
            if (isThere) page.comes()
            page.events.refused(address("c"), isThere, page.under)
            page.events.changed(PageState(address("c"), failure = PageFailure(address("c"), LoadFailure.BlockedByPlain, isOverPage = !isThere, 1)))
            tab.owesReload(PageOrigin.of(address("c")))
            engine.heard()
            tab.reloadOwed()
            assertTrue(engine.heard().any { it.endsWith(" loads ${address("c")}") }, "$isThere")
            if (isSentOn) page.goesTo(address("d"), isAsked = true, by = page.under) else if (isThere) page.comesInPlace() else page.comes()
            assertEquals(TabFile.State.Unreadable, tab.file.state, "$isThere $isSentOn")
        }
    }

    private fun EngineTab.kindOf(place: Int) = restoration()!!.entries[place].kind

    /** Neither a page that is loaded again nor one that Back brings says anew what it is. */
    @Test fun aFormStaysOneHoweverItsPageComesAgain() {
        start()
        for (isBack in listOf(false, true)) for (hasFailed in listOf(false, true)) {
            val tab = tab("a").also(::show)
            val page = engine.pages.last()
            page.comes()
            page.goesTo(address("b"), isForm = true)
            if (isBack) page.goesTo(address("c"))
            if (isBack) tab.goBack() else tab.reload()
            page.isAt(1, hasFailed)
            assertEquals(PageEntry.Kind.Form, tab.kindOf(1))
            engine.heard()
            tab.reload()
            assertEquals(hasFailed, tab.state.value.isExpired, "$isBack $hasFailed")
            assertEquals(!hasFailed, engine.heard().any { it.endsWith(" reloads") }, "$isBack $hasFailed")
        }
    }

    /** The engine's own error page stood there, and then the page itself loads again. */
    @Test fun aFormWhoseAnswerCameBackHasIt() {
        val tab = tab("a").also(::show)
        start()
        val page = page(0)
        page.comes()
        page.goesTo(address("b"), isForm = true)
        tab.reload()
        page.isAt(1, hasFailed = true)
        page.begins(isReload = true)
        page.isAt(1)
        engine.heard()
        tab.reload()
        assertTrue(engine.heard().any { it.endsWith(" reloads") })
    }

    /** No answer to it was ever there, so its address is asked for, without the form. */
    @Test fun aFormWhoseFirstSendingFailedIsAskedForByItsAddress() {
        start()
        for (isOverPage in listOf(true, false)) {
            val tab = tab("a").also(::show)
            val page = engine.pages.last()
            page.comes()
            page.begins()
            page.fails(address("b"), isOverPage, isForm = true)
            engine.heard()
            tab.reload()
            val said = engine.heard()
            assertTrue(said.any { it.endsWith(" loads ${address("b")}") } && said.none { it.endsWith(" reloads") }, "$isOverPage: $said")
            assertFalse(tab.state.value.isExpired)
        }
    }

    /** By its address another page could come than the one that the person was on. */
    @Test fun aFormThatHadItsAnswerIsNotAskedForByItsAddress() {
        start()
        val tab = tab("a").also(::show)
        page(0).comes()
        page(0).goesTo(address("b"), isForm = true)
        tab.reload()
        page(0).failsAtItsReload()
        engine.heard()
        tab.reload()
        assertTrue(engine.heard().none { "loads" in it })
        assertTrue(tab.state.value.isExpired)
    }

    /** What a switch wants anew is no Reload of the person. */
    @Test fun aSwitchLeavesAFormThatGotNoAnswer() {
        start()
        val tab = tab("a").also(::show)
        page(0).comes()
        page(0).begins()
        page(0).fails(address("b"), isOverPage = false, isForm = true)
        engine.heard()
        tab.owesReload(PageOrigin.of(address("b")))
        tab.reloadOwed()
        assertTrue(engine.heard().none { "loads" in it })
        assertEquals(false to true, tab.state.value.run { isExpired to (failure != null) })
    }

    /** Its server had a bad certificate as it was loaded again. The page before is there still, and the address alone is never asked for. */
    @Test fun aFormThatFailedAsItWasLoadedAgainIsLoadedAgainAsOne() {
        val tab = tab("a").also(::show)
        start()
        val page = page(0)
        page.comes()
        page.goesTo(address("b"), isForm = true)
        tab.reload()
        page.begins(isReload = true, isByPage = false)
        page.fails(failure("b"))
        engine.heard()
        tab.reload()
        assertNull(tab.state.value.failure, "the view loads the address of a failure that it shows")
        assertEquals(listOf(true), engine.heard().map { it.endsWith(" reloads") })
    }

    /** What a person types is a page like any other, also where a form stood. */
    @Test fun anAddressThatIsTypedOverAFormIsAPage() {
        for (isAnswered in listOf(false, true)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            page.comes()
            tab.comesBack(stored(listOf(first, answer, last), 1))
            if (isAnswered) page.answersInPlace()
            tab.load(address("b"))
            page.comesInPlace()
            assertEquals(PageEntry.Kind.Page, tab.kindOf(1))
            engine.heard()
            tab.reload()
            assertTrue(engine.heard().any { it.endsWith(" reloads") })
        }
    }

    /** The form was sent from the page that stands in, and only then the file says that a form was there. */
    @Test fun aFormThatIsAnsweredBeforeTheFileIsReadHasItsAnswer() {
        for ((hasFailed, isTyped) in listOf(false to false, true to false, false to true)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            page.comes()
            page.answersInPlace(hasFailed)
            if (isTyped) tab.load(address("b"))
            if (isTyped) page.comesInPlace()
            assertTrue(tab.comesBack(stored(listOf(first, answer, last), 1)))
            assertEquals(if (isTyped) PageEntry.Kind.Page else PageEntry.Kind.Form, tab.kindOf(1))
            tab.reload()
            assertEquals(hasFailed, tab.state.value.isExpired, "$hasFailed $isTyped")
        }
    }

    /** The address that the tab had and its file name two places. The load goes on as the file comes, and fails then. */
    @Test fun aStandInThatFailsAfterTheFileStandsAtItsOwnPage() {
        for (kind in listOf(PageEntry.Kind.Form, PageEntry.Kind.Page)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            tab.comesBack(stored(listOf(first, answer.copy(kind = kind), last), 2))
            page.fails(failure("b"))
            assertEquals("abc 1", tab.list())
            engine.heard()
            tab.reload()
            assertEquals(kind == PageEntry.Kind.Form, tab.state.value.isExpired)
            assertEquals(kind == PageEntry.Kind.Page, engine.heard().any { "loads" in it })
            if (kind == PageEntry.Kind.Page) page.comes()
            assertEquals("abc 1", tab.list())
        }
    }

    /** It never went out. What comes then is the page that the tab had. */
    @Test fun aWishThatWasTakenBackIsNone() {
        start()
        for (name in listOf("b", "x")) for (opens in listOf(false, true)) {
            val tab = pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.load(address(name))
            tab.stop()
            if (opens) tab.waitsNoLonger() else tab.cannotRead()
            engine.pages.last().comes()
            assertFalse(tab.file.mayWrite, "$name $opens")
            if (!opens) continue
            tab.comesBack(stored(listOf(first, answer, last), 1))
            assertEquals("abc 1", tab.list())
            assertEquals(PageEntry.Kind.Form, tab.kindOf(1))
        }
    }

    /** The page of the file comes, fails and is loaded again. It was never the person's wish, whatever they wished before. */
    @Test fun aPageOfTheFileThatFailsComesInItsOwnPlace() {
        val tab = awaited("b")
        tab.load(address("x"))
        tab.stop()
        tab.comesBack(stored(listOf(first, last, answer), 1))
        assertEquals(address("c"), page(0).address)
        page(0).fails(failure("c"))
        tab.reload()
        page(0).comes()
        assertEquals("acb 1", tab.list())
    }

    /** The person typed the address at which the file has a page, and it failed before that was read. It is theirs, and comes behind that page. */
    @Test fun whatThePersonAskedForIsThatAlsoAtAnAddressOfTheFile() {
        for (entry in listOf(answer, answer.copy(kind = PageEntry.Kind.Page))) for (at in 1..2) {
            val tab = if (engine.pages.isEmpty()) awaited("a") else pool.makeTab(address = address("a"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            tab.load(address("b"))
            val page = engine.pages.last()
            page.fails(failure("b"))
            tab.comesBack(stored(listOf(first, entry, last), at))
            assertEquals("abc $at", tab.list())
            engine.heard()
            tab.reload()
            assertTrue(engine.heard().any { it.endsWith("loads ${address("b")}") })
            page.comes()
            assertEquals(if (at == 1) "abb 2" else "abcb 3", tab.list())
        }
    }

    /** A failure stood there, and what is asked for after it comes to nothing. */
    @Test fun whatComesToNothingAfterAFailureLeavesThePageOfTheFile() {
        for (isStandIn in listOf(true, false)) for (isStopped in listOf(true, false)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            val file = stored(listOf(first, answer, last), 1)
            if (isStandIn) tab.waitsNoLonger() else tab.comesBack(file)
            if (!isStandIn) tab.load(address("x"))
            engine.pages.last().fails(failure(if (isStandIn) "b" else "x"))
            if (isStandIn) tab.comesBack(file)
            tab.load(address("y"))
            if (isStopped) tab.stop() else engine.pages.last().comesToNothing()
            time.frameEnds()
            assertEquals("b back=true forward=true expired", tab.reach, "$isStandIn $isStopped")
        }
    }

    /** From there on nothing of the file lies ahead. */
    @Test fun whoWentOnBeforeALateFileHasNothingAhead() {
        val tab = awaited()
        tab.waitsNoLonger()
        page(0).comes()
        page(0).follows()
        page(0).goesTo(address("x"))
        assertTrue(tab.comesBack(stored(listOf(first, last, PageEntry(address("d"), "D")), 1)))
        assertEquals("acx 2", tab.list())
        assertEquals("x back=true forward=false", tab.reach)
    }

    /** The person had gone on before anybody knew that the file does not open. */
    @Test fun whoHasGoneOnBeforeTheFileFailsHasGoneOn() {
        val tab = awaited()
        tab.waitsNoLonger()
        page(0).comes()
        page(0).follows()
        page(0).goesTo(address("x"))
        assertFalse(tab.file.mayWrite, "nobody knows yet what it says")
        assertTrue(tab.file.isOwed)
        assertTrue(tab.cannotRead())
        assertTrue(tab.file.mayWrite)
    }

    /** What kept it from opening is over, and the person has not gone on. */
    @Test fun aFileThatOpensAfterAllTakesTheWayOfALateOne() {
        val tab = awaited()
        val _ = tab.cannotRead()
        page(0).comes()
        assertTrue(tab.comesBack(stored(listOf(first, last), 1)))
        assertEquals("c back=true forward=false", tab.reach)
        assertTrue(tab.file.mayWrite)
        assertFalse(tab.comesBack(stored(listOf(first, answer), 1)), "once")
        assertEquals("c back=true forward=false", tab.reach)
    }

    /** Its first page came by its address, which says nothing of a form. */
    @Test fun aLateFileStillKnowsThePageOfAForm() {
        for (isThere in listOf(true, false)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            if (isThere) page.comes()
            assertEquals(isThere, tab.comesBack(stored(listOf(first, answer, last), 1)))
            if (!isThere) page.comes()
            assertEquals(listOf(PageEntry.Kind.Page, PageEntry.Kind.Form, PageEntry.Kind.Page), tab.restoration()!!.entries.map { it.kind })
            assertEquals("b back=true forward=true", tab.reach, "nobody went on from there")
            page.goesTo(address("x"))
            assertEquals(listOf(address("b"), address("a")), tab.historySteps(forward = false).map { it.address })
        }
    }

    /** The page has an address of its own by now. Behind it lies what lay behind the one that it came in place of. */
    @Test fun aLateFileStandsBehindAPageThatWasSentOn() {
        for (isThere in listOf(true, false)) {
            val tab = if (engine.pages.isEmpty()) awaited() else pool.makeTab(address = address("c"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            page.address = address("d")
            if (isThere) page.comes()
            val _ = tab.comesBack(stored(listOf(first, last), 1))
            if (!isThere) page.comes()
            assertEquals(listOf(address("a"), address("d")), tab.restoration()!!.entries.map { it.address })
        }
    }

    /** As it was, and nothing comes by itself: the person has stopped it. */
    @Test fun aLateFileCountsWholeOnceTheLoadHasEndedWithoutAPage() {
        for (isStopped in listOf(true, false)) {
            val tab = if (engine.pages.isEmpty()) awaited("b") else pool.makeTab(address = address("b"), isAwaited = true).also(::show)
            tab.waitsNoLonger()
            if (isStopped) tab.stop() else engine.pages.last().comesToNothing()
            engine.heard()
            assertFalse(tab.comesBack(stored(listOf(first, answer), 1)))
            time.frameEnds()
            tab.reload()
            assertEquals("b back=true forward=false expired", tab.reach)
            assertTrue(engine.heard().none { "loads" in it })
        }
    }

    @Test fun aLateFileCountsWholeAfterAFailure() {
        start()
        for (here in listOf(answer, last)) {
            val tab = pool.makeTab(address = here.address, isAwaited = true).also(::show)
            tab.waitsNoLonger()
            val page = engine.pages.last()
            val failure = PageFailure(here.address, LoadFailure.TimedOut, isOverPage = true, 1)
            page.fails(failure)
            engine.heard()
            assertFalse(tab.comesBack(stored(listOf(first, here), 1)))
            assertEquals(failure, tab.state.value.failure)
            assertTrue(tab.state.value.canGoBack)
            tab.reload()
            val loads = engine.heard().filter { "loads" in it }
            if (here === answer) assertEquals(true to emptyList<String>(), tab.state.value.isExpired to loads) else {
                assertEquals(1, loads.size)
                page.comes()
                page.goesTo(address("x"))
                assertEquals(listOf(address("c"), address("a")), tab.historySteps(forward = false).map { it.address })
            }
        }
    }

    /** Nothing says yet that the tab stands on it. */
    @Test fun aPageThatAPageMadeWaitsForItsFile() {
        start()
        val tab = pool.makeTab(address = "data:", title = "Bittern", isAwaited = true).also(::show)
        var words = 0
        tab.changes = { words++ }
        show(tab)
        assertFalse(tab.state.value.isExpired)
        assertEquals(0, words)
        assertFalse(tab.comesBack(stored(listOf(first, last), 1)))
        assertEquals(address("c"), page(0).address)
    }

    @Test fun aLateListIsCutAtItsOldEnd() {
        val tab = awaited()
        tab.waitsNoLonger()
        page(0).comes()
        page(0).follows()
        page(0).goesTo(address("x"))
        val many = List(99) { PageEntry("https://$it.example/", null) } + last
        assertTrue(tab.comesBack(stored(many, 99)))
        val now = tab.restoration()!!
        assertEquals(Triple(100, 99, "https://1.example/"), Triple(now.entries.size, now.current, now.entries[0].address))
        tab.goBack()
        page(0).isAt(0)
        assertEquals("c back=true forward=true", tab.reach)
    }

    /** An address says neither whether a page answered a form nor which one of the list it is. */
    @Test fun theFileCountsForMoreThanTheAddressOfTheTab() {
        val tab = awaited("z")
        tab.comesBack(stored(listOf(first, answer, PageEntry(address("b"), "B")), 1))
        assertEquals("b back=true forward=true expired", tab.reach)
        assertEquals(0, engine.pages.size)
    }

    /** Its address is all that is left of it. */
    @Test fun aPageThatAPageMadeIsGoneAlsoWithoutItsFile() {
        start()
        for (made in listOf("data:", "blob:https://a.example/1")) for (isLate in listOf(false, true)) {
            val tab = pool.makeTab(address = made, title = "Bittern", isAwaited = true).also(::show)
            if (isLate) tab.waitsNoLonger() else tab.comesBack(null)
            assertEquals(true to "Bittern", tab.state.value.run { isExpired to title })
            tab.reload()
            if (!isLate) continue
            // The file still counts when it comes.
            assertFalse(tab.comesBack(stored(listOf(first, PageEntry(made, null, PageEntry.Kind.Local)), 1)))
            assertEquals(true to true, tab.state.value.run { isExpired to canGoBack })
        }
        assertTrue(engine.pages.all { it.address == null }, "nothing is loaded")
    }

    @Test fun whatWasClearedIsNotGivenBack() {
        val tab = awaited()
        var number = 4L
        tab.clears = { number }
        tab.isUncleared = { it == number }
        tab.comesBack(stored(listOf(last), 0, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]"""))
        page(0).comes()
        number = 5
        page(0).events.placed(PagePlace.of("""[0,9,99,[["k","v"]]]""")!!, "https://c.example", isAsked = false)
        assertEquals(4L, tab.keptAt, "the same values are as old as they were")
        page(0).events.died()
        tab.reload()
        assertEquals(null to 9.0, page(1).given?.run { storage to scroll?.y })
    }

    @Test fun aReturnThatCameToNothingUsesUpWhatWasKept() {
        val tab = awaited()
        tab.comesBack(stored(listOf(last), 0, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]"""))
        assertNotNull(page(0).given)
        page(0).given = null
        page(0).comesToNothing()
        tab.reload()
        assertNull(engine.pages.last().given)
    }

    @Test fun aLoadInItsPlaceUsesUpWhatWasKept() {
        val tab = awaited()
        tab.comesBack(stored(listOf(first, last), 1, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]"""))
        assertNotNull(page(0).given)
        page(0).given = null
        tab.load(address("x"))
        page(0).comesToNothing()
        tab.reload()
        assertNull(engine.pages.last().given)
    }

    @Test fun aRefusalUsesUpWhatWasKeptOfThatPageAlone() {
        start()
        for (isThere in listOf(false, true)) {
            val tab = pool.makeTab(address = address("z"), isAwaited = true).also(::show)
            tab.comesBack(stored(listOf(last), 0, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]"""))
            val page = engine.pages.last()
            if (isThere) page.comes()
            page.events.refused(last.address, isThere)
            assertNull(tab.restoration()!!.run { scroll ?: storage })
            if (!isThere) page.comes()
            page.placed("[0,700,5000]")
            page.events.refused(address("x"), isThere = false)
            assertEquals(700.0, tab.restoration()!!.scroll?.y, "a link that led nowhere")
        }
    }

    @Test fun anErrorPageUsesUpWhatWasKept() {
        val tab = awaited()
        tab.comesBack(stored(listOf(last), 0, ScrollPlace(0.0, 9.0, 99.0), """[["k","v"]]"""))
        assertNotNull(page(0).given)
        page(0).comes(hasFailed = true)
        assertNull(tab.restoration()!!.run { scroll ?: storage })
    }

    @Test fun aClosedTabDoesNotComeBack() {
        val tab = awaited()
        pool.close(tab)
        tab.comesBack(stored(listOf(first, last), 1))
        assertEquals(0, engine.pages.size)
    }

    /** What is on its way might be a download, or never come. */
    @Test fun aTabIsKeptAsThePageThatItShows() {
        start()
        val tab = tab("a")
        show(tab)
        assertNull(tab.restoration(), "there is nothing but an address")
        page(0).comes()
        page(0).goesTo(address("b"))
        val settled = tab.restoration()!!
        assertEquals(address("b") to 1, settled.run { address to current })
        tab.load(address("x"))
        tab.load(address("y"))
        assertEquals(settled, tab.restoration())
        page(0).comesToNothing()
        assertEquals(settled, tab.restoration())
        show(null)
        pool.giveBackMemory()
        show(tab)
        page(1).comes()
        tab.goBack()
        assertEquals(1, tab.restoration()!!.current, "a step that is on its way counts for nothing")
        page(1).comes()
        assertEquals(address("a") to 0, tab.restoration()!!.run { address to current })
    }

    @Test fun thePlaceIsThatOfThePageThatIsThere() {
        start()
        val tab = tab("a")
        show(tab)
        page(0).comes()
        page(0).placed("[0,700,5000,[[\"k\",\"v\"]]]")
        page(0).placed("[0,800,5000]")
        val kept = tab.restoration()!!
        assertEquals(ScrollPlace(0.0, 800.0, 5000.0), kept.scroll)
        assertEquals("[[\"k\",\"v\"]]", kept.storage?.values, "it said nothing of it")
        show(null)
        pool.giveBackMemory()
        assertEquals(kept, tab.restoration(), "also without its view")
        show(tab)
        assertEquals(listOf(0.0, 800.0), page(1).given?.script()?.get("scroll"))
        page(1).comes()
        page(1).goesTo("https://a.example/2")
        assertNull(tab.restoration()!!.run { scroll ?: storage }, "the same site, another page")
        page(1).placed("[0,0,800,[]]")
        assertNull(tab.restoration()!!.storage, "the site has emptied it")
        page(1).placed("[0,0,800,[[\"k\",\"v\"]]]", origin = "null")
        assertNull(tab.restoration()!!.storage)
        page(1).placed("[0,0,800,[[\"k\",\"v\"]]]")
        page(1).goesTo(address("b"))
        assertNull(tab.restoration()!!.storage, "that of another site")
        val given = page(1).given
        page(1).placed("[0,3,800]")
        tab.load(address("x"))
        assertSame(given, page(1).given, "a view with a page gets nothing more")
    }

    @Test fun whatIsKeptGoesWithItsAddressAndItsSite() {
        start()
        val tab = tab("a")
        show(tab)
        page(0).comes()
        page(0).placed("[0,700,5000,[[\"k\",\"v\"]]]")
        tab.load(address("a"))
        assertNull(page(0).given, "the page is there, and somebody asks for it anew")
        page(0).comes()
        page(0).placed("[0,700,5000,[[\"k\",\"v\"]]]")
        page(0).placed("[0,700,5000,[[\"k\",\"w\"]]]")
        assertEquals("[[\"k\",\"w\"]]", tab.restoration()!!.storage?.values)
        page(0).rewrites("https://a.example/2")
        assertEquals(null to "[[\"k\",\"w\"]]", tab.restoration()!!.run { scroll to storage?.values }, "the place was that of another address")
        page(0).rewrites(address("b"))
        assertNull(tab.restoration()!!.storage)
    }

    @Test fun thePageThatIsThereIsTheStoredOne() {
        start()
        val tab = tab("a")
        show(tab)
        page(0).comes("Heron")
        tab.load(address("b"))
        assertEquals(address("a"), tab.stored().first)
        page(0).comes("Egret")
        assertEquals(address("b") to "Egret", tab.stored())
    }

    /** Its scripts may speak before the engine says that it is there, and it may never be. */
    @Test fun aPageOfAnotherSiteSaysNothingOfTheOneThatIsThere() {
        start()
        val tab = tab("a")
        show(tab)
        page(0).comes()
        page(0).placed("[0,700,5000,[[\"k\",\"v\"]]]")
        val kept = tab.restoration()
        page(0).placed("[0,0,800,[[\"o\",\"o\"]]]", origin = "https://b.example")
        assertEquals(kept, tab.restoration())
    }

    @Test fun aNewPageHasNothingOfTheOneBefore() {
        start()
        val tab = tab("a")
        show(tab)
        page(0).comes()
        page(0).placed("[0,700,5000,[[\"k\",\"v\"]]]")
        page(0).goesTo("https://a.example/2")
        assertNull(tab.restoration()!!.run { scroll ?: storage }, "nobody knows what it did with it")
        page(0).events.died()
        tab.reload()
        assertNull(page(1).given)
    }

    @Test fun nothingOfAFormsPageIsKept() {
        start()
        val tab = tab("a")
        show(tab)
        page(0).comes()
        page(0).goesTo("https://a.example/sent", isForm = true)
        page(0).placed("[0,700,5000,[[\"k\",\"v\"]]]")
        assertEquals("https://a.example/sent" to null, tab.restoration()!!.run { address to (scroll ?: storage) })
    }

    @Test fun aTabTellsWhenThereIsSomethingToWrite() = runBlocking {
        start()
        val tab = tab("a")
        var changes = 0
        tab.changes = { changes++ }
        show(tab)
        page(0).comes()
        assertTrue(changes > 0)
        changes = 0
        page(0).placed("[0,5,800]")
        assertEquals(1, changes)
        page(0).place = "[0,7,800,[]]"
        assertEquals(7.0, tab.freshRestoration(1.seconds)!!.scroll!!.y)
        assertEquals(1, changes, "the answer to a question is no news: it would be asked for ever")
        page(0).place = null
        assertEquals(7.0, tab.freshRestoration(20.milliseconds)!!.scroll!!.y, "a busy page is not waited for")
    }

    // --- Clear History and Data ---

    private val me = setOf(Profile.defaultID)
    private fun clears(end: Instant? = null) = runBlocking { pool.clearWebsites(me, end) }
    private val regulars get() = profiles.known.filter { it.startsWith("regular.") }

    @Test fun aClearBringsThePagesBackInANewProfile() {
        privately()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes()
        page(0).goesTo(address("c"))
        page(0).events.placed(PagePlace(ScrollPlace(0.0, 700.0, 3000.0), """[["k","v"]]"""), "https://c.example", isAsked = true)
        show(b)
        page(1).comes()
        val hidden = privateTab("p")
        show(hidden)
        page(2).comes()
        val old = engine.profiles[0]
        var areGone = false
        profiles.whenWiped = { if (it == old) areGone = page(0).isClosed && page(1).isClosed }
        engine.heard()
        assertEquals(emptySet<ProfileID>(), clears())
        assertTrue(areGone, "no view writes into it after the wipe")
        assertEquals(listOf(old, old), engine.profiles.take(2))
        val new = engine.profiles[3]
        assertTrue(new != old && new in regulars)
        assertEquals(listOf("loads ${address("b")}"), engine.heard().filter { "loads" in it }.map { it.substringAfter("page 3 ") }, "the one on the screen alone")
        assertFalse(page(2).isClosed, "private tabs stay")
        show(a)
        assertEquals("c back=true forward=false", a.reach)
        assertEquals(true to address("c"), page(4).wasReturn to page(4).address)
        val kept = a.keptFor(address("c"))!!
        assertEquals(700.0 to null, kept.scroll?.y to kept.storage)
        a.goBack()
        assertEquals(address("a"), page(4).address)
    }

    /** Never sent again, and not left in the old profile either. */
    @Test fun aFormsPageHasExpiredAfterAClear() {
        privately()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes()
        page(0).goesTo(address("f"), isForm = true)
        show(b)
        page(1).comes()
        page(1).goesTo(address("g"), isForm = true)
        engine.heard()
        clears()
        assertTrue(b.state.value.isExpired)
        show(a)
        assertTrue(a.state.value.isExpired)
        assertTrue(engine.heard().none { "loads" in it })
        a.goBack()
        assertEquals(listOf("loads ${address("a")}"), engine.heard().filter { "loads" in it }.map { it.substringAfter("page 2 ") })
    }

    @Test fun withoutANewProfileNoPageIsTouched() {
        privately()
        show(tab("a"))
        page(0).comes()
        engine.heard()
        profiles.wipesWork = false
        assertEquals(me, clears())
        assertEquals(emptyList<String>() to 1, engine.heard() to engine.pages.size)
    }

    /** What was not emptied is emptied later, and the sign-ins since then stay. */
    @Test fun aFailedWipeIsFinishedWithoutAnotherTurn() {
        privately()
        show(tab("a"))
        page(0).comes()
        val old = engine.profiles[0]
        profiles.whenWiped = { profiles.wipesWork = it != old }
        assertEquals(me, clears())
        val new = engine.profiles[1]
        profiles.whenWiped = {}
        profiles.wipesWork = true
        profiles.wiped.clear()
        engine.heard()
        assertEquals(emptySet<ProfileID>(), clears(end = Instant.fromEpochMilliseconds(0)))
        assertEquals(listOf(old) to emptyList<String>(), profiles.wiped to engine.heard())
        assertEquals(emptySet<ProfileID>(), clears(end = Clock.System.now() + 1.days))
        assertTrue(new in profiles.wiped, "it is from before that clear")
    }

    @Test fun whatWasAskedForComesInTheNewProfile() {
        privately()
        val a = tab("a")
        show(a)
        page(0).comes()
        a.load(address("z"))
        var readersGone = 0
        pool.auxiliaryView(AuxiliarySlot(), ScriptView.READER) { readersGone++ }
        clears()
        assertEquals(address("z") to true, page(1).address to page(0).isClosed)
        assertEquals(1 to 0, readersGone to pool.auxiliaryCount)
    }

    /** A tab may lose its view after the number of the clear was raised and before the turn. */
    @Test fun aTabWithoutAViewForgetsItsStorageToo() {
        privately()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes()
        page(0).events.placed(PagePlace(ScrollPlace(0.0, 700.0, 3000.0), """[["k","v"]]"""), "https://a.example", isAsked = true)
        show(b)
        page(1).comes()
        pool.giveBackMemory()
        assertTrue(page(0).isClosed && a.restoration()?.storage != null)
        clears()
        assertEquals(700.0 to null, a.restoration()?.run { scroll?.y to storage })
        assertNull(a.keptFor(address("a"))?.storage)
    }

    /** It was there before the clear, so it is no visit now. */
    @Test fun aPageIsNoVisitAgainAfterAnotherThatNeverCame() {
        privately()
        val a = pool.makeTab(address = address("a"), isNew = true)
        show(a)
        page(0).comes()
        page(0).events.visited(address("a"), "A")
        a.load(address("b"))
        a.stop()
        clears()
        assertEquals(address("a") to true, page(1).run { address to wasReturn })
    }

    private fun tells(page: Int, value: String) = page(page).events.placed(PagePlace(ScrollPlace(0.0, 700.0, 3000.0), """[["k","$value"]]"""), "https://a.example", isAsked = true)

    /** With a new profile in the note a later finish would not raise it either, and what the old page has stored would count on. */
    @Test fun aNumberThatCannotBeRaisedIsAFailure() {
        privately()
        val a = tab("a")
        show(a)
        page(0).comes()
        val before = regulars
        assertEquals(me, runBlocking { pool.clearWebsites(me) { false } })
        assertEquals(before to false, regulars to page(0).isClosed)
        assertThrows(IllegalStateException::class.java) { val _ = runBlocking { pool.clearWebsites(me) { error("broken") } } }
        tells(0, "v")
        assertNotNull(a.restoration()?.storage, "the page goes on as before")
        assertEquals(emptySet<ProfileID>(), clears())
        assertTrue(page(0).isClosed)
    }

    /** It would be stored with the number of after the clear. */
    @Test fun whatAPageTellsAfterTheNumberWasRaisedIsNotKept() {
        privately()
        val a = tab("a")
        show(a)
        page(0).comes()
        var kept: PageStorage? = PageStorage("", "")
        val _ = runBlocking {
            pool.clearWebsites(me) {
                tells(0, "v")
                kept = a.restoration()?.storage
                true
            }
        }
        assertNull(kept)
    }

    @Test fun theViewMadeAheadLeavesTheOldProfileToo() {
        privately()
        show(tab("a"))
        page(0).comes()
        pool.warmUp()
        clears()
        assertTrue(page(1).isClosed)
        assertEquals(listOf(address("a")), engine.pages.filter { !it.isClosed }.map { it.address })
    }

    @Test fun nothingIsEmptiedInTheTurnInWhichTheLastViewGoes() = runBlocking {
        privately()
        show(tab("a"))
        page(0).comes()
        val old = engine.profiles[0]
        profiles.wiped.clear()
        val clear = async(start = CoroutineStart.UNDISPATCHED) { pool.clearWebsites(me) }
        assertEquals(true to false, page(0).isClosed to (old in profiles.wiped))
        assertEquals(emptySet<ProfileID>(), clear.await())
        assertTrue(old in profiles.wiped)
    }

    /** The pane lets one fade out, and until then it writes into its profile. */
    @Test fun aClearWaitsForAViewThatFadesOut() = runBlocking {
        privately()
        show(tab("a"))
        page(0).comes()
        val old = engine.profiles[0]
        val slot = AuxiliarySlot()
        val _ = pool.auxiliaryView(slot, ScriptView.READER)
        val view = engine.auxiliaries.single().also { it.isOnScreen = true }
        pool.release(slot)
        profiles.wiped.clear()
        val clear = async(start = CoroutineStart.UNDISPATCHED) { pool.clearWebsites(me) }
        repeat(20) { yield() }
        assertFalse(old in profiles.wiped || clear.isCompleted)
        view.goes()
        assertEquals(emptySet<ProfileID>(), clear.await())
        assertTrue(old in profiles.wiped)
    }

    /** On the screen it stands there as an error page, and would be loaded again. */
    @Test fun whatFailedBehindAnotherTabIsNotAskedForByAClear() {
        privately()
        val (a, b) = tabs("a", "b")
        show(a)
        page(0).comes()
        a.load(address("x"))
        page(0).fails(failure("x"))
        show(b)
        page(1).comes()
        val count = engine.pages.size
        clears()
        assertEquals(listOf(address("b")), engine.pages.drop(count).mapNotNull { it.address })
    }

    /** What is finished before the first page may take long too, and the words go once it is done. */
    @Test fun whoeverWaitsForAClearAtTheStartIsToldOnceTheLimitIsOver() {
        show(tab("a"))
        var goes = {}
        pool.prepare(beforePages = { goes = it })
        engine.isThere()
        time.pass(FixedChoices.engineStartLimit)
        assertEquals(EngineTrouble.DoesNotStart to 0, pool.trouble.value to engine.pages.size)
        goes()
        assertEquals(null to 1, pool.trouble.value to engine.pages.size)
    }

    /** After an end of the process in the middle of a clear. */
    @Test fun noPageLoadsBeforeAClearIsFinished() {
        pool.end()
        pool = EnginePool(engine, time, FakeShell(), profiles.gate)
        var goes: (() -> Unit)? = null
        pool.prepare(beforePages = { goes = it })
        show(tab("a"))
        engine.isThere()
        assertEquals(0, engine.pages.size)
        assertEquals(emptySet<ProfileID>(), clears())
        assertEquals(0, engine.pages.size)
        goes!!()
        assertEquals(regulars.maxBy { it.substringAfterLast('.').toInt() }, engine.profiles.single())
    }

    @Test fun anEngineThatDoesNotStartClearsNothing() {
        pool.prepare()
        engine.isThere(EngineTrouble.DoesNotStart)
        assertEquals(me, clears())
    }

    // --- Pages that are no tab's ---

    /** iOS: `auxiliarySlotsHoldAndReleaseTheirWebView`. */
    @Test fun aSlotHoldsOneViewUntilItIsReleased() {
        val (page, sidePane) = AuxiliarySlot() to AuxiliarySlot()
        assertNull(assertDoesNotThrow("the engine is not there yet") { pool.auxiliaryView(page, ScriptView.READER) })
        start()
        val first = pool.auxiliaryView(page, ScriptView.READER)
        assertSame(engine.auxiliaries.single(), first)
        assertEquals(ScriptView.READER to 1, engine.auxiliaries[0].kind to pool.auxiliaryCount)
        assertFalse(engine.auxiliaries[0].isPrivate)
        pool.auxiliaryView(page, ScriptView.READER)
        assertEquals(listOf(true, false) to 1, engine.auxiliaries.map { it.isClosed } to pool.auxiliaryCount, "a slot holds one view")
        pool.auxiliaryView(sidePane, ScriptView.PREVIEW)
        assertEquals(2, pool.auxiliaryCount)
        pool.release(page)
        pool.release(page)
        assertEquals(listOf(true, true, false) to 1, engine.auxiliaries.map { it.isClosed } to pool.auxiliaryCount)
        pool.release(sidePane)
        assertEquals(0, pool.auxiliaryCount)
        assertEquals(0, pool.pageCount, "none became a tab")
        assertNull(pool.auxiliaryView(page, ScriptView.READER, isPrivate = true), "without a private session there is none")
        assertThrows(IllegalArgumentException::class.java) { pool.auxiliaryView(page, ScriptView.READER, profile = java.util.UUID.randomUUID()) }
    }

    /** The process is that of the tabs. A view that was released and fades out dies too, and that is nobody's any more. */
    @Test fun aSlotIsEmptyOnceItsProcessIsGone() {
        start()
        val slot = AuxiliarySlot()
        var deaths = 0
        pool.auxiliaryView(slot, ScriptView.READER) { deaths++ }
        pool.auxiliaryView(slot, ScriptView.READER) { deaths++ }
        val (old, new) = engine.auxiliaries
        old.died()
        assertEquals(Triple(0, 1, false), Triple(deaths, pool.auxiliaryCount, new.isClosed))
        new.died()
        assertEquals(Triple(1, 0, true), Triple(deaths, pool.auxiliaryCount, new.isClosed))
    }

    // --- The choices of page appearance ---

    @Test fun everyPageHearsOfAnotherChoiceAndTheSeenOnesSayWhenTheyShowIt() {
        start()
        pool.warmUp()
        val (a, b, c) = tabs("a", "b", "c")
        for (tab in listOf(a, b, c)) show(tab)
        show(b, c)
        engine.said.clear()
        val told = mutableListOf<Boolean>()
        pool.appearancesChanged { told += it }
        assertEquals(2, engine.said.count { it.endsWith("has other choices") }, "${engine.said}")
        assertEquals(engine.pages.size - 2, engine.said.count { it.endsWith("has other choices, unseen") }, "${engine.said}")
        val seen = engine.pages.mapNotNull { it.shows }
        seen[0](true)
        assertEquals(emptyList<Boolean>(), told)
        seen[1](false)
        assertEquals(listOf(false), told, "one of them cannot tell")
        pool.appearancesChanged { told += it }
        engine.pages.mapNotNull { it.shows }.forEach { it(true) }
        assertEquals(listOf(false, true), told)
    }

    @Test fun theOneMadeAheadHearsOfAnotherChoice() {
        start()
        window
        pool.warmUp()
        assertEquals(1, engine.pages.size)
        engine.said.clear()
        pool.appearancesChanged()
        assertEquals(1, engine.said.count { it.endsWith("has other choices, unseen") }, "${engine.said}")
    }

    @Test fun nobodyWaitsForAWindowThatIsNotSeen() {
        start()
        show(tab("a"))
        window.isSeen = false
        var told = 0
        pool.appearancesChanged { told++ }
        assertEquals(1 to true, told to (engine.pages[0].shows == null))
    }
}

package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.doorWait
import com.plainbrowser.core.shared.LinkOrigin
import com.plainbrowser.core.shared.PlainCommand
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a door ends and the window comes, by a clock that only the test moves. */
class DoorTests {
    private val began = 5_000.milliseconds
    private var time = began
    private val due = HashMap<DoorTurn, Pair<Duration, () -> Unit>>()
    private var isInUse = false
    /** What happened, and how long after the beginning. */
    private val seen = ArrayList<String>()
    private fun saw(what: String) { seen += "${(time - began).inWholeMilliseconds} $what" }
    private var refuses = false
    private var isSlow = false
    private var hasNoWindow = false
    private val slow = ArrayDeque<() -> Unit>()
    private val keeper = DoorKeeper({ time }, { turn, at, act -> due[turn] = at to act }, { read, answer -> if (isSlow) slow += { answer(read()) } else answer(read()) }, { isInUse }, { all, mayCome ->
        if (all.isNotEmpty()) saw(all.joinToString(" ", postfix = if (mayCome) "" else " behind") { (it.command as PlainCommand.Open).url })
        askers += asker()
        check(!refuses)
        if (mayCome) hasNoWindow = false
        !hasNoWindow
    }, { saw("look") })

    /** The door in front each time that something was handed over. */
    private val askers = ArrayList<OneDoor?>()
    private fun asker(): OneDoor? = keeper.front

    private inner class Door(val name: String) : OneDoor {
        var hasLeft = false
        override fun leave() { hasLeft = true; saw("$name leaves") }
    }

    private fun brings(link: String) = keeper.brought { PlainCommand.Open(link, LinkOrigin.OtherApp) }

    /** As Android makes one, all in one turn. */
    private fun opens(name: String, vararg links: String): Door = Door(name).also { door ->
        keeper.opened(door)
        links.forEach { brings(it) }
        comes(door)
    }

    private fun comes(door: Door) {
        keeper.resumed(door)
        keeper.topChanged(door, isTop = true)
    }

    /** A window comes over it. */
    private fun covered(door: Door) { keeper.paused(door); isInUse = true }

    /** Time passes, and what is due happens on its way. */
    private fun pass(milliseconds: Int) {
        val end = time + milliseconds.milliseconds
        var turns = 0
        while (true) {
            assertTrue("it never comes to rest", ++turns < 1_000)
            val (turn, next) = due.entries.minByOrNull { it.value.first }?.toPair()?.takeIf { it.second.first <= end } ?: break
            due -= turn
            time = maxOf(time, next.first)
            next.second()
        }
        time = end
    }

    /** Whoever ends the process asks: a link must not be lost on its way from the door to the queue, also when the door was left while it is read. */
    @Test fun itIsIdleOnlyWithNothingOnItsWay() {
        assertTrue(keeper.isIdle)
        isSlow = true
        val door = opens("door", "a")
        assertFalse("a door is there", keeper.isIdle)
        keeper.closed(door)
        assertFalse("it is still being read", keeper.isIdle)
        slow.removeFirst()()
        assertFalse("it waits", keeper.isIdle)
        isInUse = true
        pass(0)
        assertEquals("0 a", seen.last())
        // The window closes before the look at other doors, which then has nobody to come for.
        assertTrue(keeper.isIdle)
        isInUse = false
        pass(300)
        assertEquals("0 a", seen.last())
        assertTrue(keeper.isIdle)
    }

    @Test fun oneLinkWaitsForNothing() {
        val door = opens("door", "a")
        assertEquals("what stands in the line comes first", emptyList<String>(), seen)
        pass(0)
        assertEquals("the door goes before the window comes", listOf("0 door leaves", "0 a"), seen)
        assertEquals("Android has to be told who asks for a new window", listOf(door), askers)
        covered(door)
        assertNull("it is no longer in front", keeper.front)
        keeper.closed(door)
        pass(299)
        assertEquals(2, seen.size)
        pass(1)
        assertEquals("300 look", seen.last())
        pass(10_000)
        keeper.windowInUse()
        pass(10_000)
        assertEquals("once", 3, seen.size)
    }

    @Test fun whatStandsInTheLineComesAlong() {
        val door = opens("door", "a", "b")
        brings("c")
        pass(0)
        assertEquals(listOf("0 door leaves", "0 a b c"), seen)
    }

    @Test fun aBurstWaitsUntilItIsQuiet() {
        val first = opens("first", "a")
        pass(50)
        covered(first)
        opens("second", "b")
        pass(60)
        brings("c")
        pass(99)
        assertEquals(listOf("0 first leaves", "0 a"), seen)
        pass(1)
        assertEquals(listOf("210 second leaves", "210 b c"), seen.drop(2))
    }

    @Test fun aBurstIsOverAfterHalfASecond() {
        covered(opens("first", "a").also { pass(0) })
        pass(499)
        covered(opens("second", "b"))
        pass(99)
        assertEquals("still one", false, "598 b" in seen || "499 b" in seen)
        pass(1)
        assertEquals("599 b", seen.last())
        pass(500)
        opens("third", "c")
        pass(0)
        assertEquals("1099 c", seen.last())
    }

    /** The window comes a fixed time after the first link that waits, whatever still comes. No link is lost or goes before another. */
    @Test fun aFloodWithoutAPause() {
        val waits = FLOOD_WAIT
        var door = opens("door", "0")
        pass(40)
        for (link in 1..60) {
            if (door.hasLeft) door = opens("door", "$link") else brings("$link")
            pass(40)
        }
        pass(1_000)
        // Android brings the door that is left forward, as the look asks.
        if (!door.hasLeft) comes(door)
        pass(0)
        val windows = seen.filter { "leaves" !in it && "look" !in it }
        val times = windows.map { it.substringBefore(' ').toInt() }
        val ends = seen.filter { "leaves" in it }.map { it.substringBefore(' ').toInt() }
        assertEquals("the first door and the last", 2, ends.size)
        assertTrue("$ends: none ends while links come", ends.last() > 40 * 60)
        // Each begins with the first link after the one before.
        times.zipWithNext().dropLast(1).forEach { (one, next) -> assertTrue("$times", next - one in waits..waits + 40) }
        assertEquals((0..60).map { "$it" }, windows.flatMap { it.split(' ').drop(1) })
    }

    /** They come faster than the main thread gets to its line: the window is not put off with each of them. */
    @Test fun aFloodThatNeverLetsTheLineEnd() {
        val door = opens("door", "0")
        repeat(1_000) {
            time += 1.milliseconds
            brings("$it")
        }
        assertTrue("${due[DoorTurn.Hand]!!.first - began}", due[DoorTurn.Hand]!!.first - began <= FLOOD_WAIT.milliseconds)
    }

    // What is refused

    /** No window, no look, and no burst for the next one. */
    @Test fun aRefusedIntentEndsItsDoor() {
        val door = opens("door")
        pass(0)
        assertEquals(listOf("0 door leaves"), seen)
        keeper.paused(door)
        keeper.closed(door)
        pass(10_000)
        assertEquals("nobody looks for a door", 1, seen.size)
        opens("next", "a")
        pass(0)
        assertEquals("10000 a", seen.last())
    }

    /** The door is there while its address is read, and the wait begins when that is known. */
    @Test fun whatTakesTimeToRead() {
        isSlow = true
        val door = opens("door", "a", "b")
        pass(40)
        assertEquals(emptyList<String>(), seen)
        slow.removeFirst()()
        pass(0)
        slow.removeFirst()()
        pass(100)
        assertEquals(listOf("40 door leaves", "40 a", "140 b"), seen)
        assertTrue(door.hasLeft)
    }

    /** Refused after a while: only then does its door go, with nothing behind it. */
    @Test fun whatIsRefusedAfterAWhile() {
        isSlow = true
        val door = Door("door")
        keeper.opened(door)
        keeper.brought { null }
        comes(door)
        pass(40)
        assertEquals(emptyList<String>(), seen)
        slow.removeFirst()()
        pass(1_000)
        assertEquals(listOf("40 door leaves"), seen)
    }

    /** Another app covered it at once. A link may wait for it in Android already, so it goes only when it has been in front. */
    @Test fun aRefusedOneThatIsCovered() {
        val door = opens("door")
        keeper.paused(door)
        pass(1_000)
        assertEquals(emptyList<String>(), seen)
        isInUse = true
        keeper.windowInUse()
        pass(300)
        assertEquals(listOf("1300 look"), seen)
        isInUse = false
        brings("a")
        comes(door)
        pass(100)
        assertEquals(listOf("1300 door leaves", "1300 a"), seen.drop(1))
    }

    /** The door comes to the front for each of them, and the wait does not get longer. */
    @Test fun refusedOnesInABurst() {
        covered(opens("first", "a").also { pass(0) })
        pass(20)
        val door = opens("second", "b")
        repeat(4) {
            pass(20)
            keeper.paused(door)
            comes(door)
        }
        pass(20)
        assertEquals("120 b", seen.last())
    }

    // Doors that are covered, made anew, or two

    /** A window has covered it: what still waits for it in Android would go with it. Brought forward again, it hands over and goes. */
    @Test fun aCoveredDoorIsNotEnded() {
        val door = opens("door", "a")
        covered(door)
        pass(300)
        assertEquals(listOf("0 a", "300 look"), seen)
        isInUse = false
        brings("b")
        comes(door)
        pass(100)
        assertEquals(listOf("400 door leaves", "400 b"), seen.drop(2))
    }

    @Test fun bothDoorsAtOnce() {
        val links = opens("links", "a")
        keeper.paused(links)
        val rows = opens("rows", "b")
        pass(0)
        assertEquals(listOf("0 rows leaves", "0 a b"), seen)
        covered(rows)
        keeper.closed(rows)
        pass(300)
        assertEquals("300 look", seen.last())
        isInUse = false
        comes(links)
        pass(0)
        assertEquals("the first one goes too", "300 links leaves", seen.last())
    }

    /** The phone is turned or folded while the links of a burst wait. */
    @Test fun aDoorMadeAnewWhileItWaits() {
        covered(opens("first", "a").also { pass(0) })
        pass(50)
        val old = opens("old", "b")
        pass(50)
        keeper.paused(old)
        keeper.closed(old)
        opens("new")
        brings("c")
        pass(1_000)
        assertEquals(listOf("200 new leaves", "200 b c"), seen.slice(2..3))
    }

    /** It was never in front: its link comes all the same. */
    @Test fun aDoorThatNeverComesToTheFront() {
        isInUse = true
        val door = Door("door")
        keeper.opened(door)
        brings("a")
        pass(0)
        keeper.closed(door)
        assertEquals(listOf("0 a"), seen)
    }

    // The person has gone to another app

    @Test fun nothingComesUpOverAnotherApp() {
        val first = opens("first", "a").also { pass(0) }
        keeper.paused(first)
        pass(50)
        val door = opens("second", "b")
        keeper.paused(door)
        pass(10_000)
        assertEquals("no look either", listOf("150 b behind"), seen.drop(2))
        // Back in Plain: now the door that is left hands over and goes.
        isInUse = true
        keeper.windowInUse()
        pass(300)
        assertEquals("10350 look", seen.last())
    }

    /** It is in front beside another app, which the person uses: the link waits for the word that they are at the door, and then goes behind. */
    @Test fun besideAnotherApp() {
        val door = opens("door", "a")
        keeper.topChanged(door, isTop = false)
        pass(499)
        assertEquals(emptyList<String>(), seen)
        pass(1)
        assertEquals("it has a window, so the door may go", listOf("500 a behind", "500 door leaves"), seen)
    }

    /** Android says that the person is at the door a moment after it is in front. */
    @Test fun theWordComesLate() {
        val door = Door("door")
        keeper.opened(door)
        brings("a")
        keeper.resumed(door)
        pass(120)
        keeper.topChanged(door, isTop = true)
        pass(0)
        assertEquals(listOf("120 door leaves", "120 a"), seen)
    }

    /** Nothing took the link, so its door stays, and asks for the window when the person is at it again. */
    @Test fun aDoorWithALinkThatHasNoWindow() {
        hasNoWindow = true
        for (isInFront in listOf(false, true)) {
            seen.clear()
            val door = opens("door", "a")
            if (isInFront) keeper.topChanged(door, isTop = false) else keeper.paused(door)
            pass(1_000)
            assertEquals("the door stays", listOf("behind"), seen.map { it.substringAfterLast(' ') })
            comes(door)
            pass(0)
            assertTrue("$seen", door.hasLeft && !hasNoWindow)
            keeper.closed(door)
            hasNoWindow = true
        }
    }

    /** The next link comes after the end of its door was planned, and is still being read: that door may not end yet. */
    @Test fun aLinkForADoorThatIsAboutToEnd() {
        val door = opens("door")
        isSlow = true
        brings("a")
        pass(100)
        assertEquals(emptyList<String>(), seen)
        slow.removeFirst()()
        pass(0)
        assertEquals(listOf("100 door leaves", "100 a"), seen)
    }

    /** What fails on its way is not handed over a second time with the next link. */
    @Test fun aHandOverThatFails() {
        refuses = true
        opens("door", "a")
        assertTrue(runCatching { pass(0) }.isFailure)
        refuses = false
        pass(1_000)
        opens("next", "b")
        pass(0)
        assertEquals("b", seen.last().substringAfter(' '))
    }

    private companion object { val FLOOD_WAIT = FixedChoices.doorWait.inWholeMilliseconds.toInt() }
}

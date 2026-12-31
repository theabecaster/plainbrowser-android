package com.plainbrowser.app

import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.shared.PlainCommand
import java.util.TreeMap
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The doors, their keeper, the queue and the windows together, with Android's part played by chance. After each step no link has run twice and no window has
 * come forward while the person was elsewhere. In the end each link has run once and no door is left.
 */
class DoorWalkTests {
    private val seeds = 3_000

    @Test fun noLinkIsLostAndNothingComesUnasked() = runBlocking {
        val seen = TreeMap<String, Int>()
        for (seed in 0 until seeds) withTimeout(30.seconds) { runProcess({ awaitCancellation() }) { Walk(this, this@runBlocking, seed, seen).run() } }
        for (what in STEPS) assertTrue("$what: $seen, or the walks prove nothing", (seen[what] ?: 0) >= seeds / 10)
    }

    /** What Android knows of a door. */
    private inner class Door(val walk: Walk, val kind: Int) : OneDoor {
        /** They came while it was covered. They go with it if it ends. */
        val pending = ArrayList<String>()
        var isResumed = false
        var hasLeft = false
        override fun leave() {
            holds(!hasLeft) { walk.wrong("a door ends twice") }
            holds(pending.isEmpty()) { walk.wrong("a door ends with links that wait for it") }
            hasLeft = true
            walk.story += "[a door ends]"
            walk.ending += this
        }
    }

    private class Place(val id: WindowID, val screen: Screen)

    private inner class Walk(val app: AppProcess, val scope: CoroutineScope, val seed: Int, val seen: MutableMap<String, Int>) {
        val random = Random(seed)
        val story = ArrayList<String>()
        fun wrong(what: String) = "seed $seed: $what after ${story.joinToString()}"
        fun tell(what: String) { story += what; seen.merge(what, 1, Int::plus) }

        // Android's side. The person is at a door, at a window, or at another app when both are null.
        var topDoor: Door? = null
        var topWindow: Place? = null
        val doors = ArrayList<Door>()
        /** Ended, and Android has not said yet that they are gone. */
        val ending = ArrayList<Door>()
        val windows = ArrayList<Place>()
        val waking = ArrayList<Pair<Int, WindowID?>>()
        val launches = ArrayList<Delivery>()
        val asleep = HashMap<Int, WindowID>()
        val screens = ArrayList<Screen>()
        var task = 0

        var time = 5_000.milliseconds
        val due = HashMap<DoorTurn, Pair<Duration, () -> Unit>>()
        val reads = ArrayDeque<() -> Unit>()
        var sent = 0
        /** Handed over while the person was at Plain, or waiting then. */
        val allowed = HashSet<String>()
        val handed = LinkedHashSet<String>()
        var asksForDoors = false
        val ran get() = screens.flatMap { it.got }.map { (it as PlainCommand.Open).url }
        val isAtPlain get() = topDoor != null || topWindow != null

        val keeper = DoorKeeper({ time }, { turn, at, act -> due[turn] = at to act }, { read, answer -> reads += { answer(read()) } }, app.registry::isInUse, { all, mayCome ->
            holds(mayCome == isAtPlain) { wrong("the keeper takes the person to be ${if (mayCome) "at Plain" else "elsewhere"}") }
            story += "[${all.size} handed over${if (mayCome) "" else " behind"}]"
            handed += all.map { (it.command as PlainCommand.Open).url }
            if (mayCome) allowed += handed - ran.toSet()
            val opened = app.phone.opened.size
            comesForward(mayCome) { app.registry.commands.add(all, mayCome) }.also {
                holds(opened == app.phone.opened.size || topWindow != null || asker() != null) { wrong("no door asks for the new window, and Android may refuse it") }
            }
        }, {
            holds(topWindow != null) { wrong("doors come up over another app") }
            asksForDoors = true
            story += "[doors asked]"
        })

        fun asker(): OneDoor? = keeper.front

        /** Does [act], in which a window may come forward only if [may]. */
        fun <T> comesForward(may: Boolean, act: () -> T): T {
            val forward = app.phone.forward.size
            val opened = app.phone.opened.size
            val result = act()
            holds(may || forward == app.phone.forward.size && opened == app.phone.opened.size) { wrong("a window comes forward unasked") }
            if (forward < app.phone.forward.size) story += "[forward ${app.phone.forward.drop(forward)}]"
            if (opened < app.phone.opened.size) story += "[a new window asked for]"
            for (at in app.phone.forward.drop(forward)) waking += at to asleep.remove(at)
            launches += app.phone.opened.drop(opened)
            return result
        }

        // What the person and Android do

        fun leavesTop() {
            topDoor?.let { keeper.topChanged(it, isTop = false) }
            topWindow?.let { app.registry.unused(it.id) }
            topDoor = null
            topWindow = null
        }

        fun coversDoors() = doors.filter { it.isResumed }.forEach {
            it.isResumed = false
            keeper.paused(it)
        }

        fun uses(place: Place) {
            leavesTop()
            coversDoors()
            topWindow = place
            app.registry.used(place.id)
            keeper.windowInUse()
        }

        fun brings(address: String) = keeper.brought {
            if (address == REFUSED) null else link(address)
        }

        fun comes(door: Door, isAtIt: Boolean = true) {
            leavesTop()
            coversDoors()
            door.pending.toList().also { door.pending.clear() }.forEach(::brings)
            door.isResumed = true
            keeper.resumed(door)
            if (isAtIt) isAt(door)
        }

        fun isAt(door: Door) {
            leavesTop()
            topDoor = door
            keeper.topChanged(door, isTop = true)
        }

        fun sends(address: String, kind: Int) {
            val there = doors.firstOrNull { it.kind == kind && !it.hasLeft }
            if (there == null) {
                val door = Door(this, kind).also { doors += it }
                keeper.opened(door)
                brings(address)
                // It may be covered before it was ever in front.
                if (random.nextInt(8) > 0) comes(door, isAtIt = random.nextInt(4) > 0)
            } else if (there.isResumed) brings(address)
            // Android keeps it until the door is in front.
            else if (random.nextInt(3) == 0) there.pending += address
            else { there.pending += address; comes(there, isAtIt = random.nextInt(4) > 0) }
        }

        fun gone(door: Door) {
            ending -= door
            doors -= door
            if (topDoor === door) leavesTop()
            if (door.isResumed) keeper.paused(door)
            door.isResumed = false
            keeper.closed(door)
        }

        fun arrives(at: Int, copy: Delivery?, saved: WindowID?, isFront: Boolean = true) {
            val screen = Screen(at).also { screens += it }
            if (random.nextInt(3) == 0) screen.frame = CompletableDeferred()
            screen.layer = Layer(isOpen = random.nextInt(3) == 0)
            val place = comesForward(false) {
                Place(app.comes(screen, copy, isFront = false, isNewWindow = saved == null && windows.isNotEmpty(), saved = saved?.let { SavedWindow(it, isPrivate = false) }), screen)
            }
            windows += place
            if (isFront) uses(place)
        }

        /** One of the windows that were asked for comes, unless the person has gone on: then it comes behind. */
        fun nextWindow(): Boolean {
            if (launches.isNotEmpty()) arrives(++task, launches.removeAt(0).asCopy(), saved = null)
            else if (waking.isNotEmpty()) waking.removeAt(0).let { (at, saved) ->
                val place = windows.firstOrNull { it.screen.getTaskId() == at && !it.screen.isGoing }
                if (place != null) uses(place)
                // It went after it was asked for: Android makes it anew.
                else (saved ?: asleep.remove(at))?.let { arrives(at, copy = null, it) }
            } else return false
            return true
        }

        fun doorsAsked() {
            if (!asksForDoors) return
            asksForDoors = false
            for (door in doors.filter { !it.hasLeft && !it.isResumed }) comes(door)
        }

        fun ends(place: Place, isClosed: Boolean, isChanging: Boolean) {
            if (topWindow === place) leavesTop()
            windows -= place
            val at = place.screen.getTaskId()
            if (isClosed) app.tasks -= at else asleep[at] = place.id
            comesForward(isClosed && (allowed - ran.toSet()).isNotEmpty()) {
                app.registry.destroyed(place.screen, place.id, isFinishing = isClosed, byApp = isClosed, isChanging = isChanging)
            }
        }

        fun passes(milliseconds: Int) {
            val end = time + milliseconds.milliseconds
            var turns = 0
            app.time += milliseconds.milliseconds
            while (true) {
                holds(++turns < 1_000) { wrong("it never comes to rest") }
                val (turn, next) = due.entries.minByOrNull { it.value.first }?.toPair()?.takeIf { it.second.first <= end } ?: break
                due -= turn
                time = maxOf(time, next.first)
                next.second()
            }
            time = end
        }

        suspend fun step() {
            val place = windows.randomOrNull(random)
            val door = doors.filter { !it.hasLeft }.randomOrNull(random)
            when (random.nextInt(25)) {
                0, 1, 2, 3 -> sends("heron${sent++}", kind = if (random.nextInt(4) == 0) 1 else 0).also { tell("link") }
                4 -> sends(REFUSED, kind = 0).also { tell("refused") }
                5, 6, 7 -> reads.removeFirstOrNull()?.let { it(); tell("read") }
                8 -> { leavesTop(); coversDoors(); tell("another app") }
                9 -> if (topDoor != null) { leavesTop(); tell("another app beside") }
                10 -> door?.let { if (it.isResumed) isAt(it).also { tell("at the door") } else comes(it, random.nextBoolean()).also { tell("the door again") } }
                11 -> place?.takeIf { !it.screen.isGoing }?.let { uses(it); tell("a window") }
                12, 13 -> passes(random.nextInt(600)).also { tell("time") }
                14 -> ending.randomOrNull(random)?.let { gone(it); tell("a door has gone") }
                15, 20 -> if (nextWindow()) tell("the window comes")
                16, 21, 22 -> place?.let {
                    if (it.screen.isGoing || random.nextInt(3) == 0) ends(it, isClosed = true, isChanging = false).also { tell("closed") }
                    else random.nextBoolean().let { isChanging -> ends(it, isClosed = false, isChanging); tell(if (isChanging) "for a change" else "for memory") }
                }
                17 -> place?.let { it.screen.isGoing = true; if (topWindow === it) leavesTop(); tell("going") }
                18 -> place?.screen?.let { it.frame?.complete(Unit); it.layer.goes() }
                19, 23, 24 -> asleep.keys.randomOrNull(random)?.let { at -> arrives(at, copy = null, asleep.remove(at), isFront = random.nextBoolean()); tell("made anew") }
                    ?: door?.takeIf { it.pending.isEmpty() && random.nextInt(3) == 0 }?.let { old ->
                        // A change that a door does not take in its stride.
                        gone(old)
                        Door(this, old.kind).also { doors += it; keeper.opened(it); comes(it) }
                        tell("a door made anew")
                    }
            }
            doorsAsked()
            if (random.nextInt(3) == 0) yield()
            holds(ran.size == ran.toSet().size) { wrong("a link ran twice: $ran") }
        }

        suspend fun run() {
            repeat(random.nextInt(3)) { arrives(++task, copy = null, saved = null) }
            repeat(random.nextInt(10, 60)) { step() }
            tell("quiet:")
            // All that is under way comes, and the person stays where they are.
            repeat(10) {
                while (reads.isNotEmpty()) reads.removeFirst()()
                passes(1_000)
                doorsAsked()
                ending.toList().forEach(::gone)
                windows.filter { it.screen.isGoing }.forEach { ends(it, isClosed = true, isChanging = false) }
                while (nextWindow()) doorsAsked()
            }
            for (door in doors) holds(door !== topDoor) { wrong("the person is left at a door") }
            // Whoever was at Plain when a link was handed over has seen a window for it.
            if ((allowed - ran.toSet()).isNotEmpty()) holds(windows.isNotEmpty() || asleep.isNotEmpty()) { wrong("no window came for ${allowed - ran.toSet()}") }
            // Then they come back to Plain.
            if (windows.isEmpty()) arrives(++task, copy = null, saved = null) else uses(windows.last())
            repeat(10) {
                passes(1_000)
                app.passWaits()
                doorsAsked()
                while (reads.isNotEmpty()) reads.removeFirst()()
                passes(1_000)
                ending.toList().forEach(::gone)
                while (nextWindow()) doorsAsked()
                if (topWindow == null) uses(windows.last())
                for (screen in screens) { screen.frame?.complete(Unit); screen.layer.goes() }
                repeat(20) { yield() }
            }
            assertEquals(wrong("each link once"), List(sent) { "https://heron$it.example/" }.sorted(), ran.sorted())
            assertEquals(wrong("a door is left"), 0, doors.size)
        }
    }

    private fun holds(isSo: Boolean, wrong: () -> String) { if (!isSo) fail(wrong()) }

    private companion object {
        const val REFUSED = ""
        val STEPS = listOf("link", "refused", "read", "another app", "another app beside", "at the door", "the door again", "a window", "time", "a door has gone",
            "the window comes", "closed", "for a change", "for memory", "going", "made anew", "a door made anew")
    }
}

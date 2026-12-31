package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.doorBurst
import com.plainbrowser.core.browsercore.doorLook
import com.plainbrowser.core.browsercore.doorQuiet
import com.plainbrowser.core.browsercore.doorTopWait
import com.plainbrowser.core.browsercore.doorWait
import com.plainbrowser.core.shared.PlainCommand
import kotlin.time.Duration

/** A door, as its keeper sees it. */
interface OneDoor { fun leave() }

/** What the keeper does later. Each has one time: a new one takes its place. */
enum class DoorTurn { Hand, Look }

/**
 * Brings what the doors took to the queue, and ends them, so that Android drops nothing of a burst. It sends a link to a door in front at once, and one for
 * an ended door gets a new door. But a link for a door that a window has just covered waits in Android, and goes with the door when that ends
 * (`ActivityRecord.finishActivityResults`). So a door that brought something is ended only in front, the window comes after that and once for all links, and in
 * a burst not before the links have stopped for a moment. If they do not stop, the window comes after a while over the door, which stays and brings the next
 * ones. A single link waits for nothing.
 *
 * A window may come forward only while the person is at Plain: at a window of it, or at a door, which Android then calls the top one of those in front. Else
 * nothing comes up over the app they are in: what was taken goes to a window that is there, or waits. The door stays with what waits, and when they come to it
 * the window comes.
 *
 * Main thread.
 *
 * @param now the clock of [at]
 * @param at does this at that time, behind all that stands in the main thread's line by then
 * @param aside reads on another thread, one after the other, and answers on this one in the same order. The first address of a process with letters outside
 *   ASCII unpacks a table, which takes longer than a frame
 * @param isInUse a window of Plain's is the one that the person uses
 * @param handOver to the queue. The last value: a window may come forward, for what waits there too. False: something has no window, and none is on its way
 * @param openDoors brings forward each door that is left, so that it hands over and goes
 */
class DoorKeeper(
    private val now: () -> Duration, private val at: (DoorTurn, Duration, () -> Unit) -> Unit,
    private val aside: (() -> PlainCommand?, (PlainCommand?) -> Unit) -> Unit, private val isInUse: () -> Boolean,
    private val handOver: (List<Delivery>, Boolean) -> Boolean, private val openDoors: () -> Unit,
) {
    /** Made, and not ended by the keeper. */
    private val live = LinkedHashSet<OneDoor>()
    /** One that has just ended is in front until Android says otherwise. */
    private val inFront = HashSet<OneDoor>()
    /** Of those, the one that the person is at. Android says so a moment after it is in front, and beside another app perhaps never. */
    private val top = HashSet<OneDoor>()
    /** The one that a new window is started from, even if it has just ended ([TaskOpener.openNew]). */
    val front get() = top.firstOrNull() ?: inFront.firstOrNull()
    /** In the order in which they came, whichever door took them. */
    private val taken = ArrayList<PlainCommand>()
    /** How many are being read. */
    private var reading = 0
    /** When something was handed over last. */
    private var last: Duration? = null
    /** Since when the first of [taken] waits. */
    private var since: Duration? = null
    private var isHandDue = false
    private var isWaitingForTop = false
    /** Links still come: a door that ended now would take some along. */
    private var isBusy = false
    /** A window has come forward, perhaps over a door that Android had not made. Then nobody else sees to that door's link. */
    private var owesLook = false

    /** No door is there, and nothing that one brought is still being read or waits. Not [owesLook]: a door that Android has not made yet stands in its list of tasks, with its link. */
    val isIdle get() = live.isEmpty() && inFront.isEmpty() && top.isEmpty() && taken.isEmpty() && reading == 0 && !isHandDue

    fun opened(door: OneDoor) { live += door }

    fun resumed(door: OneDoor) {
        inFront += door
        // It has brought nothing for Plain, or was left behind a window: it goes.
        endIfIdle()
    }

    fun topChanged(door: OneDoor, isTop: Boolean) {
        if (!isTop) { top -= door; return }
        top += door
        if (isWaitingForTop) hand(now()) else endIfIdle()
    }

    fun paused(door: OneDoor) {
        inFront -= door
        top -= door
    }

    fun closed(door: OneDoor) {
        paused(door)
        live -= door
    }

    /** A door brings something. [read] says what, or null: it is refused, and then it lengthens no wait. */
    fun brought(read: () -> PlainCommand?) {
        reading += 1
        aside(read) { command ->
            reading -= 1
            if (command == null) endIfIdle() else take(command)
        }
    }

    private fun endIfIdle() { if (!isHandDue) hand(now()) }

    private fun take(command: PlainCommand) {
        taken += command
        val now = now()
        val began = since ?: now.also { since = it }
        val isBurst = last?.let { now - it < FixedChoices.doorBurst } == true
        val quiet = if (isBurst) now + FixedChoices.doorQuiet else now
        val latest = began + FixedChoices.doorWait
        isBusy = quiet > latest
        hand(minOf(quiet, latest))
    }

    private fun hand(time: Duration) {
        isHandDue = true
        isWaitingForTop = false
        at(DoorTurn.Hand, time, ::hand)
    }

    private fun hand() {
        isHandDue = false
        // Asked now: a link may have come since this was planned. Its answer plans the next one.
        if (taken.isEmpty() && reading > 0) return
        val mayCome = top.isNotEmpty() || isInUse()
        val latest = since?.plus(FixedChoices.doorTopWait)
        if (latest != null && !mayCome && inFront.isNotEmpty() && now() < latest) {
            hand(latest)
            isWaitingForTop = true
            return
        }
        since = null
        val all = taken.map { Delivery(it) }
        taken.clear()
        if (all.isNotEmpty()) {
            last = now()
            owesLook = true
            at(DoorTurn.Look, now() + FixedChoices.doorLook, ::look)
        }
        // Before the window comes over them.
        if (mayCome) end(isIdle = all.isEmpty())
        val haveWindow = handOver(all, mayCome)
        if (!mayCome && haveWindow) end(isIdle = all.isEmpty())
    }

    /** Only a door in front has been given everything that came for it. More may wait in Android for a covered one, and would go with it. */
    private fun end(isIdle: Boolean) {
        for (door in live.filter { it in inFront && (isIdle || !isBusy) }) {
            live -= door
            door.leave()
        }
    }

    /** Brought forward together, one door covers the other: that one has its turn when the window is in use again. */
    private val isDoorLeft get() = owesLook || live.isNotEmpty()

    private fun look() {
        if (!isDoorLeft || !isInUse()) return
        owesLook = false
        openDoors()
    }

    /** The person uses a window of Plain's, perhaps again. */
    fun windowInUse() { if (isDoorLeft) at(DoorTurn.Look, now() + FixedChoices.doorLook, ::look) }
}

package com.plainbrowser.core.browsercore

import kotlin.random.Random
import org.junit.jupiter.api.Test

class IntentGateTests {
    // MARK: IntentGate

    @Test fun freshGateStartsAtZeroAndTicketIsCurrent() {
        val gate = IntentGate()
        val ticket = gate.ticket()
        expect(gate.generation == 0L)
        expect(gate.isCurrent(ticket))
    }

    @Test fun requestAdvancesGenerationAndInvalidatesEarlierTickets() {
        val gate = IntentGate()
        val first = gate.ticket()
        gate.request()
        val second = gate.ticket()
        expect(gate.generation == 1L)
        expect(first != second)
        expect(first.predates(second) && !second.predates(first))
        expect(!gate.isCurrent(first))
        expect(gate.isCurrent(second))

        gate.request()
        expect(gate.generation == 2L)
        expect(!gate.isCurrent(first))
        expect(!gate.isCurrent(second))
    }

    @Test fun multipleTicketsAtSameGenerationShareValidity() {
        val gate = IntentGate()
        val a = gate.ticket()
        val b = gate.ticket()
        expect(a == b)
        expect(gate.isCurrent(a))
        expect(gate.isCurrent(b))

        gate.request()
        expect(!gate.isCurrent(a))
        expect(!gate.isCurrent(b))
    }

    @Test fun ticketRemainsCurrentAcrossRepeatedChecksUntilNextRequest() {
        val gate = IntentGate()
        repeat(5) { gate.request() }
        val ticket = gate.ticket()
        expect(gate.generation == 5L)
        repeat(3) { expect(gate.isCurrent(ticket)) }
        gate.request()
        expect(!gate.isCurrent(ticket))
    }

    // MARK: LateWork

    @Test fun lateWorkAlwaysOpensContentAndGatesPane() {
        val gate = IntentGate()
        val currentTicket = gate.ticket()
        val currentWork = LateWork(ticket = currentTicket)
        var currentContent = 0
        var currentPane = 0
        var currentStale = 0

        // Whatever the pane's change does to the gate, the work was current as it finished.
        val applied = currentWork.finish(
            gate = gate, content = { currentContent += 1 },
            pane = {
                currentPane += 1
                gate.request()
            },
            door = "unit.current", onStale = { currentStale += 1 }
        )
        expect(applied)
        expect(currentContent == 1)
        expect(currentPane == 1)
        expect(currentStale == 0)
        expect(currentWork.phase == LateWork.Phase.Finished)

        // A second finish on the same LateWork is a no-op (never double-opens).
        val duplicate = currentWork.finish(
            gate = gate, content = { currentContent += 1 }, pane = { currentPane += 1 }, door = "unit.duplicate", onStale = { currentStale += 1 }
        )
        expect(!duplicate)
        expect(currentContent == 1)
        expect(currentPane == 1)
        expect(currentStale == 0)

        // Stale ticket: content still opens, pane is dropped and onStale runs once.
        val staleWork = LateWork(ticket = currentTicket)
        var staleContent = 0
        var stalePane = 0
        val staleDoors = mutableListOf<String>()
        val staleApplied = staleWork.finish(
            gate = gate, content = { staleContent += 1 }, pane = { stalePane += 1 }, door = "unit.stale", onStale = { staleDoors += it }
        )
        expect(!staleApplied)
        expect(staleContent == 1)
        expect(stalePane == 0)
        expect(staleDoors == listOf("unit.stale"))
    }

    @Test fun lateWorkTimeoutThenLateSecondAnswerDoesNotDoubleOpen() {
        val gate = IntentGate()
        val ticket = gate.ticket()
        // Newer pane request arrives before timeout.
        gate.request()

        val work = LateWork(ticket = ticket)
        var contentOpens = 0
        var paneChanges = 0
        var staleDrops = 0
        var lateResolutions = 0

        val timedOutApplied = work.timeOut(
            gate = gate, content = { contentOpens += 1 }, pane = { paneChanges += 1 }, door = "unit.timeout", onStale = { staleDrops += 1 }
        )
        expect(!timedOutApplied)
        expect(work.phase == LateWork.Phase.TimedOut)
        expect(contentOpens == 1)
        expect(paneChanges == 0)
        expect(staleDrops == 1)

        // Calling finish after timeout must not open content a second time.
        val spuriousFinish = work.finish(
            gate = gate, content = { contentOpens += 1 }, pane = { paneChanges += 1 }, door = "unit.timeout", onStale = { staleDrops += 1 }
        )
        expect(!spuriousFinish)
        expect(contentOpens == 1)
        expect(paneChanges == 0)
        expect(staleDrops == 1)

        // Late second answer resolves the held item in place without touching the pane.
        expect(work.finishLateAnswer { lateResolutions += 1 })
        expect(work.phase == LateWork.Phase.Finished)
        expect(contentOpens == 1)
        expect(lateResolutions == 1)

        // Another duplicate late answer is ignored.
        expect(!work.finishLateAnswer { lateResolutions += 1 })
        expect(lateResolutions == 1)
        expect(contentOpens == 1)
    }

    @Test fun lateWorkCancelledForAppHandoffOpensNothing() {
        val gate = IntentGate()
        val work = LateWork(ticket = gate.ticket())
        work.cancelForAppHandoff()

        var contentOpens = 0
        var paneChanges = 0
        var lateResolutions = 0
        expect(!work.finish(gate = gate, content = { contentOpens += 1 }, pane = { paneChanges += 1 }, door = "unit.cancel"))
        expect(!work.timeOut(gate = gate, content = { contentOpens += 1 }, pane = { paneChanges += 1 }, door = "unit.cancel"))
        expect(!work.finishLateAnswer { lateResolutions += 1 })
        expect(contentOpens == 0)
        expect(paneChanges == 0)
        expect(lateResolutions == 0)
    }

    // MARK: Property test driving LateWork directly

    /**
     * Random interleavings of the user's pane requests (open Messages, close, pick a section, change the width, Full Width) and deferred work
     * finishing out of order: normal answers, apps that take the link, timeouts with a late second answer, and answers that come twice.
     *
     * What should open, resolve late, go stale and stand in the pane is worked out from the events alone, never from the callbacks. Then the
     * real gate and work run with callbacks that count, and are held against it.
     */
    @Test fun randomInterleavingsDriveLateWorkPreservePaneAndOpenAllContent() {
        var totalStaleDrops = 0
        var totalCurrentPaneChanges = 0
        var totalStaleContentOpens = 0
        var totalTimeoutsWithLateAnswer = 0
        var totalDuplicateAnswers = 0
        var totalWidthChoices = 0

        for (seed in 0L until 200L) {
            val events = generateEvents(seed = seed, count = 200)
            val oracle = computeOracle(events)

            val gate = IntentGate()
            var shownPane = PaneState()
            val works = mutableMapOf<Int, Pair<WorkKind, LateWork>>()
            val opened = mutableMapOf<Int, Int>()
            val lateResolved = mutableMapOf<Int, Int>()
            var staleDrops = 0

            for ((step, event) in events.withIndex()) {
                fun give(kind: WorkKind) {
                    val target = paneEffect(kind, shownPane)
                    if (target != shownPane) {
                        shownPane = target
                        gate.request()
                        totalCurrentPaneChanges += 1
                    }
                }
                when (event) {
                    is Event.UserPane -> {
                        if (event.next.width != shownPane.width || event.next.fullWidth != shownPane.fullWidth) totalWidthChoices += 1
                        if (event.next != shownPane) {
                            shownPane = event.next
                            gate.request()
                        }
                    }
                    is Event.StartWork -> works[event.id] = event.kind to LateWork(ticket = gate.ticket())
                    is Event.TimeOut -> {
                        val (kind, work) = need(works[event.id])
                        val wasPending = work.phase == LateWork.Phase.Pending
                        val wasStale = !gate.isCurrent(work.ticket)
                        val applied = work.timeOut(
                            gate = gate, content = { opened.merge(event.id, 1, Int::plus) }, pane = { give(kind) }, door = "prop.timeout",
                            onStale = { staleDrops += 1 }
                        )
                        if (wasPending && wasStale) {
                            totalStaleContentOpens += 1
                            expect(!applied)
                        }
                    }
                    is Event.Answer -> {
                        val (kind, work) = need(works[event.id])
                        fun again(door: String) = work.finish(
                            gate = gate, content = { opened.merge(event.id, 1, Int::plus) },
                            pane = {
                                shownPane = paneEffect(kind, shownPane)
                                gate.request()
                            },
                            door = door, onStale = { staleDrops += 1 }
                        )
                        when (work.phase) {
                            LateWork.Phase.Pending -> if (event.appTookIt) {
                                work.cancelForAppHandoff()
                            } else {
                                val wasStale = !gate.isCurrent(work.ticket)
                                val applied = work.finish(
                                    gate = gate, content = { opened.merge(event.id, 1, Int::plus) }, pane = { give(kind) }, door = "prop.answer",
                                    onStale = { staleDrops += 1 }
                                )
                                if (wasStale) {
                                    totalStaleContentOpens += 1
                                    expect(!applied)
                                }
                            }
                            LateWork.Phase.TimedOut -> {
                                totalTimeoutsWithLateAnswer += 1
                                // Attempting finish() on a timed-out LateWork must be a no-op (no double-open).
                                expect(!again("prop.spuriousFinish"))
                                expect(work.finishLateAnswer { lateResolved.merge(event.id, 1, Int::plus) })
                            }
                            LateWork.Phase.Finished -> {
                                // Spurious duplicate answer after completion must neither double-open nor resolve again.
                                totalDuplicateAnswers += 1
                                expect(!again("prop.duplicate"))
                                expect(!work.finishLateAnswer { lateResolved.merge(event.id, 1, Int::plus) })
                            }
                        }
                    }
                }
                expect(shownPane == oracle.panePerStep[step], "seed $seed step $step: the pane is not what the events say")
            }

            totalStaleDrops += staleDrops
            expect(staleDrops == oracle.staleDrops, "seed $seed: stale drops")
            expect(opened == oracle.opened, "seed $seed: opened content")
            expect(lateResolved == oracle.lateResolved, "seed $seed: late answers")
        }

        expect(totalStaleDrops > 0)
        expect(totalCurrentPaneChanges > 0)
        expect(totalStaleContentOpens > 0)
        expect(totalTimeoutsWithLateAnswer > 0)
        expect(totalDuplicateAnswers > 0)
        expect(totalWidthChoices > 0)
    }

    // MARK: Event generator and the oracle that reads the events alone

    private data class PaneState(
        val open: Boolean = false, val section: SidePaneSection = SidePaneSection.Reader, val width: SidePaneWidth = SidePaneWidth.Narrow,
        val fullWidth: Boolean = false
    )

    private enum class WorkKind { Link, Post, Arrival, Drop, Command, Notification, Passport }

    private sealed interface Event {
        data class UserPane(val next: PaneState) : Event
        data class StartWork(val id: Int, val kind: WorkKind) : Event
        data class TimeOut(val id: Int) : Event
        data class Answer(val id: Int, val appTookIt: Boolean) : Event
    }

    private class Oracle(val panePerStep: List<PaneState>, val opened: Map<Int, Int>, val lateResolved: Map<Int, Int>, val staleDrops: Int)

    private fun generateEvents(seed: Long, count: Int): List<Event> {
        val random = SplitMix64(seed)
        val events = mutableListOf<Event>()
        var nextID = 1
        val pending = mutableListOf<Int>()
        val timedOut = mutableListOf<Int>()
        val finished = mutableListOf<Int>()
        // What the user asks for next. A pane that is closed keeps its section and its width, and is no longer at the full width.
        var asked = PaneState()
        fun ask(next: PaneState) {
            asked = next
            events += Event.UserPane(next)
        }

        repeat(count) {
            val roll = random.nextInt(100)
            if (roll < 10 && finished.isNotEmpty()) {
                // A second answer for work that is already finished.
                events += Event.Answer(finished.random(random), appTookIt = random.nextBoolean())
            } else if (roll < 22 && timedOut.isNotEmpty()) {
                val id = timedOut.removeAt(random.nextInt(timedOut.size))
                finished += id
                events += Event.Answer(id, appTookIt = random.nextBoolean())
            } else if (roll < 48 && pending.isNotEmpty()) {
                val id = pending.removeAt(random.nextInt(pending.size))
                if (random.nextInt(3) == 0) {
                    timedOut += id
                    events += Event.TimeOut(id)
                } else {
                    finished += id
                    events += Event.Answer(id, appTookIt = random.nextBoolean())
                }
            } else {
                when (random.nextInt(6)) {
                    0 -> ask(asked.copy(open = true, section = SidePaneSection.Messages))
                    1 -> ask(asked.copy(open = false, fullWidth = false))
                    2 -> ask(asked.copy(open = true, section = SidePaneSection.entries.random(random)))
                    3 -> ask(asked.copy(open = true, width = SidePaneWidth.entries.random(random), fullWidth = random.nextBoolean()))
                    else -> {
                        pending += nextID
                        events += Event.StartWork(nextID, WorkKind.entries.random(random))
                        nextID += 1
                    }
                }
            }
        }

        // Every piece of work gets its answer in the end.
        while (pending.isNotEmpty()) events += Event.Answer(pending.removeAt(random.nextInt(pending.size)), appTookIt = random.nextBoolean())
        while (timedOut.isNotEmpty()) events += Event.Answer(timedOut.removeAt(random.nextInt(timedOut.size)), appTookIt = random.nextBoolean())
        return events
    }

    private enum class Life { Pending, TimedOut, Finished }

    private class Item(val kind: WorkKind, val startEpoch: Int, var life: Life = Life.Pending)

    private fun computeOracle(events: List<Event>): Oracle {
        var pane = PaneState()
        var epoch = 0
        val items = mutableMapOf<Int, Item>()
        val opened = mutableMapOf<Int, Int>()
        val lateResolved = mutableMapOf<Int, Int>()
        var staleDrops = 0

        fun move(next: PaneState) {
            if (next == pane) return
            pane = next
            epoch += 1
        }

        fun open(id: Int, item: Item) {
            opened[id] = 1
            if (item.startEpoch == epoch) move(paneEffect(item.kind, pane)) else staleDrops += 1
        }

        val panePerStep = events.map { event ->
            when (event) {
                is Event.UserPane -> move(event.next)
                is Event.StartWork -> items[event.id] = Item(event.kind, epoch)
                is Event.TimeOut -> {
                    val item = items.getValue(event.id)
                    if (item.life == Life.Pending) {
                        item.life = Life.TimedOut
                        open(event.id, item)
                    }
                }
                is Event.Answer -> {
                    val item = items.getValue(event.id)
                    val was = item.life
                    item.life = Life.Finished
                    if (was == Life.Pending && !event.appTookIt) open(event.id, item)
                    if (was == Life.TimedOut) lateResolved[event.id] = 1
                }
            }
            pane
        }
        return Oracle(panePerStep, opened, lateResolved, staleDrops)
    }

    private fun paneEffect(kind: WorkKind, pane: PaneState): PaneState = when (kind) {
        // Gives the page its room: hides Messages, leaves Full Width.
        WorkKind.Link, WorkKind.Arrival, WorkKind.Drop, WorkKind.Command -> pane.copy(open = false, fullWidth = false)
        // Gives the post's page its room: leaves Full Width and narrows the Messages pane.
        WorkKind.Post ->
            if (pane.open && pane.section == SidePaneSection.Messages) pane.copy(width = SidePaneWidth.Narrow, fullWidth = false) else pane
        // Opens Messages in the pane.
        WorkKind.Notification, WorkKind.Passport -> PaneState(open = true, section = SidePaneSection.Messages, width = pane.width)
    }

    /** The same numbers on every machine and with every Kotlin. */
    private class SplitMix64(private var state: Long) : Random() {
        override fun nextBits(bitCount: Int): Int {
            state += -0x61c8864680b583ebL
            var z = state
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            z = z xor (z ushr 31)
            return if (bitCount == 0) 0 else (z ushr (64 - bitCount)).toInt()
        }
    }
}

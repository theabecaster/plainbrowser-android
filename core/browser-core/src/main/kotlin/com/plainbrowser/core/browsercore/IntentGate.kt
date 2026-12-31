package com.plainbrowser.core.browsercore

/**
 * One rule for every deferred side-pane change (BrowserCore/IntentGate.swift; a late app-link answer, a card's post opening, a zoom ending, a
 * notification): it changes the side pane only if no newer pane change came since the work started; otherwise its pane effect is dropped quietly,
 * while its content (tab, page, post) still opens. What the side pane shows always equals the person's last pane request.
 */
class IntentGate {
    /** Counts the side-pane changes in one window. */
    var generation = 0L
        private set

    /** Records a newer side-pane change: every ticket taken before is no longer current. */
    fun request() {
        generation += 1
    }

    /** Proof of the generation at the moment a deferred piece of work started. */
    @ConsistentCopyVisibility
    data class Ticket internal constructor(internal val generation: Long) {
        /** True when this ticket was taken before [other], with a change between them. */
        fun predates(other: Ticket): Boolean = generation < other.generation
    }

    /** Captures the current generation for work that will finish after a wait. */
    fun ticket(): Ticket = Ticket(generation)

    /** True while no newer side-pane change has arrived since [ticket] was taken. */
    fun isCurrent(ticket: Ticket): Boolean = ticket.generation == generation
}

/**
 * How deferred work ends.
 *
 * Content (making a tab, loading a page, opening a post) is never dropped: it runs once for every item. Only the side-pane effect is gated by
 * [ticket]. Work that can time out before a late second answer arrives goes through [timeOut] and [finishLateAnswer], so that answer never opens
 * the content twice nor touches the side pane again.
 */
class LateWork(val ticket: IntentGate.Ticket) {
    enum class Phase { Pending, TimedOut, Finished }

    var phase = Phase.Pending
        private set

    /**
     * Runs the work at most once: [pane] only if [ticket] is still current on [gate] (else [onStale] with the [door] the work came through), and
     * always [content], after it. Again after completion or timeout it does nothing.
     *
     * @return true if [pane] ran
     */
    fun finish(gate: IntentGate, content: () -> Unit, pane: () -> Unit, door: String, onStale: (String) -> Unit = {}): Boolean =
        end(Phase.Finished, gate, content, pane, door, onStale)

    /** The wait is over without an answer: as [finish], and a late answer then goes through [finishLateAnswer]. */
    fun timeOut(gate: IntentGate, content: () -> Unit, pane: () -> Unit, door: String, onStale: (String) -> Unit = {}): Boolean =
        end(Phase.TimedOut, gate, content, pane, door, onStale)

    private fun end(phase: Phase, gate: IntentGate, content: () -> Unit, pane: () -> Unit, door: String, onStale: (String) -> Unit): Boolean {
        if (this.phase != Phase.Pending) return false
        this.phase = phase
        val isCurrent = gate.isCurrent(ticket)
        if (isCurrent) pane() else onStale(door)
        content()
        return isCurrent
    }

    /** Runs [resolve] at most once for the late answer of work that timed out, and never touches the side pane. */
    fun finishLateAnswer(resolve: () -> Unit): Boolean {
        if (phase != Phase.TimedOut) return false
        phase = Phase.Finished
        resolve()
        return true
    }

    /** The work is over without opening content (an app took the link before the timeout). */
    fun cancelForAppHandoff() {
        phase = Phase.Finished
    }
}

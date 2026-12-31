package com.plainbrowser.core.messagescore

/**
 * What a countdown came to, out of the events of its chat in the order that the server gave them. Every phone works it out alone and every one
 * comes to the same. That it ended is not among it: that is the time, asked afterwards.
 */
object CountdownTimeline {
    private val EXTEND_MS: ULong = CountdownBody.EXTEND_SECONDS * 1_000u

    /** The message that started it. [at] is the server's time of it, in ms. */
    data class Origin(val seq: ULong, val at: ULong, val durationS: ULong, val sender: ID16) {
        override fun toString() = "Origin"

        internal val end: ULong get() = if (durationS > ULong.MAX_VALUE / 1_000u) ULong.MAX_VALUE else at.plusAtMost(durationS * 1_000u)
    }

    sealed interface Kind {
        data object Extend : Kind
        data object Cancel : Kind

        /** The next countdown of the same person in the chat, while this one runs. */
        data object ReplacedBy : Kind
        data object Unsend : Kind

        /** A reaction, with null for one that is no answer: it takes the person's answer away. */
        data class Reaction(val answer: CountdownAnswer?) : Kind { override fun toString() = "Reaction" }
    }

    data class Event(
        val seq: ULong, val at: ULong, val account: ID16, val kind: Kind, val clientID: ID16? = null, val fromThisDevice: Boolean = false,
    ) {
        override fun toString() = "Event"
    }

    /** The newest reaction of this account that counted. A plain one is one too, so that an answer that waits still knows what came before it. */
    data class OwnAnswer(val answer: CountdownAnswer?, val seq: ULong, val at: ULong, val clientID: ID16?, val fromThisDevice: Boolean) {
        override fun toString() = "OwnAnswer"
    }

    enum class Terminal { Cancelled, Replaced, Unsent }
    enum class Phase { Running, Ended, Cancelled, Replaced, Unsent }

    /**
     * @property end in the server's time, ms
     * @property lastChangeSeq the newest extension or cancel that counted
     * @property acceptedChanges all of them: only these have their line in the chat
     * @property countedClientIDs the reactions that counted
     */
    class State internal constructor(
        val end: ULong,
        val extensions: Int,
        val terminal: Terminal?,
        answers: Map<ID16, CountdownAnswer>,
        val lastChangeSeq: ULong?,
        acceptedChanges: Set<ULong>,
        countedClientIDs: Set<ID16>,
        val ownAnswer: OwnAnswer?,
    ) {
        val answers: Map<ID16, CountdownAnswer> = java.util.Map.copyOf(answers)
        val acceptedChanges: Set<ULong> = java.util.Set.copyOf(acceptedChanges)
        val countedClientIDs: Set<ID16> = java.util.Set.copyOf(countedClientIDs)

        override fun toString() = "State"

        fun phase(now: ULong): Phase = when (terminal) {
            Terminal.Cancelled -> Phase.Cancelled
            Terminal.Replaced -> Phase.Replaced
            Terminal.Unsent -> Phase.Unsent
            null -> if (now < end) Phase.Running else Phase.Ended
        }

        fun isRunning(now: ULong): Boolean = phase(now) == Phase.Running

        /** What is left, in ms: 0 once it ended or was stopped. */
        fun remaining(now: ULong): ULong = if (isRunning(now)) end - now else 0u
    }

    /**
     * The events may come in any order. Of two with one place in the chat, which no server sends, the first in [events] counts, and none at or before
     * the countdown's own place does.
     */
    fun fold(origin: Origin, events: Collection<Event>, ownAccount: ID16? = null): State {
        var end = origin.end
        var extensions = 0
        var terminal: Terminal? = null
        val answers = HashMap<ID16, CountdownAnswer>()
        var lastChangeSeq: ULong? = null
        val accepted = HashSet<ULong>()
        val counted = HashSet<ID16>()
        var own: OwnAnswer? = null
        for (e in events.filter { it.seq > origin.seq }.distinctBy { it.seq }.sortedBy { it.seq }) {
            val isSender = e.account == origin.sender
            // Taken back is taken back, also after its end and after a cancel.
            if (e.kind == Kind.Unsend) {
                if (isSender) terminal = Terminal.Unsent
                continue
            }
            // All else has to find it running, by the end that it has at this place.
            if (terminal != null || e.at >= end) continue
            // Only its sender changes it, and only the others answer.
            if (isSender == (e.kind is Kind.Reaction)) continue
            when (val kind = e.kind) {
                Kind.Extend -> if (extensions < CountdownBody.MAX_EXTENSIONS) {
                    extensions += 1
                    end = end.plusAtMost(EXTEND_MS)
                    lastChangeSeq = e.seq
                    accepted += e.seq
                }
                Kind.Cancel -> {
                    terminal = Terminal.Cancelled
                    lastChangeSeq = e.seq
                    accepted += e.seq
                }
                Kind.ReplacedBy -> terminal = Terminal.Replaced
                is Kind.Reaction -> {
                    if (kind.answer != null) answers[e.account] = kind.answer else answers -= e.account
                    e.clientID?.let { counted += it }
                    if (e.account == ownAccount) own = OwnAnswer(kind.answer, e.seq, e.at, e.clientID, e.fromThisDevice)
                }
                Kind.Unsend -> Unit
            }
        }
        return State(end, extensions, terminal, answers, lastChangeSeq, accepted, counted, own)
    }

    /**
     * One countdown of a chat, with the changes of it and its unsend.
     *
     * @property unsentWithoutSeq unsent, with no place known for that: one of an old store, or an own unsend that waits. It never stands in the way.
     */
    class Entry(val origin: Origin, events: List<Event> = emptyList(), val unsentWithoutSeq: Boolean = false) {
        val events: List<Event> = java.util.List.copyOf(events)

        override fun toString() = "Entry"
    }

    /**
     * Which countdowns of a chat do not count, by their place: one runs at a time. One that starts while another person's runs is void, judged by what
     * was known at its place, so that nothing later changes it. One that starts while the same person's runs takes its place instead. A void one
     * stands in nobody's way.
     */
    fun voided(entries: Collection<Entry>): Set<ULong> {
        val kept = ArrayList<Entry>()
        val void = HashSet<ULong>()
        val replacers = Replacers()
        for (c in entries.sortedBy { it.origin.seq }) {
            if (kept.any { it.origin.sender != c.origin.sender && it.isRunningAt(c.origin, replacers.of[it.origin.seq]) }) {
                void += c.origin.seq
            } else {
                kept += c
                replacers.add(c.origin)
            }
        }
        return java.util.Set.copyOf(void)
    }

    /**
     * For each countdown that counts, by its place, the next one of the same person. Only the next one matters. Unsending that one later does not bring
     * the first back.
     */
    fun replacers(kept: Collection<Entry>): Map<ULong, Event> =
        java.util.Map.copyOf(Replacers().apply { kept.map { it.origin }.sortedBy { it.seq }.forEach(::add) }.of)

    private fun Entry.isRunningAt(start: Origin, replacer: Event?): Boolean {
        // Most are long over, even with every extension: a chat with many countdowns folds only the last few.
        if (unsentWithoutSeq || start.at >= origin.end.plusAtMost(EXTEND_MS * CountdownBody.MAX_EXTENSIONS.toUInt())) return false
        return fold(origin, events.filter { it.seq < start.seq } + listOfNotNull(replacer)).isRunning(start.at)
    }

    private class Replacers {
        val of = HashMap<ULong, Event>()
        private val last = HashMap<ID16, ULong>()

        fun add(next: Origin) {
            last.put(next.sender, next.seq)?.let { of[it] = Event(next.seq, next.at, next.sender, Kind.ReplacedBy) }
        }
    }
}

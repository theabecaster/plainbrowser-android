package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesCountdownCardLife
import com.plainbrowser.core.browsercore.messagesCountdownSettle
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments

/** What became of a countdown, as messages and pushes tell it. The numbers are stored. */
enum class CountdownPhase(val stored: Long) {
    RUNNING(0), CANCELLED(1), REPLACED(2), UNSENT(3);

    val isOver get() = this != RUNNING
}

/** The card of a countdown among the notifications. The numbers are stored. */
enum class CountdownCard(val stored: Long) {
    NONE(0), RUNNING(1), NOW(2),
    /** After a tap that came too late. */
    ENDED(3),
}

/** What a change of a countdown makes of it. [rev] orders the changes: how often it was extended (0 to 3), 10 once it is cancelled or replaced, 20 once it is unsent. [endsAt] is the server's. */
data class CountdownChange(val key: String, val rev: Int, val phase: CountdownPhase, val endsAt: Long, val card: CountdownCard)

/** What the system has, as far as Plain knows. */
data class AppliedCard(val rev: Int, val endsAt: Long, val card: CountdownCard)

data class CountdownLine(val wanted: CountdownChange, val applied: AppliedCard?, val isSwiped: Boolean) {
    val isBehind get() = applied != AppliedCard(wanted.rev, wanted.endsAt, wanted.card)
}

/** A reminder that waits, or has rung for the end [rungFor]. [rev] is the change that said [endsAt] ([CountdownChange.rev]), and [ringsAt] is the same end on the phone's own clock. */
data class Deadline(val key: String, val rev: Int, val endsAt: Long, val ringsAt: Long, val rungFor: Long?) {
    /** For this end. A new end rings again. */
    val hasRung get() = rungFor == endsAt
}

/** The two clocks, in ms. [server] is null while no answer of the server came since the phone was started. */
data class CountdownTimes(val server: Long?, val phone: Long) {
    fun since(deadline: Deadline) = if (server != null) server - deadline.endsAt else phone - deadline.ringsAt
}

sealed interface Ring {
    /** There is nothing to ring: no reminder, an ended countdown, or it has rung for this end. */
    data object None : Ring

    /** It is too early. The alarm is to be set for [deadline]. */
    data class Ahead(val deadline: Deadline) : Ring

    /** It rings, and is written down as rung. [late] is how long ago its end was, in ms. [card] is [CountdownCard.NONE] when it is too late to show anything. */
    data class Now(val deadline: Deadline, val late: Long, val card: CountdownCard) : Ring
}

/**
 * The countdowns' lines and reminders of one account [generation], inside one transaction (docs/plan/05, 2.6 and 2.19). A line holds what the card of a countdown
 * should be and what it is known to be. The caller holds the lock for the row's tag around [want] or [ring], what it does with the system, and [confirm].
 */
class CountdownLines(private val db: Database, private val generation: Long) {
    fun line(key: String): CountdownLine? = db.fetchOne("SELECT $COLUMNS FROM android_countdown WHERE generation = ? AND key = ?", arguments(generation, key), ::line)

    /** For the start of a process: every line, for the comparison with the cards that stand. */
    fun lines(): List<CountdownLine> = db.fetchAll("SELECT $COLUMNS FROM android_countdown WHERE generation = ? ORDER BY key", arguments(generation), ::line)

    fun deadline(key: String): Deadline? = db.fetchOne("SELECT $DEADLINE FROM android_deadline WHERE generation = ? AND key = ?", arguments(generation, key), ::deadline)

    /** The reminders that have not rung for their end, the nearest first: that one has the alarm. */
    fun deadlines(): List<Deadline> =
        db.fetchAll("SELECT $DEADLINE FROM android_deadline WHERE generation = ? AND rung_for IS NOT ends_at ORDER BY ends_at, key", arguments(generation), ::deadline)

    /**
     * Writes what is wanted, and the reminder with it. [ringsAt] is the end on the phone's own clock if this person wants the reminder by the rules of 2.19, else
     * null: then there is none. An ending has none in any case. A reminder that knows a later change stays as it is.
     *
     * False: this change is older than what is known, or the same, and nothing was written. The card may be behind all the same.
     */
    fun want(change: CountdownChange, ringsAt: Long?, now: Long): Boolean {
        val line = line(change.key)
        if (line != null && change.rev <= line.wanted.rev) return false
        db.execute(
            """
            INSERT INTO android_countdown (generation, key, rev, state, ends_at, card, written_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
            ON CONFLICT DO UPDATE SET rev = ?3, state = ?4, ends_at = ?5, card = ?6, written_at = ?7
            """,
            arguments(generation, change.key, change.rev.toLong(), change.phase.stored, change.endsAt, change.card.stored, now),
        )
        val known = deadline(change.key)
        if (change.phase.isOver) dropReminder(change.key)
        else if (known == null || isNews(change.rev, change.endsAt, known.rev, known.endsAt)) putReminder(change.key, change.rev, change.endsAt, ringsAt)
        return true
    }

    /**
     * The reminder alone: an answer that wants it, or, with [ringsAt] null, one that does not, a leave, a block or a delete. The mark of an end that has rung stays with that end.
     *
     * [rev] and [endsAt] are the countdown as whoever asks has seen it, perhaps before it was extended. Of all that is known the end with the highest number holds, and of one number
     * the later end, and the phone's clock is moved by as much.
     */
    fun remind(key: String, rev: Int, endsAt: Long, ringsAt: Long?) {
        val wanted = line(key)?.wanted
        if (ringsAt == null || wanted?.phase?.isOver == true) return dropReminder(key)
        val known = listOfNotNull(rev to endsAt, wanted?.run { this.rev to this.endsAt }, deadline(key)?.run { this.rev to this.endsAt })
        val (number, end) = known.reduce { best, each -> if (isNews(each.first, each.second, best.first, best.second)) each else best }
        putReminder(key, number, end, ringsAt + (end - endsAt))
    }

    private fun isNews(rev: Int, endsAt: Long, knownRev: Int, knownEnd: Long) = rev > knownRev || rev == knownRev && endsAt >= knownEnd

    private fun putReminder(key: String, rev: Int, endsAt: Long, ringsAt: Long?) = when (ringsAt) {
        null -> dropReminder(key)
        else -> db.execute(
            "INSERT INTO android_deadline (generation, key, rev, ends_at, rings_at) VALUES (?1, ?2, ?3, ?4, ?5) ON CONFLICT DO UPDATE SET rev = ?3, ends_at = ?4, rings_at = ?5",
            arguments(generation, key, rev.toLong(), endsAt, ringsAt),
        )
    }

    private fun dropReminder(key: String) = db.execute("DELETE FROM android_deadline WHERE generation = ? AND key = ?", arguments(generation, key))

    /**
     * The alarm, its job or Plain's own timer came. The mark that it has rung and the card "Now" are written together. [isStoredOver] says whether the stored countdown has
     * ended, for one that has no line.
     */
    fun ring(key: String, times: CountdownTimes, isStoredOver: Boolean, now: Long): Ring {
        val deadline = deadline(key) ?: return Ring.None
        val line = line(key)
        if (deadline.hasRung || line?.wanted?.phase?.isOver ?: isStoredOver) return Ring.None
        val late = times.since(deadline)
        if (late < 0) return Ring.Ahead(deadline)
        val card = if (late < SHOWN.inWholeMilliseconds) CountdownCard.NOW else CountdownCard.NONE
        db.execute("UPDATE android_deadline SET rung_for = ends_at WHERE generation = ? AND key = ?", arguments(generation, key))
        // The card that counted down may have been swiped away. "Now" is another one. The reminder may know a later change than the line, never an earlier one.
        db.execute(
            """
            INSERT INTO android_countdown (generation, key, rev, state, ends_at, card, written_at) VALUES (?1, ?2, ?6, 0, ?3, ?4, ?5)
            ON CONFLICT DO UPDATE SET rev = ?6, ends_at = ?3, card = ?4, swiped = 0, written_at = ?5
            """,
            arguments(generation, key, deadline.endsAt, card.stored, now, deadline.rev.toLong()),
        )
        return Ring.Now(deadline, late, card)
    }

    /** The system has it now. A loss is harmless: the next start looks at the card and writes it again ([Write.LIGHT]). */
    fun confirm(key: String, applied: AppliedCard, now: Long) = db.execute(
        "UPDATE android_countdown SET applied_rev = ?, applied_ends_at = ?, applied_card = ?, written_at = ? WHERE generation = ? AND key = ?",
        arguments(applied.rev.toLong(), applied.endsAt, applied.card.stored, now, generation, key),
    )

    /** The person swiped the card away. No repair brings it back, and no extension. */
    fun swipe(key: String, now: Long) = db.execute("UPDATE android_countdown SET swiped = 1, written_at = ? WHERE generation = ? AND key = ?", arguments(now, generation, key))

    /**
     * Takes away the lines that nobody has written for 8 hours, longer than a countdown can last, but never one whose card may still be wrong. A reminder goes 15 minutes
     * after its end once it has rung for it. Doing it later does no harm ([Write.LIGHT]).
     */
    fun sweep(times: CountdownTimes, now: Long) {
        db.execute("UPDATE android_countdown SET written_at = ?1 WHERE written_at > ?1", arguments(now))
        db.execute(
            "DELETE FROM android_countdown WHERE written_at <= ? AND applied_rev = rev AND applied_ends_at = ends_at AND applied_card = card",
            arguments(now - FixedChoices.messagesCountdownCardLife.inWholeMilliseconds),
        )
        val rung = db.fetchAll("SELECT $DEADLINE FROM android_deadline WHERE generation = ? AND rung_for = ends_at", arguments(generation), ::deadline)
        for (deadline in rung) if (times.since(deadline) >= SHOWN.inWholeMilliseconds) dropReminder(deadline.key)
    }

    private fun line(row: Row) = CountdownLine(
        CountdownChange(row.text(0)!!, row.long(1).toInt(), CountdownPhase.entries.first { it.stored == row.long(2) }, row.long(3), row.card(4)),
        if (row.isNull(5)) null else AppliedCard(row.long(5).toInt(), row.long(6), row.card(7)), row.long(8) != 0L,
    )

    private fun Row.card(column: Int) = CountdownCard.entries.first { it.stored == long(column) }

    private fun deadline(row: Row) = Deadline(row.text(0)!!, row.long(1).toInt(), row.long(2), row.long(3), if (row.isNull(4)) null else row.long(4))

    companion object {
        private const val COLUMNS = "key, rev, state, ends_at, card, applied_rev, applied_ends_at, applied_card, swiped"
        private const val DEADLINE = "key, rev, ends_at, rings_at, rung_for"
        /** For so long after its end a countdown says "Now". */
        private val SHOWN = FixedChoices.messagesCountdownSettle

        /** What holds when a line and the stored countdown are both known: an ending from either one, else the later change, and of one number the later end. */
        fun together(line: CountdownChange, stored: CountdownChange): CountdownChange =
            maxOf(line, stored, compareBy({ it.phase.isOver }, { it.rev }, { it.endsAt }))
    }
}

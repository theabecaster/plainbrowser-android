package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.notificationMemory
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments

/** What a notification row says of a message, from least to most. The numbers are stored. */
enum class RowStage(val stored: Long) { FALLBACK(0), WORDS(1), PICTURE(2) }

/** What a row shows: the message [seq] of its chat, as far as [stage]. A later stage of the same message is more, and any newer message is more than that. */
data class RowPlace(val seq: Long, val stage: RowStage) : Comparable<RowPlace> {
    override fun compareTo(other: RowPlace) = compareValuesBy(this, other, { it.seq }, { it.stage })
}

/**
 * What Plain knows of one notification row (docs/plan/05, 2.6). [wanted] is what should be on screen and [shown] what is or may be there, or null for nothing. The rest must never come
 * back: [alerted] is the newest message whose one sound was used, [read] and [swiped] are positions at or below which all is done with, and [gone] are the
 * single messages that were unsent or hidden.
 */
data class RowLine(
    val tag: String, val wanted: RowPlace?, val shown: RowPlace?, val alerted: Long, val read: Long, val swiped: Long, val gone: Set<Long>,
    /** The push of [wanted] as it came, still sealed, until it is shown. */
    val source: ByteArray?,
) {
    fun isOver(seq: Long) = seq <= maxOf(read, swiped) || seq in gone

    /** The system does not have it as Plain wants it, as far as Plain knows. */
    val isBehind get() = wanted != shown

    override fun toString() = "RowLine"
}

/** What [RowLedger.intend] allows: to post, and with a sound or without. */
data class RowPost(val place: RowPlace, val sounds: Boolean)

/**
 * The lines of the notification rows of one account [generation], inside one transaction. Its only user is the ledger of `:engine:messages-android`, which
 * holds a lock for the row's tag around all of these steps: judge and [intend] in one transaction, post, [confirm]. A removal is the same the other way
 * round: first [read], [swipe] or [removeMessage], then cancel, then [confirm].
 *
 * Whether the account and the chat still are what they were (`stillShows`), and whether [generation] is the present one, the caller has asked in the same transaction.
 */
class RowLedger(private val db: Database, private val generation: Long) {
    fun line(tag: String): RowLine? = db.fetchOne("SELECT $COLUMNS FROM android_row WHERE generation = ? AND tag = ?", arguments(generation, tag), ::line)

    /** Every line whose row may not be as wanted: what a start repairs before the first new row. */
    fun behind(): List<RowLine> = db.fetchAll(
        "SELECT $COLUMNS FROM android_row WHERE generation = ? AND (wanted_seq IS NOT shown_seq OR wanted_stage IS NOT shown_stage) ORDER BY tag", arguments(generation), ::line,
    )

    /**
     * Judges [place], and if it may show, writes that it is wanted, with [source] and the use of its sound. Null: nothing was written, and nothing may be posted.
     *
     * The sound is written before the post. A process that dies between the two costs it, and there is never a second one.
     */
    fun intend(tag: String, place: RowPlace, source: ByteArray?, maySound: Boolean, now: Long): RowPost? {
        val line = line(tag)
        if (line != null && !allows(line, place)) return null
        val sounds = maySound && place.seq > (line?.alerted ?: 0)
        begin(tag, now)
        db.execute(
            "UPDATE android_row SET wanted_seq = ?, wanted_stage = ?, source = ? WHERE generation = ? AND tag = ?",
            arguments(place.seq, place.stage.stored, source, generation, tag),
        )
        if (sounds) raise("alerted", tag, place.seq, now)
        return RowPost(place, sounds)
    }

    private fun allows(line: RowLine, place: RowPlace): Boolean {
        if (line.isOver(place.seq)) return false
        // What was wanted or shown and is over by now stands in nobody's way.
        val standing = listOfNotNull(line.wanted, line.shown).filter { !line.isOver(it.seq) }.maxOrNull() ?: return true
        // The same again only while the system may not have it.
        return place > standing || place == standing && line.isBehind
    }

    /**
     * An older message whose words join the row under the newer one: may the row sound for it? Yes once, if the message is unread and neither it nor a
     * newer one has sounded. The row itself stays as it is.
     */
    fun soundForOlder(tag: String, seq: Long, now: Long): Boolean {
        val line = line(tag) ?: return false
        if (line.isOver(seq) || seq <= line.alerted) return false
        raise("alerted", tag, seq, now)
        return true
    }

    /**
     * The system has [place] now, or refused it, which counts the same; null: it has no row. The source is kept only for what is still to be shown.
     * Its loss is harmless: the next start looks what stands on screen ([Write.LIGHT]).
     */
    fun confirm(tag: String, place: RowPlace?) = db.execute(
        """
        UPDATE android_row SET shown_seq = ?1, shown_stage = ?2,
          source = CASE WHEN wanted_seq IS ?1 AND wanted_stage IS ?2 THEN NULL ELSE source END
        WHERE generation = ?3 AND tag = ?4
        """,
        arguments(place?.seq, place?.stage?.stored, generation, tag),
    )

    /** Read here or on another device, or cleared: everything up to [seq]. True: the row must be cancelled. */
    fun read(tag: String, seq: Long, now: Long): Boolean = passed("read", tag, seq, now)

    /** The person swiped the row away. True: nothing is on screen that the ledger still wants. */
    fun swipe(tag: String, seq: Long, now: Long): Boolean = passed("swiped", tag, seq, now)

    private fun passed(column: String, tag: String, seq: Long, now: Long): Boolean {
        begin(tag, now)
        raise(column, tag, seq, now)
        return dropWanted(tag)
    }

    /** The message was unsent or hidden, now or before its push came. True: the row must be cancelled, or show the message before it by an [intend] of its own. */
    fun removeMessage(tag: String, seq: Long, now: Long): Boolean {
        begin(tag, now)
        db.execute("INSERT OR IGNORE INTO android_row_gone VALUES (?, ?, ?)", arguments(generation, tag, seq))
        touch(tag, now)
        return dropWanted(tag)
    }

    /**
     * Nothing is wanted any more if what was wanted is over. True if nothing is wanted and something may be on screen.
     *
     * What was wanted and never confirmed may have been posted all the same. It counts as shown from here on, also in place of an older message that was confirmed, until the
     * cancel or what is posted next is confirmed: to take back a row that never stood costs nothing, and a removed text must not stay on a lock screen.
     */
    private fun dropWanted(tag: String): Boolean {
        val line = line(tag) ?: return false
        val isOver = line.wanted != null && line.isOver(line.wanted.seq)
        if (isOver) {
            db.execute("UPDATE android_row SET shown_seq = wanted_seq, shown_stage = wanted_stage, " +
                "wanted_seq = NULL, wanted_stage = NULL, source = NULL WHERE generation = ? AND tag = ?", arguments(generation, tag))
        }
        return isOver || line.wanted == null && line.shown != null
    }

    /**
     * Takes away the lines whose time is over: nothing is on screen or wanted, no job is open for the tag, and what must never come back has not changed for
     * [FixedChoices.notificationMemory], longer than any push of a message lives. Doing it later does no harm ([Write.LIGHT]).
     */
    fun sweep(openTags: Set<String>, now: Long) {
        // A clock that was set back would keep them for as long as it was ahead.
        db.execute("UPDATE android_row SET changed_at = ?1 WHERE changed_at > ?1", arguments(now))
        val old = db.fetchAll(
            "SELECT generation, tag FROM android_row WHERE wanted_seq IS NULL AND shown_seq IS NULL AND changed_at <= ?", arguments(now - FixedChoices.notificationMemory.inWholeMilliseconds),
        ) { it.long(0) to it.text(1)!! }
        for ((made, tag) in old) if (tag !in openTags) db.execute("DELETE FROM android_row WHERE generation = ? AND tag = ?", arguments(made, tag))
    }

    private fun begin(tag: String, now: Long) =
        db.execute("INSERT OR IGNORE INTO android_row (generation, tag, changed_at) VALUES (?, ?, ?)", arguments(generation, tag, now))

    private fun touch(tag: String, now: Long) = db.execute("UPDATE android_row SET changed_at = ? WHERE generation = ? AND tag = ?", arguments(now, generation, tag))

    /** A position only ever moves forward. */
    private fun raise(column: String, tag: String, seq: Long, now: Long) = db.execute(
        "UPDATE android_row SET $column = ?1, changed_at = ?2 WHERE generation = ?3 AND tag = ?4 AND $column < ?1", arguments(seq, now, generation, tag),
    )

    private fun line(row: Row): RowLine {
        val tag = row.text(0)!!
        val gone = db.fetchAll("SELECT seq FROM android_row_gone WHERE generation = ? AND tag = ?", arguments(generation, tag)) { it.long(0) }.toSet()
        return RowLine(tag, row.place(1), row.place(3), row.long(5), row.long(6), row.long(7), gone, row.blob(8))
    }

    /** A stage that this version does not know is the least one: the row is made again. */
    private fun Row.place(column: Int) =
        if (isNull(column)) null else RowPlace(long(column), RowStage.entries.find { it.stored == long(column + 1) } ?: RowStage.FALLBACK)

    private companion object {
        const val COLUMNS = "tag, wanted_seq, wanted_stage, shown_seq, shown_stage, alerted, read, swiped, source"
    }
}

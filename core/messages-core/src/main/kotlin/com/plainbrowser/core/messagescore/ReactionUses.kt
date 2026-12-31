package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesQuickReactions
import com.plainbrowser.core.browsercore.messagesReactionDefaultStep
import com.plainbrowser.core.browsercore.messagesReactionDefaultWeight
import com.plainbrowser.core.browsercore.messagesReactionEmojiKept
import com.plainbrowser.core.browsercore.messagesReactionHalfLife
import com.plainbrowser.core.browsercore.messagesReactionUsesPerEmoji
import kotlin.math.floor
import kotlin.math.pow
import kotlin.time.DurationUnit

/**
 * The emoji that the person reacted with, and when: what the quick reactions follow. The account keeps it sealed in its settings (`reaction_uses`,
 * protocol 9B), so that it is there on a new phone too.
 *
 * Two phones put theirs together by joining the times and cutting again. Twice changes nothing, and neither does the order of two. Of three it can,
 * by the cut, so a phone puts only its own unsent uses on top of what the account has, never on a sum that it kept.
 *
 * It counts an emoji that is newer than this phone, so that a write of this phone does not lose what the person's newer phone counted. The row
 * leaves such a one out.
 */
class ReactionUses private constructor(private val emoji: ReactionEmoji, all: Map<String, Collection<ULong>>) {
    /** The uses of each emoji in seconds since 1970, the newest first, each once. */
    val times: Map<String, List<ULong>> = java.util.Map.copyOf(cut(all))

    val isEmpty: Boolean get() = times.isEmpty()

    override fun toString() = "ReactionUses"
    override fun equals(other: Any?) = other is ReactionUses && times == other.times
    override fun hashCode() = times.hashCode()

    /** With a reaction with [text] at [seconds]. What is no emoji changes nothing. */
    fun noting(text: String, seconds: ULong): ReactionUses = merged(of(emoji, mapOf(text to listOf(seconds))))

    fun merged(other: ReactionUses): ReactionUses =
        ReactionUses(emoji, (times.keys + other.times.keys).associateWith { times[it].orEmpty() + other.times[it].orEmpty() })

    /** Without the uses of [other], which are written. */
    fun removing(other: ReactionUses): ReactionUses = ReactionUses(emoji, times.mapValues { (key, uses) -> uses - other.times[key].orEmpty().toSet() })

    /** The value of `reaction_uses`. */
    fun json(): JSONValue = JSONValue.Object(times.toSortedMap().map { (key, uses) -> JSONValue.Member(key, JSONValue.Array(uses.map(JSONValue::Whole))) })

    /** The quick reactions at [now], in seconds: as many as there are defaults. */
    fun quickReactions(now: ULong): QuickReactions {
        val defaults = FixedChoices.messagesQuickReactions
        val totals = times.keys.filter { emoji.single(it) != null }.associateWithTo(HashMap()) { score(it, now) }
        defaults.forEachIndexed { place, it ->
            totals[it] = FixedChoices.messagesReactionDefaultWeight - FixedChoices.messagesReactionDefaultStep * place + score(it, now)
        }
        val ranked = totals.keys.sortedWith(
            compareByDescending<String> { totals.getValue(it) }.thenBy { defaults.indexOf(it).toUInt() }
                .thenByDescending { times[it]?.first() ?: 0uL }.then(BY_SCALARS),
        ).take(defaults.size)
        // A default that stays keeps its place. The others take what is free, the best one first from the left.
        val newcomers = (ranked - defaults.toSet()).iterator()
        return QuickReactions(emoji, defaults.map { if (it in ranked) it else newcomers.next() }, ranked)
    }

    /** A use counts 1 when it is new and half as much after each half-life. One of a phone whose clock is fast is new. */
    private fun score(emoji: String, now: ULong): Double =
        times[emoji].orEmpty().sumOf { 0.5.pow((if (now > it) (now - it).toDouble() else 0.0) / HALF_LIFE_S) }

    companion object {
        private val HALF_LIFE_S = FixedChoices.messagesReactionHalfLife.toDouble(DurationUnit.SECONDS)
        private val AHEAD_S: ULong = 86_400u

        /** By code points, which is not the order of the units of a Java string. */
        private val BY_SCALARS = Comparator<String> { a, b ->
            val (one, other) = listOf(a, b).map { it.codePoints().toArray() }
            val at = one.indices.firstOrNull { it >= other.size || one[it] != other[it] }
            if (at == null || at >= other.size) one.size - other.size else one[at] - other[at]
        }

        fun of(emoji: ReactionEmoji, times: Map<String, Collection<ULong>> = emptyMap()): ReactionUses {
            // One list for each emoji: a device can write the same one under any number of names, with marks that nobody sees.
            val clean = HashMap<String, MutableList<ULong>>()
            for ((text, uses) in times) emoji.counted(text)?.let { clean.getOrPut(it, ::ArrayList) += uses }
            return ReactionUses(emoji, clean)
        }

        /**
         * The value of `reaction_uses` in the account's settings, null when it has none. What is not an emoji with its seconds is passed over, never the
         * whole. A time more than a day after [now] would never fade.
         */
        fun read(emoji: ReactionEmoji, json: JSONValue?, now: ULong): ReactionUses {
            val latest = now.plusAtMost(AHEAD_S)
            fun seconds(value: JSONValue): ULong? = when (value) {
                is JSONValue.Whole -> value.number
                // "3.0" and "3e0" are the number 3 to the iPhone.
                is JSONValue.OtherNumber -> value.text.toDouble().takeIf { it >= 0 && floor(it) == it }?.toULong()
                else -> null
            }?.takeIf { it <= latest }
            val members = (json as? JSONValue.Object)?.members.orEmpty()
            return of(emoji, members.associate { (name, value) -> name to (value as? JSONValue.Array)?.items.orEmpty().mapNotNull(::seconds) })
        }

        private fun cut(all: Map<String, Collection<ULong>>): Map<String, List<ULong>> {
            val each = all.mapValues { (_, uses) -> java.util.List.copyOf(uses.distinct().sortedDescending().take(FixedChoices.messagesReactionUsesPerEmoji)) }
                .filterValues { it.isNotEmpty() }
            val last = compareByDescending<String> { each.getValue(it).first() }.then(BY_SCALARS)
            return each.keys.sortedWith(last).take(FixedChoices.messagesReactionEmojiKept).associateWith { each.getValue(it) }
        }
    }
}

/**
 * The quick reactions as they are drawn.
 *
 * @property row in the order of their places
 * @property ranked the same, the best first
 */
class QuickReactions internal constructor(private val emoji: ReactionEmoji, row: List<String>, ranked: List<String>) {
    val row: List<String> = java.util.List.copyOf(row)
    val ranked: List<String> = java.util.List.copyOf(ranked)

    override fun toString() = "QuickReactions"

    /** The best [count] of the row, at least one, for a menu that has not room for all. */
    fun menu(count: Int): List<String> {
        val best = ranked.take(maxOf(1, count))
        return row.filter { it in best }
    }

    /** [shown] with the person's own reaction to the message at its end, unless it is there: it is seen as chosen, and a tap takes it back. */
    fun showing(mine: String?, shown: List<String> = row): List<String> =
        if (mine == null || shown.isEmpty() || mine in shown || emoji.single(mine) == null) shown else shown.dropLast(1) + mine
}

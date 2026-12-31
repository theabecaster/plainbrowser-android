package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesMenuQuickReactions
import com.plainbrowser.core.browsercore.messagesQuickReactions
import com.plainbrowser.core.browsercore.messagesReactionDefaultStep
import com.plainbrowser.core.browsercore.messagesReactionDefaultWeight
import com.plainbrowser.core.browsercore.messagesReactionEmojiKept
import com.plainbrowser.core.browsercore.messagesReactionHalfLife
import com.plainbrowser.core.browsercore.messagesReactionUsesPerEmoji
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What the quick reactions follow (MS-609): `reaction-uses.json` and `ReactionUsesTests.swift`. */
class ReactionUsesTests {
    private val emoji = ReactionEmoji(IPhoneEmoji)
    private val now: ULong = 1_800_000_000u
    private val none = ReactionUses.of(emoji)
    private val fire = points("1F525")
    private val dino = points("1F996")
    private val defaults = FixedChoices.messagesQuickReactions

    private fun uses(vararg times: Pair<String, List<ULong>>) = ReactionUses.of(emoji, mapOf(*times))
    private fun read(json: String, at: ULong = 1_000u) = ReactionUses.read(emoji, StrictJSON.parse(json.toByteArray()), at)
    private fun Row.times() = names().toList().associateWith { numbers(it) }.also { done() }

    @Test fun `each recorded set, merge and record`() = vectors("reaction-uses.json") { file ->
        file.row("rules").run {
            assertEquals(texts("defaults"), defaults)
            assertEquals(int("uses_per_emoji") to int("emoji_kept"), FixedChoices.messagesReactionUsesPerEmoji to FixedChoices.messagesReactionEmojiKept)
            assertEquals(number("half_life_s").toLong(), FixedChoices.messagesReactionHalfLife.inWholeSeconds)
            fun bits(name: String) = row(name).run { Double.fromBits(text("bits").toULong(16).toLong()).also { text("about"); done() } }
            assertEquals(bits("default_weight") to bits("default_step"), FixedChoices.messagesReactionDefaultWeight to FixedChoices.messagesReactionDefaultStep)
            assertEquals(int("in_the_menu"), FixedChoices.messagesMenuQuickReactions)
            done()
        }
        file.each("sets") { set ->
            val name = set.text("name")
            val uses = set.rows("notes").fold(none) { uses, note -> uses.noting(note.text("emoji"), note.number("at")).also { note.done() } }
            assertEquals(set.row("times").times(), uses.times, name)
            set.each("at") { at ->
                val quick = uses.quickReactions(at.number("now"))
                assertEquals(at.texts("row"), quick.row, "$name $at")
                assertEquals(at.texts("ranked"), quick.ranked, "$name $at")
                at.row("menu").run { for (count in names().toList()) assertEquals(texts(count), quick.menu(count.toInt()), "$name $count"); done() }
                assertEquals(at.texts("row_of_five").toSet(), quick.menu(5).toSet(), "$name $at")
            }
        }
        file.each("reads") { assertEquals(it.row("times").times(), read(it.text("json")).times, "$it") }
        file.each("merges") { row ->
            val (one, other) = listOf("one", "other").map { ReactionUses.of(emoji, row.row(it).times()) }
            assertEquals(row.row("merged").times(), one.merged(other).times, "$row")
            assertEquals(row.row("other_way_round").times(), other.merged(one).times, "$row")
            assertEquals(row.row("one_without_the_other").times(), one.removing(other).times, "$row")
        }
        file.each("with_own") { assertEquals(it.texts("row"), none.quickReactions(now).showing(it.textOrNull("mine")), "$it") }
    }

    /** The two strengths of the emoji rule (docs/decisions.md): a phone of Unicode 15.1 and an emoji of 16, a face with bags under its eyes. */
    @Test fun `an emoji newer than the phone is counted, merged and written, not offered`() {
        val new = points("1FAE9")
        val old = ReactionEmoji(PhoneOfUnicode(15))
        val account = ReactionUses.read(old, StrictJSON.parse("""{"$new":[90,80],"$fire":[70]}""".toByteArray()), 100u)
        assertEquals(mapOf(new to listOf(90uL, 80uL), fire to listOf(70uL)), account.times)
        val written = account.merged(ReactionUses.of(old).noting(dino, 95u))
        assertEquals("""{"$fire":[70],"$dino":[95],"$new":[90,80]}""", written.json().serialized().decodeToString())
        val quick = written.quickReactions(100u)
        assertEquals(defaults.take(4) + listOf(dino, fire), quick.row)
        expect(new !in quick.ranked)
        // One's own from the other phone cannot be drawn either.
        assertEquals(quick.row, quick.showing(new))
        // The phone that knows it offers it, the best first.
        val there = ReactionUses.read(emoji, written.json(), 100u).quickReactions(100u)
        assertEquals(listOf(new, dino, fire), there.ranked.take(3))
        assertEquals(defaults, ReactionUses.of(old, mapOf(new to listOf(90uL))).quickReactions(100u).row)
    }

    @Test fun `only one single emoji counts`() {
        for (text in listOf("", "ok", "1", fire + fire, "$fire!", points("1F3FB"), points("1F1E6"), points("200D"), fire.repeat(9), points("E000")))
            assertEquals(none, none.noting(text, 5u), pointsOf(text))
        assertEquals(mapOf(fire to listOf(5uL)), none.noting("$fire\u202E", 5u).times)
    }

    @Test fun `a time is whole seconds and not of the future`() {
        assertEquals(listOf(87_400uL, 7uL, 3uL, 0uL), read("""{"$fire":[true,null,"5",[6],-5,1.5,7,3.0,0.3e1,-0,87401,87400,87400.5,1e999999999,99999999999999999999]}""").times[fire])
        assertEquals(none, ReactionUses.read(emoji, null, now))
        for (json in listOf("[]", "5", "null", "\"$fire\"", """{"$fire":{"a":1}}""", """{"$fire":[]}""")) assertEquals(none, read(json), json)
        assertEquals(listOf(5uL), read("""{"$fire":[5]}""", ULong.MAX_VALUE).times[fire])
    }

    @Test fun `putting together has no order and no twice`() {
        val random = Random(21)
        val some = listOf(fire, dino, "\u2764\uFE0F", points("1F64F"), points("1F44D 1F3FB"))
        fun uses() = ReactionUses.of(emoji, some.shuffled(random).take(3).associateWith { List(random.nextInt(0, 7)) { random.nextInt(12).toULong() } })
        repeat(300) {
            val (a, b, unsent) = List(3) { uses() }
            assertEquals(a, a.merged(a))
            assertEquals(a.merged(b), b.merged(a))
            assertEquals(a.merged(b), a.merged(b).merged(b))
            assertEquals(none, a.removing(a))
            // What a write took along is gone from what waits; what came meanwhile stays.
            val more = unsent.noting(fire, 50u)
            assertEquals(mapOf(fire to listOf(50uL)), more.removing(unsent).times)
        }
    }

    @Test fun `the record stays small`() {
        val twenty = (0uL..<20uL).toList().shuffled(Random(3)).fold(none) { uses, at -> uses.noting(fire, at) }
        assertEquals((12uL..19uL).reversed().toList(), twenty.times[fire])
        val faces = (0x1F600..0x1F640).map { Character.toString(it) }
        val all = faces.foldIndexed(twenty) { i, uses, face -> uses.noting(face, 100u + i.toULong()) }
        assertEquals(faces.takeLast(24).toSet(), all.times.keys)
        // Of the same age, the first by code points stay, on every phone the same ones.
        assertEquals(faces.take(24).toSet(), ReactionUses.of(emoji, faces.reversed().associateWith { listOf(9uL) }).times.keys)
        expect(all.json().serialized().size < 4_096)
    }

    /** The account's settings, as a hostile device may write them: one emoji under 1,001 names, the first of them with 20,000 uses. */
    @Test fun `one emoji under many names is gathered once`() {
        val hidden = (listOf(0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2068)).map { Character.toString(it) }
        val names = hidden.flatMap { a -> hidden.flatMap { b -> hidden.map { c -> fire + a + b + c } } }.take(1_000)
        val given = mapOf(fire to List(20_000) { 0uL }) + names.associateWith { listOf(1uL) }
        assertEquals(1_001, given.size)
        val bytes = allocated { assertEquals(mapOf(fire to listOf(1uL, 0uL)), ReactionUses.of(emoji, given).times) }
        expect(bytes < 8_000_000, "$bytes bytes")
    }

    /** U+FE0F is before U+1F3FB, but its unit is after the first of the tone's two. */
    @Test fun `ties go by code points`() {
        val (plain, toned) = points("261D FE0F") to points("261D 1F3FB")
        val quick = uses(toned to listOf(now), plain to listOf(now)).quickReactions(now)
        assertEquals(listOf(plain, toned), quick.ranked.take(2))
        val flags = uses(points("1F468 200D 1F469") to listOf(now), points("1F468") to listOf(now)).quickReactions(now)
        assertEquals(listOf(points("1F468"), points("1F468 200D 1F469")), flags.ranked.take(2))
    }

    @Test fun `a use fades and one of a fast clock does not count more`() {
        val once = none.noting(fire, now)
        expect(fire in once.quickReactions(now + 15u * 86_400u).row)
        assertEquals(defaults, once.quickReactions(now + 17u * 86_400u).row)
        // Ahead by most of a day it counts 1, and an old use beside a new one is more than that.
        val ahead = uses(fire to listOf(now + 80_000u), dino to listOf(now, now - 84u * 86_400u)).quickReactions(now)
        assertEquals(listOf(dino, fire), ahead.ranked.take(2))
    }

    @Test fun `the menu keeps the best, at least one`() {
        val quick = none.noting(dino, now).quickReactions(now)
        assertEquals(defaults.take(5) + dino, quick.row)
        assertEquals(defaults.take(3) + dino, quick.menu(4))
        for (count in listOf(1, 0, -3)) assertEquals(listOf(dino), quick.menu(count))
        assertEquals(quick.row, quick.menu(99))
        assertEquals(defaults.take(3) + fire, quick.showing(fire, quick.menu(4)))
        assertEquals(quick.menu(4), quick.showing(dino, quick.menu(4)))
        assertEquals(listOf<String>(), quick.showing(fire, emptyList()))
    }

    @Test fun `it keeps what it was given and says nothing`() {
        val times = mutableListOf(5uL)
        val given = mutableMapOf(fire to times)
        val uses = ReactionUses.of(emoji, given)
        times += 6u
        given.clear()
        assertEquals(mapOf(fire to listOf(5uL)), uses.times)
        assertEquals(listOf("ReactionUses", "QuickReactions"), listOf("$uses", "${uses.quickReactions(now)}"))
    }
}

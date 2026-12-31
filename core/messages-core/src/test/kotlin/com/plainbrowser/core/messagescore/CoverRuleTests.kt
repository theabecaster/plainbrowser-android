package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What is covered (MS-703, MS-708): `cover-rule.json`, by the pinned `HiddenMessages.swift`. */
class CoverRuleTests {
    private val it = id(1)
    private val other = id(2)
    private fun rule(marks: Map<ID16, Boolean> = emptyMap(), shown: Set<ID16> = emptySet(), sentHere: Set<ID16> = emptySet(), hidesMedia: Boolean = false) =
        CoverRule(marks, shown, sentHere, hidesMedia)

    @Test fun `the recorded table`() = vectors("cover-rule.json") { file ->
        val asked = HashSet<List<Any?>>()
        file.each("table") { row ->
            val mark = row.raw("mark") as Boolean?
            fun ids(name: String) = if (row.on(name)) setOf(it) else emptySet()
            val rule = rule(mark?.let { on -> mapOf(it to on) }.orEmpty(), ids("shown"), ids("sent_here"), row.on("chat_hides_media"))
            val covered = rule.isCovered(it, Hideable(isMessage = true, row.on("is_hidden"), row.on("carries_media")))
            assertEquals(row.on("covered"), covered, "$row")
            asked += listOf("mark", "shown", "sent_here", "chat_hides_media", "is_hidden", "carries_media").map(row::raw)
        }
        // Three states of the mark and five times yes or no: each once.
        assertEquals(96, asked.size)
        val hidden = Hideable(isMessage = true, isMarked = true, carriesMedia = false)
        val others = mapOf(
            "marked" to rule(mapOf(other to true)), "unmarked" to rule(mapOf(other to false)), "shown" to rule(shown = setOf(other)),
            "sent here" to rule(sentHere = setOf(other)),
        )
        file.each("others") { row -> assertEquals(row.on("covered"), others.getValue(row.text("other_was")).isCovered(it, hidden), "$row") }
        file.each("kinds") { row ->
            val what = Hideable(!row.text("holds").startsWith("notice"), row.on("marked"), row.on("carries_media"))
            assertEquals(row.on("can_hide"), what.isMessage, "$row")
            assertEquals(row.on("hidden"), what.isHidden(hidesMedia = false), "$row")
            assertEquals(row.on("hidden_where_the_chat_hides_media"), what.isHidden(hidesMedia = true), "$row")
            assertEquals(row.on("by_the_chat"), what.isHiddenByChat(hidesMedia = true), "$row")
        }
    }

    /** The iPhone asks that before the rule. Here nobody can forget it. */
    @Test fun `a notice is never covered`() {
        for (marked in listOf(true, false)) for (media in listOf(true, false)) {
            val notice = Hideable(isMessage = false, marked, media)
            assertEquals(false, rule(mapOf(it to true), hidesMedia = true).isCovered(it, notice), "$marked $media")
            assertEquals(false, notice.isHiddenByChat(hidesMedia = true))
        }
        assertEquals(false, Hideable(isMessage = true, isMarked = true, carriesMedia = true).isHiddenByChat(hidesMedia = false))
    }

    @Test fun `a rule keeps what it was given`() {
        val marks = mutableMapOf(it to true)
        val shown = mutableSetOf<ID16>()
        val rule = CoverRule(marks, shown, emptySet(), hidesMedia = false)
        marks.clear()
        shown += it
        assertEquals(true, rule.isCovered(it, Hideable(isMessage = true, isMarked = false, carriesMedia = false)))
        assertEquals("CoverRule", "$rule")
    }
}

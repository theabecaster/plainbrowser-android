package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `CommentMentionCardTests.swift`, what it asks of a body. What the card then means (`CommentMentionRules`) is a later step's. */
class CommentMentionCardTests {
    private val bodies = phoneBodies
    private val url = "https://plain.app/c/nytimes.com/01a23e59-d788-77ed-85e7-19a7d552df44"
    private fun card(mention: String): CardData = (need(bodies.orNull("""{"t":"card","url":"$url","title":"nytimes.com","mention":$mention}""")) as Body.Card).card
    private val shared: Body.Card get() = need(bodies.orNull(fixtureText("body-card-mention.json"))) as Body.Card

    @Test fun test19_theFixtureCarriesTheCommentAndItsKeptPage() {
        val card = shared.card
        expect(card.title == "nytimes.com" && card.handle == "ana")
        assertEquals("@robin this is the part I meant\nsecond line", card.caption)
        assertEquals("https://www.nytimes.com/2026/12/10/climate/story.html?smid=url-share", card.mention?.page)
    }

    @Test fun test22_aWrongTypeInsideMentionIsNeverMalformed() {
        for (wrong in listOf("\"yes\"", "true", "1", "[]", "null")) assertNull(card(wrong).mention, wrong)
        for (page in listOf("7", "{}", "[]", "null", "true")) {
            val mention = card("""{"page":$page}""").mention
            expect(mention != null && mention.page == null, page)
        }
        expect(card("{}").mention.let { it != null && it.page == null })
        // Which pages count is not asked here.
        assertEquals("http://www.nytimes.com/a", card("""{"page":"http://www.nytimes.com/a"}""").mention?.page)
        assertEquals("", card("""{"page":""}""").mention?.page)
    }

    @Test fun test23_aDuplicateMemberIsMalformed() {
        assertNull(bodies.orNull("""{"t":"card","url":"$url","mention":{},"mention":{}}"""))
        assertNull(bodies.orNull("""{"t":"card","url":"$url","mention":{"page":"a","page":"b"}}"""))
    }

    @Test fun test41_anOldBuildSeesTheSameCommentCard() {
        val with = StrictJSON.parse(fixtureText("body-card-mention.json").toByteArray()) as JSONValue.Object
        val without = bodies.read(JSONValue.Object(with.members.filter { it.name != CardMention.MEMBER })) as Body.Card
        assertNull(without.card.mention)
        same(shared.card.copy(mention = null), without.card, "the other members")
    }

    @Test fun test54_unknownMembersInsideMentionAreIgnored() =
        assertEquals("https://www.nytimes.com/a", card("""{"page":"https://www.nytimes.com/a","later":{"x":1}}""").mention?.page)
}

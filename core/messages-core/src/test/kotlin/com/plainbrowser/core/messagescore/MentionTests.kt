package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `MentionTests.swift` and the lists of `text-rules.json` about mentions. The text with the names of today in it (`MentionDisplay.make`) and
 * the addresses without a scheme are MS-327's, and so are the four Swift tests about them.
 */
class MentionTests {
    private val bodies = phoneBodies
    private val rules = bodies.mentions
    private val ana = uuid("01a23e59-d788-77ed-85e7-19a7d552df44")
    private val leo = uuid("01a23e59-d788-77ed-85e7-19a7d552df45")

    private fun text(text: String, ranges: String) = String(
        JSONValue.Object(listOf(JSONValue.Member("t", JSONValue.Text("text")), JSONValue.Member("text", JSONValue.Text(text)))).serialized(),
    ).dropLast(1) + ""","mention_ranges":$ranges}"""

    private fun ranges(text: String, ranges: String) = rules.ranges(StrictJSON.parse(text(text, ranges).toByteArray()))
    private fun range(id: ID16, s: Int, l: Int) = """{"a":"${id.uuidString}","s":$s,"l":$l}"""
    private fun List<MentionRange>.written() = map { "${if (it.account == ana) "ana" else if (it.account == leo) "leo" else "?"} ${it.start} ${it.length}" }

    @Test fun `ranges, words, addresses and handles are what they are on the iPhone`() {
        val file = fixtureOfVectors("text-rules.json")
        val people = mapOf("a" to id(1), "b" to id(2))
        fun range(text: String) = text.split(' ').let { (who, start, length) -> MentionRange(people.getValue(who), start.toInt(), length.toInt()) }
        file.each("mention_ranges") { e ->
            val given = e.texts("ranges").map(::range).joinToString(",", "[", "]") { range(it.account, it.start, it.length) }
            val held = ranges(points(e.text("text")), given)
            assertEquals(e.texts("is"), held.map { r -> "${people.entries.first { it.value == r.account }.key} ${r.start} ${r.length}" }, e.text("name"))
        }
        file.each("mention_words") { e ->
            val held = MessageMentions.wordsName(points(e.text("words")), e.textOrNull("name")?.let(::points), e.textOrNull("handle")?.let(::points))
            assertEquals(e.on("is"), held, "$e")
        }
        file.each("handle_ranges") { e ->
            val found = rules.handleRanges(points(e.text("text")), listOf(ana to points(e.text("handle"))))
            assertEquals(e.texts("is"), found.map { "${it.start} ${it.length}" }, "$e")
        }
        // What is no character shows on the iPhone as a sign for that; here it is taken out of every text, and nothing is left to see.
        val none = (0xFDD0..0xFDEF) + listOf(0xFFFE, 0xFFFF, 0x1FFFE, 0x1FFFF)
        assertEquals(spans(file.texts("unseen")) + none, scalars { MessageMentions.shownName(it, null) == null })
        var lost = 0
        file.each("links") { e ->
            val text = points(e.text("text"))
            val found = WebAddresses.explicit(text)
            // Addresses after one whose host is a % or ^ count here (docs/decisions.md).
            val broken = Regex("https://[%^]").find(text)?.range?.first ?: text.length
            if (broken < text.length && found.any { it.first > broken }) lost++
            if (text == "a.b/c/https://b.com") {
                // Any site before a scheme counts here (docs/decisions.md).
                assertEquals(listOf("6 13") to listOf(text.indices), e.texts("is") to found)
                return@each
            }
            assertEquals(e.texts("is"), found.filter { it.first < broken }.map { "${it.first} ${it.last - it.first + 1}" }, text.take(80))
        }
        assertEquals(9, lost)
    }

    @Test fun aValidRangeParses() {
        assertEquals(listOf("ana 0 3"), ranges("Ana, are you in?", "[${range(ana, 0, 3)}]").written())
        same(Body.Text("Ana, are you in?"), bodies.orNull(text("Ana, are you in?", "[${range(ana, 0, 3)}]")), "an ordinary text")
    }

    @Test fun outOfBoundsOverlapAndEmptyAreLeftOut() {
        val text = "Ana and Leo"
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 8, 4)}]").written())
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 0, 0)}]").written())
        assertEquals(listOf("ana 0 3"), ranges(text, "[${range(ana, 0, 3)},${range(leo, 2, 3)}]").written())
        assertEquals(listOf("ana 0 3", "leo 8 3"), ranges(text, "[${range(leo, 8, 3)},${range(ana, 0, 3)}]").written())
        // Of two from one place the shorter counts, and of two that are the same the first.
        assertEquals(listOf("leo 0 3"), ranges(text, "[${range(ana, 0, 7)},${range(leo, 0, 3)}]").written())
        assertEquals(listOf("leo 0 3"), ranges(text, "[${range(leo, 0, 3)},${range(ana, 0, 3)}]").written())
        // One that does not hold alone takes no place from another.
        assertEquals(listOf("leo 2 3"), ranges("a\nb Leo", "[${range(ana, 0, 3)},${range(leo, 2, 3)}]").written())
    }

    @Test fun aRangeNeverSplitsACharacter() {
        val text = "\uD83D\uDC4B\uD83C\uDFFD Ana"
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 1, 3)}]").written())
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 2, 3)}]").written())
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 0, 2)}]").written())
        assertEquals(listOf("ana 5 3"), ranges(text, "[${range(ana, 5, 3)}]").written())
        val family = "\uD83D\uDC69\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(emptyList<String>(), ranges(family, "[${range(ana, 0, 2)}]").written())
        assertEquals(listOf("ana 0 8"), ranges(family, "[${range(ana, 0, 8)}]").written())
    }

    @Test fun badShapesShowPlainTextNeverMalformed() {
        val id = ana.uuidString
        for (list in listOf(
            "\"x\"", "{}", "[1]", """[{"a":"nope","s":0,"l":3}]""", """[{"a":"${id.uppercase()}","s":0,"l":3}]""", """[{"a":"$id","s":"0","l":3}]""",
            """[{"a":"$id","s":0}]""", """[{"a":"$id","l":3}]""", "null", "[]", """[{"a":"$id","s":0,"l":9007199254740991}]""",
            """[{"a":"$id","s":0,"l":4294967299}]""",
            """[{"a":"$id","s":2147483648,"l":3}]""", """[{"a":"$id","s":4294967296,"l":3}]""", """[{"a":"$id","s":2147483647,"l":256}]""",
        )) {
            assertEquals(emptyList<String>(), ranges("Ana, hi", list).written(), list)
            expect(bodies.orNull(text("Ana, hi", list)) is Body.Text, list)
        }
        // One wrong entry goes alone.
        assertEquals(listOf("ana 0 3"), ranges("Ana, hi", "[1,${range(ana, 0, 3)}]").written())
        fun many(count: Int) = List(count) { range(ana, 0, 3) }.joinToString(",", "[", "]")
        assertEquals(listOf("ana 0 3"), ranges("Ana, hi", many(32)).written())
        assertEquals(emptyList<String>(), ranges("Ana, hi", many(33)).written())
        assertEquals(listOf("ana 0 256"), ranges("a".repeat(300), "[${range(ana, 0, 256)}]").written())
        assertEquals(emptyList<String>(), ranges("a".repeat(300), "[${range(ana, 0, 257)}]").written())
        assertEquals(emptyList<String>(), rules.valid(listOf(MentionRange(ana, 0, 257)), "a".repeat(300)).written())
        for ((start, length) in listOf(Int.MAX_VALUE to 1, -1 to 2, 0 to -1, Int.MIN_VALUE to Int.MIN_VALUE, 1 to Int.MAX_VALUE)) {
            val held = assertDoesNotThrow<List<MentionRange>>({ rules.valid(listOf(MentionRange(ana, start, length)), "Ana, hi") }, "$start $length")
            assertEquals(emptyList<String>(), held.written(), "$start $length")
        }
    }

    @Test fun aFractionIsMalformedEverywhereAsBefore() =
        assertNull(bodies.orNull(text("Ana", """[{"a":"${ana.uuidString}","s":0,"l":3.0}]""")))

    @Test fun textTheRulesWouldChangeKeepsNoRanges() {
        assertEquals(emptyList<String>(), ranges("\u200FAna", "[${range(ana, 1, 3)}]").written())
        assertEquals(emptyList<String>(), ranges("Rene\u0301 hi", "[${range(ana, 0, 5)}]").written())
        // A half of a pair is not a text, and U+FFFD of it is another one.
        val half = StrictJSON.parse(text("Ana", "[${range(ana, 0, 3)}]").toByteArray()) as JSONValue.Object
        val broken = JSONValue.Object(half.members.map { if (it.name == "text") JSONValue.Member("text", JSONValue.Text("Ana\uD83D")) else it })
        assertEquals(emptyList<String>(), rules.ranges(broken).written())
    }

    @Test fun unknownMembersOfARangeAreIgnored() =
        assertEquals(listOf("ana 0 3"), ranges("Ana", """[{"a":"${ana.uuidString}","s":0,"l":3,"future":true}]""").written())

    @Test fun typedHandlesBecomeRanges() {
        val found = rules.handleRanges("@ana and @Leo_x, ana@mail.com, @anabel", listOf(ana to "ana", leo to "leo_x"))
        assertEquals(listOf("ana 0 4", "leo 9 6"), found.written())
        assertEquals(emptyList<String>(), rules.handleRanges("@ana hi", listOf(ana to "ana"), listOf(MentionRange(leo, 0, 4))).written())
        // One for each person, the first that holds: the one in the address does not.
        assertEquals(listOf("ana 19 4"), rules.handleRanges("https://a.com/@ana @ana @ana", listOf(ana to "ana")).written())
        assertEquals(emptyList<String>(), rules.handleRanges("@", listOf(ana to "")).written())
    }

    private fun ping(json: String, own: OwnIdentity, isGroup: Boolean = true, asked: Notify = Notify.Ping): Notify {
        val value = StrictJSON.parse(json.toByteArray())
        val h = TwoPeople().header("x".toByteArray(), notify = asked).copy(senderAccount = leo, recipientAccount = ana)
        return EnvelopeMatrix.effectiveNotify(asked, h, bodies.read(value), rules.ranges(value), own, isGroup, rules)
    }

    @Test fun aRangeNamingTheReaderLetsPingStand() {
        val json = text("Ana, are you in?", "[${range(ana, 0, 3)}]")
        fun own(handle: String?, name: String?, account: ID16 = ana) = OwnIdentity(account, id(1), handle, name)
        assertEquals(Notify.Ping, ping(json, own("ana", "Ana")))
        assertEquals(Notify.Normal, ping(json, own("robin", "Robin")))
        assertEquals(Notify.Normal, ping(json, own("ana", "Ana"), isGroup = false))
        assertEquals(Notify.Normal, ping(json, own("leo", "Leo", leo)))
        assertEquals(Notify.Normal, ping(json, own("ana", "Ana", id(7))))
        assertEquals(Notify.Normal, ping("""{"t":"text","text":"Ana, are you in?"}""", own("ana", null)))
        assertEquals(Notify.Normal, ping(json, own("ana", "Ana"), asked = Notify.Normal))
        assertEquals(emptyList<String>(), ranges("hi\u200B", "[${range(ana, 2, 1)}]").written())
        // A caption names people too, and an edit alerts nobody.
        val card = """{"t":"card","url":"https://a.b","text":"Ana?","mention_ranges":[${range(ana, 0, 3)}]}"""
        assertEquals(Notify.Ping, ping(card, own("ana", "Ana")))
    }

    @Test fun aRangeOverAnAddressIsRefused() {
        val text = "see https://example.com/robin now"
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 24, 5)}]").written())
        assertEquals(listOf("ana 0 3"), ranges(text, "[${range(ana, 0, 3)}]").written())
        assertEquals(listOf("ana 30 3"), ranges(text, "[${range(ana, 30, 3)}]").written())
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 28, 5)}]").written())
        assertEquals(emptyList<String>(), ranges(text, "[${range(ana, 0, 5)}]").written())
        assertEquals(listOf("ana 0 4"), ranges(text, "[${range(ana, 0, 4)}]").written())
    }

    @Test fun membersOnlyAndNeverTheSender() {
        val both = listOf(MentionRange(ana, 0, 3), MentionRange(leo, 4, 3))
        assertEquals(listOf("ana 0 3"), MessageMentions.ofMembers(both, setOf(ana), leo).written())
        assertEquals(listOf("leo 4 3"), MessageMentions.ofMembers(both, setOf(ana, leo), ana).written())
        assertEquals(listOf("leo 4 3"), MessageMentions.ofMembers(both, setOf(leo), id(5)).written(), "ana is no member")
    }

    @Test fun theOldHandleRuleGoesThroughTheSameSet() {
        val own = OwnIdentity(ana, id(1), "ana", "Ana")
        val id = ana.uuidString
        assertEquals(Notify.Ping, ping("""{"t":"text","text":"@ana you in?","mentions":["$id"]}""", own))
        assertEquals(Notify.Normal, ping("""{"t":"text","text":"https://youtube.com/@ana","mentions":["$id"]}""", own))
        assertEquals(Notify.Normal, ping("""{"t":"text","text":"@ana hi","mentions":["$id"],"mention_ranges":[${range(leo, 0, 4)}]}""", own))
    }

    @Test fun unrelatedWordsAreNeverNamed() {
        expect(MessageMentions.wordsName("Ana", "ana", "ana_m"))
        expect(MessageMentions.wordsName("@ANA_M", "Ana", "ana_m"))
        expect(!MessageMentions.wordsName("I approve this payment", "Ana", "ana_m"))
        expect(!MessageMentions.wordsName("", null, null) && !MessageMentions.wordsName("", "", "") && !MessageMentions.wordsName("@", null, ""))
    }

    @Test fun `a name in another spelling is the same name`() {
        for ((a, b) in listOf("Rene\u0301" to "REN\u00C9", "\u1FB4" to "\u03B1\u0345\u0301", "\u03B1\u0345\u0301" to "\u03B1\u0301\u0345")) {
            expect(MessageMentions.wordsName(a, b, null), "$a $b")
        }
    }

    /** A text that counts how often one of its characters is asked for. */
    private class Counting(private val text: String, private val reads: IntArray = IntArray(1)) : CharSequence {
        val count get() = reads[0]
        override val length get() = text.length
        override fun get(index: Int): Char = text[index].also { reads[0]++ }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.substring(startIndex, endIndex).also { reads[0] += it.length }
        override fun toString() = text.also { reads[0] += it.length }
    }

    @Test fun `a text is looked through for addresses in a time that its length bounds`() {
        val texts = listOf(
            "https://%/".repeat(100) + "(".repeat(2999) + ")", "https://%/".repeat(400), "://".repeat(1333), "https://".repeat(500), "http://a".repeat(500), "https://a.com/" + ")".repeat(3900),
            "https://a.com/" + "(".repeat(3900), "https://a.com/" + "({<".repeat(1300), "https://a.com/" + "(".repeat(1950) + ")".repeat(1950), "mailto:http://".repeat(280),
            "mailto:http://a/".repeat(250), "a.".repeat(1990) + "a/https://a.com", "a/".repeat(100) + "https://a.com ".repeat(200), "https://a.com/@ana ".repeat(210), "https://a@".repeat(400),
            "https://a.com/" + ".".repeat(3900), "https://a:".repeat(400), "https://[".repeat(440), "a".repeat(3980) + "https://a",
            "https://".repeat(5000), "https://a.com/(((".repeat(2000) + ")", "mailto:@http://".repeat(2000), "https://a" + ".https://a".repeat(3000),
        )
        for (text in texts) {
            // An address is 2,048 long at the most and a scheme eight, so that 256 of them can look at the same place, and a few passes go over all.
            val counting = Counting(text)
            assertEquals(WebAddresses.explicit(text), WebAddresses.explicit(counting))
            expect(counting.count <= 300 * text.length, "${counting.count} for ${text.length}: ${text.take(40)}")
        }
        // Not only a message's length: nothing here may end in a full stack either.
        val long = "a.".repeat(100_000) + "a/https://a.com/b"
        assertEquals(listOf(0 until long.length), WebAddresses.explicit(long).map { it.first..it.last })
    }

    @Test fun `no mention stands over the second address either`() {
        val text = "https://a.com/ana, https://b.com/ana ana"
        assertEquals(listOf("ana 37 3"), ranges(text, "[${range(ana, 14, 3)},${range(ana, 33, 3)},${range(ana, 37, 3)}]").written())
    }

    @Test fun `many handles in one text become one range each`() {
        val found = rules.readerRanges(List(32) { MentionRange(leo, it * 5, 4) }, "@ana ".repeat(800), List(32) { if (it == 0) ana else id(it) }) { "ana" }
        // The 32 that were given, and the first handle after them for each person who is in the list.
        assertEquals(listOf("leo 0 4", "ana 160 4"), found.written().filterIndexed { at, _ -> at == 0 || at == 32 })
        expect(found.size <= 64)
    }
}

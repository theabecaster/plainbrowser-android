package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The JSON tests of `StrictRulesTests.swift`. Its tests of bodies, commits and reports belong to later steps. */
class StrictRulesTests {
    private fun json(s: String) = StrictJSON.parse(s.toByteArray())
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun whole(n: Int) = JSONValue.Whole(n.toULong())
    private val syntaxErrors = listOf("", "{", "[1,]", "{\"a\":1,}", "01", "1.", "+1", "\"a\nb\"", "nul", "{} x", "\uFEFF{}", "'a'", "\"\\x\"")
    private val otherNumbers = listOf("9007199254740992", "-1", "1.5", "1e2", "-0")

    @Test fun strictJSONRefusesWhatIJSONForbids() {
        assertEquals(
            JSONValue.Object(listOf(
                JSONValue.Member("a", whole(1)),
                JSONValue.Member("b", JSONValue.Array(listOf(JSONValue.Bool(true), JSONValue.Null, JSONValue.Text("x")))),
            )),
            json("""{"a":1,"b":[true,null,"x"]}"""),
        )
        refuses(JSONError.DuplicateMember) { json("""{"a":1,"a":2}""") }
        refuses(JSONError.DuplicateMember) { json("""{"a":1,"\u0061":2}""") }
        // Two spellings of "é" are two names, and each is found by its own spelling.
        val two = json("""{"é":1,"e\u0301":2}""")
        expect(two.member("é") == whole(1) && two.member("e\u0301") == whole(2))
        refuses(JSONError.InvalidUTF8) { StrictJSON.parse(bytes(0x22, 0xC3, 0x28, 0x22)) }
        refuses(JSONError.InvalidUTF8) { json(""""\ud800"""") }
        refuses(JSONError.InvalidUTF8) { json(""""\udc00\ud800"""") }
        refuses(JSONError.InvalidUTF8) { json(""""\uffff"""") }
        refuses(JSONError.InvalidUTF8) { StrictJSON.parse(bytes(0x22, 0xEF, 0xB7, 0x90, 0x22)) }
        assertEquals(JSONValue.Text("😀"), json(""""\ud83d\ude00""""))
        for (bad in syntaxErrors) refuses(JSONError.Syntax, bad) { json(bad) }
        refuses(JSONError.TooDeep) { json("[".repeat(40) + "]".repeat(40)) }
        // Integers are 0 to 2^53 - 1; anything else is kept apart and refused by typed readers.
        assertEquals(JSONValue.Whole(9_007_199_254_740_991uL), json("9007199254740991"))
        for (other in otherNumbers) assertEquals(JSONValue.OtherNumber(other), json(other))
        val v = json("""{"s":"a\"\\\n\u0001é","n":7}""")
        assertEquals(v, StrictJSON.parse(v.serialized()))
    }

    @Test fun strictJSONValidateMatchesParseAndNumberRules() {
        fun validate(s: String, allowRelevanceScore: Boolean = false) = StrictJSON.parseWire(s.toByteArray(), allowRelevanceScore)
        validate("""{"a":1,"b":[true,false,null,"x","😀","\ud83d\ude00","é"]}""")
        validate("""{"é":1,"e\u0301":2}""")
        validate("9007199254740991")
        validate((0..<20).joinToString(",", "{", "}") { "\"k$it\":$it" })
        refuses(JSONError.DuplicateMember) { validate((0..<15).joinToString(",", "{", ",\"k0\":99}") { "\"k$it\":$it" }) }
        refuses(JSONError.DuplicateMember) { validate("""{"a":1,"a":2}""") }
        refuses(JSONError.DuplicateMember) { validate("""{"a":1,"\u0061":2}""") }
        refuses(JSONError.DuplicateMember) { validate("""{"":1,"":2}""") }
        refuses(JSONError.InvalidUTF8) { StrictJSON.parseWire(bytes(0x22, 0xC3, 0x28, 0x22)) }
        refuses(JSONError.InvalidUTF8) { StrictJSON.parseWire(bytes(0xFF)) }
        refuses(JSONError.InvalidUTF8) { StrictJSON.parseWire(bytes(0x22, 0xF0, 0x9F, 0xBF, 0xBE, 0x22)) }
        refuses(JSONError.InvalidUTF8) { validate(""""\ud800"""") }
        refuses(JSONError.InvalidUTF8) { validate(""""\udc00\ud800"""") }
        refuses(JSONError.InvalidUTF8) { validate(""""\uffff"""") }
        refuses(JSONError.InvalidUTF8) { StrictJSON.parseWire(bytes(0x22, 0xEF, 0xB7, 0x90, 0x22)) }
        for (bad in syntaxErrors) refuses(JSONError.Syntax, bad) { validate(bad) }
        refuses(JSONError.TooDeep) { validate("[".repeat(40) + "]".repeat(40)) }
        for (bad in otherNumbers) refuses(JSONError.BadNumber, bad) { validate(bad) }
        refuses(JSONError.BadNumber) { validate("""{"aps":{"relevance-score":0.8}}""") }
        validate("""{"aps":{"relevance-score":0.8}}""", true)
        validate("""{"aps":{"relevance-score":0}}""", true)
        validate("""{"aps":{"relevance-score":1}}""", true)
        validate("""{"\u0061ps":{"relevance\u002dscore":0.5}}""", true)
        for (bad in listOf(
            """{"aps":{"relevance-score":2}}""", """{"aps":{"relevance-score":1.1}}""", """{"aps":{"relevance-score":-0.1}}""",
            """{"aps":{"relevance-score":[0.5]}}""", """{"other":{"relevance-score":0.5}}""",
        )) refuses(JSONError.BadNumber, bad) { validate(bad, true) }
        // What is no JSON goes before a number out of range.
        refuses(JSONError.DuplicateMember) { validate("""{"a":1.5,"a":2}""", true) }
        refuses(JSONError.Syntax) { validate("""{"a":1.5,}""", true) }
    }

    @Test fun bodyMemberTables() {
        fun parse(text: String): Body? = phoneBodies.orNull(text)
        val uuid = "01a23e59-d788-77ed-85e7-19a7d552df44"
        val id = uuid(uuid)
        same(Body.Text("hi"), parse("""{"t":"text","text":"hi","extra":{"x":[1]}}"""), "a member that nobody knows")
        for (bad in listOf(
            """{"t":"text"}""", """{"t":"text","text":7}""", """{"t":"text","text":""}""", """{"text":"x"}""", """["t"]""",
            """{"t":"text","text":"a","text":"b"}""", """{"t":"text","text":"x","mentions":["${uuid.uppercase()}"]}""",
            """{"t":"text","text":"x","mentions":["$uuid","$uuid"]}""", """{"t":"text","text":"x","extra":1e0}""", """{"t":"text","text":"x","extra":{"deep":[-1]}}""",
            """{"t":"unsend","target":"$uuid","target_seq":1.0}""", """{"t":"receipt","state":"seen","targets":["$uuid"]}""",
            """{"t":"receipt","state":"read","targets":[]}""", """{"t":"card","url":"http://example.com/"}""", """{"t":"card","url":"https://"}""",
            """{"t":"edit","target":"$uuid","mode":"other"}""", """{"t":"sync","op":"nope"}""", """{"t":"group_meta","commit":"AAAA","name":"x"}""",
            """{"t":"resend_request","targets":[]}""", """{"t":"reaction","target":"$uuid","target_author":"$uuid","emoji":"","remove":false}""",
        )) expect(parse(bad) == null, bad)
        expect(parse("""{"t":"text","text":"${"a".repeat(4000)}"}""") != null)
        expect(parse("""{"t":"text","text":"${"a".repeat(4001)}"}""") == null)
        same(Body.Text("abc\nd \u00E9"), parse("""{"t":"text","text":"a\u202eb\u0000c\nd e\u0301"}"""), "cleaned")
        expect(parse("""{"t":"text","text":"\u202e"}""") == null)
        same(Body.Unknown(""), parse("""{"t":""}"""), "any text is a kind")
        same(
            Body.Reaction(id, id, "👍🏽", true), parse("""{"t":"reaction","target":"$uuid","target_author":"$uuid","emoji":"👍🏽👎","remove":true}"""), "the first of two",
        )
        val delete = """"t":"sync","op":"delete_conversation","conversation_id":"$uuid","through_seq":9"""
        same(Body.Sync(Body.SyncOp.DeleteConversation(id, 9u, null)), parse("{$delete}"), "a delete")
        same(Body.Sync(Body.SyncOp.DeleteConversation(id, 9u, id)), parse("""{$delete,"delete_id":"$uuid"}"""), "a delete with its id")
        val k = "A".repeat(43)
        fun media(type: String, extra: String = "") =
            """{"t":"media","items":[{"id":"$uuid","key":"$k","sha256":"$k","size":10,"type":"$type","w":1,"h":1,"expires_at":5$extra}]}"""
        expect(parse(media("image/jpeg")) != null && parse(media("video/mp4", ""","duration_ms":900""")) != null)
        expect(parse(media("video/mp4")) == null && parse(media("image/gif")) == null)
        expect(parse(media("image/png", ""","thumb":"${"AAAA".repeat(683)}"""")) == null)
        val card = parse("""{"t":"card","url":"https://example.com/p/1","text":"look"}""") as Body.Card
        expect(card.card.isOnlyURL && card.text == "look")
    }
}

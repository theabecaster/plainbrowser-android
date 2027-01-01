package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `TeamBodiesTests.swift`. `shareSendsExactlyTheDetailsAndNotNowOnlyTheChoice` is here by its second half: Android tells nothing of the phone
 * (plan 05, 2.21). The bytes of the pin are in [BodyVectorTests].
 */
class TeamBodiesTests {
    private val bodies = phoneBodies
    private fun json(text: String) = StrictJSON.parse(text.toByteArray())
    private fun members(body: ByteArray) = (StrictJSON.parse(body) as JSONValue.Object).members.associate { it.name to it.value }
    private fun answer(members: String) = TeamAnswer.of(json("""{"t":"team_a","v":1,"in_reply_to":"q1",$members}"""))

    @Test fun aTextsTeamMarkReads() {
        val body = """{"t":"text","text":"Hi","team":{"v":1,"by":"owner","kind":"reply","place":"settings.autofill","in_reply_to":"r1"}}"""
        same(TeamMark(TeamMark.By.Owner, TeamMark.Kind.Reply, "settings.autofill", "r1", null, null, null), TeamMark.of(json(body)), "the mark")
        same(Body.Text("Hi"), bodies.orNull(body), "the text")
    }

    @Test fun aBadMarkIsIgnoredNeverMalformed() {
        for (team in listOf("\"x\"", """{"v":2,"by":"owner","kind":"reply"}""", """{"v":1,"by":"someone","kind":"reply"}""", """{"v":1,"by":"owner"}""", "null")) {
            val body = """{"t":"text","text":"Hi","team":$team}"""
            assertNull(TeamMark.of(json(body)), team)
            expect(bodies.orNull(body) is Body.Text, team)
        }
        assertNull(TeamMark.of(json("""{"t":"text","text":"Hi"}""")))
    }

    @Test fun anAnswerReadsAndIsBounded() {
        val ok = """{"t":"team_a","v":1,"in_reply_to":"q1","kind":"answer","text":"That's Settings › AutoFill.","place":"settings.autofill"}"""
        same(TeamAnswer("q1", "answer", "That's Settings › AutoFill.", "settings.autofill", null, false, null, null), TeamAnswer.of(json(ok)), "the answer")
        assertNull(answer(""""kind":"answer","text":"${"a".repeat(1001)}""""))
        assertNull(TeamAnswer.of(json("""{"t":"text","v":1,"in_reply_to":"q1","kind":"answer","text":"x"}""")))
        same(Body.Unknown("team_a"), bodies.orNull(ok), "never a message")
    }

    @Test fun onlyTheServersTrueMarksAnAnswerAsAI() {
        fun ai(member: String) = need(answer(""""kind":"answer","text":"x"$member""")).ai
        expect(ai(""","ai":true"""))
        for (member in listOf("", ""","ai":false""", ""","ai":"true"""", ""","ai":1""")) expect(!ai(member), member)
    }

    @Test fun theReportCarriesExactlyWhatTheCardShows() {
        val report = TeamReport("r1", "Blank page\u0007 after rotating", "w".repeat(2100), "1.0", 2_612_091_530u, "Android 17", "phone-large", "en")
        val sent = members(TeamBodies.report(report, 80, 2000))
        assertEquals(setOf("t", "v", "id", "subject", "words", "version", "build", "ios", "device", "lang", "contact"), sent.keys)
        same(JSONValue.Text("team_report"), sent["t"], "t")
        same(JSONValue.Text("Blank page after rotating"), sent["subject"], "subject")
        same(JSONValue.Text("w".repeat(2000)), sent["words"], "words")
        same(JSONValue.Text("Android 17"), sent["ios"], "ios")
        same(JSONValue.Bool(true), sent["contact"], "contact")
    }

    @Test fun questionAndConsentShapes() {
        assertEquals(
            """{"build":5,"epoch":2,"expires":100,"id":"q1","lang":"en","provider":"openai","t":"team_q","text":"how do I","v":1}""",
            String(TeamBodies.question("q1", "how do I", 5u, "en", "openai", 2u, 100u, 500)),
        )
        assertEquals(
            """{"after":2,"card_v":1,"epoch":3,"provider":"openai","state":"off","t":"team_consent","v":1}""",
            String(TeamBodies.consent("openai", 1u, TeamBodies.Consent.Off, 3u, after = 2u)),
        )
    }

    @Test fun aDeviceAskReadsOnlyWithAReasonTheAppKnows() {
        for (reason in TeamAnswer.DeviceReason.entries) {
            assertEquals(reason, answer(""""text":"x","kind":"device","reason":"${reason.wireName}"""")?.reason)
        }
        assertNull(answer(""""text":"x","kind":"device""""))
        assertNull(answer(""""text":"x","kind":"device","reason":"imei""""))
        assertNull(need(answer(""""text":"x","kind":"answer","reason":"version"""")).reason)
        expect(!need(answer(""""text":"x","kind":"device","reason":"screen"""")).ai)
    }

    @Test fun shareSendsExactlyTheDetailsAndNotNowOnlyTheChoice() =
        assertEquals("""{"declined":true,"in_reply_to":"q1","t":"team_device","v":1}""", String(TeamBodies.deviceDeclined("q1")))

    @Test fun `every kind that a person sends is one for the matrix that nobody shows`() {
        for (kind in TeamBodies.personKinds + TeamBodies.ANSWER) {
            same(Body.Unknown(kind), bodies.orNull("""{"t":"$kind","v":1}"""), kind)
            expect(EnvelopeMatrix.allows(null, EnvelopeClass.Control, Notify.None))
        }
        assertEquals(6, TeamBodies.personKinds.size)
    }
}

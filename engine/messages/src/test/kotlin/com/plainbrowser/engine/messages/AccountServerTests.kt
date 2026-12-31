package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.SignOutConfirmation
import com.plainbrowser.core.messagescore.StatusReply
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Each answer of the server to a question about a session that is over (`word`, `fetchStatus` and the sign-out of the iPhone). */
class AccountServerTests {
    private val ann = Person("Ann", 1)
    private val log = CopyOnWriteArrayList<String>()

    private fun asking(status: Int?, body: String, work: suspend AccountServer.(SessionToken) -> Unit) = AccountTestServer().use { server ->
        server.instead = { if (status == null) cut() else say(status, body); true }
        runBlocking { AccountServer(server::connect, log::add, ThisVersion(), { _, _ -> {} }) { _, _ -> NoteAnswer.Sent }.work(token(1)) }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }

    private fun invalid(more: String) = """{"error":"session_invalid","message":"m"$more}"""
    private val proof = ""","reason":"device_replaced","proof":true,"account":"${ann.id.uuidString}","ended_ms":7"""

    /** What it says beside the code, with the word for a question about the token itself, and for a request that met the end. */
    private val words = listOf(
        Triple("", ProofWord.No, ProofWord.CannotSay),
        Triple(""","reason":null""", ProofWord.No, ProofWord.CannotSay),
        Triple(""","reason":"device_removed"""", ProofWord.No, ProofWord.No),
        Triple(""","reason":"something new"""", ProofWord.No, ProofWord.No),
        Triple(""","reason":"device_replaced","proof":false""", ProofWord.No, ProofWord.No),
        Triple(proof, ProofWord.Proof(ann.id, 7uL), ProofWord.Proof(ann.id, 7uL)),
        Triple(proof.replace("device_replaced", "device_removed"), ProofWord.CannotSay, ProofWord.CannotSay),
        Triple(proof.replace(ann.id.uuidString, "x"), ProofWord.CannotSay, ProofWord.CannotSay),
        Triple(proof.replace(""","ended_ms":7""", ""), ProofWord.CannotSay, ProofWord.CannotSay),
        Triple(""","reason":7""", ProofWord.CannotSay, ProofWord.CannotSay),
        Triple(""","proof":"yes"""", ProofWord.CannotSay, ProofWord.CannotSay),
        Triple(""","ended_ms":-1""", ProofWord.CannotSay, ProofWord.CannotSay),
    )

    @Test fun whatARefusalSaysOfItsToken() {
        for ((more, asked, met) in words) {
            val error = ServerError.of(401, invalid(more).toByteArray(), null)
            assertEquals(listOf(asked, met), listOf(error.word(bare = ProofWord.No), error.word(bare = ProofWord.CannotSay)), more)
        }
        for (body in listOf("", "{", "[]")) assertEquals(ProofWord.CannotSay, ServerError.of(401, body.toByteArray(), null).word(bare = ProofWord.No), body)
    }

    @Test fun theStatusOfAToken() {
        asking(200, """{"state":"banned"}""") { assertEquals(StatusReply.Live, status(it)) }
        for ((more, word) in words) asking(401, invalid(more)) { token ->
            val reason = mapOf("device_removed" to EndReason.Removed, "device_replaced" to EndReason.Replaced).entries.firstOrNull { it.key in more }?.value
            assertEquals(StatusReply.SessionInvalid(isAccountDeleted = false, isBareNo = reason == null && word == ProofWord.No, word = word, reason = reason), status(token), more)
        }
        asking(401, invalid(""","reason":"account_deleted"""")) { assertTrue((status(it) as StatusReply.SessionInvalid).isAccountDeleted) }
        for (status in listOf(null, 500, 429, 426, 403, 401)) asking(status, "{}") { assertEquals(null, status(it), "$status") }
    }

    @Test fun aSignOutIsConfirmedByAYesAndByA401() {
        for (yes in listOf(200, 204)) asking(yes, "") { assertEquals(SignOutConfirmation(ProofWord.CannotSay), signOut(it)) }
        for ((more, word) in words) asking(401, invalid(more)) { assertEquals(SignOutConfirmation(word), signOut(it), more) }
        for (status in listOf(null, 500, 503, 429, 426, 400)) asking(status, "{}") { assertEquals(null, signOut(it), "$status") }
    }

    @Test fun onlyTheServersYesDeletesAnAccount() {
        val answers = listOf(
            204 to "" to DeletionAnswer.Deleted, 401 to invalid(""","reason":"account_deleted"""") to DeletionAnswer.Deleted, null to "" to DeletionAnswer.Unknown, 500 to "{}" to DeletionAnswer.Unknown,
            503 to "" to DeletionAnswer.Unknown, 401 to invalid("") to DeletionAnswer.Refused, 401 to invalid(proof) to DeletionAnswer.Refused, 403 to "{}" to DeletionAnswer.Refused,
            429 to "{}" to DeletionAnswer.Refused, 426 to "{}" to DeletionAnswer.Refused,
            // The reason alone says nothing: only a refusal of the token itself brings it.
            503 to invalid(""","reason":"account_deleted"""") to DeletionAnswer.Unknown, 403 to invalid(""","reason":"account_deleted"""") to DeletionAnswer.Refused,
            401 to """{"error":"reauth_required","message":"m","reason":"account_deleted"}""" to DeletionAnswer.Refused,
        )
        for ((said, answer) in answers) asking(said.first, said.second) { assertEquals(answer, delete(it, ID16.random(), ID16.random(), isRepeated = false), "$said") }
        // Asked again, what puts it off says nothing of the first time. What answers the deletion itself is still a no.
        for ((status, answer) in listOf(429 to DeletionAnswer.Unknown, 426 to DeletionAnswer.Unknown, 403 to DeletionAnswer.Refused, 401 to DeletionAnswer.Refused)) {
            asking(status, "{}") { assertEquals(answer, delete(it, ID16.random(), ID16.random(), isRepeated = true), "$status") }
        }
    }

    /** Two people have used this phone: one connection for both words would tell the server so. */
    @Test fun everyQuestionHasAConnectionOfItsOwn() = AccountTestServer().use { server ->
        runBlocking {
            val asks = AccountServer(server::connect, log::add, ThisVersion(), { _, _ -> {} }) { _, _ -> NoteAnswer.Sent }
            for (n in 1..3) assertEquals(SignOutConfirmation(ProofWord.No), asks.signOut(token(n)))
            assertEquals(3 to 3, server.asked.size to server.loopback.connections)
            assertEquals((1..3).map { "${token(it).text} {}" }, server.asked.map { "${it.token} ${it.body.decodeToString()}" })
        }
        assertFalse(log.any { line -> (1..3).any { token(it).text in line } || "session_invalid" in line }, "$log")
    }

    @Test fun aVersionThatIsTooOldAsksNothingMore() = AccountTestServer().use { server ->
        server.instead = { say(426, """{"error":"upgrade_required","message":"m"}"""); true }
        runBlocking {
            val asks = AccountServer(server::connect, log::add, ThisVersion(), { _, _ -> {} }) { _, _ -> NoteAnswer.Sent }
            repeat(3) { assertEquals(null, asks.signOut(token(1))) }
            assertEquals(null to DeletionAnswer.Refused, asks.status(token(1)) to asks.delete(token(1), ID16.random(), ID16.random(), isRepeated = false))
            assertEquals(1, server.asked.size)
        }
    }
}

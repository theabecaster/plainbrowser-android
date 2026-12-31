package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The accept statement (protocol 10A): `accept-statement.json`, and `accept-proof.json`, which the server's tests read too. */
class AcceptStatementTests {
    private val f = fixture("accept-proof.json")
    private val create = f.row("create").let { SignedCommit(it.hex("c"), it.hex("sig")) }
    private val requester = need(ID16.of(f.row("requester").hex("account")))
    private val acceptor = need(ID16.of(f.row("acceptor").hex("account")))
    private val key = need(Bytes32.of(f.row("acceptor").hex("device_key")))
    private val now = f.number("now_ms")
    private val good by lazy { f.row("accept").let { SignedAccept(it.hex("ap"), it.hex("sig")) } }

    /** Everything a requester checks, with the acceptor's one device key. */
    private fun holds(ap: ByteArray, sig: ByteArray): Boolean {
        val signed = try { SignedAccept(ap, sig) } catch (_: CanonicalException) { return false }
        return signed.answers(create, requester, acceptor, now) && signed.statement.acceptorDevice.hex == f.row("acceptor").text("device") && signed.isSignedBy(key)
    }

    private fun proofIn(json: String) = AcceptProof.read(JSONObjectReader(StrictJSON.parse(json.toByteArray())))

    @Test fun `each recorded statement answers or not`() = vectors("accept/accept-statement.json") { file ->
        assertEquals(AcceptStatement.ENCODED_LENGTH, file.int("encoded_length"))
        assertEquals(MessagesRules.clockSkewAheadMs, file.number("clock_skew_ms"))
        assertEquals(create.commit.issuedAt, file.number("request_issued_at"))
        val people = mapOf("requester" to requester, "acceptor" to acceptor, "third" to need(ID16.of(file.hex("third"))))
        assertEquals(listOf(18, 4), listOf("answers", "signatures").map { file.rows(it).size })
        file.each("answers") {
            val signed = SignedAccept(it.hex("ap"), good.sig)
            assertEquals(it.on("answers"), signed.answers(create, people.getValue(it.text("own")), people.getValue(it.text("peer")), it.number("now_ms")), it.text("why"))
        }
        file.each("signatures") { assertEquals(it.on("holds"), SignedAccept(it.hex("ap"), it.hex("sig")).isSignedBy(need(Bytes32.of(it.hex("key")))), it.text("why")) }
        file.unused("bytes", "rows")
    }

    @Test fun `each recorded proof reads as on the iPhone`() {
        val file = fixtureOfVectors("accept/accept-statement.json")
        assertEquals(listOf(8, 16), listOf("bytes", "rows").map { file.rows(it).size })
        file.each("bytes") {
            val error = try { SignedAccept(it.hex("ap"), it.hex("sig")); null } catch (e: CanonicalException) { e.error.name }
            assertEquals(it.textOrNull("error")?.replaceFirstChar(Char::uppercase), error, it.text("why"))
        }
        file.each("rows") {
            val said = when (val proof = proofIn(it.text("row"))) {
                null -> "none"
                AcceptProof.Unreadable -> "unreadable"
                is SignedAccept -> "signed".also { assertEquals(good, proof) }
            }
            assertEquals(it.text("proof"), said, "$it")
        }
    }

    @Test fun theFixtureStatementHolds() {
        assertDoesNotThrow { good }
        assertEquals(AcceptStatement.ENCODED_LENGTH, good.ap.size)
        assertArrayEquals(good.ap, good.statement.encoded())
        assertEquals(f.text("conversation_id"), good.statement.conversationID.hex)
        assertEquals(create.commitHash, good.statement.requestHash)
        assertEquals(f.row("accept").number("issued_at"), good.statement.issuedAt)
        expect(holds(good.ap, good.sig))
        // The fixture's seed is the key that signed it, and a statement signed here holds too.
        val device = DeviceKey(Secret.owning(f.row("acceptor").hex("device_seed")))
        assertEquals(key, device.publicKey)
        val again = SignedAccept.signing(good.statement, device)
        assertArrayEquals(good.ap, again.ap)
        expect(holds(again.ap, again.sig))
        assertEquals(listOf("AcceptStatement", "SignedAccept"), listOf(good.statement.toString(), good.toString()))
    }

    @Test fun theWireFormIsTheSameBytes() {
        val wire = f.row("wire").row("proof")
        val body = """{"proof":{"ap":"${wire.text("ap")}","sig":"${wire.text("sig")}"}}"""
        assertEquals(good, proofIn(body))
        assertEquals(body, String(good.request()))
    }

    @Test fun everyRefusedStatementFails() {
        val refused = f.rows("refused")
        assertEquals(8, refused.size)
        for (r in refused) expect(!holds(r.hex("ap"), r.hex("sig")), r.text("why"))
    }

    @Test fun aStatementFromTheFutureFails() {
        val at = good.statement.issuedAt
        expect(!good.answers(create, requester, acceptor, at - 600_001u))
        expect(good.answers(create, requester, acceptor, at - 600_000u))
        // Not for the acceptor's own use, nor for a third account.
        expect(!good.answers(create, acceptor, requester, now))
        expect(!good.answers(create, requester, ID16.random(), now))
    }

    /** The times of a stranger are any number, and no sum passes the end of one. */
    @Test fun `times at their ends`() {
        val device = DeviceKey()
        val (dm, stranger) = Identifiers.dmConversationID(id(1), id(2)) to id(3)
        fun commit(at: ULong) = SignedCommit.signing(
            Commit.of(dm, ConversationKind.Dm, 0u, Bytes32.zero, CommitOp.Create, id(1), stranger, at, emptyList(), listOf(Member(id(1), MemberRole.Admin), Member(id(2), MemberRole.Admin))), device)
        fun answers(asked: ULong, accepted: ULong, now: ULong): Boolean {
            val request = commit(asked)
            return SignedAccept.signing(AcceptStatement(dm, request.commitHash, id(1), id(2), stranger, accepted), device).answers(request, id(1), id(2), now)
        }
        val (last, skew) = ULong.MAX_VALUE to 600_000uL
        expect(answers(0u, 0u, 0u))
        expect(answers(skew, 0u, 0u))
        expect(!answers(skew + 1u, 0u, 0u))
        expect(answers(0u, skew, 0u))
        expect(!answers(0u, skew + 1u, 0u))
        expect(answers(last, last, last))
        expect(answers(last, last - skew, last))
        expect(!answers(last, last - skew - 1u, last))
        expect(answers(0u, last, last - skew))
        expect(!answers(0u, last, last - skew - 1u))
        expect(!answers(0u, last, 0u))
    }

    /** Only the commit that makes a chat of two is a request. */
    @Test fun `a statement about another kind of commit answers nothing`() {
        val device = DeviceKey()
        val dm = Identifiers.dmConversationID(id(1), id(2))
        val both = listOf(Member(id(1), MemberRole.Admin), Member(id(2), MemberRole.Admin))
        // The statement fits its commit in everything, so that only the commit can be the reason.
        fun answers(kind: ConversationKind, op: CommitOp, before: ULong, chat: ID16 = dm, by: ID16 = id(1), peer: ID16 = id(2)): Boolean {
            val c = SignedCommit.signing(Commit.of(chat, kind, before, Bytes32.zero, op, by, id(9), now, emptyList(), both), device)
            return SignedAccept.signing(AcceptStatement(chat, c.commitHash, id(1), peer, id(9), now), device).answers(c, id(1), peer, now)
        }
        expect(answers(ConversationKind.Dm, CommitOp.Create, 0u))
        expect(!answers(ConversationKind.Group, CommitOp.Create, 0u))
        expect(!answers(ConversationKind.Dm, CommitOp.Promote, 1u))
        expect(!answers(ConversationKind.Dm, CommitOp.Create, 0u, by = id(2)))
        expect(!answers(ConversationKind.Dm, CommitOp.Create, 0u, chat = id(7)))
        expect(!answers(ConversationKind.Dm, CommitOp.Create, 0u, chat = Identifiers.dmConversationID(id(1), id(1)), peer = id(1)))
    }
}

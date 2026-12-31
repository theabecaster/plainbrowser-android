package com.plainbrowser.core.messagescore

import com.plainbrowser.core.messagescore.ConversationLedger.Answer
import com.plainbrowser.core.messagescore.ConversationLedger.FailureKey
import com.plainbrowser.core.messagescore.ConversationLedger.Incoming
import com.plainbrowser.core.messagescore.ConversationLedger.IngestOutcome
import com.plainbrowser.core.messagescore.ConversationLedger.MessageKey
import com.plainbrowser.core.messagescore.ConversationLedger.MessageState
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxKind
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxState
import com.plainbrowser.core.messagescore.ConversationLedger.Reaction
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The iPhone's `LedgerTests`: a phone's own actions, copies, answers and deletions, in any order. The recorded scripts are in [LedgerVectorTests]. */
class LedgerTests {
    private val bodies = Bodies(IPhoneEmoji, JvmCharacters)
    private val me = id(1)
    private val myDevice = id(0x11)
    private val myOther = id(0x12)
    private val ben = id(2)
    private val benDevice = id(0x21)
    private val now = 1_796_342_400_000uL
    private val up = "\uD83D\uDC4D"

    private fun ledger(device: ID16 = myDevice) = ConversationLedger(me, device, bodies)
    private fun cid(n: Int, at: ULong = now) = Identifiers.clientID(at, n, n.toULong())
    private fun text(words: String): Body = Body.Text(words)
    private fun mine(client: ID16, seq: Int, body: Body, device: ID16 = myDevice, at: ULong = now) = Incoming(me, device, client, seq.toULong(), at, body)
    private fun bens(client: ID16, seq: Int, body: Body, at: ULong = now) = Incoming(ben, benDevice, client, seq.toULong(), at, body)
    private fun key(author: ID16, client: ID16) = MessageKey(author, client)
    private fun react(target: ID16, author: ID16, emoji: String = up, remove: Boolean = false): Body = Body.Reaction(target, author, emoji, remove)
    private fun unsend(target: ID16, seq: Int = 1): Body = Body.Unsend(target, seq.toULong(), null)
    private fun deletion(through: Int): Body = Body.Sync(Body.SyncOp.DeleteConversation(id(9), through.toULong(), null))
    private fun card(url: String, title: String? = null) = CardData(url, title)
    private fun ConversationLedger.at(author: ID16, client: ID16) = messages[key(author, client)]
    private fun ConversationLedger.takes(outcome: IngestOutcome, e: Incoming) = assertEquals(outcome, ingest(e))
    private fun ConversationLedger.fails(client: ID16, seq: Int, sender: ID16 = ben, device: ID16 = benDevice, at: ULong = now) =
        ingestUndecryptable(sender, device, client, seq.toULong(), at)

    /** "A device's own copy delivered twice under two `seq` values, for a message, an edit and a reaction (one effect)". */
    @Test fun ownSelfCopyTwiceUnderTwoSeqsHasOneEffect() {
        val l = ledger()
        val (m, e, r) = listOf(cid(1), cid(2), cid(3))
        l.send(m, text("hi"), now)
        expect(l.replay.isEmpty())  // a send writes no key
        l.takes(IngestOutcome.Applied, mine(m, 10, text("hi")))
        assertEquals(Triple(10uL, MessageState.Sent, null), Triple(l.at(me, m)?.seq, l.at(me, m)?.state, l.outbox[m]))
        l.takes(IngestOutcome.Duplicate, mine(m, 99, text("hi")))
        assertEquals(10uL to 1, l.at(me, m)?.seq to l.messages.size)
        l.sendEffect(e, OutboxKind.Edit, key(me, m))
        l.takes(IngestOutcome.Applied, mine(e, 11, Body.EditText(m, "hey")))
        l.takes(IngestOutcome.Duplicate, mine(e, 12, Body.EditText(m, "hey")))
        assertEquals(Triple(text("hey"), 1, null), Triple(l.at(me, m)?.content, l.at(me, m)?.editCount, l.outbox[e]))
        l.sendEffect(r, OutboxKind.Reaction, key(me, m))
        l.takes(IngestOutcome.Applied, mine(r, 13, react(m, me)))
        l.takes(IngestOutcome.Duplicate, mine(r, 14, react(m, me)))
        assertEquals(Reaction(up, 13u), l.at(me, m)?.reactions?.get(me))
    }

    @Test fun answerAndCopyInEitherOrder() {
        val m = cid(1)
        val a = ledger()
        a.send(m, text("x"), now)
        a.markSealed(m)
        a.answer(m, Answer.Accepted(7u))
        expect(a.at(me, m)?.seq == 7uL && a.outbox.isEmpty())
        a.takes(IngestOutcome.Applied, mine(m, 7, text("x")))
        // The copy first: the answer finds no row and changes nothing.
        val b = ledger()
        b.send(m, text("x"), now)
        b.takes(IngestOutcome.Applied, mine(m, 7, text("x")))
        val before = b.copy()
        b.answer(m, Answer.Accepted(8u))
        b.answer(m, Answer.Refused)
        assertEquals(before, b)
        assertEquals(a.messages, b.messages)
        // Somebody else's message with the same client id says nothing of mine.
        val o = ledger()
        o.send(m, text("x"), now)
        o.takes(IngestOutcome.Applied, bens(m, 6, text("mine now")))
        expect(m in o.outbox && o.at(me, m)?.state == MessageState.Queued && o.messages.size == 2)
        // From another phone of the account, with no row here.
        val c = ledger()
        c.takes(IngestOutcome.Applied, mine(m, 7, text("x"), myOther))
        assertEquals(MessageState.Sent, c.at(me, m)?.state)
    }

    /** "A copy of a deleted message delivered late (no effect)". */
    @Test fun deletedStaysDeleted() {
        val l = ledger()
        val (m, other, pending) = listOf(cid(1), cid(2), cid(3))
        l.send(m, text("mine"), now)
        l.markSealed(m)
        l.takes(IngestOutcome.Applied, bens(other, 4, text("ben's")))
        l.send(pending, text("in flight"), now)
        assertEquals(4uL, l.deleteConversation())
        expect(l.messages.isEmpty() && l.outbox.isEmpty() && l.clearedSeq == 4uL)
        l.takes(IngestOutcome.Duplicate, mine(m, 9, text("mine")))
        l.takes(IngestOutcome.Duplicate, mine(pending, 10, text("in flight")))
        l.answer(m, Answer.Accepted(9u))
        l.takes(IngestOutcome.Duplicate, bens(other, 11, text("ben's")))
        // Never stored here, and at or below the cutoff: the key only.
        l.takes(IngestOutcome.Gated, bens(cid(4), 3, text("old")))
        l.takes(IngestOutcome.Duplicate, bens(cid(4), 12, text("old")))
        expect(l.messages.isEmpty())
        l.takes(IngestOutcome.Applied, bens(cid(5), 13, text("new")))
        assertEquals(1, l.messages.size)

        // An answer at or below the cutoff deletes the message and writes its key.
        val g = ledger()
        g.ingest(mine(ID16.zero, 20, deletion(20), myOther))
        g.send(m, text("x"), now)
        g.answer(m, Answer.Accepted(15u))
        expect(g.messages.isEmpty())
        g.takes(IngestOutcome.Duplicate, mine(m, 15, text("x")))
        // A delete from another phone keeps what is above its cutoff or has no place yet.
        val s = ledger()
        s.ingest(bens(cid(6), 5, text("a")))
        s.ingest(bens(cid(7), 8, text("b")))
        s.send(cid(8), text("queued"), now)
        s.ingest(mine(cid(9), 9, deletion(6), myOther))
        assertEquals(setOf(key(ben, cid(7)), key(me, cid(8))), s.messages.keys)
        expect(s.clearedSeq == 6uL && cid(8) in s.outbox)
        // An older one takes nothing back, and Ben cannot delete my conversation.
        s.ingest(mine(cid(11), 10, deletion(2), myOther))
        assertEquals(6uL, s.clearedSeq)
        s.takes(IngestOutcome.Dropped, bens(cid(10), 10, deletion(99)))
        assertEquals(2, s.messages.size)
    }

    @Test fun unsentStaysUnsent() {
        val l = ledger()
        val (m, u, e) = listOf(cid(1), cid(2), cid(3))
        l.ingest(bens(m, 1, text("oops")))
        l.ingest(bens(cid(9), 2, react(m, ben)))
        // Only its author, and within a day.
        l.takes(IngestOutcome.Parked, mine(cid(8), 3, unsend(m)))
        l.takes(IngestOutcome.Dropped, bens(cid(7), 4, unsend(m), now + 86_400_001u))
        l.takes(IngestOutcome.Applied, bens(u, 5, unsend(m)))
        val row = need(l.at(ben, m))
        expect(row.state == MessageState.Unsent && row.content == null && row.reactions.isEmpty() && row.editCount == 0)
        l.takes(IngestOutcome.Dropped, bens(e, 6, Body.EditText(m, "again")))
        l.takes(IngestOutcome.Dropped, bens(cid(6), 7, react(m, ben)))
        l.takes(IngestOutcome.Duplicate, bens(m, 8, text("oops")))
        assertEquals(row, l.at(ben, m))

        // One's own is erased at once. Never sent: nothing goes out.
        val o = ledger()
        o.send(m, text("draft"), now)
        o.sendUnsend(u, m)
        expect(o.outbox.isEmpty() && o.at(me, m)?.state == MessageState.Unsent)
        // Sealed: kept until the answer, and no answer or copy brings the text back.
        val s = ledger()
        s.send(m, text("sent"), now)
        s.markSealed(m)
        s.sendEffect(e, OutboxKind.Edit, key(me, m))
        s.sendEffect(cid(41), OutboxKind.Reaction, key(me, m))
        s.markSealed(cid(41))
        s.sendUnsend(u, m)
        expect(m in s.outbox && s.outbox[u]?.kind == OutboxKind.Unsend && e !in s.outbox)
        assertEquals(false, s.outbox[cid(41)]?.hasContent)
        for (answer in listOf(Answer.Refused, Answer.Expired, Answer.Accepted(5u))) {
            val t = s.copy()
            t.answer(m, answer)
            expect(t.at(me, m)?.state == MessageState.Unsent && t.at(me, m)?.content == null && m !in t.outbox, "$answer")
            t.retry(m, cid(40))
            assertEquals(null, t.at(me, cid(40)))
            // An effect without its content cannot be sealed again.
            t.answer(cid(41), Answer.Reseal)
            expect(cid(41) !in t.outbox)
        }
        s.takes(IngestOutcome.Applied, mine(m, 5, text("sent")))
        s.at(me, m).let { assertEquals(Triple(MessageState.Unsent, null, 5uL), Triple(it?.state, it?.content, it?.seq)) }
        s.takes(IngestOutcome.Dropped, mine(u, 6, unsend(m, 5)))
        // Nothing is sent about it any more.
        s.sendEffect(cid(42), OutboxKind.Reaction, key(me, m))
        s.sendUnsend(cid(43), m)
        expect(cid(42) !in s.outbox && cid(43) !in s.outbox)
    }

    @Test fun editsReactionsAndParkedEffects() {
        val l = ledger()
        val m = cid(1)
        fun row() = need(l.at(ben, m))
        l.takes(IngestOutcome.Parked, bens(cid(2), 3, Body.EditText(m, "v2")))
        l.takes(IngestOutcome.Applied, bens(m, 2, text("v1")))
        assertEquals(text("v2") to listOf(text("v1")), row().content to row().history)
        expect(l.parked.isEmpty())
        // Ana's "edit" of Ben's message names one of hers that does not exist.
        l.takes(IngestOutcome.Parked, mine(cid(3), 4, Body.EditText(m, "hacked"), myOther))
        assertEquals(text("v2"), row().content)
        l.takes(IngestOutcome.Applied, bens(cid(4), 1, Body.EditText(m, "late")))
        assertEquals(Triple(text("v2"), 2, 1), Triple(row().content, row().editCount, row().history.size))
        l.takes(IngestOutcome.Dropped, bens(cid(5), 5, Body.EditText(m, "x"), now + 15u * 60_000u + 1u))
        for (n in 0..2) l.takes(IngestOutcome.Applied, bens(cid(10 + n), 6 + n, Body.EditText(m, "e$n")))
        l.takes(IngestOutcome.Dropped, bens(cid(20), 20, Body.EditText(m, "sixth")))
        assertEquals(text("e2") to 5, row().content to row().editCount)

        // The higher seq wins, and one taken back keeps its seq.
        l.ingest(mine(cid(30), 30, react(m, ben), myOther))
        l.ingest(mine(cid(31), 32, react(m, ben, remove = true), myOther))
        l.takes(IngestOutcome.Dropped, mine(cid(32), 31, react(m, ben, "\u2764\uFE0F"), myOther))
        l.takes(IngestOutcome.Dropped, mine(cid(33), 32, react(m, ben, "\u2764\uFE0F"), myOther))
        assertEquals(Reaction(null, 32u), row().reactions[me])

        val c = cid(40)
        val url = "https://a.example/1"
        l.ingest(bens(c, 40, Body.Card(card(url), null)))
        l.takes(IngestOutcome.Dropped, bens(cid(41), 41, Body.EditCard(c, card("https://b.example/2", "T"))))
        l.takes(IngestOutcome.Dropped, bens(cid(44), 41, Body.EditCard(m, card(url, "T"))))  // no card
        l.takes(IngestOutcome.Applied, bens(cid(42), 42, Body.EditCard(c, card(url, "T"))))
        l.takes(IngestOutcome.Dropped, bens(cid(43), 43, Body.EditCard(c, card(url, "U"))))
        l.at(ben, c).let { assertEquals(Triple(0, emptyList<Body>(), Body.Card(card(url, "T"), null)), Triple(it?.editCount, it?.history, it?.content)) }
        // Filled with nothing but its address, it is filled all the same.
        val bare = cid(50)
        l.ingest(bens(bare, 50, Body.Card(card(url), null)))
        l.takes(IngestOutcome.Applied, bens(cid(51), 51, Body.EditCard(bare, card(url))))
        l.takes(IngestOutcome.Dropped, bens(cid(52), 52, Body.EditCard(bare, card(url, "T"))))
    }

    /** Two spellings of one letter are one text, as for the iPhone's `==`. What was sent stays as it was sent. */
    @Test fun `a card is filled for its address in either spelling`() {
        val (whole, apart) = "https://example.com/caf\u00E9" to "https://example.com/cafe\u0301"
        for ((first, then) in listOf(whole to apart, apart to whole)) {
            val l = ledger()
            l.ingest(bens(cid(1), 1, Body.Card(card(first), null)))
            l.takes(IngestOutcome.Dropped, bens(cid(2), 2, Body.EditCard(cid(1), card("https://example.com/cafe", "T"))))
            l.takes(IngestOutcome.Applied, bens(cid(3), 3, Body.EditCard(cid(1), card(then, "T"))))
            l.takes(IngestOutcome.Dropped, bens(cid(4), 4, Body.EditCard(cid(1), card(first, "U"))))
            assertEquals(Body.Card(card(then, "T"), null), l.at(ben, cid(1))?.content)
        }
    }

    /** What a text names stays named after an edit, and the caption of photos is edited like a text. */
    @Test fun `an edit changes the words and nothing beside them`() {
        val l = ledger()
        val photo = AttachmentRef(id(5), Bytes32.zero, Bytes32.zero, 16u, AttachmentRef.MediaType.Jpeg, 1u, 1u, null, 1u, null)
        l.ingest(bens(cid(1), 1, Body.Text("hi @me", listOf(me))))
        l.ingest(bens(cid(2), 2, Body.EditText(cid(1), "hello")))
        assertEquals(Body.Text("hello", listOf(me)), l.at(ben, cid(1))?.content)
        l.ingest(bens(cid(3), 3, Body.Media(listOf(photo), null)))
        l.ingest(bens(cid(4), 4, Body.EditText(cid(3), "look")))
        assertEquals(Body.Media(listOf(photo), "look"), l.at(ben, cid(3))?.content)
    }

    private fun resend(client: ID16, original: ID16, inner: String, seq: Int, device: ID16 = benDevice, c: EnvelopeClass = EnvelopeClass.Message, notify: Notify = Notify.Normal, sender: ID16 = ben) =
        Incoming(sender, device, client, seq.toULong(), now, Body.Resend(original, need(Identifiers.clientIDTimestamp(original)), 1u, c, notify, null, Blob(inner.toByteArray())))

    @Test fun placeholdersResendsAndTheirRefusals() {
        val l = ledger()
        val m = cid(1)
        expect(l.fails(m, 5))
        expect(l.at(ben, m)?.isPlaceholder == true && l.replay.isEmpty())
        val day = MessagesRules.dayMs
        expect(!l.fails(m, 6))  // not twice
        expect(!l.fails(cid(2), 7, me, myDevice))  // this phone has it itself
        expect(!l.fails(cid(3, now - 62u * day), 8))  // too old
        expect(!l.fails(id(7), 8))  // no time in it
        l.ingest(bens(cid(4), 9, text("here")))
        expect(!l.fails(cid(4), 10, device = id(0x29)))  // a message already
        l.takes(IngestOutcome.Parked, bens(cid(5), 11, react(m, ben)))

        val inner = """{"t":"text","text":"recovered"}"""
        val before = l.copy()
        l.takes(IngestOutcome.Ignored, resend(cid(20), m, inner, 20, id(0x29)))
        l.takes(IngestOutcome.Ignored, resend(cid(21), m, """{"t":"text","text":""}""", 21))
        l.takes(IngestOutcome.Ignored, resend(cid(22), m, inner, 22, c = EnvelopeClass.Control, notify = Notify.None))
        l.takes(IngestOutcome.Ignored, resend(cid(23), cid(4), inner, 23))
        // Bytes that are no JSON, a resend in a resend, and a copy that is not of one's own.
        l.takes(IngestOutcome.Ignored, resend(cid(27), m, "[".repeat(5000), 23))
        val nested = """{"t":"resend","original":{"client_id":"${m.uuidString}","sender_ts":$now,"membership_version":1,"class":"message","notify":"normal","body_b64":"e30"}}"""
        l.takes(IngestOutcome.Ignored, resend(cid(28), m, nested, 23, c = EnvelopeClass.Control, notify = Notify.None))
        l.takes(IngestOutcome.Ignored, resend(cid(29), m, inner, 23, c = EnvelopeClass.SelfCopy, notify = Notify.None))
        assertEquals(listOf(before.messages, before.replay, before.failures), listOf(l.messages, l.replay, l.failures))
        // It fills the placeholder under the first id, time and seq, and lets the reaction in.
        l.takes(IngestOutcome.Applied, resend(cid(24), m, inner, 24))
        val row = need(l.at(ben, m))
        assertEquals(listOf(text("recovered"), 5uL, false, up), listOf(row.content, row.seq, row.isPlaceholder, row.reactions[ben]?.emoji))
        l.takes(IngestOutcome.Duplicate, bens(m, 25, text("recovered")))
        l.takes(IngestOutcome.Duplicate, resend(cid(24), m, inner, 26))
        l.takes(IngestOutcome.Ignored, resend(cid(26), m, inner, 26))

        // Deleted with its conversation: no key, and no second placeholder; the message itself, later, is new.
        val d = ledger()
        d.fails(m, 5)
        d.deleteConversation()
        expect(d.replay.isEmpty() && d.messages.isEmpty())
        expect(!d.fails(m, 9))
        d.takes(IngestOutcome.Ignored, resend(cid(30), m, inner, 10))
        d.takes(IngestOutcome.Applied, bens(m, 11, text("recovered")))

        // An effect that is recovered counts as of its first place.
        val e = ledger()
        e.ingest(bens(cid(40), 1, text("t")))
        e.fails(cid(41), 2)
        e.ingest(bens(cid(42), 3, Body.EditText(cid(40), "newer")))
        val edit = """{"t":"edit","target":"${cid(40).uuidString}","mode":"text","text":"older"}"""
        e.takes(IngestOutcome.Applied, resend(cid(43), cid(41), edit, 4, c = EnvelopeClass.Control, notify = Notify.None))
        assertEquals(text("newer") to 2, e.at(ben, cid(40))?.content to e.at(ben, cid(40))?.editCount)
        expect(e.at(ben, cid(41)) == null && e.failures.isEmpty())
        e.takes(IngestOutcome.Duplicate, bens(cid(41), 5, Body.EditText(cid(40), "older")))
    }

    @Test fun reviewRound1Cases() {
        val l = ledger()
        val c = cid(1)
        val url = "https://a.example/1"
        l.ingest(bens(c, 1, Body.Card(card(url), "look")))
        l.takes(IngestOutcome.Applied, bens(cid(2), 2, Body.EditCard(c, card(url, "T"))))
        l.takes(IngestOutcome.Applied, bens(cid(3), 3, Body.EditText(c, "see")))
        assertEquals(Body.Card(card(url, "T"), "see") to 1, l.at(ben, c)?.content to l.at(ben, c)?.editCount)
        // A row that did not open and was an effect: its placeholder goes when it opens.
        val e = cid(4)
        expect(l.fails(e, 4))
        l.takes(IngestOutcome.Applied, bens(e, 5, react(c, ben)))
        expect(l.at(ben, e) == null && l.failures.isEmpty() && l.at(ben, c)?.reactions?.get(ben)?.emoji == up)
        // An edit of seq 10 that opens at 30, after a newer one: the newer text stays.
        val o = ledger()
        o.ingest(bens(cid(20), 9, text("v0")))
        o.fails(cid(21), 10)
        o.ingest(bens(cid(22), 20, Body.EditText(cid(20), "newer")))
        o.takes(IngestOutcome.Applied, bens(cid(21), 30, Body.EditText(cid(20), "older")))
        assertEquals(text("newer") to 2, o.at(ben, cid(20))?.content to o.at(ben, cid(20))?.editCount)
        // One client id of two people: filling one leaves the other's.
        val shared = cid(5)
        expect(l.fails(shared, 6) && l.fails(shared, 7, id(3), id(0x31)))
        l.takes(IngestOutcome.Applied, bens(shared, 8, text("ben's")))
        assertEquals(mapOf(FailureKey(id(3), id(0x31), shared) to true), l.failures)
        assertEquals(true, l.at(id(3), shared)?.isPlaceholder)
    }

    @Test fun retryWritesTheOldKey() {
        val l = ledger()
        val (m, again) = listOf(cid(1), cid(2))
        l.send(m, text("x"), now)
        l.retry(m, again)
        assertEquals(setOf(key(me, m)), l.messages.keys)  // only one that failed
        l.markSealed(m)
        l.answer(m, Answer.Expired)
        assertEquals(MessageState.Failed, l.at(me, m)?.state)
        l.takes(IngestOutcome.Parked, bens(cid(3), 1, react(again, me)))
        l.retry(m, again)
        expect(l.at(me, m) == null && l.at(me, again)?.state == MessageState.Queued && again in l.outbox)
        l.takes(IngestOutcome.Duplicate, mine(m, 9, text("x")))
        assertEquals(1, l.messages.size)
        l.markSealed(again)
        l.answer(again, Answer.Reseal)
        assertEquals(OutboxState.Ready, l.outbox[again]?.state)
        // An id that was used here is not sent under again, and a message that is there is not sent over.
        l.send(m, text("y"), now)
        l.send(again, text("y"), now)
        assertEquals(listOf(text("x")), l.messages.values.map { it.content })
    }

    /** What an account's own copy and answers may do to a row. */
    @Test fun `a copy or answer fills the place once and never moves it`() {
        val l = ledger()
        val m = cid(1)
        l.send(m, text("x"), now)
        l.answer(m, Answer.Refused)
        // It did arrive after all, by another answer than the one that came.
        l.takes(IngestOutcome.Applied, mine(m, 4, text("other")))
        l.at(me, m).let { assertEquals(Triple(4uL, MessageState.Sent, text("x")), Triple(it?.seq, it?.state, it?.content)) }
        l.takes(IngestOutcome.Applied, mine(m, 9, text("x"), myOther))
        assertEquals(4uL, l.at(me, m)?.seq)
    }

    /** Anybody in the chat can send any number of effects on a message that never comes. */
    @Test fun `what waits is gathered, not copied each time`() {
        val l = ledger()
        val effects = (1..4_000).map { bens(cid(it), it, react(cid(5_000), me)) }
        val bytes = allocated { for (e in effects) l.ingest(e) }
        expect(bytes < 8_000_000, "$bytes bytes")
        assertEquals(effects, l.parked.getValue(key(me, cid(5_000))))
        // A copy goes on by itself.
        val before = l.copy()
        l.takes(IngestOutcome.Parked, bens(cid(4_001), 4_001, react(cid(5_000), me)))
        assertEquals(effects, before.parked.getValue(key(me, cid(5_000))))
    }

    /** Reactions may come before the message they are about, one's own too: they go where it goes. */
    @Test fun `what waits for a message goes with it`() {
        val (m, again) = listOf(cid(1), cid(2))
        fun waiting() = ledger().also {
            it.takes(IngestOutcome.Parked, bens(cid(3), 1, react(m, me)))
            it.send(m, text("x"), now)
        }
        val unsent = waiting()
        unsent.sendUnsend(cid(4), m)
        expect(unsent.parked.isEmpty())
        val deleted = waiting()
        deleted.deleteMessage(key(me, m))
        expect(deleted.parked.isEmpty() && deleted.outbox.isEmpty() && deleted.messages.isEmpty())
        val cleared = waiting()
        cleared.ingest(bens(cid(5), 2, react(cid(6), ben)))
        cleared.deleteConversation()
        expect(cleared.parked.isEmpty())
        val resent = waiting()
        resent.answer(m, Answer.Refused)
        // Not over a message that is there.
        resent.send(cid(7), text("other"), now)
        val before = resent.copy()
        resent.retry(m, cid(7))
        assertEquals(before, resent)
        resent.retry(m, again)
        assertEquals(setOf(key(me, again)), resent.parked.keys)
        resent.takes(IngestOutcome.Applied, mine(again, 8, text("x")))
        assertEquals(up, resent.at(me, again)?.reactions?.get(ben)?.emoji)
    }

    @Test fun `an effect on its way waits for its copy and goes with its message`() {
        val l = ledger()
        val (m, e) = listOf(cid(1), cid(2))
        l.ingest(bens(m, 1, text("x")))
        l.sendEffect(e, OutboxKind.Reaction, key(ben, m))
        l.markSealed(e)
        l.answer(e, Answer.Accepted(2u))
        assertEquals(OutboxState.Accepted, l.outbox[e]?.state)
        l.markSealed(e)
        assertEquals(OutboxState.Accepted, l.outbox[e]?.state)
        val copied = l.copy()
        copied.takes(IngestOutcome.Applied, mine(e, 2, react(m, ben)))
        expect(copied.outbox.isEmpty())
        l.deleteMessage(key(ben, m))
        expect(l.outbox.isEmpty())
        // The message at the cutoff itself goes too.
        l.ingest(bens(cid(3), 6, text("y")))
        l.ingest(mine(cid(4), 7, deletion(6), myOther))
        expect(l.messages.isEmpty())
    }

    /** A row that did not open proves nothing, whatever it says: also when it speaks for this account. */
    @Test fun `a placeholder stands for nothing but itself`() {
        val l = ledger()
        val (m, other) = listOf(cid(1), cid(2))
        l.send(m, text("x"), now)
        expect(!l.fails(m, 5, me, myOther))
        assertEquals(text("x"), l.at(me, m)?.content)
        expect(l.fails(other, 6, me, myOther))
        l.sendUnsend(cid(3), other)
        expect(l.at(me, other)?.isPlaceholder == true && cid(3) !in l.outbox)

        // A resend brings back the time of its original, and never a request or somebody's typing.
        val r = ledger()
        val early = cid(4, now - 1000u)
        r.fails(early, 1)
        val request = """{"t":"resend_request","targets":["${early.uuidString}"]}"""
        assertEquals(BodyKind.ResendRequest, bodies.read(StrictJSON.parse(request.toByteArray())).kind)
        r.takes(IngestOutcome.Ignored, resend(cid(5), early, request, 2, c = EnvelopeClass.Control, notify = Notify.None))
        r.takes(IngestOutcome.Ignored, resend(cid(6), early, """{"t":"typing","on":true}""", 3, c = EnvelopeClass.Ephemeral, notify = Notify.None))
        r.takes(IngestOutcome.Applied, resend(cid(7), early, """{"t":"text","text":"back"}""", 4))
        assertEquals(now - 1000u, r.at(ben, early)?.sentAt)

        // The original came below what was deleted, while its placeholder stands above: it was taken, and is not brought back.
        val g = ledger()
        g.fails(m, 10)
        g.ingest(mine(cid(8), 11, deletion(6), myOther))
        g.takes(IngestOutcome.Gated, bens(m, 5, text("x")))
        g.takes(IngestOutcome.Ignored, resend(cid(9), m, """{"t":"text","text":"x"}""", 12))
    }

    /** Numbers at the end of what they can say: nothing turns over. */
    @Test fun `times and places at their limits`() {
        val end = ULong.MAX_VALUE
        val l = ledger()
        val m = cid(1)
        l.ingest(Incoming(ben, benDevice, m, 1u, end, text("x")))
        l.takes(IngestOutcome.Applied, bens(cid(2), 2, Body.EditText(m, "y"), end))
        l.takes(IngestOutcome.Applied, bens(cid(3), 3, unsend(m), 0u))
        expect(!l.fails(cid(4), 4, at = end) && !l.fails(cid(5), 5, at = 0u))
        l.ingest(Incoming(ben, benDevice, cid(6), end, now, text("last")))
        assertEquals(end, l.deleteConversation())
        l.takes(IngestOutcome.Gated, Incoming(ben, benDevice, cid(7), end, now, text("after")))
        // An edit whose sender's clock went back.
        val back = ledger()
        back.ingest(bens(m, 1, text("x")))
        back.takes(IngestOutcome.Applied, bens(cid(2), 2, Body.EditText(m, "y"), now - 1u))
        // The windows to the millisecond.
        fun shows(client: ULong, at: ULong) = ledger().fails(cid(1, client), 1, at = at)
        assertEquals(listOf(true, false), listOf(shows(now + 600_000u, now), shows(now + 600_001u, now)))
        assertEquals(listOf(true, false), listOf(shows(now, now + 61u * MessagesRules.dayMs), shows(now, now + 61u * MessagesRules.dayMs + 1u)))
    }

    @Test fun `nothing in a ledger prints or hands out what it holds`() {
        val l = ledger()
        l.send(cid(1), text("hunter2"), now)
        l.ingest(bens(cid(2), 1, react(cid(9), me)))
        l.fails(cid(3), 2)
        val incoming = bens(cid(2), 1, text("hunter2"))
        val values = listOf(l, incoming, incoming.replayKey) + l.messages.toList().flatMap { it.toList() } + l.failures.keys + l.outbox.values + l.parked.values.flatten()
        for (value in values) assertEquals(value.javaClass.simpleName, value.toString())
        val held = l.copy()
        for (map in listOf(l.messages, l.outbox, l.failures, l.parked)) assertThrows<UnsupportedOperationException> { (map as MutableMap<*, *>).clear() }
        assertThrows<UnsupportedOperationException> { (l.replay as MutableSet<*>).clear() }
        assertEquals(held, l)
        // A copy goes its own way.
        held.deleteConversation()
        expect(held != l && l.messages.size == 2)
    }

    // Walks

    /**
     * Any order of the same envelopes, again and under new places, with deletions, unsends and answers between them: nothing counts twice,
     * nothing deleted or unsent comes back, and what is stored never depends on the outbox.
     */
    @Test fun randomSchedulesKeepTheInvariants() {
        var twins = 0
        for (seed in 0 until 300) if (Walk(seed).run()) twins++
        expect(twins >= 150, "$twins walks compared their twin")
    }

    private inner class Walk(private val seed: Int) {
        private val random = Random(seed)
        private val l = ledger()

        /** The same script with every row of the outbox taken away before each step. */
        private val twin = ledger()
        private var comparesTwin = true

        /** Every second walk has only what both of them see, so that the twin is compared at its end. */
        private val isShared = seed % 2 == 1
        private val envelopes = mutableListOf<Incoming>()
        private val applied = HashMap<ReplayKey, Int>()
        private val deleted = HashSet<MessageKey>()
        private val unsent = HashSet<MessageKey>()
        private val own = mutableListOf<ID16>()
        private val all = mutableListOf<MessageKey>()
        private var seq = 0
        private var next = 0

        private fun fresh() = cid(++next)

        private fun check(step: String) {
            val where = "seed $seed, $step"
            for ((k, m) in l.messages) {
                m.seq?.let { expect(it > l.clearedSeq, "at or below the cutoff, $where") }
                expect(k !in deleted, "deleted and back, $where")
                if (m.state == MessageState.Unsent) {
                    unsent += k
                    expect(m.content == null && m.reactions.isEmpty() && m.editCount == 0 && m.history.isEmpty(), "unsent with content, $where")
                }
            }
            for (k in unsent) l.messages[k]?.let { assertEquals(MessageState.Unsent, it.state, where) }
            expect(applied.values.all { it <= 1 }, "twice, $where")
        }

        private fun content(of: ConversationLedger) = of.messages.mapValues { (_, m) -> listOf(m.content, m.editCount, m.history, m.state == MessageState.Unsent, m.reactions) }

        private fun deliver(e: Incoming) {
            val live = l.messages.filterValues { !it.isPlaceholder }.keys
            val outcome = l.ingest(e)
            if (outcome != IngestOutcome.Duplicate && outcome != IngestOutcome.Ignored) applied.merge(e.replayKey, 1, Int::plus)
            deleted += live - l.messages.keys
            twin.wipeOutbox()
            twin.ingest(e)
        }

        /** True when the twin was compared. */
        fun run(): Boolean {
            repeat(120) { step ->
                when (random.nextInt(12)) {
                    0, 1 -> {
                        seq += random.nextInt(1, 4)
                        val c = fresh()
                        val e = if (random.nextBoolean()) mine(c, seq, text("m$step"), if (random.nextBoolean()) myDevice else myOther) else bens(c, seq, text("m$step"))
                        if (e.senderDevice == myDevice) {
                            l.send(c, e.body, now)
                            twin.send(c, e.body, now)
                            own += c
                            if (random.nextBoolean()) l.markSealed(c)
                        }
                        all += key(e.sender, c)
                        envelopes += e
                    }
                    2 -> all.randomOrNull(random)?.let { target ->
                        seq++
                        val body = when (random.nextInt(4)) {
                            0 -> unsend(target.clientID)
                            1 -> react(target.clientID, target.author, remove = random.nextBoolean())
                            else -> Body.EditText(target.clientID, "e$step")
                        }
                        envelopes += if (random.nextBoolean()) mine(fresh(), seq, body, myOther) else bens(fresh(), seq, body)
                    }
                    in 3..6 -> envelopes.randomOrNull(random)?.let { e ->
                        if (random.nextBoolean()) {
                            seq++
                            deliver(Incoming(e.sender, e.senderDevice, e.clientID, (if (random.nextBoolean()) seq else random.nextInt(1, seq + 1)).toULong(), e.sentAt, e.body))
                        } else {
                            deliver(e)
                        }
                    }
                    7 -> own.randomOrNull(random)?.let { c ->
                        // One whose copy came has no row in the outbox any more: no answer may change it.
                        if (isShared && l.at(me, c)?.let { it.seq == null && it.state != MessageState.Unsent } == true) return@let
                        val answer = listOf(Answer.Accepted(random.nextInt(1, maxOf(1, seq) + 1).toULong()), Answer.Refused, Answer.Reseal, Answer.Expired).random(random)
                        if (answer != Answer.Reseal && !isShared) comparesTwin = comparesTwin && l.at(me, c) == null
                        val live = l.messages.keys
                        l.answer(c, answer)
                        deleted += live - l.messages.keys
                    }
                    8 -> own.randomOrNull(random)?.let { c ->
                        l.sendUnsend(fresh(), c)
                        twin.sendUnsend(fresh(), c)
                    }
                    9 -> if (random.nextInt(4) == 0 && !isShared) {
                        deleted += l.messages.filterValues { !it.isPlaceholder }.keys
                        l.deleteConversation()
                        twin.wipeOutbox()
                        twin.deleteConversation()
                        comparesTwin = false  // the cutoff knows of answers that the twin never saw
                    }
                    10 -> envelopes.randomOrNull(random)?.let { e ->
                        seq++
                        l.fails(e.clientID, seq, e.sender, e.senderDevice)
                        twin.fails(e.clientID, seq, e.sender, e.senderDevice)
                    }
                    else -> own.randomOrNull(random)?.takeIf { l.at(me, it)?.state == MessageState.Failed }?.let { c ->
                        val n = fresh()
                        l.retry(c, n)
                        deleted += key(me, c)
                        own += n
                        comparesTwin = false
                    }
                }
                check("step $step")
            }
            for (e in envelopes.shuffled(random)) deliver(e)
            check("everything again")
            if (comparesTwin) assertEquals(content(l), content(twin), "seed $seed")
            return comparesTwin
        }
    }

    /** Two phones of one account that take the same rows in the same order hold the same, whichever of them wrote what. */
    @Test fun twoDevicesOfOneAccountConverge() {
        for (seed in 0 until 100) {
            val random = Random(1000 + seed)
            val phone = ledger()
            val pad = ledger(myOther)
            val messages = mutableListOf<MessageKey>()
            val rows = (1..60).map { n ->
                val c = cid(n)
                val sender = random.nextInt(3)
                val account = if (sender == 2) ben else me
                val writer = listOf(phone, pad, null)[sender]
                val target = messages.randomOrNull(random)
                val body = if (target != null && random.nextInt(3) > 0) {
                    writer?.sendEffect(c, OutboxKind.Edit, target)
                    when (random.nextInt(5)) {
                        0 -> unsend(target.clientID)
                        1, 2 -> react(target.clientID, target.author, listOf(up, "\u2764\uFE0F").random(random), random.nextBoolean())
                        else -> Body.EditText(target.clientID, "e$n")
                    }
                } else {
                    messages += key(account, c)
                    text("m$n").also { writer?.send(c, it, now) }
                }
                Incoming(account, listOf(myDevice, myOther, benDevice)[sender], c, n.toULong(), now, body)
            }
            for (r in rows) {
                if (random.nextBoolean()) phone.answer(r.clientID, Answer.Accepted(r.seq))
                phone.ingest(r)
                pad.ingest(r)
                if (random.nextBoolean()) pad.answer(r.clientID, Answer.Accepted(r.seq))
            }
            assertEquals(phone.messages, pad.messages, "seed $seed")
            expect(phone.outbox.isEmpty() && pad.outbox.isEmpty())
        }
    }
}

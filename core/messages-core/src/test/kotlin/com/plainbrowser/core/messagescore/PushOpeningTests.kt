package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The tests of `SnapshotTests.swift` that are about the opening. Android has no file for a snapshot (MS-033), only the view. */
class PushOpeningTests {
    private val now: ULong = 1_796_342_400_000u
    private val pushSecret = Secret.random()
    private val me = TestAccount(1)
    private val ana = TestAccount(2)
    private val cat = TestAccount(3)
    private val prekey = PrekeyPrivate()
    private val trip = id(0xC0)
    private val hash = Crypto.sha256("commit".toByteArray())
    private val ref = PushRef.of(pushSecret, trip)
    private val text = """{"t":"text","text":"hola @me","mentions":["${me.id}"]}"""

    private fun contact(of: TestAccount, blocked: Boolean = false) = PushView.Contact(ContactTrust.firstContact(of.head), blocked)
    private fun view(
        contacts: List<PushView.Contact> = listOf(contact(ana), contact(cat)), members: Set<ID16> = setOf(me.id, ana.id, cat.id), version: ULong = 2u,
        membership: Bytes32 = hash, isGroup: Boolean = true, isAccepted: Boolean = false,
    ) = PushView(
        OwnIdentity(me.id, me.firstDevice, "me"), me.head, contacts,
        listOf(PushView.Conversation(trip, isGroup, version, membership, members, true), PushView.Conversation(id(0xC2), false, 1u, hash, setOf(me.id, ana.id), isAccepted)),
    )

    private fun header(json: String, from: TestAccount, at: ULong, c: EnvelopeClass, notify: Notify, conversation: ID16, version: ULong, reply: ReplyTarget?): EnvelopeHeader {
        val body = json.toByteArray()
        return EnvelopeHeader(
            c, notify, conversation, version, hash, from.id, from.firstDevice, me.id, me.firstDevice, prekey.prekeyID, Identifiers.makeClientID(at), at, reply,
            body.size.toUInt(), Crypto.sha256(body),
        )
    }

    private fun seal(
        json: String, from: TestAccount = ana, at: ULong = now, c: EnvelopeClass = EnvelopeClass.Message, notify: Notify = Notify.Normal, conversation: ID16 = trip,
        version: ULong = 2u, key: DeviceKey = from.devices.getValue(from.firstDevice), resend: Boolean = false, reply: ReplyTarget? = null,
    ) = Envelope.seal(header(json, from, at, c, notify, conversation, version, reply), json.toByteArray(), key, prekey.publicKey, resend)

    private fun open(
        sealed: SealedEnvelope, kind: PushKind = PushKind.Messages, r: String = ref, key: PrekeyPrivate? = prekey, view: PushView = view(), at: ULong = now,
    ) = PushOpening.open(sealed, kind, r, 41u, key, view, pushSecret, at, phoneBodies)

    private fun shown(outcome: PushOutcome): OpenedEnvelope {
        expect(outcome is PushOutcome.Show, "$outcome")
        return (outcome as PushOutcome.Show).envelope
    }

    private fun generic(outcome: PushOutcome, what: String = "") = assertEquals(PushOutcome.Generic, outcome, what)

    @Test fun nseShowsContentOnlyWhenEveryStepPasses() {
        val good = seal(text, notify = Notify.Ping)
        val shown = shown(open(good, PushKind.Mentions))
        assertEquals(Notify.Ping, shown.notify)
        assertEquals(ana.id, shown.header.senderAccount)
        assertEquals(trip, PushOpening.conversation(ref, view(), pushSecret))
        assertNull(PushOpening.conversation("nope", view(), pushSecret))
        assertNull(PushOpening.conversation(ref, view(), Secret.random()))
        val named = """{"t":"text","text":"me?","mention_ranges":[{"a":"${me.id}","s":0,"l":2}]}"""
        val ranged = shown(open(seal(named, notify = Notify.Ping), PushKind.Mentions))
        assertEquals(listOf(MentionRange(me.id, 0, 2)) to Notify.Ping, ranged.mentionRanges to ranged.notify)
        // A ping without the handle in the text is an ordinary message; so is any in a chat of two.
        assertEquals(Notify.Normal, shown(open(seal("""{"t":"text","text":"hola","mentions":["${me.id}"]}""", notify = Notify.Ping), PushKind.Mentions)).notify)
        assertEquals(Notify.Normal, shown(open(good, PushKind.Mentions, view = view(isGroup = false))).notify)
        val reply = seal("""{"t":"text","text":"si"}""", notify = Notify.Ping, reply = ReplyTarget(id(7), me.id))
        assertEquals(Notify.Ping, shown(open(reply, PushKind.Mentions, view = view(isGroup = false))).notify)

        generic(open(good, key = PrekeyPrivate()), "1: another prekey")
        generic(open(good, key = null), "1: no prekey")
        val header = header(text, ana, now, EnvelopeClass.Message, Notify.Normal, trip, 2u, null)
        fun signed(h: EnvelopeHeader, body: String = text) =
            Envelope.padded(h.encoded(), body.toByteArray(), ana.devices.getValue(ana.firstDevice).sign(Envelope.signedBytes(h.encoded())), false, false) {
                sealedByHand(it, prekey.publicKey, Envelope.info(me.id, me.firstDevice, prekey.prekeyID))
            }
        shown(open(signed(header)))
        val wrong = mapOf(
            "account" to header.copy(recipientAccount = id(9)), "device" to header.copy(recipientDevice = id(9)), "prekey" to header.copy(prekeyID = id(9)),
            "body" to header.copy(bodyHash = Bytes32.zero),
        )
        for ((what, h) in wrong) generic(open(signed(h)), "2: another $what")
        generic(open(seal(text, TestAccount(9))), "3: no contact")
        generic(open(seal(text, key = DeviceKey())), "3: another key")
        generic(open(good, view = view(listOf(contact(ana, blocked = true)))), "3: blocked")
        fun state(state: KeyState, removed: Set<ID16> = emptySet()) = view(listOf(PushView.Contact(ana.id, ana.head.list.accountKey, state, ana.head, removed, false)))
        generic(open(good, view = state(KeyState.Changed)), "3: changed")
        shown(open(good, view = state(KeyState.Verified)))
        generic(open(good, view = state(KeyState.Tofu, setOf(ana.firstDevice))), "3: a device that was removed")
        shown(open(seal(text, at = now + 600_000u)))
        generic(open(seal(text, at = now + 600_001u)), "4: from the future")
        generic(open(seal(text, version = 3u)), "5: another version")
        generic(open(good, view = view(membership = Bytes32.zero)), "5: another membership")
        val request = seal(text, conversation = id(0xC2), version = 1u)
        val its = PushRef.of(pushSecret, id(0xC2))
        generic(open(request, r = its), "5: a request")
        shown(open(request, r = its, view = view(isAccepted = true)))
        generic(open(seal(text, conversation = id(0xC9))), "5: no such conversation")
        generic(open(good, view = view(members = setOf(me.id, cat.id))), "5: no member")
        generic(open(good, r = "AAAAAAAAAAAAAAAAAAAAAA"), "6: the push names another")
        shown(open(good, at = now + 7u * 86_400_000uL))
        generic(open(good, at = now + 7u * 86_400_000uL + 1u), "7: too old")
        val receipt = """{"t":"receipt","state":"read","targets":["01a23e59-d788-77ed-85e7-19a7d552df44"]}"""
        generic(open(seal(receipt, c = EnvelopeClass.Control, notify = Notify.None)), "8: nothing to show")
        generic(open(seal("""{"t":"text","text":"x"}""", c = EnvelopeClass.Control, notify = Notify.None)), "8: the matrix")
        generic(open(seal(text, notify = Notify.Quiet)), "8: the matrix, in class message")
        generic(open(seal("not JSON")), "8: no JSON")
        generic(open(seal("""{"t":"text"}""")), "8: no text")
        generic(open(seal("""{"t":"poll","q":"?"}""")), "8: a kind of a later version")
        generic(open(seal("""{"t":"resend"}""", c = EnvelopeClass.Control, notify = Notify.None)), "8: a resend")
        shown(open(seal("""{"t":"reaction","target":"${id(7)}","target_author":"${me.id}","emoji":"👍","remove":false}""", notify = Notify.Quiet)))
        // A copy of one's own message is signed by one's own device, and is no message to show.
        generic(open(seal("""{"t":"text","text":"x"}""", me, c = EnvelopeClass.SelfCopy, notify = Notify.None)), "a copy for oneself")
        shown(open(seal("""{"t":"text","text":"x"}""", me)))
        generic(open(seal("""{"t":"text","text":"x"}""", me, key = DeviceKey())), "a stranger as oneself")
    }

    @Test fun nseUnsendRebuildsOnlyFromTheUnsendersOwnWords() {
        val target = uuid("01a23e59-d788-77ed-85e7-19a7d552df44")
        fun json(previous: String = "") = """{"t":"unsend","target":"$target","target_seq":44$previous}"""
        fun previous(sender: ID16, seq: Int) = ""","previous":{"seq":$seq,"sender":"$sender","text":"before"}"""
        fun sealed(json: String, notify: Notify = Notify.Retract) = seal(json, c = EnvelopeClass.Control, notify = notify)
        fun unsend(previous: String) = open(sealed(json(previous)), PushKind.Unsend)
        val gone = PushOutcome.Unsend(trip, target, 44u, null)
        assertEquals(gone.copy(rebuild = Body.Unsend.Previous(43u, ana.id, "before")), unsend(previous(ana.id, 43)))
        assertEquals(gone.copy(rebuild = Body.Unsend.Previous(42u, ana.id, "before")), unsend(previous(ana.id, 42)))
        // Another's words, one that is read, or none: it goes.
        for (other in listOf(previous(cat.id, 43), previous(ana.id, 41), "")) assertEquals(gone, unsend(other))
        // What does not hold changes nothing; and in a push for a message it is no message.
        assertEquals(PushOutcome.Nothing, open(sealed(json()), PushKind.Unsend, r = "x"))
        assertEquals(PushOutcome.Nothing, open(sealed(json()), PushKind.Unsend, key = null))
        generic(open(sealed(json())))
        assertEquals(PushOutcome.Nothing, open(sealed(json(), Notify.None), PushKind.Unsend))
        assertEquals(PushOutcome.Nothing, open(seal(text), PushKind.Unsend))
    }

    @Test fun nseNeverRaisesWhatTheServerChose() {
        val sealed = seal(text, notify = Notify.Ping)
        // In a push for messages the server had lowered it.
        assertEquals(Notify.Ping, shown(open(sealed, PushKind.Mentions)).notify)
        assertEquals(Notify.Normal, shown(open(sealed, PushKind.Messages)).notify)
        assertEquals(Notify.Normal, shown(open(seal(text), PushKind.Mentions)).notify)
        // A text in the size of a resend is never shown.
        val json = """{"t":"text","text":"x"}"""
        val h = header(json, ana, now, EnvelopeClass.Message, Notify.Normal, trip, 2u, null).encoded()
        val p = Envelope.padded(h, json.toByteArray(), ana.devices.getValue(ana.firstDevice).sign(Envelope.signedBytes(h)), false, false) { it.copyOf(32768) }
        generic(open(sealedByHand(p, prekey.publicKey, Envelope.info(me.id, me.firstDevice, prekey.prekeyID))))
    }

    @Test fun `a view that does not agree with itself is refused`() {
        fun refused(make: () -> Unit) = assertEquals(CanonicalError.BadValue, assertThrows<CanonicalException> { make() }.error)
        val own = OwnIdentity(me.id, me.firstDevice, "me")
        // Another's list as one's own: what they sign would be shown as one's own words.
        refused { PushView(own, ana.head, emptyList(), emptyList()) }
        refused { PushView(own.copy(account = ana.id), me.head, emptyList(), emptyList()) }
        val key = ana.head.list.accountKey
        refused { PushView.Contact(cat.id, key, KeyState.Tofu, ana.head, emptySet(), false) }
        refused { PushView.Contact(ana.id, cat.head.list.accountKey, KeyState.Tofu, ana.head, emptySet(), false) }
        assertEquals(ana.id, PushView.Contact(ana.id, key, KeyState.Tofu, ana.head, emptySet(), false).accountID)
    }

    @Test fun `the view keeps what it was given and prints nothing`() {
        val removed = hashSetOf(id(1))
        val members = hashSetOf(id(2))
        val contact = PushView.Contact(ana.id, ana.head.list.accountKey, KeyState.Tofu, ana.head, removed, false)
        val conversation = PushView.Conversation(trip, true, 1u, hash, members, true)
        val contacts = mutableListOf(contact)
        val conversations = mutableListOf(conversation)
        val view = PushView(OwnIdentity(me.id, me.firstDevice, "me"), me.head, contacts, conversations)
        removed.clear(); members.clear(); contacts.clear(); conversations.clear()
        assertEquals(setOf(id(1)) to setOf(id(2)), contact.removed to conversation.members)
        assertEquals(listOf(contact) to listOf(conversation), view.contacts to view.conversations)
        assertEquals(listOf("PushView", "Contact", "Conversation"), listOf(view, contact, conversation).map { "$it" })
    }
}

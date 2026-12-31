package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What may leave this phone, and what the envelopes of it say (protocol 8 and 9; `BundleSealer.swift` and `MessagesEngine+Outbox.swift`). */
class OutgoingTests {
    private val now = 1_796_342_400_000uL
    private val name = Identifiers.makeClientID(now)
    private val ana = id(1)
    private val ben = id(2)
    private val cat = id(3)
    private val target = Identifiers.makeClientID(now - 5u)
    private val commit = Crypto.sha256("commit".toByteArray())
    private val photo = AttachmentRef(id(9), commit, commit, 1040u, AttachmentRef.MediaType.Jpeg, 640u, 480u, null, 1_800_000_000_000u, null)
    private val file = FileRef(id(9), commit, commit, 1040u, "application/pdf", "Plan.pdf", 1_800_000_000_000u)

    private fun of(body: ByteArray, to: Recipients, reply: ReplyTarget? = null, pings: Set<ID16> = emptySet(), client: ID16 = name) = Outgoing.of(client, body, to, phoneBodies, reply, pings)
    private fun refused(error: OutgoingError, body: ByteArray, to: Recipients, reply: ReplyTarget? = null, pings: Set<ID16> = emptySet(), client: ID16 = name) =
        assertEquals(error, assertThrows<OutgoingException> { of(body, to, reply, pings, client) }.error)

    private val messages = mapOf(
        BodyKind.Text to BodyEncoder.text("hi"), BodyKind.Card to BodyEncoder.card(CardData("https://example.com/a"), null), BodyKind.Media to BodyEncoder.media(listOf(photo), "hi"),
        BodyKind.File to BodyEncoder.file(file, null),
    )
    private val reaction = BodyEncoder.reaction(target, ben, "\u2764\uFE0F", remove = false)
    private val controls = mapOf(
        BodyKind.Edit to BodyEncoder.editText(target, "hi"), BodyKind.Unsend to BodyEncoder.unsend(target, 7u),
        BodyKind.GroupMeta to BodyEncoder.groupMeta(commit, Body.GroupChange.Name("Us", null)), BodyKind.Profile to BodyEncoder.profile("Ana"),
    )
    private val asks = """{"t":"resend_request","targets":["${target.uuidString}"]}""".toByteArray()
    private val team = TeamBodies.forget()
    private val place = BodyEncoder.receipt(Body.ReceiptState.Read, listOf(target), 7u)
    private val receipts = Body.ReceiptState.entries.map { BodyEncoder.receipt(it, listOf(target)) }
    private val met = BodyEncoder.met("A".repeat(22))
    private val sync = BodyEncoder.syncPrefs(true)
    private val some = listOf(Recipients.Everyone, Recipients.Members, Recipients.One(ben), Recipients.Others(setOf(ben)), Recipients.Own)

    /** Each kind has its class and those that it may go to, and nothing else is made. */
    @Test fun `each body goes only to whom it is for`() {
        fun check(body: ByteArray, envelopeClass: EnvelopeClass, vararg to: Recipients) {
            for (one in some) if (one in to) assertEquals(envelopeClass, of(body, one).envelopeClass, "$one") else refused(OutgoingError.Audience, body, one)
        }
        val (everyone, members, one, others, own) = some
        for (body in messages.values) check(body, EnvelopeClass.Message, everyone, one)
        for (body in listOf(reaction, met)) check(body, EnvelopeClass.Message, everyone)
        for (body in controls.values) check(body, EnvelopeClass.Control, members, one, others)
        for (body in receipts + listOf(asks, team)) check(body, EnvelopeClass.Control, one)
        // How far this account has read is for those who were there, and never for all.
        check(place, EnvelopeClass.Control, others)
        check(sync, EnvelopeClass.SelfCopy, own)
        val resend = """{"t":"resend","original":{"client_id":"${target.uuidString}","sender_ts":${now - 5u},"membership_version":1,"class":"message","notify":"normal","body_b64":"${Base64URL.encode(messages.getValue(BodyKind.Text))}"}}"""
        // What nobody knows here, and what only Plain Team says.
        val strange = listOf("team_x", "team_a", "Team_q", "anything").map { """{"t":"$it"}""".toByteArray() }
        for (body in strange + listOf(BodyEncoder.typing(true), resend.toByteArray())) for (one in some) refused(OutgoingError.Kind, body, one)
    }

    @Test fun `what each recipient is told of it`() {
        fun told(o: Outgoing) = listOf(ben, cat).map(o::notifyFor)
        for (body in messages.values) {
            assertEquals(listOf(Notify.Normal, Notify.Normal), told(of(body, Recipients.Everyone)))
            assertEquals(listOf(Notify.Ping, Notify.Normal), told(of(body, Recipients.Everyone, pings = setOf(ben))))
            assertEquals(listOf(Notify.Normal, Notify.Ping), told(of(body, Recipients.Everyone, reply = ReplyTarget(target, cat))))
        }
        assertEquals(listOf(Notify.Quiet, Notify.None), told(of(reaction, Recipients.Everyone)))
        // One that is taken back is no news.
        assertEquals(listOf(Notify.None, Notify.None), told(of(BodyEncoder.reaction(target, ben, "\u2764\uFE0F", remove = true), Recipients.Everyone)))
        assertEquals(listOf(Notify.None, Notify.None), told(of(met, Recipients.Everyone)))
        for ((kind, body) in controls) {
            val o = of(body, Recipients.Members)
            assertEquals(List(2) { if (kind == BodyKind.Unsend) Notify.Retract else Notify.None }, told(o), "$kind")
            assertEquals(if (kind == BodyKind.Unsend) 7uL else null, o.retractSeq, "$kind")
        }
    }

    /** Whatever is made here, another phone takes: to others, and as the copy for this account's own. */
    @Test fun `nothing is made that the matrix refuses`() {
        var made = 0
        for (body in messages.values + controls.values + receipts + listOf(place, reaction, asks, team, met, sync)) for (to in some) {
            val o = try { of(body, to) } catch (_: OutgoingException) { continue }
            made += 1
            if (to != Recipients.Own) for (account in listOf(ben, cat)) {
                expect(EnvelopeMatrix.allows(o.body.kind, o.envelopeClass, o.notifyFor(account)) && EnvelopeMatrix.serverAllows(o.envelopeClass, o.notifyFor(account)), "${o.body.kind}, $to")
            }
            // This account asks nobody of its own for a message again, so there is no copy of that.
            if (to is Recipients.One && !o.isMessage) continue
            expect(EnvelopeMatrix.allows(o.body.kind, EnvelopeClass.SelfCopy, Notify.None), "${o.body.kind}, $to")
        }
        assertEquals(4 * 2 + 2 + 4 * 3 + receipts.size + 1 + 2 + 1, made)
    }

    /** The sender's half of a countdown is not here, so nothing leaves that starts, changes or answers one. */
    @Test fun `no countdown leaves this phone`() {
        refused(OutgoingError.Countdown, BodyEncoder.text("Dinner", countdown = CountdownBody.Countdown(600u, null)), Recipients.Everyone)
        refused(OutgoingError.Countdown, BodyEncoder.text("+5 min", change = CountdownBody.Change.Extend(target)), Recipients.Everyone)
        refused(OutgoingError.Countdown, BodyEncoder.reaction(target, ben, CountdownAnswer.In.emoji, remove = false, answer = CountdownAnswer.In), Recipients.Everyone)
        // Also one that does not hold: what it means is for others to say.
        for (member in listOf("countdown", "countdown_change", "answer")) refused(OutgoingError.Countdown, """{"t":"text","text":"hi","$member":null}""".toByteArray(), Recipients.Everyone)
    }

    @Test fun `what no phone would take is not made`() {
        val text = messages.getValue(BodyKind.Text)
        refused(OutgoingError.ClientID, text, Recipients.Everyone, client = id(7))
        refused(OutgoingError.Size, ByteArray(0), Recipients.Everyone)
        val frame = """{"t":"text","text":"hi","x":""}""".length
        fun long(size: Int) = """{"t":"text","text":"hi","x":"${"a".repeat(size - frame)}"}""".toByteArray()
        assertEquals(EnvelopeClass.Message, of(long(MessagesRules.maxBodyBytes), Recipients.Everyone).envelopeClass)
        refused(OutgoingError.Size, long(MessagesRules.maxBodyBytes + 1), Recipients.Everyone)
        for (body in listOf("no JSON", """{"t":"text"}""", """{"t":"text","text":"hi","x":1.5}""")) assertThrows<MessagesRefusal> { of(body.toByteArray(), Recipients.Everyone) }
        for (body in listOf(reaction, met)) {
            refused(OutgoingError.Reply, body, Recipients.Everyone, reply = ReplyTarget(target, ben))
            refused(OutgoingError.Reply, body, Recipients.Everyone, pings = setOf(ben))
        }
        refused(OutgoingError.Reply, controls.getValue(BodyKind.Edit), Recipients.Members, reply = ReplyTarget(target, ben))
        refused(OutgoingError.Target, BodyEncoder.unsend(target, 0u), Recipients.Members)
    }

    /** It is what it was when it was made, and prints nothing of it. */
    @Test fun `nobody changes it, and it prints nothing`() {
        val bytes = BodyEncoder.text("secret")
        val pings = hashSetOf(ben)
        val o = of(bytes, Recipients.Everyone, pings = pings)
        bytes.fill(0)
        pings.clear()
        o.sealedAt(commit).fill(0)
        assertEquals("""{"t":"text","text":"secret"}""", o.sealedAt(commit).decodeToString())
        assertEquals(Notify.Ping, o.notifyFor(ben))
        val others = hashSetOf(ben)
        val to = Recipients.Others(others).also { others.clear() }
        assertEquals(setOf(ben), to.accounts)
        assertEquals(listOf("Outgoing", "One", "Others", "Size"), listOf(o.toString(), Recipients.One(ana).toString(), to.toString(), OutgoingException(OutgoingError.Size).message))
    }
}

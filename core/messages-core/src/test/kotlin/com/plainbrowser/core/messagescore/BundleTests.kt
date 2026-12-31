package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Whom a body is sealed for, and the bundle that goes to the server (`seal` in `MessagesEngine+Outbox.swift`, `BundleSealer.swift`). */
class BundleTests {
    private val now = 1_796_342_400_000uL
    private val group = TestGroup()
    private val ana = group.account(1)
    private val ben = group.account(2)
    private val cat = group.account(3)
    private val dan = group.account(4)
    private val phone = person(ana).firstDevice
    private val trust = group.accounts.mapValuesTo(HashMap()) { (_, a) -> ContactTrust.firstContact(a.head) }
    private val prekeys = HashMap<ID16, PrekeyPrivate>()
    private val offers = HashMap<ID16, AudiencePlanner.Offered?>()
    private var serverNow: ULong? = null
    private var blocked = emptySet<ID16>()
    private var team: TeamPin? = null

    private fun person(account: ID16) = group.accounts.getValue(account)
    private fun offer(account: ID16, start: ULong = now - 5u, listVersion: ULong = 1u, device: ID16 = person(account).firstDevice) {
        val key = PrekeyPrivate().also { prekeys[device] = it }
        offers[device] = AudiencePlanner.Offered(false, listOf(SignedPrekey.signing(Prekey(account, device, listVersion, key.publicKey, start), person(account).devices.getValue(device))))
    }
    init { for (account in listOf(ana, ben, cat, dan)) offer(account) }

    private fun changes(account: ID16) { trust[account] = trust.getValue(account).heldAsChanged() }
    private fun create(kind: ConversationKind, vararg members: ID16, by: ID16 = ana): MembershipChain {
        val isOfTwo = kind == ConversationKind.Dm
        val all = members.sorted().map { Member(it, if (isOfTwo || it == by) MemberRole.Admin else MemberRole.Member) }
        val commit = group.sign(CommitOp.Create, by, null, all, kind = kind, conversation = if (isOfTwo) Identifiers.dmConversationID(members[0], members[1]) else id(0xC1))
        return need(MembershipChain.created(commit, group.key(by)))
    }
    private val three = create(ConversationKind.Group, ana, ben, cat)
    private val two = create(ConversationKind.Dm, ana, ben)

    private fun facts(chain: MembershipChain, own: ID16 = ana) = SendFacts(chain, own, trust::get, { _, device -> offers[device] }, now, serverNow, blocked, team)
    private fun text(to: Recipients = Recipients.Everyone) = out(BodyEncoder.text("hi"), to)
    private fun out(body: ByteArray, to: Recipients) = Outgoing.of(Identifiers.makeClientID(now), body, to, phoneBodies)
    private fun plan(o: Outgoing, chain: MembershipChain = three, leaving: Set<ID16> = emptySet()) = BundlePlanner.plan(o, facts(chain), leaving)
    /** To whom, and who is named as left out. */
    private fun sealed(o: Outgoing, chain: MembershipChain = three, leaving: Set<ID16> = emptySet()) =
        plan(o, chain, leaving).let { plan -> expect(plan is BundlePlan.Seal, "$plan"); plan as BundlePlan.Seal }.let { it.targets.map(SealTarget::account) to it.excluded }
    private fun never(why: CannotSend, o: Outgoing, chain: MembershipChain = three) {
        assertEquals(BundlePlan.Never(why), plan(o, chain))
    }
    private val none = emptyList<ID16>()
    private val edit = BodyEncoder.editText(id(9), "hi")
    private val read = BodyEncoder.receipt(Body.ReceiptState.Read, listOf(id(9)), 7u)

    @Test fun `each body goes to those it is for`() {
        assertEquals(listOf(ana, ben, cat) to none, sealed(text()))
        assertEquals(listOf(ana, ben, cat) to none, sealed(out(edit, Recipients.Members)))
        assertEquals(listOf(ben) to none, sealed(out(edit, Recipients.One(ben))))
        assertEquals(listOf(ana) to none, sealed(out(BodyEncoder.syncPrefs(true), Recipients.Own)))
        // How far this account has read: who was there then and is there still, and whom it did not block.
        assertEquals(listOf(ben, cat) to none, sealed(out(read, Recipients.Others(setOf(ana, ben, cat, dan)))))
        blocked = setOf(ben)
        assertEquals(listOf(cat) to none, sealed(out(read, Recipients.Others(setOf(ben, cat)))))
        never(CannotSend.NoDevices, out(read, Recipients.Others(setOf(ben, dan))))
    }

    /** A message for one is the copy for whoever was left out: the account's own phones get it, and each other member is named. */
    @Test fun `a copy names everybody else`() {
        assertEquals(listOf(ana, ben) to listOf(cat), sealed(text(Recipients.One(ben))))
        assertEquals(listOf(ana, ben) to none, sealed(text(Recipients.One(ben)), two))
        // Without its reader there is nothing to send.
        for (leaving in listOf(true, false)) {
            if (!leaving) changes(ben)
            val plan = plan(text(Recipients.One(ben)), leaving = if (leaving) setOf(ben) else emptySet())
            assertEquals(listOf(ben), (plan as? BundlePlan.WaitForKey)?.accounts, "$leaving")
        }
    }

    /** All phones of its reader are away for long, or the server has nothing of them: it waits. An account that is gone has no reader. */
    @Test fun `a copy never goes to the own phones alone`() {
        val copy = text(Recipients.One(ben))
        val phoneOfBen = person(ben).firstDevice
        for (offer in listOf(AudiencePlanner.Offered(true, offers.getValue(phoneOfBen)!!.prekeys), null)) {
            offers[phoneOfBen] = offer
            for (chain in listOf(three, two)) assertEquals(listOf(ben), (plan(copy, chain) as? BundlePlan.WaitForPrekey)?.accounts, "$offer")
            // A message for all is for the phones that the server requires.
            assertEquals(listOf(ana, cat) to none, sealed(text()))
            assertEquals(listOf(ana) to none, sealed(text(), two))
        }
        trust[ben] = trust.getValue(ben).markedDeleted()
        never(CannotSend.RecipientLeft, copy)
    }

    @Test fun `who is left out is named only of a message`() {
        changes(cat)
        assertEquals(listOf(ana, ben) to listOf(cat), sealed(text()))
        assertEquals(listOf(ana, ben) to none, sealed(out(edit, Recipients.Members)))
        assertEquals(listOf(ana) to listOf(ben, cat), sealed(text(), leaving = setOf(ben, cat, dan)))
        // Nobody leaves themselves out.
        assertEquals(listOf(ana, ben) to listOf(cat), sealed(text(), leaving = setOf(ana)))
        never(CannotSend.NoDevices, out(edit, Recipients.One(cat)))
    }

    @Test fun `a message of two waits whole for a new key`() {
        changes(ben)
        assertEquals(listOf(ben), (plan(text(), two) as? BundlePlan.WaitForKey)?.accounts)
        assertEquals(listOf(ana) to none, sealed(out(edit, Recipients.Members), two))
    }

    /** By the phone's own clock first. The server's may only add somebody. */
    @Test fun `a member without a prekey is waited for`() {
        /** Null: it goes, and to every phone of the group. */
        fun waits(): List<ID16>? = when (val plan = plan(text())) {
            is BundlePlan.WaitForPrekey -> plan.accounts
            is BundlePlan.Seal -> null.also { assertEquals(listOf(ana, ben, cat).map { person(it).firstDevice } to none, plan.targets.map { it.device } to plan.excluded) }
            else -> error("$plan")
        }
        assertEquals(null, waits())
        // These two end between the two clocks: what the own one finds stays.
        offer(ana, start = now + 5u * 60_000u - MessagesRules.prekeyWindowMs)
        offer(ben, start = now + 5u * 60_000u - MessagesRules.prekeyWindowMs)
        offer(cat, start = now + 20u * 60_000u)
        assertEquals(listOf(cat), waits())
        serverNow = now + 10u * 60_000u
        assertEquals(null, waits())
        serverNow = now + 10u * 60_000u - 1u
        assertEquals(listOf(cat), waits())
        // Not known, the own clock has the same allowance.
        serverNow = null
        offer(cat, start = now + MessagesRules.prekeyClockAllowanceMs)
        assertEquals(null, waits())
        // A server whose time is far off takes nobody away, and one more is one less that is waited for.
        serverNow = now + 30u * MessagesRules.dayMs
        assertEquals(listOf(cat), waits())
        offer(cat)
        assertEquals(null, waits())
        // Whose key is new is named also when the second clock was asked about somebody else.
        serverNow = null
        offer(cat, start = now + MessagesRules.prekeyClockAllowanceMs)
        changes(ben)
        assertEquals(listOf(ana, cat) to listOf(ben), sealed(text()))
    }

    @Test fun `a list that is missing is asked for`() {
        assertEquals(listOf(ana, ben, cat), BundlePlanner.accounts(text(), facts(three)))
        assertEquals(listOf(ana, ben), BundlePlanner.accounts(text(Recipients.One(ben)), facts(three)))
        offer(cat, listVersion = 2u)
        assertEquals(BundlePlan.NeedList(cat), plan(text()))
        val _ = trust.remove(ben)
        assertEquals(BundlePlan.NeedList(ben), plan(text()))
        changes(ana)
        assertEquals(BundlePlan.NeedList(ana), plan(text()))
    }

    @Test fun `what can never go says why`() {
        never(CannotSend.RecipientLeft, text(Recipients.One(dan)))
        never(CannotSend.RecipientLeft, out(edit, Recipients.One(dan)))
        never(CannotSend.RecipientLeft, out(edit, Recipients.One(ana)))
        val left = create(ConversationKind.Group, ben, cat, by = ben)
        never(CannotSend.NotMember, text(), left)
        assertEquals(none, BundlePlanner.accounts(text(), facts(left)))
        val lost = three.refuseActor().chain
        never(CannotSend.CannotVerify, text(), lost)
        // Everybody is gone, this phone's account too.
        for (who in listOf(ana, ben, cat)) trust[who] = trust.getValue(who).markedDeleted()
        never(CannotSend.NoDevices, text())
    }

    /** Plain Team gets what Plain itself says, under the key that the app ships, and nothing that a person wrote. */
    @Test fun `Plain Team has its own key and takes no messages`() {
        val asks = TeamBodies.forget()
        fun key(account: ID16) = person(account).key.publicKey
        team = TeamPin(ben, key(ben))
        assertEquals(listOf(ben) to none, sealed(out(asks, Recipients.One(ben)), two))
        assertEquals(listOf(ana, ben) to none, sealed(out(BodyEncoder.unsend(id(9), 7u), Recipients.Members), two))
        for (o in listOf(text(), out(edit, Recipients.Members), out(BodyEncoder.reaction(id(9), ben, "\u2764\uFE0F", remove = false), Recipients.Everyone))) never(CannotSend.PlainTeam, o, two)
        assertEquals(listOf(ana, ben, cat) to none, sealed(text()))
        for (wrong in listOf(key(cat), null)) {
            team = TeamPin(ben, wrong)
            never(CannotSend.PlainTeamKey, out(asks, Recipients.One(ben)), two)
            never(CannotSend.PlainTeamKey, text())
            // It is about them alone.
            assertEquals(listOf(cat) to none, sealed(out(edit, Recipients.One(cat))))
        }
        // What a person tells Plain Team is for nobody else, also when this app knows no Plain Team.
        for (other in listOf(TeamPin(ben, key(ben)), TeamPin(dan, key(dan)), null)) {
            team = other
            never(CannotSend.PlainTeam, out(asks, Recipients.One(cat)))
        }
        team = TeamPin(ben, null)
        // Also before their list is here: no list makes up for a key that the app does not have.
        val _ = trust.remove(ben)
        never(CannotSend.PlainTeamKey, text())
    }

    /** The largest group, and each member with all the devices that a list may have: just what the server takes. */
    @Test fun `every device of the largest group fits in one bundle`() {
        val many = (10 until 10 + MessagesRules.maxGroupMembers).map(group::account)
        for (account in many) {
            val one = person(account)
            one.publish(adding = List(MessagesRules.maxDevicesPerAccount - 1) { ID16.random() })
            trust[account] = ContactTrust.firstContact(one.head)
            for (device in one.devices.keys) offer(account, device = device)
        }
        val plan = BundlePlanner.plan(text(), facts(create(ConversationKind.Group, *many.toTypedArray(), by = many[0]), own = many[0])) as BundlePlan.Seal
        assertEquals(MessagesRules.maxEnvelopesPerBundle, plan.targets.size)
        val sender = person(many[0])
        assertEquals(MessagesRules.maxEnvelopesPerBundle, BundleSealer.seal(plan, sender.firstDevice, sender.devices.getValue(sender.firstDevice)).input.envelopes.size)
    }

    // The bundle

    private fun seal(o: Outgoing, chain: MembershipChain = three) = BundleSealer.seal(plan(o, chain) as BundlePlan.Seal, phone, person(ana).devices.getValue(phone))
    private fun opened(bundle: SealedBundle, account: ID16): EnvelopePlaintext {
        val device = person(account).firstDevice
        return Envelope.open(bundle.input.envelopes.single { it.deviceID == device }.sealed, prekeys.getValue(device), account, device)
    }

    /** Each device opens its own envelope, and all of them hold the same body. */
    @Test fun `every device opens what was sealed for it`() {
        val reply = ReplyTarget(id(9), ben)
        val o = Outgoing.of(Identifiers.makeClientID(now), BodyEncoder.text("hi"), Recipients.Everyone, phoneBodies, reply, setOf(cat))
        val bundle = seal(o)
        val state = three.sendState
        for ((account, says) in mapOf(ana to (EnvelopeClass.SelfCopy to Notify.None), ben to (EnvelopeClass.Message to Notify.Ping), cat to (EnvelopeClass.Message to Notify.Ping))) {
            val p = opened(bundle, account)
            val device = person(account).firstDevice
            val prekey = prekeys.getValue(device).prekeyID
            assertEquals(
                EnvelopeHeader(
                    says.first, says.second, three.conversationID, state.version, state.hash, ana, phone, account, device, prekey, o.clientID, now, reply, 24u, Crypto.sha256(p.body),
                ),
                p.header,
            )
            assertEquals("""{"t":"text","text":"hi"}""", p.body.decodeToString())
            expect(p.isSigned(person(ana).devices.getValue(phone).publicKey))
            val outer = bundle.input.envelopes.single { it.deviceID == device }
            assertEquals(listOf(says.first, says.second, prekey), listOf(outer.envelopeClass, outer.notify, outer.prekeyID))
        }
    }

    @Test fun `an unsend names the place of its message`() {
        val bundle = seal(out(BodyEncoder.unsend(id(9), 7u), Recipients.Members))
        assertEquals(7uL, bundle.input.retractSeq)
        assertEquals(listOf(Notify.None, Notify.Retract, Notify.Retract), listOf(ana, ben, cat).map { opened(bundle, it).header.notify })
    }

    /** It was written before somebody came in. What is sealed names the commit that it is sealed at. */
    @Test fun `a group's name goes with the commit of now`() {
        val old = BodyEncoder.groupMeta(Crypto.sha256("old".toByteArray()), Body.GroupChange.Name("Us", null))
        val now = opened(seal(out(old, Recipients.Members)), ben)
        assertEquals(BodyEncoder.groupMeta(three.sendState.hash, Body.GroupChange.Name("Us", null)).decodeToString(), now.body.decodeToString())
        val same = BodyEncoder.groupMeta(three.sendState.hash, Body.GroupChange.NoPhoto(4u))
        assertEquals(same.decodeToString(), opened(seal(out(same, Recipients.Members)), ben).body.decodeToString())
    }

    /** The request has the members of the recorded one and says what its hash covers. Asked for twice it is the same, and sealed twice it is another. */
    @Test fun `the request says what the hash covers`() {
        val recorded = fixture("bundle-request.json")
        changes(cat)
        changes(dan)
        val chain = create(ConversationKind.Group, dan, cat, ben, ana)
        val o = text()
        val bundle = seal(o, chain)
        val row = Row.of(bundle.request.decodeToString(), "request")
        assertEquals(recorded.names() - "_keys", row.names())
        assertEquals(listOf(o.clientID.uuidString, chain.conversationID.uuidString), listOf(row.text("client_id"), row.text("conversation_id")))
        assertEquals(1uL to Base64URL.encode(chain.sendState.hash.raw), row.number("membership_version") to row.text("membership_hash"))
        assertEquals(listOf(cat, dan).map { it.uuidString }, row.texts("excluded"))
        expect(row.isNull("retract_seq"))
        assertEquals(Base64URL.encode(bundle.input.hash().raw) to bundle.hash, row.text("hash") to bundle.input.hash())
        for ((said, e) in row.rows("envelopes").zip(bundle.input.envelopes)) {
            assertEquals(recorded.rows("envelopes")[0].names(), said.names())
            assertEquals(
                listOf(e.deviceID.uuidString, Base64URL.encode(e.prekeyID.bytes), e.envelopeClass.wireName, e.notify.wireName, Base64URL.encode(e.sealed.enc.raw), Base64URL.encode(e.sealed.ct)),
                listOf("device_id", "prekey_id", "class", "notify", "enc", "ct").map(said::text),
            )
        }
        assertEquals(listOf("self", "message"), row.rows("envelopes").map { it.text("class") })
        assertEquals(7uL, Row.of(seal(out(BodyEncoder.unsend(id(9), 7u), Recipients.Members)).request.decodeToString(), "unsend").number("retract_seq"))
        val before = bundle.request.clone()
        bundle.request.fill(0)
        assertTrue(before.contentEquals(bundle.request))
        assertEquals(row.toString(), Row.of(bundle.request.decodeToString(), "request").toString())
        expect(seal(o, chain).hash != bundle.hash)
    }

    /** The recorded bundle, written again from what it says, is byte for byte the same members and values. */
    @Test fun `the recorded request is written the same`() {
        val f = fixture("bundle-request.json")
        fun bytes(row: Row, name: String) = need(Base64URL.decode(row.text(name)))
        val envelopes = f.rows("envelopes").map {
            BundleHashInput.Envelope(
                uuid(it.text("device_id")), need(ID16.of(bytes(it, "prekey_id"))), need(EnvelopeClass.named(it.text("class"))), need(Notify.named(it.text("notify"))),
                SealedEnvelope(need(Bytes32.of(bytes(it, "enc"))), bytes(it, "ct")),
            )
        }
        val input = BundleHashInput(
            uuid(f.text("client_id")), uuid(f.text("conversation_id")), f.number("membership_version"), need(Bytes32.of(bytes(f, "membership_hash"))), null, emptyList(), envelopes,
        )
        val recorded = StrictJSON.parse(fixtureText("bundle-request.json").toByteArray()) as JSONValue.Object
        assertEquals(JSONValue.Object(recorded.members.filter { it.name != "_keys" }).sorted().serialized().decodeToString(), SealedBundle(input).request.decodeToString())
    }

    /** Two accounts name one device in their lists. No bundle can hold both. */
    @Test fun `one device of two accounts makes no bundle`() {
        val both = TestAccount(3, person(ben).firstDevice)
        group.accounts[cat] = both
        trust[cat] = ContactTrust.firstContact(both.head)
        val shared = person(ben).firstDevice
        val ofBen = offers.getValue(shared)
        offer(cat, device = shared)
        val ofCat = offers.getValue(shared)
        val facts = SendFacts(three, ana, trust::get, { account, device -> if (device != shared) offers[device] else if (account == ben) ofBen else ofCat }, now, null, emptySet(), null)
        val plan = BundlePlanner.plan(text(), facts) as BundlePlan.Seal
        refuses(CanonicalError.Unsorted) { val _ = BundleSealer.seal(plan, phone, person(ana).devices.getValue(phone)) }
    }

    @Test fun `a plan and a bundle print nothing, and stay as they were`() {
        val plan = plan(text()) as BundlePlan.Seal
        for (list in listOf(plan.targets, plan.excluded)) assertThrows<UnsupportedOperationException> { (list as MutableList<*>).clear() }
        assertEquals(
            listOf("Seal", "SealedBundle", "SendFacts", "TeamPin", "NeedList"),
            listOf(plan, seal(text()), facts(three), TeamPin(ben, null), BundlePlan.NeedList(ben)).map { it.toString() },
        )
    }
}

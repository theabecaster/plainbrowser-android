package com.plainbrowser.core.messagescore

import java.io.File
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** `accept-rules.json`: when a friend's accept counts, by the pinned engine. */
class AcceptRulesTests {
    @TempDir lateinit var temp: Path
    private val file = fixtureOfVectors("accept/accept-rules.json")
    private val from = file.text("from_ms").toLong()

    /** A phone with its own clock, whose app can be started again. */
    private inner class Phone(name: String) {
        val folder: File = temp.resolve(name).toFile().also { it.mkdir() }
        val mark = File(folder, AcceptMark.FILE_NAME)
        var clock = from - 100_000
        var app = start()
        fun start() = AcceptMark(mark) { clock }
    }

    private fun mark(past: Boolean) = Phone("$past").also { it.clock = if (past) from else from - 1 }.app

    @Test fun `each recorded script of the mark`() {
        assertEquals(AcceptMark.REQUIRED_FROM_MS, from)
        assertEquals(java.time.Instant.parse("2027-03-15T00:00:00Z").toEpochMilli(), from)
        assertEquals(AcceptMark.FILE_NAME, file.text("file"))
        assertEquals(9, file.rows("mark").size)
        file.each("mark") { script ->
            val phone = Phone(script.text("name"))
            script.each("steps") { step ->
                when (val what = step.text("do")) {
                    "ask" -> assertEquals(step.on("needs_proof") to step.on("file_is_there"), phone.app.needsProof() to phone.mark.exists(), "$script")
                    "restart" -> phone.app = phone.start()
                    "folder gone" -> expect(phone.folder.deleteRecursively())
                    "folder back" -> expect(phone.folder.mkdir())
                    "file put there" -> expect(phone.mark.createNewFile())
                    else -> phone.clock = from + what.removePrefix("clock ").toLong()
                }
            }
        }
        // Sign Out touches neither the mark nor its file, and the next account asks the same one.
        file.row("sign_out").run {
            val phone = Phone("sign out")
            assertEquals(on("before_the_date"), phone.app.needsProof())
            phone.clock = from
            assertEquals(on("after_the_date"), phone.app.needsProof())
            assertEquals(on("file_after_sign_out"), phone.mark.exists())
            phone.clock = 0
            assertEquals(on("another_account_with_the_clock_back"), phone.start().needsProof())
            done()
        }
    }

    /** A clock that was never set, or set to anything. */
    @Test fun `the clock at its ends`() {
        val phone = Phone("ends")
        for (ms in listOf(Long.MIN_VALUE, -1, 0, from - 1)) {
            phone.clock = ms
            expect(!phone.app.needsProof(), "$ms")
        }
        phone.clock = Long.MAX_VALUE
        expect(phone.app.needsProof())
        assertEquals(0, phone.mark.length())
    }

    // Ana asked Ben.

    private val now = from.toULong()
    private val ana = TestAccount(1)
    private val ben = TestAccount(2)
    private val dm = Identifiers.dmConversationID(ana.id, ben.id)
    private val both = listOf(Member(ana.id, MemberRole.Admin), Member(ben.id, MemberRole.Admin))
    private val create = commit(dm, ConversationKind.Dm, both)
    private val benDevice = ben.firstDevice
    private val benKey = ben.devices.getValue(benDevice)
    private val pin = ContactTrust.firstContact(ben.head)
    private val good = AcceptStatement(dm, create.commitHash, ana.id, ben.id, benDevice, now)

    private fun commit(chat: ID16, kind: ConversationKind, members: List<Member>, by: TestAccount = ana) = SignedCommit.signing(
        Commit.of(chat, kind, 0u, Bytes32.zero, CommitOp.Create, by.id, by.firstDevice, now, emptyList(), members), by.devices.getValue(by.firstDevice))

    private fun judge(
        proof: AcceptProof?, conversation: ID16 = dm, first: SignedCommit? = create, own: ID16 = ana.id, peer: ID16 = ben.id, pin: ContactTrust? = this.pin,
    ) = AcceptRules.judge(proof, conversation, first, own, peer, now, pin)

    private fun signed(statement: AcceptStatement = good, key: DeviceKey = benKey) = SignedAccept.signing(statement, key)

    @Test fun `each recorded answer, stored chat and post`() {
        val day = MessagesRules.dayMs
        val proofs = mapOf(
            "absent" to null, "unreadable" to AcceptProof.Unreadable, "valid" to signed(),
            "by the asker's own device" to signed(key = ana.devices.getValue(ana.firstDevice)),
            "for another chat" to signed(good.copy(conversationID = id(15))), "for another request" to signed(good.copy(requestHash = need(Bytes32.of(ByteArray(32) { 7 })))),
            "names another asker" to signed(good.copy(requesterAccount = id(15))), "from an unknown device" to signed(good.copy(acceptorDevice = id(15))),
            "a changed signature" to signed().let { SignedAccept(it.ap, flipped(it.sig, 0)) },
            "from the time long before the request" to signed(good.copy(issuedAt = now - day)), "from the far future" to signed(good.copy(issuedAt = now + day)),
        )
        assertEquals(listOf(22, 104, 20), listOf("answers", "stored", "may_post").map { file.rows(it).size })
        val marks = listOf(false, true).associateWith(::mark)
        file.each("answers") {
            // A phone of its own, and its file: asking the mark would set it.
            val phone = Phone("${it.text("statement")}, ${it.on("phone_is_past_the_date")}")
            if (it.on("phone_is_past_the_date")) phone.clock = from
            val verdict = judge(proofs.getValue(it.text("statement")))
            assertEquals(it.on("proven"), verdict == AcceptVerdict.Proven, "$it")
            assertEquals(it.on("still_waits"), !verdict.isAccept(phone.app), "$it")
            assertEquals(it.on("mark_set"), phone.mark.exists(), "$it")
        }
        file.each("stored") { assertEquals(it.on("waits_before") to it.on("waits_after"), chat(it).let { c -> c.waits(false) to c.waits(true) }, "$it") }
        val photo = AttachmentRef(id(5), Bytes32.zero, Bytes32.zero, 16u, AttachmentRef.MediaType.Jpeg, 1u, 1u, null, 1u, null)
        val name = Body.Profile("Ana", Body.ProfilePhoto.Unchanged)
        val bodies = mapOf(
            "text" to Body.Text("hi"), "photo" to Body.Media(listOf(photo), null), "file" to phoneBodies.read(BodyEncoder.file(paper, null)),
            "card" to Body.Card(CardData("https://example.com/a"), null), "reaction" to Body.Reaction(id(1), id(1), "\uD83D\uDC4D", false),
            "unsend" to Body.Unsend(id(1), 9u, null), "name and photo by itself" to name, "name and photo, marked as by itself" to name, "name and photo with a message" to name,
            "a body that cannot be read" to null,
        )
        file.each("may_post") { row ->
            val past = row.on("phone_is_past_the_date")
            val which = row.text("body")
            fun goes(chat: StoredChat?) = AcceptRules.mayPost(bodies.getValue(which), which.endsWith("with a message"), marks.getValue(past)) { chat }
            assertEquals(row.on("server_says_waiting"), goes(waiting), "$row")
            assertEquals(row.on("server_says_accepted"), goes(waiting.copy(serverSaysWaiting = false)), "$row")
            assertEquals(row.on("proven"), goes(waiting.copy(serverSaysWaiting = false, proven = true)), "$row")
            assertEquals(row.on("group"), goes(waiting.copy(isGroup = true)), "$row")
            assertEquals(row.on("no_store"), goes(null), "$row")
        }
    }

    private val waiting = StoredChat(isGroup = false, serverSaysWaiting = true, proven = false, friendWrote = false, friendMadeIt = false)
    private val paper = FileRef(id(5), Bytes32.zero, Bytes32.zero, 1040u, "application/pdf", "Plan.pdf", 1_800_000_000_000u)

    /** One row of the store's table, in the words of the exporter. */
    private fun chat(row: Row): StoredChat {
        val kinds = mapOf(
            "the friend wrote a text" to StoredMessageKind.Text, "the friend sent a photo" to StoredMessageKind.Media, "the friend sent a card" to StoredMessageKind.Card,
            "the friend sent a file" to StoredMessageKind.File, "the friend sent a kind this build does not know" to StoredMessageKind.Unsupported,
            "a line of the system" to StoredMessageKind.System, "a message of the friend that cannot be opened" to StoredMessageKind.Undecryptable,
        )
        val holds = row.text("holds")
        // The rest has no message of the friend that has a place, or a commit of theirs that is not the first.
        expect(holds in kinds || holds in setOf("nothing else", "a text of the friend without a place", "one's own text", "the friend made the chat", "one made it oneself", "the friend changed it later"), holds)
        return StoredChat(row.on("group"), row.on("server_says_waiting"), row.on("proven"), kinds[holds]?.isAuthorsWord == true, holds == "the friend made the chat")
    }

    @Test fun `the stored kinds keep their numbers`() = assertEquals(
        listOf("Text", "Media", "Card", "System", "Undecryptable", "Unsupported", "File"), (0..6).map { n -> StoredMessageKind.entries.single { it.raw == n }.name })

    /** The server's word names a chat and an account, and either may be another one. */
    @Test fun `news about another chat is no accept, also without a statement`() {
        assertEquals(AcceptVerdict.Bare, judge(null))
        for (proof in listOf(null, signed())) {
            assertEquals(AcceptVerdict.Refused, judge(proof, conversation = id(9)))
            assertEquals(AcceptVerdict.Refused, judge(proof, peer = id(9)))
            assertEquals(AcceptVerdict.Refused, judge(proof, conversation = Identifiers.dmConversationID(ana.id, ana.id), peer = ana.id))
        }
        assertEquals(AcceptVerdict.Refused, judge(signed(), first = null))
        assertEquals(AcceptVerdict.Refused, judge(signed(), first = commit(dm, ConversationKind.Dm, both, by = ben)))
        expect(!AcceptVerdict.Refused.isAccept(mark(false)))
    }

    /** The key comes from a list this phone accepted, and from this friend's. */
    @Test fun `whose key the statement is checked with`() {
        assertEquals(AcceptVerdict.Proven, judge(signed()))
        assertEquals(AcceptVerdict.UnknownDevice, judge(signed(), pin = null))
        // A list of somebody else who has a device of that name.
        val other = TestAccount(3, device = benDevice)
        assertEquals(AcceptVerdict.UnknownDevice, judge(signed(key = other.devices.getValue(benDevice)), pin = ContactTrust.firstContact(other.head)))
        // A phone since replaced still accepted, and one that this phone has not heard of is looked up.
        val tablet = id(0x77)
        val before = ben.head
        val both = ben.publish(adding = listOf(tablet))
        val since = ben.publish(removing = setOf(benDevice))
        val known = pinned(before).also { it.offer(row(1), both, since) }.pin
        assertEquals(listOf(tablet), known.head.list.deviceIDs.toList())
        assertEquals(AcceptVerdict.Proven, judge(signed(), pin = known))
        val onTablet = signed(good.copy(acceptorDevice = tablet), ben.devices.getValue(tablet))
        assertEquals(AcceptVerdict.UnknownDevice, judge(onTablet))
        assertEquals(AcceptVerdict.Proven, judge(onTablet, pin = known))
        assertEquals(AcceptVerdict.Refused, judge(signed(good.copy(acceptorDevice = tablet)), pin = known))
        for (past in listOf(false, true)) expect(!AcceptVerdict.UnknownDevice.isAccept(mark(past)))
    }

    /** Whatever the statement says of its answer, the date is passed for this phone, also when its clock is set back. */
    @Test fun `every news after the date sets the mark`() {
        for (verdict in AcceptVerdict.entries) {
            val phone = Phone("$verdict").also { it.clock = from }
            assertEquals(verdict == AcceptVerdict.Proven, verdict.isAccept(phone.app), "$verdict")
            expect(phone.mark.exists(), "$verdict")
            phone.clock = from - 1
            expect(!AcceptVerdict.Bare.isAccept(phone.start()), "$verdict")
        }
    }

    /** The change is known, or it was lost with the store's row: either way the friend's own key is the question, until a person has answered it. */
    @Test fun aPinHeldForReviewProvesNothing() {
        val lost = pin.heldAsChanged()
        for (held in listOf(pin.heldForReview(row(1)), lost, StoredPin.decode(StoredPin.encode(lost)), StoredPin.ofChain(listOf(ben.head), KeyState.Changed, emptySet()))) {
            assertEquals(AcceptVerdict.KeyInQuestion, judge(signed(), pin = held))
            assertEquals(AcceptVerdict.KeyInQuestion, judge(signed(good.copy(acceptorDevice = id(15))), pin = held))
            // What is wrong whoever signed it stays refused.
            assertEquals(AcceptVerdict.Refused, judge(signed(good.copy(requestHash = Bytes32.zero)), pin = held))
            for (past in listOf(false, true)) expect(!judge(signed(), pin = held).isAccept(mark(past)))
        }
        // Accepted by the person, the same statement is right.
        val asked = need(TrustRule.decide(lost, TrustEvent.Look, TrustContext(now) { null }).pin)
        assertEquals(AcceptVerdict.KeyInQuestion, judge(signed(), pin = asked))
        assertEquals(AcceptVerdict.Proven, judge(signed(), pin = asked.accepted(verified = false)))
    }

    /** The server's bare word too, which lists it as accepted. */
    @Test fun `an account that is gone accepts nothing, and only this one`() {
        for (proof in listOf(null, signed())) assertEquals(AcceptVerdict.Refused, judge(proof, pin = pin.markedDeleted()))
        val other = ContactTrust.firstContact(TestAccount(3).head).markedDeleted()
        assertEquals(listOf(AcceptVerdict.Bare, AcceptVerdict.UnknownDevice), listOf(null, signed()).map { judge(it, pin = other) })
    }

    /** A key change that waits: what the phones of the accepted lists signed still counts, a phone of the new list does not. */
    @Test fun `a change that waits gives no key`() {
        val friend = pinned(ben.head)
        val phone = id(0x78)
        assertEquals(identityChanged, friend.offer(row(1), ben.replaceKey(phone)))
        assertEquals(AcceptVerdict.Proven, judge(signed(), pin = friend.pin))
        assertEquals(AcceptVerdict.UnknownDevice, judge(signed(good.copy(acceptorDevice = phone), ben.devices.getValue(phone)), pin = friend.pin))
    }

    @Test fun `only who was asked signs an accept`() {
        val mine = need(AcceptRules.accept(create, ben.id, benDevice, benKey, now))
        assertEquals(good, mine.statement)
        assertEquals(AcceptVerdict.Proven, judge(mine))
        assertEquals(null, AcceptRules.accept(create, ana.id, ana.firstDevice, benKey, now))
        assertEquals(null, AcceptRules.accept(create, id(9), benDevice, benKey, now))
        assertEquals(null, AcceptRules.accept(commit(id(9), ConversationKind.Group, both), ben.id, benDevice, benKey, now))
        val later = Commit.of(dm, ConversationKind.Dm, 1u, Bytes32.zero, CommitOp.Promote, ana.id, ana.firstDevice, now, emptyList(), both)
        assertEquals(null, AcceptRules.accept(SignedCommit.signing(later, benKey), ben.id, benDevice, benKey, now))
        // A first commit that nobody may make.
        val third = Member(id(9), MemberRole.Admin)
        for ((what, wrong) in mapOf(
            "another chat" to commit(id(9), ConversationKind.Dm, both), "three people" to commit(dm, ConversationKind.Dm, both + third),
            "no admin" to commit(dm, ConversationKind.Dm, listOf(both[0], Member(ben.id, MemberRole.Member))),
            "its author is not in it" to commit(Identifiers.dmConversationID(ben.id, third.account), ConversationKind.Dm, listOf(both[1], third)),
        )) assertEquals(null, AcceptRules.accept(wrong, ben.id, benDevice, benKey, now), what)
    }

    /** Text goes without the store, and before the date a photo does. */
    @Test fun `the store is asked only where it matters`() {
        fun asks(body: Body?, past: Boolean, withMessage: Boolean = false): Boolean {
            var asked = false
            AcceptRules.mayPost(body, withMessage, mark(past)) { asked = true; waiting }
            return asked
        }
        val photo = Body.Media(emptyList(), null)
        val name = Body.Profile("Ana", Body.ProfilePhoto.Unchanged)
        assertEquals(listOf(false, false, true, true, false), listOf(asks(Body.Text("x"), true), asks(photo, false), asks(photo, true), asks(name, false), asks(name, true, withMessage = true)))
        assertEquals("StoredChat", waiting.toString())
    }
}

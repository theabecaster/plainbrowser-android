package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** A group whose members sign commits, for scripted sequences. */
class TestGroup {
    private val conversation = id(0xC1)
    val accounts = HashMap<ID16, TestAccount>()

    private fun keyOf(account: ID16, device: ID16) = accounts[account]?.devices?.get(device)?.publicKey
    val ever = BootstrapKeys(::keyOf)
    val current = CurrentKeys(::keyOf)

    fun account(n: Int): ID16 = TestAccount(n).also { accounts[it.id] = it }.id
    fun key(account: ID16): Bytes32 = need(keyOf(account, accounts.getValue(account).firstDevice))

    fun sign(
        op: CommitOp, by: ID16, after: MembershipState?, members: List<Member>, targets: List<ID16> = emptyList(),
        kind: ConversationKind = ConversationKind.Group, conversation: ID16 = this.conversation, issuedAt: ULong = 5u,
    ): SignedCommit {
        val a = accounts.getValue(by)
        val commit = Commit.of(conversation, kind, after?.version ?: 0u, after?.hash ?: Bytes32.zero, op, by, a.firstDevice, issuedAt, targets, members)
        return SignedCommit.signing(commit, a.devices.getValue(a.firstDevice))
    }
}

/** The iPhone's `MembershipTests`, and what a stranger's bytes may do. The recorded cases are in [MembershipVectorTests]. */
class MembershipTests {
    private val group = TestGroup()
    private val a = group.account(1)
    private val b = group.account(2)
    private val c = group.account(3)
    private val d = group.account(4)
    private val hash = Crypto.sha256("h".toByteArray())

    private fun admin(account: ID16) = Member(account, MemberRole.Admin)
    private fun member(account: ID16) = Member(account, MemberRole.Member)
    private fun state(vararg members: Member, version: ULong = 3u, kind: ConversationKind = ConversationKind.Group, hash: Bytes32 = this.hash) =
        MembershipState(kind, version, hash, members.sortedBy { it.account })
    private fun fetched(seq: Int, commit: SignedCommit) = MembershipChain.Fetched(seq.toULong(), commit)
    private fun start(create: SignedCommit, seq: Int = 1) = need(MembershipChain.bootstrap(listOf(fetched(seq, create)), create, seq.toULong(), group.ever))
    private fun MembershipChain.apply(commit: SignedCommit, seq: Int, key: Bytes32? = group.key(commit.commit.actorAccount), admitted: Boolean = false) =
        applyCommitRow(commit, seq.toULong(), key, admitted)
    private fun MembershipChain.said(state: MembershipState, sender: ID16, seq: Int?) = check(state.version, state.hash, sender, seq?.toULong())

    private fun valid(
        op: CommitOp, actor: ID16, targets: List<ID16>, vararg members: Member, after: MembershipState?, on: MembershipState? = after,
        kind: ConversationKind = ConversationKind.Group, conversation: ID16 = id(0xC1),
    ) = CommitRules.isValid(
        Commit.of(conversation, kind, on?.version ?: 0u, on?.hash ?: Bytes32.zero, op, actor, id(0xDD), 1u, targets, members.toList()), after,
    )

    @Test fun theValidityTable() {
        val create = CommitOp.Create
        fun created(actor: ID16, vararg members: Member, kind: ConversationKind = ConversationKind.Group, conversation: ID16 = id(0xC1)) =
            valid(create, actor, emptyList(), *members, after = null, kind = kind, conversation = conversation)
        expect(created(a, admin(a), member(b)))
        expect(!created(a, member(a), admin(b)))  // the actor is no admin
        expect(!created(c, admin(a)))  // the actor is not there
        expect(!created(a))
        val dm = Identifiers.dmConversationID(a, b)
        expect(created(b, admin(a), admin(b), kind = ConversationKind.Dm, conversation = dm))
        expect(!created(a, admin(a), admin(b), kind = ConversationKind.Dm))  // not the id of the two
        expect(!created(a, admin(a), member(b), kind = ConversationKind.Dm, conversation = dm))
        expect(!created(c, admin(a), admin(b), kind = ConversationKind.Dm, conversation = dm))
        expect(!created(a, admin(a), admin(b), admin(c), kind = ConversationKind.Dm, conversation = dm))
        expect(!created(a, admin(a), kind = ConversationKind.Dm, conversation = dm))

        val s = state(admin(a), member(b), member(c))
        fun next(op: CommitOp, actor: ID16, target: ID16, vararg members: Member, after: MembershipState = s) = valid(op, actor, listOf(target), *members, after = after)
        expect(next(CommitOp.Add, a, d, admin(a), member(b), member(c), member(d)))
        expect(!next(CommitOp.Add, b, d, admin(a), member(b), member(c), member(d)))  // no admin
        expect(!next(CommitOp.Add, d, d, admin(a), member(b), member(c), member(d)))  // lets itself in
        expect(!next(CommitOp.Add, a, c, admin(a), member(b), member(c)))  // a member already
        expect(!next(CommitOp.Add, a, d, admin(a), member(b), member(c), admin(d)))  // an admin more
        expect(!next(CommitOp.Add, a, d, admin(a), admin(b), member(c), member(d)))  // another role changed
        expect(next(CommitOp.Remove, a, b, admin(a), member(c)))
        expect(!next(CommitOp.Remove, a, a, member(b), member(c)))
        expect(!next(CommitOp.Remove, a, d, admin(a), member(b), member(c)))
        expect(!next(CommitOp.Remove, b, c, admin(a), member(b)))
        expect(next(CommitOp.Leave, b, b, admin(a), member(c)))
        expect(!next(CommitOp.Leave, b, c, admin(a), member(b)))
        expect(!next(CommitOp.Leave, b, c, admin(a), member(c)))  // names another, and is gone itself
        expect(!next(CommitOp.Leave, d, d, admin(a), member(b), member(c)))
        // The only admin leaves: the lowest id that remains becomes admin, and nobody else.
        expect(next(CommitOp.Leave, a, a, admin(b), member(c)))
        expect(!next(CommitOp.Leave, a, a, member(b), admin(c)))
        expect(!next(CommitOp.Leave, a, a, member(b), member(c)))
        expect(next(CommitOp.Leave, a, a, after = state(admin(a))))
        expect(next(CommitOp.Promote, a, b, admin(a), admin(b), member(c)))
        expect(!next(CommitOp.Promote, b, c, admin(a), member(b), admin(c)))
        expect(!next(CommitOp.Promote, a, b, admin(a), admin(b), admin(c)))
        expect(!next(CommitOp.Promote, a, d, admin(a), member(b), member(c)))
        expect(!next(CommitOp.Demote, a, a, member(a), member(b), member(c)))  // no admin would be left
        val two = state(admin(a), admin(b), member(c))
        expect(next(CommitOp.Demote, a, b, admin(a), member(b), member(c), after = two))
        expect(next(CommitOp.Leave, a, a, admin(b), member(c), after = two))
        // It follows the state that the reader has: its hash, its version, its kind.
        val add = arrayOf(admin(a), member(b), member(c), member(d))
        expect(!valid(CommitOp.Add, a, listOf(d), *add, after = s, on = state(*s.members.toTypedArray(), hash = Bytes32.zero)))
        expect(!valid(CommitOp.Add, a, listOf(d), *add, after = s, on = state(*s.members.toTypedArray(), version = 4u)))
        expect(!valid(CommitOp.Add, a, listOf(d), *add, after = s, kind = ConversationKind.Dm))
        val pair = state(admin(a), admin(b), version = 1u, kind = ConversationKind.Dm)
        expect(!valid(CommitOp.Leave, a, listOf(a), admin(b), after = pair) && !valid(CommitOp.Leave, a, listOf(a), admin(b), after = pair, kind = ConversationKind.Dm))
        expect(!valid(create, a, emptyList(), admin(a), after = s, on = null))
        // Nothing else begins a conversation.
        for (op in CommitOp.entries - create) expect(!valid(op, a, emptyList(), admin(a), member(b), after = null, on = s), "$op")
    }

    /** What an admin does about nobody changes nothing but the version. The iPhone takes it. */
    @Test fun `a commit without targets is taken as on the iPhone`() {
        val s = state(admin(a), member(b))
        for (op in listOf(CommitOp.Add, CommitOp.Remove, CommitOp.Promote, CommitOp.Demote)) {
            expect(valid(op, a, emptyList(), admin(a), member(b), after = s) && !valid(op, b, emptyList(), admin(a), member(b), after = s), "$op")
        }
        expect(!valid(CommitOp.Leave, a, emptyList(), member(b), after = s))
    }

    @Test fun `a full group takes nobody`() {
        val people = (1..33).map { ID16(1u, it.toULong()) }
        val full = MembershipState(ConversationKind.Group, 1u, hash, people.take(31).map { if (it == people[0]) admin(it) else member(it) })
        fun add(count: Int) = valid(CommitOp.Add, people[0], people.drop(31).take(count), *(full.members + people.drop(31).take(count).map(::member)).toTypedArray(), after = full)
        expect(add(1))
        refuses(CanonicalError.BadCount) { add(2) }
        // One that says less than it adds up to.
        val all = full.members + member(people[31])
        expect(!valid(CommitOp.Add, people[0], people.drop(31), *all.toTypedArray(), after = full))
    }

    // Bytes from outside

    private fun bytes(
        version: ULong = 1u, next: ULong = version + 1u, op: Int = 2, kind: Int = 2, targets: List<ID16> = listOf(d), members: List<Pair<ID16, Int>> = listOf(a to 2, d to 1),
        prev: Bytes32 = hash, targetCount: Int = targets.size, memberCount: Int = members.size, label: String = "plain.commit.v1",
    ) = ByteWriter().apply {
        label(label); id(id(0xC1)); u8(kind); u64(version); b32(prev); u64(next); u8(op); id(a); id(id(0xDD)); u64(ULong.MAX_VALUE)
        u8(targetCount); targets.forEach(::id); u8(memberCount); for ((who, role) in members) { id(who); u8(role) }
    }.data

    @Test fun `commit bytes that nobody may write are refused`() {
        assertEquals(hexOf(bytes()), hexOf(Commit.parse(bytes()).encoded()))
        fun refused(error: CanonicalError, bytes: ByteArray) = refuses(error) { Commit.parse(bytes) }
        for (cut in bytes().indices) refused(CanonicalError.Truncated, bytes().copyOf(cut))
        // Also where the version it names is already wrong: 8 + 32 bytes of it stand after the label, the id and the kind.
        val start = "plain.commit.v1".length + 1 + 16 + 1
        val far = bytes(version = ULong.MAX_VALUE, next = 0u)
        for (cut in start + 8..start + 47) refused(CanonicalError.Truncated, far.copyOf(cut))
        refused(CanonicalError.BadValue, far.copyOf(start + 48))
        refused(CanonicalError.TrailingBytes, bytes() + 0)
        refused(CanonicalError.BadLabel, bytes(label = "plain.commit.v2"))
        for (wrong in listOf(0, 3, 255)) { refused(CanonicalError.BadEnum, bytes(kind = wrong)); refused(CanonicalError.BadEnum, bytes(members = listOf(a to wrong))) }
        for (wrong in listOf(0, 7, 255)) refused(CanonicalError.BadEnum, bytes(op = wrong))
        refused(CanonicalError.BadValue, bytes(next = 1u))
        refused(CanonicalError.BadValue, bytes(next = 3u))
        refused(CanonicalError.BadValue, bytes(version = ULong.MAX_VALUE, next = 0u))
        // The version is judged before what comes after it.
        refused(CanonicalError.BadValue, bytes(version = ULong.MAX_VALUE, next = 0u, op = 9))
        Commit.parse(bytes(version = ULong.MAX_VALUE - 1u))
        // A create, and only a create, comes after nothing.
        refused(CanonicalError.BadValue, bytes(version = 0u))
        refused(CanonicalError.BadValue, bytes(op = 1))
        refused(CanonicalError.BadValue, bytes(version = 0u, op = 1))
        Commit.parse(bytes(version = 0u, op = 1, prev = Bytes32.zero))
        val many = (1..33).map { ID16(0u, it.toULong()) }
        Commit.parse(bytes(targets = many.take(31), members = many.take(32).map { it to 1 }))
        refused(CanonicalError.BadCount, bytes(targets = many.take(32)))
        refused(CanonicalError.BadCount, bytes(members = many.map { it to 1 }))
        // A count is judged before anything of that length is read.
        refused(CanonicalError.BadCount, bytes(targets = emptyList(), targetCount = 255, members = emptyList()))
        refused(CanonicalError.Unsorted, bytes(targets = listOf(d, c)))
        refused(CanonicalError.Unsorted, bytes(targets = listOf(d, d)))
        refused(CanonicalError.Unsorted, bytes(members = listOf(d to 1, a to 2)))
        refused(CanonicalError.Unsorted, bytes(members = listOf(a to 2, a to 1)))
        refuses(CanonicalError.BadLength) { SignedCommit(bytes(), ByteArray(63)) }
        // Our own are put in order; one twice stays a mistake.
        fun of(targets: List<ID16>, version: ULong = 1u) = Commit.of(id(0xC1), ConversationKind.Group, version, hash, CommitOp.Add, a, a, 1u, targets, listOf(member(d), admin(a)))
        assertEquals(listOf(c, d) to listOf(admin(a), member(d)), assertDoesNotThrow<Commit> { of(listOf(d, c)) }.let { it.targets to it.members })
        assertEquals(31, of(many.take(31)).targets.size)
        refuses(CanonicalError.BadCount) { of(many.take(32)) }
        refuses(CanonicalError.Unsorted) { of(listOf(d, d)) }
        refuses(CanonicalError.BadValue) { of(listOf(d), version = ULong.MAX_VALUE) }
    }

    @Test fun `a commit and a chain stay as they were`() {
        val members = mutableListOf(admin(a), member(b))
        val create = group.sign(CommitOp.Create, a, null, members)
        members.clear()
        assertEquals(2, create.commit.members.size)
        val chain = start(create)
        for (list in listOf(create.commit.members, create.commit.targets, chain.receive, chain.ahead, chain.receiveState.members)) {
            assertThrows<UnsupportedOperationException> { (list as MutableList<*>).clear() }
        }
        val before = start(create)
        chain.apply(group.sign(CommitOp.Add, a, chain.receiveState, listOf(admin(a), member(b), member(c)), listOf(c)), 3)
        chain.refuseActor()
        chain.handleNotFound()
        assertEquals(before, chain)
        val printed = listOf(create.commit, create, chain, chain.receiveState, chain.receive[0], fetched(1, create), member(a)).map { it.toString() }
        assertEquals(listOf("Commit", "SignedCommit", "MembershipChain", "MembershipState", "Entry", "Fetched", "Member"), printed)
    }

    // The chain

    private fun after(commit: SignedCommit) = MembershipState.after(commit)
    private val two = listOf(admin(a), member(b))
    private val three = two + member(c)

    @Test fun bootstrapValidatesTheWholeChain() {
        val create = group.sign(CommitOp.Create, a, null, two)
        val add = group.sign(CommitOp.Add, a, after(create), three, listOf(c))
        val chain = listOf(fetched(1, create), fetched(8, add))
        fun bootstrap(row: SignedCommit = add, of: List<MembershipChain.Fetched> = chain, key: BootstrapKeys = group.ever) = MembershipChain.bootstrap(of, row, 8u, key)
        val m = need(bootstrap())
        assertEquals(Triple(2uL, 3, 8uL), Triple(m.receiveState.version, m.receiveState.members.size, m.lastRowSeq))
        assertEquals(null, bootstrap(row = create))
        assertEquals(null, bootstrap(of = listOf(chain[1])))
        assertEquals(null, bootstrap(of = emptyList()))
        assertEquals(null, bootstrap(key = BootstrapKeys { _, _ -> DeviceKey().publicKey }))
        assertEquals(null, bootstrap(key = BootstrapKeys { _, _ -> null }))
        assertEquals(null, bootstrap(of = listOf(fetched(9, create), fetched(8, add))))
        // A chain of another conversation, and one with a link of another.
        val other = group.sign(CommitOp.Create, a, null, two, conversation = id(0xC2))
        val strange = group.sign(CommitOp.Add, a, after(other), three, listOf(c))
        assertEquals(null, bootstrap(row = strange, of = listOf(fetched(1, other), fetched(8, strange))))

        // Across a new account key: the maker's old device signed version 1, and its key is found by walking back from the pinned list.
        val ana = group.accounts.getValue(a).copy()
        val old = ana.head
        ana.replaceKey(id(0x77))
        val pin = ContactTrust.firstContact(ana.head)
        fun by(pin: ContactTrust) = BootstrapKeys.fetched { account -> pin.takeIf { account == a } }
        assertEquals(null, bootstrap(key = by(pin)))
        expect(bootstrap(key = by(need(pin.withHistory(listOf(old))))) != null)
    }

    @Test fun envelopesAreCheckedAtTheVersionThatCoversTheirSeq() {
        val create = group.sign(CommitOp.Create, a, null, two)
        var m = start(create)
        val s1 = m.receiveState
        val add = group.sign(CommitOp.Add, a, s1, three, listOf(c))
        val s2 = after(add)
        assertEquals(MembershipVerdict.Member, m.said(s1, b, 5))
        assertEquals(MembershipVerdict.Admin, m.said(s1, a, 5))
        assertEquals(MembershipVerdict.NotMember, m.said(s1, c, 5))
        assertEquals(MembershipVerdict.Fork, m.check(1u, Crypto.sha256(ByteArray(0)), b, 5u))
        assertEquals(MembershipVerdict.NeedCommits, m.said(s2, c, 9))
        // Typing waits for no commits.
        assertEquals(MembershipVerdict.NotMember, m.said(s2, c, null))

        m = need(m.admit(5u))
        expect(m.admit(5u) == null && m.admit(4u) == null)
        assertEquals(CommitRowOutcome.NeedActorList(a), m.apply(add, 8, key = null).outcome)
        assertEquals(CommitRowOutcome.RefusedSeq, m.apply(add, 5).outcome)
        m = m.apply(add, 8).also { assertEquals(CommitRowOutcome.Applied, it.outcome) }.chain
        assertEquals(CommitRowOutcome.Skipped, m.apply(add, 8).outcome)
        assertEquals(CommitRowOutcome.Skipped, m.apply(create, 20).outcome)  // the head again after a new device joined
        // Version 2 covers what is above 8; version 1 what came before, whenever it is checked.
        assertEquals(MembershipVerdict.Member, m.said(s2, c, 9))
        assertEquals(MembershipVerdict.Member, m.said(s1, b, 7))
        assertEquals(MembershipVerdict.NotMember, m.said(s1, b, 9))
        assertEquals(MembershipVerdict.NotMember, m.said(s2, c, 7))
        assertEquals(MembershipVerdict.Member, m.said(s2, c, null))
        assertEquals(MembershipVerdict.NotMember, m.said(s1, b, null))
        // One who was removed: what they wrote before still counts, what they write after does not, with either membership.
        val remove = group.sign(CommitOp.Remove, a, s2, two, listOf(c))
        m = m.apply(remove, 12).chain
        assertEquals(listOf(MembershipVerdict.Member, MembershipVerdict.NotMember, MembershipVerdict.NotMember), listOf(m.said(s2, c, 11), m.said(s2, c, 13), m.said(after(remove), c, 13)))
        val back = group.sign(CommitOp.Add, c, after(remove), three, listOf(c))
        assertEquals(CommitRowOutcome.Invalid, m.apply(back, 14).outcome)
    }

    @Test fun aHeldCommitAppliesAtItsOwnPlace() {
        val create = group.sign(CommitOp.Create, a, null, two)
        val waiting = need(need(start(create).admit(4u)).admit(6u))
        val add = group.sign(CommitOp.Add, a, waiting.receiveState, three, listOf(c))
        assertEquals(CommitRowOutcome.RefusedSeq, waiting.apply(add, 4).outcome)
        val (m, outcome) = waiting.apply(add, 4, admitted = true)
        assertEquals(CommitRowOutcome.Applied to 6uL, outcome to m.lastRowSeq)
        assertEquals(MembershipVerdict.Member, m.said(after(add), c, 6))
        assertEquals(MembershipVerdict.Member, m.said(after(create), b, 3))
        // Admitted or not, it cannot stand before the commit it follows.
        assertEquals(CommitRowOutcome.Invalid, start(create, 5).apply(add, 5, admitted = true).outcome)
    }

    @Test fun commitRaceThenResealThenFork() {
        val both = listOf(admin(a), admin(b))
        val create = group.sign(CommitOp.Create, a, null, both)
        val begin = start(create)
        val s1 = begin.receiveState
        // Both admins sign version 2 and Ben's takes the seq first: Ana gets a 409 with it.
        val bens = group.sign(CommitOp.Add, b, s1, both + member(c), listOf(c))
        val anas = group.sign(CommitOp.Add, a, s1, both + member(d), listOf(d))
        val (stale, decision) = begin.handleStale(2u, listOf(bens), group.current)
        assertEquals(StaleDecision.Reseal, decision)
        assertEquals(Triple(2uL, MemberRole.Member, 1uL), Triple(stale.sendState.version, stale.sendState.role(c), stale.receiveState.version))
        assertEquals(null to SendRefusal.NotMember, stale.sendRefusal(a) to stale.sendRefusal(d))
        // The same answer again changes nothing.
        assertEquals(stale to StaleDecision.Reseal, stale.handleStale(2u, listOf(bens, create), group.current).let { it.chain to it.outcome })
        val again = group.sign(CommitOp.Add, a, stale.sendState, both + member(c) + member(d), listOf(d))
        expect(CommitRules.isValid(again.commit, stale.sendState) && !CommitRules.isValid(anas.commit, stale.sendState))
        val (m, applied) = stale.apply(bens, 4)
        assertEquals(CommitRowOutcome.Applied, applied)
        expect(m.receiveState.version == 2uL && m.ahead.isEmpty())

        val forked = stale.apply(anas, 4)
        assertEquals(CommitRowOutcome.Fork, forked.outcome)
        expect(forked.chain.unverifiable && forked.chain.sendRefusal(a) == SendRefusal.CannotVerify)
        assertEquals(MembershipVerdict.Fork, forked.chain.said(s1, a, 9))
        assertEquals(CommitRowOutcome.Unverifiable, forked.chain.apply(bens, 5).outcome)
        // For good: nothing brings it back.
        assertEquals(StaleDecision.CannotVerify, forked.chain.handleStale(2u, listOf(bens), group.current).outcome)
        expect(!forked.chain.fillGap(listOf(fetched(4, bens)), 9u, group.current).outcome)

        assertEquals(CommitRowOutcome.Fork, m.apply(anas, 6).outcome)
        val rogue = group.sign(CommitOp.Remove, c, m.receiveState, listOf(admin(a), member(c)), listOf(b))
        m.apply(rogue, 6).let { expect(it.outcome == CommitRowOutcome.Invalid && it.chain.unverifiable) }
        m.refuseActor().let { expect(it.outcome == CommitRowOutcome.Invalid && it.chain.unverifiable) }
        // The server is behind this phone, names a head it does not show, or shows another past.
        for ((head, commits) in listOf(1uL to listOf(create), 3uL to listOf(bens), 2uL to listOf(anas), 3uL to listOf(rogue))) {
            m.handleStale(head, commits, group.current).let { expect(it.outcome == StaleDecision.CannotVerify && it.chain.unverifiable, "$head") }
        }
        expect(begin.handleStale(2u, listOf(bens), CurrentKeys { _, _ -> null }).chain.unverifiable)
        m.handleNotFound().let { expect(it.outcome == NotFoundDecision.CannotVerify && it.chain.unverifiable) }
    }

    @Test fun gapsAreFilledNotForked() {
        val create = group.sign(CommitOp.Create, a, null, two)
        val m = start(create)
        val v2 = group.sign(CommitOp.Add, a, m.receiveState, three, listOf(c))
        val v3 = group.sign(CommitOp.Add, a, after(v2), three + member(d), listOf(d))
        val v4 = group.sign(CommitOp.Remove, a, after(v3), two + member(d), listOf(c))
        assertEquals(CommitRowOutcome.Gap(1u, 3u), m.apply(v4, 30).outcome)
        expect(!m.apply(v4, 30).chain.unverifiable)
        fun fill(vararg commits: MembershipChain.Fetched) = m.fillGap(commits.toList(), 30u, group.current)
        fun fails(vararg commits: MembershipChain.Fetched) = fill(*commits).let { !it.outcome && it.chain.unverifiable }
        expect(fails(fetched(10, v3)))
        // What was missed came before the row that showed it.
        expect(fails(fetched(10, v2), fetched(30, v3)))
        expect(fails(fetched(1, v2)))
        // One that this phone has already must be the same; again is no harm.
        val another = group.sign(CommitOp.Create, a, null, two, issuedAt = 6u)
        expect(fails(fetched(1, another), fetched(10, v2)))
        val (full, filled) = fill(fetched(20, v3), fetched(1, create), fetched(10, v2), fetched(10, v2))
        expect(filled && full.receive.map { it.seq } == listOf(1uL, 10uL, 20uL))
        assertEquals(CommitRowOutcome.Invalid, full.apply(v4, 15).outcome)
        val (end, applied) = full.apply(v4, 30)
        expect(applied == CommitRowOutcome.Applied && !end.unverifiable)
        assertEquals(MembershipVerdict.Member, end.said(after(v3), c, 25))
        assertEquals(MembershipVerdict.NotMember, end.said(after(v4), c, 31))
        // What the server gave to seal for has to be what was missed.
        val ahead = m.handleStale(2u, listOf(v2), group.current).chain
        expect(ahead.fillGap(listOf(fetched(10, v2)), 30u, group.current).let { it.outcome && it.chain.ahead.isEmpty() })
        val other = group.sign(CommitOp.Promote, a, m.receiveState, listOf(admin(a), admin(b)), listOf(b))
        expect(!ahead.fillGap(listOf(fetched(10, other)), 30u, group.current).outcome)
        // What came before the one that does not hold has been taken from what was sealed for; the received chain stays.
        for (wrong in listOf(fetched(30, v3), fetched(10, v3), fetched(20, other))) {
            val (broken, isFilled) = ahead.fillGap(listOf(fetched(10, v2), wrong), 30u, group.current)
            expect(!isFilled && broken.unverifiable)
            assertEquals(m.receive to 0, broken.receive to broken.ahead.size)
        }
        val first = ahead.fillGap(listOf(fetched(30, v2)), 30u, group.current).chain
        expect(first.unverifiable)
        assertEquals(ahead.ahead, first.ahead)
        // A version at the end of the numbers asks for commits and does not turn over.
        val far = group.sign(CommitOp.Add, a, MembershipState(ConversationKind.Group, ULong.MAX_VALUE - 1u, hash, two), three, listOf(c))
        assertEquals(CommitRowOutcome.Gap(1u, ULong.MAX_VALUE - 1u), m.apply(far, 30).outcome)
    }

    /** With the pin of a real account: its first device made the group, was removed, and signs on all the same, as a stolen phone would. */
    @Test fun `a removed device signs the beginning and nothing after it`() {
        val ana = TestAccount(1)
        val old = ana.firstDevice
        fun signs(device: ID16, op: CommitOp, after: MembershipState?, members: List<Member>, targets: List<ID16> = emptyList()): SignedCommit {
            val commit = Commit.of(id(0xC1), ConversationKind.Group, after?.version ?: 0u, after?.hash ?: Bytes32.zero, op, ana.id, device, 5u, targets, members)
            return SignedCommit.signing(commit, ana.devices.getValue(device))
        }
        val pin = pinned(ana.head)
        val new = id(0x99)
        val lists = listOf(ana.publish(adding = listOf(new)), ana.publish(removing = setOf(old)))
        assertEquals(accepted(added = listOf(new), removed = listOf(old)), pin.offer(row(20), *lists.toTypedArray()))
        val now = pin.pin
        fun of(pin: ContactTrust) = { account: ID16 -> pin.takeIf { account == ana.id } }
        val current = CurrentKeys.of(of(now))

        val create = signs(old, CommitOp.Create, null, two)
        fun begun(keys: BootstrapKeys) = MembershipChain.bootstrap(listOf(fetched(1, create)), create, 1u, keys)
        val m = need(begun(BootstrapKeys.fetched(of(now))))
        val stolen = signs(old, CommitOp.Add, m.receiveState, three, listOf(c))
        m.fillGap(listOf(fetched(5, stolen)), 30u, current).let { expect(!it.outcome && it.chain.unverifiable && it.chain.receive == m.receive) }
        m.handleStale(2u, listOf(stolen), current).let { expect(it.outcome == StaleDecision.CannotVerify && it.chain.unverifiable && it.chain.ahead.isEmpty()) }
        // The device that is there now may do both.
        val good = signs(new, CommitOp.Add, m.receiveState, three, listOf(c))
        expect(m.fillGap(listOf(fetched(5, good)), 30u, current).outcome)
        assertEquals(StaleDecision.Reseal, m.handleStale(2u, listOf(good), current).outcome)
        // What this phone has just signed counts by its own key, and by no other device or account.
        fun own(account: ID16, device: ID16) = m.handleStale(2u, listOf(stolen), CurrentKeys.ofThisDevice(account, device, ana.devices.getValue(old).publicKey)).outcome
        assertEquals(listOf(StaleDecision.Reseal, StaleDecision.CannotVerify, StaleDecision.CannotVerify), listOf(own(ana.id, old), own(ana.id, new), own(b, old)))

        // While a change waits: nothing for a gap, the beginning still.
        val waits = now.heldAsChanged()
        expect(!m.fillGap(listOf(fetched(5, good)), 30u, CurrentKeys.of(of(waits))).outcome)
        // A pin whose own key is the question begins nothing new, and what is stored opens again.
        val ourselves = now.heldForReview(row(30))
        assertEquals(null, begun(BootstrapKeys.fetched(of(ourselves))))
        expect(begun(BootstrapKeys.stored(of(ourselves))) != null)
        assertEquals(null, begun(BootstrapKeys.stored { null }))
    }

    @Test fun aDMIsMadeAgainAndAdopted() {
        val both = listOf(admin(a), admin(b))
        val dm = Identifiers.dmConversationID(a, b)
        fun create(by: ID16, issuedAt: ULong = 5u) = group.sign(CommitOp.Create, by, null, both, kind = ConversationKind.Dm, conversation = dm, issuedAt = issuedAt)
        val first = create(a)
        assertEquals(null, MembershipChain.created(first, group.key(b)))
        assertEquals(null, MembershipChain.created(group.sign(CommitOp.Create, a, null, listOf(member(a), admin(b))), group.key(a)))
        val made = need(MembershipChain.created(first, group.key(a)))
        assertEquals(null, made.sendRefusal(a))
        val placed = made.apply(first, 3).also { expect(it.outcome == CommitRowOutcome.Applied && it.chain.receive[0].seq == 3uL) }.chain
        placed.handleNotFound().let { expect(it.outcome == NotFoundDecision.RecreateDM && !it.chain.unverifiable) }
        val second = create(b, 77u)
        val (stale, decision) = placed.handleStale(1u, listOf(second), group.current)
        assertEquals(StaleDecision.Reseal, decision)
        assertEquals(second.commitHash to first.commitHash, stale.sendState.hash to stale.receiveState.hash)
        assertEquals(CommitRowOutcome.NeedActorList(b), stale.apply(second, 50, key = null).outcome)
        val m = stale.apply(second, 50).also { assertEquals(CommitRowOutcome.Applied, it.outcome) }.chain
        expect(m.ahead.isEmpty())
        assertEquals(MembershipVerdict.Admin, m.said(after(first), b, 40))
        assertEquals(MembershipVerdict.Admin, m.said(after(second), b, 51))
        assertEquals(MembershipVerdict.Fork, m.said(after(first), b, 51))
        expect(!m.unverifiable)
        // Two versions of a chat of two are no gap, and nothing fills one.
        assertEquals(MembershipVerdict.NotMember, m.check(2u, second.commitHash, b, 60u))
        assertEquals(false to m, m.fillGap(emptyList(), 60u, group.current).let { it.outcome to it.chain })
        // Anything but a create of the same two stops it.
        val other = group.sign(CommitOp.Create, a, null, listOf(admin(a)), conversation = dm)
        assertEquals(CommitRowOutcome.Invalid, m.apply(other, 60).outcome)
        assertEquals(CommitRowOutcome.Invalid, m.apply(create(a, 78u), 60, key = group.key(b)).outcome)
        // A group of the same two under the same id is none.
        val asGroup = group.sign(CommitOp.Create, a, null, both, conversation = dm, issuedAt = 79u)
        assertEquals(CommitRowOutcome.Invalid, m.apply(asGroup, 60).outcome)
        assertEquals(StaleDecision.CannotVerify, placed.handleStale(1u, listOf(asGroup), group.current).outcome)
        assertEquals(StaleDecision.CannotVerify, placed.handleStale(1u, listOf(other), group.current).outcome)
        assertEquals(StaleDecision.CannotVerify, placed.handleStale(1u, emptyList(), group.current).outcome)
        // As on the iPhone, a refused answer about a chat of two leaves it as it was.
        expect(!placed.handleStale(1u, emptyList(), group.current).chain.unverifiable)
        val elsewhere = group.sign(CommitOp.Create, a, null, both, conversation = id(0xC9))
        assertEquals(CommitRowOutcome.Invalid to false, placed.apply(elsewhere, 60).let { it.outcome to it.chain.unverifiable })
    }
}

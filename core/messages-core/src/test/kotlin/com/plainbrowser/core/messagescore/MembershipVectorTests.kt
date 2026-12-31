package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `membership-cases.json`: what the pinned iPhone says of commits, and the chain it keeps after each step of a script. */
class MembershipVectorTests {
    private class Cases(file: Row) {
        val people: Map<String, ID16> = file.row("people").run { names().toSet().associateWith { uuid(text(it)) } }
        private val names = people.entries.associate { it.value to it.key }
        private val keys = file.row("device_keys").run { names().toSet().associate { people.getValue(it) to need(Bytes32.of(hex(it))) } }
        private val commits = file.row("commits").run { names().toSet().associateWith { commit(row(it)) } }
        private val commitNames = commits.entries.associate { it.value to it.key }

        /** The file gives each person one device; a commit names it. */
        private val devices = commits.values.associate { it.commit.actorAccount to it.commit.actorDevice }
        fun key(account: ID16, device: ID16) = keys[account]?.takeIf { devices[account] == device }
        val ever = BootstrapKeys(::key)
        val current = CurrentKeys(::key)

        fun commit(name: String) = commits.getValue(name)
        fun name(account: ID16) = names.getValue(account)
        fun state(name: String) = MembershipState.after(commit(name))
        fun placed(text: String) = MembershipChain.Fetched(text.substringAfterLast(" @").toULong(), commit(text.substringBeforeLast(" @")))
        fun shown(entries: List<MembershipChain.Entry>) = entries.map { "${commitNames.getValue(it.commit)} @${it.seq}" }

        private fun commit(row: Row): SignedCommit = SignedCommit(row.hex("c"), row.hex("sig")).also {
            assertEquals(need(Bytes32.of(row.hex("hash"))), it.commitHash)
            assertEquals(row.number("version"), it.commit.newVersion)
            assertEquals(row.texts("members"), it.commit.members.map { m -> name(m.account) + if (m.role == MemberRole.Admin) "*" else "" })
            // One spelling: what was read is written again as it was.
            assertEquals(row.text("c"), hexOf(it.commit.encoded()))
            row.done()
        }
    }

    @Test fun `each recorded script of a group`() = vectors("membership-cases.json") { file ->
        val cases = Cases(file)
        file.unused("signatures")
        assertEquals(listOf(33, 6, 17), listOf("rules", "bootstraps", "scripts").map { file.rows(it).size })
        file.each("rules") {
            assertEquals(it.on("is"), CommitRules.isValid(cases.commit(it.text("commit")).commit, it.textOrNull("after")?.let(cases::state)), "$it")
        }
        file.each("bootstraps") {
            it.text("name")
            val row = cases.placed(it.text("row"))
            val chain = MembershipChain.bootstrap(it.texts("chain").map(cases::placed), row.commit, row.seq, cases.ever)
            assertEquals(it.on("is"), chain != null, "$it")
        }
        file.each("scripts") { script ->
            val start = script.texts("chain").map(cases::placed)
            var chain = need(MembershipChain.bootstrap(start, start.last().commit, start.last().seq, cases.ever))
            val name = script.text("name")
            script.each("steps") { step ->
                val (next, said) = play(cases, chain, step)
                chain = next
                assertEquals(step.text("is"), said, "$name: $step")
                step.row("holds").run {
                    assertEquals(texts("receive"), cases.shown(chain.receive), "$name: $step")
                    assertEquals(texts("ahead"), cases.shown(chain.ahead), "$name: $step")
                    assertEquals(on("unverifiable"), chain.unverifiable, "$name: $step")
                    assertEquals(number("last_row_seq"), chain.lastRowSeq, "$name: $step")
                    done()
                }
            }
        }
    }

    private fun play(cases: Cases, chain: MembershipChain, step: Row): Pair<MembershipChain, String> = when (val what = step.text("do")) {
        "check a message" -> {
            val sealed = cases.commit(step.text("sealed_for"))
            chain to when (chain.check(sealed.commit.newVersion, sealed.commitHash, cases.people.getValue(step.text("sender")), step.numberOrNull("seq"))) {
                MembershipVerdict.Admin -> "member(isAdmin: true)"
                MembershipVerdict.Member -> "member(isAdmin: false)"
                MembershipVerdict.NotMember -> "notMember"
                MembershipVerdict.Fork -> "fork"
                MembershipVerdict.NeedCommits -> "needCommits"
            }
        }
        "a commit row" -> {
            val commit = cases.commit(step.text("commit"))
            val key = if (step.on("knows_the_actor")) need(cases.key(commit.commit.actorAccount, commit.commit.actorDevice)) else null
            val (next, outcome) = chain.applyCommitRow(commit, step.number("seq"), key)
            next to when (outcome) {
                CommitRowOutcome.Applied -> "applied"
                CommitRowOutcome.Skipped -> "skipped"
                CommitRowOutcome.RefusedSeq -> "refusedSeq"
                CommitRowOutcome.Fork -> "fork"
                CommitRowOutcome.Invalid -> "invalid"
                CommitRowOutcome.Unverifiable -> "unverifiable"
                is CommitRowOutcome.Gap -> "gap, after ${outcome.after} through ${outcome.through}"
                is CommitRowOutcome.NeedActorList -> "need the list of ${cases.name(outcome.account)}"
            }
        }
        "fill the gap" -> chain.fillGap(step.texts("commits").map(cases::placed), step.number("before"), cases.current).let { (next, filled) ->
            next to if (filled) "filled" else "refused"
        }
        "may send" -> chain to when (chain.sendRefusal(cases.people.getValue(step.text("account")))) {
            null -> "yes"
            SendRefusal.NotMember -> "notMember"
            SendRefusal.CannotVerify -> "cannotVerify"
        }
        "the server says stale" -> chain.handleStale(step.number("head_version"), step.texts("commits").map(cases::commit), cases.current).let { (next, decision) ->
            next to if (decision == StaleDecision.Reseal) "reseal" else "cannotVerify"
        }
        "the server does not find it" -> chain.handleNotFound().let { (next, decision) ->
            next to if (decision == NotFoundDecision.RecreateDM) "recreateDM" else "cannotVerify"
        }
        else -> error("no such step: $what")
    }

    @Test fun `the commits that the server and the iPhone share have their hash`() {
        for (name in listOf("commit_create", "commit_add", "commit_dm_create")) {
            val f = fixture("protocol-vectors.json").row(name)
            val signed = SignedCommit(f.hex("c"), f.hex("sig"))
            assertEquals(f.text("commit_hash"), signed.commitHash.hex, name)
            assertEquals(f.text("c"), hexOf(signed.commit.encoded()), name)
        }
        val vectors = fixture("protocol-vectors.json")
        val dm = vectors.row("commit_dm_create")
        val create = SignedCommit(dm.hex("c"), dm.hex("sig"))
        val key = need(Bytes32.of(dm.hex("actor_device_key")))
        expect(create.isSignedBy(key) && CommitRules.isValid(create.commit, null) && MembershipChain.created(create, key) != null)
        fun group(name: String) = vectors.row(name).let { SignedCommit(it.hex("c"), it.hex("sig")) }
        val first = MembershipState.after(group("commit_create"))
        expect(CommitRules.isValid(group("commit_add").commit, first))
        assertEquals(MemberRole.Member, group("commit_add").commit.role(need(ID16.of(vectors.row("commit_add").hex("added")))))
        val f = fixture("commit-create-request.json")
        val asked = SignedCommit(need(Base64URL.decode(f.text("commit"))), need(Base64URL.decode(f.text("sig"))))
        assertEquals(f.text("_commit_hash_hex"), asked.commitHash.hex)
        expect(CommitRules.isValid(asked.commit, null))
    }
}

package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesResetProofSendLimit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The iPhone's own questions to its planner and what it answered: each question of its tests, 160 states made by chance, what its runner asks of a
 * phone, and what an answer of the server means.
 */
class AccountLifecycleVectorTests {
    private class Ids(file: Row) {
        private val byName = file.row("ids").let { row -> row.names().associateWith { need(ID16.of(row.hex(it))) } }
        private val names = byName.entries.associate { it.value to it.key }

        fun of(name: String): ID16 = need(byName[name])
        fun name(id: ID16?): String = if (id == null) "none" else need(names[id])

        // Reading

        fun state(row: Row): LifecycleState {
            fun list(name: String) = if (row.has(name)) row.texts(name) else emptyList()
            fun id(name: String) = if (row.has(name)) of(row.text(name)) else null
            val files = list("files")
            return LifecycleState(
                session = if (!row.has("session")) null else row.row("session").run {
                    LifecycleState.Session(of(text("account")), textOrNull("token")?.let(::of), on("invalid"), on("names_the_item")).also { done() }
                },
                sessionItemToken = id("session_item"), checkToken = id("check"),
                vault = list("vault").associate { line ->
                    val (token, kind) = line.split(": ")
                    of(token) to KeptProof(kind.startsWith("proof "), of(kind.substringAfterLast(' ')))
                },
                pendingList = list("pending_list").map(::of), pendingItems = list("pending_items").map(::of).toSet(), liveTokens = list("live").map(::of).toSet(),
                pendingDeletes = list("pending_deletes").associate { of(it.substringBefore(": ")) to record(it.substringAfter(": ")) },
                isFolderEraseOwed = row.has("pending_folder_erase") && row.on("pending_folder_erase"),
                files = LocalFiles(
                    hasSessionFile = "session" in files, sessionFileAccount = files.firstOrNull { it.startsWith("session of ") }?.let { of(it.substring(11)) },
                    hasStoreFiles = "store" in files, hasProfilePhoto = "photo" in files, areStoreFilesUnreadable = "store unreadable" in files, isProfilePhotoUnreadable = "photo unreadable" in files,
                ),
                unreadable = list("unreadable").map { need(FACTS[it]) }.toSet(),
                epoch = row.int("epoch"), vaultGeneration = row.int("vault_generation"),
            ).also { row.done() }
        }

        fun record(text: String): PendingDelete {
            val parts = text.split(", ")
            return PendingDelete(if (parts[0] == "whole vault") DeletionScope.WholeVault else DeletionScope.AccountOnly, "files erased" in parts, "secrets deleted" in parts)
        }

        fun word(text: String): ProofWord = when (text) {
            "no" -> ProofWord.No
            "cannot say" -> ProofWord.CannotSay
            else -> text.split(' ').let { (kind, account, at) -> assertEquals("proof", kind); ProofWord.Proof(of(account), at.toULong()) }
        }

        private fun reason(text: String?) = text?.let { name -> EndReason.entries.first { it.wireName == name } }

        fun means(row: Row): StatusWord = when (val word = row.text("word")) {
            "live" -> StatusWord.Live
            "account deleted" -> StatusWord.AccountDeleted
            "expired" -> StatusWord.Expired
            "ended" -> StatusWord.Ended(word(row.text("verdict")), reason(row.textOrNull("reason")))
            else -> error("no such word: $word")
        }

        fun reply(row: Row, kind: String): StatusReply = when (row.text(kind)) {
            "live" -> StatusReply.Live
            "session invalid" -> StatusReply.SessionInvalid(row.on("account_deleted"), row.on("bare_no"), word(row.text("verdict")), reason(row.textOrNull("reason")))
            else -> error("no such reply")
        }

        fun event(row: Row): LifecycleEvent = when (val name = row.text("do")) {
            "sign in" -> LifecycleEvent.SignIn(of(row.text("account")), of(row.text("token")))
            "sign out" -> LifecycleEvent.SignOut
            "confirm switch" -> LifecycleEvent.ConfirmSwitch(of(row.text("account")), of(row.text("token")))
            "delete account" -> LifecycleEvent.DeleteAccount(of(row.text("account")), row.int("asked_epoch"))
            "end local" -> LifecycleEvent.EndLocal
            "session ended" -> LifecycleEvent.SessionEnded(of(row.text("token")), word(row.text("verdict")), row.on("saved"))
            "start fresh" -> LifecycleEvent.StartFresh
            "start" -> LifecycleEvent.Start
            "retry pending" -> LifecycleEvent.RetryPending
            "answered" -> LifecycleEvent.Answered(of(row.text("token")), means(row))
            "sign out confirmed" -> LifecycleEvent.SignOutConfirmed(of(row.text("token")), row.textOrNull("verdict")?.let(::word))
            else -> error("no such event: $name")
        }.also { row.done() }

        // Saying it as the file does

        private fun say(scope: DeletionScope) = if (scope == DeletionScope.WholeVault) "whole vault" else "account only"
        private fun say(word: ProofWord) = when (word) {
            is ProofWord.Proof -> "proof ${name(word.account)} ${word.endedMs}"
            ProofWord.CannotSay -> "cannot say"
            ProofWord.No -> "no"
        }

        private fun say(e: EraseExpectation) = "account ${name(e.account)}, item ${name(e.sessionItemToken)}, file ${name(e.sessionFileToken)}, epoch ${e.epoch}"
        private fun List<ID16>.names() = joinToString(" ") { name(it) }

        fun say(step: LifecycleStep): String = when (step) {
            LifecycleStep.Fail -> "fail: unreadable state"
            is LifecycleStep.Sweep -> if (step.isEnding) "sweep, ending" else "sweep"
            is LifecycleStep.EnsureHeld -> "ensure held ${name(step.token)}"
            is LifecycleStep.DeleteInvalidSession ->
                "delete invalid session ${name(step.token)}, epoch ${step.epoch}${if (step.mustBeHeld) ", must be held" else ""}${if (step.mustBeCheck) ", must be the check" else ""}"
            LifecycleStep.ScopePendingDeletes -> "scope pending deletes"
            is LifecycleStep.RecordPendingDelete -> "record pending delete ${name(step.account)}, ${say(step.scope)}${if (step.localErased) ", files erased" else ""}, epoch ${step.epoch ?: "any"}"
            is LifecycleStep.ConfirmLocalErased -> "confirm local erased ${name(step.account)}"
            is LifecycleStep.CheckJoinedKeyNotes -> "check joined key notes ${name(step.account)}"
            is LifecycleStep.RevokeJoinedKey -> "revoke joined key ${name(step.account)}, token ${name(step.token)}"
            is LifecycleStep.WriteSession -> "write session ${name(step.account)} ${name(step.token)}, epoch ${step.epoch}"
            is LifecycleStep.KeepCheck -> "keep check ${name(step.token)}, epoch ${step.epoch}"
            is LifecycleStep.ReleaseCheck -> "release check ${name(step.token)}, epoch ${step.epoch}"
            is LifecycleStep.DropCheck -> "drop check ${name(step.token)}, epoch ${step.epoch}"
            is LifecycleStep.ForgetOthers -> "forget all but ${name(step.account)}, epoch ${step.epoch}"
            is LifecycleStep.KeepPending -> "keep pending ${name(step.token)}"
            is LifecycleStep.ListOrphan -> "list orphan ${name(step.token)}"
            is LifecycleStep.AskStatus -> "ask status ${step.tokens.names()}"
            is LifecycleStep.RecordAnswer -> "record answer ${name(step.token)}, ${say(step.word)}, generation ${step.vaultGeneration}"
            is LifecycleStep.SignOutOnServer -> "sign out on server ${name(step.token)}"
            is LifecycleStep.DropPending -> "drop pending ${name(step.token)}"
            is LifecycleStep.RevalidateErase -> "revalidate erase, ${say(step.expected)}"
            is LifecycleStep.Erase -> "erase${if (step.deletesAccountKey) " with the account key" else ""}, ${say(step.expected)}${if (step.checksItem) "" else ", item not checked"}" +
                if (step.forDeletes.isEmpty()) "" else ", for the deletes of ${step.forDeletes.names()}"
            is LifecycleStep.DeleteEverything -> "delete everything ${name(step.account)}, ${say(step.scope)}"
            is LifecycleStep.ReadStartFreshTokens -> "read start fresh tokens ${name(step.account)}"
        }

        fun say(steps: List<PlannedStep>) = steps.map { "${say(it.step)} | ${if (it.isOwed) "go on" else "abort"}" }
    }

    private fun lifecycle(use: (Row, Ids) -> Unit) = fixtureOfVectors("lifecycle/account-lifecycle.json").let { use(it, Ids(it)) }

    private fun answersAsTheIPhone(ids: Ids, row: Row, asked: MutableSet<String>) {
        val name = row.text("name")
        val state = ids.state(row.row("state"))
        row.each("calls") { call ->
            val question = call.text("ask")
            asked += question
            when (question) {
                "plan" -> {
                    val event = call.row("event")
                    assertEquals(call.texts("steps"), ids.say(AccountLifecycle.plan(state, ids.event(event))), "$name: $event")
                }
                "owed" -> assertEquals(call.texts("steps"), ids.say(AccountLifecycle.owed(state)), "$name: owed")
                "has pending folder erase" -> assertEquals(call.on("is"), AccountLifecycle.hasPendingFolderErase(state), "$name: pending folder erase")
                "has ownerless files" -> assertEquals(call.on("is"), AccountLifecycle.hasOwnerlessFiles(state), "$name: ownerless files")
                "is locally erased" -> assertEquals(call.on("is"), AccountLifecycle.isLocallyErased(ids.of(call.text("account")), ids.record(call.text("record")), state), "$name: locally erased")
                else -> error("no such question: $question")
            }
        }
    }

    /** Those of the iPhone's tests, and states made by chance. */
    @Test fun `each recorded plan`() = lifecycle { file, ids ->
        val asked = HashSet<String>()
        file.every("tests", 105) { answersAsTheIPhone(ids, it, asked) }
        assertEquals(35, file.rows("tests").map { it.text("name") }.toSet().size)
        file.every("walks", 160) { answersAsTheIPhone(ids, it, asked) }
        assertEquals(setOf("plan", "owed", "has pending folder erase", "has ownerless files", "is locally erased"), asked)
    }

    @Test fun `an answer of the server means what it does on the iPhone`() = lifecycle { file, ids ->
        file.every("words", 98) { row ->
            val means = row.row("means")
            assertEquals(ids.means(means), AccountLifecycle.word(ids.reply(row, "reply"), row.on("is_active_check")), "$row")
            means.done()
        }
    }

    private class Refused : Exception()

    /** A phone that only notes what is asked of it. What is named in [fails] fails each time, and its state never changes. */
    private class ScriptedPhone(val ids: Ids, val state: LifecycleState, val fails: String?, val replies: Map<ID16, StatusReply>, val confirmed: Map<ID16, ProofWord>) : LifecycleExecutor {
        val log = ArrayList<String>()

        private suspend fun perform(step: LifecycleStep) {
            log += "do ${ids.say(step)}"
            if (fails == ids.say(step)) throw Refused()
        }

        override fun owes(step: LifecycleStep, error: Exception) { log += "owes ${ids.say(step)}" }

        override suspend fun begin(event: LifecycleEvent): List<PlannedStep> {
            log += "begin"
            return LifecycleRunner.begin(state, event, ::owes, ::perform)
        }

        override suspend fun perform(steps: List<PlannedStep>) {
            log += "local again"
            LifecycleRunner.execute(steps, ::owes, ::perform)
        }

        override suspend fun beginStatusCheck(tokens: List<ID16>): StatusContext {
            log += "begin status check ${tokens.joinToString(" ") { ids.name(it) }}"
            return StatusContext(state.vaultGeneration, state.epoch)
        }

        override suspend fun fetchStatus(token: ID16, context: StatusContext): StatusReply? {
            log += "fetch status ${ids.name(token)}"
            return replies[token]
        }

        override suspend fun finishStatusCheck(token: ID16, reply: StatusReply, context: StatusContext): Boolean {
            log += "finish status check ${ids.name(token)}"
            val word = AccountLifecycle.word(reply, isActiveCheck = state.session?.isInvalid == true && state.checkToken == token)
            return LifecycleRunner.answered(token, word, state, { log += "${if (it) "live" else "not live"} ${ids.name(token)}" }, ::owes, ::perform)
        }

        override suspend fun prepareSignOut(token: ID16): SignOutTicket? {
            log += "prepare sign out ${ids.name(token)}"
            if (fails == "prepare sign out ${ids.name(token)}") throw Refused()
            return if (fails == "no ticket ${ids.name(token)}") null else SignOutTicket(token, state.vaultGeneration)
        }

        override suspend fun signOutOnServer(ticket: SignOutTicket): SignOutConfirmation? {
            log += "sign out on server ${ids.name(ticket.token)}"
            return confirmed[ticket.token]?.let(::SignOutConfirmation)
        }

        override suspend fun finishSignOut(ticket: SignOutTicket, confirmation: SignOutConfirmation?) {
            log += "finish sign out ${ids.name(ticket.token)}"
            if (confirmation == null) return
            log += "not live ${ids.name(ticket.token)}"
            LifecycleRunner.signOutConfirmed(ticket.token, confirmation.word, state, { log += "sign out no longer under way ${ids.name(ticket.token)}" }, ::owes, ::perform)
        }
    }

    /** Nothing here waits. */
    private fun run(work: suspend () -> Unit): Throwable? {
        var result: Result<Unit>? = null
        work.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
        return need(result).exceptionOrNull()
    }

    @Test fun `each recorded run`() = lifecycle { file, ids ->
        file.every("runs", 58) { run ->
            val fails = run.textOrNull("fails")
            val name = "${run.text("name")}, fails: $fails"
            val replies = run.row("replies").let { row -> row.names().associate { ids.of(it) to row.row(it).let { reply -> ids.reply(reply, "is") } } }
            val confirmed = run.row("confirmed").let { row -> row.names().associate { ids.of(it) to ids.word(row.text(it)) } }
            val phone = ScriptedPhone(ids, ids.state(run.row("state")), fails, replies, confirmed)
            val event = ids.event(run.row("event"))
            val error = run { LifecycleRunner.run(event, phone) }
            assertEquals(run.texts("does"), phone.log, name)
            if (run.text("ends") == "done") assertNull(error, name) else assertEquals(Refused::class, error?.let { it::class }, name)
        }
        assertEquals(11, file.rows("runs").count { it.isNull("fails") })
    }

    @Test fun `a token is named by the first half of its hash`() = lifecycle { file, _ ->
        assertEquals(FixedChoices.messagesResetProofSendLimit, file.int("send_limit"))
        file.every("token_ids", 3) { row -> assertEquals(row.textOrNull("id"), ResetProofs.tokenID(row.hex("token"))?.hex) }
    }

    @Test fun `every member of the file is read by one of these tests`() = lifecycle { file, _ ->
        assertEquals(setOf("_note", "ids", "send_limit", "token_ids", "tests", "walks", "runs", "words"), file.names())
    }

    @Test fun `no account and no token reaches a log`() = lifecycle { file, ids ->
        for (row in file.rows("tests")) {
            val state = ids.state(row.row("state"))
            val said = "$state ${state.session} ${state.vault.values} ${state.files} ${AccountLifecycle.plan(state, LifecycleEvent.Start)} ${AccountLifecycle.plan(state, LifecycleEvent.SignOut)}"
            for (id in listOf("a", "b", "t1", "t2", "t3", "t4").map(ids::of)) expect(id.hex !in said && id.uuidString !in said, "a plan says an id")
        }
    }

    private companion object {
        val FACTS = mapOf(
            "session file" to LifecycleFact.SessionFile, "session item" to LifecycleFact.SessionItem, "check" to LifecycleFact.Check, "vault" to LifecycleFact.Vault,
            "pending items" to LifecycleFact.PendingItems, "pending list" to LifecycleFact.PendingList, "pending deletes" to LifecycleFact.PendingDeletes,
            "pending folder erase" to LifecycleFact.PendingFolderErase,
        )
    }
}

private fun Row.every(name: String, count: Int, use: (Row) -> Unit) {
    assertEquals(count, rows(name).size, "how many $name there are")
    each(name, use)
}

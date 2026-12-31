package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesResetProofSendLimit
import com.plainbrowser.core.messagescore.AccountLifecycle
import com.plainbrowser.core.messagescore.DeletionScope
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.EraseExpectation
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.LifecycleEvent
import com.plainbrowser.core.messagescore.LifecycleExecutor
import com.plainbrowser.core.messagescore.LifecycleFact
import com.plainbrowser.core.messagescore.LifecycleRunner
import com.plainbrowser.core.messagescore.LifecycleState
import com.plainbrowser.core.messagescore.LifecycleStep
import com.plainbrowser.core.messagescore.LocalFiles
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.PendingDelete
import com.plainbrowser.core.messagescore.PlannedStep
import com.plainbrowser.core.messagescore.ProofHolder
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.messagescore.SignOutConfirmation
import com.plainbrowser.core.messagescore.SignOutTicket
import com.plainbrowser.core.messagescore.StatusContext
import com.plainbrowser.core.messagescore.StatusReply
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.engine.messages.FolderFacts.Session
import java.io.IOException
import java.util.EnumSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The session, or the vault, is another one than the plan was made for. Nothing was taken away. */
class PlanIsOld : IOException("the plan is old")

/**
 * Carries out what [AccountLifecycle] plans: signing in and out, a change of account, the end of a session, Delete Account, and what each start still owes of them (docs/plan/04, D14;
 * 05, 2.24). There is one in a process.
 *
 * From every state that a death, a full disk or a silent server leaves, a person can go on, sign out, or sign in as another one. Of the one before nothing is shown then.
 *
 * A plan runs whole under [gate], and lets go of it only for a question to the server. Whatever a step destroys is checked once more right before. Nobody waits in the gate for a
 * server, for Block Store or for a person. The one order of all locks of Messages is in docs/decisions.md.
 */
class AccountLife(
    private val custody: KeyCustody, private val folder: AccountFolder, private val notes: OwedNotes, private val unsent: Unsent, private val server: EndedSessions,
    nowMs: () -> ULong,
) {
    /** Who is signed in, for whoever shows it. */
    sealed class Who {
        data object Nobody : Who()
        class Here(val account: ID16, val lease: SessionLease, val isOver: Boolean) : Who()

        /** It cannot be told now, and nothing of anybody is shown. */
        data object NotNow : Who()

        /** The session is damaged for good. Only [signOut] ends this. */
        data object Damaged : Who()

        final override fun toString(): String = javaClass.simpleName
    }

    private val gate = Mutex()
    private val vault = TokenVault(custody, nowMs)

    // Under the gate.
    private var epoch = 0
    private var vaultGeneration = 0
    private val live = HashSet<ID16>()
    private val signingOut = HashSet<ID16>()

    /** Whoever is cancelled while it waits here has done nothing. What has begun goes to its end. */
    private suspend fun <T> turn(work: suspend () -> T): T = gate.withLock { withContext(NonCancellable) { work() } }

    // What a person does

    suspend fun who(): Who = turn {
        val state = state()
        when (val session = folder.facts().session) {
            Session.Damaged -> if (state.isFolderEraseOwed) Who.Nobody else Who.Damaged
            Session.NotNow -> Who.NotNow
            Session.Nobody -> if (LifecycleFact.SessionFile in state.unreadable) Who.NotNow else Who.Nobody
            is Session.Here -> when {
                AccountLifecycle.isLeaving(state) || state.isFolderEraseOwed -> Who.Nobody
                AccountLifecycle.hasPendingFolderErase(state) -> if (state.unreadable.isEmpty()) Who.Nobody else Who.NotNow
                else -> folder.signedIn()?.let { Who.Here(session.account, it, session.isOver) } ?: Who.NotNow
            }
        }
    }

    /** Null: somebody else is signed in, and nothing has changed. [token] stays the caller's. [mayLeave]: the person said yes to signing that one out. */
    suspend fun signIn(person: NewSession, token: Secret, mayLeave: Boolean = false): SessionLease? {
        val call = Call(HeldToken(token.read(Secret::copyOf)), person)
        val (account, id) = person.account to call.token!!.id
        run(if (mayLeave) LifecycleEvent.ConfirmSwitch(account, id) else LifecycleEvent.SignIn(account, id), call)
        return call.lease
    }

    /**
     * When this returns the person is signed out here, whatever is left to do. The server is told by [payOwed], which the caller starts.
     *
     * @throws IOException nothing has gone, and whoever was signed in still is
     */
    suspend fun signOut() {
        Call().use { call -> if (!turn { signOutDamaged(call) }) LifecycleRunner.run(LifecycleEvent.SignOut, call) }
    }

    /** The server has ended the session whose token has the id [token]. */
    suspend fun ended(token: ID16, word: ProofWord, reason: EndReason?) = Call().use { call ->
        val event = turn {
            val session = folder.facts().session as? Session.Here
            if (session?.token != token || session.isOver) return@turn null
            if (reason == EndReason.AccountDeleted) return@turn LifecycleEvent.DeleteAccount(session.account, epoch)
            // The person has signed out, and only the erase is still owed. It needs all that is here to be found again.
            if (AccountLifecycle.isLeaving(state())) return@turn null
            val isSaved = try { folder.ended(folder.signedIn() ?: throw NotNow(), reason); true } catch (_: IOException) { false }
            LifecycleEvent.SessionEnded(token, word, isSaved)
        }
        if (event != null) LifecycleRunner.run(event, call)
    }

    /** At each start, before anything of Messages shows. The part without the server ends first. It throws nothing: what fails is owed. */
    suspend fun start() {
        orOwed { run(LifecycleEvent.Start) }
        orOwed { turn(::tidy) }
        payOwed()
    }

    /** What the server and Block Store have yet to hear of. After each change of who is signed in, at each start, and in the daily job. */
    suspend fun payOwed() {
        orOwed { askWishes() }
        orOwed { run(LifecycleEvent.RetryPending) }
        // After it, for a session that was refused leaves something for the one that is on.
        orOwed { sendLater() }
        orOwed { custody.payCopies() }
    }

    /** The tokens that a Start Fresh of whoever is signed in is sent with. The caller closes them. */
    suspend fun startFreshTokens(): List<Secret> {
        val call = Call()
        try { run(LifecycleEvent.StartFresh, call) } catch (error: Throwable) {
            call.proofs.forEach(Secret::close)
            throw error
        }
        return call.proofs
    }

    // Delete Account

    /**
     * On the disk before anything is sent. It takes nothing away.
     *
     * @throws IOException
     */
    suspend fun wantDeletion() = turn {
        val (account, token) = current() ?: throw PlanIsOld()
        val there = notes.deletions()
        val before = there.wishes.firstOrNull { it.account == account }
        if (before?.token == token || before?.isSent == true && find(before.token)?.use { true } == true) return@turn
        // Whose token is gone nobody can ask any more. It is the same request all the same.
        val request = before?.takeIf { it.isSent }?.request ?: ID16.random()
        notes.write(Deletions(there.debts, there.wishes.filter { it.account != account } + DeletionWish(account, token, request, isSent = false)))
    }

    /** False: it was sent, and nobody can call it back. */
    suspend fun cancelDeletion(): Boolean = turn {
        val there = notes.deletions()
        val account = current()?.first
        val meant = there.wishes.filter { it.account == account }
        if (meant.any { it.isSent }) return@turn false
        if (meant.isNotEmpty()) notes.write(Deletions(there.debts, there.wishes - meant))
        true
    }

    /**
     * Asks the server. After [DeletionAnswer.Deleted] nothing of the account is here. [DeletionAnswer.Unknown]: nothing has gone, and the same is asked again by [payOwed]. The
     * person may go on and sign out meanwhile.
     */
    suspend fun sendDeletion(): DeletionAnswer {
        val wish = turn {
            val there = notes.deletions()
            val account = current()?.first
            val wish = there.wishes.firstOrNull { it.account == account } ?: throw PlanIsOld()
            wish.copy(isSent = true).also { notes.write(Deletions(there.debts, there.wishes - wish + it)) }
        }
        return ask(wish)
    }

    private suspend fun ask(wish: DeletionWish): DeletionAnswer {
        // Without its token nobody can ask, and that is no answer: whether the account is there the person learns by signing in.
        val token = turn { find(wish.token) } ?: return DeletionAnswer.Unknown
        val answer = token.use { server.delete(it.sent(), wish.request) }
        when (answer) {
            DeletionAnswer.Deleted -> deleted(wish.account)
            DeletionAnswer.Refused -> turn { forget(wish) }
            DeletionAnswer.Unknown -> {}
        }
        return answer
    }

    private suspend fun forget(wish: DeletionWish) {
        val there = notes.deletions()
        if (wish in there.wishes) notes.write(Deletions(there.debts, there.wishes - wish))
    }

    /** The server has deleted [account]. Its id is never given to another one, so whoever is signed in with it has nothing left either. */
    private suspend fun deleted(account: ID16) = run(LifecycleEvent.DeleteAccount(account, turn { epoch }))

    private suspend fun askWishes() {
        val (wishes, owed) = turn { notes.deletions().wishes to notes.signOuts().map { it.token } }
        for (wish in wishes) if (wish.isSent) orOwed {
            // The person has signed in since and nobody can ask any more: the account is there, and they see it.
            if (turn { current()?.let { (account, token) -> account == wish.account && token != wish.token && find(wish.token)?.use { true } == null } == true }) turn { forget(wish) }
            // Those of sessions that are signed out go before their token does ([Call.signOutOnServer]).
            else if (wish.token !in owed) { val _ = ask(wish) }
        }
    }

    // What was not sent

    /** With the session of whoever is signed in: what earlier sessions of the same account could not send. */
    private suspend fun sendLater() {
        val (note, token, lease) = turn {
            if ((folder.facts().session as? Session.Here)?.isBanned == true) return@turn null
            val (account, id) = current() ?: return@turn null
            val note = notes.later(account) ?: return@turn null
            // Last what somebody has to close.
            val lease = folder.signedIn() ?: return@turn null
            Triple(note, find(id) ?: return@turn null, lease)
        } ?: return
        val left = when (val answer = token.use { server.send(note, it.sent()) }) {
            NoteAnswer.Sent -> OwedNote(note.account)
            is NoteAnswer.Waits -> answer.left
            is NoteAnswer.Refused -> answer.left
            is NoteAnswer.Banned -> answer.left
            // The session hears of it itself.
            NoteAnswer.Deleted -> return
        }
        turn {
            try { lease.check() } catch (_: StoreRetired) { return@turn }
            notes.sentLater(note, left)
        }
    }

    // What is here. All of it under the gate.

    /** The account and the token of a session that is on. */
    private suspend fun current(): Pair<ID16, ID16>? {
        val session = folder.facts().session as? Session.Here
        return if (session == null || session.isOver || AccountLifecycle.isLeaving(state())) null else session.account to session.token
    }

    private suspend fun state(): LifecycleState {
        val unreadable = EnumSet.noneOf(LifecycleFact::class.java)
        suspend fun <T> read(fact: LifecycleFact, none: T, work: suspend () -> T): T = try { work() } catch (_: IOException) { unreadable += fact; none }

        val items = try { custody.items() } catch (_: IOException) {
            // Locked since the start of the phone: then every folder looks empty as well.
            return LifecycleState(unreadable = EnumSet.allOf(LifecycleFact::class.java), epoch = epoch, vaultGeneration = vaultGeneration)
        }
        val facts = folder.facts()
        val session = facts.session as? Session.Here
        val item = read(LifecycleFact.SessionItem, null) { sessionItem(session) }
        if (facts.session == Session.NotNow || facts.session == Session.Damaged) unreadable += LifecycleFact.SessionFile
        if (facts.isEraseOwed == null) unreadable += LifecycleFact.PendingFolderErase
        return LifecycleState(
            session = session?.let { LifecycleState.Session(it.account, it.token, it.isOver, namesTheItem = item == it.token) },
            sessionItemToken = item,
            checkToken = read(LifecycleFact.Check, null) { vault.check()?.use { it.id } },
            vault = read(LifecycleFact.Vault, emptyMap()) { vault.entries() },
            pendingList = read(LifecycleFact.PendingList, emptyList()) { notes.signOuts().map { it.token } },
            pendingItems = items.mapNotNullTo(HashSet()) { (it as? SecretItem.SignOutToken)?.id },
            liveTokens = live.toSet(),
            pendingDeletes = read(LifecycleFact.PendingDeletes, emptyMap()) { notes.deletions().debts },
            isFolderEraseOwed = facts.isEraseOwed == true,
            files = LocalFiles(
                hasSessionFile = facts.session != Session.Nobody, sessionFileAccount = session?.account, hasStoreFiles = facts.hasOthers == true, areStoreFilesUnreadable = facts.hasOthers == null,
            ),
            unreadable = unreadable, epoch = epoch, vaultGeneration = vaultGeneration,
        )
    }

    /**
     * The token in the session's place. One that the session names, and that never came there, stands for it once it is owed: then a Sign Out is decided, as with any other.
     */
    private suspend fun sessionItem(session: Session.Here?): ID16? {
        val item = custody.token(SecretItem.Session)?.use { it.id }
        val owed = custody.items().mapNotNullTo(HashSet()) { (it as? SecretItem.SignOutToken)?.id }
        return if (session?.isOver == false && session.token in owed) session.token else item
    }

    /** Of deletions that were sent and have no answer: only these can ask again. */
    private suspend fun needed(): Set<ID16> = notes.deletions().wishes.filter { it.isSent }.mapTo(HashSet()) { it.token }

    /** Wherever it is. */
    private suspend fun find(id: ID16): HeldToken? {
        for (item in listOf(SecretItem.Session, SecretItem.SignOutToken(id))) custody.token(item)?.let { if (it.id == id) return it else it.close() }
        return vault.token(id)
    }

    /**
     * A sign-in that was cut short between its session and its token: the vault has the token. Without a token the session is of no use, and the person signs in again. A sign-out that was
     * decided needs neither.
     */
    private suspend fun reconcile() {
        val facts = folder.facts()
        // All that could be kept of a damaged session was, before its erase was owed.
        if (facts.session == Session.Damaged && facts.isEraseOwed == true) return folder.settle()
        val state = state()
        val session = state.session ?: return
        if (session.isInvalid || session.namesTheItem || session.token == null || state.unreadable.isNotEmpty() || AccountLifecycle.hasPendingFolderErase(state)) return
        val lease = folder.signedIn() ?: return
        custody.token(SecretItem.Session)?.use { old -> vault.record(old, ResetProofs.Event.Found(ProofHolder(session.account))) }
        val token = find(session.token!!)
        if (token == null) return folder.ended(lease, reason = null)
        token.use { it.store { secret -> custody.write(SecretItem.Session, secret, lease) } }
    }

    /** What nobody needs any more. */
    private suspend fun tidy() {
        orOwed {
            val state = state()
            if (state.unreadable.isEmpty()) {
                val known = state.vault.keys + state.pendingItems + state.pendingList + listOfNotNull(state.sessionItemToken, state.session?.token, state.checkToken)
                notes.tidy { it in known }
                // A wish that was never sent belongs to the session it was made in.
                val there = notes.deletions()
                val old = there.wishes.filter { !it.isSent && it.token != state.session?.token }
                if (old.isNotEmpty()) notes.write(Deletions(there.debts, there.wishes - old.toSet()))
            }
        }
        orOwed {
            val facts = folder.facts()
            when (facts.session) {
                // Whatever a session's token was, it is held elsewhere by now, or this waits.
                Session.Nobody -> if (custody.token(SecretItem.Session)?.use { true } == null) folder.settle()
                // An erase that is owed is the planner's, which keeps first what has to outlive it.
                is Session.Here -> if (facts.isEraseOwed == false) folder.settle()
                Session.NotNow, Session.Damaged -> {}
            }
        }
    }

    /**
     * False: the session is not damaged, and nothing has happened. Its file is not touched before all that the secrets and the store still say is kept and was read back. Without a
     * token nobody can tell the server: then nothing is owed to it, and what was not sent waits for the next session of the account. It waits for that too when the vault does not say that the
     * token is of the same account as the store: a note never goes with somebody else's token.
     */
    private suspend fun signOutDamaged(call: Call): Boolean {
        if (folder.facts().let { it.session != Session.Damaged || it.isEraseOwed == true }) return false
        vault.sweep(takesSession = true) { ProofHolder() }
        val token = custody.token(SecretItem.Session)?.use { it.id }
        token?.let { vault.ensureHeld(it) }
        val check = vault.check()?.use { it.id }
        check?.let { vault.ensureHeld(it) }
        val note = unsent.take()
        val isOfOne = note != null && token != null && vault.entries()[token]?.account == note.account
        if (note != null && !isOfOne) notes.keepForLater(note)
        if (token != null) call.keepPending(token, note.takeIf { isOfOne }, isBanned = false)
        epoch += 1
        try { folder.signOut(null) } catch (error: IOException) {
            // Begun, it is owed. Else the session is there as before, and the person is told so.
            if (folder.facts().let { it.session != Session.Nobody && it.isEraseOwed != true }) throw error
            logged(error)
        }
        orOwed { if (check != null) vault.releaseCheck() }
        return true
    }

    // Carrying out

    private suspend fun run(event: LifecycleEvent, call: Call = Call()) = call.use { LifecycleRunner.run(event, it) }

    private suspend fun orOwed(work: suspend () -> Unit) {
        try { work() } catch (error: IOException) { logged(error) }
    }

    private fun logged(error: Exception) = WriteFailures.note(WriteSites.accountLife, error)

    /** One event on its way through its plan, and what it brings along. [use] ends outside the gate, for it takes it once more. */
    private inner class Call(val token: HeldToken? = null, val person: NewSession? = null) : LifecycleExecutor {
        var lease: SessionLease? = null
        var proofs = emptyList<Secret>()

        /** The person leaves with this: only then is the session that is on owed to the server. */
        private var isLeaving = false
        private var isNoteKept = false
        private var endReason: EndReason? = null
        private val asked = HashMap<ID16, HeldToken>()
        private var checkAsked: ID16? = null
        private var accountAsked: ID16? = null
        private val tickets = HashMap<ID16, HeldToken?>()

        /** Those of [signingOut] that this one has put there. */
        private val reserved = HashSet<ID16>()

        private fun release(token: ID16) { if (reserved.remove(token)) signingOut -= token }

        suspend fun use(work: suspend (Call) -> Unit) {
            try {
                work(this)
            } finally {
                withContext(NonCancellable) { gate.withLock { signingOut -= reserved } }
                (asked.values + tickets.values + token).forEach { it?.close() }
            }
        }

        override fun owes(step: LifecycleStep, error: Exception) = logged(error)

        override suspend fun begin(event: LifecycleEvent): List<PlannedStep> = turn {
            isLeaving = event == LifecycleEvent.SignOut || event is LifecycleEvent.ConfirmSwitch || event == LifecycleEvent.EndLocal
            orOwed { reconcile() }
            LifecycleRunner.begin(state(), event, ::owes, ::perform)
        }

        override suspend fun perform(steps: List<PlannedStep>) = turn { LifecycleRunner.execute(steps, ::owes, ::perform) }

        // The server

        override suspend fun beginStatusCheck(tokens: List<ID16>): StatusContext = turn {
            for (id in tokens) if (id !in asked) orOwed { find(id)?.let { asked[id] = it } }
            val session = folder.facts().session as? Session.Here
            accountAsked = session?.account
            checkAsked = if (session?.isOver == true) try { vault.check()?.use { it.id } } catch (_: IOException) { null } else null
            StatusContext(vaultGeneration, epoch)
        }

        override suspend fun fetchStatus(token: ID16, context: StatusContext): StatusReply? =
            if (turn { vaultGeneration } == context.vaultGeneration) asked[token]?.let { server.status(it.sent()) } else null

        override suspend fun finishStatusCheck(token: ID16, reply: StatusReply, context: StatusContext): Boolean {
            val isDeleted = reply is StatusReply.SessionInvalid && (reply.isAccountDeleted || reply.reason == EndReason.AccountDeleted)
            // The answer that a deletion of this phone never got. Of a session that is over for another reason only the deletion itself can be asked, and only with this token.
            val wish = if (reply is StatusReply.SessionInvalid) turn { try { notes.deletions().wishes.firstOrNull { it.token == token && it.isSent } } catch (_: IOException) { null } } else null
            if (wish != null) if (isDeleted) deleted(wish.account) else if (try { ask(wish) } catch (_: IOException) { DeletionAnswer.Unknown } == DeletionAnswer.Unknown) return false
            return turn {
                if (vaultGeneration != context.vaultGeneration) return@turn false
                val session = folder.facts().session as? Session.Here
                val check = try { vault.check()?.use { it.id } } catch (_: IOException) { return@turn false }
                val isActiveCheck = token == checkAsked && check == token && epoch == context.epoch && session?.isOver == true && session.account == accountAsked
                endReason = (reply as? StatusReply.SessionInvalid)?.reason
                LifecycleRunner.answered(token, AccountLifecycle.word(reply, isActiveCheck), state(), { if (it) live += token else live -= token }, ::owes, ::perform)
            }
        }

        override suspend fun prepareSignOut(token: ID16): SignOutTicket? = turn {
            if (token in signingOut) return@turn null
            val own = custody.token(SecretItem.SignOutToken(token))
            if (own == null && notes.signOuts().none { it.token == token }) return@turn null
            val held = own ?: find(token)
            signingOut += token
            reserved += token
            // A start asks twice when it finds a session still on.
            tickets.put(token, held)?.close()
            SignOutTicket(token, vaultGeneration)
        }

        override suspend fun signOutOnServer(ticket: SignOutTicket): SignOutConfirmation? {
            // A line without its token: there is nothing left to say.
            val token = tickets[ticket.token] ?: return SignOutConfirmation(null)
            return try {
                val wish = turn { notes.deletions().wishes.firstOrNull { it.token == ticket.token && it.isSent } }
                when (wish?.let { ask(it) }) {
                    DeletionAnswer.Deleted -> SignOutConfirmation(ProofWord.No)
                    // The session is the only one that can ask again.
                    DeletionAnswer.Unknown -> null
                    DeletionAnswer.Refused, null -> if (send(ticket.token, token)) server.signOut(token.sent()) else null
                }
            } catch (error: IOException) {
                logged(error)
                null
            }
        }

        /** What this session had not sent, with its own token. False: it waits, and the session with it. */
        private suspend fun send(id: ID16, token: HeldToken): Boolean {
            val (note, isBanned) = turn { notes.note(id) to notes.signOuts().any { it.token == id && it.isBanned } }
            if (note == null) return true
            val answer = if (isBanned) NoteAnswer.Banned(note) else server.send(note, token.sent())
            turn {
                when (answer) {
                    NoteAnswer.Sent -> notes.drop(id)
                    is NoteAnswer.Waits -> notes.replace(id, answer.left)
                    is NoteAnswer.Refused -> { notes.keepForLater(answer.left); notes.drop(id) }
                    is NoteAnswer.Banned -> {
                        // The route first: from here on the server is asked for nothing but the end of the session.
                        if (!isBanned) notes.write(notes.signOuts().map { if (it.token == id) OwedSignOut(id, isBanned = true) else it })
                        notes.keepForLater(answer.left)
                        notes.drop(id)
                    }
                    NoteAnswer.Deleted -> notes.forget(note.account)
                }
            }
            return answer !is NoteAnswer.Waits
        }

        override suspend fun finishSignOut(ticket: SignOutTicket, confirmation: SignOutConfirmation?) = turn {
            if (confirmation == null) return@turn release(ticket.token)
            live -= ticket.token
            LifecycleRunner.signOutConfirmed(
                ticket.token, confirmation.word.takeIf { vaultGeneration == ticket.vaultGeneration }, state(), { release(ticket.token) }, ::owes, ::perform,
            )
        }

        // The steps, all of them under the gate

        private fun inEpoch(expected: Int) { if (epoch != expected) throw PlanIsOld() }

        private suspend fun holder(): (ID16) -> ProofHolder {
            val session = folder.facts().session as? Session.Here ?: return { ProofHolder() }
            val item = try { custody.token(SecretItem.Session)?.use { it.id } } catch (_: IOException) { null }
            return { id -> ProofHolder(session.account, fileNamesToken = session.token == id, fileNamesSignedIn = session.token == item) }
        }

        private suspend fun debts(change: (MutableMap<ID16, PendingDelete>) -> Unit) {
            val there = notes.deletions()
            val debts = HashMap(there.debts).also(change).filterValues { !it.isComplete }
            // Once it is owed here, nobody has to ask any more.
            val wishes = there.wishes.filter { it.account !in debts }
            if (debts != there.debts || wishes != there.wishes) notes.write(Deletions(debts, wishes))
        }

        private suspend fun perform(step: LifecycleStep) {
            when (step) {
                LifecycleStep.Fail -> throw NotNow()
                is LifecycleStep.Sweep -> {
                    val session = folder.facts().session as? Session.Here
                    vault.sweep(takesSession = step.isEnding || session == null || session.isOver, holder())
                }
                is LifecycleStep.EnsureHeld -> vault.ensureHeld(step.token)
                is LifecycleStep.DeleteInvalidSession -> {
                    inEpoch(step.epoch)
                    if ((folder.facts().session as? Session.Here)?.isOver == false) throw PlanIsOld()
                    if (custody.token(SecretItem.Session)?.use { it.id } != step.token) return
                    if (step.mustBeHeld) vault.ensureHeld(step.token)
                    if (step.mustBeCheck && vault.check()?.use { it.id } != step.token) throw NotKept()
                    custody.delete(SecretItem.Session)
                }
                LifecycleStep.ScopePendingDeletes -> debts { all -> all.replaceAll { _, debt -> debt.copy(scope = DeletionScope.AccountOnly) } }
                is LifecycleStep.RecordPendingDelete -> recordPendingDelete(step)
                is LifecycleStep.ConfirmLocalErased -> {
                    val state = state()
                    debts { all -> all[step.account]?.let { if (AccountLifecycle.isLocallyErased(step.account, it, state)) all[step.account] = it.copy(localErased = true) } }
                }
                // A key that came by a scan goes with the folder's own erase, which comes before this.
                is LifecycleStep.CheckJoinedKeyNotes -> {}
                is LifecycleStep.RevokeJoinedKey -> {
                    val session = folder.facts().session as? Session.Here
                    if (session?.isOver == true && session.account == step.account && session.token == step.token) custody.forgetJoined(step.account)
                }
                is LifecycleStep.WriteSession -> writeSession(step)
                is LifecycleStep.KeepCheck -> {
                    inEpoch(step.epoch)
                    (find(step.token) ?: throw NotKept()).use { vault.keepCheck(it) }
                }
                is LifecycleStep.ReleaseCheck -> {
                    inEpoch(step.epoch)
                    if (vault.check()?.use { it.id } == step.token) vault.releaseCheck()
                }
                is LifecycleStep.DropCheck -> {
                    inEpoch(step.epoch)
                    if (vault.check()?.use { it.id } == step.token) if (isNeeded(step.token)) vault.releaseCheck() else vault.dropCheck()
                }
                is LifecycleStep.ForgetOthers -> {
                    inEpoch(step.epoch)
                    if ((folder.facts().session as? Session.Here)?.let { !it.isOver && it.account == step.account } != true) throw PlanIsOld()
                    forgetOthers(step.account)
                }
                is LifecycleStep.KeepPending -> keepPending(step.token)
                is LifecycleStep.ListOrphan -> {
                    if (isCurrent(step.token)) keepNote(step.token)
                    list(step.token, isBanned = false)
                }
                is LifecycleStep.RecordAnswer -> {
                    if (vaultGeneration != step.vaultGeneration) throw PlanIsOld()
                    if (step.word == ProofWord.No && isNeeded(step.token)) return
                    (tickets[step.token] ?: asked[step.token])?.copy().let { it ?: find(step.token) }?.use { vault.record(it, ResetProofs.Event.Answered(step.word, holder()(step.token))) }
                }
                is LifecycleStep.DropPending -> dropPending(step.token)
                is LifecycleStep.RevalidateErase -> revalidate(step.expected, deletesAccountKey = false, checksItem = true)
                is LifecycleStep.Erase -> erase(step)
                is LifecycleStep.DeleteEverything -> deleteEverything(step)
                is LifecycleStep.ReadStartFreshTokens -> {
                    val tokens = vault.startFresh(step.account)
                    val copies = tokens.map { held -> var copy: Secret? = null; held.use { it.store { secret -> copy = secret.read(Secret::copyOf) } }; copy!! }
                    if (copies.size > FixedChoices.messagesResetProofSendLimit) {
                        copies.forEach { it.close() }
                        throw NotNow()
                    }
                    proofs = copies
                }
                is LifecycleStep.AskStatus, is LifecycleStep.SignOutOnServer -> error("a question to the server")
            }
        }

        private suspend fun isCurrent(token: ID16) = (folder.facts().session as? Session.Here)?.let { session ->
            !session.isOver && (session.token == token || custody.token(SecretItem.Session)?.use { it.id } == token)
        } == true

        private suspend fun isNeeded(token: ID16) = try { token in needed() } catch (_: IOException) { true }

        private suspend fun writeSession(step: LifecycleStep.WriteSession) {
            inEpoch(step.epoch)
            val (token, person) = (token ?: throw PlanIsOld()) to (person ?: throw PlanIsOld())
            val holder = ProofHolder(step.account, fileNamesToken = true, fileNamesSignedIn = true)
            // Here first, so that the session never names a token that is nowhere. After a death in between, [reconcile] puts it in its place.
            val lease = folder.signIn(person, step.token) { vault.record(token, ResetProofs.Event.Found(holder)) }
            epoch += 1
            token.store { custody.write(SecretItem.Session, it, lease) }
            this.lease = lease
            orOwed { vault.release(step.token) }
        }

        private suspend fun recordPendingDelete(step: LifecycleStep.RecordPendingDelete) {
            val session = folder.facts().session as? Session.Here
            if (step.epoch != null && (epoch != step.epoch || session?.account != step.account)) throw PlanIsOld()
            val state = state()
            debts { all ->
                val there = all[step.account]
                all[step.account] = if (there != null) {
                    // What was owed of it stays owed: only what is seen to be gone ends it.
                    there.copy(scope = if (step.scope == DeletionScope.WholeVault) step.scope else there.scope, localErased = there.localErased && step.localErased && step.epoch == null)
                } else {
                    val isErased = step.localErased && step.epoch == null &&
                        (step.scope == DeletionScope.AccountOnly && session != null && !state.isFolderEraseOwed || AccountLifecycle.isLocallyErased(step.account, PendingDelete(step.scope), state))
                    PendingDelete(step.scope, isErased)
                }
            }
        }

        private suspend fun keepPending(token: ID16) {
            val isCurrent = isCurrent(token)
            if (isCurrent && !isLeaving) return
            val isBanned = isCurrent && (folder.facts().session as? Session.Here)?.isBanned == true
            keepPending(token, if (isCurrent) unsent.take() else null, isBanned)
            if (isCurrent) isNoteKept = true
        }

        /** What is in the note is safe before the token is owed, and that before anything goes. */
        suspend fun keepPending(token: ID16, note: OwedNote?, isBanned: Boolean) {
            val held = find(token) ?: throw NotKept()
            held.use {
                if (note != null) if (isBanned) notes.keepForLater(note) else notes.keep(token, note)
                try { it.store { secret -> custody.writeOwed(SecretItem.SignOutToken(token), secret) } } catch (error: IOException) {
                    live += token
                    throw error
                }
                if (custody.token(SecretItem.SignOutToken(token))?.use { it.id } != token) throw NotKept()
            }
            // The token alone says that it is owed. The next start lists it.
            orOwed { list(token, isBanned) }
        }

        private suspend fun keepNote(token: ID16) {
            unsent.take()?.let { notes.keep(token, it) }
            isNoteKept = true
        }

        private suspend fun list(token: ID16, isBanned: Boolean) {
            val there = notes.signOuts()
            val line = there.firstOrNull { it.token == token }
            if (line == null || isBanned && !line.isBanned) notes.write(there.filter { it.token != token } + OwedSignOut(token, isBanned))
        }

        private suspend fun dropPending(token: ID16) {
            try {
                // It is here still when nobody could send it with this token.
                notes.note(token)?.let { notes.keepForLater(it) }
                custody.delete(SecretItem.SignOutToken(token))
                notes.drop(token)
                val there = notes.signOuts()
                if (there.any { it.token == token }) notes.write(there.filter { it.token != token })
                live -= token
                (folder.facts().session as? Session.Here)?.takeIf { !it.isOver }?.let { session -> orOwed { forgetOthers(session.account) } }
            } finally {
                release(token)
            }
        }

        private suspend fun forgetOthers(account: ID16) {
            val needed = needed()
            oweWaiting(needed) { it != account && it != ResetProofs.unknownAccount }
            if (vault.forgetOthers(account, needed)) vaultGeneration += 1
        }

        /**
         * Of a token that waits for its question nobody knows whether the server still takes it for signed in, be it one of a sign-in that was cut short. It is owed before the vault
         * lets it go, so none is forgotten with its session on.
         */
        private suspend fun oweWaiting(needed: Set<ID16>, isMeant: (ID16) -> Boolean) {
            val owed = custody.items().mapNotNullTo(HashSet()) { (it as? SecretItem.SignOutToken)?.id }
            for ((id, kept) in vault.entries().toSortedMap()) {
                if (!kept.isProof && isMeant(kept.account) && id !in owed && id !in needed) keepPending(id, note = null, isBanned = false)
            }
        }

        private suspend fun revalidate(expected: EraseExpectation, deletesAccountKey: Boolean, checksItem: Boolean) {
            inEpoch(expected.epoch)
            val session = when (val there = folder.facts().session) {
                Session.Nobody -> null
                is Session.Here -> there
                Session.NotNow, Session.Damaged -> throw PlanIsOld()
            }
            if (session?.account != expected.account || session?.token != expected.sessionFileToken) throw PlanIsOld()
            val item = if (checksItem) sessionItem(session) else null
            if (item != null && item != expected.sessionItemToken && !(deletesAccountKey && item == expected.sessionFileToken)) throw PlanIsOld()
        }

        private suspend fun erase(step: LifecycleStep.Erase) {
            revalidate(step.expected, step.deletesAccountKey, step.checksItem)
            val facts = folder.facts()
            if (facts.hasOthers == null || facts.isEraseOwed == null) throw NotNow()
            val session = facts.session as? Session.Here
            if (session != null && !step.deletesAccountKey && facts.isEraseOwed == false) {
                if (!session.isOver) keepNamed(session)
                // A session that is over has no token to send it with. The next one of the account does.
                if (isLeaving && !isNoteKept) unsent.take()?.let { notes.keepForLater(it) }
            }
            epoch += 1
            if (session != null && facts.isEraseOwed == false) folder.signOut(folder.signedIn() ?: throw NotNow()) else folder.settle()
            val after = folder.facts()
            if (after.session != Session.Nobody || after.hasOthers != false || after.isEraseOwed != false) throw NotNow()
            if (step.forDeletes.isNotEmpty()) debts { all -> for (account in step.forDeletes) all[account]?.let { all[account] = it.copy(localErased = true) } }
        }

        /** The token that the session names may never have come to its place: then no step before this one has kept it. One that is nowhere holds nobody back. */
        private suspend fun keepNamed(session: Session.Here) {
            if (session.token in custody.items().mapNotNull { (it as? SecretItem.SignOutToken)?.id } || find(session.token)?.use { true } == null) return
            keepPending(session.token, if (isNoteKept) null else unsent.take(), session.isBanned)
            isNoteKept = true
        }

        private suspend fun deleteEverything(step: LifecycleStep.DeleteEverything) {
            val account = (folder.facts().session as? Session.Here)?.account
            val isAll = step.scope == DeletionScope.WholeVault && (account == null || account == step.account)
            if (isAll) vaultGeneration += 1
            var first: IOException? = null
            suspend fun attempt(work: suspend () -> Unit) { try { work() } catch (error: IOException) { first = first ?: error } }
            attempt { custody.forgetKeys(step.account) }
            attempt { notes.forget(step.account) }
            if (isAll) {
                attempt {
                    val needed = needed()
                    oweWaiting(needed) { it != step.account }
                    val _ = vault.forgetAll(needed)
                    if (vault.check()?.use { it.id } in needed) vault.releaseCheck() else vault.dropCheck()
                }
            }
            first?.let { throw it }
            debts { all -> all[step.account]?.let { all[step.account] = it.copy(secretsDeleted = true) } }
        }
    }
}

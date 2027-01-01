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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The session, or the vault, is another one than the plan was made for. Nothing was taken away. */
class PlanIsOld : IOException("the plan is old")

/**
 * What a person has begun, given by [AccountLife] and by nobody else. A sign-in stands until it is taken, until a later one begins or the person taps Sign Out, and until whoever was here is signed
 * out or deleted by what the person does here. A Sign Out stands while the same session is here. It is asked for in the turn that carries out, so whatever the server says to a stale one changes nobody here.
 *
 * [leftDebt]: what this has made void had brought a session, and the server is to end it.
 */
class Standing internal constructor(internal val epoch: Int, internal val leftDebt: Boolean = false) { override fun toString() = "Standing" }

/** What came of a sign-in that [AccountLife] has taken. */
sealed class Taken {
    class In(val lease: SessionLease) : Taken()

    /** Somebody else is signed in here, and is until the person says yes. Yes and no name this one, with the token that the sign-in brought. It is in memory alone. */
    class Asks internal constructor(internal val person: NewSession, internal val token: HeldToken) : Taken()

    final override fun toString(): String = javaClass.simpleName
}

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
    private val custody: KeyCustody, private val folder: AccountFolder, private val notes: OwedNotes, source: Unsent, private val server: EndedSessions, private val traces: AccountTraces = AccountTraces {},
    nowMs: () -> ULong,
) {
    /** Who is signed in, for whoever shows it. */
    sealed class Who {
        data object Nobody : Who()
        class Here internal constructor(val account: ID16, val lease: SessionLease, val isOver: Boolean, internal val session: Session.Here, internal val token: Token) : Who()

        /** The person has left, and something here could not be read yet ([signOut]). Nothing of anybody is shown or sent, and [finishSignOut] tries again. */
        data object Leaving : Who()

        /** It cannot be read now, and that is all: nothing says that anybody has gone. */
        data object NotNow : Who()

        /** An erase is known to be owed, and something here could not be read yet. Nothing of anybody is shown, and [payOwed] tries again. */
        data object Going : Who()

        /** The session is damaged for good. Only [signOut] ends this. */
        data object Damaged : Who()

        final override fun toString(): String = javaClass.simpleName
    }

    /** Whether the token of the session that is here can be read. The token itself has only who opens the session ([opens]). */
    internal sealed class Token {
        data object There : Token()

        /** It is nowhere, and it never comes back. */
        data object Gone : Token()

        /** It cannot be read now, or only the next [start] puts it in its place. */
        data object NotNow : Token()

        final override fun toString(): String = javaClass.simpleName
    }

    /**
     * All that one decision is made from, read in one go: each fact is there, or is known not to be readable. Whoever decides reads none of them a second time, for what one look has shown the
     * next one may miss.
     *
     * @property token only for who opens the session. @property wish the session that its person wanted to leave
     */
    private class Reading(val state: LifecycleState, val facts: FolderFacts, val token: SessionToken?, val wish: ID16?, val isWishKnown: Boolean) {
        /** Nothing that a plan goes by was hidden. A session that is damaged is as well known as it will ever be. */
        val isWhole get() = !state.files.anyUnreadable && state.unreadable.all { it == LifecycleFact.SessionFile && facts.session == Session.Damaged }

        /** Whose end is decided already. What only cannot be read decides nothing. */
        val isEnding get() = AccountLifecycle.isLeaving(state) || facts.isEraseOwed == true

        /**
         * The session that is here and that its person has left. Null: nobody has left, or they are gone already.
         *
         * @throws IOException it cannot be told, which is not "nobody": then nobody signs in, and the server is asked for nothing
         */
        fun wished(): ID16? {
            if (!isWishKnown) throw NotNow()
            return wish?.takeIf { facts.here()?.token == it && !isEnding }
        }

        fun tokenOf(session: Session.Here): Token = when {
            session.isOver -> Token.Gone
            session.token == state.sessionItemToken -> Token.There
            state.unreadable.any { it == LifecycleFact.SessionItem || it == LifecycleFact.Vault || it == LifecycleFact.Check } -> Token.NotNow
            session.token in state.vault || session.token == state.checkToken -> Token.NotNow
            else -> Token.Gone
        }
    }

    /** Whatever keeps it from being read may pass, and nothing is erased before. */
    private val unsent = Unsent { try { source.take() } catch (_: IOException) { throw NotNow() } }
    private val gate = Mutex()
    private val vault = TokenVault(custody, nowMs)

    // Under the gate.
    @Volatile private var epoch = 0
    private var vaultGeneration = 0

    /** Grows whenever somebody has come or gone. A question whether they want to go is none of it. */
    val changes get() = epoch
    private val live = HashSet<ID16>()
    private val signingOut = HashSet<ID16>()

    /** The one sign-in that may still be taken. Its first answer uses it up. */
    private var attempt: Standing? = null

    /** The one question that may still be answered. Its first answer uses it up. */
    private var question: Taken.Asks? = null

    /** The session that was left last ([departs]). */
    private var departed: ID16? = null

    /** The tokens whose session is or was here in this process. Each other one that a sign-in brings is ended at the server. */
    private val adopted = HashSet<ID16>()

    /** Accounts whose deletion somebody here has asked for, and that are deleted: it is on the disk, whatever is left to do. */
    private val deletedHere = HashSet<ID16>()

    /** Of each account that is deleted: whether that is news here ([isNews]). */
    private val news = HashMap<ID16, Boolean>()

    /** Accounts that the server has deleted, whether or not the disk has it. It is never asked for that again. */
    private val deletedThere = HashSet<ID16>()

    /** The deletion of an account is asked for once at a time, so no older answer says anything of a younger question. It is held while the server answers, and whoever has [gate] never waits for it. */
    private val asking = ConcurrentHashMap<ID16, Mutex>()

    private fun asking(account: ID16) = asking.getOrPut(account, ::Mutex)

    /** Tokens whose sessions the server is to end, and that the disk did not take. They go with the process. */
    private val homeless = ArrayDeque<HeldToken>()

    /** [start] has done its part here, and could read all that it needs for that. Else it is to run again. */
    @Volatile var hasStarted = false
        private set

    /** What is known of a remembered Sign Out: the disk may refuse to take it, or to let it go, and in this process it holds all the same. */
    private var leaving: ID16? = null
    private var isLeavingRead = false

    /** Whoever is cancelled while it waits here has done nothing. What has begun goes to its end. */
    private suspend fun <T> turn(work: suspend () -> T): T = gate.withLock { withContext(NonCancellable) { work() } }

    // What a person has begun

    /** The person begins to sign in, before the server is asked. A sign-in that they began before is over, and so is its question. */
    suspend fun begins(): Standing = turn { Standing(epoch, leftDebt = void()).also { attempt = it } }

    /** The person taps Sign Out. Whatever they had begun before is over, also when the Sign Out itself has to wait. */
    suspend fun leaves(): Standing = turn { Standing(epoch, leftDebt = void()) }

    /** Whether the sign-in [begun] may still be taken. */
    suspend fun stands(begun: Standing): Boolean = turn { attempt === begun }

    /** The person says no, or leaves the question. */
    suspend fun drop(asked: Taken.Asks) = turn { if (question === asked) { val _ = void() } }

    /** The server ends what a sign-in had brought that is over: the debt is written in the same turn, so no token is lost between the two. False: there is none. */
    private suspend fun void(): Boolean {
        attempt = null
        val open = question ?: return false
        question = null
        owe(open.token)
        return true
    }

    /**
     * With the write of its token the session of [token] is left, and nobody comes back from that, whatever is refused after it. What was begun before is over then, and only then: what begins later
     * is another person's, or the same one's anew.
     */
    private suspend fun departs(token: ID16) {
        if (departed == token) return
        departed = token
        val _ = void()
    }

    /** It holds nobody back: what the disk refuses is told from memory ([tellHomeless]). [token] is this function's. */
    private suspend fun owe(token: HeldToken) {
        var isKept = false
        try {
            token.store { custody.writeOwed(SecretItem.SignOutToken(token.id), it) }
            // The token alone says that it is owed. The next start lists it.
            orOwed { notes.write(notes.signOuts().filter { it.token != token.id } + OwedSignOut(token.id, isBanned = false)) }
        } catch (error: IOException) {
            logged(error)
            homeless += token
            isKept = true
        } finally {
            if (!isKept) token.close()
        }
    }

    /** Each once. Those that the server does not confirm stay for the next time. */
    private suspend fun tellHomeless() {
        repeat(turn { homeless.size }) {
            val token = turn { homeless.removeFirstOrNull() } ?: return
            var isTold = false
            try { isTold = server.signOut(token.sent()) != null } finally {
                if (isTold) token.close() else withContext(NonCancellable) { turn { homeless += token } }
            }
        }
    }

    // What a person does

    suspend fun who(): Who = turn { whoIn(reading()) }

    /** For the one who opens the session, with the token if it is there. */
    internal suspend fun opens(): Pair<Who, SessionToken?> = turn { reading(wantsToken = true).let { whoIn(it) to it.token } }

    private fun whoIn(now: Reading): Who {
        val (state, facts) = now.state to now.facts
        return when (val session = facts.session) {
            Session.Damaged -> if (facts.isEraseOwed == true) Who.Nobody else Who.Damaged
            Session.NotNow -> if (facts.isEraseOwed == true || state.owesEraseOf(null)) Who.Going else Who.NotNow
            Session.Nobody -> if (LifecycleFact.SessionFile in state.unreadable) Who.NotNow else Who.Nobody
            is Session.Here -> when {
                now.isEnding -> Who.Nobody
                now.wish == session.token -> Who.Leaving
                state.owesEraseOf(session.account) -> if (now.isWhole) Who.Nobody else Who.Going
                // Something may be owed that nobody can see now.
                AccountLifecycle.hasPendingFolderErase(state) -> if (now.isWhole) Who.Nobody else Who.NotNow
                !now.isWishKnown -> Who.NotNow
                else -> session.lease?.let { Who.Here(session.account, it, session.isOver, session, now.tokenOf(session)) } ?: Who.NotNow
            }
        }
    }

    /** A deletion still has to take what lies here. [account] null: nobody can say whose that is, and it goes only while nobody has signed in since. */
    private fun LifecycleState.owesEraseOf(account: ID16?) = pendingDeletes.any { (deleted, debt) ->
        val isWhole = debt.scope == DeletionScope.WholeVault
        if (account == null) isWhole && !debt.localErased else deleted == account && (isWhole || !debt.localErased)
    }

    /**
     * [token] stays the caller's. [mayLeave]: the person has said yes to leaving already.
     *
     * @throws PlanIsOld [begun] stands no more, and nothing has changed
     * @throws IOException nothing has changed
     */
    suspend fun signIn(begun: Standing, person: NewSession, token: Secret, mayLeave: Boolean = false): Taken = adopt(Call(begun, HeldToken(token.read(Secret::copyOf)), person), mayLeave)

    /**
     * The person has said yes: whoever is here is signed out, and the one of the question is signed in.
     *
     * @throws PlanIsOld it was answered before, or somebody has signed in or out since
     * @throws IOException it may be answered again
     */
    suspend fun confirm(asked: Taken.Asks) {
        val token = turn { if (question === asked) asked.token.copy() else throw PlanIsOld() }
        val _ = adopt(Call(token = token, person = asked.person, asked = asked), mayLeave = true)
    }

    private suspend fun adopt(call: Call, mayLeave: Boolean): Taken {
        val (account, token) = call.person!!.account to call.token!!.id
        run(if (mayLeave) LifecycleEvent.ConfirmSwitch(account, token) else LifecycleEvent.SignIn(account, token), call)
        return call.taken ?: throw NotNow()
    }

    /** A sign-in that nobody takes: the server is to end it. When the disk does not take that, the server is told at once. [token] stays the caller's, and this throws nothing. */
    suspend fun disown(token: Secret) {
        // What failed may have come later than the sign-in, and the same answer may come twice.
        turn { HeldToken(token.read(Secret::copyOf)).let { if (it.id in adopted || it.id == question?.token?.id) it.close() else owe(it) } }
        tellHomeless()
    }

    /**
     * When this returns the person is signed out here, whatever is left to do. The server is told by [payOwed], which the caller starts.
     *
     * Or something of theirs cannot be read now, and would be lost: then it is remembered that they left ([Who.Leaving]), and [finishSignOut] does it. Asked again meanwhile, this does nothing.
     *
     * [tapped]: from the moment of the tap ([leaves]), so it is that one who leaves, and nobody who came later. Null: it is now.
     *
     * @throws IOException nothing has gone, and whoever was signed in still is
     */
    suspend fun signOut(tapped: Standing? = null) {
        val standing = tapped ?: leaves()
        if (turn { try { wish() } catch (_: IOException) { null } != null && wished() != null }) return
        val token = turn { try { folder.facts().here()?.token } catch (_: NotNow) { null } }
        try { leave(standing) } catch (error: NotNow) { if (token == null || !turn { remember(token) }) throw error } catch (error: IOException) {
            // Tapped twice, and the first one has done it. Or it was refused after the point where she had left.
            if (who() != Who.Nobody) throw error
        }
    }

    /** Tries a remembered Sign Out once more, only when Plain has come to the front: whoever is there sees that it goes on. It throws nothing. */
    suspend fun finishSignOut() = orOwed { turn { wished()?.let { Standing(epoch) } }?.let { leave(it) } }

    private suspend fun leave(standing: Standing) {
        Call(standing).use { call -> if (!turn { signOutDamaged(call) }) LifecycleRunner.run(LifecycleEvent.SignOut, call) }
        turn(::endWish)
    }

    /** False: the session is another one by now, or nobody can tell. Once the sign-out is decided, nothing has to remember it. */
    private suspend fun remember(token: ID16): Boolean {
        val now = reading()
        if (now.facts.here()?.token != token) return false
        if (now.isEnding) return true.also { departs(token) }
        // She has as good as left.
        if (departed != token) { val _ = void() }
        leaving = token
        isLeavingRead = true
        // If the disk refuses, only this process knows.
        orOwed { notes.writeLeaving(token) }
        orOwed { traces.clear() }
        return true
    }

    /** @throws IOException it cannot be read */
    private suspend fun wish(): ID16? {
        if (!isLeavingRead) {
            leaving = notes.leaving()
            isLeavingRead = true
        }
        return leaving
    }

    /** [Reading.wished]. */
    private suspend fun wished(): ID16? = if (wish() == null) null else reading().wished()

    /** If the disk keeps it, it is about a token that is gone, and so about nobody ([tidyWish]). */
    private suspend fun endWish() {
        leaving = null
        isLeavingRead = true
        orOwed { if (notes.isLeavingThere()) notes.writeLeaving(null) }
    }

    /** One of a session that is gone is about nobody, and goes without a word. So does one that cannot be read, while nobody is signed in. */
    private suspend fun tidyWish() {
        val now = reading()
        when (val session = now.facts.session) {
            // Before the first unlock the folder looks empty.
            Session.Nobody -> if (LifecycleFact.SessionFile !in now.state.unreadable) endWish()
            is Session.Here -> if (now.wish != null && now.wish != session.token) endWish()
            Session.NotNow, Session.Damaged -> {}
        }
    }

    /**
     * The server has refused the token with the id [token], or revoked its stream. The key that a scan brought serves no more, before anybody asks what that means, and it goes: its way back is a
     * new scan, whatever the server says then. Nothing else goes before the server's word. A token of before takes nothing of the session that is here. It throws nothing.
     */
    suspend fun stopJoinedKey(token: ID16) {
        stops(token)
        turn(::settleStop)
    }

    /** The first half, which waits for nobody: from now on the key seals nothing in the session of [token], and no sign-in takes it over. */
    fun stops(token: ID16) = folder.stopJoined(token)

    /** The second half. What fails is tried again by [payOwed]: until then the folder knows of it in this process. */
    private suspend fun settleStop() = orOwed {
        folder.settleStop { account, isWritten ->
            try { custody.forgetJoined(account) } catch (error: IOException) {
                logged(error)
                // With no word of it on the disk the next start would use it.
                if (!isWritten) orOwed { custody.deleteJoined(account) }
            }
        }
    }

    /**
     * The server has ended the session whose token has the id [token]. That its [account] is deleted counts for the account, whoever is signed in by now.
     *
     * @throws IOException it is not written down, and whoever heard of it says it again
     */
    suspend fun ended(token: ID16, word: ProofWord, reason: EndReason?, account: ID16? = null) {
        val (event, standing) = turn {
            stops(token)
            settleStop()
            val session = folder.facts().here()
            // Also when it is over already: this word may be a stronger one, or the first try may have failed halfway.
            val isHere = session?.token == token
            if (reason == EndReason.AccountDeleted) return@turn (account ?: session?.account?.takeIf { isHere })?.let { LifecycleEvent.DeleteAccount(it, epoch) to null }
            if (!isHere) return@turn null
            // The person has signed out, and only the erase is still owed. It needs all that is here to be found again.
            if (AccountLifecycle.isLeaving(state())) return@turn null
            val isSaved = try { folder.ended(folder.signedIn() ?: throw NotNow(), reason); true } catch (_: IOException) { false }
            // The server has said before that nothing is to be kept of it.
            if (session.isOver && isSaved && find(token)?.use { true } == null) return@turn null
            // Between this and the next turn another one may sign in, and none of it is about them.
            LifecycleEvent.SessionEnded(token, word, isSaved) to Standing(epoch)
        } ?: return
        run(event, Call(standing))
        if (event is LifecycleEvent.SessionEnded && !event.isSessionSaved) throw NotKept()
    }

    /** At each start, before anything of Messages shows. The part without the server ends first, and [isLocalDone] runs then, once. It throws nothing: what fails is owed. */
    suspend fun start(isLocalDone: suspend () -> Unit = {}) {
        orOwed { turn(::tidyWish) }
        if (isWaiting()) {
            // A phone that is locked, or a disk that fails, says of nobody that they have left. Only a wish that lies there does.
            orOwed { if (leaving != null || notes.isLeavingThere()) traces.clear() }
            return isLocalDone()
        }
        var isTold = false
        suspend fun tell() { if (!isTold) { isTold = true; isLocalDone() } }
        val call = Call(begun = ::tell)
        orOwed { run(LifecycleEvent.Start, call); hasStarted = call.isStartWhole }
        tell()
        orOwed { turn(::tidy) }
        payOwed()
    }

    /** Puts a token that a sign-in did not get to its place there, and nothing else. It asks no server and throws nothing. */
    suspend fun putBack() = orOwed { turn { val _ = reconcile() } }

    /** What the server and Block Store have yet to hear of. After each change of who is signed in, at each start, and in the daily job. */
    suspend fun payOwed() {
        tellHomeless()
        turn(::settleStop)
        if (isWaiting()) return
        orOwed { askWishes() }
        orOwed { run(LifecycleEvent.RetryPending) }
        // After it, for a session that was refused leaves something for the one that is on.
        orOwed { sendLater() }
        orOwed { custody.payCopies() }
    }

    /** While a Sign Out is remembered, or nobody can say whether one is, the server is asked for nothing. */
    private suspend fun isWaiting() = turn { try { wished() != null } catch (_: IOException) { true } }

    /**
     * The tokens that a Start Fresh of whoever is signed in is sent with. The caller closes them.
     *
     * @throws NotAsked
     * @throws NotNow one of them cannot be read, and it does not go without it
     */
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
     * @return whose
     * @throws IOException
     */
    suspend fun wantDeletion(): ID16 = turn {
        val (account, token) = current() ?: throw PlanIsOld()
        val there = notes.deletions()
        val before = there.wishes.firstOrNull { it.account == account }
        if (before?.token == token || before?.isSent == true && find(before.token)?.use { true } == true) return@turn account
        // Whose token is gone nobody can ask any more. It is the same request all the same.
        val request = before?.takeIf { it.isSent }?.request ?: ID16.random()
        notes.write(Deletions(there.debts, there.wishes.filter { it.account != account } + DeletionWish(account, token, request, isSent = false)))
        account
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
     * Asks the server to delete [account], as [wantDeletion] has written it down. After [DeletionAnswer.Deleted] nothing of the account is here. [DeletionAnswer.Unknown]: nothing has gone, and
     * the same is asked again by [payOwed]. The person may go on and sign out meanwhile. Whoever asks while it is asked for already waits for that, and has the same answer.
     */
    suspend fun sendDeletion(account: ID16): DeletionAnswer = asking(account).withLock {
        val (wish, isRepeated) = turn {
            val there = notes.deletions()
            val wish = there.wishes.firstOrNull { it.account == account } ?: return@turn null
            wish.copy(isSent = true).also { notes.write(Deletions(there.debts, there.wishes - wish + it)) } to wish.isSent
        } ?: return if (isDeletedHere(account)) DeletionAnswer.Deleted else DeletionAnswer.Refused
        ask(wish, isRepeated)
    }

    /** Once more. While somebody else asks it waits for the next payment. */
    private suspend fun askAgain(wish: DeletionWish): DeletionAnswer = asking(wish.account).let { mine ->
        if (!mine.tryLock()) DeletionAnswer.Unknown else try { ask(wish, isRepeated = true) } finally { mine.unlock() }
    }

    private suspend fun ask(wish: DeletionWish, isRepeated: Boolean): DeletionAnswer {
        val answer = if (turn { wish.account in deletedThere }) DeletionAnswer.Deleted else {
            // The wish may have had its answer since. Without its token nobody can ask, and that is no answer: whether the account is there the person learns by signing in.
            val token = turn { if (wish in notes.deletions().wishes) find(wish.token) else null } ?: return DeletionAnswer.Unknown
            token.use { server.delete(it.sent(), wish.account, wish.request, isRepeated) }
        }
        when (answer) {
            // Until it is on the disk it is not done here.
            DeletionAnswer.Deleted -> try { deleted(wish.account) } catch (error: IOException) { logged(error); return DeletionAnswer.Unknown }
            DeletionAnswer.Refused -> turn { forget(wish) }
            DeletionAnswer.Unknown -> {}
        }
        return answer
    }

    /** The deletion that somebody here asked for is done, whichever question brought the word. */
    suspend fun isDeletedHere(account: ID16): Boolean = turn { account in deletedHere }

    /**
     * Whoever holds the phone is to read that [account] was deleted elsewhere: its session is here, and nobody here has sent a wish for that. Whoever has left reads nothing of it, also while
     * their Sign Out still waits. It is decided once, before anything of the deletion is written, for after that nothing says who was here.
     *
     * @throws IOException it cannot be told now
     */
    suspend fun isNews(account: ID16): Boolean = turn { decidesNews(account) }

    private suspend fun decidesNews(account: ID16): Boolean = news.getOrPut(account) {
        if (notes.deletions().wishes.any { it.account == account && it.isSent }) return@getOrPut false
        when (val who = whoIn(reading())) {
            is Who.Here -> who.account == account
            Who.NotNow -> throw NotNow()
            else -> false
        }
    }

    private suspend fun forget(wish: DeletionWish) {
        val there = notes.deletions()
        if (wish in there.wishes) notes.write(Deletions(there.debts, there.wishes - wish))
    }

    /** The server has deleted [account], whatever the person has done since they asked. Its id is never given to another one, so whoever is signed in with it has nothing left either. */
    private suspend fun deleted(account: ID16) = run(LifecycleEvent.DeleteAccount(account, askedEpoch = 0))

    private suspend fun askWishes() {
        val (wishes, owed) = turn { notes.deletions().wishes to notes.signOuts().map { it.token } }
        for (wish in wishes) if (wish.isSent) orOwed {
            // The person has signed in since and nobody can ask any more: the account is there, and they see it.
            if (turn { current()?.let { (account, token) -> account == wish.account && token != wish.token && find(wish.token)?.use { true } == null } == true }) turn { forget(wish) }
            // Those of sessions that are signed out go before their token does ([Call.signOutOnServer]).
            else if (wish.token !in owed) { val _ = askAgain(wish) }
        }
    }

    // What was not sent

    /** With the session of whoever is signed in: what earlier sessions of the same account could not send. */
    private suspend fun sendLater() {
        val (note, token, lease) = turn {
            if (folder.facts().here()?.isBanned == true) return@turn null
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

    /**
     * The account and the token of a session that is on and that nobody is leaving: in its name something may be written down or sent. Null: there is none.
     *
     * @throws NotNow it may be over, or may be one that somebody leaves, and that cannot be read
     */
    private suspend fun current(): Pair<ID16, ID16>? = when (val who = whoIn(reading())) {
        is Who.Here -> if (who.isOver) null else who.account to who.session.token
        Who.NotNow -> throw NotNow()
        Who.Nobody, Who.Leaving, Who.Going, Who.Damaged -> null
    }

    private suspend fun state() = reading().state

    /** [wantsToken]: whoever asks is to have the token itself, and not its id alone. */
    private suspend fun reading(wantsToken: Boolean = false): Reading {
        val unreadable = EnumSet.noneOf(LifecycleFact::class.java)
        suspend fun <T> read(fact: LifecycleFact, none: T, work: suspend () -> T): T = try { work() } catch (_: IOException) { unreadable += fact; none }

        var isWishKnown = true
        val wish = try { wish() } catch (_: IOException) { isWishKnown = false; null }
        val items = try { custody.items() } catch (_: IOException) { null }
        val facts = folder.facts()
        // Locked since the start of the phone: then every folder looks empty as well.
        if (items == null) return Reading(LifecycleState(unreadable = EnumSet.allOf(LifecycleFact::class.java), epoch = epoch, vaultGeneration = vaultGeneration), facts, token = null, wish, isWishKnown)
        val session = facts.session as? Session.Here
        val pendingItems = items.mapNotNullTo(HashSet()) { (it as? SecretItem.SignOutToken)?.id }
        val pendingList = read(LifecycleFact.PendingList, emptyList()) { notes.signOuts().map { it.token } }
        var token: SessionToken? = null
        val item = read(LifecycleFact.SessionItem, null) {
            try {
                sessionItem(session, pendingItems) { if (wantsToken && !session!!.isOver && it.id == session.token) token = it.sent() }
            } catch (error: IOException) {
                // What is listed is owed, whether or not the token itself opens now.
                session?.token?.takeIf { !session.isOver && it in pendingList } ?: throw error
            }
        }
        if (facts.session == Session.NotNow || facts.session == Session.Damaged) unreadable += LifecycleFact.SessionFile
        if (facts.isEraseOwed == null) unreadable += LifecycleFact.PendingFolderErase
        return Reading(LifecycleState(
            session = session?.let { LifecycleState.Session(it.account, it.token, it.isOver, namesTheItem = item == it.token) },
            sessionItemToken = item,
            checkToken = read(LifecycleFact.Check, null) { vault.check()?.use { it.id } },
            vault = vault.entries(items),
            pendingList = pendingList,
            pendingItems = pendingItems,
            liveTokens = live.toSet(),
            pendingDeletes = read(LifecycleFact.PendingDeletes, emptyMap()) { notes.deletions().debts },
            isFolderEraseOwed = facts.isEraseOwed == true,
            files = LocalFiles(
                hasSessionFile = facts.session != Session.Nobody, sessionFileAccount = session?.account, hasStoreFiles = facts.hasOthers == true, areStoreFilesUnreadable = facts.hasOthers == null,
            ),
            unreadable = unreadable, epoch = epoch, vaultGeneration = vaultGeneration,
        ), facts, token, wish, isWishKnown)
    }

    /**
     * The token in the session's place. One that the session names, and that never came there, stands for it once it is owed: then a Sign Out is decided, as with any other.
     */
    private suspend fun sessionItem(session: Session.Here?, owed: Set<ID16>, takes: (HeldToken) -> Unit = {}): ID16? {
        if (session?.isOver == false && session.token in owed) return session.token
        return custody.token(SecretItem.Session)?.use { if (session != null) takes(it); it.id }
    }

    /** Whose tokens are owed, by the secrets alone. */
    private suspend fun owedItems(): Set<ID16> = custody.items().mapNotNullTo(HashSet()) { (it as? SecretItem.SignOutToken)?.id }

    /** Of deletions that were sent and have no answer: only these can ask again. */
    private suspend fun needed(): Set<ID16> = notes.deletions().wishes.filter { it.isSent }.mapTo(HashSet()) { it.token }

    /** Whose session it is or was. Null: this phone does not know. */
    private suspend fun ownerOf(token: ID16): ID16? = try {
        folder.facts().here()?.takeIf { it.token == token }?.account
            ?: vault.entries()[token]?.account?.takeIf { it != ResetProofs.unknownAccount }
    } catch (_: IOException) {
        null
    }

    /** Wherever it is. */
    private suspend fun find(id: ID16): HeldToken? {
        for (item in listOf(SecretItem.Session, SecretItem.SignOutToken(id))) custody.token(item)?.let { if (it.id == id) return it else it.close() }
        return vault.token(id)
    }

    /**
     * A sign-in that was cut short between its session and its token: the vault has the token. Without a token the session is of no use, and the person signs in again. A sign-out that was
     * decided needs neither. What holds after it is given back: [Reading.isWhole] says whether anything was left undone for it could not be read.
     */
    private suspend fun reconcile(): Reading {
        val now = reading()
        // All that could be kept of a damaged session was, before its erase was owed.
        if (now.facts.session == Session.Damaged && now.facts.isEraseOwed == true) { folder.settle(); return reading() }
        val session = now.state.session ?: return now
        if (!now.isWhole || session.isInvalid || session.namesTheItem || session.token == null || AccountLifecycle.hasPendingFolderErase(now.state)) return now
        val lease = folder.signedIn() ?: throw NotNow()
        custody.token(SecretItem.Session)?.use { old -> vault.record(old, ResetProofs.Event.Found(ProofHolder(session.account))) }
        val token = find(session.token!!)
        if (token == null) folder.ended(lease, reason = null) else token.use { it.store { secret -> custody.write(SecretItem.Session, secret, lease) } }
        return reading()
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
        call.check()
        if (folder.facts().let { it.session != Session.Damaged || it.isEraseOwed == true }) return false
        vault.sweep(takesSession = true) { ProofHolder() }
        val token = custody.token(SecretItem.Session)?.use { it.id }
        token?.let { vault.ensureHeld(it) }
        val check = vault.check()?.use { it.id }
        check?.let { vault.ensureHeld(it) }
        val note = unsent.take()
        val isOfOne = note != null && token != null && vault.entries()[token]?.account == note.account
        if (note != null && !isOfOne) notes.keepForLater(note)
        suspend fun goes() { epoch += 1; val _ = void() }
        if (token != null) call.keepPending(token, note.takeIf { isOfOne }, isBanned = false, ::goes) else goes()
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
    private inner class Call(
        private val standing: Standing? = null, val token: HeldToken? = null, val person: NewSession? = null, private val asked: Taken.Asks? = null, private val begun: suspend () -> Unit = {},
    ) : LifecycleExecutor {
        var taken: Taken? = null

        /** Nothing that a start goes by was hidden from it, and it has left out no step. */
        val isStartWhole get() = couldRead && !hasLeftOut
        private var couldRead = false
        private var hasLeftOut = false
        var proofs = emptyList<Secret>()

        /** The person leaves with this: only then is the session that is on owed to the server. */
        private var isLeaving = false

        private var isNoteKept = false
        private var endReason: EndReason? = null
        private val statuses = HashMap<ID16, HeldToken>()
        private var checkAsked: ID16? = null
        private var accountAsked: ID16? = null

        /** Nobody could tell whose session is here, so nobody can tell what an answer means for it. */
        private var isBlind = false
        private val tickets = HashMap<ID16, HeldToken?>()

        /** Those of [signingOut] that this one has put there. */
        private val reserved = HashSet<ID16>()

        private fun release(token: ID16) { if (reserved.remove(token)) signingOut -= token }

        suspend fun use(work: suspend (Call) -> Unit) {
            try {
                work(this)
            } finally {
                // Whoever is cancelled gives back what it has taken all the same.
                try { withContext(NonCancellable) { turn { signingOut -= reserved } } } finally { (statuses.values + tickets.values + token).forEach { it?.close() } }
            }
        }

        /** What the person began holds still: for a sign-in, that nothing has made it void, and for a Sign Out, that the same person is here. Whoever carries out asks this in the same turn. */
        fun check() {
            if (if (asked != null) question !== asked else if (person != null) attempt !== standing else standing != null && epoch != standing.epoch) throw PlanIsOld()
        }

        override fun owes(step: LifecycleStep, error: Exception) {
            hasLeftOut = true
            logged(error)
        }

        override suspend fun begin(event: LifecycleEvent): List<PlannedStep> = turn {
            check()
            if (event is LifecycleEvent.DeleteAccount) deletedThere += event.account
            if ((person != null || event == LifecycleEvent.StartFresh) && wished() != null) throw NotNow()
            isLeaving = event == LifecycleEvent.SignOut || event is LifecycleEvent.ConfirmSwitch || event == LifecycleEvent.EndLocal
            var now: Reading? = null
            orOwed { now = reconcile() }
            // A deletion that the server has confirmed takes the session that is here now, if it is of that account.
            val planned = if (event is LifecycleEvent.DeleteAccount) event.copy(askedEpoch = epoch) else event
            // Its last answers bring another event.
            if (event == LifecycleEvent.Start) couldRead = now?.isWhole == true
            val state = now?.state ?: state()
            LifecycleRunner.begin(state, planned, ::owes, ::perform).also { if (event is LifecycleEvent.SignIn && taken == null) asks() }
        }.also { begun() }

        /** Somebody else is here. What the sign-in brought waits for the person's yes, and is owed to the server with the standing of it. */
        private fun asks() {
            attempt = null
            question = Taken.Asks(person!!, token!!.copy()).also { taken = it }
        }

        override suspend fun perform(steps: List<PlannedStep>) = turn { LifecycleRunner.execute(steps, ::owes, ::perform) }

        // The server

        override suspend fun beginStatusCheck(tokens: List<ID16>): StatusContext = turn {
            for (id in tokens) if (id !in statuses) orOwed { find(id)?.let { statuses[id] = it } }
            val session = try { folder.facts().here() } catch (_: NotNow) { null.also { isBlind = true } }
            accountAsked = session?.account
            checkAsked = if (session?.isOver == true) try { vault.check()?.use { it.id } } catch (_: IOException) { null } else null
            StatusContext(vaultGeneration, epoch)
        }

        override suspend fun fetchStatus(token: ID16, context: StatusContext): StatusReply? =
            if (!isBlind && turn { vaultGeneration } == context.vaultGeneration) statuses[token]?.let { server.status(it.sent(), turn { ownerOf(token) }) } else null

        override suspend fun finishStatusCheck(token: ID16, reply: StatusReply, context: StatusContext): Boolean {
            val isDeleted = reply is StatusReply.SessionInvalid && (reply.isAccountDeleted || reply.reason == EndReason.AccountDeleted)
            // The answer that a deletion of this phone never got. Of a session that is over for another reason only the deletion itself can be asked, and only with this token.
            val wish = if (reply is StatusReply.SessionInvalid) turn { try { notes.deletions().wishes.firstOrNull { it.token == token && it.isSent } } catch (_: IOException) { null } } else null
            if (wish != null) if (isDeleted) deleted(wish.account) else if (try { askAgain(wish) } catch (_: IOException) { DeletionAnswer.Unknown } == DeletionAnswer.Unknown) return false
            return turn {
                if (vaultGeneration != context.vaultGeneration) return@turn false
                val (session, check) = try { folder.facts().here() to vault.check()?.use { it.id } } catch (_: IOException) { return@turn false }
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
                when (wish?.let { askAgain(it) }) {
                    DeletionAnswer.Deleted -> SignOutConfirmation(ProofWord.No)
                    // The session is the only one that can ask again.
                    DeletionAnswer.Unknown -> null
                    DeletionAnswer.Refused, null -> if (send(ticket.token, token)) server.signOut(token.sent(), turn { ownerOf(ticket.token) }) else null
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
                // It may have gone while the server was asked, with the account that it is of, and no answer brings it back.
                val there = notes.note(id)
                suspend fun passOn(left: OwedNote) = there?.let { notes.keepForLater(it.without(note, left)); notes.drop(id) }
                when (answer) {
                    NoteAnswer.Sent -> there?.without(note, OwedNote(note.account))?.let { if (it.isEmpty) notes.drop(id) else notes.replace(id, it) }
                    is NoteAnswer.Waits -> there?.let { notes.replace(id, it.without(note, answer.left)) }
                    is NoteAnswer.Refused -> passOn(answer.left)
                    is NoteAnswer.Banned -> {
                        // The route first: from here on the server is asked for nothing but the end of the session.
                        if (!isBanned) notes.write(notes.signOuts().map { if (it.token == id) OwedSignOut(id, isBanned = true) else it })
                        passOn(answer.left)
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
            val session = folder.facts().here() ?: return { ProofHolder() }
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
                    val session = folder.facts().here()
                    vault.sweep(takesSession = step.isEnding || session == null || session.isOver, holder())
                }
                is LifecycleStep.EnsureHeld -> vault.ensureHeld(step.token)
                is LifecycleStep.DeleteInvalidSession -> {
                    inEpoch(step.epoch)
                    if (folder.facts().here()?.isOver == false) throw PlanIsOld()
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
                    val session = folder.facts().here()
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
                    if (folder.facts().here()?.let { !it.isOver && it.account == step.account } != true) throw PlanIsOld()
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
                    (tickets[step.token] ?: statuses[step.token])?.copy().let { it ?: find(step.token) }?.use { vault.record(it, ResetProofs.Event.Answered(step.word, holder()(step.token))) }
                }
                is LifecycleStep.DropPending -> dropPending(step.token)
                is LifecycleStep.RevalidateErase -> revalidate(step.expected, deletesAccountKey = false, checksItem = true)
                is LifecycleStep.Erase -> erase(step)
                is LifecycleStep.DeleteEverything -> deleteEverything(step)
                is LifecycleStep.ReadStartFreshTokens -> {
                    val tokens = vault.startFresh(step.account)
                    try {
                        if (tokens.size > FixedChoices.messagesResetProofSendLimit) throw NotAsked()
                        // Whoever asked closes them, also when this fails.
                        for (held in tokens) held.store { secret -> proofs += secret.read(Secret::copyOf) }
                    } finally {
                        tokens.forEach { it.close() }
                    }
                }
                is LifecycleStep.AskStatus, is LifecycleStep.SignOutOnServer -> error("a question to the server")
            }
        }

        private suspend fun isCurrent(token: ID16) = folder.facts().here()?.let { session ->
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
            departed = null
            adopted += token.id
            // Used up. A sign-in is one turn from its [check] to here, and one that failed before this may be answered again.
            if (asked != null) { question = null; asked.token.close() } else attempt = null
            token.store { custody.write(SecretItem.Session, it, lease) }
            taken = Taken.In(lease)
            orOwed { vault.release(step.token) }
        }

        private suspend fun recordPendingDelete(step: LifecycleStep.RecordPendingDelete) {
            val session = folder.facts().here()
            if (step.epoch != null && (epoch != step.epoch || session?.account != step.account)) throw PlanIsOld()
            val state = state()
            val isOwn = notes.deletions().wishes.any { it.account == step.account && it.isSent }
            val _ = decidesNews(step.account)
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
            if (isOwn) deletedHere += step.account
            // Whoever is here goes by what a person did here, and that is on the disk now: what was begun before it is over. What the server says by itself ends nothing.
            if (isOwn && session?.account == step.account) { val _ = void() }
        }

        private suspend fun keepPending(token: ID16) {
            val session = folder.facts().here()
            val isCurrent = isCurrent(token)
            if (isCurrent && !isLeaving) return
            val isBanned = isCurrent && session?.isBanned == true
            keepPending(token, if (isCurrent) unsent.take() else null, isBanned) { if (isCurrent) goes(session) }
            if (isCurrent) isNoteKept = true
        }

        /** The person leaves with the session that is here. A sign-in that takes its place ends itself what was begun ([writeSession]). */
        private suspend fun goes(session: Session.Here?) { if (isLeaving && person == null && session != null) departs(session.token) }

        /** What is in the note is safe before the token is owed, and that before anything goes. [goes]: the token is on the disk. */
        suspend fun keepPending(token: ID16, note: OwedNote?, isBanned: Boolean, goes: suspend () -> Unit) {
            val held = find(token) ?: throw NotKept()
            held.use {
                if (note != null) if (isBanned) notes.keepForLater(note) else notes.keep(token, note)
                try { it.store { secret -> custody.writeOwed(SecretItem.SignOutToken(token), secret) } } catch (error: IOException) {
                    live += token
                    throw error
                }
                goes()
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
                orOwed { folder.facts().here()?.takeIf { !it.isOver }?.let { forgetOthers(it.account, done = token) } }
            } finally {
                release(token)
            }
        }

        /** [done]: this one has its answer. */
        private suspend fun forgetOthers(account: ID16, done: ID16? = null) {
            val needed = needed()
            oweWaiting(needed + setOfNotNull(done)) { it != account && it != ResetProofs.unknownAccount }
            // One whose sign-out is owed stays until that is done: its name alone says whose it was, and the server may say to it that the account is deleted.
            val owed = custody.items().mapNotNull { (it as? SecretItem.SignOutToken)?.id }
            if (vault.forgetOthers(account, needed + owed)) vaultGeneration += 1
        }

        /**
         * Of a token that waits for its question nobody knows whether the server still takes it for signed in, be it one of a sign-in that was cut short. It is owed before the vault
         * lets it go, so none is forgotten with its session on.
         */
        private suspend fun oweWaiting(needed: Set<ID16>, isMeant: (ID16) -> Boolean) {
            val owed = custody.items().mapNotNullTo(HashSet()) { (it as? SecretItem.SignOutToken)?.id }
            for ((id, kept) in vault.entries().toSortedMap()) {
                if (!kept.isProof && isMeant(kept.account) && id !in owed && id !in needed) keepPending(id, note = null, isBanned = false) {}
            }
        }

        private suspend fun revalidate(expected: EraseExpectation, deletesAccountKey: Boolean, checksItem: Boolean) {
            inEpoch(expected.epoch)
            val facts = folder.facts()
            val session = facts.here()
            if (facts.session == Session.Damaged) throw PlanIsOld()
            if (session?.account != expected.account || session?.token != expected.sessionFileToken) throw PlanIsOld()
            val item = if (checksItem) sessionItem(session, owedItems()) else null
            if (item != null && item != expected.sessionItemToken && !(deletesAccountKey && item == expected.sessionFileToken)) throw PlanIsOld()
        }

        private suspend fun erase(step: LifecycleStep.Erase) {
            val facts = folder.facts()
            if (facts.hasOthers == null || facts.isEraseOwed == null) throw NotNow()
            revalidate(step.expected, step.deletesAccountKey, step.checksItem)
            val session = facts.here()
            if (session != null && !step.deletesAccountKey && facts.isEraseOwed == false) {
                if (!session.isOver) keepNamed(session)
                // A session that is over has no token to send it with. The next one of the account does.
                if (isLeaving && !isNoteKept) unsent.take()?.let { notes.keepForLater(it) }
            }
            epoch += 1
            // Without a token nothing was owed before this.
            goes(session)
            if (session != null && facts.isEraseOwed == false) folder.signOut(folder.signedIn() ?: throw NotNow()) else folder.settle()
            val after = folder.facts()
            if (after.session != Session.Nobody || after.hasOthers != false || after.isEraseOwed != false) throw NotNow()
            if (step.forDeletes.isNotEmpty()) debts { all -> for (account in step.forDeletes) all[account]?.let { all[account] = it.copy(localErased = true) } }
        }

        /** The token that the session names may never have come to its place: then no step before this one has kept it. One that is nowhere holds nobody back. */
        private suspend fun keepNamed(session: Session.Here) {
            if (session.token in custody.items().mapNotNull { (it as? SecretItem.SignOutToken)?.id } || find(session.token)?.use { true } == null) return
            keepPending(session.token, if (isNoteKept) null else unsent.take(), session.isBanned) { goes(session) }
            isNoteKept = true
        }

        private suspend fun deleteEverything(step: LifecycleStep.DeleteEverything) {
            val account = folder.facts().here()?.account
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

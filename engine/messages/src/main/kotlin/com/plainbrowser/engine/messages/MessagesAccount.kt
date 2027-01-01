package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What came of a sign-in that the server said yes to. */
sealed class SignInResult {
    data object Done : SignInResult()

    /** Somebody else is signed in here, and is until the person says yes ([MessagesAccount.confirm]). */
    class AsksToSwitch(val switch: PendingSwitch) : SignInResult()

    /** The person has signed out or in since they asked. It is not taken, and the server ends its session. */
    data object TooLate : SignInResult()

    final override fun toString(): String = javaClass.simpleName
}

/** A sign-in that waits for the person's yes. */
class PendingSwitch internal constructor(internal val asked: Taken.Asks) { override fun toString() = "PendingSwitch" }

/**
 * Who is signed in on this phone, for the interface: one thing at a time changes it, and nothing of the session before runs meanwhile ([LiveMessages.change]). What the server has yet to hear of
 * goes behind, and nobody waits for it.
 */
class MessagesAccount(private val process: CoroutineScope, private val live: LiveMessages, private val life: AccountLife) : MessagesBackend {
    override fun events(): Flow<MessagesEvent> = live.events()

    /** Once, when the process begins. Who is signed in shows before the server is asked for anything. */
    suspend fun start() = withContext(NonCancellable) {
        life.start { live.start() }
        live.refresh()
    }

    override suspend fun setActive(isActive: Boolean) = withContext(NonCancellable) {
        live.setActive(isActive)
        if (isActive) { val _ = process.launch { comeBack() } }
    }

    /** What could not be read may be readable now, and a Sign Out that waited goes on: only here, where the person sees it. */
    private suspend fun comeBack() {
        val who = life.who()
        if (who == Who.Leaving) live.change { life.finishSignOut() }
        if (!life.hasStarted) life.start { live.refresh() } else if (who == Who.Leaving || who == Who.NotNow || who == Who.Going || who is Who.Here && who.token == AccountLife.Token.NotNow) life.payOwed()
        live.refresh()
    }

    /** The daily job too. Afterwards somebody may be signed in no more: their account is deleted, or their session is over. */
    suspend fun payOwed() {
        life.payOwed()
        live.refresh()
    }

    private fun payBehind() { val _ = process.launch { payOwed() } }

    /** Whoever asked may be gone, and the person has left all the same. */
    override suspend fun signOut() = withContext(NonCancellable) {
        val tapped = life.leaves()
        if (tapped.leftDebt) payBehind()
        try { live.change { life.signOut(tapped) } } finally { payBehind() }
    }

    // Signing in

    /** Before the server is asked. Its answer is adopted only while this still stands ([Standing]). A question that is still open is about the sign-in before, and goes. */
    suspend fun beginSignIn(): Standing = withContext(NonCancellable) { life.begins().also { if (it.leftDebt) payBehind() } }

    /**
     * The server has signed [person] in with [token], which is this function's from now on: it is closed on every way out.
     *
     * @throws IOException nothing has changed, and the server ends the new session
     */
    suspend fun signIn(begun: Standing, person: NewSession, token: Secret): SignInResult = withContext(NonCancellable) { token.use { take(begun, person, it) } }

    private suspend fun take(begun: Standing, person: NewSession, token: Secret): SignInResult {
        val taken = try {
            if (!life.stands(begun)) throw PlanIsOld()
            live.change { life.signIn(begun, person, token) }
        } catch (error: Throwable) {
            life.disown(token)
            payBehind()
            if (error is PlanIsOld) return SignInResult.TooLate
            throw error
        }
        if (taken is Taken.Asks) return SignInResult.AsksToSwitch(PendingSwitch(taken))
        payBehind()
        return SignInResult.Done
    }

    /**
     * The person said yes. Whoever was here is signed out, as by Sign Out.
     *
     * @throws PlanIsOld it was answered before, or somebody has signed in or out since
     * @throws IOException it may be answered again
     */
    suspend fun confirm(switch: PendingSwitch) = withContext(NonCancellable) {
        try { live.change { life.confirm(switch.asked) } } finally { payBehind() }
    }

    /** The person said no, or left the question. */
    suspend fun cancel(switch: PendingSwitch) = withContext(NonCancellable) {
        life.drop(switch.asked)
        payBehind()
    }

    // Delete Account

    /**
     * [DeletionAnswer.Deleted]: nothing of the account is here. Else nothing has changed.
     *
     * @throws IOException it was not asked for
     */
    suspend fun deleteAccount(): DeletionAnswer = withContext(NonCancellable) {
        val account = life.wantDeletion()
        val said = life.sendDeletion(account)
        // What another question was told meanwhile is written with this.
        live.refresh()
        val answer = if (life.isDeletedHere(account)) DeletionAnswer.Deleted else said
        if (answer == DeletionAnswer.Deleted) payBehind()
        answer
    }
}

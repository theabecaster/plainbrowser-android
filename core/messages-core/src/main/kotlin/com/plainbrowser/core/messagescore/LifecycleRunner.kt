package com.plainbrowser.core.messagescore

import kotlin.coroutines.cancellation.CancellationException

/** For which vault and which session a question was asked. An answer that comes when either has changed is not used. */
data class StatusContext(val vaultGeneration: Int, val epoch: Int)

data class SignOutTicket(val token: ID16, val vaultGeneration: Int) {
    override fun toString() = "SignOutTicket"
}

/** The server has ended the session. [word] null: nothing of it is to be noted. */
data class SignOutConfirmation(val word: ProofWord?)

/**
 * What carries the plans out. Every local part runs whole under one gate, first come first served. [fetchStatus] and [signOutOnServer] ask the
 * server and hold no gate.
 */
interface LifecycleExecutor {
    /** Reads the state, plans [event] and does the steps before the first question to the server. Gives back the rest. */
    suspend fun begin(event: LifecycleEvent): List<PlannedStep>
    suspend fun perform(steps: List<PlannedStep>)
    suspend fun beginStatusCheck(tokens: List<ID16>): StatusContext

    /** Null: no answer. */
    suspend fun fetchStatus(token: ID16, context: StatusContext): StatusReply?

    /** Whether the token turned out to be live, and is owed now. */
    suspend fun finishStatusCheck(token: ID16, reply: StatusReply, context: StatusContext): Boolean

    /** Null: somebody else is at it, or it is owed no more. */
    suspend fun prepareSignOut(token: ID16): SignOutTicket?

    /** Null: not confirmed, so it waits. */
    suspend fun signOutOnServer(ticket: SignOutTicket): SignOutConfirmation?
    suspend fun finishSignOut(ticket: SignOutTicket, confirmation: SignOutConfirmation?)

    /** [step] failed and is done at a later start. */
    fun owes(step: LifecycleStep, error: Exception)
}

object LifecycleRunner {
    suspend fun run(event: LifecycleEvent, on: LifecycleExecutor) {
        val rest = ArrayDeque(on.begin(event))
        while (rest.isNotEmpty()) {
            val planned = rest.removeFirst()
            when (val step = planned.step) {
                is LifecycleStep.AskStatus -> {
                    val context = on.beginStatusCheck(step.tokens)
                    var isAnyLive = false
                    for (token in step.tokens) {
                        val reply = on.fetchStatus(token, context) ?: continue
                        if (on.finishStatusCheck(token, reply, context)) isAnyLive = true
                    }
                    if (event == LifecycleEvent.Start && isAnyLive) attempt({}) { run(LifecycleEvent.RetryPending, on) }
                }
                is LifecycleStep.SignOutOnServer -> {
                    var ticket: SignOutTicket? = null
                    attempt({ if (planned.isOwed) on.owes(step, it) else throw it }) { ticket = on.prepareSignOut(step.token) }
                    ticket?.let { on.finishSignOut(it, on.signOutOnServer(it)) }
                }
                else -> {
                    val local = arrayListOf(planned)
                    while (rest.isNotEmpty() && !rest.first().step.asksServer) local += rest.removeFirst()
                    on.perform(local)
                }
            }
        }
    }

    /** The steps of one local part. The first that fails and may not be owed ends it. */
    suspend fun execute(steps: List<PlannedStep>, owes: (LifecycleStep, Exception) -> Unit, perform: suspend (LifecycleStep) -> Unit) {
        for (planned in steps) attempt({ if (planned.isOwed) owes(planned.step, it) else throw it }) { perform(planned.step) }
    }

    /** For [LifecycleExecutor.begin]. */
    suspend fun begin(state: LifecycleState, event: LifecycleEvent, owes: (LifecycleStep, Exception) -> Unit, perform: suspend (LifecycleStep) -> Unit): List<PlannedStep> {
        val steps = AccountLifecycle.plan(state, event)
        val local = steps.takeWhile { !it.step.asksServer }
        execute(local, owes, perform)
        return steps.drop(local.size)
    }

    /** For [LifecycleExecutor.finishStatusCheck]. [note] says whether the token is live. */
    suspend fun answered(
        token: ID16, word: StatusWord, state: LifecycleState, note: (isLive: Boolean) -> Unit, owes: (LifecycleStep, Exception) -> Unit, perform: suspend (LifecycleStep) -> Unit,
    ): Boolean {
        val steps = AccountLifecycle.plan(state, LifecycleEvent.Answered(token, word))
        val isNewlyLive = word == StatusWord.Live && steps.isNotEmpty()
        if (word != StatusWord.Live || isNewlyLive) note(isNewlyLive)
        attempt({ owes(LifecycleStep.AskStatus(listOf(token)), it) }) { execute(steps, owes, perform) }
        return isNewlyLive
    }

    /** For [LifecycleExecutor.finishSignOut] of one that is confirmed. [stops]: it is no longer under way, and still owed. */
    suspend fun signOutConfirmed(
        token: ID16, word: ProofWord?, state: LifecycleState, stops: () -> Unit, owes: (LifecycleStep, Exception) -> Unit, perform: suspend (LifecycleStep) -> Unit,
    ) = attempt({
        stops()
        owes(LifecycleStep.SignOutOnServer(token), it)
    }) { execute(AccountLifecycle.plan(state, LifecycleEvent.SignOutConfirmed(token, word)), owes, perform) }

    /** Whoever is cancelled is no failed step. */
    private suspend fun attempt(failed: (Exception) -> Unit, work: suspend () -> Unit) {
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failed(error)
        }
    }
}

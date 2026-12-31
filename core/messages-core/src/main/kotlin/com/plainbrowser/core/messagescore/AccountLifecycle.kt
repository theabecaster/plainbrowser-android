package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesResetProofSendLimit
import com.plainbrowser.core.messagescore.LifecycleFact.Check
import com.plainbrowser.core.messagescore.LifecycleFact.PendingDeletes
import com.plainbrowser.core.messagescore.LifecycleFact.PendingFolderErase
import com.plainbrowser.core.messagescore.LifecycleFact.PendingItems
import com.plainbrowser.core.messagescore.LifecycleFact.PendingList
import com.plainbrowser.core.messagescore.LifecycleFact.SessionFile
import com.plainbrowser.core.messagescore.LifecycleFact.SessionItem
import com.plainbrowser.core.messagescore.LifecycleFact.Vault

// Signing in and out, a change of account, Delete Account and what each start still owes of them (the iPhone's AccountLifecycle.swift, line for
// line). Pure: from what the phone holds and what happened follow ordered steps, each with what its failure means.

/** Something the planner has to know. One that could not be read is never taken for one that is not there. */
enum class LifecycleFact { SessionFile, SessionItem, Check, Vault, PendingItems, PendingList, PendingDeletes, PendingFolderErase }

enum class DeletionScope {
    /** Nobody has signed in since: the device's secrets, the check and every kept token go as well. */
    WholeVault,

    /** Somebody has: only the keys and the tokens of the deleted account go. */
    AccountOnly,
}

/** Why the server ended a session. */
enum class EndReason(val wireName: String) { Replaced("device_replaced"), Removed("device_removed"), AccountDeleted("account_deleted") }

/** What Delete Account still owes. The record goes when both halves are done. */
data class PendingDelete(val scope: DeletionScope, val localErased: Boolean = false, val secretsDeleted: Boolean = false) {
    val isComplete get() = localErased && secretsDeleted
}

/** What lies in the folder of Messages. */
data class LocalFiles(
    val hasSessionFile: Boolean = false,
    /** Whom it names, when it can be read. */
    val sessionFileAccount: ID16? = null,
    val hasStoreFiles: Boolean = false,
    val hasProfilePhoto: Boolean = false,
    /** It could not be told whether they are there. */
    val areStoreFilesUnreadable: Boolean = false,
    val isProfilePhotoUnreadable: Boolean = false,
) {
    val anyPresent get() = hasSessionFile || hasStoreFiles || hasProfilePhoto
    val anyUnreadable get() = areStoreFilesUnreadable || isProfilePhotoUnreadable
    override fun toString() = "LocalFiles"
}

/** What an erase must still find, or it takes nothing away: else a sign-in that came in between would lose its session. */
data class EraseExpectation(val account: ID16? = null, val sessionItemToken: ID16? = null, val sessionFileToken: ID16? = null, val epoch: Int = 0) {
    override fun toString() = "EraseExpectation"
}

/** All that is planned from, read in one go. */
class LifecycleState(
    val session: Session? = null,
    /** The token among the secrets, by its id. So is every token here. */
    val sessionItemToken: ID16? = null,
    /** That of an ended session, with which each start asks whether the account was deleted since. */
    val checkToken: ID16? = null,
    val vault: Map<ID16, KeptProof> = emptyMap(),
    /** Owed sign-outs, as the list on the disk names them. */
    val pendingList: List<ID16> = emptyList(),
    /** Owed sign-outs whose token is there. */
    val pendingItems: Set<ID16> = emptySet(),
    /** Those the server last called live, and signed-out ones that could not be written down as owed. */
    val liveTokens: Set<ID16> = emptySet(),
    val pendingDeletes: Map<ID16, PendingDelete> = emptyMap(),
    /** An erase of the folder was begun and has not ended. */
    val isFolderEraseOwed: Boolean = false,
    val files: LocalFiles = LocalFiles(),
    val unreadable: Set<LifecycleFact> = emptySet(),
    val epoch: Int = 0,
    val vaultGeneration: Int = 0,
) {
    /** What the session file says. [namesTheItem]: its token is the one among the secrets. */
    data class Session(val account: ID16, val token: ID16? = null, val isInvalid: Boolean = false, val namesTheItem: Boolean = false) {
        override fun toString() = "Session"
    }

    override fun toString() = "LifecycleState"
}

/** What the server said of a token (`GET /v1/account/status`). */
sealed class StatusWord {
    data object Live : StatusWord()
    data object AccountDeleted : StatusWord()

    /** Ended without a reason, and no proof. */
    data object Expired : StatusWord()
    data class Ended(val word: ProofWord, val reason: EndReason? = null) : StatusWord()

    final override fun toString(): String = javaClass.simpleName
}

/** Its answer as it came. */
sealed class StatusReply {
    data object Live : StatusReply()
    data class SessionInvalid(val isAccountDeleted: Boolean, val isBareNo: Boolean, val word: ProofWord, val reason: EndReason? = null) : StatusReply()

    final override fun toString(): String = javaClass.simpleName
}

sealed class LifecycleEvent {
    data class SignIn(val account: ID16, val token: ID16) : LifecycleEvent()
    data object SignOut : LifecycleEvent()

    /** The person said yes to another account than the one on this phone. */
    data class ConfirmSwitch(val to: ID16, val token: ID16) : LifecycleEvent()

    /** The server has deleted the account. [askedEpoch]: when that was asked for. */
    data class DeleteAccount(val account: ID16, val askedEpoch: Int) : LifecycleEvent()

    /** Erased here, with nothing owed to the server. */
    data object EndLocal : LifecycleEvent()
    data class SessionEnded(val token: ID16, val word: ProofWord, val isSessionSaved: Boolean) : LifecycleEvent()
    data object StartFresh : LifecycleEvent()
    data object Start : LifecycleEvent()
    data object RetryPending : LifecycleEvent()
    data class Answered(val token: ID16, val word: StatusWord) : LifecycleEvent()

    /** [word] null: nothing is to be noted. */
    data class SignOutConfirmed(val token: ID16, val word: ProofWord?) : LifecycleEvent()

    final override fun toString(): String = javaClass.simpleName
}

sealed class LifecycleStep {
    /** Something could not be read, so nothing is taken away. */
    data object Fail : LifecycleStep()

    /** Every token that lies outside the vault goes in. [isEnding]: that of a live session too. */
    data class Sweep(val isEnding: Boolean) : LifecycleStep()
    data class EnsureHeld(val token: ID16) : LifecycleStep()
    data class DeleteInvalidSession(val token: ID16, val epoch: Int, val mustBeHeld: Boolean, val mustBeCheck: Boolean = false) : LifecycleStep()

    /** Before somebody signs in: from then on a deletion that is still owed takes only its own account's things. */
    data object ScopePendingDeletes : LifecycleStep()

    /** [epoch] null: whoever is signed in now is not meant. */
    data class RecordPendingDelete(val account: ID16, val scope: DeletionScope, val localErased: Boolean, val epoch: Int?) : LifecycleStep()
    data class ConfirmLocalErased(val account: ID16) : LifecycleStep()

    /** A key of [account] that came by a scan and was to go has gone. */
    data class CheckJoinedKeyNotes(val account: ID16) : LifecycleStep()
    data class RevokeJoinedKey(val account: ID16, val token: ID16) : LifecycleStep()
    data class WriteSession(val account: ID16, val token: ID16, val epoch: Int) : LifecycleStep()
    data class KeepCheck(val token: ID16, val epoch: Int) : LifecycleStep()

    /** The check goes, for the vault has its token. */
    data class ReleaseCheck(val token: ID16, val epoch: Int) : LifecycleStep()

    /** The check goes, for there is nothing left to ask. */
    data class DropCheck(val token: ID16, val epoch: Int) : LifecycleStep()
    data class ForgetOthers(val account: ID16, val epoch: Int) : LifecycleStep()

    /** The one commit of a Sign Out: the token first, then its line in the list. */
    data class KeepPending(val token: ID16) : LifecycleStep()
    data class ListOrphan(val token: ID16) : LifecycleStep()
    class AskStatus(tokens: List<ID16>) : LifecycleStep() { val tokens: List<ID16> = java.util.List.copyOf(tokens) }
    data class RecordAnswer(val token: ID16, val word: ProofWord, val vaultGeneration: Int) : LifecycleStep()
    data class SignOutOnServer(val token: ID16) : LifecycleStep()
    data class DropPending(val token: ID16) : LifecycleStep()
    data class RevalidateErase(val expected: EraseExpectation) : LifecycleStep()

    /** [checksItem] false: the token among the secrets was compared before the commit, and is not read again. */
    class Erase(val deletesAccountKey: Boolean, val expected: EraseExpectation, val checksItem: Boolean = true, forDeletes: List<ID16> = emptyList()) : LifecycleStep() {
        val forDeletes: List<ID16> = java.util.List.copyOf(forDeletes)
    }

    data class DeleteEverything(val account: ID16, val scope: DeletionScope) : LifecycleStep()
    data class ReadStartFreshTokens(val account: ID16) : LifecycleStep()

    /** Whoever carries it out holds no gate. */
    val asksServer get() = this is AskStatus || this is SignOutOnServer

    final override fun toString(): String = javaClass.simpleName
}

/** [isOwed]: when it fails the plan goes on, and the next start plans it again from what it finds. Else the plan ends here, and nothing was destroyed yet. */
data class PlannedStep(val step: LifecycleStep, val isOwed: Boolean)

object AccountLifecycle {
    /** [isActiveCheck]: it was asked with the check of the session that ended here. */
    fun word(reply: StatusReply, isActiveCheck: Boolean): StatusWord = when (reply) {
        StatusReply.Live -> StatusWord.Live
        is StatusReply.SessionInvalid -> when {
            reply.isAccountDeleted || reply.reason == EndReason.AccountDeleted -> if (isActiveCheck) StatusWord.AccountDeleted else StatusWord.Ended(ProofWord.No)
            reply.isBareNo && reply.word == ProofWord.No -> if (isActiveCheck) StatusWord.Expired else StatusWord.Ended(ProofWord.No)
            else -> StatusWord.Ended(reply.word, reply.reason)
        }
    }

    // What the state says

    private infix fun LifecycleState.knows(facts: List<LifecycleFact>) = facts.none { it in unreadable }
    private infix fun LifecycleState.knows(fact: LifecycleFact) = fact !in unreadable

    fun isCurrentSession(token: ID16, state: LifecycleState): Boolean {
        val session = state.session?.takeIf { !it.isInvalid } ?: return false
        if (state knows SessionItem && state.sessionItemToken != null) return token == state.sessionItemToken
        return token == session.token
    }

    /** Asks the files, and never the record alone. */
    fun isLocallyErased(account: ID16, record: PendingDelete, state: LifecycleState): Boolean {
        // Whoever signed in since owns what lies there now.
        if (record.scope == DeletionScope.AccountOnly && record.localErased) return true
        if (!(state knows SessionFile) || state.files.anyUnreadable) return false
        val owners = listOfNotNull(state.session?.account, state.files.sessionFileAccount)
        if (account in owners) return false
        return owners.isNotEmpty() || !state.files.anyPresent
    }

    /** There are files, and it is certain that no session file says whose. */
    fun hasOwnerlessFiles(state: LifecycleState): Boolean =
        state.session == null && state knows SessionFile && !state.files.hasSessionFile && state.files.sessionFileAccount == null && !state.files.anyUnreadable && state.files.anyPresent

    /** A Sign Out was decided, and what is left of the session here is nobody's any more. */
    fun isLeaving(state: LifecycleState): Boolean = state.interruptedSignOut() != null

    /** Something has to go before anybody opens or enrolls here, or it cannot be told. */
    fun hasPendingFolderErase(state: LifecycleState): Boolean {
        if (!(state knows listOf(SessionFile, PendingDeletes, PendingFolderErase)) || state.files.anyUnreadable) return true
        return state.isFolderEraseOwed || hasOwnerlessFiles(state) || state.unerasedDeletes().isNotEmpty()
    }

    private fun LifecycleState.unerasedDeletes() = pendingDeletes.filter { (account, record) -> !isLocallyErased(account, record, this) }.keys.sorted()

    private fun LifecycleState.effectiveScope(account: ID16, declared: DeletionScope) =
        if (declared == DeletionScope.WholeVault && (session == null || session.account == account)) DeletionScope.WholeVault else DeletionScope.AccountOnly

    private fun LifecycleState.isWipingVault() = this knows listOf(PendingDeletes, SessionFile) && pendingDeletes.any { (account, record) ->
        effectiveScope(account, record.scope) == DeletionScope.WholeVault && (!record.secretsDeleted || !isLocallyErased(account, record, this))
    }

    private fun LifecycleState.needsSweep() =
        this knows listOf(SessionFile, SessionItem) && session?.isInvalid != false && sessionItemToken != null && sessionItemToken !in vault ||
            this knows Check && checkToken != null && checkToken !in vault ||
            this knows PendingItems && pendingItems.any { it !in vault }

    private fun LifecycleState.liveUnlisted(listed: Set<ID16>) = liveTokens.filter { it in vault && !isCurrentSession(it, this) && it !in listed }.sorted()

    /** The session that a Sign Out has decided to end, while its files are still there. */
    private fun LifecycleState.interruptedSignOut(): ID16? {
        val token = sessionItemToken
        if (session == null || token == null || !(this knows listOf(SessionFile, SessionItem))) return null
        return token.takeIf { this knows PendingList && it in pendingList || this knows PendingItems && it in pendingItems }
    }

    private fun LifecycleState.expectation() =
        EraseExpectation(session?.account, sessionItemToken.takeIf { this knows SessionItem }, session?.token, epoch)

    /** What [owed] and the questions of a start both go by. */
    private class Owing(state: LifecycleState) {
        val isWipingVault = state.isWipingVault()
        val filesAreUnreadable = state.files.anyUnreadable
        val isSessionBeingDeleted = state knows PendingDeletes && state.session?.let { session ->
            state.pendingDeletes[session.account]?.let { !isLocallyErased(session.account, it, state) }
        } == true
        val interrupted = state.interruptedSignOut()
        val isFolderEraseOwed = state knows PendingFolderErase && (state.isFolderEraseOwed || hasOwnerlessFiles(state))
        val isFolderEraseUnknown = !(state knows PendingFolderErase) || filesAreUnreadable
        val listed: Set<ID16> = if (state knows PendingList) state.pendingList.toSet() else emptySet()
        val orphans: List<ID16> = if (state knows listOf(PendingList, PendingItems)) (state.pendingItems - listed).sorted() else emptyList()
        val liveUnlisted: List<ID16> = if (state knows listOf(SessionFile, Vault, PendingList, PendingItems, SessionItem)) state.liveUnlisted(listed + orphans) else emptyList()
    }

    private class Steps {
        val all = ArrayList<PlannedStep>()

        fun must(step: LifecycleStep) { all += PlannedStep(step, isOwed = false) }
        fun owe(step: LifecycleStep) { all += PlannedStep(step, isOwed = true) }

        /** All tokens into the vault, and both that an erase would destroy are there. */
        fun protect(state: LifecycleState) {
            must(LifecycleStep.Sweep(isEnding = true))
            state.sessionItemToken?.let { must(LifecycleStep.EnsureHeld(it)) }
            state.checkToken?.takeIf { it != state.sessionItemToken }?.let { must(LifecycleStep.EnsureHeld(it)) }
        }
    }

    private inline fun steps(add: Steps.() -> Unit): List<PlannedStep> = Steps().apply(add).all
    private val fails = steps { must(LifecycleStep.Fail) }

    // The plans

    /**
     * What a start has to do for what was begun before, from what the phone holds alone. A step that needs something which cannot be read now is
     * left out, and the others are not. Only the erase of an interrupted Sign Out holds back the rest: the server hears of it when nothing of it is
     * left here.
     */
    fun owed(state: LifecycleState): List<PlannedStep> = steps {
        val owing = Owing(state)
        val item = state.sessionItemToken
        var epoch = state.epoch
        val erasesInterrupted = owing.interrupted != null && !owing.isWipingVault && !owing.isSessionBeingDeleted && state knows listOf(Vault, Check) && !owing.filesAreUnreadable
        val interrupted = owing.interrupted?.takeIf { !owing.isWipingVault && !owing.isSessionBeingDeleted }
        val mayBeSigningOut = !owing.isWipingVault && !owing.isSessionBeingDeleted && interrupted == null && state.session != null && state knows SessionItem && item != null &&
            !(state knows listOf(PendingList, PendingItems))
        val unerased = if (state knows listOf(PendingDeletes, SessionFile) && !owing.filesAreUnreadable) state.unerasedDeletes() else emptyList()
        val erasesFolder = state knows listOf(SessionFile, SessionItem) && !owing.filesAreUnreadable && !owing.isSessionBeingDeleted && !erasesInterrupted && unerased.isEmpty() &&
            owing.isFolderEraseOwed && (item == null || state knows listOf(Vault, Check))

        if (erasesInterrupted || erasesFolder) {
            val erase = LifecycleStep.Erase(deletesAccountKey = false, state.expectation())
            if (item != null) {
                protect(state)
                must(erase)
            } else {
                if (state knows Vault && state.needsSweep()) owe(LifecycleStep.Sweep(isEnding = false))
                owe(erase)
            }
            epoch++
        } else {
            if (!owing.isWipingVault && state knows Vault && state.needsSweep()) owe(LifecycleStep.Sweep(isEnding = false))
            if (!owing.isWipingVault && !owing.isSessionBeingDeleted && interrupted == null && !mayBeSigningOut && !owing.isFolderEraseOwed && !owing.isFolderEraseUnknown &&
                state knows listOf(SessionFile, SessionItem) && state.session?.isInvalid != false && item != null
            ) {
                val isTheEndedOne = state.session?.isInvalid == true && (state.session.token == null || state.session.token == item)
                if (!isTheEndedOne) {
                    owe(LifecycleStep.DeleteInvalidSession(item, epoch, mustBeHeld = true))
                } else if (state knows listOf(Check, Vault)) {
                    if (state.checkToken != item) owe(LifecycleStep.KeepCheck(item, epoch))
                    owe(LifecycleStep.DeleteInvalidSession(item, epoch, mustBeHeld = true, mustBeCheck = true))
                }
            }
        }

        if (state knows PendingDeletes) {
            if (unerased.isNotEmpty()) {
                owe(LifecycleStep.Erase(deletesAccountKey = true, state.expectation(), forDeletes = unerased))
                epoch++
            }
            for ((account, record) in state.pendingDeletes.toSortedMap()) {
                if (state knows SessionFile && !owing.filesAreUnreadable && !record.localErased && isLocallyErased(account, record, state)) owe(LifecycleStep.ConfirmLocalErased(account))
                if (record.secretsDeleted || !(state knows SessionFile) && record.scope == DeletionScope.WholeVault) continue
                owe(LifecycleStep.DeleteEverything(account, state.effectiveScope(account, record.scope)))
            }
        }

        if (!owing.isWipingVault && state knows listOf(SessionFile, Check) && state.checkToken != null && (state.session?.isInvalid != true || erasesInterrupted || erasesFolder)) {
            owe(LifecycleStep.ReleaseCheck(state.checkToken, epoch))
        }
        owing.orphans.forEach { owe(LifecycleStep.ListOrphan(it)) }
        // Before others' tokens are forgotten: for one of these the vault has the only copy.
        owing.liveUnlisted.forEach { owe(LifecycleStep.KeepPending(it)) }
        val session = state.session
        if (!owing.isWipingVault && !owing.isSessionBeingDeleted && interrupted == null && state.isSettled(owing) && session != null &&
            state.vault.values.any { it.account != session.account && it.account != ResetProofs.unknownAccount }
        ) {
            owe(LifecycleStep.ForgetOthers(session.account, epoch))
        }

        val pending = when {
            state knows PendingList -> state.pendingList + owing.orphans + owing.liveUnlisted
            state knows PendingItems -> state.pendingItems.sorted()
            else -> emptyList()
        }
        for (token in pending.distinct()) if (token != interrupted || erasesInterrupted) owe(LifecycleStep.SignOutOnServer(token))
    }

    /** It is certain who is signed in, and nothing is owed to the folder. */
    private fun LifecycleState.isSettled(owing: Owing) = !owing.isFolderEraseOwed && !owing.isFolderEraseUnknown &&
        this knows listOf(SessionFile, SessionItem, Vault, PendingList, PendingItems) && session != null && !session.isInvalid && session.namesTheItem

    fun plan(state: LifecycleState, event: LifecycleEvent): List<PlannedStep> = when (event) {
        is LifecycleEvent.SignIn -> {
            val old = state.session
            val isBeingDeleted = state knows PendingDeletes && old != null && state.pendingDeletes[old.account]?.let { !isLocallyErased(old.account, it, state) } == true
            when {
                !(state knows SessionFile) || state.files.anyUnreadable -> fails
                // What belongs to somebody else goes only when the person says so.
                old != null && old.account != event.account && !(state knows PendingFolderErase && state.isFolderEraseOwed) && !isBeingDeleted -> emptyList()
                else -> adoption(state, event.account, event.token, erasesOld = false)
            }
        }
        is LifecycleEvent.ConfirmSwitch -> adoption(state, event.to, event.token, erasesOld = state.session != null && state.session.account != event.to)
        LifecycleEvent.SignOut -> signOut(state)
        LifecycleEvent.EndLocal -> if (!(state knows listOf(SessionFile, SessionItem, Check, Vault)) || state.files.anyUnreadable) fails else steps {
            protect(state)
            must(LifecycleStep.Erase(deletesAccountKey = false, state.expectation()))
            state.checkToken?.let { owe(LifecycleStep.ReleaseCheck(it, state.epoch + 1)) }
        }
        is LifecycleEvent.SessionEnded -> if (!(state knows listOf(SessionFile, SessionItem, Check, Vault))) fails else steps {
            owe(LifecycleStep.Sweep(isEnding = false))
            val keep = LifecycleStep.KeepCheck(event.token, state.epoch)
            if (event.isSessionSaved) must(keep) else owe(keep)
            must(LifecycleStep.RecordAnswer(event.token, event.word, state.vaultGeneration))
            if (event.isSessionSaved) owe(LifecycleStep.DeleteInvalidSession(event.token, state.epoch, mustBeHeld = false, mustBeCheck = true))
        }
        is LifecycleEvent.DeleteAccount -> deleteAccount(state, event)
        LifecycleEvent.StartFresh -> startFresh(state)
        LifecycleEvent.Start -> start(state)
        LifecycleEvent.RetryPending -> retryPending(state)
        is LifecycleEvent.Answered -> answered(state, event.token, event.word)
        is LifecycleEvent.SignOutConfirmed -> signOutConfirmed(state, event.token, event.word)
    }

    private fun signOut(state: LifecycleState): List<PlannedStep> {
        if (!(state knows listOf(SessionFile, SessionItem, Check, Vault, PendingList, PendingItems)) || state.files.anyUnreadable) return fails
        return steps {
            protect(state)
            val expected = state.expectation()
            must(LifecycleStep.RevalidateErase(expected))
            val live = state.sessionItemToken.takeIf { state.session?.isInvalid == false }
            live?.let { must(LifecycleStep.KeepPending(it)) }
            // Once it is owed, Sign Out is decided.
            all += PlannedStep(LifecycleStep.Erase(deletesAccountKey = false, expected, checksItem = false), isOwed = live != null)
            state.checkToken?.let { owe(LifecycleStep.ReleaseCheck(it, state.epoch + 1)) }
        }
    }

    private fun deleteAccount(state: LifecycleState, event: LifecycleEvent.DeleteAccount): List<PlannedStep> {
        val account = event.account
        if (!(state knows listOf(PendingDeletes, SessionFile)) || state.files.anyUnreadable) return fails
        if (state.epoch == event.askedEpoch && state.session?.account == account) return deleteCurrent(state, account)
        // The session it was asked in is over. Whoever is signed in now keeps everything, and only the deleted account's things go.
        val wasOwed = state.pendingDeletes[account]?.localErased == false
        val hasNewOwner = state.session != null && !(state knows PendingFolderErase && state.isFolderEraseOwed)
        val isErased = !wasOwed && (hasNewOwner || isLocallyErased(account, PendingDelete(DeletionScope.AccountOnly), state))
        return steps {
            must(LifecycleStep.RecordPendingDelete(account, DeletionScope.AccountOnly, isErased, epoch = null))
            owe(LifecycleStep.DeleteEverything(account, DeletionScope.AccountOnly))
        }
    }

    private fun deleteCurrent(state: LifecycleState, account: ID16) = steps {
        must(LifecycleStep.RecordPendingDelete(account, DeletionScope.WholeVault, localErased = false, state.epoch))
        owe(LifecycleStep.Erase(deletesAccountKey = true, state.expectation(), forDeletes = listOf(account)))
        owe(LifecycleStep.DeleteEverything(account, DeletionScope.WholeVault))
    }

    private fun startFresh(state: LifecycleState): List<PlannedStep> {
        val account = state.session?.takeIf { !it.isInvalid }?.account ?: return emptyList()
        if (!(state knows Vault)) return fails
        val proofs = state.vault.values.count { it.isProof && it.account == account }
        val toAsk = state.vault.filterValues { !it.isProof && (it.account == account || it.account == ResetProofs.unknownAccount) }.keys.sorted()
        return steps {
            if (proofs + toAsk.size > FixedChoices.messagesResetProofSendLimit && toAsk.isNotEmpty()) owe(LifecycleStep.AskStatus(toAsk))
            must(LifecycleStep.ReadStartFreshTokens(account))
        }
    }

    private fun start(state: LifecycleState): List<PlannedStep> {
        val owed = owed(state)
        val owing = Owing(state)
        if (owing.isWipingVault) return owed
        val item = state.sessionItemToken
        val erasesInterrupted = owing.interrupted != null && state knows listOf(Vault, Check) && !owing.filesAreUnreadable
        val erasesFolder = state knows listOf(SessionFile, SessionItem) && !owing.filesAreUnreadable && !erasesInterrupted && owing.isFolderEraseOwed && (item == null || state knows listOf(Vault, Check))
        // Those the server hears of anyway. One that is listed without its token only leaves the list, so it is asked about.
        val signingOut = when {
            !(state knows PendingList) -> if (state knows PendingItems) state.pendingItems else emptySet()
            !(state knows PendingItems) -> owing.listed
            else -> owing.listed.intersect(state.pendingItems) + owing.orphans + owing.liveUnlisted
        } - setOfNotNull(owing.interrupted.takeIf { !erasesInterrupted })
        val signedIn = state.session?.account.takeIf { owing.interrupted == null && state.isSettled(owing) }
        val kept = if (!(state knows Vault)) emptyMap() else state.vault.filter { (token, entry) ->
            token !in signingOut && (signedIn == null || entry.account == signedIn || entry.account == ResetProofs.unknownAccount)
        }
        val extra = LinkedHashSet<ID16>()
        if (state knows listOf(SessionFile, SessionItem) && (state.session?.isInvalid != false || erasesInterrupted || erasesFolder)) item?.let { extra += it }
        if (state knows Check) state.checkToken?.let { extra += it }
        val (proofs, toAsk) = kept.entries.partition { it.value.isProof }
        val ask = toAsk.map { it.key }.sorted() + (extra - kept.keys - signingOut).sorted() + proofs.map { it.key }.sorted()
        return if (ask.isEmpty()) owed else owed + PlannedStep(LifecycleStep.AskStatus(ask), isOwed = true)
    }

    private fun retryPending(state: LifecycleState): List<PlannedStep> {
        val owing = Owing(state)
        val pending = when {
            state knows PendingList -> state.pendingList + owing.orphans
            state knows PendingItems -> state.pendingItems.sorted()
            else -> emptyList()
        }
        if (pending.isEmpty()) return emptyList()
        return steps {
            must(LifecycleStep.Sweep(isEnding = false))
            owing.orphans.forEach { owe(LifecycleStep.ListOrphan(it)) }
            pending.distinct().forEach { owe(LifecycleStep.SignOutOnServer(it)) }
        }
    }

    private fun answered(state: LifecycleState, token: ID16, word: StatusWord): List<PlannedStep> {
        if (word == StatusWord.Live) {
            if (!(state knows listOf(SessionFile, Vault, PendingItems, SessionItem)) || token !in state.vault || isCurrentSession(token, state)) return emptyList()
            val knowsList = state knows PendingList
            return when {
                knowsList && token in state.pendingList -> emptyList()
                token in state.pendingItems -> if (knowsList) steps { owe(LifecycleStep.ListOrphan(token)) } else emptyList()
                else -> steps { owe(LifecycleStep.KeepPending(token)) }
            }
        }
        val session = state.session?.takeIf { it.isInvalid }
        if (session != null && !(state knows Check)) return emptyList()
        val isActiveCheck = session != null && state.checkToken == token
        val drop = steps {
            must(LifecycleStep.RecordAnswer(token, ProofWord.No, state.vaultGeneration))
            owe(LifecycleStep.DropCheck(token, state.epoch))
        }
        if (isActiveCheck && word == StatusWord.AccountDeleted) return when {
            session.token != null && session.token != token -> drop
            !(state knows PendingDeletes) -> fails
            else -> deleteCurrent(state, session.account)
        }
        if (!isActiveCheck && (!(state knows Vault) || token !in state.vault)) return emptyList()
        if (isActiveCheck && word == StatusWord.Expired) return drop
        val ended = word as? StatusWord.Ended
        return steps {
            if (isActiveCheck && session.token == token && (ended?.reason == EndReason.Removed || ended?.reason == EndReason.Replaced)) owe(LifecycleStep.RevokeJoinedKey(session.account, token))
            owe(LifecycleStep.RecordAnswer(token, ended?.word ?: ProofWord.No, state.vaultGeneration))
        }
    }

    private fun signOutConfirmed(state: LifecycleState, token: ID16, word: ProofWord?): List<PlannedStep> {
        if (!(state knows SessionFile) || state.session != null && !(state knows SessionItem)) return fails
        val isStillHere = state.session != null && state.sessionItemToken == token
        if (isStillHere && (!(state knows listOf(Vault, Check)) || state.files.anyUnreadable) || word != null && !(state knows Vault)) return fails
        return steps {
            if (isStillHere) {
                protect(state)
                must(LifecycleStep.Erase(deletesAccountKey = false, state.expectation()))
                state.checkToken?.let { owe(LifecycleStep.ReleaseCheck(it, state.epoch + 1)) }
            }
            word?.let { must(LifecycleStep.RecordAnswer(token, it, state.vaultGeneration)) }
            owe(LifecycleStep.DropPending(token))
        }
    }

    /** Somebody signs in. What is still owed to the folder comes before the new session. */
    private fun adoption(state: LifecycleState, account: ID16, token: ID16, erasesOld: Boolean): List<PlannedStep> {
        if (!(state knows listOf(SessionFile, SessionItem, Check, Vault, PendingItems, PendingDeletes, PendingFolderErase)) || state.files.anyUnreadable) return fails
        val item = state.sessionItemToken
        val interrupted = state.interruptedSignOut()
        val knowsList = state knows PendingList
        // Only the list could say whether the session that lies here is being signed out.
        if (!knowsList && interrupted == null && state.session != null && item != null) return fails
        val listed: Set<ID16> = if (knowsList) state.pendingList.toSet() else emptySet()
        return steps {
            must(LifecycleStep.Sweep(isEnding = true))
            if (item != null && (item != token || interrupted != null)) must(LifecycleStep.EnsureHeld(item))
            if (state.checkToken != null && state.checkToken != item) must(LifecycleStep.EnsureHeld(state.checkToken))
            val unerased = state.unerasedDeletes()
            var epoch = state.epoch
            // The session that is left was live: it is owed to the server before its files go, as in a Sign Out.
            val left = item?.takeIf { erasesOld && unerased.isEmpty() && !state.isFolderEraseOwed && state.session?.isInvalid == false && it != token }
            if (left != null) {
                if (left !in state.pendingItems) must(LifecycleStep.KeepPending(left)) else if (knowsList && left !in listed) must(LifecycleStep.ListOrphan(left))
            }
            if (unerased.isNotEmpty()) {
                must(LifecycleStep.Erase(deletesAccountKey = true, state.expectation(), forDeletes = unerased))
                epoch++
            } else if (erasesOld || interrupted != null || state.isFolderEraseOwed || hasOwnerlessFiles(state)) {
                must(LifecycleStep.Erase(deletesAccountKey = false, state.expectation()))
                epoch++
            }
            if (state.pendingDeletes.values.any { it.scope == DeletionScope.WholeVault }) must(LifecycleStep.ScopePendingDeletes)
            must(LifecycleStep.CheckJoinedKeyNotes(account))
            must(LifecycleStep.WriteSession(account, token, epoch))
            epoch++
            state.checkToken?.let { owe(LifecycleStep.ReleaseCheck(it, epoch)) }
            for (live in state.liveUnlisted(listed)) if (live != token && live != left) {
                if (live !in state.pendingItems) owe(LifecycleStep.KeepPending(live)) else if (knowsList) owe(LifecycleStep.ListOrphan(live))
            }
            owe(LifecycleStep.ForgetOthers(account, epoch))
        }
    }
}

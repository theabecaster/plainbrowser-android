package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.KeptProof
import com.plainbrowser.core.messagescore.ProofHolder
import com.plainbrowser.core.messagescore.ProofName
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.SecretRead
import java.io.IOException

/** A step would have destroyed a token that is nowhere else. */
class NotKept : IOException("a token is not kept")

/** The token of a session, with its id. Whoever has it closes it. */
internal class HeldToken(private val secret: Secret) : AutoCloseable {
    val id: ID16 = secret.read { ResetProofs.tokenID(it)!! }
    fun copy() = HeldToken(secret.read(Secret::copyOf))
    fun sent(): SessionToken = SessionToken.of(secret.read { Base64URL.encode(it) })!!
    suspend fun store(write: suspend (Secret) -> Unit) = write(secret)
    override fun close() = secret.close()
    override fun toString() = "HeldToken"
}

/** Null: there is none, or it is lost for good. */
internal suspend fun KeyCustody.token(item: SecretItem): HeldToken? = when (val answer = read(item, isExpected = false)) {
    is SecretRead.Present -> HeldToken(answer.value)
    SecretRead.Absent, SecretRead.Lost -> null
    SecretRead.Unavailable -> throw NotNow()
}

/**
 * The tokens of ended sessions, until the server has said what each of them is: the rules are [ResetProofs]. What a step destroys elsewhere is here before. Every error is an
 * [IOException], and a token that cannot be read is never "none".
 */
internal class TokenVault(private val custody: KeyCustody, private val nowMs: () -> ULong) {
    private val SecretItem.ResetProof.asName get() = ProofName(isProof, account, keptAtMs, id)
    private val ProofName.item get() = SecretItem.ResetProof(isProof, account, keptAtMs, id)

    private suspend fun names() = custody.items().filterIsInstance<SecretItem.ResetProof>().map { it.asName }
    suspend fun entries(): Map<ID16, KeptProof> = entries(custody.items())
    fun entries(items: Set<SecretItem>): Map<ID16, KeptProof> = ResetProofs.entries(items.filterIsInstance<SecretItem.ResetProof>().map { it.asName })

    suspend fun check(): HeldToken? = custody.token(SecretItem.EndedSession)

    /** From the check, or from one of its names. */
    suspend fun token(id: ID16): HeldToken? {
        check()?.let { if (it.id == id) return it else it.close() }
        val names = names().filter { it.id == id }
        val first = ResetProofs.kept(names)
        for (name in listOfNotNull(first) + names.filter { it != first }) custody.token(name.item)?.let { if (it.id == id) return it else it.close() }
        return null
    }

    /** Not only its name: it opens. */
    suspend fun ensureHeld(id: ID16) {
        val names = names().filter { it.id == id }
        for (name in names) custody.token(name.item)?.use { if (it.id == id) return }
        throw NotKept()
    }

    /** What becomes of [token] after [event]. The new name comes first; what is left of the old ones by a death, the next plan decides the same way. */
    suspend fun record(token: HeldToken, event: ResetProofs.Event) {
        val plan = ResetProofs.plan(names(), nowMs(), token.id, event)
        // One that is here by its name and is lost for good is written anew.
        (plan.write ?: plan.kept.firstOrNull { it.id == token.id && custody.token(it.item)?.use { held -> held.id } != token.id })?.let { name -> token.store { custody.writeOwed(name.item, it) } }
        for (names in plan.gone) try { remove(names) } catch (_: IOException) { /* The next plan. */ }
        for (name in plan.hidden) try { custody.delete(name.item) } catch (_: IOException) { /* The next plan. */ }
    }

    /** The hidden names first: none of them ever stands alone. */
    private suspend fun remove(names: List<ProofName>) {
        val kept = ResetProofs.kept(names) ?: return
        for (name in names) if (name != kept) custody.delete(name.item)
        custody.delete(kept.item)
    }

    /** Every token that lies elsewhere. Those that a step is about to destroy come last, so they are the newest. */
    suspend fun sweep(takesSession: Boolean, holder: (ID16) -> ProofHolder) {
        val found = custody.items().filterIsInstance<SecretItem.SignOutToken>().sortedBy { it.id } + listOfNotNull(SecretItem.Session.takeIf { takesSession }, SecretItem.EndedSession)
        for (item in found) custody.token(item)?.use { record(it, ResetProofs.Event.Found(holder(it.id))) }
    }

    /** [token] asks at each start whether the account was deleted since. Another one there goes only when it is held here. */
    suspend fun keepCheck(token: HeldToken) {
        check()?.use { if (it.id != token.id) ensureHeld(it.id) }
        token.store { custody.writeOwed(SecretItem.EndedSession, it) }
        if (check()?.use { it.id } != token.id) throw NotKept()
    }

    suspend fun dropCheck() = custody.delete(SecretItem.EndedSession)

    suspend fun releaseCheck() {
        ensureHeld(check()?.use { it.id } ?: return)
        dropCheck()
    }

    /** Whether any went. A token of which nobody knows whose it is stays until the server has named the account, and so does one that is [needed]. */
    suspend fun forgetOthers(account: ID16, needed: Set<ID16>): Boolean = forget { it.account != account && it.account != ResetProofs.unknownAccount && it.id !in needed }
    suspend fun forgetAll(needed: Set<ID16>): Boolean = forget { it.id !in needed }

    private suspend fun forget(isMeant: (ProofName) -> Boolean): Boolean {
        val gone = names().groupBy { it.id }.values.filter { isMeant(ResetProofs.kept(it)!!) }
        for (names in gone) remove(names)
        return gone.isNotEmpty()
    }

    /** It is somewhere else now, for a session that is on. */
    suspend fun release(id: ID16) = remove(names().filter { it.id == id })

    /** The proofs of [account], and then those that might be one, the newest first. */
    suspend fun startFresh(account: ID16): List<HeldToken> {
        val names = ResetProofs.plan(names(), nowMs()).kept.sortedWith(compareByDescending<ProofName> { it.isProof }.thenByDescending { it.keptAtMs }.thenByDescending { it.id })
        val tokens = ArrayList<HeldToken>()
        try {
            for (name in names) if (name.account == account || !name.isProof && name.account == ResetProofs.unknownAccount) custody.token(name.item)?.let { if (it.id == name.id) tokens += it else it.close() }
            return tokens
        } catch (error: Exception) {
            tokens.forEach { it.close() }
            throw error
        }
    }
}

package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesResetProofLimit

/**
 * What the server said of the token of a session that has ended. The first Start Fresh of a run ends sessions whose tokens are proofs: they say
 * that it was the person's own (the iPhone's docs/messages-auth.md, 7.8).
 */
sealed class ProofWord {
    /** A proof for [account]. [endedMs] is the server's time, and the proof's place among the others. */
    data class Proof(val account: ID16, val endedMs: ULong) : ProofWord()

    /** It did not say. It is asked again at the next start. */
    data object CannotSay : ProofWord()

    /** It is no proof. */
    data object No : ProofWord()

    /** No account reaches a log. */
    final override fun toString(): String = javaClass.simpleName
}

/** What is kept of a token: a proof, or one that is still to be asked about. */
data class KeptProof(val isProof: Boolean, val account: ID16) {
    override fun toString() = "KeptProof"
}

/** What this phone's own files say of a token. */
data class ProofHolder(
    /** Whom the session file names. */
    val fileAccount: ID16? = null,
    /** The file names this very token. */
    val fileNamesToken: Boolean = false,
    /** The file names the token that the session has now, so it says who is signed in. */
    val fileNamesSignedIn: Boolean = false,
) {
    internal val owner get() = if (fileNamesToken) fileAccount ?: ResetProofs.unknownAccount else ResetProofs.unknownAccount
    override fun toString() = "ProofHolder"
}

/** The name under which a token is kept. [id]: the first half of the token's SHA-256. */
data class ProofName(val isProof: Boolean, val account: ID16, val keptAtMs: ULong, val id: ID16) {
    internal val kept get() = KeptProof(isProof, account)

    /** The order of the names as texts, by which of two equals one counts. */
    internal val text get() = "${if (isProof) "reset-proof" else "reset-ask"}.${account.hex}.${keptAtMs.toString(16).padStart(16, '0')}.${id.hex}"
    override fun toString() = "ProofName"
}

/**
 * The rules for the tokens of ended sessions (the iPhone's `ResetProofVault`). Pure: from the names that are there, and one thing that happened
 * to one token, follows what is written and what goes. So the same proofs stay in whatever order the steps came, and whatever a death left.
 */
object ResetProofs {
    /** For a token of which this phone does not know whose it was. The server's answer names the account. */
    val unknownAccount = ID16.zero

    sealed class Event {
        data class Found(val holder: ProofHolder) : Event()
        data class Answered(val word: ProofWord, val holder: ProofHolder) : Event()

        final override fun toString(): String = javaClass.simpleName
    }

    /** The id of a token of 32 bytes. */
    fun tokenID(token: ByteArray): ID16? = if (token.size == Bytes32.SIZE) ByteReader(Crypto.sha256(token).raw).id() else null

    /** The one place that decides what is kept of a token after [event], and for which account. Null: nothing. */
    fun entry(current: KeptProof?, event: Event): KeptProof? = when (event) {
        is Event.Found -> toAsk(current, event.holder.owner)
        is Event.Answered -> when (val word = event.word) {
            ProofWord.CannotSay -> toAsk(current, event.holder.owner)
            ProofWord.No -> null
            is ProofWord.Proof -> {
                val file = event.holder.fileAccount
                when {
                    // Only proofs of whoever is signed in are kept, but one that is here never goes for that.
                    file != null && file != word.account -> if (event.holder.fileNamesSignedIn) current?.takeIf { it.isProof } else toAsk(current, word.account)
                    // The first answer counts: a later one that names somebody else is not believed.
                    current?.isProof == true -> current
                    else -> KeptProof(isProof = true, word.account)
                }
            }
        }
    }

    private fun toAsk(current: KeptProof?, account: ID16): KeptProof =
        if (current == null || !current.isProof && current.account == unknownAccount) KeptProof(isProof = false, account) else current

    /** [write] comes first. Then each token of [gone] goes with all its names, and then [hidden]. What is left over by a death, the next plan decides the same way. */
    class Plan(val write: ProofName?, val kept: List<ProofName>, val gone: List<List<ProofName>>, val hidden: List<ProofName>) {
        override fun toString() = "Plan"
    }

    /** Oldest first. */
    private val order = compareBy<ProofName>({ it.keptAtMs }, { it.id })

    /** What [names] become, and what [event] does to the token [id]. */
    fun plan(names: Collection<ProofName>, nowMs: ULong, id: ID16? = null, event: Event? = null): Plan {
        val groups = names.groupBy { it.id }
        val kept = groups.mapValuesTo(HashMap()) { (_, all) -> kept(all)!! }
        val hidden = groups.mapValuesTo(HashMap()) { (id, all) -> all - kept.getValue(id) }
        val gone = HashMap<ID16, List<ProofName>>()
        var write: ProofName? = null
        fun drop(id: ID16) {
            val _ = kept.remove(id)
            val _ = hidden.remove(id)
            if (write?.id == id) write = null
            gone[id] = groups[id].orEmpty()
        }
        if (id != null && event != null) {
            val old = kept[id]
            val next = entry(old?.kept, event)
            if (next == null) {
                drop(id)
            } else if (next != old?.kept) {
                val word = (event as? Event.Answered)?.word
                // A token to ask about gets a place behind all others, whatever the clock says, and keeps it.
                val place = if (next.isProof && word is ProofWord.Proof) word.endedMs else old?.keptAtMs ?: maxOf(nowMs, (kept.values.filter { !it.isProof }.maxOfOrNull { it.keptAtMs } ?: 0uL) + 1uL)
                val name = ProofName(next.isProof, next.account, place, id)
                write = name
                kept[id] = name
                hidden[id] = groups[id].orEmpty()
            }
        }
        // There is room for proofs only so far. Those to ask about are this phone's own sessions, and each start's answers thin them out.
        val proofs = kept.values.filter { it.isProof }.sortedWith(order)
        for (name in proofs.take(maxOf(0, proofs.size - FixedChoices.messagesResetProofLimit))) drop(name.id)
        return Plan(
            write, kept.values.sortedWith(order), gone.values.filter { it.isNotEmpty() }.map { it.sortedWith(order) }.sortedWith { a, b -> order.compare(a[0], b[0]) },
            hidden.values.flatten().sortedWith(order),
        )
    }

    /** Which of the names of one token counts: a proof, else one with an account, else the first. A move writes the new name first, so for a moment there are two. */
    fun kept(names: Collection<ProofName>): ProofName? =
        names.sortedBy { it.text }.maxWithOrNull(compareBy({ it.isProof }, { it.account != unknownAccount }))

    /** For each token what counts. */
    fun entries(names: Collection<ProofName>): Map<ID16, KeptProof> = names.groupBy { it.id }.mapValues { (_, all) -> kept(all)!!.kept }
}

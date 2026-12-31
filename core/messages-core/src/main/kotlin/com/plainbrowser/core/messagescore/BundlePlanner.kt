package com.plainbrowser.core.messagescore

/** Plain Team's account, and the only key that this app sends to it under. Null when this app has none. */
class TeamPin(val account: ID16, val key: Bytes32?) {
    override fun toString() = "TeamPin"
}

/**
 * Why a body can never go as it is. [CannotVerify] and [NotMember] are of the chat and this account, [RecipientLeft] of the one it is for,
 * [PlainTeam] of what Plain Team does not take, or what is for it alone, [PlainTeamKey] of a key that is not Plain Team's. [NoDevices]: nobody is left to seal to.
 */
enum class CannotSend { CannotVerify, NotMember, RecipientLeft, PlainTeam, PlainTeamKey, NoDevices }

sealed interface BundlePlan {
    /** Everything that one bundle is sealed for, of one moment. Only [BundlePlanner] makes one, so nothing else is ever sealed. */
    class Seal internal constructor(
        internal val outgoing: Outgoing, val conversation: ID16, val state: MembershipState, internal val own: ID16, targets: List<SealTarget>, excluded: List<ID16>,
    ) : BundlePlan {
        val targets: List<SealTarget> = java.util.List.copyOf(targets)

        /** Whom the server is told that it leaves out, in order. */
        val excluded: List<ID16> = java.util.List.copyOf(excluded)
        override fun toString() = "Seal"
    }

    /** [AudiencePlan.NeedList] and [AudiencePlan.NeedNewerList]: get the list of [account], then plan again. */
    data class NeedList(val account: ID16) : BundlePlan {
        override fun toString() = "NeedList"
    }

    /** None of the devices of these can be sealed to now. The body waits whole. */
    class WaitForPrekey internal constructor(accounts: List<ID16>) : BundlePlan {
        val accounts: List<ID16> = java.util.List.copyOf(accounts)
        override fun toString() = "WaitForPrekey"
    }

    /** These have a new key that nobody accepted yet, and without them the message has nobody to go to. It waits whole. */
    class WaitForKey internal constructor(accounts: List<ID16>) : BundlePlan {
        val accounts: List<ID16> = java.util.List.copyOf(accounts)
        override fun toString() = "WaitForKey"
    }

    data class Never(val why: CannotSend) : BundlePlan
}

/** What the phone knows of one chat at one moment, for a plan. */
class SendFacts(
    val chain: MembershipChain, val own: ID16, val trust: (ID16) -> ContactTrust?, val offered: (ID16, ID16) -> AudiencePlanner.Offered?, val nowMs: ULong,
    /** Null until the server's time is known. */
    val serverNowMs: ULong?,
    val blocked: Set<ID16>, val team: TeamPin?,
) {
    override fun toString() = "SendFacts"
}

/** Who gets a body, and with which prekeys: at the newest membership that this phone knows (protocol 8). */
object BundlePlanner {
    /** Whose lists and prekeys have to be fresh before [plan]. */
    fun accounts(outgoing: Outgoing, facts: SendFacts): List<ID16> = if (refusal(outgoing, facts) == null) recipients(outgoing.to, outgoing.isMessage, facts) else emptyList()

    /** @param leaving accounts that this one bundle leaves out, whatever is known of them: the server showed a list that does not hold */
    fun plan(outgoing: Outgoing, facts: SendFacts, leaving: Set<ID16> = emptySet()): BundlePlan {
        refusal(outgoing, facts)?.let { return BundlePlan.Never(it) }
        val members = recipients(outgoing.to, outgoing.isMessage, facts)
        // Under the key that this app ships or not at all, on every try.
        if (facts.team != null && facts.team.account in members && !facts.team.isPinned(facts.trust)) return BundlePlan.Never(CannotSend.PlainTeamKey)
        val audience = when (val plan = audience(members, facts)) {
            is AudiencePlan.NeedList -> return BundlePlan.NeedList(plan.account)
            is AudiencePlan.NeedNewerList -> return BundlePlan.NeedList(plan.account)
            is AudiencePlan.Ready -> plan.audience
        }
        if (audience.waiting.isNotEmpty()) return BundlePlan.WaitForPrekey(audience.waiting)
        val copyTo = (outgoing.to as? Recipients.One)?.account?.takeIf { outgoing.isMessage }
        val left = leaving.intersect(members.toSet()) - facts.own
        if (audience.excluded.isNotEmpty() && outgoing.to == Recipients.Everyone && facts.chain.kind == ConversationKind.Dm) return BundlePlan.WaitForKey(audience.excluded)
        // A copy that its one reader does not get would only come to this account once more.
        if (copyTo != null && (copyTo in audience.excluded || copyTo in left)) return BundlePlan.WaitForKey(listOf(copyTo))
        if (copyTo != null && audience.targets.none { it.account == copyTo }) {
            return if (facts.trust(copyTo)?.deleted == true) BundlePlan.Never(CannotSend.RecipientLeft) else BundlePlan.WaitForPrekey(listOf(copyTo))
        }
        val targets = audience.targets.filter { it.account !in left }
        if (targets.isEmpty()) return BundlePlan.Never(CannotSend.NoDevices)
        val state = facts.chain.sendState
        val excluded = when {
            outgoing.to == Recipients.Everyone -> audience.excluded + left
            // The server takes a message only when each member is sealed to or named.
            copyTo != null -> state.members.map { it.account }.filter { it != copyTo && it != facts.own }
            else -> emptyList()
        }
        return BundlePlan.Seal(outgoing, facts.chain.conversationID, state, facts.own, targets, excluded.distinct().sorted())
    }

    private fun refusal(outgoing: Outgoing, facts: SendFacts): CannotSend? {
        when (facts.chain.sendRefusal(facts.own)) {
            SendRefusal.CannotVerify -> return CannotSend.CannotVerify
            SendRefusal.NotMember -> return CannotSend.NotMember
            null -> Unit
        }
        val state = facts.chain.sendState
        val to = outgoing.to
        if (to is Recipients.One && (to.account == facts.own || state.role(to.account) == null)) return CannotSend.RecipientLeft
        if (outgoing.isForTeam && (to as? Recipients.One)?.account != facts.team?.account) return CannotSend.PlainTeam
        val isTeamChat = state.kind == ConversationKind.Dm && facts.team != null && state.role(facts.team.account) != null
        // It has its own ways to be asked and told. Words written here before this app knew the chat for its own stay here.
        if (isTeamChat && (outgoing.isMessage || outgoing.body.kind == BodyKind.Edit || outgoing.body.kind == BodyKind.Reaction)) return CannotSend.PlainTeam
        return null
    }

    private fun recipients(to: Recipients, isMessage: Boolean, facts: SendFacts): List<ID16> {
        val members = facts.chain.sendState.members.map { it.account }
        return when (to) {
            Recipients.Everyone, Recipients.Members -> members
            is Recipients.One -> if (isMessage) listOf(facts.own, to.account) else listOf(to.account)
            is Recipients.Others -> members.filter { it != facts.own && it in to.accounts && it !in facts.blocked }
            Recipients.Own -> listOf(facts.own)
        }
    }

    private fun TeamPin.isPinned(trust: (ID16) -> ContactTrust?): Boolean = key != null && trust(account)?.pinnedKey == key

    /** By the phone's own clock. The server's, with an allowance, is asked only about those whom that one leaves waiting, and takes away nobody. */
    private fun audience(members: List<ID16>, facts: SendFacts): AudiencePlan {
        val first = AudiencePlanner.plan(members, facts.own, facts.trust, facts.offered, facts.nowMs)
        if (first !is AudiencePlan.Ready || first.audience.waiting.isEmpty()) return first
        val second = AudiencePlanner.plan(first.audience.waiting, facts.own, facts.trust, facts.offered, facts.serverNowMs ?: facts.nowMs, MessagesRules.prekeyClockAllowanceMs)
        if (second !is AudiencePlan.Ready) return first
        return AudiencePlan.Ready(Audience((first.audience.targets + second.audience.targets).sortedBy { it.account }, first.audience.excluded, second.audience.waiting))
    }
}

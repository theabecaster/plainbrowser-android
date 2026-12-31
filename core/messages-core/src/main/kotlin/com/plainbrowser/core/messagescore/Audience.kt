package com.plainbrowser.core.messagescore

/** One device that a message is sealed to. */
data class SealTarget(val account: ID16, val device: ID16, val prekey: SignedPrekey) {
    override fun toString() = "SealTarget"
}

class Audience internal constructor(targets: List<SealTarget>, excluded: List<ID16>, waiting: List<ID16>) {
    val targets: List<SealTarget> = java.util.List.copyOf(targets)

    /** The accounts that the bundle names as left out: "Not delivered to Ana". */
    val excluded: List<ID16> = java.util.List.copyOf(excluded)

    /** Others of whom no device can be sealed to now. The message waits and tries again, so that nothing meant for them is lost. */
    val waiting: List<ID16> = java.util.List.copyOf(waiting)

    override fun toString() = "Audience"
}

sealed interface AudiencePlan {
    class Ready(val audience: Audience) : AudiencePlan {
        override fun toString() = "Ready"
    }

    /** The account has no pin yet, or it is one's own and changed: get its list, then plan again. */
    data class NeedList(val account: ID16) : AudiencePlan {
        override fun toString() = "NeedList"
    }

    /** One of its prekeys names a newer list than the accepted one: get it, then plan again. */
    data class NeedNewerList(val account: ID16) : AudiencePlan {
        override fun toString() = "NeedNewerList"
    }
}

/**
 * The devices of a message (protocol 8): each one in the accepted list of each member that is not away for long, the sender's own with it.
 * An account whose change nobody accepted is left out, and one that is gone is never sealed to.
 */
object AudiencePlanner {
    /** What the server has of a device. [dormant] is one that is away for long. */
    class Offered(val dormant: Boolean, prekeys: List<SignedPrekey>) {
        val prekeys: List<SignedPrekey> = java.util.List.copyOf(prekeys)
        override fun toString() = "Offered"
    }

    /**
     * @param offered of an account's device; null when the server has nothing of it
     * @param aheadAllowanceMs [PrekeyRules.select]
     */
    fun plan(
        members: List<ID16>, ownAccount: ID16, trust: (ID16) -> ContactTrust?, offered: (ID16, ID16) -> Offered?, nowMs: ULong, aheadAllowanceMs: ULong = 0u,
    ): AudiencePlan {
        val targets = mutableListOf<SealTarget>()
        val excluded = mutableListOf<ID16>()
        val waiting = mutableListOf<ID16>()
        for (account in members.sorted()) {
            val pin = trust(account) ?: return AudiencePlan.NeedList(account)
            if (pin.deleted) continue
            val devices = pin.sendDevices
            if (devices == null) {
                // Nobody can leave themselves out: a change of one's own stops the message.
                if (account == ownAccount) return AudiencePlan.NeedList(account)
                excluded += account
                continue
            }
            var isReached = false
            var isUnready = false
            for (device in devices) {
                val offer = offered(account, device.deviceID)
                if (offer == null || offer.dormant) continue
                when (val choice = PrekeyRules.select(offer.prekeys, device, account, pin.head.list.version, nowMs, aheadAllowanceMs)) {
                    is PrekeyChoice.Use -> {
                        targets += SealTarget(account, device.deviceID, choice.prekey)
                        isReached = true
                    }
                    PrekeyChoice.NeedNewerList -> return AudiencePlan.NeedNewerList(account)
                    PrekeyChoice.NoCurrentPrekey -> isUnready = true
                }
            }
            // One's own other devices get the message from the history.
            if (account != ownAccount && isUnready && !isReached) waiting += account
        }
        return AudiencePlan.Ready(Audience(targets, excluded, waiting))
    }
}

sealed interface ResendRequest {
    data object Send : ResendRequest
    data class Wait(val untilMs: ULong) : ResendRequest

    /** "This message couldn't be opened." */
    data object GiveUp : ResendRequest
}

/** Asking for a message again, and answering (protocol 11). */
object ResendRules {
    /** Once in 24 hours, 3 times in all, and never after 7 days. [attempts] and [lastAttemptMs] are of this message. */
    fun request(attempts: Int, lastAttemptMs: ULong?, firstFailureMs: ULong, nowMs: ULong): ResendRequest {
        if (nowMs >= firstFailureMs && nowMs - firstFailureMs >= MessagesRules.resendRequestWindowMs) return ResendRequest.GiveUp
        if (attempts >= MessagesRules.resendRequestsPerMessage) return ResendRequest.GiveUp
        if (lastAttemptMs == null) return ResendRequest.Send
        val next = lastAttemptMs + minOf(MessagesRules.resendRequestSpacingMs, ULong.MAX_VALUE - lastAttemptMs)
        return if (nowMs < next) ResendRequest.Wait(next) else ResendRequest.Send
    }

    /**
     * Whether this phone answers: only a device it had sealed the message to ([audience]), which its account still has, whose account is not
     * changed, for a message of the last 7 days that is still there, and at most 3 times.
     */
    fun mayAnswer(
        requesterDevice: ID16, requester: ContactTrust, audience: Set<ID16>, sentAtMs: ULong, nowMs: ULong, unsentOrDeleted: Boolean, answersSoFar: Int,
    ): Boolean {
        if (requesterDevice !in audience || unsentOrDeleted || answersSoFar >= MessagesRules.resendAnswersPerDevice) return false
        if (requester.sendDevices?.any { it.deviceID == requesterDevice } != true) return false
        return nowMs < sentAtMs || nowMs - sentAtMs <= MessagesRules.sentAudienceTTLMs
    }
}

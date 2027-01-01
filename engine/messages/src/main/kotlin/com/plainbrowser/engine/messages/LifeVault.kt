package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.engine.messages.AccountLife.Who

/** The session as [AccountLife] has it, for [LiveMessages]. */
class LifeVault(private val life: AccountLife, private val folder: StoreFolder) : SessionVault {
    override val changes get() = life.changes

    override suspend fun load(): Loaded {
        val (who, token) = life.opens()
        return when (who) {
            Who.Nobody -> Loaded.Nobody
            Who.NotNow -> Loaded.NotNow(isKnown = false)
            Who.Leaving, Who.Going, Who.Damaged -> Loaded.Waits
            is Who.Here -> load(who.session.whole!!, who.token, token)
        }
    }

    override suspend fun makeUp(isLocalDone: suspend () -> Unit): Boolean {
        if (life.hasStarted) {
            life.putBack()
            isLocalDone()
        } else {
            life.start(isLocalDone)
        }
        return life.hasStarted
    }

    /** @param sent null where the token is known to be there and was not read */
    internal fun load(stored: StoredSession, token: AccountLife.Token, sent: SessionToken?): Loaded {
        val rule = stored.bannedRule?.let { minOf(it, Int.MAX_VALUE.toULong()).toInt() }
        if (stored.isInvalid) return Loaded.Over(stored.account, stored.ended, stored.isBanned, rule)
        return when (token) {
            AccountLife.Token.NotNow -> Loaded.NotNow(isKnown = true)
            AccountLife.Token.Gone -> Loaded.Over(stored.account, null, stored.isBanned, rule)
            AccountLife.Token.There -> if (sent == null) Loaded.NotNow(isKnown = true) else
                Loaded.Here(SavedSession(stored.account, sent, hasHandle = stored.handle != null, isEnrolled = stored.isEnrolled, isBanned = stored.isBanned, rule = rule))
        }
    }

    override fun stops(session: SavedSession) = life.stops(session.token.id)
    override suspend fun refused(session: SavedSession) = life.stopJoinedKey(session.token.id)

    override suspend fun ended(session: SavedSession, why: SessionEnd?, word: ProofWord) = life.ended(session.token.id, word, why?.asEndReason, session.account)

    override suspend fun isOwnDeletion(session: SavedSession) = life.isOwnDeletion(session.account)

    override suspend fun banned(session: SavedSession, isBanned: Boolean, rule: Int?) {
        val lease = (life.who() as? Who.Here)?.lease as? SignIn ?: return
        val name = session.token.id.uuidString
        try {
            val _ = folder.update(lease) { if (it.tokenID == name) it.copy(isBanned = isBanned, bannedRule = rule?.takeIf { rule -> rule >= 0 }?.toULong()) else it }
        } catch (_: StoreRetired) { /* Another session is stored by now. */ }
    }
}

/** What names it on the disk. */
internal val SessionToken.id: ID16 get() = ResetProofs.tokenID(Base64URL.decode(text)!!)!!

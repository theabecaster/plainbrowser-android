package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.IOException

/** The session as [AccountLife] has it, for [LiveMessages]. */
class LifeVault(private val life: AccountLife, private val folder: StoreFolder, private val custody: KeyCustody) : SessionVault {
    override suspend fun load(): Loaded = when (val who = life.who()) {
        Who.Nobody -> Loaded.Nobody
        Who.Leaving, Who.NotNow, Who.Damaged -> Loaded.NotNow(isKnown = false)
        is Who.Here -> try { load(folder.stored(who.lease as SignIn)) } catch (_: IOException) { Loaded.NotNow(isKnown = false) } catch (_: StoreRetired) { Loaded.NotNow(isKnown = false) }
    }

    private suspend fun load(stored: StoredSession): Loaded {
        val rule = stored.bannedRule?.let { minOf(it, Int.MAX_VALUE.toULong()).toInt() }
        if (stored.isInvalid) return Loaded.Over(stored.account, stored.ended, stored.isBanned, rule)
        val held = try { custody.token(SecretItem.Session) } catch (_: IOException) { return Loaded.NotNow(isKnown = true) }
        // Whosever this token is, it is not this session's.
        val token = held?.use { if (it.id.uuidString == stored.tokenID) it.sent() else null } ?: return Loaded.Over(stored.account, null, stored.isBanned, rule)
        return Loaded.Here(SavedSession(stored.account, token, hasHandle = stored.handle != null, isEnrolled = stored.isEnrolled, isBanned = stored.isBanned, rule = rule))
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

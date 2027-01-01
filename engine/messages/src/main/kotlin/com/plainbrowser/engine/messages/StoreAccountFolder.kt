package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.AccountData
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.storage.SecretRead
import com.plainbrowser.engine.messages.FolderFacts.Session
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.IOException

/** What [StoreFolder] needs of [KeyCustody]. Its own turn comes first, and that of the custody within it. */
class PhoneSecrets(private val custody: KeyCustody, private val traces: AccountTraces) : SessionSecrets {
    override suspend fun phoneKey(isExpected: Boolean): PhoneKey = when (val answer = custody.deviceKey(isExpected)) {
        is SecretRead.Present -> answer.value.use { PhoneKey.Here(Crypto.sha256(it.publicKey.raw)) }
        SecretRead.Absent, SecretRead.Lost -> PhoneKey.Gone
        SecretRead.Unavailable -> PhoneKey.Unknown
    }

    override suspend fun storeDeviceKey(key: DeviceKey, lease: SessionLease) = custody.storeDeviceKey(key, lease)
    override suspend fun tracesGo() = traces.clear()
    override suspend fun signOut() = custody.signOut()
}

/** [StoreFolder] as [AccountLife] knows it. What it does not say it cannot do now is an [IOException], which leaves the step owed. */
class StoreAccountFolder(
    private val folder: StoreFolder, private val custody: KeyCustody, private val dataOf: (AccountKey, ID16) -> AccountData = ::AccountData, private val nowMs: () -> Long,
) : AccountFolder, Unsent {
    private inline fun <T> orLater(work: () -> T): T = try { work() } catch (error: EraseIsOwed) { throw IOException("an erase is owed", error) }

    override suspend fun facts(): FolderFacts {
        val seen = folder.facts()
        val session = when (val there = seen.session) {
            is SeenSession.Stored -> Session.Here(there.account, there.tokenID?.let(ID16::parse) ?: NO_TOKEN, there.isInvalid, there.isBanned, there.whole, there.lease)
            SeenSession.Nobody -> Session.Nobody
            SeenSession.NotNow -> Session.NotNow
            SeenSession.Damaged -> Session.Damaged
        }
        return FolderFacts(session, seen.isEraseMarked, seen.hasOtherFiles)
    }

    override suspend fun signedIn(): SessionLease? = try { orLater { folder.signedIn() } } catch (_: IOException) { null }

    override suspend fun signIn(person: NewSession, token: ID16, keep: suspend () -> Unit): SessionLease = orLater {
        folder.signIn(person.account, { keep() }) { before ->
            // The same person's device, name and profile stay. What was said of the session before says nothing of this one, and the folder takes its enrollment away.
            (before ?: StoredSession(person.account, person.memberNumber, person.createdAtMs, person.method)).copy(
                memberNumber = person.memberNumber, createdAtMs = person.createdAtMs, method = person.method, handle = person.handle, tokenID = token.uuidString,
                isInvalid = false, ended = null, isBanned = false, bannedRule = null, wasAskedForKey = false, isBlocksSyncOwed = false,
            )
        }
    }

    override fun stopJoined(token: ID16) = folder.stopJoined(token.uuidString)
    override suspend fun settleStop(forget: suspend (ID16, Boolean) -> Unit) = folder.settleStop(forget)

    override suspend fun ended(session: SessionLease, reason: EndReason?) {
        val _ = folder.update(session as SignIn) { it.copy(isInvalid = true, ended = reason?.wireName?.let(SessionEnd::named) ?: it.ended) }
    }

    override suspend fun signOut(session: SessionLease?) = folder.signOut(session as SignIn?)

    override suspend fun settle() = try { folder.settle(nowMs()) } catch (_: SessionUnreadable) { /* Nobody can say whose it is, so it stays. */ }

    /** A record is sealed with the account's key before it is in the note. One that cannot be, now or ever, is of no use to anybody, and the ids to forget go without a key. */
    override suspend fun take(): OwedNote? {
        val rows = folder.unsent() ?: return null
        var records = emptyList<OwedNote.Record>()
        if (rows.records.isNotEmpty()) {
            val names = serving(rows)
            val keys = accountKeys(rows.account, names)
            try {
                // The id of a record comes from the key, so only the right one fits.
                records = rows.records.mapNotNull { row -> keys.firstNotNullOfOrNull { it.sealRecord(row.id, row.plain) }?.let { OwedNote.Record(row.id, it) } }
            } finally {
                keys.forEach(AccountData::close)
            }
            // The key of a scan may have been stopped meanwhile.
            if (serving(rows) != names) records = emptyList()
        }
        return OwedNote(rows.account, rows.forgets, records).takeIf { !it.isEmpty }
    }

    /**
     * Of the key that the store trusts, or, when that says none, of each that this phone has. One that waits for the server's yes is not the account's, and one of a scan serves only the
     * session of that scan. Of a session that is damaged nobody can say which that is: there each one serves that was not to go.
     *
     * @throws IOException one cannot be read now
     */
    private suspend fun serving(rows: UnsentRows): List<Bytes32> {
        val session = folder.facts().session
        if (session == SeenSession.NotNow) throw KeyUnknown()
        val going = custody.items().filterIsInstance<SecretItem.OwedJoinedRemoval>().filter { it.account == rows.account }.map { it.key }
        fun serves(item: SecretItem.Account) = when (item.origin) {
            Origin.Made -> true
            Origin.Pending -> false
            Origin.Joined -> item.key !in going && (session == SeenSession.Damaged || session is SeenSession.Stored && session.account == rows.account && session.servingJoinedKey == item.key.hex)
        }
        return custody.accountKeys(rows.account).filter(::serves).map { it.key }.distinct().filter { rows.key == null || it == rows.key }
    }

    private suspend fun accountKeys(account: ID16, names: List<Bytes32>): List<AccountData> {
        val found = ArrayList<AccountData>()
        try {
            for (name in names) when (val answer = custody.accountKey(account, name, isExpected = true)) {
                is SecretRead.Present -> answer.value.use { found += dataOf(it, account) }
                SecretRead.Absent, SecretRead.Lost -> {}
                SecretRead.Unavailable -> throw KeyUnknown()
            }
            return found
        } catch (error: Throwable) {
            found.forEach(AccountData::close)
            throw error
        }
    }

    private companion object {
        /** A session that names no token: no token has this id, so the person signs in again. */
        val NO_TOKEN = ID16(0u, 0u)
    }
}

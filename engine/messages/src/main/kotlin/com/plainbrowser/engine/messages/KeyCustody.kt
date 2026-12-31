package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.KeyReach
import com.plainbrowser.core.browsercore.accountKeyBackups
import com.plainbrowser.core.browsercore.joinedAccountKeyReach
import com.plainbrowser.core.browsercore.madeAccountKeyReach
import com.plainbrowser.core.browsercore.messagesAccountKeyWait
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.PrekeyPrivate
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.SecretClass
import com.plainbrowser.core.storage.SecretRead
import com.plainbrowser.core.storage.SecretsUnavailable
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The secrets of Messages and the rules for them (docs/plan/04, D3; 05, 2.3).
 *
 * It decides nothing on its own: it makes no key, enrolls nobody and asks no server. Whoever asks says whether a secret is expected, which the session file knows. Of the
 * four answers [SecretRead.Unavailable] leads to nothing at all: no new key, no delete, no Start Fresh.
 *
 * Everything that changes something can be cut short at any step and called again. What Sign Out takes away is written only with the lease of a session that is still on.
 */
class KeyCustody(
    private val secrets: SealedSecrets,
    private val backup: KeyBackup,
    private val joinedReach: KeyReach = FixedChoices.joinedAccountKeyReach,
    private val wait: Duration = FixedChoices.messagesAccountKeyWait,
) {
    /** What becomes of a key's copy for the next phone. */
    enum class Backup {
        Kept,

        /** This key goes nowhere: it came by a scan, waits for the server, or is not the account's any more. */
        StaysHere,

        /** The server, the phone or Play services did not answer. It is asked again. */
        Waits,

        /** Every entry there is the key of an account, or cannot be shown not to be. */
        NoRoom,
    }

    /** What touches several records, and what Sign Out takes away, one at a time. Nobody waits for a server, for Block Store or for [StoreFolder] in it. */
    private val turn = Mutex()

    /** What asks or changes Block Store, one at a time. It may take long, and Sign Out does not wait for it. Within it [turn] may be taken, never the other way round. */
    private val copies = Mutex()

    // One secret

    suspend fun read(item: SecretItem, isExpected: Boolean): SecretRead<Secret> = when (val answer = secrets.read(item.name, item.kind, isExpected)) {
        is SecretRead.Present -> SecretRead.Present(Secret.owning(answer.value))
        SecretRead.Absent -> SecretRead.Absent
        SecretRead.Unavailable -> SecretRead.Unavailable
        SecretRead.Lost -> SecretRead.Lost
    }

    /**
     * For a token or a secret of this session, which can be had again: the new one counts, whatever was there. Keys have functions of their own.
     *
     * @throws SecretsUnavailable
     * @throws StoreRetired
     */
    suspend fun write(item: SecretItem, secret: Secret, lease: SessionLease) {
        require(item == SecretItem.Session || item == SecretItem.PushSecret || item == SecretItem.CountdownTagKey)
        during(lease) { store(item, secret.read { it.clone() }, replacesUnread = true) }
    }

    /**
     * The same for a token that the server is still owed, or the key of a note for it. It outlives its session.
     *
     * @throws SecretsUnavailable
     */
    suspend fun writeOwed(item: SecretItem, secret: Secret) {
        require(item == SecretItem.EndedSession || item is SecretItem.SignOutToken || item is SecretItem.ResetProof || item is SecretItem.NoteKey)
        turn.withLock { store(item, secret.read { it.clone() }, replacesUnread = true) }
    }

    /** Sign Out has the same turn: what is written before it is taken away by it, and what comes later is refused. */
    private suspend fun <T> during(lease: SessionLease, work: suspend () -> T): T = turn.withLock {
        lease.check()
        work()
    }

    /** @throws SecretsUnavailable */
    suspend fun delete(item: SecretItem) = turn.withLock { secrets.delete(listOf(item.name)) }

    /**
     * All that are here, lost ones too.
     *
     * @throws SecretsUnavailable
     */
    suspend fun items(): Set<SecretItem> = secrets.names().mapNotNullTo(HashSet(), SecretItem::named)

    /** Clears [copy]. */
    private suspend fun store(item: SecretItem, copy: ByteArray, replacesUnread: Boolean = false) {
        try { secrets.write(item.name, item.kind, copy, replacesUnread) } finally { copy.fill(0) }
    }

    /** [make] takes the secret over. What it makes has to be what the item says, else nothing can be said of it. A public key is worked out from the secret, so not on the main thread. */
    private suspend fun <T : AutoCloseable> read(item: SecretItem, isExpected: Boolean, make: (Secret) -> T, fits: (T) -> Boolean): SecretRead<T> {
        var made: T? = null
        try {
            return withContext(Dispatchers.IO) {
                when (val answer = read(item, isExpected)) {
                    is SecretRead.Present -> make(answer.value).also { made = it }.let { if (fits(it)) SecretRead.Present(it) else SecretRead.Unavailable.also { _ -> it.close() } }
                    SecretRead.Absent -> SecretRead.Absent
                    SecretRead.Unavailable -> SecretRead.Unavailable
                    SecretRead.Lost -> SecretRead.Lost
                }
            }
        } catch (error: CancellationException) {
            // It was made for somebody who has gone.
            made?.close()
            throw error
        }
    }

    // This device's keys

    suspend fun deviceKey(isExpected: Boolean): SecretRead<DeviceKey> = read(SecretItem.DeviceKey, isExpected, ::DeviceKey) { true }

    /**
     * For an enrollment, and only after its session file says that one is under way: [deviceKey] was absent or lost, or the store it belonged to
     * is damaged or gone. A key that is there and opens is replaced. It may be called again, with this key or another
     * one. A lost key stays beside it until [enrolled].
     *
     * @throws SecretsUnavailable what is there cannot be read now, or the new one cannot be written. Nothing has changed.
     * @throws StoreRetired
     */
    suspend fun storeDeviceKey(key: DeviceKey, lease: SessionLease) = during(lease) { store(SecretItem.DeviceKey, key.readSeed { it.clone() }) }

    suspend fun prekey(id: ID16, isExpected: Boolean): SecretRead<PrekeyPrivate> =
        read(SecretItem.Prekey(id), isExpected, ::PrekeyPrivate) { it.prekeyID == id }

    /**
     * @throws SecretsUnavailable
     * @throws StoreRetired
     */
    suspend fun storePrekey(key: PrekeyPrivate, lease: SessionLease) = during(lease) { store(SecretItem.Prekey(key.prekeyID), key.read { it.clone() }) }

    /**
     * The server has taken this device in, with a list that [key] signed. Now what was lost before is needed no more. Without that key on this phone nothing happens.
     *
     * @throws SecretsUnavailable
     */
    suspend fun enrolled(account: ID16, key: Bytes32) = turn.withLock {
        val serving = keyOf(account, key, isExpected = true)
        if (serving !is SecretRead.Present) return@withLock
        serving.value.close()
        secrets.dropLost { name -> SecretItem.named(name)?.let { it.kind == SecretClass.Device || it is SecretItem.Account && it.account == account } == true }
    }

    /**
     * Once at a start: what a death left, and what Block Store still owes. It may take long, so the engine calls it outside the gate of the store's folder (05 M6.3).
     *
     * @throws IOException something is still owed. The next start tries again.
     */
    suspend fun tidy() = all({ secrets.tidy() }, ::payCopies)

    // An account's keys

    /** The keys of [account] on this phone, by their names alone. Lost ones too. */
    private suspend fun keysOf(account: ID16) = items().filterIsInstance<SecretItem.Account>().filter { it.account == account }.sortedBy { it.origin }

    /**
     * The account's key whose public half is [key], which is the one that signs the server's current list. No other one ever serves. A Start Fresh key that still waits is
     * found too.
     */
    suspend fun accountKey(account: ID16, key: Bytes32, isExpected: Boolean): SecretRead<AccountKey> = turn.withLock { keyOf(account, key, isExpected) }

    /** Within the turn: between the names and the files a promotion would take one away, and it would seem to be missing. */
    private suspend fun keyOf(account: ID16, key: Bytes32, isExpected: Boolean): SecretRead<AccountKey> {
        val items = try { keysOf(account).filter { it.key == key } } catch (_: SecretsUnavailable) { return SecretRead.Unavailable }
        if (items.isEmpty()) return read(SecretItem.Account(Origin.Made, account, key), isExpected, ::AccountKey) { true }
        val answers = items.map { item -> read(item, isExpected = true, ::AccountKey) { it.publicKey == key }.also { if (it is SecretRead.Present) return it } }
        return answers.firstOrNull { it is SecretRead.Unavailable } ?: answers.first()
    }

    /** The keys of [account], and what is known of each. The Start Fresh key that waits for the server is one of them. */
    suspend fun accountKeys(account: ID16): List<SecretItem.Account> = keysOf(account)

    /**
     * The first key of a new account.
     *
     * @throws SecretsUnavailable
     */
    suspend fun storeMade(account: ID16, key: AccountKey) = turn.withLock { storeKey(SecretItem.Account(Origin.Made, account, key.publicKey), key) }

    /**
     * The key of a Start Fresh, before the server is asked. [replaces]: the key that signs the list it is sent on. Null when it was sent before on a list that another key signed:
     * which send lands is not known then, so nothing is ever retired for it. The iPhone says the same with a key that names itself. Called again for the same key, the last word counts.
     *
     * @throws SecretsUnavailable
     */
    suspend fun storePending(account: ID16, key: AccountKey, replaces: Bytes32?) = turn.withLock {
        val item = SecretItem.Account(Origin.Pending, account, key.publicKey, replaces.takeIf { it != key.publicKey })
        val earlier = keysOf(account).filter { it.origin == Origin.Pending && it.key == item.key && it != item }
        storeKey(item, key)
        // The new one first. A death between the two leaves both, and [promote] takes that for "not known".
        if (earlier.isNotEmpty()) secrets.delete(earlier.map { it.name })
    }

    /**
     * A key that a scan brought. One that was made on this phone is that still.
     *
     * @throws SecretsUnavailable
     * @throws StoreRetired
     */
    suspend fun storeJoined(account: ID16, key: AccountKey, lease: SessionLease) = during(lease) {
        storeKey(SecretItem.Account(Origin.Joined, account, key.publicKey), key)
        // It is here again, so the copy that an earlier Sign Out left behind is this key's.
        val debt = SecretItem.OwedJoinedRemoval(account, key.publicKey)
        unwritten -= debt
        if (debt in items()) secrets.delete(listOf(debt.name))
    }

    /** Not a second time when this phone has it, but one that is lost or cannot be read has not. */
    private suspend fun storeKey(item: SecretItem.Account, key: AccountKey) {
        for (there in keysOf(item.account)) if (there.key == item.key && (there == item || there.origin == item.origin && item.origin != Origin.Pending || there.origin == Origin.Made && item.origin == Origin.Joined)) {
            val answer = read(there, isExpected = true, ::AccountKey) { it.publicKey == item.key }
            if (answer is SecretRead.Present) return answer.value.close()
        }
        store(item, key.readSeed { it.clone() })
    }

    /**
     * The server's current list, read just now, is signed by [head]. A Start Fresh key that waited and is that one is the account's now.
     *
     * @throws SecretsUnavailable
     */
    suspend fun promote(account: ID16, head: Bytes32) = turn.withLock {
        val waiting = keysOf(account).filter { it.origin == Origin.Pending && it.key == head }
        val live = firstLive(waiting) ?: return@withLock
        // What a promotion that was cut short has said stands. Two that name different ones: nobody knows which.
        val replaces = keysOf(account).filter { it.origin == Origin.Made && it.key == head }.ifEmpty { waiting }.map { it.replaces }.distinct().singleOrNull()
        // Between the two both are there, and they are the same key.
        live.second.use { key -> store(SecretItem.Account(Origin.Made, account, head, replaces), key.readSeed { it.clone() }) }
        secrets.delete(waiting.map { it.name })
    }

    /** The first of [items] that opens now, with its key, which is the caller's. */
    private suspend fun firstLive(items: List<SecretItem.Account>): Pair<SecretItem.Account, AccountKey>? {
        for (item in items) {
            val answer = read(item, isExpected = true, ::AccountKey) { it.publicKey == item.key }
            if (answer is SecretRead.Present) return item to answer.value
        }
        return null
    }

    // The next phone

    private fun reach(origin: Origin) = when (origin) {
        Origin.Made -> FixedChoices.madeAccountKeyReach
        Origin.Joined -> joinedReach
        Origin.Pending -> KeyReach.ThisPhone
    }

    /** A call that hangs is no answer. */
    private suspend fun <T : Any> asking(work: suspend KeyBackup.() -> T): T = withTimeoutOrNull(wait) { backup.work() } ?: throw BackupUnavailable()

    /** For changes in Block Store. Nobody can call one back, so each goes on when whoever asked for it has gone. */
    private val changes = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** For each entry the last change of it. Until that has ended nobody knows what it leaves there. */
    private val underWay = ConcurrentHashMap<String, Change>()

    private fun isUnderWay(name: String) = underWay[name]?.end?.isCompleted == false

    private class Change(val item: SecretItem.Account, val end: Deferred<Unit>)

    /** @throws BackupUnavailable one of them goes on still */
    private suspend fun awaitChanges(isMeant: (SecretItem.Account) -> Boolean) {
        val meant = underWay.filterValues { isMeant(it.item) }
        withTimeoutOrNull(wait) { meant.values.forEach { it.end.join() } } ?: throw BackupUnavailable()
        meant.forEach { (name, change) -> val _ = underWay.remove(name, change) }
    }

    /** Only within [copies], and only of an entry without a change under way. */
    private suspend fun changing(item: SecretItem.Account, work: suspend KeyBackup.(name: String) -> Unit) {
        val name = BackupEntry.name(item.account, item.key)
        val change = Change(item, changes.async { backup.work(name) })
        underWay[name] = change
        withTimeoutOrNull(wait) { change.end.await() } ?: throw BackupUnavailable()
    }

    /** What is there, and which of it is ours. All that was read is cleared behind [work], and also when nobody waits for it any more. */
    private suspend fun <T> entries(work: suspend (Map<String, ByteArray>, List<BackupEntry>) -> T): T {
        var there = emptyMap<String, ByteArray>()
        val ours = ArrayList<BackupEntry>()
        try {
            val _ = asking { entries().also { there = it } }
            withContext(Dispatchers.IO) { for ((name, content) in there) BackupEntry.read(name, content)?.let { ours += it } }
            return work(there, ours)
        } finally {
            there.values.forEach { it.fill(0) }
            ours.forEach { it.seed.fill(0) }
        }
    }

    /** The debts that this start wrote down. */
    private val ownDebts: MutableSet<SecretItem> = ConcurrentHashMap.newKeySet()

    private suspend fun owed() = items().filter { it is SecretItem.OwedRemoval || it is SecretItem.OwedJoinedRemoval }

    /**
     * Takes [keys] away from this phone, and [debt] says before it which copies must follow: one that cannot be reached now, or is on its way there still, would be
     * forgotten else. Without the record on the disk no key goes.
     */
    private suspend fun leave(debt: SecretItem, keys: List<SecretItem.Account>) {
        ownDebts += debt
        secrets.write(debt.name, debt.kind, ByteArray(Secret.SIZE), replacesUnread = true)
        secrets.delete(keys.map { it.name })
    }

    /** Whether the debt is about copies of this key, wherever that came from. */
    private fun SecretItem.isAbout(item: SecretItem.Account) = when (this) {
        is SecretItem.OwedRemoval -> account == item.account && (key == null || key == item.key)
        is SecretItem.OwedJoinedRemoval -> account == item.account && key == item.key
        else -> false
    }

    private fun SecretItem.isOwed(item: SecretItem.Account) = isAbout(item) && (this !is SecretItem.OwedJoinedRemoval || item.origin == Origin.Joined)

    /**
     * Takes away the copies in Block Store that were to go: at once after [signOut], when nothing waits for it, and in [tidy]. Only what a record names goes. The record
     * goes when a later start finds nothing there any more: a store of this one, or of one that died, may arrive after the delete.
     * The engine calls it outside the gate of the store's folder (05 M6.3), for nobody can sign in while that is held.
     *
     * @throws IOException it is still owed
     */
    suspend fun payCopies() = copies.withLock { payOwed() }

    private suspend fun payOwed() {
        writeDebts()
        val owed = owed()
        if (owed.isEmpty()) return
        // One whose copy is changing now waits, and holds no other back.
        val open = owed.filter { debt -> try { awaitChanges { debt.isAbout(it) }; true } catch (_: BackupUnavailable) { false } }
        entries { _, ours ->
            all(*open.map<SecretItem, suspend () -> Unit> { debt ->
                {
                    val left = ours.filter { debt.isOwed(it.item) }
                    all(*left.map<BackupEntry, suspend () -> Unit> { { changing(it.item) { name -> delete(name) } } }.toTypedArray())
                    if (left.isEmpty()) turn.withLock { if (debt !in ownDebts) secrets.delete(listOf(debt.name)) }
                }
            }.toTypedArray())
        }
        if (open.size < owed.size) throw BackupUnavailable()
    }

    /**
     * Gives a copy of the account's key to Block Store, if its origin allows it, and brings the copy there up to date. Where it came from decides whether it goes. Whether the cloud gets one is a
     * second question, which also needs that cloud to be encrypted from end to end.
     *
     * [head] reads the key that signs an account's current list from the server, now; null when it cannot be read. To make room only a key goes that is not its account's.
     */
    suspend fun backUp(account: ID16, key: Bytes32, head: suspend (ID16) -> Bytes32?): Backup {
        try {
            return copies.withLock {
                // First what is owed, then the key: a debt that is written while the key is in our hands stays for the next time, and takes this copy away too.
                try { payOwed() } catch (_: IOException) { /* What concerns this key is looked at below. */ }
                val (item, live) = turn.withLock {
                    // Of several files of this key one may be lost. One that was made here says more than one of a scan.
                    firstLive(keysOf(account).filter { it.key == key })?.also { (item, live) -> if (isOwed(item, live)) return Backup.Waits }
                } ?: return Backup.Waits
                live.use {
                    if (reach(item.origin) == KeyReach.ThisPhone) return Backup.StaysHere
                    awaitChanges { it.account == account && it.key == key }
                    entries { there, ours -> backUp(item, live, there, ours) { account -> withTimeoutOrNull(wait) { head(account) } } }
                }
            }
        } catch (_: IOException) {
            return Backup.Waits
        }
    }

    /** Closes [key] when its copy was to go, and is not known to be gone. */
    private suspend fun isOwed(item: SecretItem.Account, key: AccountKey): Boolean {
        var isFree = false
        try {
            isFree = owed().none { it.isOwed(item) }
            return !isFree
        } finally {
            if (!isFree) key.close()
        }
    }

    private suspend fun backUp(
        item: SecretItem.Account, live: AccountKey, there: Map<String, ByteArray>, ours: List<BackupEntry>, head: suspend (ID16) -> Bytes32?,
    ): Backup {
        val toCloud = reach(item.origin) == KeyReach.AlsoEncryptedCloud && asking { isCloudEncrypted() }
        // Not before its turn has come, and right before something changes for it.
        val current = head(item.account) ?: return Backup.Waits
        if (current != item.key) return Backup.StaysHere
        val name = BackupEntry.name(item.account, item.key)
        // A phone that made it has stored it, perhaps for the cloud too. As the key of a scan it would go with the next Sign Out.
        if (item.origin == Origin.Joined && ours.any { it.name == name && it.origin == Origin.Made }) return Backup.Kept
        val content = live.readSeed { BackupEntry(item.origin, toCloud, item.account, item.key, it).encoded() }
        var isHandedOver = false
        try {
            if (there[name]?.contentEquals(content) == true) return Backup.Kept
            // What is on its way there needs room too.
            if (name !in there && (there.keys + underWay.keys.filter(::isUnderWay)).size >= FixedChoices.accountKeyBackups) {
                suspend fun isSpent(entry: BackupEntry) = !isUnderWay(entry.name) && head(entry.account).let { it != null && it != entry.key }
                val spent = ours.firstOrNull { isSpent(it) } ?: return Backup.NoRoom
                // The search may have taken long. Both are asked again, and last the one that goes.
                val now = head(item.account) ?: return Backup.Waits
                if (now != item.key) return Backup.StaysHere
                if (!isSpent(spent)) return Backup.Waits
                changing(spent.item) { delete(it) }
            }
            isHandedOver = true
            // It may be read until the change has ended, also when nobody waits for that any more.
            changing(item) { try { store(it, content, toCloud) } finally { content.fill(0) } }
            return Backup.Kept
        } finally {
            if (!isHandedOver) content.fill(0)
        }
    }

    /**
     * Asks Block Store for the key [head] of [account], when this phone has none, and stores it here. An entry counts only when it is exactly that one, and not when it was to go.
     * What is owed of others is not paid here, and nobody waits for it. [SecretRead.Absent]: it has none.
     *
     * @throws StoreRetired
     */
    suspend fun recover(account: ID16, head: Bytes32, lease: SessionLease): SecretRead<AccountKey> {
        var made: AccountKey? = null
        try {
            return withContext(Dispatchers.IO) {
                // Before the entries are read, for a debt goes when its entry has.
                val owed = owed()
                awaitChanges { it.account == account && it.key == head }
                entries { _, ours ->
                    val entry = ours.firstOrNull { it.account == account && it.key == head && reach(it.origin) != KeyReach.ThisPhone && owed.none { debt -> debt.isOwed(it.item) } }
                    if (entry == null) SecretRead.Absent else recovered(entry, lease).also { if (it is SecretRead.Present) made = it.value }
                }
            }
        } catch (_: IOException) {
            return SecretRead.Unavailable
        } catch (error: CancellationException) {
            made?.close()
            throw error
        }
    }

    private suspend fun recovered(entry: BackupEntry, lease: SessionLease): SecretRead<AccountKey> {
        val key = AccountKey(Secret.owning(entry.seed.clone()))
        var isHandedOver = false
        try {
            if (key.publicKey != entry.key) return SecretRead.Absent
            // The account may have been deleted meanwhile.
            isHandedOver = during(lease) { owed().none { it.isOwed(entry.item) }.also { if (it) storeKey(entry.item, key) } }
            return if (isHandedOver) SecretRead.Present(key) else SecretRead.Absent
        } finally {
            if (!isHandedOver) key.close()
        }
    }

    // Going

    /** Tries each, whatever happens to the others, and throws what the first of them threw. */
    private suspend fun all(vararg works: suspend () -> Unit) {
        var first: IOException? = null
        for (work in works) try { work() } catch (error: IOException) { first = first ?: error }
        first?.let { throw it }
    }

    /**
     * Sign Out's part, and the last one: the store and the session file are gone before (docs/plan/05, 2.24). Every key that came by a scan goes, of whatever account, and what belongs to this
     * device. What stays: keys that were made here, those that wait for the server, and what is still owed to it, with the keys of its notes.
     *
     * Also at each start and before each sign-in while nobody is signed in: then what is here has no owner. The session's lease has ended before.
     *
     * It asks Block Store nothing, for nobody signs in before this has ended well: the copies of the keys that go are owed, and [payCopies] takes them away. A copy whose key is not on this
     * phone stays: after a reinstall it is what the person comes back with.
     *
     * @throws SecretsUnavailable something may be left
     */
    suspend fun signOut() = turn.withLock {
        all(
            // What opens the most goes first: the phone may be somebody else's. Without its record no key goes, for then its copy would be forgotten.
            { leaveJoined { true } },
            {
                val leaving = items().filter {
                    when (it) {
                        SecretItem.DeviceKey, SecretItem.Session, SecretItem.PushSecret, SecretItem.CountdownTagKey, is SecretItem.Prekey -> true
                        is SecretItem.Account, SecretItem.EndedSession, is SecretItem.SignOutToken, is SecretItem.ResetProof, is SecretItem.NoteKey, is SecretItem.OwedRemoval, is SecretItem.OwedJoinedRemoval -> false
                    }
                }
                secrets.delete(leaving.map { it.name })
            },
        )
    }

    /**
     * After the server deleted the account: all of its keys and proofs, here and in Block Store. What belongs to this device goes with [signOut].
     *
     * @throws IOException something may be left
     */
    suspend fun forgetAccount(account: ID16) = all({ forgetKeys(account) }, ::payCopies)

    /**
     * What [forgetAccount] does on this phone. It waits for nobody, and the copies in Block Store are owed.
     *
     * @throws SecretsUnavailable something may be left
     */
    suspend fun forgetKeys(account: ID16) = turn.withLock {
        all(
            { leave(SecretItem.OwedRemoval(account, null), keysOf(account)) },
            { secrets.delete(items().filter { it is SecretItem.ResetProof && it.account == account }.map { it.name }) },
        )
    }

    /**
     * The server took this device out of the list of [account]: the key that a scan brought for it serves here no more.
     *
     * @throws SecretsUnavailable something may be left
     */
    suspend fun forgetJoined(account: ID16) = turn.withLock { leaveJoined { it.account == account } }

    /**
     * When the disk takes no record any more and still deletes: they go all the same, and the records are written by [payCopies], as long as this process lives.
     *
     * @throws SecretsUnavailable
     */
    suspend fun deleteJoined(account: ID16) = turn.withLock {
        val joined = items().filterIsInstance<SecretItem.Account>().filter { it.origin == Origin.Joined && it.account == account }
        unwritten += joined.map { SecretItem.OwedJoinedRemoval(it.account, it.key) }
        secrets.delete(joined.map { it.name })
    }

    /** Records of keys that are gone, which the disk has not taken. Touched within [turn]. */
    private val unwritten = LinkedHashSet<SecretItem>()

    private suspend fun writeDebts() = turn.withLock {
        for (debt in unwritten.toList()) {
            ownDebts += debt
            secrets.write(debt.name, debt.kind, ByteArray(Secret.SIZE), replacesUnread = true)
            unwritten -= debt
        }
    }

    private suspend fun leaveJoined(isMeant: (SecretItem.Account) -> Boolean) {
        val joined = items().filterIsInstance<SecretItem.Account>().filter { it.origin == Origin.Joined && isMeant(it) }
        all(*joined.map<SecretItem.Account, suspend () -> Unit> { { leave(SecretItem.OwedJoinedRemoval(it.account, it.key), listOf(it)) } }.toTypedArray())
    }

    /**
     * The server has taken the Start Fresh of this phone that made [key]: the one it replaced signs nothing any more, and goes from here and from Block Store. No list of the
     * server alone is enough for that: only a key of this phone that says itself what it replaced.
     *
     * @throws IOException something may be left
     */
    suspend fun retireReplaced(account: ID16, key: Bytes32) {
        val isRetired = turn.withLock {
            // Two that say different things say nothing.
            val replaced = keysOf(account).filter { it.origin == Origin.Made && it.key == key }.distinctBy { it.replaces }.singleOrNull()?.let { made ->
                // Without the new one nothing is taken away.
                val answer = read(made, isExpected = true, ::AccountKey) { it.publicKey == key }
                if (answer is SecretRead.Present) made.replaces.also { answer.value.close() } else null
            }
            if (replaced == null || replaced == key) return@withLock false
            // Also the one that waited, if a promotion died before it took that away.
            leave(SecretItem.OwedRemoval(account, replaced), keysOf(account).filter { it.key == replaced })
            true
        }
        if (isRetired) payCopies()
    }
}

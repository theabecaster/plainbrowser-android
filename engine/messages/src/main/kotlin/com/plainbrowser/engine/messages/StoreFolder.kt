package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.isThere
import com.plainbrowser.core.browsercore.names
import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.browsercore.syncNames
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The store in this folder, or the session, names another account. It was not used, and nothing of it was written or deleted. Only Sign Out ends this
 * ([StoreFolder.signOut]). A person never reads of another account.
 */
class StoreOfAnotherAccount : Exception("the store is not this account's")

/**
 * This phone is to enroll as a new device, with a new key ([StoreFolder.beginEnrollment]), or that is under way ([StoreFolder.enrollment]). The store may still name the device before. It
 * is never deleted for that: the enrollment takes it over, with all that was not sent.
 */
class NotEnrolled : Exception("this phone is to be enrolled")

/** What [StoreFolder.facts] saw. Null: it cannot be told now. */
data class SeenFolder(val session: SeenSession, val isEraseMarked: Boolean?, val hasOtherFiles: Boolean?)

sealed interface SeenSession {
    /** [isInvalid]: the server has ended it, and the person may sign in again. */
    data class Stored(val account: ID16, val tokenID: String?, val isInvalid: Boolean, val isBanned: Boolean, val servingJoinedKey: String?) : SeenSession {
        /** All of it, as it was read. */
        internal var whole: StoredSession? = null
            private set

        /** Null while an erase is owed, or may be. */
        internal var lease: SignIn? = null

        internal constructor(whole: StoredSession, servingJoinedKey: String?) : this(whole.account, whole.tokenID, whole.isInvalid, whole.isBanned, servingJoinedKey) { this.whole = whole }

        override fun toString() = "Stored"
    }

    data object Nobody : SeenSession

    /** The disk did not give it. Later it may. */
    data object NotNow : SeenSession

    /** It was read, and it is wrong. It never heals. */
    data object Damaged : SeenSession
}

/** What an erase left behind must go before anything happens here ([StoreFolder.settle]). */
class EraseIsOwed : Exception("files of an earlier account are still there")

/**
 * What an account keeps on this phone, and nothing else: signing out empties it. What must outlive Sign Out, such as the token that still has to be
 * ended (docs/plan/05, 2.24), lies beside this folder and never in it. It is under `noBackupFilesDir`: no backup and no move to another phone takes it along.
 *
 * Whoever opens, enrolls or writes the session says for which sign-in ([SignIn]). That is asked and acted on in one turn of [gate]. One that has ended gets
 * [StoreRetired], and nothing has happened. There is one object for each folder in a process.
 *
 * Which device key counts is asked of nobody who calls, for what a caller has seen may be old. The session names it, and [secrets] say in the same turn which one is here.
 */
class StoreFolder(private val folder: File, private val secrets: SessionSecrets) {
    /** Whoever runs in the turn of [folder]. */
    private class Turn(val folder: StoreFolder) : AbstractCoroutineContextElement(Turn) { companion object : CoroutineContext.Key<Turn> }

    /** Whoever is cancelled while it waits here has done nothing. What has begun goes to its end, and says what it did. */
    private val gate = Mutex()
    private var current: SignIn? = null
    private var opened: MessagesStore? = null
    private var lease: AccountStore? = null

    /** The tokens in whose session no key of a scan serves, whatever the disk took of it. Whoever hears of a refusal adds one at once, outside any turn. */
    private val stopped: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Held while a new session takes the place of the one before, and while a stop is said: so a stop comes before that, and is seen, or after it. */
    private val swap = Any()
    private val StoredSession.isStopped get() = tokenID != null && tokenID in stopped

    private val mark = folder.resolve(ERASE_MARK)
    private val damage = StoreDamage(folder)
    private val file = SessionFile(folder.resolve(SESSION))

    private suspend fun <T> turn(body: suspend () -> T): T {
        // It would wait for itself, for good, and Sign Out behind it.
        check(currentCoroutineContext()[Turn]?.folder !== this) { "called in the folder's own turn" }
        return gate.withLock { withContext(NonCancellable) { withContext(Dispatchers.IO + Turn(this@StoreFolder)) { body() } } }
    }

    private suspend fun <T> turn(session: SignIn, body: suspend () -> T): T = turn {
        if (session !== current) throw StoreRetired()
        body()
    }

    // Who is signed in

    /**
     * Who is signed in, for a start. Null: nobody.
     *
     * @throws SessionUnreadable it is not known, which is not "nobody"
     * @throws EraseIsOwed
     */
    suspend fun signedIn(): SignIn? = turn {
        refuseWhileErasing()
        file.read()?.let { leaseOf(it) }
    }

    private fun leaseOf(stored: StoredSession) = current ?: SignIn(stored.account).also { current = it }

    /**
     * What a start finds, seen in one turn. It changes nothing, and throws nothing but a cancel and the call from the folder's own turn.
     *
     * An erase is owed with the mark, and also without one when nobody is signed in and other files are there: on a full disk there was no room for the mark.
     */
    suspend fun facts(): SeenFolder = turn {
        fun <T> tried(look: () -> T): T? = try { look() } catch (_: IOException) { null }
        val session = try {
            file.read()?.let { SeenSession.Stored(it, it.servingJoinedKey.takeIf { _ -> !it.isStopped }) } ?: SeenSession.Nobody
        } catch (error: SessionUnreadable) {
            if (error.isDamaged) SeenSession.Damaged else SeenSession.NotNow
        }
        val isEraseMarked = tried(mark::isThere)
        if (session is SeenSession.Stored && isEraseMarked == false) session.lease = leaseOf(session.whole!!)
        SeenFolder(session, isEraseMarked, tried { folder.names().any { it != ERASE_MARK && it != SESSION } })
    }

    /**
     * [account] signs in, also when its session had ended and it signs in again: then [make] gets what was stored, and the store stays. The server has let no device in for the new session, so
     * the phone enrolls anew, whatever an enrollment before has come to. The sign-in before ends. When there
     * was none, what nobody owns goes first, secrets too: so those of this sign-in are stored after that.
     *
     * [keep] stores the token, for the sign-in that it gets, before the session file names it: a death in between leaves a token without a session, which a start finds and ends at the
     * server. It runs in the folder's turn, so it may not ask the folder for anything and waits for no server. It takes nothing of the sign-in before away: if it throws, or the disk
     * refuses the file after it, that one goes on.
     *
     * @throws StoreOfAnotherAccount somebody else is signed in, and is to be signed out first
     * @throws EraseIsOwed
     * @throws IOException
     */
    suspend fun signIn(account: ID16, keep: suspend (SignIn) -> Unit = {}, make: (StoredSession?) -> StoredSession): SignIn = turn {
        refuseWhileErasing()
        val before = file.read()
        if (before != null && before.account != account) throw StoreOfAnotherAccount()
        val stored = make(before)
        require(stored.account == account && stored.itsDevice == (before?.itsDevice ?: NO_DEVICE)) { "not a session of this account and its device" }
        if (before == null) empty()
        val next = SignIn(account)
        val written = try {
            keep(next)
            // On a full disk the sign-in before goes on.
            takePlace(stored.copy(isEnrolled = false, enrollmentKey = null, enrollmentPrekeys = emptyList()), before)
        } catch (error: Throwable) {
            next.end()
            throw error
        }
        endSession()
        endLease()
        current = next
        // A stop that came since is about the key that this session has now. One that comes from here on is about a session that is gone.
        if (written.servingJoinedKey != null && before?.isStopped == true) stopJoined(written.tokenID!!)
        next
    }

    /**
     * What was stopped in the session [before] does not begin to serve again in [next]. That is asked in the moment in which the file takes its place: a process that dies right after it has no
     * other word of the stop. Only a sign-in that meets a stop between the two writes twice.
     */
    private fun takePlace(next: StoredSession, before: StoredSession?): StoredSession {
        var ready = next
        do {
            if (before?.isStopped == true) ready = ready.withoutJoinedKey()
            var isIn = false
            file.take(file.prepare(ready)) { move ->
                synchronized(swap) {
                    isIn = ready.servingJoinedKey == null || before?.isStopped != true
                    if (isIn) move()
                }
            }
        } while (!isIn)
        return ready
    }

    /** What is remembered of the session. */
    suspend fun stored(session: SignIn): StoredSession = turn(session) { existing() }

    /** Changes what is remembered. [change] gets what holds now. What it says of the device, its key and its enrollment is said by those functions alone. */
    suspend fun update(session: SignIn, change: (StoredSession) -> StoredSession): StoredSession = turn(session) {
        val before = existing()
        val after = change(before)
        require(after.account == before.account && after.itsDevice == before.itsDevice && after.joinCheckpoint == before.joinCheckpoint) { "not a change of this session" }
        if (after != before) file.write(after)
        after
    }

    /**
     * A scan has brought this list, and its key serves from now on, also when it is the one that was stopped before.
     *
     * @throws IOException nothing has changed
     */
    suspend fun scanned(session: SignIn, checkpoint: JoinCheckpoint) = turn(session) {
        val before = existing()
        // The stop ends first: one that comes from here on is about the new key.
        val wasStopped = before.isStopped
        before.tokenID?.let(stopped::remove)
        try { file.write(before.copy(joinCheckpoint = checkpoint, joinRevoked = before.joinRevoked.takeIf { it != checkpoint.key })) } catch (error: IOException) {
            if (wasStopped) stopJoined(before.tokenID!!)
            throw error
        }
    }

    /**
     * The key that a scan brought serves no more in the session of [tokenID], from now on and whether the disk takes it or not. Only a newer scan ends that ([scanned]). It may have to wait while a
     * file is renamed, so it is never called on the main thread.
     */
    fun stopJoined(tokenID: String) { synchronized(swap) { stopped += tokenID } }

    /**
     * Writes that down, and [forget] takes the key of the account away: also one that has no list here, for a scan brings that first. While an erase is owed nothing happens, for that takes both.
     *
     * @throws IOException it is not on the disk. [forget] knows, and has been called all the same.
     */
    suspend fun settleStop(forget: suspend (account: ID16, isWritten: Boolean) -> Unit): Unit = turn {
        val before = if (mark.isThere()) null else file.read()
        if (before == null || before.servingJoinedKey != null && !before.isStopped) return@turn
        val after = before.withoutJoinedKey()
        val failure = try { if (after != before) file.write(after); null } catch (error: IOException) { error }
        forget(before.account, failure == null)
        if (failure != null) throw failure
    }

    private val StoredSession.itsDevice get() = listOf(device, deviceKeyHash, enrollmentKey, isEnrolled)

    private fun existing() = file.read() ?: throw IOException("the session is gone")

    // The store

    /**
     * The store for a session of an enrolled device. The [AccountStore] before it ends. A refusal leaves a store that is in use as it is.
     *
     * The key that the session names has to be on this phone, and the store has to be that key's. When either is not so, for whatever reason, the phone enrolls anew.
     *
     * A store that is gone, or was damaged and is put aside, is not made anew here. It knew which envelopes had been taken in, and without it an old one for this key could come
     * a second time: so the phone enrolls with a new key.
     *
     * @throws EraseIsOwed before anything is opened
     * @throws KeyUnknown nothing has changed
     * @throws NotEnrolled
     */
    suspend fun open(session: SignIn): AccountStore = turn(session) {
        refuseWhileErasing()
        damage.finish(::unenroll)
        val stored = existing()
        if (!stored.isEnrolled) throw NotEnrolled()
        if (!hasKey(stored)) {
            unenroll()
            throw NotEnrolled()
        }
        hand(session, stored.deviceKeyHash)
    }

    /** Whether the key that the session names is on this phone. */
    private suspend fun hasKey(stored: StoredSession): Boolean = when (val here = secrets.phoneKey(isExpected = stored.deviceKeyHash != null)) {
        PhoneKey.Unknown -> throw KeyUnknown()
        PhoneKey.Gone -> false
        is PhoneKey.Here -> here.hash == stored.deviceKeyHash
    }

    /**
     * Before a new device asks the server to take it in. It gets a new key each time, never one that is here: a damaged store may be gone that knew which envelopes were
     * taken in for that. Which key it is, is on the disk before the key itself is stored: a process that dies between the two leaves an enrollment without its key, and
     * [enrollment] does not go on with it. Nothing of the store is touched. [name] names this enrollment for the server.
     *
     * @throws IOException the key is not stored. Then this is called again.
     */
    suspend fun beginEnrollment(session: SignIn, device: ID16, name: String) = turn(session) {
        refuseWhileErasing()
        DeviceKey().use { key ->
            file.write(existing().copy(
                device = device, deviceKeyHash = Crypto.sha256(key.publicKey.raw), enrollmentKey = name, enrollmentPrekeys = emptyList(), isEnrolled = false,
            ))
            // It works for the device before.
            endLease()
            secrets.storeDeviceKey(key, session)
        }
    }

    /**
     * The enrollment that is under way, to go on with. Null: there is none, or it never got its key. Then [beginEnrollment] comes first, before anything goes to the server.
     *
     * @throws KeyUnknown
     */
    suspend fun enrollment(session: SignIn): StoredSession? = turn(session) {
        refuseWhileErasing()
        existing().takeIf { !it.isEnrolled && it.enrollmentKey != null && hasKey(it) }
    }

    /**
     * The store for the transaction that enrolls a device ([enroll]), whatever device it names, made when there is none.
     *
     * @throws NotEnrolled the enrollment [name] was not begun, another one was since, or its key is not here
     * @throws KeyUnknown
     */
    suspend fun openToEnroll(session: SignIn, name: String): AccountStore = turn(session) {
        refuseWhileErasing()
        damage.finish(::unenroll)
        if (!hasKey(underWay(name))) throw NotEnrolled()
        hand(session, null)
    }

    private fun underWay(name: String) = existing().also { if (it.isEnrolled || it.enrollmentKey != name) throw NotEnrolled() }

    /**
     * The store has the device that the enrollment [name] let in: from now on it opens for it.
     *
     * @throws NotEnrolled as [openToEnroll], or the store does not have it
     */
    suspend fun endEnrollment(session: SignIn, name: String) = turn(session) {
        val stored = underWay(name)
        val named = stored.deviceKeyHash ?: throw NotEnrolled()
        if (opened?.inTurn { owner(it, session.account) }?.let(Bytes32::of) != named) throw NotEnrolled()
        file.write(stored.copy(isEnrolled = true, enrollmentKey = null, enrollmentPrekeys = emptyList()))
    }

    private fun refuseWhileErasing() { if (mark.isThere()) throw EraseIsOwed() }

    /** The device that was there is none any more. An enrollment that is under way goes on. */
    private fun unenroll() {
        val stored = existing()
        if (stored.isEnrolled) file.write(stored.copy(isEnrolled = false, device = null, deviceKeyHash = null, enrollmentKey = null, enrollmentPrekeys = emptyList()))
    }

    /** With a [key] the store has to be that key's. Whose store it is, and that the one before gets no more of it, is one turn of the writer: no transaction ends between the two. */
    private suspend fun hand(session: SignIn, key: Bytes32?): AccountStore {
        val before = opened
        val store = before ?: openOnce(isEnrolled = key != null)
        val next = AccountStore(store) { val _ = runCatching { damage.met() } }
        try {
            store.inTurn { db ->
                val hash = owner(db, session.account)
                if (key != null && hash?.let(Bytes32::of) != key) throw NotEnrolled()
                lease?.end()
            }
        } catch (error: Throwable) {
            if (error is DatabaseException && StoreDamage.isDamage(error)) { val _ = runCatching { damage.met() } }
            if (before == null) runCatching { store.close() }.onFailure(error::addSuppressed)
            if (error is NotEnrolled) unenroll()
            throw error
        }
        opened = store
        lease = next
        return next
    }

    /** At the third start in a row that meets damage the store is put aside, and only an enrollment gets a new one. */
    private suspend fun openOnce(isEnrolled: Boolean): MessagesStore = try {
        openWhole()
    } catch (error: DatabaseException) {
        if (!StoreDamage.isDamage(error) || !damage.met()) throw error
        damage.putAside(::unenroll)
        if (isEnrolled) throw NotEnrolled()
        openWhole()
    }

    private suspend fun openWhole(): MessagesStore {
        damage.recall()
        val isSuspected = damage.isSuspected
        val store = MessagesStore.open(folder, damage)
        if (isSuspected) try {
            store.read(StoreDamage::check)
            damage.ended()
        } catch (error: Throwable) {
            runCatching { store.close() }.onFailure(error::addSuppressed)
            throw error
        }
        return store
    }

    // What was not sent

    /**
     * What the store holds that the server has not taken, whether the store is in use or not. It changes nothing: no lease ends, no damage counts, and there is no store afterwards where there was
     * none. Of a damaged one, or one of a newer Plain, it is what can be read. Null: there is no store, it goes already, it is not that of whoever is signed in, or nothing of it can ever be read.
     *
     * @throws IOException it may be read later
     */
    internal suspend fun unsent(): UnsentRows? = turn {
        if (mark.isThere()) return@turn null
        // Of a damaged session nobody can say whose it was, and the store itself says whose it is.
        val signedIn = try { file.read()?.account } catch (error: SessionUnreadable) { if (error.isDamaged) null else throw error }
        try {
            when (val store = opened) {
                null -> if (folder.resolve(MessagesStore.FILE).isThere()) MessagesStore.look(folder) { UnsentRows.of(it, signedIn) } else null
                else -> store.inTurn { UnsentRows.of(it, signedIn) }
            }
        } catch (error: DatabaseException) {
            if (UnsentRows.mayHeal(error)) throw IOException("the store cannot be read now", error) else null
        }
    }

    /** The store has everything that the server has: a damaged one that was put aside is needed no more. */
    suspend fun isWhole(session: SignIn) = turn(session) { val _ = damage.dropCopy() }

    // Going

    /**
     * Sign Out and the account's deletion: the folder is emptied and the secrets go. It needs no store that opens, and what it could not
     * finish is owed: nobody signs in here before a later [settle] ends well.
     *
     * [session] is null when nobody can say who is signed in, and only as long as that is so ([SessionUnreadable]).
     *
     * @throws IOException something is still there. If nothing at all could be written or deleted the session goes on, and this can be called again. Else it is over.
     */
    suspend fun signOut(session: SignIn?) = turn {
        if (if (session == null) !isUnreadable() else session !== current) throw StoreRetired()
        empty()
    }

    private fun isUnreadable() = try { file.read(); false } catch (_: SessionUnreadable) { true }

    /**
     * At each start: ends an erase that was cut short, takes away files and secrets that nobody owns, and a damaged store that was put aside too long
     * ago. If it cannot be read who is signed in, it throws, and nothing is touched.
     */
    suspend fun settle(nowMs: Long) = turn {
        damage.dropOldCopy(nowMs)
        if (mark.isThere() || file.read() == null) empty() else file.dropPrepared()
    }

    private fun endSession() {
        current?.end()
        current = null
    }

    private suspend fun endLease() {
        lease?.retire()
        lease = null
    }

    private suspend fun empty() {
        // First that it is to go is on the disk. On a full one there is no room for the mark: then the session goes, which needs none, and what lies there without it is nobody's.
        // As long as neither is so the person is still signed in, here and at the next start.
        val hadFiles = folder.names().isNotEmpty()
        if (hadFiles && runCatching { mark.replaceText("") }.isFailure) folder.resolve(SESSION).deleteForGood()
        endSession()
        endLease()
        // It may fail to close, and must go all the same.
        val _ = runCatching { opened?.close() }
        opened = null
        // Whatever fails, the rest is tried: a file that stays must keep no name on the lock screen and no key on the phone.
        val failures = ArrayList<Throwable>()
        suspend fun tried(work: suspend () -> Unit) { try { work() } catch (error: Exception) { failures += error } }
        tried(secrets::tracesGo)
        if (hadFiles) tried {
            // With the mark the session goes first as well. Then the log: a log without its database would not open.
            val names = folder.names().filter { it != ERASE_MARK }.sortedBy { if (it == SESSION) 0 else if (it.endsWith("-wal")) 1 else 2 }
            for (name in names) { val _ = folder.resolve(name).deleteTree() }
            if (folder.names().any { it != ERASE_MARK }) throw IOException("the folder of Messages could not be emptied")
            folder.syncNames()
        }
        tried(secrets::signOut)
        failures.firstOrNull()?.let { first ->
            failures.drop(1).forEach(first::addSuppressed)
            throw first
        }
        // The mark goes last: without it the next start would take what is left for a store.
        if (hadFiles) mark.deleteForGood()
    }

    companion object {
        private const val ERASE_MARK = "erase-owed"
        private val NO_DEVICE = listOf(null, null, null, false)
        internal const val SESSION = "session.json"

        /**
         * The hash of the key whose store this is, or null if it is new and nobody's. Enrolling asks once more in the transaction that writes the account's row, so that
         * it never writes over another account.
         *
         * @throws StoreOfAnotherAccount
         */
        internal fun owner(db: Database, account: ID16): ByteArray? {
            val row = db.fetchOne("SELECT account_id, device_key_hash FROM account WHERE id = ?", arguments(1L)) { it.text(0) to it.blob(1)!! } ?: return null
            if (row.first != account.uuidString) throw StoreOfAnotherAccount()
            return row.second
        }
    }
}

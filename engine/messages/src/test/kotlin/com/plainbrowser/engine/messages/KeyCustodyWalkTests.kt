package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.KeyReach
import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.SecretRead
import com.plainbrowser.core.storage.StandInKeys
import com.plainbrowser.engine.messages.KeyCustody.Backup
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import java.util.Collections
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/**
 * Two accounts on one phone, in any order: made here or scanned, signed out, deleted, started fresh, sent again, promoted, retired, backed up, recovered, installed again. The disk is full, Play
 * services refuse, refuse one entry only, or answer late, also after the process that asked. At any look at the disk, the Keystore, Block Store or the server the process dies, whoever asked
 * goes, or another piece of work takes its whole turn.
 *
 * What may never be is in [Fault]. The rules of the end hold once all answers and Plain has started once more.
 */
@ExtendWith(NoFolderFlush::class)
class KeyCustodyWalkTests {
    private enum class Fault(val words: String) {
        LEFT("the copy of a key that has left the phone is still there"),
        LEFT_HERE("a key that was to go is here"),
        GONE("a key that was made here has gone, and nothing says that it was replaced"),
        HEAD("the account's key does not open"),
        COPY("the copy of the account's key has gone"),
        CLOUD("a scanned key was given to the cloud"),
        HELD_UP("what is owed of others holds a recovery up"),
        ROOM("an entry made room on an old word of the server"),
        THREW("an error that nobody expects"),
    }

    private class Wrong(val fault: Fault) : Exception()

    /** [land]: what Play services do in the end, when they do it late. */
    private class Late(val stored: SecretItem.Account?, val land: (Store) -> Unit) { val end = CompletableDeferred<Unit>() }

    private class Store(val there: MutableMap<String, ByteArray>, var before: suspend () -> Unit = {}, var removing: (BackupEntry) -> Unit = {}, var wrong: (Fault) -> Unit = {}) : KeyBackup {
        var isDown = false
        var submitted: () -> Unit = {}
        val refused: MutableSet<String> = Collections.synchronizedSet(HashSet())
        val slow: MutableSet<String> = Collections.synchronizedSet(HashSet())
        val late: MutableList<Late> = Collections.synchronizedList(ArrayList())

        fun ours() = there.toMap().mapNotNull { (name, content) -> BackupEntry.read(name, content) }
        fun land() { for (one in late.toList()) { one.land(this); one.end.complete(Unit) }; late.clear() }

        private suspend fun ask() { before(); if (isDown) throw BackupUnavailable() }
        private suspend fun change(name: String, stored: SecretItem.Account?, work: (Store) -> Unit) {
            if (name in refused) throw BackupUnavailable()
            if (name !in slow) return work(this)
            val one = Late(stored, work).also { late += it }
            submitted()
            before()
            one.end.await()
        }

        override suspend fun entries(): Map<String, ByteArray> { ask(); return there.toMap().mapValues { it.value.clone() } }
        override suspend fun isCloudEncrypted(): Boolean { ask(); return true }
        override suspend fun store(name: String, content: ByteArray, toCloud: Boolean) {
            ask()
            val entry = BackupEntry.read(name, content)!!
            if (entry.origin == Origin.Joined && (toCloud || entry.isInCloud)) wrong(Fault.CLOUD)
            val own = content.clone()
            change(name, entry.item) { it.there[name] = own.clone() }
        }
        override suspend fun delete(name: String) {
            ask()
            there[name]?.let { BackupEntry.read(name, it) }?.let(removing)
            change(name, null) { it.there -= name }
        }
    }

    private class Lease : SessionLease {
        @Volatile var isOver = false
        override fun check() { if (isOver) throw StoreRetired() }
    }

    private class Phone(val folder: File, val keys: StandInKeys, val store: Store)

    private enum class Fate { None, Death, Cancel, Beside }

    /** An account as the server has it. */
    private class Account(val id: ID16) {
        var head: Bytes32? = null

        /** A Start Fresh key that was sent on the list of [on], and is not known to have landed. */
        var pending: Bytes32? = null
        var on: Bytes32? = null
    }

    @TempDir lateinit var temporary: File

    private inner class Walk(private val seed: Int) {
        private val random = Random(seed)
        val story = ArrayList<String>()
        val seen = HashMap<String, Int>()
        private val home = temporary.resolve("walk-$seed")
        private var folders = 0
        private var ids = 0
        private val all = HashMap<Bytes32, AccountKey>()
        private val accounts = ArrayList<Account>()
        @Volatile private var wrong: Fault? = null

        private var phone = Phone(folder(), StandInKeys(), Store(Collections.synchronizedMap(LinkedHashMap())))
        private lateinit var custody: KeyCustody
        private var session: Account? = null
        private var lease = Lease().also { it.isOver = true }
        private var isFull = false

        /** What the engine says again at a start until it has ended well. */
        private var owesSignOut = false
        private val owesDelete = HashSet<ID16>()

        /** Made here, or come back as one that was, and still this phone's. */
        private val held = HashSet<Bytes32>()

        /** Start Fresh keys that a record of this phone has said "not known" of. */
        private val unknown = HashSet<Bytes32>()
        private val replacedBy = HashMap<Bytes32, Bytes32>()

        /** Left the phone, or were to. */
        private val leaving = HashMap<SecretItem.Account, String>()
        private val copied = HashSet<String>()

        private fun folder() = home.resolve("${folders++}").also { it.mkdirs() }
        private fun met(what: String) { seen.merge(what, 1, Int::plus) }
        private fun newKey() = AccountKey().let { key -> all[key.publicKey] = key; key.publicKey }
        private fun word(key: Bytes32?) = key?.let { "k${order.getOrPut(it) { order.size }}" }
        private val order = HashMap<Bytes32, Int>()
        private fun items() = phone.folder.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named)
        private fun keysHere() = items().filterIsInstance<SecretItem.Account>()

        // The moments

        private var fate = Fate.None
        private var until = 0
        @Volatile private var isWatched = false
        private var call: Job? = null
        private var beside: (suspend () -> Unit)? = null
        @Volatile private var dead: Phone? = null
        private val turn get() = KeyCustody::class.java.getDeclaredField("turn").also { it.isAccessible = true }.get(custody) as Mutex

        private fun moment(isBetween: Boolean) {
            if (!isWatched || fate == Fate.None) return
            val at = dying
            if (at != null) { if (!at()) return } else if (--until > 0) return
            when (fate) {
                Fate.Death -> dead = phone.let { old ->
                    val keys = StandInKeys().also { it.there += old.keys.there; it.whileLocked += old.keys.whileLocked }
                    Phone(folder().also { old.folder.copyRecursively(it, overwrite = true) }, keys, Store(Collections.synchronizedMap(LinkedHashMap(old.store.there.toMap()))).also { it.late += old.store.late.toList() })
                }
                Fate.Cancel -> call!!.cancel()
                // Only where the other work could have had the turn: not within one operation of the disk, nor while this one has the turn.
                Fate.Beside -> if (!isBetween || turn.isLocked) return else {
                    isWatched = false
                    runBlocking { beside!!() }
                }
                Fate.None -> {}
            }
            met("$fate")
            story += "  $fate"
            fate = Fate.None
            isWatched = true
        }

        private fun plug(phone: Phone) {
            phone.keys.before = { moment(false) }
            phone.store.before = { moment(true) }
            phone.store.wrong = { wrong = it }
            phone.store.submitted = { if (diesInFlight) until = 1 }
            phone.store.removing = ::removed
            watchDisk { step, file ->
                if (isFull && step == "Write") throw IOException("full")
                if (file.startsWith(phone.folder)) moment(false)
            }
        }

        private fun started(phone: Phone, store: KeyBackup = phone.store) =
            KeyCustody(SealedSecrets("plain.messages", phone.keys, KeyLosses { phone.folder }) { moment(true); phone.folder.resolve("Keys") }, store, KeyReach.AlsoByCable, if (phone.store.slow.isEmpty()) 10.seconds else 40.milliseconds)

        /** Another piece of work of the same process, in one turn. It has a custody of its own, for the first one is in the middle of a step, and asks Block Store nothing. */
        private fun inBetween(work: suspend (KeyCustody) -> Unit): suspend () -> Unit = {
            val other = started(phone, Store(HashMap()).also { it.isDown = true })
            try { work(other) } catch (_: IOException) { /* The engine says it again. */ }
            debts(custody) += debts(other)
        }

        @Suppress("UNCHECKED_CAST")
        private fun debts(custody: KeyCustody) = KeyCustody::class.java.getDeclaredField("ownDebts").also { it.isAccessible = true }.get(custody) as MutableSet<SecretItem>

        /** Null when the process died, else whether it ended well. */
        private var diesInFlight = false

        /** The process dies as soon as the disk looks like this. */
        private var diesWhen: (() -> Boolean)? = null
        private var dying: (() -> Boolean)? = null
        private fun go(what: String, canDie: Boolean = true, meanwhile: (() -> Pair<String, suspend () -> Unit>)? = null, work: suspend (KeyCustody) -> Unit): Boolean? {
            fate = if (!canDie) Fate.None else when (random.nextInt(20)) { in 0..4 -> Fate.Death; 5, 6 -> Fate.Cancel; in 7..11 -> if (meanwhile != null) Fate.Beside else Fate.None; else -> Fate.None }
            until = 1 + (if (random.nextBoolean()) random.nextInt(8) else random.nextInt(40))
            // For this call alone, not for what the next start does.
            dying = diesWhen
            diesWhen = null
            if (dying != null) fate = Fate.Death
            if (diesInFlight) { fate = Fate.Death; until = Int.MAX_VALUE }
            beside = null
            if (fate == Fate.Beside) beside = meanwhile!!().let { (name, work) -> { story += "    $name"; work() } }
            dead = null
            story += what
            val custody = custody
            var error: Throwable? = null
            runBlocking {
                val job = async(Dispatchers.Default, CoroutineStart.LAZY) { runCatching { work(custody) }.onFailure { error = it } }
                call = job
                isWatched = true
                job.join()
                if (job.isCancelled) error = error ?: IOException()
            }
            isWatched = false
            fate = Fate.None
            if (error != null && error !is IOException && error !is StoreRetired && error !is kotlinx.coroutines.CancellationException) {
                story += "$error"
                wrong = Fault.THREW
            }
            val after = dead
            if (after != null) {
                phone.store.land()
                restart(after)
                return null
            }
            look()
            return error == null
        }

        // The rules

        /** [entry] goes, and no debt says so: then it makes room. The last word on it, and the last but one on the key that comes. */
        private val answers = ArrayList<Pair<ID16, Bytes32?>>()
        private var incoming: SecretItem.Account? = null
        private fun removed(entry: BackupEntry) {
            if (items().any { it.owes(entry.item) }) return
            met("room")
            val last = answers.takeLast(2)
            val key = incoming ?: return
            if (last.none { it.first == key.account && it.second == key.key } || last.last().let { it.first != entry.account || it.second == null || it.second == entry.key }) wrong = Fault.ROOM
        }

        private fun look() {
            val here = keysHere()
            for (item in here) if (item.key in replacedBy.values && item.replaces == null && item.origin != Origin.Joined) unknown += item.key
            for (key in held) if (here.none { it.key == key }) {
                val next = replacedBy[key]
                if (next == null || next in unknown || accounts.none { it.head == next }) wrong = wrong ?: Fault.GONE
            }
            lookForCopies { item -> items().none { it.owes(item) } }
            held.removeAll { key -> here.none { it.key == key } }
            val there = phone.store.there.keys.toSet()
            for (account in accounts) account.head?.let { BackupEntry.name(account.id, it) }?.let { if (it in copied && it !in there) wrong = wrong ?: Fault.COPY }
        }

        private fun SecretItem.owes(item: SecretItem.Account) = when (this) {
            is SecretItem.OwedRemoval -> account == item.account && (key == null || key == item.key)
            is SecretItem.OwedJoinedRemoval -> account == item.account && key == item.key
            else -> false
        }

        /** Every key that left has left no copy, or at least a debt. So it is at any moment, and at the end without the debts. */
        private fun lookForCopies(isMeant: (SecretItem.Account) -> Boolean) {
            val here = keysHere().toSet()
            for ((item, why) in leaving) if (item !in here && isMeant(item)) {
                val isThere = phone.store.ours().any { it.account == item.account && it.key == item.key && (why != "signed out" || it.origin == Origin.Joined) }
                if (isThere) { story += "$why ${word(item.key)}"; wrong = wrong ?: Fault.LEFT }
            }
        }

        // The phone

        private fun restart(next: Phone = phone) {
            story += "start"
            val debts = next.folder.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named)
            val late = next.store.late.toList()
            next.store.late.clear()
            for (one in late) {
                val stored = one.stored
                // Later than the first look of this start only what was not owed before: nothing can see the other (docs/decisions.md, E14).
                val isOwed = stored != null && debts.any { it.owes(stored) }
                when {
                    stored == null || isOwed || one.end.isCompleted && !arriving.add(one) || random.nextInt(3) == 0 -> one.land(next.store)
                    random.nextInt(3) != 0 -> { arriving += one; next.store.late += one; met("late of a dead one") }
                }
            }
            next.store.refused.retainAll(phone.store.refused)
            next.store.isDown = phone.store.isDown && random.nextBoolean()
            phone = next
            plug(phone)
            custody = started(phone)
            if (session != null) lease = Lease()
            look()
            settle(true)
        }
        private val arriving = HashSet<Late>()

        private fun settle(canDie: Boolean) {
            if (session == null) { if (signOut(canDie) == null) return }
            for (id in owesDelete.toList()) if (forget(id, canDie) == null) return
            if (!canDie || random.nextInt(5) != 0) { val _ = go("tidy", canDie) { it.tidy() } }
        }

        /** The copy of one that leaves may be the one that does not go, and then somebody else wants theirs back. */
        private fun mayRefuse(leaving: List<SecretItem.Account>) {
            if (random.nextInt(3) != 0) return
            leaving.map { BackupEntry.name(it.account, it.key) }.filter { it in phone.store.there }.randomOrNull(random)?.let { phone.store.refused += it; story += "  its copy is refused"; met("a refused debt") }
        }

        private fun signingOut() {
            session = null
            lease.isOver = true
            owesSignOut = true
            val going = keysHere().filter { it.origin == Origin.Joined }
            for (item in going) leaving[item] = "signed out"
            if (!isQuiet) mayRefuse(going)
        }

        private fun signOut(canDie: Boolean = true): Boolean? {
            signingOut()
            return go("sign out", canDie) { it.signOut(); owesSignOut = false }.also { if (it != true) owesSignOut = true }
        }

        private fun forgetting(id: ID16) {
            owesDelete += id
            val going = keysHere().filter { it.account == id }
            for (item in going) { leaving[item] = "deleted"; held -= item.key }
            if (!isQuiet) mayRefuse(going)
        }

        private fun forget(id: ID16, canDie: Boolean = true): Boolean? {
            forgetting(id)
            return go("forget the account", canDie) { it.forgetAccount(id) }.also { if (it == true) owesDelete -= id }
        }

        private fun retire(account: Account, canDie: Boolean = true) {
            val head = account.head ?: return
            val before = keysHere()
            val _ = go("retire what ${word(head)} replaced", canDie) { it.retireReplaced(account.id, head) }
            retired(before)
        }

        private fun retired(before: List<SecretItem.Account>) {
            val here = keysHere().map { it.key }
            for (item in before) if (item.key !in here && item !in leaving) { leaving[item] = "retired"; met("retired") }
        }

        /** What may take its turn in the middle of another work. */
        private fun meanwhile(): Pair<String, suspend () -> Unit> {
            val account = accounts.random(random)
            return when (random.nextInt(4)) {
                0, 1 -> "sign out" to { signingOut(); inBetween { it.signOut(); owesSignOut = false }() }
                2 -> "the account is deleted" to { account.head = null; account.pending = null; forgetting(account.id); inBetween { it.forgetAccount(account.id) }() }
                else -> "retire" to { val before = keysHere(); account.head?.let { head -> inBetween { it.retireReplaced(account.id, head) }() }; retired(before) }
            }
        }

        private fun ask(id: ID16): Bytes32? {
            moment(true)
            // Another phone starts fresh, just now.
            if (random.nextInt(12) == 0) accounts.random(random).let { if (it.head != null) { it.head = newKey(); it.pending = null; met("another list meanwhile"); story += "    another list" } }
            val answer = if (random.nextInt(25) == 0) null else accounts.firstOrNull { it.id == id }?.head
            answers += id to answer
            return answer
        }

        private fun backUp(account: Account) {
            val item = keysHere().filter { it.account == account.id }.let { here -> here.firstOrNull { it.key == account.head && random.nextInt(6) != 0 } ?: here.randomOrNull(random) } ?: return
            incoming = item
            answers.clear()
            var said: Backup? = null
            val _ = go("back up ${word(item.key)}", meanwhile = ::meanwhile) { said = it.backUp(account.id, item.key, ::ask) }
            incoming = null
            said?.let { met("$it") }
            val name = BackupEntry.name(account.id, item.key)
            if (said == Backup.Kept && phone.store.ours().any { it.name == name && it.origin == Origin.Made }) copied += name
        }

        /** The process dies while Play services have the copy in their hands. */
        private fun dieInFlight(account: Account, leaves: Boolean = random.nextBoolean()) {
            val head = account.head ?: return
            phone.store.slow += BackupEntry.name(account.id, head)
            custody = started(phone).also { debts(it) += debts(custody) }
            diesInFlight = true
            backUp(account)
            diesInFlight = false
            phone.store.slow.clear()
            if (leaves) { val _ = signOut(); val _ = go("pay") { it.payCopies() } }
        }

        private fun recover(account: Account) {
            val head = account.head ?: return
            if (session !== account && !signIn(account)) return
            val name = BackupEntry.name(account.id, head)
            val isOwed = items().any { it.owes(SecretItem.Account(Origin.Joined, account.id, head)) }
            val entry = phone.store.ours().firstOrNull { it.name == name }
            val isClear = !phone.store.isDown && !isFull && !isOwed && entry != null && phone.store.late.isEmpty()
            val others = items().any { it is SecretItem.OwedRemoval || it is SecretItem.OwedJoinedRemoval }
            var said: SecretRead<AccountKey>? = null
            val isDone = go("recover ${word(head)}", meanwhile = ::meanwhile) { said = it.recover(account.id, head, lease) }
            if (said is SecretRead.Present && isDone == true) {
                met("recovered")
                if (others) met("recovered beside a debt")
                if (keysHere().any { it.key == head && it.origin == Origin.Made }) held += head
            } else if (isClear && isDone == true && "  Beside" !in story.takeLast(3) && account.head == head) wrong = wrong ?: Fault.HELD_UP
        }

        private fun signIn(account: Account): Boolean {
            if (session != null || owesSignOut) { if (signOut() != true) return false }
            session = account
            lease = Lease()
            return true
        }

        private fun scan(account: Account) {
            val head = account.head ?: return
            if (!signIn(account)) return
            leaving.keys.removeAll { it.key == head }
            if (go("scan ${word(head)}") { it.storeJoined(account.id, all.getValue(head), lease) } == true) met("scanned")
        }

        private fun create(at: Int) {
            val account = Account(ID16(7u, (++ids).toULong()))
            accounts[at] = account
            val key = newKey()
            if (go("a new account with ${word(key)}") { it.storeMade(account.id, all.getValue(key)) } == true) {
                account.head = key
                held += key
            }
        }

        private fun startFresh(account: Account) {
            val head = account.head ?: return
            if (account.pending != null) return
            val key = newKey()
            replacedBy[head] = key
            if (go("start fresh with ${word(key)} for ${word(head)}") { it.storePending(account.id, all.getValue(key), head) } == true) {
                account.pending = key
                account.on = head
                held += key
            }
        }

        private fun sendAgain(account: Account) {
            val key = account.pending ?: return
            // It says so before it is sent, so the first send may still be the one that lands.
            fun records(origin: Origin) = keysHere().count { it.key == key && it.origin == origin }
            if (random.nextInt(3) != 0) diesWhen = { records(Origin.Pending) == 2 }
            val isSaid = go("send ${word(key)} again") { it.storePending(account.id, all.getValue(key), null) } == true
            if (records(Origin.Pending) == 2) {
                // The first send lands after all, and the phone dies on.
                met("two records of one key")
                land(account)
                if (random.nextBoolean() && account.head == key) {
                    diesWhen = { records(Origin.Pending) == 1 }
                    val _ = go("promote ${word(key)}") { it.promote(account.id, key) }
                }
                promote(account)
                retire(account)
                return
            }
            if (isSaid) { met("sent again"); unknown += key }
            if (isSaid && random.nextBoolean()) lands(account, key) else land(account)
        }

        private fun land(account: Account) { account.pending?.let { if (account.head == account.on) lands(account, it) } }
        private fun lands(account: Account, key: Bytes32) { account.head = key; account.pending = null; story += "${word(key)} lands" }

        private fun promote(account: Account) {
            val head = account.head ?: return
            if (keysHere().none { it.key == head && it.origin == Origin.Pending }) return
            repeat(4) {
                if (go("promote ${word(head)}") { it.promote(account.id, head) } == true) {
                    met("promoted")
                    if (random.nextInt(3) != 0) retire(account)
                    return
                }
                if (account.head != head || random.nextInt(4) == 0) return
            }
        }

        private fun installAgain() {
            if (owesSignOut || owesDelete.isNotEmpty() || phone.store.late.isNotEmpty() || items().any { it is SecretItem.OwedRemoval || it is SecretItem.OwedJoinedRemoval }) return
            story += "installed again"
            session = null
            held.clear()
            leaving.clear()
            for (account in accounts) account.pending = null
            restart(Phone(folder(), StandInKeys(), Store(phone.store.there)))
        }

        private fun trouble() = when (random.nextInt(7)) {
            0 -> { phone.store.isDown = true; story += "Play services are down" }
            1, 2 -> { isFull = true; story += "the disk is full" }
            3, 4 -> { phone.store.there.keys.toList().randomOrNull(random)?.let { phone.store.refused += it; story += "one entry is refused" }; Unit }
            else -> {
                (phone.store.there.keys.toList() + keysHere().map { BackupEntry.name(it.account, it.key) }).randomOrNull(random)?.let { phone.store.slow += it; story += "one entry is slow" }
                // The wait is a start's.
                custody = started(phone).also { debts(it) += debts(custody) }
            }
        }

        private var isQuiet = false
        private fun allWorks() {
            if (phone.store.late.isNotEmpty()) met("late in the next start")
            isFull = false
            phone.store.isDown = false
            phone.store.refused.clear()
            phone.store.slow.clear()
            phone.store.land()
            story += "all works"
            look()
        }

        private fun begin() {
            repeat(2) { at ->
                val account = Account(ID16(7u, (++ids).toULong())).also { accounts += it }
                // What was there before this install.
                if (random.nextInt(3) != 0) repeat(1 + random.nextInt(4)) {
                    val key = newKey()
                    account.head = key
                    if (phone.store.there.size < 4) all.getValue(key).readSeed { BackupEntry(Origin.Made, true, account.id, key, it) .let { entry -> phone.store.there[entry.name] = entry.encoded(); copied += entry.name } }
                } else if (at == 0) account.head = newKey()
            }
            plug(phone)
            custody = started(phone)
        }

        private fun step() {
            val at = random.nextInt(2)
            val account = accounts[at]
            if ((isFull || phone.store.isDown || phone.store.refused.isNotEmpty() || phone.store.slow.isNotEmpty()) && random.nextInt(6) == 0) allWorks()
            when (random.nextInt(31)) {
                0, 1 -> if (account.head == null) create(at)
                2, 3 -> scan(account)
                4 -> { val _ = signOut(); if (random.nextBoolean()) { val _ = go("pay") { it.payCopies() } } else recover(account) }
                5 -> if (account.head != null && random.nextBoolean()) { account.head = null; account.pending = null; story += "the server deletes the account"; val _ = forget(account.id); recover(accounts[1 - at]) }
                6, 7 -> startFresh(account)
                8, 9 -> sendAgain(account)
                10 -> land(account)
                11, 12, 13 -> promote(account)
                14 -> retire(account)
                15, 16, 17, 18, 19 -> backUp(account)
                20, 21 -> recover(account)
                22 -> { val _ = go("pay", meanwhile = ::meanwhile) { it.payCopies() } }
                23 -> trouble()
                24 -> if (random.nextBoolean()) allWorks() else restart()
                25 -> if (random.nextInt(4) == 0) installAgain()
                26 -> { backUp(account); sendAgain(account) }
                // A new list of another phone, scanned at once, and the person signs out right after the death.
                27 -> if (account.head != null) {
                    account.head = newKey()
                    account.pending = null
                    allWorks()
                    scan(account)
                    dieInFlight(account, leaves = true)
                    allWorks()
                }
                // The whole way of a Start Fresh.
                else -> {
                    backUp(account)
                    startFresh(account)
                    if (random.nextInt(3) == 0) sendAgain(account)
                    if (random.nextInt(4) != 0) land(account)
                    promote(account)
                    backUp(account)
                }
            }
        }

        private fun end() {
            isQuiet = true
            allWorks()
            restartQuietly()
            lookForCopies { true }
            for (account in accounts) retire(account, canDie = false)
            restartQuietly()
            lookForCopies { true }
            for (item in keysHere()) if (leaving[item].let { it != null && it != "retired" }) { story += "${leaving[item]} ${word(item.key)}"; wrong = wrong ?: Fault.LEFT_HERE }
            for (account in accounts) account.head?.let { head ->
                if (head in held && runBlocking { custody.accountKey(account.id, head, true) } !is SecretRead.Present) wrong = wrong ?: Fault.HEAD
            }
        }

        private fun restartQuietly() {
            story += "the last start"
            phone.store.land()
            custody = started(phone)
            if (session != null) lease = Lease()
            settle(false)
        }

        /** The first rule that was broken. */
        fun go(): String? {
            try {
                begin()
                repeat(40) {
                    step()
                    wrong?.let { return it.words }
                }
                end()
                return wrong?.words
            } finally {
                val _ = home.deleteRecursively()
            }
        }
    }

    private fun watchDisk(watch: ((String, File) -> Unit)?) { diskWatch = watch?.let { { step, file -> it(step.name, file) } } }

    @AfterEach fun nobodyWatches() = watchDisk(null)

    @Timeout(900)
    @Test fun nothingThatWasToGoStaysAndNothingElseGoes() {
        val seeds = Integer.getInteger("plain.walkSeeds", 200)
        val first = Integer.getInteger("plain.walkFrom", 0)
        val seen = HashMap<String, Int>()
        val wrong = LinkedHashMap<String, Pair<Int, List<String>>>()
        for (seed in first until first + seeds) {
            val walk = Walk(seed)
            val found = walk.go()
            for ((what, count) in walk.seen) seen.merge(what, count, Int::plus)
            if (found != null) wrong[found] = (wrong[found]?.first ?: 0) + 1 to listOfNotNull(wrong[found]?.second, listOf("seed $seed") + walk.story).minBy { it.size }
        }
        println("MET $seen")
        assertEquals("", wrong.entries.joinToString("\n\n") { (what, one) -> "WRONG $what, in ${one.first} of $seeds walks:\n${one.second.joinToString("\n")}" })
        for (what in MET) assertTrue(seen.getOrDefault(what, 0) >= maxOf(1, seeds / 50), "$what: ${seen[what]}, or the walks prove nothing")
    }

    private companion object {
        val MET = listOf("Death", "Cancel", "Beside", "Kept", "Waits", "StaysHere", "room", "retired", "promoted", "scanned", "sent again", "recovered", "recovered beside a debt", "another list meanwhile", "late of a dead one")
    }
}

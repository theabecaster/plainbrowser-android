package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.browsercore.replaceBytes
import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.TreeMap
import java.util.concurrent.CountDownLatch
import kotlin.random.Random
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith

/**
 * Two accounts on one phone that sign in and out, enroll, write, remove and lose keys and stores, for as long as a walk lasts. The process may end at any step on the disk or in
 * the database, the disk may be full at any step, and callers are so slow that what they hold is of an earlier sign-in, enrollment, store or key.
 *
 * The walk keeps books of its own of what must be on the disk ([Books]) and says of each call beforehand how it ends. After a death or on a full disk it is one of the states on the
 * way there, and nothing else. Every state that a phone can be in is the start of a walk ([STARTS]), and [REACHED] is all that has to come up besides: no less, and no more.
 */
@ExtendWith(NoFolderFlush::class)
class StoreWalkTests {
    private enum class Phase { NONE, ENROLLING, ENROLLED }
    private enum class Copy { NONE, KEPT, OWED }

    private enum class Held(val words: String) { NONE("no key"), NAMED("the named key"), ANOTHER("another key") }
    private enum class Kept(val words: String) { NONE("no"), NOBODYS("nobody's"), NAMED_KEYS("the named key's"), ANOTHER_KEYS("another key's"), DAMAGED("damaged") }

    /** Where a walk may begin. [toString] is that of the [Books] for it. */
    private data class Start(val phase: Phase, val key: Held, val store: Kept, val copy: Copy, val isMoving: Boolean = false) {
        override fun toString() = if (isMoving) "$phase, a store is being put aside" else "$phase, ${key.words}, ${store.words} store" + if (copy == Copy.NONE) "" else ", a copy $copy"
    }

    /** An envelope for one key of one account. The server or a restored one may send it again at any time. */
    private data class Envelope(val number: Int, val account: ID16, val key: Bytes32) {
        /** What the store knows it by, which stays when the text goes. */
        val id get() = "envelope $number"
        val text get() = "taken-in-$number-end"
    }

    /** One database. [account] and [key] are its account's row, null if nobody has enrolled in it. */
    private data class Shelf(
        val account: ID16?, val key: Bytes32?, val rows: Set<String>, val isDamaged: Boolean = false,
        /** The envelopes that were taken in. */
        val taken: Set<String> = emptySet(),
        /** What belongs to the device: its place in the queue and the rows held there. */
        val place: Long = 0, val held: Long = 0,
    )

    /** All that is on the disk. With an erase owed, or nobody signed in, what else lies there is nobody's and is not told apart. */
    private data class Books(
        val account: ID16? = null, val name: String = "", val phase: Phase = Phase.NONE, val attempt: String? = null, val named: Bytes32? = null, val key: Bytes32? = null,
        val isErasing: Boolean = false, val store: Shelf? = null, val starts: Int = 0, val copy: Copy = Copy.NONE, val isMoving: Boolean = false,
        /** The token that the session names, and whether something of the account is outside the folder. */
        val token: String? = null, val hasTraces: Boolean = false,
    ) {
        val hasKey get() = key != null && key == named
        fun unenrolled() = if (phase == Phase.ENROLLED) copy(phase = Phase.NONE, attempt = null, named = null) else this
        /** While a store is put aside its files are here or there. */
        fun moving() = copy(isMoving = true, store = null, starts = 0, copy = Copy.OWED)

        override fun toString(): String {
            val held = when { key == null -> "no key"; key == named -> "the named key"; else -> "another key" }
            val shelf = store?.run { when { isDamaged -> "damaged"; key == null -> "nobody's"; key == named -> "the named key's"; else -> "another key's" } } ?: "no"
            return when {
                isErasing -> "an erase is owed"
                account == null -> "nobody"
                isMoving -> "$phase, a store is being put aside"
                else -> "$phase, $held, $shelf store" + (if (copy == Copy.NONE) "" else ", a copy $copy")
            }
        }
    }

    /** How a call ends: [error] or well, with [end] on the disk, and on its way there one of [path]. [then] is what it changes in the process. */
    private class Ending(val error: Class<out Throwable>?, val end: Books, val path: List<Books> = listOf(end), val then: () -> Unit = {}) {
        fun fits(found: Throwable?) = if (error == null) found == null else error.isInstance(found)
    }

    private class Hold(val session: SignIn) {
        val stores = ArrayList<AccountStore>()
        val attempts = ArrayList<String>()
        val hashes = ArrayList<Bytes32>()
    }

    /** One call: [run] does it, and [expect] says how it ends, by the books at the time when it is its turn. */
    private class Call(val name: String, val isLate: Boolean = false, val run: suspend () -> Unit, val expect: () -> Ending)

    private enum class Fault { NONE, DEATH, FULL_ONCE, FULL }

    private class Walk(val random: Random, val base: File, val counts: MutableMap<String, Int>, val longest: MutableMap<String, Int>) {
        val people = listOf(ID16(1u, 1u), ID16(2u, 2u))
        val story = ArrayList<String>()
        var roots = 0
        var root = base.resolve("0").also { val _ = it.mkdirs() }
        val folder get() = root.resolve("Messages")
        lateinit var keys: KeyFile
        lateinit var messages: StoreFolder

        // The books
        var books = Books()
        val holds = ArrayList<Hold>()
        var now: Hold? = null
        /** The one store in hand that may still write. */
        var lease: AccountStore? = null
        var isOpen = false
        var hasCounted = false
        var isDebtKnown = false
        /** Every key there ever was, as the phone keeps it. */
        val seeds = LinkedHashMap<Bytes32, ByteArray>()
        /** Keys that a store knew that is lost: what was taken in for them is forgotten. */
        val spent = HashSet<Bytes32>()
        /** Texts of this account that are not to be in any file. */
        val removed = HashSet<String>()
        /** Every text that this account ever wrote and that was not removed, also in a store that is lost. */
        val written = LinkedHashSet<String>()
        var isUnwiped = false
        private var isWipedByAnOpening = false
        var texts = 0
        var tokens = 0
        var answer: String? = null
        var asksBack = false
        /** The call of the secrets that fails. */
        var stays: String? = null

        fun seen(what: String) { val _ = counts.merge(what, 1, Int::plus) }
        fun <T> Collection<T>.any(): T = random(random)
        /** Nothing goes wrong and nobody is slow. */
        var isCalm = false
        fun chance(of: Int) = !isCalm && random.nextInt(of) == 0
        fun must(isSo: Boolean, why: () -> String) = assertTrue(isSo) { "${why()}\n${story.takeLast(25).joinToString("\n")}" }

        init { begin() }

        /** A new process on what lies there. */
        private fun begin() {
            keys = KeyFile(folder) { call ->
                if (call == stays) throw IOException("it is still there")
                if (call == "ask") holding?.invoke()
                if (asksBack) {
                    // As its own work would, so that a wait for the gate is seen and not shared.
                    val context = currentCoroutineContext().minusKey(Job)
                    val asked = CoroutineScope(context).async { runCatching { messages.signedIn() }.exceptionOrNull() }
                    answer = withTimeoutOrNull(3.seconds) { "${asked.await()?.javaClass?.simpleName}" } ?: "waits for itself"
                }
            }
            messages = StoreFolder(folder, keys)
            now = null
            lease = null
            isOpen = false
            hasCounted = false
            isDebtKnown = false
            for (hold in holds) hold.stores.clear()
        }

        // The disk

        private fun snapshot(): File {
            val place = base.resolve("${++roots}")
            check(root.copyRecursively(place))
            return place
        }

        /** The process ends, and [place] is what it left. What ran on after that is nobody's. */
        suspend fun die(place: File = snapshot()) {
            val (old, left) = messages to root
            val session = now
            fault = Fault.NONE
            root = place
            begin()
            if (session != null) { val _ = runCatching { old.signOut(session.session) } }
            check(left.deleteRecursively())
        }

        private fun raw(rootFile: File): Shelf {
            val isDamaged = rootFile.length() > 0 && rootFile.inputStream().use { it.readNBytes(6) }.decodeToString() != "SQLite"
            if (isDamaged) return Shelf(null, null, emptySet(), true)
            val place = Files.createTempDirectory(base.toPath(), "look").toFile()
            for (end in listOf("", "-wal")) File(rootFile.path + end).let { if (it.exists()) { val _ = it.copyTo(place.resolve(it.name)) } }
            val shelf = kotlinx.coroutines.runBlocking {
                val store = MessagesStore.open(place)
                try { store.read(::shelf) } finally { store.close() }
            }
            check(place.deleteRecursively())
            return shelf
        }

        private fun shelf(db: Database): Shelf {
            val row = db.fetchOne("SELECT account_id, device_key_hash FROM account") { ID16.parse(it.text(0)!!) to Bytes32.of(it.blob(1)!!) }
            return Shelf(
                row?.first, row?.second, db.texts("SELECT account_id FROM friend").filterNotNull().toSet(), false, db.texts("SELECT sender_device FROM replay").filterNotNull().toSet(),
                db.long("SELECT coalesce(sum(queue_committed), 0) FROM account")!!, db.long("SELECT count(*) FROM held_envelope")!!,
            )
        }

        /** What is there, read without asking [messages]. Without [isDeep] nobody looks into the store. */
        fun look(isDeep: Boolean, rootFile: File = root): Books {
            val folder = rootFile.resolve("Messages")
            val key = KeyFile(folder).hash
            fun has(name: String) = folder.resolve(name).exists()
            val hasTraces = KeyFile(folder).traces.exists()
            if (has("erase-owed")) return Books(isErasing = true, key = key, hasTraces = hasTraces)
            val stored = sessionFile(folder).read() ?: return Books(key = key, hasTraces = hasTraces)
            must(stored.tokenID?.let { token(it, rootFile).exists() } != false) { "the session names a token that nobody has" }
            val phase = if (stored.isEnrolled) Phase.ENROLLED else if (stored.enrollmentKey != null) Phase.ENROLLING else Phase.NONE
            val seen = Books(stored.account, stored.profileName, phase, stored.enrollmentKey, stored.deviceKeyHash, key, token = stored.tokenID, hasTraces = hasTraces)
            // The device of an earlier sign-in of the same person keeps its name, and is in no enrollment.
            must((stored.device == null) == (stored.deviceKeyHash == null) && (phase == Phase.NONE || stored.device != null)) { "an enrollment without a device, or a device without its key's name" }
            if (has("damaged-move")) {
                must(has("messages.sqlite") || phase != Phase.ENROLLED) { "the session names a device whose store is gone" }
                return seen.moving()
            }
            val file = folder.resolve("messages.sqlite")
            val copy = if (!has("damaged")) Copy.NONE else if (has("damaged-keep")) Copy.KEPT else Copy.OWED
            if (copy == Copy.KEPT) must(has("damaged/messages.sqlite") && has("damaged/messages.sqlite-wal")) { "a copy without its log" }
            must(file.exists() || !has("messages.sqlite-wal")) { "a log without its database" }
            return seen.copy(
                store = if (!file.exists()) null else if (isDeep) raw(file) else Shelf(null, null, emptySet()),
                starts = folder.resolve("damaged-starts").let { if (it.exists()) it.readText().toInt() else 0 }, copy = copy,
            )
        }

        /** Where a sign-in keeps its token, outside the folder. */
        private fun token(name: String, rootFile: File = root) = rootFile.resolve("tokens/$name")

        /** Every text that was removed is in no file. */
        fun nothingRemovedIsLeft() {
            if (removed.isEmpty() || isUnwiped || books.copy != Copy.NONE || books.isMoving || books.account == null) return
            for (file in folder.walk().filter { it.isFile }) {
                val content = file.readText(Charsets.ISO_8859_1)
                removed.firstOrNull { it in content }?.let { text -> must(false) { "$text is still in ${file.name}" } }
            }
            seen("no removed text is left")
            if (isWipedByAnOpening) seen("an opening empties the log that a death left")
            isWipedByAnOpening = false
        }

        // One call

        private var fault = Fault.NONE
        private var faultAt = 0
        private var steps = 0
        /** Of the [steps] those that need room on the disk. */
        private var writes = 0
        private var left: File? = null

        /** A place where the process may end, and with [isWriting] one where the disk may be full. */
        private fun point(isWriting: Boolean, isOfTheDisk: Boolean = true) {
            val step = steps++
            val write = if (isWriting) writes++ else -1
            when (fault) {
                Fault.NONE -> {}
                Fault.DEATH -> if (step == faultAt) left = snapshot()
                Fault.FULL_ONCE, Fault.FULL -> if (write == faultAt || fault == Fault.FULL && write > faultAt) {
                    hasFailed = true
                    if (isOfTheDisk) throw IOException("no room") else throw DatabaseException(ResultCode.FULL)
                }
            }
        }
        private var hasFailed = false

        /** A transaction on [store] that the process or the disk may leave at each statement. */
        private suspend fun transaction(store: AccountStore, kind: Write = Write.LASTING, body: (Database) -> Unit) {
            try {
                store.write(kind) { db ->
                    db.trace { point(isWriting = false); if ("COMMIT" in it.sql) pause?.invoke(true) }
                    db.afterNextTransaction(onCommit = { point(isWriting = false) })
                    body(db)
                    pause?.invoke(false)
                    point(isWriting = true, isOfTheDisk = false)
                }
            } finally {
                val _ = runCatching { store.write { it.trace(null) } }
            }
        }

        /** Does [call], and looks whether it ended as it had to. */
        suspend fun act(call: Call, isDeath: Boolean = false) {
            fault = if (isDeath) Fault.DEATH else if (call.isLate || !chance(3)) Fault.NONE else listOf(Fault.DEATH, Fault.DEATH, Fault.FULL_ONCE, Fault.FULL).any()
            asksBack = fault == Fault.NONE && chance(10)
            answer = null
            val ofFull = "${call.name}, writing"
            faultAt = random.nextInt((longest[if (fault == Fault.FULL_ONCE || fault == Fault.FULL) ofFull else call.name] ?: 5) + 1)
            steps = 0
            writes = 0
            left = null
            hasFailed = false
            val before = books
            val here = root
            diskWatch = { step, file -> if (file.startsWith(here)) point(step == DiskStep.Write || step == DiskStep.Sync || step == DiskStep.MakeFolder) }
            val end = try { runCatching { call.run() }.exceptionOrNull() } finally { diskWatch = null }
            if (end is AssertionError) throw end
            val _ = longest.merge(call.name, steps, ::maxOf)
            val _ = longest.merge(ofFull, writes, ::maxOf)
            story += "$before\n   ${call.name}${if (call.isLate) " (late)" else ""} [$fault at $faultAt of $steps${if (left != null || hasFailed) ", met" else ""}]: ${end?.javaClass?.simpleName ?: "done"}"
            answer?.let { must(it == "IllegalStateException") { "the secrets ask the folder: $it" }; seen("the secrets ask back") }
            asksBack = false
            when {
                left != null -> died(call, before)
                hasFailed -> failed(call, before, end)
                else -> ended(call, end)
            }
            settleBooks()
        }

        /** What [call] had to leave, by the books of before, and what lies there. */
        private fun expected(call: Call, isDeep: Boolean): Pair<Ending, Books> {
            val found = look(isDeep, left ?: root)
            // The new key is known only when it is there.
            newest = found.named
            val ending = call.expect()
            return ending to if (!isDeep && found.store != null && ending.end.store != null) found.copy(store = ending.end.store) else found
        }
        private var newest: Bytes32? = null

        fun ended(call: Call, end: Throwable?, isDeep: Boolean = chance(6)) {
            val (ending, found) = expected(call, isDeep)
            must(ending.fits(end)) { "${call.name} ends with $end, and not with ${ending.error}\nin $books\n${end?.stackTraceToString()?.take(1_500)}" }
            must(found == ending.end) { "${call.name}: ${difference(found, ending.end)}" }
            books = ending.end
            ending.then()
            seen("${call.name}: ${ending.error?.simpleName ?: "done"}${if (call.isLate) ", late" else ""}")
        }

        private suspend fun died(call: Call, before: Books) {
            val (ending, found) = expected(call, isDeep = true)
            die(left!!)
            must(found == before || found in ending.path || found == ending.end) { "death in ${call.name}: ${difference(found, ending.end)}" }
            books = found
            seen("death in ${call.name}")
        }

        /** On a full disk: whatever it says, the state is one on the way, and if it says that it ended it has, but for the leave of a copy to stay. */
        private suspend fun failed(call: Call, before: Books, end: Throwable?) {
            val (ending, found) = expected(call, isDeep = true)
            val isAsExpected = ending.fits(end)
            must(isAsExpected || end is IOException || end is DatabaseException) { "${call.name} on a full disk: ${end?.stackTraceToString()?.take(1_500)}" }
            must(found == ending.end || ending.end.copy == Copy.KEPT && found == ending.end.copy(copy = Copy.OWED) || (!isAsExpected || ending.error != null) && (found == before || found in ending.path)) {
                "${call.name} on a full disk: ${difference(found, ending.end)}"
            }
            books = found
            seen("full disk in ${call.name}")
            when (call.name) {
                "write", "take in", "remove", "enroll in the store", "update", "whole", "end the enrollment" -> if (isAsExpected) ending.then()
                "sign in" -> if (before.account == null) die() else if (isAsExpected) ending.then()
                "begin an enrollment" -> { if (isAsExpected) ending.then() else if (found != before) lease = null }
                else -> die()
            }
            if (call.name == "sign out") must(isAsExpected) { "a full disk keeps a person from signing out: $end" }
        }

        private fun difference(found: Books, right: Books) = "found $found\n  $found_\n  and not $right".replace(found_, detail(found)) + "\n  ${detail(right)}"
        private val found_ = "<found>"
        private fun detail(of: Books) = of.run { "account=$account name=$name phase=$phase attempt=$attempt named=${named?.hex?.take(6)} key=${key?.hex?.take(6)} erasing=$isErasing store=${store?.run { "${this.account} ${this.key?.hex?.take(6)} $rows damaged=$isDamaged taken=$taken place=$place held=$held" }} starts=$starts copy=$copy moving=$isMoving token=$token traces=$hasTraces" }

        /** What follows from the books for the texts and keys, after each call. */
        private fun settleBooks() {
            books.store?.let { shelf -> everTaken += shelf.taken; written += shelf.rows }
            keys.hash?.let { hash -> if (hash !in seeds) seeds[hash] = keys.file.readBytes() }
            if (books.account == null) { removed.clear(); written.clear(); isUnwiped = false }
            nothingRemovedIsLeft()
            seen("state: $books")
        }

        // The calls

        private fun late() = Ending(StoreRetired::class.java, books)

        private fun open(hold: Hold, attempt: String?): Call {
            val isLate = hold !== now
            val isUnknown = chance(12)
            var store: AccountStore? = null
            val wasOpen = isOpen
            return Call(
                if (attempt == null) "open" else "open to enroll", isLate,
                run = {
                    keys.isUnknown = isUnknown
                    try { store = if (attempt == null) messages.open(hold.session) else messages.openToEnroll(hold.session, attempt) } finally { keys.isUnknown = false }
                },
                expect = { if (isLate) late() else opening(attempt, isUnknown) { hold.stores += store!!; lease = store; isOpen = true; if (!wasOpen) isDebtKnown = books.copy == Copy.OWED } },
            )
        }

        private fun opening(attempt: String?, isUnknown: Boolean, opened: () -> Unit): Ending {
            var at = books
            val path = arrayListOf(at)
            fun go(next: Books) { at = next; path += next }
            fun ends(error: Class<out Throwable>?, then: () -> Unit = {}) = Ending(error, at, path, then)
            /** What was taken in for the key of a device that was enrolled is forgotten. */
            fun aside() {
                if (at.phase == Phase.ENROLLED) spent += at.named!!
                for (each in listOf(at, at.unenrolled())) path += each.moving()
                val gone = at.unenrolled().copy(isMoving = false, store = null, starts = 0)
                path += gone.copy(copy = Copy.OWED)
                go(gone.copy(copy = Copy.KEPT))
            }
            if (at.isMoving) aside()
            if (attempt == null) {
                if (at.phase != Phase.ENROLLED) return ends(NotEnrolled::class.java)
                if (isUnknown) return ends(KeyUnknown::class.java)
                if (!at.hasKey) { go(at.unenrolled()); return ends(NotEnrolled::class.java) }
            } else {
                if (at.phase != Phase.ENROLLING || at.attempt != attempt) return ends(NotEnrolled::class.java)
                if (isUnknown) return ends(KeyUnknown::class.java)
                if (!at.hasKey) return ends(NotEnrolled::class.java)
            }
            if (!isOpen) {
                if (at.store?.isDamaged == true) {
                    val count = if (hasCounted) at.starts else at.starts + 1
                    go(at.copy(starts = count))
                    if (count < 3) return ends(DatabaseException::class.java) { hasCounted = true }
                    path += at.copy(copy = Copy.OWED)
                    path += at.copy(copy = Copy.NONE)
                    aside()
                    if (attempt == null) return ends(NotEnrolled::class.java) { hasCounted = false }
                }
                if (at.store == null) go(at.copy(store = Shelf(null, null, emptySet())))
                go(at.copy(starts = 0))
            }
            if (attempt == null && at.store!!.key != at.named) { go(at.unenrolled()); return ends(NotEnrolled::class.java) }
            return ends(null) { opened(); hasCounted = false; isWipedByAnOpening = isUnwiped; isUnwiped = false }
        }

        private fun beginning(hold: Hold): Call {
            val isLate = hold !== now
            val attempt = "attempt ${random.nextInt(1_000_000)}"
            return Call("begin an enrollment", isLate, run = { messages.beginEnrollment(hold.session, ID16(9u, 9u), attempt) }, expect = {
                if (isLate) late() else {
                    val said = books.copy(phase = Phase.ENROLLING, attempt = attempt, named = newest)
                    if (newest != books.named) must(newest !in seeds) { "a key that was here before" }
                    Ending(null, said.copy(key = newest), listOf(said)) { lease = null; hold.attempts += attempt; hold.hashes += newest!! }
                }
            })
        }

        private fun asking(hold: Hold): Call {
            val isLate = hold !== now
            var underWay: StoredSession? = null
            return Call("ask for the enrollment", isLate, run = { underWay = messages.enrollment(hold.session) }, expect = {
                if (isLate) late() else {
                    must((underWay != null) == (books.phase == Phase.ENROLLING && books.hasKey)) { "the enrollment under way is $underWay" }
                    must(underWay == null || underWay!!.deviceKeyHash == books.key && underWay!!.deviceKeyHash !in spent) { "it would publish a key that is spent" }
                    seen(if (underWay == null) "nothing to go on with" else "an enrollment to go on with")
                    Ending(null, books)
                }
            })
        }

        /** With the key that the session names, or with one that a slow caller has seen before. */
        private fun enrolling(hold: Hold, store: AccountStore): Call {
            val hash = if (chance(5)) hold.hashes.ifEmpty { listOf(Bytes32.of(ByteArray(32))!!) }.any() else books.named ?: Bytes32.of(ByteArray(32))!!
            val isLate = store !== lease
            return Call("enroll in the store", isLate, run = { transaction(store) { enroll(it, newDevice(hold.session.account, hash.raw), 0) {} } }, expect = {
                if (isLate) late() else {
                    val enrolled = books.copy(store = Shelf(books.account, hash, books.store!!.rows, taken = books.store!!.taken))
                    Ending(null, enrolled.paid(), listOf(enrolled, books.paid())) { isDebtKnown = false }
                }
            })
        }

        /** Each write tries again to take away a copy that was to go, if this process knows of it. */
        private fun Books.paid() = if (isDebtKnown) copy(copy = Copy.NONE) else this

        private fun ending(hold: Hold, attempt: String): Call {
            val isLate = hold !== now
            return Call("end the enrollment", isLate, run = { messages.endEnrollment(hold.session, attempt) }, expect = {
                if (isLate) late()
                else if (books.phase != Phase.ENROLLING || books.attempt != attempt || !isOpen || books.store!!.key != books.named) Ending(NotEnrolled::class.java, books)
                else {
                    must(books.named !in spent) { "a device with a key whose history is lost" }
                    Ending(null, books.copy(phase = Phase.ENROLLED, attempt = null))
                }
            })
        }

        private fun updating(hold: Hold): Call {
            val name = "name ${random.nextInt(1_000)}"
            val isLate = hold !== now
            return Call("update", isLate, run = { val _ = messages.update(hold.session) { it.copy(profileName = name) } }, expect = {
                if (isLate) late() else Ending(null, books.copy(name = name))
            })
        }

        /** Whoever holds a store finds the rows of this account, all of them and no other. */
        private fun find(db: Database) {
            val found = shelf(db)
            must(found == books.store) { "a store with $found, where the books have ${books.store}" }
        }

        private fun writing(store: AccountStore): Call {
            val text = "written-${++texts}-end"
            val isLate = store !== lease
            return Call("write", isLate, run = {
                transaction(store) {
                    find(it)
                    // A message has its row on the lock screen, perhaps before it is stored.
                    keys.traces.writeText("x")
                    it.execute("INSERT INTO friend VALUES (?, 'h')", arguments(text))
                }
            }, expect = {
                written += text
                if (isLate) late() else {
                    val shown = books.copy(hasTraces = true)
                    val there = shown.copy(store = books.store!!.run { copy(rows = rows + text) })
                    Ending(null, there.paid(), listOf(there, shown, shown.paid(), books.paid())) { isDebtKnown = false }
                }
            })
        }

        /** Every envelope, and those that this phone ever took in, however often its store was lost since. */
        val envelopes = ArrayList<Envelope>()
        val everTaken = HashSet<String>()

        /**
         * An envelope comes: a new one for the key that the session names, or any that was ever sent to this account. Only the key that is here opens it, and the store says whether it
         * came before.
         */
        private fun taking(store: AccountStore): Call? {
            val isLate = store !== lease
            val named = books.named
            if (!isLate && (books.phase != Phase.ENROLLED || !books.hasKey || books.store?.key != named)) return null
            val account = books.account ?: return null
            val old = envelopes.filter { it.account == account }
            val others = old.filter { it.key != keys.hash }
            val each = if (named == null || !isCalm && old.isNotEmpty() && random.nextInt(4) < (if (others.isEmpty()) 2 else 3)) others.ifEmpty { old }.ifEmpty { return null }.any()
                else Envelope(envelopes.size, account, named).also { envelopes += it }
            val opens = keys.hash == each.key
            var isNew = false
            return Call("take in", isLate, run = {
                if (opens) transaction(store) { db ->
                    isNew = each.id !in db.texts("SELECT sender_device FROM replay")
                    if (isNew) {
                        db.execute("INSERT INTO replay VALUES ('b', ?, ?, 0)", arguments(each.id, byteArrayOf(1)))
                        db.execute("INSERT INTO friend VALUES (?, 'h')", arguments(each.text))
                        db.execute("UPDATE account SET queue_committed = queue_committed + 1")
                        db.execute(
                            "INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at) VALUES (1, 1, 'c', 'b', ?, ?, 0, ?, 0)",
                            arguments(each.id, byteArrayOf(1), byteArrayOf(1)),
                        )
                    }
                } else if (isLate) store.read { }
            }, expect = {
                if (isLate) late() else if (!opens) Ending(null, books) { seen("an envelope for another key") } else {
                    val there = books.store!!
                    if (isNew) must(each.id !in everTaken) { "${each.id} is taken in twice" }
                    val next = if (each.id in there.taken) books else
                        books.copy(store = there.copy(rows = there.rows + each.text, taken = there.taken + each.id, place = there.place + 1, held = there.held + 1))
                    Ending(null, next.paid(), listOf(next, books.paid())) { isDebtKnown = false; if (!isNew) seen("an envelope that came before") }
                }
            })
        }

        private fun reading(store: AccountStore): Call {
            val isLate = store !== lease
            return Call("read", isLate, run = { store.read(::find) }, expect = { if (isLate) late() else Ending(null, books) })
        }

        /** A message is unsent, perhaps one that only a copy has. */
        private fun removing(store: AccountStore): Call {
            val text = written.ifEmpty { setOf("none") }.any()
            val isLate = store !== lease
            return Call("remove", isLate, run = { transaction(store, Write.WIPING) { it.execute("DELETE FROM friend WHERE account_id = ?", arguments(text)) } }, expect = {
                if (isLate) late() else {
                    val end = books.copy(store = books.store!!.run { copy(rows = rows - text) }, copy = Copy.NONE)
                    val path = Copy.entries.flatMap { copy -> if (copy > books.copy && books.copy != Copy.NONE || copy == Copy.NONE || copy == books.copy) listOf(books.copy(copy = copy), end.copy(copy = copy)) else emptyList() }
                    // The process may have ended after the commit, and before the log was emptied.
                    if (left != null && text in books.store!!.rows && text !in look(isDeep = true, left!!).store!!.rows) { removed += text; written -= text; isUnwiped = true }
                    Ending(null, end, path) { removed += text; written -= text; isUnwiped = false; isDebtKnown = false }
                }
            })
        }

        private fun whole(hold: Hold): Call {
            val isLate = hold !== now
            return Call("whole", isLate, run = { messages.isWhole(hold.session) }, expect = {
                if (isLate) late() else Ending(null, books.copy(copy = Copy.NONE), listOf(books.copy(copy = Copy.OWED))) { isDebtKnown = false }
            })
        }

        /** All that may lie there while the folder is emptied. */
        private fun emptying() = listOf(books.key, null).flatMap { key ->
            listOf(books.hasTraces, false).flatMap { listOf(Books(isErasing = true, key = key, hasTraces = it), Books(key = key, hasTraces = it)) }
        }

        private fun nobodyIsIn() { now = null; lease = null; isOpen = false; isDebtKnown = false; hasCounted = false }

        private fun signingOut(hold: Hold): Call {
            val isLate = hold !== now
            val way = if (isLate || !chance(2)) "" else listOf("the secrets stay", "the traces stay", "a file stays", "nothing can be changed").any()
            val stuck = folder.resolve("Attachments")
            if (way == "the traces stay") { keys.traces.writeText("x"); books = books.copy(hasTraces = true) }
            return Call("sign out", isLate, run = {
                stays = when (way) { "the secrets stay" -> "go"; "the traces stay" -> "traces"; else -> null }
                if (way == "nothing can be changed") { val _ = folder.setWritable(false) }
                if (way == "a file stays") { val _ = stuck.mkdirs(); stuck.resolve("photo").writeText("x"); val _ = stuck.setWritable(false) }
                try { messages.signOut(hold.session) } finally {
                    stays = null
                    if (!isLate) { val _ = folder.setWritable(true); val _ = stuck.setWritable(true) }
                }
            }, expect = {
                if (isLate) late()
                // Not even the first step: the person is still in, with a store that works, and can try again.
                else if (way == "nothing can be changed") Ending(IOException::class.java, books) { seen("a Sign Out that cannot begin ends nothing") }
                else if (way != "") Ending(IOException::class.java, Books(isErasing = true, key = books.key.takeIf { way == "the secrets stay" }, hasTraces = way == "the traces stay"), emptying()) { nobodyIsIn(); seen("an erase that fails is owed: $way") }
                else Ending(null, Books(), emptying()) { must(names(folder).isEmpty()) { "after Sign Out there is ${names(folder)}" }; nobodyIsIn() }
            })
        }

        private fun signingIn(account: ID16): Call {
            var session: SignIn? = null
            val token = "token-${++tokens}"
            val isRefused = chance(8)
            return Call("sign in", run = {
                session = messages.signIn(account, keep = {
                    if (isRefused) throw IOException("the token cannot be stored")
                    it.check()
                    token(token).replaceText("x")
                }) { (it ?: StoredSession(account, 1u, 0u, "email")).copy(tokenID = token) }
            }, expect = {
                val then = {
                    arrives(session!!)
                    lease = null
                }
                when (books.account) {
                    null -> if (books.isErasing) Ending(EraseIsOwed::class.java, books)
                    else if (isRefused) Ending(IOException::class.java, Books(), emptying()) { nobodyIsIn(); seen("a token that cannot be stored lets nobody in") }
                    else Ending(null, Books(account = account, token = token), emptying()) { must(names(folder) == listOf("session.json")) { "a new sign-in finds ${names(folder)}" }; then() }
                    account -> if (isRefused) Ending(IOException::class.java, books) { seen("a token that cannot be stored ends nothing") }
                    // The server has let no device in for the new session.
                    else Ending(null, books.copy(token = token, phase = Phase.NONE, attempt = null), then = then)
                    else -> Ending(StoreOfAnotherAccount::class.java, books)
                }
            })
        }

        private fun settling(): Call {
            val isLongAfter = chance(4)
            val time = System.currentTimeMillis() + if (isLongAfter) 8.days.inWholeMilliseconds else 0
            return Call("settle", run = { messages.settle(time) }, expect = {
                if (books.account == null) Ending(null, Books(), emptying()) { nobodyIsIn() }
                else if (books.isMoving || books.copy == Copy.NONE || books.copy == Copy.KEPT && !isLongAfter) Ending(null, books)
                else Ending(null, books.copy(copy = Copy.NONE), listOf(books.copy(copy = Copy.OWED))) { isDebtKnown = false }
            })
        }

        private fun asked(): Call {
            var session: SignIn? = null
            return Call("who is in", run = { session = messages.signedIn() }, expect = {
                if (books.isErasing) Ending(EraseIsOwed::class.java, books) else Ending(null, books) {
                    must(session?.account == books.account) { "${session?.account} is in" }
                    if (session != null && session !== now?.session) arrives(session!!)
                }
            })
        }

        /** What a start asks first, and never an error. */
        private fun lookingAt(): Call {
            var facts: SeenFolder? = null
            return Call("facts", run = { facts = messages.facts() }, expect = {
                val session = books.account?.let { SeenSession.Stored(it, books.token, false, false, null) } ?: SeenSession.Nobody
                val others = names(folder).any { it != "erase-owed" && it != "session.json" }
                // Of an erase that was cut short nobody reads whose it is.
                val right = SeenFolder(if (books.isErasing) facts!!.session else session, books.isErasing, others)
                must(facts == right) { "$facts, and not $right" }
                Ending(null, books)
            })
        }

        private fun arrives(session: SignIn) {
            val hold = Hold(session)
            now?.let { hold.attempts += it.attempts; hold.hashes += it.hashes }
            books.attempt?.let { hold.attempts += it }
            books.named?.let { hold.hashes += it }
            holds += hold
            now = hold
        }

        // What happens to a phone

        /** A phone as another process left it: each state once, so that also those are met which take two accidents in a row. */
        suspend fun begin(state: Start) {
            val account = people.any()
            fun newKey() = DeviceKey().use { key -> keys.save(key); key.hash.also { seeds[it] = keys.file.readBytes() } }
            val (named, other) = newKey() to newKey()
            val key = when (state.key) { Held.NONE -> null; Held.NAMED -> named; Held.ANOTHER -> other }
            if (key == null) keys.file.deleteForGood() else keys.file.replaceBytes(seeds.getValue(key))
            val (attempt, isNamed) = "attempt 0".takeIf { state.phase == Phase.ENROLLING } to (state.phase != Phase.NONE || state.key == Held.NAMED || state.store == Kept.NAMED_KEYS)
            sessionFile(folder).write(StoredSession(
                account, 1u, 0u, "email", device = ID16(9u, 9u).takeIf { isNamed }, deviceKeyHash = named.takeIf { isNamed }, enrollmentKey = attempt, isEnrolled = state.phase == Phase.ENROLLED,
            ))
            val file = folder.resolve("messages.sqlite")
            var shelf: Shelf? = null
            if (state.store != Kept.NONE) {
                val store = MessagesStore.open(folder)
                shelf = Shelf(null, null, emptySet())
                if (state.store != Kept.NOBODYS) {
                    val hash = if (state.store == Kept.ANOTHER_KEYS) DeviceKey().use { it.hash } else named
                    store.write { enroll(it, newDevice(account, hash.raw), 0) {}; it.execute("INSERT INTO friend VALUES ('written-0-end', 'h')") }
                    shelf = Shelf(account, hash, setOf("written-0-end"))
                }
                store.close()
                if (state.store == Kept.DAMAGED) shelf = damaged(file)
            }
            if (state.copy != Copy.NONE) {
                for (name in listOf("messages.sqlite", "messages.sqlite-wal")) folder.resolve("damaged/$name").replaceText("a copy")
                if (state.copy == Copy.KEPT) folder.resolve("damaged-keep").replaceText("")
            }
            if (state.isMoving) folder.resolve("damaged-move").replaceText("")
            // Its store is gone or never knew the key.
            if (state.phase == Phase.ENROLLED && (state.store == Kept.NONE || state.store == Kept.NOBODYS)) spent += named
            books = Books(account, "", state.phase, attempt, named.takeIf { isNamed }, key, store = shelf, copy = state.copy).let { if (state.isMoving) it.moving() else it }
            val found = look(isDeep = true)
            must(found == books) { "the start: ${difference(found, books)}" }
            story += "   it begins there"
            settleBooks()
        }

        /** The head of the file and of its log, so that the texts are still in both. */
        private fun damaged(file: File): Shelf {
            RandomAccessFile(file, "rw").use { it.write(ByteArray(100) { -1 }) }
            RandomAccessFile(File("${file.path}-wal"), "rw").use { it.write(ByteArray(32) { -1 }) }
            return Shelf(null, null, emptySet(), true)
        }

        /** The process ends and another begins. Between the two the store may be damaged or gone, and the key lost, or an older one here. */
        suspend fun restart() {
            die()
            story += "$books\n   another process"
            val shelf = books.store
            if (shelf != null && !shelf.isDamaged && !isUnwiped && chance(5)) {
                val file = folder.resolve("messages.sqlite")
                if (chance(4)) {
                    for (end in listOf("", "-wal", "-shm")) { val _ = File(file.path + end).delete() }
                    books = books.copy(store = null)
                    if (books.phase == Phase.ENROLLED) spent += books.named!!
                    happened("the store is gone")
                } else {
                    books = books.copy(store = damaged(file))
                    happened("the store is damaged")
                }
            }
            if (chance(8)) {
                val older = if (chance(2) && seeds.isNotEmpty()) seeds.keys.any() else null
                if (older == null) { val _ = keys.file.delete() } else keys.file.replaceBytes(seeds.getValue(older))
                books = books.copy(key = older)
                happened(if (older == null) "the key is lost" else "an older key is here")
            }
            if (books.store?.isDamaged == false && books.phase == Phase.ENROLLED && books.hasKey && chance(10)) unreadable()
            if (!chance(6)) act(settling())
            if (chance(3)) act(lookingAt())
            act(asked())
        }

        private fun happened(what: String) { story += "   $what"; seen(what) }

        /** The file cannot be asked for its size, here a link to itself: that is no damage, though a log is there. */
        private suspend fun unreadable() {
            val file = folder.resolve("messages.sqlite")
            val log = folder.resolve("messages.sqlite-wal")
            val away = root.resolve("away")
            val hadLog = log.exists()
            check(file.renameTo(away))
            val _ = Files.createSymbolicLink(file.toPath(), file.toPath())
            if (!hadLog) log.writeText("commits")
            val end = runCatching { messages.open(messages.signedIn()!!) }.exceptionOrNull()
            Files.delete(file.toPath())
            check(away.renameTo(file))
            if (!hadLog) check(log.delete())
            must((end is IOException || end is DatabaseException) && !StoreDamage.isDamage(end)) { "a file that cannot be asked: $end" }
            must(folder.resolve("damaged-starts").exists() == (books.starts > 0)) { "it counts as damage" }
            // The next process knows nothing of it.
            die()
            seen("a file that cannot be asked")
        }

        /** The file of the session no longer says who is signed in. Nothing is touched for that, and Sign Out without a name works. */
        private suspend fun unreadableSession() {
            // A death while a store is put aside leaves it in either of its two places.
            val wasThere = folder.resolve("messages.sqlite").exists()
            must(wasThere == (books.store != null) || books.isMoving) { "a store that is not where it was" }
            folder.resolve("session.json").writeText("{")
            story += "$books\n   nobody can read who is signed in"
            for (question in listOf<suspend () -> Unit>({ val _ = messages.signedIn() }, { messages.settle(System.currentTimeMillis()) }, { val _ = messages.signIn(people.any()) })) {
                val end = runCatching { question() }.exceptionOrNull()
                must(end is SessionUnreadable) { "an unreadable session: $end" }
            }
            must(folder.resolve("messages.sqlite").exists() == wasThere) { "a store goes though nobody knows whose it is" }
            val facts = messages.facts()
            must(facts == SeenFolder(SeenSession.Damaged, false, names(folder).size > 1)) { "an unreadable session: $facts" }
            val end = runCatching { messages.signOut(null) }.exceptionOrNull()
            must(end == null && names(folder).isEmpty() && keys.hash == null && !keys.traces.exists()) { "Sign Out without a name: $end, ${names(folder)}" }
            nobodyIsIn()
            books = Books()
            settleBooks()
            seen("a session that cannot be read")
        }

        /** The copy cannot be deleted for the length of one call, and the disk may be full too. It is owed, and goes with the next write or start. */
        private suspend fun stuckCopy(store: AccountStore) {
            val stuck = folder.resolve("damaged/stuck").also { val _ = it.mkdirs() }
            stuck.resolve("text").writeText("x")
            val _ = stuck.setWritable(false)
            val text = written.ifEmpty { setOf("none") }.any()
            val isFull = chance(2)
            val here = root
            if (isFull) diskWatch = { step, file -> if (file.startsWith(here) && step == DiskStep.Write) throw IOException("no room") }
            val end = try { runCatching { store.write(Write.WIPING) { it.execute("DELETE FROM friend WHERE account_id = ?", arguments(text)) } } } finally { diskWatch = null; val _ = stuck.setWritable(true) }
            story += "$books\n   $text is removed while the copy cannot go${if (isFull) ", on a full disk" else ""}: $end"
            must(end.isSuccess) { "a copy stops the removal: $end" }
            books = books.copy(store = books.store!!.run { copy(rows = rows - text) }, copy = Copy.OWED)
            removed += text
            written -= text
            isDebtKnown = true
            val found = look(isDeep = true)
            must(found == books) { difference(found, books) }
            seen("a copy that is stuck${if (isFull) ", on a full disk" else ""}")
        }

        // The walk

        private fun next(isLate: Boolean): Call? {
            val hold = (if (isLate) holds.filter { it !== now }.ifEmpty { return null }.any() else now)
                ?: return if (chance(4)) settling() else if (books.account != null && !chance(3)) asked() else signingIn(people.any())
            val attempt = if (hold.attempts.isEmpty() || chance(12)) "none" else if (chance(8)) hold.attempts.any() else hold.attempts.last()
            // Mostly on the way to an enrolled device that works, and sometimes anything.
            val store = if (isLate || chance(6)) hold.stores.ifEmpty { null }?.any() else lease
            val way = when {
                // Few of the late ones ever had a store.
                isLate && hold.stores.isNotEmpty() && !chance(4) -> listOf(4, 7, 8, 11, 12).any()
                isLate || chance(3) -> random.nextInt(13)
                books.isMoving -> if (books.phase == Phase.ENROLLING) 1 else 0
                books.phase == Phase.NONE -> 2
                books.phase == Phase.ENROLLED -> if (lease == null) 0 else if (isCalm) 7 else listOf(7, 7, 8, 9, 11, 12, 12, 12, 12).any()
                !books.hasKey -> listOf(2, 3).any()
                lease == null -> 1
                books.store?.key != books.named -> 4
                else -> 5
            }
            return when (way) {
                0 -> open(hold, null)
                1 -> open(hold, attempt)
                2 -> beginning(hold)
                3 -> asking(hold)
                4 -> store?.let { enrolling(hold, it) }
                5 -> ending(hold, attempt)
                6 -> updating(hold)
                7 -> store?.let(::writing)
                8 -> store?.let(::removing)
                9 -> if (chance(3) && !books.isMoving) whole(hold) else signingIn(people.any())
                11 -> store?.let(::reading)
                12 -> store?.let(::taking)
                else -> signingOut(hold)
            }
        }

        suspend fun step() {
            val store = lease
            when {
                // Else a write wipes it, or the person leaves, and no opening ever has to.
                now != null && isUnwiped && !chance(3) -> act(open(now!!, null))
                // By chance alone a death seldom meets a removal that has something to remove.
                store != null && books.store!!.rows.isNotEmpty() && chance(25) -> act(removing(store), isDeath = true)
                now != null && chance(60) -> unreadableSession()
                now != null && chance(7) || now == null && chance(3) -> restart()
                store != null && books.copy != Copy.NONE && !books.isMoving && chance(4) -> stuckCopy(store)
                store != null && chance(6) -> overlap(store)
                now != null && chance(20) -> cancelled(now!!)
                else -> next(isLate = chance(5))?.let { act(it) }
            }
        }

        /** Somebody has the folder while another one comes, waits and is cancelled. That one leaves at once, and has done nothing. */
        private suspend fun cancelled(hold: Hold) = coroutineScope {
            val call = if (books.phase == Phase.ENROLLING) asking(hold) else open(hold, null)
            val inside = CompletableDeferred<Boolean>()
            val go = CompletableDeferred<Unit>()
            fault = Fault.NONE
            left = null
            holding = { val _ = inside.complete(true); go.await() }
            val first = async(Dispatchers.IO) { runCatching { call.run() }.also { val _ = inside.complete(false) } }
            if (inside.await()) {
                val work = listOf<suspend () -> Unit>(
                    { messages.signOut(hold.session) }, { val _ = messages.signIn(hold.session.account) }, { messages.beginEnrollment(hold.session, ID16(9u, 9u), "nobody's") },
                    { val _ = messages.update(hold.session) { it.copy(profileName = "nobody's") } },
                ).any()
                val second = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { work() }
                second.cancel()
                val hasLeft = withTimeoutOrNull(3.seconds) { second.join() } != null
                // Else a fault would wait for whoever is inside, for good.
                val _ = go.complete(Unit)
                must(hasLeft) { "whoever is cancelled waits for a turn that it no longer wants" }
                seen("a caller that is cancelled while it waits")
            }
            val _ = go.complete(Unit)
            holding = null
            val end = first.await().exceptionOrNull()
            if (end is AssertionError) throw end
            story += "$books\n   ${call.name}, and meanwhile somebody is cancelled: ${end?.javaClass?.simpleName ?: "done"}"
            ended(call, end, isDeep = true)
            settleBooks()
        }

        /** What whoever has the folder does while the secrets are asked for the key. */
        @Volatile private var holding: (suspend () -> Unit)? = null

        /**
         * A write is under way, in its body or right before its commit, when another caller comes. Whoever hands the store over or ends its session waits for it, and answers by what
         * is there after it.
         */
        private suspend fun overlap(store: AccountStore) = coroutineScope {
            val hold = now!!
            val write = when (random.nextInt(4)) { 0 -> removing(store); 1, 2 -> enrolling(hold, store); else -> writing(store) }
            val isAtCommit = chance(2)
            val inside = CompletableDeferred<Boolean>()
            val go = CountDownLatch(1)
            fault = Fault.NONE
            left = null
            val attempt = hold.attempts.lastOrNull() ?: "none"
            val other = listOf(
                { open(hold, null) }, { open(hold, null) }, { open(hold, attempt) }, { ending(hold, attempt) }, { beginning(hold) }, { signingOut(hold) }, { signingIn(hold.session.account) }, { updating(hold) },
            ).any()()
            pause = { isCommit -> if (isCommit == isAtCommit) { val _ = inside.complete(true); go.await() } }
            val writer = async(Dispatchers.IO) { runCatching { write.run() }.also { val _ = inside.complete(false) } }
            must(inside.await()) { "the write never began" }
            val before = books
            val second = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { runCatching { other.run() } }
            val _ = withTimeoutOrNull(25) { second.join() }
            val wasFirst = second.isCompleted
            go.countDown()
            val first = writer.await().exceptionOrNull()
            val end = second.await().exceptionOrNull()
            pause = null
            if (first is AssertionError) throw first
            story += "$before\n   ${write.name} [${if (isAtCommit) "at its commit" else "in its body"}]: ${first?.javaClass?.simpleName ?: "done"}, and meanwhile ${other.name}: ${end?.javaClass?.simpleName ?: "done"}"
            val endsIt = other.name in listOf("begin an enrollment", "sign out", "sign in")
            must(first == null || first is StoreRetired && endsIt && !isAtCommit) { "the write that was under way: $first" }
            if (first == null) {
                // In the books it comes first.
                val ending = write.expect()
                books = ending.end
                ending.then()
                if (write.name == "remove" && !wasFirst) seen("a removal meets another caller")
            }
            else if (write.name == "write") books = books.copy(hasTraces = true)
            val hadLease = lease
            ended(other, end, isDeep = true)
            if (end == null && (endsIt || other.name.startsWith("open"))) {
                must(!wasFirst) { "${other.name} did not wait for the write" }
                must(lease !== hadLease) { "the store before is still in hand" }
            }
            seen("overlap: ${other.name}, ${if (first == null) "after the write" else "instead of the write"}")
            settleBooks()
        }

        /** Where a write that is under way waits: in its body, or with true right before its commit. */
        @Volatile private var pause: ((Boolean) -> Unit)? = null

        /**
         * However it went: with room on the disk and one new start, a person can go on, or leave, or somebody else can come. A damaged store does not open yet, and Sign Out works.
         */
        suspend fun aWayOn() {
            isCalm = true
            restart()
            when {
                now == null -> { act(signingIn(people.any())); seen("a way on: sign in") }
                books.store?.isDamaged == true || random.nextInt(2) == 0 -> {
                    act(signingOut(now!!))
                    must(books == Books()) { "nobody can leave" }
                    act(signingIn(people.any()))
                    seen("a way on: sign out")
                }
                else -> {
                    val before = texts
                    for (n in 0 until 12) { if (texts > before) break; next(isLate = false)?.let { act(it) } }
                    must(texts > before) { "nobody can go on" }
                    seen("a way on: go on")
                }
            }
            now?.let { act(signingOut(it)) }
        }
    }

    @Test @Timeout(900) fun whateverComesInWhateverOrderTheBooksAreRight() {
        val counts = TreeMap<String, Int>()
        val longest = HashMap<String, Int>()
        val seeds = Integer.getInteger("plain.walkSeeds", 160)
        // One walk for each kind of fault, by what it says first, so that one run shows them all. After ten walks that met one it is enough.
        val faults = LinkedHashMap<String, String>()
        val first = Integer.getInteger("plain.walkFrom", 1)
        var failed = 0
        // Half of the walks begin with a new phone.
        fun start(seed: Int) = STARTS.getOrNull((seed - 1) % (2 * STARTS.size))
        for (seed in first until first + seeds) if (failed < 10) withStoreFolder { place ->
            val walk = Walk(Random(seed), place, counts, longest)
            try {
                start(seed)?.let { walk.begin(it) }
                repeat(70) { walk.step() }
                walk.aWayOn()
            } catch (error: Throwable) {
                failed++
                val said = error.message.orEmpty()
                val _ = faults.putIfAbsent(said.lineSequence().first().take(60), "walk $seed: ${said.ifEmpty { error.stackTraceToString().take(2_000) }}")
            }
        }
        assertTrue(faults.isEmpty()) { "${faults.size} kinds of faults\n${faults.values.take(8).joinToString("\n\n")}" }
        println(counts.entries.joinToString("\n", "WALK\n") { "${it.value} ${it.key}" })
        val all = REACHED + STARTS.map { "state: $it" }
        // No assertion: of a rule that is broken it says nothing, and must not count when one is broken on purpose (scripts/messages-store-mutants.py).
        // Other seeds may begin with fewer of the states.
        val due = REACHED + (first until first + seeds).mapNotNull(::start).map { "state: $it" }
        check(counts.keys.containsAll(due) && all.containsAll(counts.keys)) { "never reached: ${due - counts.keys}\nreached, and not in the list: ${counts.keys - all}" }
    }

    private companion object {
        /**
         * Every state of a phone with somebody signed in. [Phase.NONE] with the key or the store that the session names: the same person has signed in again.
         */
        val STARTS: List<Start> = Phase.entries.flatMap { phase ->
            val states = Held.entries.flatMap { key -> Kept.entries.flatMap { store -> Copy.entries.map { Start(phase, key, store, it) } } }
            // What the mark of a putting-aside says goes before the rest.
            states + Start(phase, Held.NONE, Kept.DAMAGED, Copy.NONE, isMoving = true)
        }

        private fun each(first: String, vararg last: String) = last.map { first + it }

        /**
         * Everything else that has to come up. No "full disk in whole": it only deletes. No death in a call that reads: it has no step.
         */
        val REACHED: Set<String> = setOf(
            each("state: ", "nobody", "an erase is owed"),
            each("death in ", "open", "open to enroll", "begin an enrollment", "enroll in the store", "end the enrollment", "update", "write", "take in", "remove", "whole", "sign in", "sign out", "settle"),
            each("full disk in ", "open", "open to enroll", "begin an enrollment", "enroll in the store", "end the enrollment", "update", "write", "take in", "remove", "sign in", "sign out", "settle"),
            each("open: ", "done", "NotEnrolled", "KeyUnknown", "DatabaseException", "StoreRetired, late"),
            each("open to enroll: ", "done", "NotEnrolled", "KeyUnknown", "DatabaseException", "StoreRetired, late"),
            each("begin an enrollment: ", "done", "StoreRetired, late"),
            each("ask for the enrollment: ", "done", "StoreRetired, late"),
            each("enroll in the store: ", "done", "StoreRetired, late"),
            each("end the enrollment: ", "done", "NotEnrolled", "StoreRetired, late"),
            each("update: ", "done", "StoreRetired, late"),
            each("write: ", "done", "StoreRetired, late"),
            each("take in: ", "done", "StoreRetired, late"),
            each("read: ", "done", "StoreRetired, late"),
            each("remove: ", "done", "StoreRetired, late"),
            each("whole: ", "done", "StoreRetired, late"),
            each("sign in: ", "done", "IOException", "StoreOfAnotherAccount", "EraseIsOwed"),
            each("sign out: ", "done", "IOException", "StoreRetired, late"),
            each("who is in: ", "done", "EraseIsOwed"),
            each("settle: ", "done"),
            // The open that waits finds the store of the one before, and the write that waits an ended lease.
            each("overlap: ", "open, after the write", "open to enroll, after the write", "end the enrollment, after the write", "update, after the write"),
            each("overlap: begin an enrollment, ", "after the write", "instead of the write"),
            each("overlap: sign in, ", "after the write", "instead of the write"),
            each("overlap: sign out, ", "after the write", "instead of the write"),
            each("a way on: ", "go on", "sign in", "sign out"),
            each("an erase that fails is owed: ", "a file stays", "the secrets stay", "the traces stay"),
            each("a token that cannot be stored ", "lets nobody in", "ends nothing"),
            each("facts: ", "done"),
            listOf(
                "a Sign Out that cannot begin ends nothing", "a session that cannot be read", "a file that cannot be asked", "the secrets ask back",
                "a caller that is cancelled while it waits",
                "a copy that is stuck", "a copy that is stuck, on a full disk", "a removal meets another caller", "no removed text is left", "an opening empties the log that a death left",
                "an enrollment to go on with", "nothing to go on with", "an envelope for another key", "an envelope that came before",
                "the store is damaged", "the store is gone", "the key is lost", "an older key is here",
            ),
        ).flatten().toSet()
    }
}

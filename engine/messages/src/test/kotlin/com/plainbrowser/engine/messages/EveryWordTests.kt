package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** Plain's server without a wire. An answer that is on its way arrives, whatever becomes of the client that asked. */
private class WordServer {
    class Session(val person: Person, val id: ID16) { @Volatile var isOver = false; @Volatile var says = "" }

    val sessions = ConcurrentHashMap<String, Session>()
    val deleted: MutableSet<Person> = ConcurrentHashMap.newKeySet()

    /** What the two questions of the first session get that are on their way from the beginning. */
    val words = List(2) { CompletableDeferred<ApiAnswer>() }
    val waiting = AtomicInteger()
    @Volatile var toDeletion = "yes"

    /** The process that asks through a client of before has died: nothing of it reaches the server. */
    @Volatile var isDead = false

    /** Somebody here has asked for it. */
    @Volatile var isAskedToDelete = false
    @Volatile var before: suspend (String) -> Unit = {}

    fun open(person: Person): Secret {
        val bytes = Random.nextBytes(32)
        sessions[Base64URL.encode(bytes)] = Session(person, ResetProofs.tokenID(bytes)!!)
        return Secret.owning(bytes)
    }

    fun live() = sessions.values.filter { !it.isOver }.mapTo(HashSet()) { it.id }
    /** What ended it first stays the reason, but for the deletion of its account. */
    fun end(session: Session, says: String) { if (!session.isOver || says == DELETED) session.says = says; session.isOver = true }
    fun delete(person: Person) { deleted += person; sessions.values.filter { it.person == person }.forEach { end(it, DELETED) } }
    fun refusal(says: String) = answer(401, """{"error":"session_invalid","message":"m"$says}""")
    private fun answer(status: Int, body: String) = ApiAnswer(AnswerHead(status) { null }, body.toByteArray())

    fun connect() = client { isDead }
    fun connectAnew() = client { false }

    private fun client(isGone: () -> Boolean) = object : PlainApi {
        override suspend fun send(call: ApiCall, limit: Int): ApiAnswer {
            if (call.path.startsWith(WAITING)) { waiting.incrementAndGet(); return words[call.path.removePrefix(WAITING).toInt()].await() }
            before(call.path)
            if (isGone()) throw HttpFailure(HttpFailure.Kind.NOT_CONNECTED)
            val session = sessions.getValue(call.token!!)
            if (session.isOver) return refusal(session.says)
            return when (call.path) {
                "/v1/auth/sign-out" -> { session.isOver = true; answer(204, "") }
                "/v1/account/delete" -> also { isAskedToDelete = true }.let { when (toDeletion) {
                    "bare" -> { end(session, ""); refusal("") }
                    else -> { delete(session.person); if (toDeletion == "lost") throw HttpFailure(HttpFailure.Kind.CONNECTION_LOST) else answer(204, "") }
                } }
                "/v1/account/status" -> answer(200, """{"state":"active"}""")
                "/v1/queue" -> answer(200, """{"rows":[],"head":0,"expired_through":0,"retired_prekeys":[]}""")
                else -> answer(200, "{}")
            }
        }

        override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T {
            val session = sessions.getValue(call.token!!)
            val said = if (session.isOver) refusal(session.says) else answer(200, "")
            return use(object : ApiStream {
                override val head = said.head
                override suspend fun line(): ByteArray? = awaitCancellation()
                override suspend fun rest() = said.body
            })
        }

        override fun close() {}
    }

    companion object {
        const val WAITING = "/v1/unread/"
        const val DELETED = ""","reason":"account_deleted""""
        const val REMOVED = ""","reason":"device_removed""""
    }
}

/**
 * Two accounts, one scan. A person does one thing, and at every step that it takes on the disk and at every look at the folder something else comes in: a word of the server for the session that was
 * there at first, or something that another window does. Soon after it the disk refuses once, or does not. At the end the server is reached and all is paid, and then it is asked of each session
 * who is here, which tokens still serve, which keys can still be used, and what is left of a deleted account. Then once more after a new start.
 *
 * It does not see a departure that is made up for behind the act: of a deletion whose answer was "unknown" it does not ask what became of the sign-ins that were begun before.
 */
@ExtendWith(NoFolderFlush::class)
class EveryWordTests {
    @TempDir lateinit var temporary: File
    private val phones = ConcurrentHashMap<String, Case>()
    private val count = AtomicInteger()

    @AfterEach fun nobodyWatches() = watchDisk(null)

    private enum class Act { NOTHING, SIGNS_IN_AGAIN, SWITCHES, SAYS_NO, SIGNS_OUT, DELETES, DELETES_UNHEARD, DELETES_REFUSED, SCANS }
    private enum class Word { BARE, REMOVED, DELETED, DELETED_THEN_REMOVED, REMOVED_THEN_DELETED, PAYS, BEGINS, ARRIVES, SECOND_ANSWER, SAME_ANSWER, SIGNS_OUT, DELETES }

    /** The disk refuses once, or the process dies there, or from there on the Keystore refuses all, or whoever pays is cancelled. */
    private enum class Fault { NONE, REFUSES, DIES, LOCKS, CANCELS }

    /** The deaths that were planned, that came, and that were judged by what they left. */
    private val deaths = List(3) { AtomicInteger() }

    /** [at]: before the act as a whole, or at that step of it. [after]: the how manieth step after the word is the one of the [fault]. */
    private inner class Case(val act: Act, val word: Word, val at: Int, val fault: Fault, val after: Int, val origin: LifePhone, val ann: Person, val ben: Person, val first: ByteArray, val isScanLate: Boolean = false) {
        override fun toString() = "$act, $word at $at, $fault after $after"
        val phone = origin.copy(temporary.resolve("case-${count.incrementAndGet()}")).also { phones[it.root.name] = this }
        val server = WordServer().also { it.sessions[Base64URL.encode(first)] = WordServer.Session(ann, ResetProofs.tokenID(first)!!) }
        val a1 = server.sessions.values.single()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val steps = AtomicInteger()
        @Volatile var isArmed = false
        @Volatile var saidAt = -1
        @Volatile var failure: Throwable? = null
        @Volatile var given: Job? = null
        lateinit var plain: AccountPhone
        val problems = ArrayList<String>()

        // What was seen when the word came.
        @Volatile var isFirstHere = false
        @Volatile var begunAt = 0L
        @Volatile var isActOver = false

        var before: Standing? = null
        var during: Standing? = null
        var own: Standing? = null
        var arrived: Any? = null
        var answered: Any? = null
        var second: Any? = null
        var secondID: ID16? = null

        /** The file names the next session, and whoever looks at the folder still finds the one before. */
        @Volatile var isBetween = false
        @Volatile private var hasMoved = false

        fun run(kind: String = "", file: File? = null): Boolean {
            if (!isArmed) return false
            val isMoved = hasMoved
            hasMoved = kind == "Move" && file?.name == StoreFolder.SESSION
            // Of the flushes only this one is a step.
            if (kind == "SyncFolder" && !isMoved) return false
            // Before the sign-in goes on: a busy machine may have been slow to hear it.
            if (kind == "SyncFolder" && saidAt >= 0) runBlocking { untilStopped() }
            look()
            val step = steps.incrementAndGet()
            if (saidAt < 0 && step == at) {
                isBetween = kind == "SyncFolder" && act == Act.SIGNS_IN_AGAIN && named() != a1.id.uuidString
                say()
                runBlocking {
                    val _ = withTimeoutOrNull(WAIT) { given!!.join() }
                    if (isBetween) untilStopped()
                }
                return false
            }
            if (saidAt < 0 || step != saidAt + after) return false
            synchronized(hits) {
                // The act may just have ended.
                if (!isArmed || fault == Fault.NONE) return false
                isHit = true
                val name = file?.name.orEmpty().removeSuffix(".new")
                mayHideSession = fault != Fault.REFUSES || file == null || name == StoreFolder.SESSION || SecretItem.named(name) == SecretItem.Session
                when (fault) { Fault.DIES -> dies(); Fault.LOCKS -> isLocked = true; Fault.CANCELS -> given!!.cancel(); else -> {} }
            }
            return fault == Fault.REFUSES
        }

        /** At other steps the thread that would hear it may be the one that waits here. */
        private suspend fun untilStopped() { if (isStop && act == Act.SIGNS_IN_AGAIN && (isFirstHere || isBetween)) until({ "nobody has stopped it" }) { isStopHeard } }

        private val hits = Any()
        @Volatile private var isHit = false

        /** What the fault refused says who is here: the session's file or its token. */
        @Volatile private var mayHideSession = false
        @Volatile private var cause: Exception? = null
        @Volatile private var isLocked = false

        /** What a new process would find now. */
        @Volatile var left: LifePhone? = null
        private val held: MutableSet<ID16> = ConcurrentHashMap.newKeySet()

        private fun look() {
            if (server.isDead) return
            if (decidedAt == 0L && isDecided()) decidedAt = System.nanoTime()
            for (key in keys(phone)) when (key) { is SecretItem.SignOutToken -> held += key.id; is SecretItem.ResetProof -> held += key.id; else -> {} }
        }

        /** The person has gone, or their account has: it is on the disk. */
        private fun isDecided(): Boolean {
            val deletions = try { phone.owed.resolve("deletions.json").readText() } catch (_: IOException) { "" }
            return SecretItem.SignOutToken(a1.id) in keys(phone) || named() == null || "\"debts\":[{" in deletions
        }

        /** By the clock that nothing sets back, or 0. */
        @Volatile var decidedAt = 0L

        private fun dies() {
            look()
            server.isDead = true
            // Others may write meanwhile, and then it is what a moment later is there.
            for (time in 0..<COPIES) if (left == null) left = try { phone.copy(temporary.resolve("${phone.root.name}-died-$time")) } catch (error: Exception) { cause = error; null }
            if (left != null) phones[left!!.root.name] = this
        }

        private fun keys(on: LifePhone = plain.phone) = on.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named)
        private fun named() = try { sessionFile(plain.phone.messages).read()?.tokenID } catch (_: IOException) { null }

        fun say() {
            isFirstHere = named() == a1.id.uuidString
            val giving = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    when (word) {
                        Word.BARE -> hears("")
                        Word.REMOVED -> { server.end(a1, WordServer.REMOVED); hears(a1.says) }
                        Word.DELETED -> { server.delete(ann); hears(WordServer.DELETED) }
                        Word.DELETED_THEN_REMOVED -> { server.delete(ann); hears(WordServer.DELETED); hears(WordServer.REMOVED, 1) }
                        Word.REMOVED_THEN_DELETED -> { server.end(a1, WordServer.REMOVED); hears(a1.says); server.delete(ann); hears(WordServer.DELETED, 1) }
                        Word.PAYS -> plain.account.payOwed()
                        Word.BEGINS -> {
                            during = plain.account.beginSignIn()
                            begunAt = System.nanoTime()
                        }
                        Word.ARRIVES -> arrived = answer(before!!, ben)
                        Word.SAME_ANSWER -> second = tried { plain.account.signIn(own!!, if (act == Act.SIGNS_IN_AGAIN) ann.signedIn else ben.signedIn, ownToken!!.read(Secret::copyOf)) }
                        Word.SECOND_ANSWER -> server.open(ben).let { token -> secondID = token.read { ResetProofs.tokenID(it) }; second = tried { plain.account.signIn(own!!, ben.signedIn, token) } }
                        Word.SIGNS_OUT -> second = tried { plain.account.signOut() }
                        Word.DELETES -> second = tried { plain.account.deleteAccount() }
                    }
                } catch (error: Throwable) {
                    if (fault != Fault.CANCELS || error !is CancellationException) failure = error
                }
            }
            // In this order: whoever sees that it was said waits for it.
            given = giving
            saidAt = steps.get()
            giving.start()
        }

        private suspend fun hears(says: String, at: Int = 0) {
            val _ = server.words[at].complete(server.refusal(says))
            questions[at].join()
        }

        private lateinit var questions: List<Job>
        private suspend fun answer(begun: Standing, person: Person, token: Secret = server.open(person)): Any = tried { plain.account.signIn(begun, person.signedIn, token) }
        private var ownToken: Secret? = null

        private suspend fun tried(work: suspend () -> Any): Any = try { work() } catch (error: IOException) { error }

        private suspend fun act(): Any = when (act) {
            Act.NOTHING -> Unit
            Act.SIGNS_IN_AGAIN -> answer(own!!, ann, ownToken!!.read(Secret::copyOf))
            Act.SWITCHES -> answer(own!!, ben, ownToken!!.read(Secret::copyOf)).also { answered = it }.let { if (it is SignInResult.AsksToSwitch) tried { plain.account.confirm(it.switch) } else it }
            Act.SAYS_NO -> answer(own!!, ben, ownToken!!.read(Secret::copyOf)).also { if (it is SignInResult.AsksToSwitch) plain.account.cancel(it.switch) }
            Act.SIGNS_OUT -> tried { plain.account.signOut() }
            Act.DELETES, Act.DELETES_UNHEARD, Act.DELETES_REFUSED -> tried { plain.account.deleteAccount() }
            Act.SCANS -> tried {
                val lease = (plain.life.who() as? Who.Here)?.lease ?: throw IOException("nobody is here")
                plain.folder.checkpoint(ann.key)
                if (isScanLate) { say(); until("the session goes on after $word") { runCatching { lease.check() }.isFailure } }
                try { plain.custody.storeJoined(ann.id, ann.key, lease) } catch (over: StoreRetired) {
                    isScanRefused = true
                    if (word !in ENDS) throw over
                    throw IOException(over)
                }
            }
        }

        private fun open(on: LifePhone, connect: () -> PlainApi) = AccountPhone(on, connect, server::open).also {
            plain = it
            it.folder.hearsStop = { isStopHeard = true }
            it.folder.looks = { facts -> if (run()) FolderFacts(FolderFacts.Session.NotNow, null, null) else facts }
        }

        private val signsIn get() = act == Act.SIGNS_IN_AGAIN || act == Act.SWITCHES || act == Act.SAYS_NO

        /** How many steps there were. */
        suspend fun play(): Int {
            open(phone, server::connect)
            try {
                server.toDeletion = when (act) { Act.DELETES_UNHEARD -> "lost"; Act.DELETES_REFUSED -> "bare"; else -> "yes" }
                server.before = { if (it == "/v1/account/delete" || word == Word.PAYS) { val _ = run() } }
                phone.keys.before = { if (isLocked) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
                plain.account.start()
                questions = List(2) { at -> scope.launch { val _ = plain.ask("${WordServer.WAITING}$at") } }
                until({ "it was not asked" }) { server.waiting.get() == 2 }
                if (signsIn) { own = plain.account.beginSignIn(); ownToken = server.open(if (act == Act.SIGNS_IN_AGAIN) ann else ben) } else before = plain.account.beginSignIn()
                isArmed = true
                if (at == 0) { say(); given!!.join() }
                val result = act()
                isActOver = true
                val all = steps.get()
                if (saidAt < 0) { say(); if (at > all) isLate = true }
                given!!.join()
                synchronized(hits) { isArmed = false; isLocked = false }
                failure?.let { throw it }
                ownToken?.close()
                if (fault == Fault.DIES) deaths[0].incrementAndGet()
                if (server.isDead) afterDeath() else tail(result)
                return all
            } finally {
                plain.close()
                scope.cancel()
                phones -= phone.root.name
                phone.root.deleteRecursively()
                left?.let { phones -= it.root.name; it.root.deleteRecursively() }
            }
        }

        private var isLate = false
        var isScanRefused = false
            private set
        @Volatile private var isStopHeard = false

        /** The tokens that never came to the disk nobody can end any more, and they end by themselves. */
        private suspend fun afterDeath() {
            deaths[1].incrementAndGet()
            val left = left ?: return check(false, "nobody could look at what a death left: $cause")
            plain.close()
            for (one in server.sessions.values) if (one.id !in held && one.id != a1.id) one.isOver = true
            server.toDeletion = "yes"
            open(left, server::connectAnew)
            plain.account.start()
            // A session that goes on as it was hears again that its token is refused. A new one hears nothing, so it had to know.
            if (isStop && isFirstHere && here()?.first != a1.id) check(!serves(), "after a death the key serves in the next session")
            ends(", after a death")
            plain.close()
            open(left, server::connectAnew)
            plain.account.start()
            ends(", after a death and one start more")
            deaths[2].incrementAndGet()
        }

        private val isStop get() = word in listOf(Word.BARE, Word.REMOVED)

        private suspend fun tail(result: Any) {
            // The disk refused the yes, and she says it once more.
            var result = result
            showsWhatIs("", result)
            val hasLeft = act == Act.SIGNS_OUT && (result !is IOException || SecretItem.SignOutToken(a1.id) in keys())
            val asked = answered as? SignInResult.AsksToSwitch
            if (act == Act.SWITCHES && result is IOException && asked != null) result = tried { plain.account.confirm(asked.switch) }
            var late = before.takeIf { word != Word.ARRIVES }?.let { answer(it, ben) }
            if (late is IOException) {
                // Something could not be read yet, and now it can.
                comesBack()
                late = answer(before!!, ben)
            }
            var later = during?.let { answer(it, ben) }
            if (later is IOException) {
                comesBack()
                later = answer(during!!, ben)
            }
            val isBegunBefore = decidedAt == 0L || begunAt < decidedAt
            for (one in listOf(arrived, second, late, later)) if (one is SignInResult.AsksToSwitch) plain.account.cancel(one.switch)
            val isDone = result !is IOException
            // The scan is over before anybody asks what became of its session.
            if (act == Act.SCANS && isDone && at == 0 && word == Word.BARE) check(serves(), "the key of the new scan does not serve")
            if (act == Act.SIGNS_IN_AGAIN && result == SignInResult.Done && isLate && isStop) check(serves(), "a word for the session of before took the key")
            if (isStop && (isFirstHere || isBetween) && (act != Act.SCANS || isLate)) check(!serves(), "the key serves after a refusal")
            val isOwn = server.isAskedToDelete && result == DeletionAnswer.Deleted
            if (hasLeft || isOwn) {
                check(late == null || late == SignInResult.TooLate, "a sign-in of before it was taken: $late")
                check(later == null || !isBegunBefore || later == SignInResult.TooLate, "a sign-in that began before it was decided was taken: $later")
            }
            if (act == Act.NOTHING && isDeletion) check(late == SignInResult.Done, "the server's word ended a sign-in: $late")
            if (act == Act.DELETES_REFUSED && result == DeletionAnswer.Refused) check(!serves(), "the key serves after a deletion was refused with the token")
            if (word == Word.SECOND_ANSWER || word == Word.SAME_ANSWER) check(!isTaken(second) || !isTaken(answered ?: result), "a beginning took two answers: $second")
            if (act in listOf(Act.DELETES, Act.DELETES_UNHEARD, Act.DELETES_REFUSED) && result == DeletionAnswer.Deleted) check(ann in server.deleted, "nobody deleted it")
            if (act == Act.SWITCHES && result == Unit && (word in listOf(Word.BARE, Word.REMOVED) || isDeletion)) check((plain.life.who() as? Who.Here)?.account == ben.id, "she said yes to Ben")
            if (word == Word.SECOND_ANSWER && isTaken(answered ?: result)) check(here()?.first != secondID, "the second answer is here")
            if (act == Act.SCANS && isDone && (at == 0 && word == Word.BARE || word == Word.BEGINS)) {
                // Behind nobody asks for the status, so the session goes on, and what is owed is paid.
                plain.account.payOwed()
                check(serves(), "the key of the new scan is gone")
            }
            ends("")
            plain.close()
            open(phone, server::connect)
            plain.account.start()
            ends(", after a new start")
            plain.close()
            // A copy that is on its way to Block Store ends by itself.
            for (time in 0..SETTLES) if (hasOpenSecret()) delay(10)
            check(!hasOpenSecret(), "a secret stays open")
        }

        private fun hasOpenSecret() = phone.keys.opened.toList().any { secret -> secret.any { it != 0.toByte() } }
        private val isDeletion get() = word in listOf(Word.DELETED, Word.DELETED_THEN_REMOVED, Word.REMOVED_THEN_DELETED)

        /** Before anybody comes back or asks again: what shows is what is here, with the reason of its end. */
        private suspend fun showsWhatIs(whenever: String, result: Any) {
            var wrong: String? = null
            for (time in 0..SETTLES) {
                wrong = whatIsWrong(result) ?: return
                delay(10)
            }
            check(false, "$wrong$whenever")
        }

        private suspend fun whatIsWrong(result: Any): String? {
            val who = plain.life.who()
            val (state, ended) = plain.state to plain.ended
            // A look that was refused is no answer, and whoever comes back looks again.
            if (mayHideSession && fault != Fault.CANCELS && (state == AccountState.LOADING || state == AccountState.SIGN_IN_AGAIN && ended == null)) return null
            val said = "shows $state for $ended, here $who"
            // What the disk refused is known in this process all the same, and only this word can have said it.
            val isKeptOnly = isHit && fault != Fault.CANCELS && (isDeletion || word == Word.REMOVED)
            return when (who) {
                is Who.Here -> if (who.isOver) said.takeIf { state != AccountState.SIGN_IN_AGAIN || ended != plain.folder.folder.stored(who.lease as SignIn).ended } else
                    said.takeIf { !(state in listOf(AccountState.READY, AccountState.SETTING_UP) && ended == null) && !(isKeptOnly && who.account == ann.id && (state == AccountState.SIGNED_OUT && isDeletion || state == AccountState.SIGN_IN_AGAIN && ended == SessionEnd.REMOVED)) }
                Who.Nobody -> {
                    // She was here when the word came, and did not leave by herself.
                    val isNews = isDeletion && act in listOf(Act.NOTHING, Act.SCANS, Act.SIGNS_IN_AGAIN)
                    said.takeIf { state != AccountState.SIGNED_OUT || isNews && ended != SessionEnd.DELETED || !isDeletion && ended != null } ?: "says that it was deleted".takeIf { result == DeletionAnswer.Deleted && word == Word.PAYS && ended != null }
                }
                else -> said.takeIf { !isHit }
            }
        }

        private fun check(isSo: Boolean, what: String) { if (!isSo) problems += what }

        private fun isTaken(result: Any?) = result == SignInResult.Done || result is SignInResult.AsksToSwitch

        private suspend fun serves(): Boolean = try { serves0() } catch (_: IOException) { false } catch (_: EraseIsOwed) { false }
        private suspend fun serves0(): Boolean {
            if (plain.life.who() !is Who.Here) return false
            return (plain.folder.folder.facts().session as? SeenSession.Stored)?.servingJoinedKey == ann.key.publicKey.hex && keys().any { it is SecretItem.Account && it.origin == Origin.Joined && it.key == ann.key.publicKey }
        }

        private suspend fun here(): Pair<ID16, Person>? {
            val who = plain.life.who() as? Who.Here ?: return null
            if (who.isOver) return null
            return ID16.parse(plain.folder.folder.stored(who.lease as SignIn).tokenID!!)!! to Person.of(who.account)
        }

        private suspend fun ends(whenever: String) {
            repeat(2) { plain.account.payOwed() }
            comesBack()
            val _ = plain.ask("/v1/any")
            plain.account.payOwed()
            // What runs behind may take a moment more.
            val before = problems.size
            for (time in 0..SETTLES) {
                while (problems.size > before) problems.removeLast()
                judge(whenever)
                if (problems.size == before) return
                delay(10)
                plain.account.payOwed()
            }
        }

        /** She leaves Plain and comes back. */
        private suspend fun comesBack() {
            plain.account.setActive(false)
            plain.account.setActive(true)
            plain.account.payOwed()
        }

        private suspend fun judge(whenever: String) {
            val here = try { if (whenever == "" && plain.state == AccountState.SIGN_IN_AGAIN) null else here() } catch (error: IOException) { return check(false, "nobody can say who is here: $error$whenever") } catch (_: EraseIsOwed) { return check(false, "an erase is owed$whenever") }
            // Another one of the same person waits in the vault for its question, and so does one that was refused without a word. The next start asks.
            val waiting = if (whenever != "") emptyList() else keys().mapNotNull { key -> (key as? SecretItem.ResetProof)?.takeIf { it.account == (here?.second ?: ann).id }?.id } +
                listOfNotNull(plain.custody.token(SecretItem.Session)?.use { it.id }).filter { here != null }
            check(server.live() - (waiting - setOfNotNull(here?.first)) == setOfNotNull(here?.first), "serve: ${server.live().size}, here: ${here?.second}$whenever")
            check(plain.life.who().let { it is Who.Nobody || it is Who.Here }, "who: ${plain.life.who()}$whenever")
            if (whenever != "") check(!plain.phone.messages.resolve("${StoreFolder.SESSION}.new").exists(), "a session that was prepared is left$whenever")
            // What the disk refused of an erase or a deletion is owed, and the next start pays it.
            val isOwed = plain.notes.deletions().debts.isNotEmpty() || plain.folder.facts().isEraseOwed != false
            check(whenever == "" || !isOwed, "something is owed$whenever")
            if (ann in server.deleted && !isOwed) {
                check(here?.second != ann && (plain.life.who() as? Who.Here)?.account != ann.id, "the deleted one is here$whenever")
                for (key in keys()) if (key is SecretItem.Account && key.account == ann.id) check(false, "a key (${key.origin}) of the deleted one is left$whenever")
                check(plain.folder.shown().none(ann.texts::contains), "a text of the deleted one is left$whenever")
            }
            // What shows is what is here. That a session is over holds in this process too when the disk has refused it, and then the next start asks.
            val shown = plain.state
            check(if (here != null) shown in listOf(AccountState.READY, AccountState.SETTING_UP) else shown in listOf(AccountState.SIGNED_OUT, AccountState.SIGN_IN_AGAIN), "shows $shown, here ${here?.second}$whenever")
        }
    }

    private suspend fun origin(ann: Person): Pair<LifePhone, ByteArray> {
        val phone = LifePhone(temporary.resolve("origin").also { it.mkdirs() }, isReal = true)
        val server = WordServer()
        val token = server.open(ann)
        val bytes = token.read { it.clone() }
        AccountPhone(phone, server::connect, server::open).use { plain ->
            assertEquals(SignInResult.Done, plain.signIn(ann, token))
            plain.folder.checkpoint(ann.key)
            plain.custody.storeJoined(ann.id, ann.key, (plain.life.who() as Who.Here).lease)
            plain.custody.storeMade(ann.id, AccountKey())
            plain.folder.store("chat", null, ann.text("message"))
        }
        return phone to bytes
    }

    private fun watch() = watchDisk { step, file ->
        if (step in STEPS || step == "SyncFolder" && file.name == "Messages") phones[file.toPath().let { path -> temporary.toPath().relativize(path).first().toString() }]?.let {
            if (it.run(step, file) && step == "Write") throw IOException("the disk")
        }
    }

    /** The word comes once the scan has written its checkpoint, and all of it is done before the scan stores the key. */
    @Test fun aScanWhoseSessionEndsInItsMiddleStoresNothing() = runBlocking {
        val ann = Person("Ann", 1)
        val ben = Person("Ben", 2)
        val (origin, first) = origin(ann)
        watch()
        for (word in ENDS) {
            val case = Case(Act.SCANS, word, FAR, Fault.NONE, 0, origin, ann, ben, first, isScanLate = true)
            val _ = withTimeout(30.seconds) { case.play() }
            assertEquals(emptyList<String>(), case.problems, "$word")
            assertTrue(case.isScanRefused, "$word")
        }
    }

    @Timeout(600)
    @Test fun everyWordAtEveryStep() = runBlocking {
        val ann = Person("Ann", 1)
        val ben = Person("Ben", 2)
        val (origin, first) = origin(ann)
        watch()
        val told = ConcurrentHashMap<String, MutableList<String>>()
        val done = AtomicInteger()
        suspend fun play(act: Act, word: Word, at: Int, fault: Fault, after: Int): Int {
            val case = Case(act, word, at, fault, after, origin, ann, ben, first)
            val steps = try { withTimeout(30.seconds) { case.play() } } catch (error: Throwable) { case.problems += "threw $error at ${error.stackTrace.filter { "engine.messages" in it.className }.take(12).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}"; 0 }
            val _ = done.incrementAndGet()
            for (problem in case.problems) told.computeIfAbsent("$act, $word: $problem") { java.util.Collections.synchronizedList(ArrayList()) } += "$at$fault$after"
            return steps
        }
        val lanes = Semaphore(LANES)
        // Each run has every word at every step, and a fault right after each second one. -Pplain.walkSeeds=1 has one after each, and =1000 those further from the word as well (docs/testing.md).
        val size = Integer.getInteger("plain.walkSeeds", 0)
        val near = if (size < 1000) 1 else NEAR
        Act.entries.flatMap { act -> Word.entries.filter { it.fits(act) }.map { act to it } }.flatMap { (act, word) ->
            val all = play(act, word, FAR, Fault.NONE, 0)
            (listOf(0) + (1..all) + FAR).flatMap { at ->
                listOf(suspend { play(act, word, at, Fault.NONE, 0) }) +
                    if (act == Act.NOTHING && at != 0) emptyList() else Fault.entries.drop(1).filter { (it != Fault.CANCELS || word == Word.PAYS) && (size > 0 || at == 0 || at % 2 == (it.ordinal - 1) % 2) }.flatMap { fault -> (1..if (size > 0 && fault != Fault.DIES && at in 1..EARLY) maxOf(all, near) else near).map { after -> suspend { play(act, word, at, fault, after) } } }
            }
        }.map { one -> async(Dispatchers.IO) { lanes.withPermit { one() } } }.awaitAll()
        println("cases: ${done.get()}, deaths planned, reached and judged: $deaths")
        assertTrue(done.get() > 1000)
        assertEquals("", told.toSortedMap().map { (what, where) -> "$what [${where.size}: ${where.sorted().take(6).joinToString(" ")}]" }.joinToString("\n"))
    }

    private fun Word.fits(act: Act): Boolean {
        val signsIn = act in listOf(Act.SIGNS_IN_AGAIN, Act.SWITCHES, Act.SAYS_NO)
        return when (this) {
            Word.SECOND_ANSWER, Word.SAME_ANSWER -> signsIn
            Word.ARRIVES -> !signsIn
            // Whatever the person does at the same time in two windows, one of them comes later and counts.
            Word.BEGINS -> !signsIn
            Word.SIGNS_OUT -> !signsIn && act != Act.SIGNS_OUT
            Word.DELETES -> act in listOf(Act.NOTHING, Act.SCANS)
            else -> true
        }
    }

    private companion object {
        val STEPS = setOf("Write", "Move", "Delete")
        /** The session is over with them, and not only its key. */
        val ENDS = setOf(Word.DELETED, Word.DELETED_THEN_REMOVED, Word.REMOVED_THEN_DELETED, Word.SIGNS_OUT, Word.DELETES)
        /** The word comes when all is over. */
        const val FAR = 1_000_000
        const val NEAR = 6
        /** What comes this early meets a refusal at each step that is left. */
        const val EARLY = 4
        const val SETTLES = 20
        const val LANES = 24
        const val COPIES = 5
        /** Whoever cannot go on by then waits for the step itself. It decides only what happens beside what, and never what is right. */
        val WAIT = 5.milliseconds
    }
}

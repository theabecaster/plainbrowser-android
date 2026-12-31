package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.browsercore.messagesResetProofLimit
import com.plainbrowser.core.browsercore.messagesResetProofSendLimit
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.DeletionScope
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.PendingDelete
import com.plainbrowser.core.messagescore.ProofHolder
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.FolderFacts.Session
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/**
 * Those cases of the iPhone's `AccountLifecyclePlanTests` that play a phone against a server, under their names there. The others are in `lifecycle/account-lifecycle.json`, and
 * `finding4CrashBetweenRecordingAndDeleteEverythingRecovers` is [AccountLifeTests.aDeathAtAnyStepOfADeletionIsMadeGood], which dies at every step.
 */
@ExtendWith(NoFolderFlush::class)
class AccountLifecyclePlanTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val a = Person("Ann", 1)
    private val b = Person("Ben", 2)
    private val server = LifeServer()

    @AfterEach fun nobodyWatches() = watchDisk(null)
    private fun test(work: suspend CoroutineScope.() -> Unit) = runBlocking(block = work)
    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() })
    private fun LifePhone.start() = LifeProcess(this, server)
    private fun LifePhone.secrets() = root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).toSet()
    private fun id(token: Secret) = token.read { ResetProofs.tokenID(it)!! }
    private fun text(token: Secret) = token.read { Base64URL.encode(it) }
    private suspend fun LifeProcess.session() = custody.token(SecretItem.Session)?.use { it.id }
    private suspend fun LifeProcess.vault() = TokenVault(custody) { phone.now++ }
    private fun isOn(id: ID16) = !server.known(id).isOver

    /** Signs in, whoever was there, and says under which token. */
    private suspend fun LifeProcess.comes(person: Person): ID16 = server.open(person).use { token ->
        assertNotNull(life.leaseOf(life.begins(), person, token, mayLeave = true))
        server.known(token).isHeld = true
        id(token)
    }

    @Test fun accountScopedDeleteEverythingPreservesOtherAccountsProofsAndDeviceItems() = test {
        for (isSignedIn in listOf(true, false)) {
            val phone = phone()
            val process = phone.start()
            if (isSignedIn) {
                val _ = process.comes(b)
                process.custody.storeDeviceKey(DeviceKey(), process.folder.signedIn()!!)
            }
            process.custody.storeMade(a.id, a.key)
            process.custody.storeMade(b.id, b.key)
            val tokens = listOf(a to ProofWord.Proof(a.id, 100uL), b to ProofWord.Proof(b.id, 200uL), b to null).map { (person, word) ->
                server.open(person).also { token ->
                    val holder = ProofHolder()
                    HeldToken(token.read(Secret::copyOf)).use { process.vault().record(it, if (word == null) ResetProofs.Event.Found(holder) else ResetProofs.Event.Answered(word, holder)) }
                }
            }
            val session = process.session()
            // The server says nothing, so all that goes is what the deletion takes.
            server.isSilent = true
            process.notes.write(Deletions(mapOf(a.id to PendingDelete(DeletionScope.AccountOnly, localErased = true))))
            phone.start().life.start()
            server.isSilent = false

            val there = phone.secrets()
            val kept = there.filterIsInstance<SecretItem.ResetProof>().map { it.id }.toSet()
            assertEquals(listOf(b.id), there.filterIsInstance<SecretItem.Account>().map { it.account })
            assertFalse(id(tokens[0]) in kept, "a proof of the deleted account, signed in $isSignedIn")
            // Whoever is signed in keeps no proof of anybody else, so here both are of the same person.
            assertTrue(id(tokens[1]) in kept && id(tokens[2]) in kept)
            assertEquals(session, process.session())
            assertEquals(isSignedIn, SecretItem.DeviceKey in there)
            assertEquals(emptyMap<ID16, PendingDelete>(), process.notes.deletions().debts)
            tokens.forEach(Secret::close)
        }
    }

    /** At each look of the sign-out at the folder another session has come: what it planned for the first one never takes the second one's token away. */
    @Test fun eraseRevalidatesExpectedSessionTokenAndEpoch() = test {
        var at = 0
        var refused = 0
        while (true) {
            val phone = phone()
            val process = phone.start()
            val first = process.comes(a)
            val second = server.open(a)
            var looks = 0
            var isErased = false
            var hasCome = false
            val folder = object : AccountFolder by process.folder {
                private var other: Session? = null
                override suspend fun facts(): FolderFacts {
                    val lease = process.folder.signedIn()
                    if (looks++ == at && lease != null) {
                        process.custody.write(SecretItem.Session, second, lease)
                        hasCome = true
                        other = (process.folder.facts().session as Session.Here).copy(token = id(second))
                    }
                    val facts = process.folder.facts()
                    return if (facts.session is Session.Here && other != null) FolderFacts(other!!, facts.isEraseOwed, facts.hasOthers) else facts
                }
                override suspend fun signOut(session: SessionLease?) { isErased = true; process.folder.signOut(session) }
            }
            val life = AccountLife(process.custody, folder, process.notes, process.folder, server) { phone.now }
            val isOut = runCatching { life.signOut() }.onFailure { assertTrue(it is IOException, "$it") }.isSuccess
            val names = phone.secrets()
            if (hasCome) {
                val isHeld = process.session() == id(second) || SecretItem.SignOutToken(id(second)) in names
                assertTrue(isHeld, "look $at: the new session's token is nowhere")
                if (!isOut) { refused += 1; assertFalse(isErased, "look $at"); assertEquals(id(second), process.session()) }
            }
            second.close()
            if (looks <= at) { assertTrue(isOn(first)); break }
            at += 1
        }
        assertTrue(refused > 0 && at > 4, "$refused of $at")
    }

    @Test fun finding1SignOutInterleavedWithSignInPreservesNewSession() = test {
        repeat(12) { round ->
            val phone = phone()
            val process = phone.start()
            val old = process.comes(a)
            val seen = process.life.leaves()
            val begun = process.life.begins()
            val new = server.open(a)
            // What the sign-out was asked for is the session that the person saw.
            val out = async(Dispatchers.Default, if (round == 0) CoroutineStart.LAZY else CoroutineStart.DEFAULT) { runCatching { process.life.signOut(seen) } }
            val into = async(Dispatchers.Default) { runCatching { process.life.signIn(begun, a.signedIn, new) } }
            // Whoever comes first makes the other one void. A sign-in that began before the session was signed out is not taken after that.
            if (into.await().onFailure { assertTrue(it is PlanIsOld, "$it") }.isFailure) {
                assertTrue(round > 0 && out.await().isSuccess, "round $round")
                assertEquals(Who.Nobody, process.life.who())
                new.close()
                return@repeat
            }
            server.known(new).isHeld = true
            out.await().onFailure { assertTrue(it is PlanIsOld, "$it") }
            assertEquals(id(new), process.session(), "round $round: the sign-out took the newer session")
            assertEquals(a.id, (process.life.who() as Who.Here).account)
            phone.start().life.start()
            assertFalse(isOn(old), "round $round: the old session stays on")
            assertTrue(isOn(id(new)), "round $round: the new session was signed out")
            new.close()
        }
    }

    @Test fun finding1StatusCheckAnsweredInterleavedWithSignInPreservesNewSession() = test {
        repeat(8) { round ->
            val phone = phone()
            val process = phone.start()
            val old = process.comes(a)
            server.known(old).run { isOver = true; why = EndReason.Removed }
            process.life.ended(old, ProofWord.No, EndReason.Removed)
            // The account goes while Ben is about to sign in.
            server.known(old).why = EndReason.AccountDeleted
            val isAsked = CompletableDeferred<Unit>()
            val mayAnswer = CompletableDeferred<Unit>()
            server.before = { if (it == "status") { val _ = isAsked.complete(Unit); if (round % 2 == 0) mayAnswer.await() } }
            val starts = launch(Dispatchers.Default) { process.life.start() }
            isAsked.await()
            val new = process.comes(b)
            val _ = mayAnswer.complete(Unit)
            starts.join()
            server.before = {}
            assertEquals(new, process.session(), "round $round: an old answer took the new session")
            assertEquals(b.id, (process.life.who() as Who.Here).account)
            phone.start().life.start()
            assertTrue(isOn(new))
        }
    }

    /** The Keystore says "not now" once, at any of its calls. */
    @Test fun finding2TransientSessionReadFailureAtSignOutNeverSuppressesPendingSignOut() = test {
        var at = 0
        var refused = 0
        while (true) {
            val phone = phone()
            val process = phone.start()
            val token = process.comes(a)
            var calls = 0
            phone.keys.before = { if (calls++ == at) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
            val isOut = runCatching { process.life.signOut() }.onFailure { assertTrue(it is IOException, "$it") }.isSuccess
            phone.keys.before = {}
            if (!isOut) {
                refused += 1
                assertEquals(a.id, (process.life.who() as Who.Here).account, "call $at")
                assertEquals(token, process.session(), "call $at")
                process.life.signOut()
            }
            val _ = process.comes(b)
            phone.start().life.start()
            assertFalse(isOn(token), "call $at: the session that was signed out stays on")
            if (calls <= at) break
            at += 1
        }
        assertTrue(refused > 0 && at > 3, "$refused of $at")
    }

    @Test fun finding3DeleteAccountRetryAfterAnotherAccountSignsOutKeepsLaterProof() = test {
        val phone = phone()
        val process = phone.start()
        val _ = process.comes(a)
        process.custody.storeMade(a.id, a.key)
        val kept = phone.root.resolve("Keys").listFiles()!!.single { SecretItem.named(it.name) is SecretItem.Account }
        val bytes = kept.readBytes()
        // The disk does not let the key go.
        watchDisk { step, file -> if (step == "Delete" && file == kept) { kept.writeBytes(bytes); throw IOException("the disk") } }
        process.life.wantDeletion()
        assertEquals(DeletionAnswer.Deleted, process.sendDeletion())
        assertEquals(DeletionScope.WholeVault, process.notes.deletions().debts[a.id]?.scope)

        val token = process.comes(b)
        assertEquals(DeletionScope.AccountOnly, process.notes.deletions().debts[a.id]?.scope)
        // Another phone of Ben's has started afresh, and he hears of it and leaves.
        val word = ProofWord.Proof(b.id, 9uL)
        server.known(token).run { isOver = true; why = EndReason.Replaced; this.word = word }
        process.life.ended(token, word, EndReason.Replaced)
        process.life.signOut()
        assertEquals(Who.Nobody, process.life.who())

        watchDisk(null)
        phone.start().life.start()
        assertTrue(phone.secrets().any { it is SecretItem.ResetProof && it.id == token && it.isProof }, "what was left of the other deletion took Ben's proof")
        assertTrue(phone.secrets().none { it is SecretItem.Account && it.account == a.id })
        assertEquals(emptyMap<ID16, PendingDelete>(), process.notes.deletions().debts)
    }

    @Test fun finding4PendingDeleteWriteRefusedKeepsRecoverableReferenceAndRecovers() = test {
        val phone = phone()
        val process = phone.start()
        val token = process.comes(a)
        process.custody.storeMade(a.id, a.key)
        server.delete(a)
        watchDisk { step, file -> if (step == "Write" && file.name.startsWith("deletions")) throw IOException("the disk") }
        assertTrue(runCatching { process.life.ended(token, ProofWord.No, EndReason.AccountDeleted) }.exceptionOrNull() is IOException)
        watchDisk(null)
        assertEquals(token, process.session())
        assertEquals(token, (process.folder.facts().session as Session.Here).token)

        // The next start's first question is answered as this one was.
        val next = phone.start()
        next.life.start()
        next.life.ended(token, ProofWord.No, EndReason.AccountDeleted)
        assertEquals(Who.Nobody, next.life.who())
        assertNull(next.session())
        assertTrue(phone.secrets().none { it is SecretItem.Account })
    }

    @Test fun startFreshErrorsDistinguishOverflowFromUnreadableKeychain() = test {
        val phone = phone()
        val process = phone.start()
        val _ = process.comes(a)
        repeat(FixedChoices.messagesResetProofSendLimit + 2) {
            server.open(a).use { token -> process.vault().record(HeldToken(token.read(Secret::copyOf)), ResetProofs.Event.Found(ProofHolder(a.id, fileNamesToken = true))) }
        }
        server.isSilent = true
        assertTrue(runCatching { process.life.startFreshTokens() }.exceptionOrNull() is NotAsked)
        server.isSilent = false
        phone.keys.isDown = true
        assertTrue(runCatching { process.life.startFreshTokens() }.exceptionOrNull() is NotNow)
        phone.keys.isDown = false
        // Some of them cannot be opened, and it does not go without them.
        var calls = 0
        phone.keys.before = { if (++calls > 12) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
        assertTrue(runCatching { process.life.startFreshTokens() }.exceptionOrNull() is NotNow)
    }

    /** 40 lives of 55 steps, in which any look at the disk or the Keystore may fail, the server may say nothing, a process may die, and two things may happen at once. */
    @Timeout(900)
    @Test fun theLifecycleKeepsItsPromises() {
        val seeds = Integer.getInteger("plain.walkSeeds", 40)
        val first = Integer.getInteger("plain.walkFrom", 0)
        val met = HashMap<String, Int>()
        val wrong = (first until first + seeds).mapNotNull { seed ->
            val walk = Promises(seed)
            val found = try { walk.go() } finally { watchDisk(null) }
            for ((what, count) in walk.met) met.merge(what, count, Int::plus)
            found?.let { "seed $seed: $it\n  ${walk.story.takeLast(14).joinToString("\n  ")}" }
        }
        println("MET $met")
        assertEquals("", wrong.take(3).joinToString("\n\n"))
        assertTrue(seeds < 40 || listOf("a start fresh with the proof first", "a start fresh that waits", "a death", "a fault", "two at once", "no room for a proof").all { met.getOrDefault(it, 0) > 0 }, "$met")
    }

    private inner class Promises(seed: Int) {
        private val random = Random(seed)
        val story = ArrayList<String>()
        val met = HashMap<String, Int>()
        private val home = temporary.resolve("promises-$seed")
        private var folders = 0
        private var made = 0
        private val server = LifeServer()
        private val people = arrayListOf(newcomer(), newcomer())
        private val gone = ArrayList<Person>()
        private val heard = ArrayList<Person>()
        private var phone = LifePhone(home.resolve("0").also { it.mkdirs() })
        private var process = LifeProcess(phone, server)
        private var clock = 10_000uL
        private var wrong: String? = null

        /** The tokens that prove a Start Fresh, by the server's time, and may not go. */
        private val proofs = HashMap<ID16, Pair<Person, ULong>>()

        /** The server's time of every proof there ever was: one that has expired there still takes a place here until the phone hears of it. */
        private val times = HashMap<ID16, ULong>()

        /** Signed out here, whatever the server has heard. */
        private val left = HashSet<ID16>()

        private fun newcomer() = Person("P${made++}", made)
        private fun met(what: String) { met.merge(what, 1, Int::plus) }
        private fun check(isSo: Boolean, why: () -> String) { if (!isSo && wrong == null) wrong = why() }

        // Faults

        private var rate = 0
        private var until = 0
        private var dead: LifePhone? = null
        @Volatile private var isWatched = false

        private fun moment(refuse: () -> Nothing) {
            if (!isWatched || server.isAskerDead) return
            if (until > 0 && --until == 0) { dead = phone.copy(home.resolve("${++folders}")); server.isAskerDead = true; met("a death"); isCut(); return }
            if (rate > 0 && random.nextInt(100) < rate) { met("a fault"); isCut(); refuse() }
        }

        /** Those whose sign-out something failed or died in since the last look: what the server has confirmed of them may not be written down. Of two at once either may be meant. */
        private val cutShort = HashSet<ID16>()
        private var atOnce = 1
        private fun isCut() { cutShort += server.ended.toList().takeLast(atOnce) }

        private fun watch() {
            phone.keys.before = { synchronized(this) { moment { throw KeyRefusal(KeyRefusal.Reason.NotNow) } } }
            watchDisk { step, file -> if (file.startsWith(phone.root) && step == "Write") synchronized(this) { moment { throw IOException("the disk") } } }
            server.before = { synchronized(this) { server.isSilent = isWatched && rate > 0 && random.nextInt(100) < rate } }
        }

        /** Null: it died, or failed. */
        private fun <T> go(what: String, isFaulty: Boolean = random.nextInt(100) >= 30, work: suspend CoroutineScope.() -> T): T? {
            story += what + if (isFaulty) ", with faults" else ""
            rate = if (isFaulty) 3 + random.nextInt(8) else 0
            until = if (isFaulty && random.nextInt(7) == 0) 1 + random.nextInt(40) else 0
            dead = null
            isWatched = true
            val result = runBlocking { runCatching { work() } }
            isWatched = false
            rate = 0
            until = 0
            server.isSilent = false
            result.exceptionOrNull()?.let { check(it is IOException || it is StoreRetired) { "threw ${it.stackTraceToString().lines().take(6)}" } }
            dead?.let { dies(it); return null }
            return result.getOrNull()
        }

        private fun dies(next: LifePhone) {
            phone = next
            server.isAskerDead = false
            begins()
        }

        private fun begins() {
            process = LifeProcess(phone, server)
            watch()
        }

        // What is there

        private fun session(): Session.Here? = runBlocking { process.folder.facts().session as? Session.Here }
        private fun person(account: ID16) = (people + gone).single { it.id == account }
        private fun on(): Pair<Session.Here, Person>? = session()?.takeIf { !it.isOver && runBlocking { process.session() } == it.token && !server.known(it.token).isOver }?.let { it to person(it.account) }

        private fun holds(id: ID16) = phone.secrets().any { it is SecretItem.ResetProof && it.id == id || it == SecretItem.SignOutToken(id) } ||
            runBlocking { listOf(SecretItem.Session, SecretItem.EndedSession).any { item -> process.custody.token(item)?.use { it.id } == id } }

        /** The proof of the last Start Fresh of [person], if this phone has it in a place that a Start Fresh looks at. */
        private fun current(person: Person): ID16? = proofs.filterValues { it.first === person }.maxByOrNull { it.value.second }?.key?.takeIf { id ->
            phone.secrets().any { it is SecretItem.ResetProof && it.id == id && (it.account == person.id || !it.isProof && it.account == ResetProofs.unknownAccount) || it == SecretItem.SignOutToken(id) }
        }

        // What happens

        private fun prove(token: ID16, person: Person): ProofWord.Proof {
            clock += 1uL + random.nextInt(50).toULong()
            val word = ProofWord.Proof(person.id, clock)
            server.known(token).run { isOver = true; why = EndReason.Replaced; this.word = word }
            proofs[token] = person to clock
            times[token] = clock
            return word
        }

        private suspend fun signIn(person: Person) {
            val token = server.open(person)
            token.use { if (process.life.leaseOf(process.life.begins(), person, it, mayLeave = true) != null && !server.isAskerDead) server.known(it).isHeld = true }
        }

        private fun comes(person: Person) {
            val before = session()
            val _ = go("${person.name} signs in") { signIn(person) }
            if (before != null && before.account != person.id && session()?.account == person.id) left += before.token
        }

        private fun leaves() {
            val before = session()
            val _ = go("sign out") { process.life.signOut() }
            if (before != null && session() == null) left += before.token
        }

        private fun startsAfreshElsewhere() {
            val (session, person) = on() ?: return
            val word = prove(session.token, person)
            story += "${person.name} starts afresh on another phone"
            if (random.nextBoolean()) { val _ = go("and hears of it") { process.life.ended(session.token, if (random.nextInt(3) == 0) ProofWord.CannotSay else word, EndReason.Replaced) } }
        }

        /** More tokens than one Start Fresh takes, and one of them may be the proof. */
        private fun fills() {
            val (_, person) = on() ?: return
            val held = phone.secrets().filterIsInstance<SecretItem.ResetProof>().map { it.id }.distinct().size
            val proven = listOf(0, 1, 1, FixedChoices.messagesResetProofLimit + 2).random(random)
            repeat(FixedChoices.messagesResetProofSendLimit + 2 - held) { at ->
                server.open(person).use { token ->
                    val id = id(token)
                    if (at < proven) { val _ = prove(id, person) } else server.known(token).isOver = true
                    runBlocking {
                        val vault = process.vault()
                        HeldToken(token.read(Secret::copyOf)).use { vault.record(it, ResetProofs.Event.Found(if (at % 3 == 0) ProofHolder() else ProofHolder(person.id, fileNamesToken = true))) }
                    }
                }
            }
        }

        private fun startsAfresh() {
            val (session, person) = on() ?: return
            val expected = current(person)
            var error: Throwable? = null
            val tokens = go("${person.name} starts afresh here") { try { process.life.startFreshTokens() } catch (thrown: IOException) { error = thrown; throw thrown } }
            if (error is NotAsked) met("a start fresh that waits")
            if (tokens == null) return
            val sent = tokens.map(::id)
            tokens.forEach(Secret::close)
            check(sent.size <= FixedChoices.messagesResetProofSendLimit) { "a start fresh sends ${sent.size}" }
            if (expected == null || session()?.token != session.token) return
            check(expected in sent) { "a start fresh goes without its proof" }
            if (phone.secrets().any { it is SecretItem.ResetProof && it.id == expected && it.isProof }) {
                met("a start fresh with the proof first")
                // One that has expired without this phone's knowledge may stand before it.
                check(sent.first { it !in times || it in proofs } == expected) { "the proof is not the first" }
            }
        }

        private fun deletes() {
            val (session, person) = on() ?: return
            server.delete(person)
            proofs.values.removeAll { it.first === person }
            people[people.indexOf(person)] = newcomer()
            gone += person
            val isDone = go("${person.name} deletes the account") { process.life.ended(session.token, ProofWord.No, EndReason.AccountDeleted) } != null
            // Before the phone has written it down it does not know, and a later question to the server tells it.
            if (isDone || runBlocking { person.id in process.notes.deletions().debts }) heard += person
        }

        private fun together() {
            met("two at once")
            val before = session()
            val person = before?.let { person(it.account) }?.takeIf { it in people } ?: people.random(random)
            val seen = runBlocking { process.life.leaves() }
            val kind = random.nextInt(3)
            atOnce = 2
            val _ = go("two at once, $kind") {
                val one = async(Dispatchers.Default) { runCatching {
                    when (kind) { 0 -> process.life.signOut(seen); 1 -> process.life.start(); else -> process.life.startFreshTokens().forEach(Secret::close) }
                } }
                val two = async(Dispatchers.Default) { runCatching { if (kind == 2) process.life.start() else signIn(person) } }
                listOf(one, two).forEach { it.await().getOrThrow() }
            }
            atOnce = 1
            if (before != null && session()?.token != before.token) left += before.token
            // The sign-out may have ended the new session before anybody looks, and that one took the others' proofs all the same.
            if (kind == 0) proofs.values.removeAll { it.first !== person }
        }

        fun go(): String? {
            watch()
            for (step in 1..55) {
                phone.now += 1uL + random.nextInt(50).toULong()
                val here = session()?.let { person(it.account) }
                when (random.nextInt(14)) {
                    0, 1 -> if (here == null || here in people) comes(here ?: people.random(random)) else start()
                    2 -> comes(people.first { it !== here })
                    3 -> leaves()
                    4 -> startsAfreshElsewhere()
                    5 -> startsAfresh()
                    6 -> deletes()
                    8 -> { val _ = go("pay") { process.life.payOwed() } }
                    9 -> proofs.keys.randomOrNull(random)?.let { id -> story += "a proof expires"; proofs -= id; server.known(id).run { word = ProofWord.No; why = null } }
                    10 -> { fills(); startsAfresh() }
                    11 -> { story += "dies"; begins() }
                    12 -> together()
                    else -> start()
                }
                look()
                if (wrong == null && (step % 6 == 0 || step == 55)) { cleanStart(); look(); isClean() }
                if (wrong != null) return wrong
            }
            return null
        }

        private fun start() { val _ = go("start") { process.life.start() } }

        /** Everything works, and the engine's first question to the server is answered. */
        private fun cleanStart() {
            story += "all works"
            begins()
            // A Sign Out that waited holds back every payment, and is tried again only when Plain comes to the front, which pays then (`MessagesAccount.comeBack`).
            if (runBlocking { process.life.who() } == AccountLife.Who.Leaving) { met("a sign out that waited"); val _ = go("comes to the front", isFaulty = false) { process.life.finishSignOut(); process.life.payOwed() } }
            check(runBlocking { process.life.who() } != AccountLife.Who.Leaving) { "a sign out waits though all works" }
            val _ = go("start", isFaulty = false) { process.life.start() }
            val session = session()?.takeIf { !it.isOver } ?: return
            val known = server.known(session.token)
            if (known.isOver) { val _ = go("and hears that it is over", isFaulty = false) { process.life.ended(session.token, known.word, known.why); process.life.start() } }
        }

        private var before = HashSet<ID16>()

        /** Those whose end the server may be asked for though it has said yes: the phone keeps no yes, and asks once more before it lets a token go that it still has in its vault. */
        private var mayRepeat = emptySet<ID16>()
        private var confirmedBefore = emptySet<ID16>()

        /** Asked once more, and the answer was a proof: the phone keeps it as one, and has nothing left to ask. */
        private val settled = HashSet<ID16>()

        /** No proof goes but by the server's no, for want of room, with its account, or for another one's session. */
        private fun look() {
            val session = session()
            if (session != null && !session.isOver) proofs.values.removeAll { it.first.id != session.account }
            val here = phone.secrets().filterIsInstance<SecretItem.ResetProof>().filter { it.isProof }.mapTo(HashSet()) { it.id }
            // Another one that had its place in the same event may be gone by now as well.
            for ((id, of) in proofs.toMap()) if (!holds(id)) {
                val newer = (here + before).count { times.getValue(it) > of.second }
                if (newer >= FixedChoices.messagesResetProofLimit) { proofs -= id; met("no room for a proof") } else check(false) { "a proof of ${of.first.name} is lost, with $newer newer ones" }
            }
            before = here
            looksAtRepeats()
        }

        /** By the token: a sign-out that is confirmed is over, and only a fault right then or a token that waits in the vault brings it up again, and that one once. */
        private fun looksAtRepeats() {
            val secrets = phone.secrets()
            val owed = secrets.filterIsInstance<SecretItem.SignOutToken>().mapTo(HashSet()) { it.id }
            val inVault = secrets.filterIsInstance<SecretItem.ResetProof>().mapTo(HashSet()) { it.id }
            val asProof = secrets.filterIsInstance<SecretItem.ResetProof>().filter { it.isProof }.mapTo(HashSet()) { it.id }
            val confirmed = server.confirmed.mapTo(HashSet()) { SessionToken.of(it)!!.id }
            val asked = server.askedAfterYes
            check((mayRepeat + cutShort).containsAll(asked.keys)) { "a session was signed out once more after the server had said that it is over" }
            check(asked.all { (id, times) -> times == 1 || id in cutShort }) { "a session was signed out twice at once" }
            check(asked.keys.none { it !in cutShort && (it in owed || it in settled || it in inVault && it !in asProof) }) { "a session is signed out again and again" }
            check(owed.none { it in confirmed && it !in cutShort && (it !in confirmedBefore || it !in mayRepeat) }) { "a sign-out that is done is still owed" }
            if (asked.isNotEmpty()) met("signed out twice")
            settled += asked.keys.intersect(asProof)
            mayRepeat = (inVault + owed).intersect(confirmed)
            confirmedBefore = confirmed
            asked.clear()
            cutShort.clear()
        }

        private fun isClean() {
            val secrets = phone.secrets()
            val session = session()
            for (id in left) if (server.sessions.values.any { !it.isOver }) check(server.known(id).isOver) { "a session that was signed out is on" }
            if (session?.isOver != true) check(SecretItem.EndedSession !in secrets) { "a check beside a session" }
            if (session?.isOver != false) check(SecretItem.Session !in secrets) { "a token without its session" }
            if (session?.isOver == false) check(secrets.filterIsInstance<SecretItem.ResetProof>().all { it.account == session.account || it.account == ResetProofs.unknownAccount }) { "a token of somebody else" }
            check(runBlocking { process.notes.deletions().debts.isEmpty() && process.notes.signOuts().isEmpty() }) { "something is still owed" }
            check(secrets.none { it is SecretItem.SignOutToken }) { "a token that is still owed" }
            check(runBlocking { process.folder.facts().isEraseOwed } == false) { "an erase is owed" }
            for (person in heard) check(secrets.none { it is SecretItem.Account && it.account == person.id || it is SecretItem.ResetProof && it.account == person.id }) { "something of a deleted account: ${secrets.map { it.javaClass.simpleName }}" }
        }
    }
}

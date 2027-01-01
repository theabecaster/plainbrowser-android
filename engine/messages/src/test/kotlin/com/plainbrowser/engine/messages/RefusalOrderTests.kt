package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.DeletionScope
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.PendingDelete
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** What the server's refusal does, before anything else that a person begins right after it: the key of a scan stops, the end is written, and only then the next one runs. */
@ExtendWith(NoFolderFlush::class)
class RefusalOrderTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)
    private val gone = ID16.random()
    private val kept = ann.record()

    @AfterEach fun nobodyWatches() {
        watchDisk(null)
        temporary.walk().onEnter { val _ = it.setReadable(true) && it.setWritable(true) && it.setExecutable(true); true }.forEach { val _ = it.setReadable(true) }
    }

    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)
    private fun test(work: suspend CoroutineScope.(AccountTestServer) -> Unit) = AccountTestServer().use { server ->
        runBlocking { work(server) }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }
    private fun LifePhone.keysOf(person: Person) = root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).filter { it is SecretItem.Account && it.account == person.id }
    private suspend fun LifeFolder.isSealed() = take()?.records.orEmpty().isNotEmpty()

    /** The server ends Ann's session, she hears of it at once, and whatever would run behind that has not run yet. */
    private suspend fun AccountPhone.ends(server: AccountTestServer, behind: Behind, why: String) {
        lives(ann, gone, kept)
        behind.isHeld = true
        server.end(ann, why)
        assertTrue(ask().isFailure)
    }

    @Test fun aSignInRightAfterARefusalDoesNotTakeTheStoppedKeyOver() = test { server ->
        val behind = Behind()
        AccountPhone(phone(), server, behind).use { plain ->
            plain.ends(server, behind, ""","reason":"device_removed"""")
            assertEquals(SignInResult.Done, plain.signIn(ann))
            behind.isHeld = false
            plain.account.payOwed()
            assertFalse(plain.folder.isSealed())
            assertEquals(0, plain.joined())
        }
    }

    @Test fun aSignOutRightAfterARefusalSealsNothingWithTheStoppedKey() = test { server ->
        val behind = Behind()
        AccountPhone(phone(), server, behind).use { plain ->
            plain.ends(server, behind, ""","reason":"device_removed"""")
            plain.account.signOut()
            behind.isHeld = false
            plain.account.payOwed()
            assertEquals(SignInResult.Done, plain.signIn(ann))
            plain.account.payOwed()
            assertEquals(setOf(gone), plain.sent.toSet())
        }
    }

    /** The word that the account is deleted counts for the account, whoever is signed in when it is written. */
    @Test fun aDeletionThatIsHeardOfRightBeforeTheNextPersonIsDoneAllTheSame() = test { server ->
        val behind = Behind()
        AccountPhone(phone(), server, behind).use { plain ->
            plain.lives(ann)
            plain.custody.storeMade(ann.id, ann.key)
            behind.isHeld = true
            server.end(ann, ""","reason":"account_deleted"""")
            assertTrue(plain.ask().isFailure)
            // Ann is gone already, so nobody is asked about leaving her.
            assertEquals(SignInResult.Done, plain.signIn(ben))
            behind.isHeld = false
            plain.account.payOwed()
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
            assertEquals(emptyList<SecretItem>(), plain.phone.keysOf(ann))
        }
    }

    /** The same word, of a question that another client asked, comes when the next person is taken already. */
    @Test fun aDeletionThatIsHeardOfAfterTheNextPersonIsHereIsDoneAllTheSame() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            plain.custody.storeMade(ann.id, ann.key)
            val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
            plain.live.change {
                assertNotNull(plain.life.leaseOf(plain.life.begins(), ben, server.open(ben), mayLeave = true))
                hears(ServerError.Refused(401, ServerError.SESSION_INVALID, null, SessionEnd.DELETED, "{}".toByteArray()))
            }
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
            assertEquals(emptyList<SecretItem>(), plain.phone.keysOf(ann))
        }
    }

    /** A Sign Out is on its way already when the refusal comes, of a question that another client asked. Nothing is sealed with the key from then on. */
    @Test fun aRefusalDuringASignOutStopsTheKeyAtOnce() = test { server ->
        val behind = Behind()
        AccountPhone(phone(), server, behind).use { plain ->
            plain.lives(ann, gone, kept)
            val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
            behind.isHeld = true
            plain.live.change {
                hears(ServerError.Refused(401, ServerError.SESSION_INVALID, null, SessionEnd.REMOVED, "{}".toByteArray()))
                plain.life.signOut()
            }
            behind.isHeld = false
            plain.account.payOwed()
            assertEquals(setOf(gone), plain.sent.toSet())
        }
    }

    // The mark of a stopped key

    private val stage = LifeServer()
    private suspend fun joined(): LifeProcess = LifeProcess(phone(), stage).also { process ->
        process.scan(ann, process.signIn(ann)!!)
        process.folder.store("record", kept, ann.text("record"))
        process.folder.store("forget", gone, ann.text("deleted message"))
    }
    private suspend fun LifeProcess.session() = custody.token(SecretItem.Session)!!.use { it.id }

    /** Neither the disk nor the Keystore took the stop, and all works again when she signs in anew. */
    @Test fun aStopThatTheDiskRefusedIsNotLostWithTheNextSignIn() = runBlocking {
        val process = joined()
        val folders = listOf(process.phone.messages, process.phone.root.resolve("Keys"))
        folders.forEach { assertTrue(it.setWritable(false)) }
        process.life.stopJoinedKey(process.session())
        folders.forEach { assertTrue(it.setWritable(true)) }
        process.signIn(ann)!!
        assertFalse(process.folder.isSealed())
        process.life.payOwed()
        assertFalse(process.folder.isSealed())
        assertEquals(emptyList<SecretItem>(), process.phone.keysOf(ann))
    }

    /** She signs in again, and at one step of that somebody else hears that the token of before is refused. */
    private suspend fun signsInAgain(at: String, isMeant: (File) -> Boolean): LifeProcess {
        val process = joined()
        val before = process.session().uuidString
        var isSaid = false
        watchDisk { step, file ->
            if (step == at && isMeant(file) && !isSaid) {
                isSaid = true
                // In the moment of the move it has to wait, and is heard right after it.
                val other = thread { process.real.folder.stopJoined(before) }
                if (at != "Move") other.join() else while (other.state != Thread.State.BLOCKED && other.isAlive) Thread.onSpinWait()
            }
        }
        process.signIn(ann)!!
        watchDisk(null)
        assertTrue(isSaid)
        return process
    }

    @Test fun aStopBeforeTheNewSessionIsInItsPlaceIsInItsFile() = runBlocking {
        val process = signsInAgain("Write") { it.name == "session.json.new" }
        assertNull(process.real.folder.run { stored(signedIn()!!) }.servingJoinedKey)
        // The next process knows only what the file says.
        assertFalse(LifeProcess(process.phone, stage).folder.isSealed())
    }

    @Test fun aStopBetweenTheMoveAndTheEndOfASignInFindsTheNewSession() = runBlocking {
        val process = signsInAgain("SyncFolder") { it.name == "Messages" }
        assertFalse(process.folder.isSealed())
        process.life.payOwed()
        assertNull(process.real.folder.run { stored(signedIn()!!) }.servingJoinedKey)
        assertEquals(emptyList<SecretItem>(), process.phone.keysOf(ann))
    }

    /** The disk may take long for a move, and whoever draws may not wait for it. */
    @Test fun noStopIsSaidOnTheMainThread() = test { server ->
        val main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
        main.use {
            AccountPhone(phone(), server).use { plain ->
                val threads = CopyOnWriteArrayList<Thread>()
                plain.folder.hearsStop = { threads += Thread.currentThread() }
                withContext(main) {
                    plain.lives(ann)
                    val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
                    hears(ServerError.Refused(401, ServerError.SESSION_INVALID, null, null, "{}".toByteArray()))
                    server.end(ann, ""","reason":"device_removed"""")
                    assertTrue(plain.ask().isFailure)
                    plain.account.setActive(true)
                    plain.account.payOwed()
                }
                assertTrue(threads.size > 1)
                assertFalse(threads.any { it.name.startsWith("main") }, "$threads")
            }
        }
    }

    /** The process died between the file and its move: nobody has signed in by that, and it does not stay. */
    @Test fun aSessionThatWasOnlyPreparedCountsForNothing() = runBlocking {
        val process = joined()
        val (session, prepared) = listOf("session.json", "session.json.new").map(process.phone.messages::resolve)
        val next = process.signIn(ann)!!.let { session.readBytes() }
        val token = process.session()
        prepared.writeBytes(next)
        LifeProcess(process.phone, stage).run {
            life.start()
            assertEquals(token, folder.facts().here()?.token)
            assertFalse(prepared.exists())
            life.signOut()
        }
        prepared.parentFile.mkdirs()
        prepared.writeBytes(next)
        LifeProcess(process.phone, stage).run {
            assertEquals(Who.Nobody, life.who())
            life.start()
            assertEquals(Who.Nobody, life.who())
            assertFalse(prepared.exists())
        }
    }

    /** The disk refused the stop, and the same scan comes once more. */
    @Test fun theSameScanOnceMoreEndsAStopThatTheDiskRefused() = runBlocking {
        val process = joined()
        assertTrue(process.phone.messages.setWritable(false))
        process.life.stopJoinedKey(process.session())
        // It refuses the scan too, and that ends nothing.
        assertTrue(runCatching { process.folder.checkpoint(ann.key) }.exceptionOrNull() is IOException)
        assertFalse(process.folder.isSealed())
        assertNull((process.real.folder.facts().session as SeenSession.Stored).servingJoinedKey)
        assertTrue(process.phone.messages.setWritable(true))
        process.scan(ann, (process.life.who() as Who.Here).lease)
        assertTrue(process.folder.isSealed())
        process.life.payOwed()
        assertTrue(process.folder.isSealed())
    }

    /** The stop is written, and the key could not go. The same session scans again, and that is another key's word. */
    @Test fun aStopThatIsHalfDoneTakesNothingOfANewScan() = runBlocking {
        val process = joined()
        val token = process.session()
        process.phone.keys.isDown = true
        process.life.stopJoinedKey(token)
        process.phone.keys.isDown = false
        process.scan(ann, (process.life.who() as Who.Here).lease)
        assertTrue(process.folder.isSealed())
        process.life.payOwed()
        assertTrue(process.folder.isSealed())
        LifeProcess(process.phone, stage).run { life.start(); assertTrue(folder.isSealed()) }
    }

    /** A scan writes its list first, and its key then. Between the two nothing takes either away, and a start after a death there finds a list without a key: that serves nobody, and a new scan does. */
    @Test fun aScanLosesNothingBetweenItsTwoHalves() = runBlocking {
        val process = joined()
        val lease = (process.life.who() as Who.Here).lease
        process.life.stopJoinedKey(process.session())
        process.folder.checkpoint(ann.key)
        process.life.payOwed()
        val died = LifeProcess(process.phone.copy(temporary.resolve("died-${count++}")), stage.copy())
        died.life.start()
        assertFalse(died.folder.isSealed())
        died.scan(ann, (died.life.who() as Who.Here).lease)
        process.custody.storeJoined(ann.id, ann.key, lease)
        for (one in listOf(process, died)) {
            one.life.payOwed()
            assertTrue(one.folder.isSealed())
            assertEquals(1, one.phone.keysOf(ann).size)
        }
    }

    /** What the disk never took goes with the process: the next one learns it from the next refusal. */
    @Test fun aStopThatTheDiskNeverTookIsLearnedAgain() = runBlocking {
        val process = joined()
        val token = process.session()
        val folders = listOf(process.phone.messages, process.phone.root.resolve("Keys"))
        folders.forEach { assertTrue(it.setWritable(false)) }
        process.life.stopJoinedKey(token)
        folders.forEach { assertTrue(it.setWritable(true)) }
        val next = LifeProcess(process.phone, stage)
        next.life.start()
        assertEquals(Who.Here::class, next.life.who()::class)
        next.life.stopJoinedKey(token)
        assertFalse(next.folder.isSealed())
        assertEquals(emptyList<SecretItem>(), next.phone.keysOf(ann))
    }

    // Two words, and the disk between them

    private fun refused(why: SessionEnd?, body: String = "{}") = ServerError.Refused(401, ServerError.SESSION_INVALID, null, why, body.toByteArray())

    /** Two questions were on their way, and both are answered before anything of it is written. In whatever order they come, the stronger word is the one that counts. */
    @Test fun theStrongerOfTwoWordsIsKept() = test { server ->
        val proof = refused(SessionEnd.REPLACED, """{"error":"session_invalid","message":"m","reason":"device_replaced","proof":true,"account":"${ann.id.uuidString}","ended_ms":5000}""")
        val words = listOf(refused(SessionEnd.DELETED), proof, refused(SessionEnd.REMOVED))
        for (strong in words.indices) for (weak in strong + 1..words.lastIndex) for (isStrongFirst in listOf(true, false)) for (isWrittenBetween in listOf(true, false)) {
            val behind = Behind()
            AccountPhone(phone(), server, behind).use { plain ->
                plain.lives(ann)
                plain.custody.storeMade(ann.id, ann.key)
                val token = plain.custody.token(SecretItem.Session)!!.use { it.sent() }
                val hears = List(2) { plain.live.hears(ann.id, token) }
                behind.isHeld = !isWrittenBetween
                (if (isStrongFirst) listOf(strong, weak) else listOf(weak, strong)).forEachIndexed { at, word ->
                    hears[at](words[word])
                    if (isWrittenBetween) plain.live.refresh()
                }
                behind.isHeld = false
                plain.account.payOwed()
                val case = "$strong, $weak, $isStrongFirst, $isWrittenBetween"
                if (strong == 0) assertEquals(emptyList<SecretItem>(), plain.phone.keysOf(ann), case)
                else assertTrue(plain.phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).any { it is SecretItem.ResetProof && it.isProof && it.id == token.id }, case)
                if (strong == 1) assertEquals(AccountState.SIGN_IN_AGAIN to SessionEnd.REPLACED, plain.state to plain.ended, case)
            }
        }
    }

    /** The session is marked, and what proves its end is refused. The next try finishes that. */
    @Test fun anEndThatIsHalfWrittenIsFinished() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val token = plain.custody.token(SecretItem.Session)!!.use { it.sent() }
            fun proofs() = plain.phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).filter { it is SecretItem.ResetProof && it.isProof }
            watchDisk { step, file -> if (step == "Write" && SecretItem.named(file.name.removeSuffix(".new")).let { it is SecretItem.ResetProof && it.isProof }) throw IOException("the disk") }
            plain.live.hears(ann.id, token)(refused(SessionEnd.REPLACED, """{"error":"session_invalid","message":"m","reason":"device_replaced","proof":true,"account":"${ann.id.uuidString}","ended_ms":5000}"""))
            plain.live.refresh()
            assertEquals(true to 0, (plain.life.who() as Who.Here).isOver to proofs().size)
            watchDisk(null)
            plain.live.refresh()
            assertEquals(1, proofs().size)
        }
    }

    /** The key was read already when the stop came. At whatever read it comes, nothing is sealed with the key, and what is to be forgotten is there. */
    @Test fun aStopWhileTheNoteIsMadeLeavesNothingSealed() = runBlocking {
        var at = 0
        while (true) {
            val process = joined()
            val token = process.session()
            var reads = 0
            process.phone.keys.before = { if (reads++ == at) process.life.stops(token) }
            val note = process.folder.take()!!
            process.phone.keys.before = {}
            if (reads <= at) { assertEquals(1, note.records.size); break }
            assertEquals(emptyList<ID16>(), note.records.map { it.id }, "read $at")
            assertEquals(listOf(gone), note.forgets.toList(), "read $at")
            at++
        }
        assertTrue(at > 0)
    }

    // What shows

    /** Somebody signs in, and at one look of that the session of before hears its end. What shows then is what is here, with its reason, and nobody has to come back for it. */
    @Test fun anEndShowsWheneverItComes() = test { server ->
        for (next in listOf(ann, ben)) for (why in listOf(SessionEnd.REMOVED, SessionEnd.DELETED)) {
            var at = 0
            while (true) {
                var looks = 0
                AccountPhone(phone(), server).use { plain ->
                    plain.lives(ann)
                    val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
                    plain.folder.looks = { if (looks++ == at) hears(refused(why)); it }
                    val _ = plain.signIn(next)
                    plain.folder.looks = { it }
                    if (looks <= at) return@use
                    val expected = when {
                        why == SessionEnd.DELETED -> AccountState.SIGNED_OUT to why
                        next == ann && (plain.life.who() as? Who.Here)?.isOver == false -> AccountState.READY to null
                        else -> AccountState.SIGN_IN_AGAIN to why
                    }
                    // Ben is another account: Ann's end is news only while she is here.
                    if (next == ben && (plain.life.who() as? Who.Here)?.account == ben.id) return@use
                    until({ "${next.name}, $why at $at: ${plain.state} ${plain.ended}, not $expected" }) { plain.state.let { if (it == AccountState.SETTING_UP) AccountState.READY else it } to plain.ended == expected }
                }
                if (looks <= at++) break
            }
        }
    }

    @Test fun aDeletionAfterAnotherEndShows() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val token = plain.custody.token(SecretItem.Session)!!.use { it.sent() }
            val hears = List(2) { plain.live.hears(ann.id, token) }
            hears[0](refused(SessionEnd.REMOVED))
            plain.live.refresh()
            until("it says why") { plain.ended == SessionEnd.REMOVED }
            hears[1](refused(SessionEnd.DELETED))
            until({ "${plain.state} ${plain.ended}" }) { plain.state to plain.ended == AccountState.SIGNED_OUT to SessionEnd.DELETED }
        }
    }

    /** The file that says whose wish it was cannot be read: nobody is told that somebody else did it, and later nobody either. [isOwn]: else it is said as soon as that is known. */
    @Test fun nobodyIsToldWhoDeletedItBeforeThatIsKnown() = listOf(true, false).forEach { isOwn -> test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            if (isOwn) {
                server.loses = { it.path == "/v1/account/delete" }
                assertEquals(DeletionAnswer.Unknown, plain.account.deleteAccount())
            } else {
                val _ = plain.life.wantDeletion()
                server.end(ann, ""","reason":"account_deleted"""")
            }
            val file = phone.owed.resolve("deletions.json")
            assertTrue(file.setReadable(false))
            assertTrue(plain.ask().isFailure)
            plain.until(AccountState.SIGNED_OUT)
            plain.live.refresh()
            // Whoever begins to listen hears what shows now. What has been heard so far may be of before.
            assertEquals(MessagesEvent.Account(AccountState.SIGNED_OUT), plain.live.events().first { it is MessagesEvent.Account })
            assertNull(plain.ended)
            assertTrue(file.setReadable(true))
            plain.live.refresh()
            until({ "${plain.ended}" }) { plain.ended == if (isOwn) null else SessionEnd.DELETED }
            assertEquals(Who.Nobody, plain.life.who())
        }
    } }

    /** What is owed is looked at behind a sign-in, and a list cannot be read just then. The session that is on goes on, and hears of its end. */
    @Test fun aListThatCannotBeReadForAMomentEndsNoSession() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            val _ = plain.life.wantDeletion()
            val file = phone.owed.resolve("deletions.json")
            assertTrue(file.setReadable(false))
            plain.account.payOwed()
            assertEquals(MessagesEvent.Account(AccountState.READY), plain.live.events().first { it is MessagesEvent.Account })
            assertTrue(file.setReadable(true))
            server.end(ann, ""","reason":"account_deleted"""")
            assertTrue(plain.ask().isFailure)
            plain.until(AccountState.SIGNED_OUT)
        }
    }

    private suspend fun AccountPhone.shows() = live.events().first { it is MessagesEvent.Account }.let { (it as MessagesEvent.Account).state }
    private suspend fun AccountPhone.says() = live.events().first { it is MessagesEvent.Ended }.let { (it as MessagesEvent.Ended).why }

    /** What lies in the folder cannot be listed for a moment: that is not "nobody". */
    @Test fun aFolderThatCannotBeListedForAMomentEndsNoSession() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            plain.folder.looks = { FolderFacts(it.session, it.isEraseOwed, null) }
            assertEquals(Who.NotNow, plain.life.who())
            plain.live.refresh()
            assertEquals(AccountState.READY, plain.shows())
            plain.folder.looks = { it }
            assertTrue(plain.ask().isSuccess)
        }
    }

    /** The key store does not answer for a moment, so the token cannot be read. That is no end either. */
    @Test fun aTokenThatCannotBeReadForAMomentEndsNoSession() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            phone.keys.isDown = true
            assertEquals(true, (LifeVault(plain.life, plain.folder.folder).load() as? Loaded.NotNow)?.isKnown, "proved nothing")
            plain.live.refresh()
            assertEquals(AccountState.READY, plain.shows())
            phone.keys.isDown = false
            assertTrue(plain.ask().isSuccess)
        }
    }

    /** First nobody can tell who is here. Then it is known, and only the token cannot be read: that is said, for nothing was known before. */
    @Test fun whatIsKnownByNowIsSaidThoughTheTokenIsMissing() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { it.lives(ann) }
        AccountPhone(phone, server).use { plain ->
            plain.folder.looks = { FolderFacts(FolderFacts.Session.NotNow, null, null) }
            plain.account.start()
            assertEquals(AccountState.LOADING, plain.shows())
            plain.folder.looks = { it }
            phone.keys.isDown = true
            assertEquals(true, (LifeVault(plain.life, plain.folder.folder).load() as? Loaded.NotNow)?.isKnown, "proved nothing")
            plain.live.refresh()
            assertEquals(AccountState.SETTING_UP, plain.shows())
            phone.keys.isDown = false
            assertTrue(plain.ask().isSuccess)
        }
    }

    /** The server has said why, and the disk cannot be read: the reason stands. */
    @Test fun aReasonStandsWhileTheDiskCannotBeRead() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            val _ = plain.life.wantDeletion()
            val file = phone.owed.resolve("deletions.json")
            assertTrue(file.setReadable(false))
            plain.live.refresh()
            server.end(ann, ""","reason":"device_removed"""")
            assertTrue(plain.ask().isFailure)
            for (isReadable in listOf(false, true)) {
                if (isReadable) assertTrue(file.setReadable(true))
                plain.live.refresh()
                assertEquals(AccountState.SIGN_IN_AGAIN, plain.shows())
                until({ "$isReadable: ${plain.ended}" }) { plain.ended == SessionEnd.REMOVED }
            }
        }
    }

    /** An erase that is known ends the session, whatever else cannot be read. When all can be, it is done, and nobody is here. */
    @Test fun aKnownEraseEndsTheSessionThoughMoreCannotBeRead() = test { server ->
        for (isSessionSeen in listOf(true, false)) {
            AccountPhone(phone(), server).use { plain ->
                plain.lives(ann)
                plain.account.payOwed()
                plain.notes.write(Deletions(mapOf(ann.id to PendingDelete(DeletionScope.WholeVault)), emptyList()))
                plain.folder.looks = { FolderFacts(if (isSessionSeen) it.session else FolderFacts.Session.NotNow, null, it.hasOthers) }
                assertEquals(Who.Going, plain.life.who())
                plain.live.refresh()
                assertEquals(AccountState.LOADING, plain.shows())
                val asked = server.asked.size
                assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
                assertEquals(asked, server.asked.size)
                plain.folder.looks = { it }
                plain.account.payOwed()
                assertEquals(AccountState.SIGNED_OUT, plain.shows())
            }
        }
    }

    /** A Sign Out that is remembered ends the session, by whichever way it was remembered. */
    @Test fun aRememberedSignOutEndsTheSessionThatIsOn() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            val list = phone.owed.resolve("signouts.json")
            if (!list.exists()) { phone.owed.mkdirs(); list.writeText("""{"owed":[]}""") }
            assertTrue(list.setReadable(false))
            plain.life.signOut()
            assertEquals(Who.Leaving, plain.life.who())
            plain.live.refresh()
            assertEquals(AccountState.LOADING, plain.shows())
            assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
            assertTrue(list.setReadable(true))
        }
    }

    /** The list could not be read at the start. A question looks again, and the start is made up for. [why]: the server has ended the session meanwhile, and that is what is said. */
    @Test fun aQuestionLooksAgainAfterAStartThatCouldNotRead() = test { server ->
        for (why in listOf(null, SessionEnd.REMOVED, SessionEnd.DELETED)) for (isHeardBefore in listOf(false, true)) {
            if (why == null && isHeardBefore) continue
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.account.payOwed()
                val _ = plain.life.wantDeletion()
            }
            val file = phone.owed.resolve("deletions.json")
            assertTrue(file.setReadable(false))
            AccountPhone(phone, server).use { plain ->
                plain.account.start()
                assertEquals(AccountState.LOADING, plain.shows())
                assertFalse(plain.life.hasStarted)
                // Still unreadable: the question finds nobody to ask for.
                assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
                assertEquals(AccountState.LOADING, plain.shows())
                if (why != null) {
                    server.end(ann, ""","reason":"${why.wireName}"""")
                    if (isHeardBefore) {
                        plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })(refused(why))
                        plain.live.refresh()
                        assertEquals(AccountState.LOADING, plain.shows())
                    }
                }
                assertTrue(file.setReadable(true))
                assertEquals(why == null, plain.ask().isSuccess)
                val expected = when (why) { null -> AccountState.READY; SessionEnd.DELETED -> AccountState.SIGNED_OUT; else -> AccountState.SIGN_IN_AGAIN }
                until({ "$why, $isHeardBefore: ${plain.state} ${plain.ended}" }) { plain.state == expected && plain.ended == why }
                until({ "$why, $isHeardBefore: the start has run. ${plain.log} ${server.asked.map { it.path }}" }) { plain.life.hasStarted }
            }
        }
    }

    /** What this phone has done itself towards a deletion. [WANTED]: written down, and it ended before the server was asked. [SENT]: asked for, and the answer was lost. */
    private enum class OwnDeletion { NONE, WANTED, SENT }

    /**
     * Nobody is known to be here yet, and the word takes all that says who was. She reads that it was done elsewhere, whenever the file can be read again: before the word is written, or right
     * after that has failed. The second order names her by itself, for her session opens, and is here so that both say the same. If the server was asked from here, she reads nothing of elsewhere.
     */
    @Test fun aDeletionThatIsHeardOfBeforeAnybodyIsKnownIsSaid() = test { server ->
        for (own in OwnDeletion.entries) for (isReadInBetween in listOf(false, true)) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.account.payOwed()
                when (own) {
                    OwnDeletion.NONE -> plain.notes.write(Deletions(mapOf(ben.id to PendingDelete(DeletionScope.AccountOnly)), emptyList()))
                    OwnDeletion.WANTED -> { val _ = plain.life.wantDeletion() }
                    OwnDeletion.SENT -> {
                        server.loses = { it.path == "/v1/account/delete" }
                        assertEquals(DeletionAnswer.Unknown, plain.account.deleteAccount())
                        server.loses = { false }
                    }
                }
                assertEquals(listOf(own == OwnDeletion.SENT).filter { own != OwnDeletion.NONE }, plain.notes.deletions().wishes.map { it.isSent })
            }
            val file = phone.owed.resolve("deletions.json")
            assertTrue(file.setReadable(false))
            val behind = Behind()
            AccountPhone(phone, server, behind).use { plain ->
                plain.account.start()
                assertEquals(AccountState.LOADING, plain.shows())
                val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
                // Nobody looks but this test.
                behind.isHeld = true
                hears(refused(SessionEnd.DELETED))
                if (isReadInBetween) plain.folder.looks = { assertTrue(file.setReadable(true)); it } else assertTrue(file.setReadable(true))
                plain.live.refresh()
                plain.folder.looks = { it }
                assertEquals(AccountState.SIGNED_OUT, plain.shows())
                plain.live.refresh()
                val reason = SessionEnd.DELETED.takeUnless { own == OwnDeletion.SENT }
                assertEquals(AccountState.SIGNED_OUT to reason, plain.shows() to plain.says(), "$own, in between: $isReadInBetween")
                assertEquals(Who.Nobody, plain.life.who())
                behind.isHeld = false
            }
        }
    }

    /**
     * Her session is over, and she is asked to sign in again. The start asks with its token, hears that the account is deleted, and has erased everything before the same word, from a question that
     * was asked earlier, is written. Nothing says by then who was here, and it is her news all the same.
     */
    @Test fun aDeletionThatTheStartHearsOfFirstIsSaid() = test { server ->
        val phone = phone()
        val token = AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            plain.custody.token(SecretItem.Session)!!.use { held -> held.sent().also { plain.life.ended(held.id, ProofWord.CannotSay, null) } }
        }
        val behind = Behind()
        AccountPhone(phone, server, behind).use { plain ->
            assertTrue((plain.life.who() as Who.Here).isOver)
            val hears = plain.live.hears(ann.id, token)
            server.end(ann, ""","reason":"${SessionEnd.DELETED.wireName}"""")
            behind.isHeld = true
            hears(refused(SessionEnd.DELETED))
            plain.life.start()
            assertEquals(Who.Nobody, plain.life.who())
            plain.live.refresh()
            assertEquals(AccountState.SIGNED_OUT to SessionEnd.DELETED, plain.shows() to plain.says())
            behind.isHeld = false
        }
    }

    /** At one look her session cannot be read, and at the next it can. That is not "nobody": the word waits until it is known whose news it is, and then it is hers. */
    @Test fun aLookThatFailsTakesNoReasonAway() = test { server ->
        var at = 0
        while (true) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.account.payOwed()
            }
            val file = phone.messages.resolve(StoreFolder.SESSION)
            assertTrue(file.setReadable(false))
            val behind = Behind()
            var looks = 0
            AccountPhone(phone, server, behind).use { plain ->
                plain.account.start()
                assertEquals(AccountState.LOADING, plain.shows())
                val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
                behind.isHeld = true
                assertTrue(file.setReadable(true))
                hears(refused(SessionEnd.DELETED))
                plain.folder.looks = { if (looks++ == at) FolderFacts(FolderFacts.Session.NotNow, it.isEraseOwed, it.hasOthers) else it }
                plain.live.refresh()
                plain.folder.looks = { it }
                plain.live.refresh()
                assertEquals(AccountState.SIGNED_OUT to SessionEnd.DELETED, plain.shows() to plain.says(), "look $at")
                assertEquals(Who.Nobody, plain.life.who())
                behind.isHeld = false
            }
            if (looks <= at++) break
        }
        assertTrue(at > 2, "$at looks")
    }

    /** The same process has shown her, so her name is still known. She has left all the same, and the session is over at once. */
    @Test fun aDeletionAfterASignOutThatWaitsIsNotSaidToWhoeverIsLeft() = test { server ->
        val phone = phone()
        val list = phone.owed.resolve("signouts.json")
        val behind = Behind()
        AccountPhone(phone, server, behind).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            assertEquals(AccountState.READY, plain.shows().let { if (it == AccountState.SETTING_UP) AccountState.READY else it })
            val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
            if (!list.exists()) { phone.owed.mkdirs(); list.writeText("""{"owed":[]}""") }
            assertTrue(list.setReadable(false))
            plain.life.signOut()
            assertEquals(Who.Leaving, plain.life.who())
            plain.live.refresh()
            behind.isHeld = true
            hears(refused(SessionEnd.DELETED))
            assertEquals(AccountState.SIGNED_OUT to null, plain.shows() to plain.says())
            plain.live.refresh()
            assertTrue(list.setReadable(true))
            plain.life.payOwed()
            plain.live.refresh()
            assertEquals(AccountState.SIGNED_OUT to null, plain.shows() to plain.says())
            assertEquals(Who.Nobody, plain.life.who())
            behind.isHeld = false
        }
    }

    /** She has tapped Sign Out, and that waits. What the server says of her account then is no news for whoever holds the phone. */
    @Test fun aDeletionAfterASignOutThatWaitsIsNotSaid() = test { server ->
        val phone = phone()
        val list = phone.owed.resolve("signouts.json")
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            if (!list.exists()) { phone.owed.mkdirs(); list.writeText("""{"owed":[]}""") }
            assertTrue(list.setReadable(false))
            plain.life.signOut()
            assertEquals(Who.Leaving, plain.life.who())
        }
        val behind = Behind()
        AccountPhone(phone, server, behind).use { plain ->
            plain.account.start()
            assertEquals(AccountState.LOADING, plain.shows())
            val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
            behind.isHeld = true
            hears(refused(SessionEnd.DELETED))
            plain.live.refresh()
            assertTrue(list.setReadable(true))
            plain.life.payOwed()
            plain.live.refresh()
            assertEquals(AccountState.SIGNED_OUT to null, plain.shows() to plain.says())
            behind.isHeld = false
        }
    }

    /** Coming back and a question both make up for the start, at the same time. Ann has left before, and another account's deletion is owed too. Both are done, and the question has its answer. */
    @Test fun twoMakeUpForOneStartAtOnce() = test { server ->
        repeat(20) { round ->
            val phone = phone()
            val list = phone.owed.resolve("signouts.json")
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.account.payOwed()
                plain.notes.write(Deletions(mapOf(ben.id to PendingDelete(DeletionScope.AccountOnly)), emptyList()))
                if (!list.exists()) list.writeText("""{"owed":[]}""")
                assertTrue(list.setReadable(false))
                plain.account.signOut()
                assertEquals(Who.Leaving, plain.life.who())
            }
            assertTrue(list.setReadable(true))
            val wish = phone.owed.resolve("leaving.json")
            assertTrue(wish.setReadable(false))
            AccountPhone(phone, server).use { plain ->
                plain.account.start()
                assertEquals(AccountState.LOADING, plain.shows())
                assertEquals(1, server.live(ann), "round $round: nobody is signed out yet")
                assertTrue(wish.setReadable(true))
                val asks = List(2) { async(Dispatchers.Default) { plain.ask() } }
                plain.account.setActive(true)
                asks.forEach { assertTrue(it.await().exceptionOrNull() is ServerError.NoToken, "round $round") }
                plain.until(AccountState.SIGNED_OUT)
                until("round $round: her session is over, and the start has run") { server.live(ann) == 0 && plain.life.hasStarted }
                plain.account.payOwed()
                assertEquals(Who.Nobody, plain.life.who())
                assertTrue(plain.notes.deletions().debts.isEmpty(), "round $round")
                assertFalse(wish.exists(), "round $round")
            }
        }
    }

    /** Two questions wait for what is stored as somebody else signs in. One is for whoever is here, and one is for the account of before: that one never goes out with the next token. */
    @Test fun aQuestionThatWaitsIsNotAskedForTheNextAccount() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            val _ = plain.life.wantDeletion()
        }
        val file = phone.owed.resolve("deletions.json")
        assertTrue(file.setReadable(false))
        AccountPhone(phone, server).use { plain ->
            plain.account.start()
            assertEquals(AccountState.LOADING, plain.shows())
            assertTrue(file.setReadable(true))
            val begun = plain.account.beginSignIn()
            val (isLooking, mayLook, hasBegun) = List(3) { CompletableDeferred<Unit>() }
            plain.folder.looks = { val _ = isLooking.complete(Unit); mayLook.await(); it }
            val any = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { plain.ask() }
            val hers = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { runCatching { plain.live.callsOf(ann.id).ask { ApiCall("GET", "/v1/hers", it) } } }
            isLooking.await()
            // It is answered in its turn, after both have come to their wait. Who asks only during the change is told at once that nobody is here.
            val _ = plain.live.isAtRest()
            val changes = async(Dispatchers.Default) {
                plain.live.change {
                    val _ = hasBegun.complete(Unit)
                    server.open(ben).use { token -> (plain.life.signIn(begun, ben.signedIn, token) as? Taken.Asks)?.let { plain.life.confirm(it) } }
                }
            }
            hasBegun.await()
            val isProof = !any.isCompleted && !hers.isCompleted
            // First, or the process would never end.
            plain.folder.looks = { it }
            val _ = mayLook.complete(Unit)
            assertTrue(isProof, "proved nothing: they waited for nobody")
            val _ = changes.await()
            assertTrue(hers.await().exceptionOrNull() is ServerError.NoToken)
            assertEquals(0, server.asked.count { it.path == "/v1/hers" })
            assertTrue(any.await().let { it.isSuccess || it.exceptionOrNull() is ServerError.NoToken })
            assertEquals(ben.id, (plain.life.who() as? Who.Here)?.account)
            assertTrue(plain.ask().isSuccess)
        }
    }

    /** The process began while the phone was locked. What a start has to do is done when Plain comes to the front, whoever is here by then. */
    @Test fun aStartOnALockedPhoneIsMadeUpFor() = test { server ->
        for (isSomebody in listOf(false, true)) {
            val phone = phone()
            if (isSomebody) AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                server.instead = { it.path == "/v1/auth/sign-out" && run { cut(); true } }
                plain.account.signOut()
                plain.account.payOwed()
                server.instead = { false }
                assertEquals(1, server.live(ann))
            }
            phone.keys.wasPhoneUnlocked = false
            AccountPhone(phone, server).use { plain ->
                plain.account.start()
                assertEquals(AccountState.LOADING, plain.state)
                phone.keys.wasPhoneUnlocked = true
                plain.account.setActive(true)
                plain.until(AccountState.SIGNED_OUT)
                until("her session is over") { server.live(ann) == 0 }
            }
        }
    }

    /** The session has its token in the vault alone, and what the start needs to put it back cannot be read. It is put back when she comes back. */
    @Test fun aStartThatCouldNotReadAllIsMadeUpFor() = test { server ->
        for (isKeystore in listOf(true, false)) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.custody.token(SecretItem.Session)!!.use { held -> held.store { plain.custody.writeOwed(SecretItem.ResetProof(isProof = false, ann.id, 1uL, held.id), it) } }
                plain.custody.delete(SecretItem.Session)
            }
            AccountPhone(phone, server).use { plain ->
                if (isKeystore) phone.keys.isDown = true else plain.folder.looks = { FolderFacts(FolderFacts.Session.NotNow, it.isEraseOwed, it.hasOthers) }
                plain.account.start()
                assertFalse(plain.life.hasStarted)
                phone.keys.isDown = false
                plain.folder.looks = { it }
                plain.account.setActive(true)
                plain.until(AccountState.READY)
                until("the start has run") { plain.life.hasStarted }
            }
        }
    }

    // Delete Account

    /** Whoever pays is gone between the answer to a deletion and the moment in which it is heard. It is heard all the same. */
    @Test fun anAnswerToADeletionIsHeardThoughItsAskerIsGone() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.loses = { it.path == "/v1/account/delete" }
            assertEquals(DeletionAnswer.Unknown, plain.account.deleteAccount())
            server.loses = { false }
            val mayPay = CompletableDeferred<Unit>()
            val pays = launch(Dispatchers.Default) { mayPay.await(); plain.life.payOwed() }
            plain.atAnswer = { pays.cancel() }
            val _ = mayPay.complete(Unit)
            pays.join()
            plain.until(AccountState.SIGNED_OUT)
            until("it is done here") { runBlocking { plain.life.who() } == Who.Nobody }
        }
    }

    /** The server has said yes, and the disk does not take it. The session is over at once, and the server is not asked again for what it has said. */
    @Test fun aYesToADeletionThatTheDiskRefusesIsKept() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.custody.storeMade(ann.id, ann.key)
            watchDisk { step, file -> if (step == "Write" && ann.id in server.deleted && file.path.startsWith(phone.owed.path) && file.name.startsWith("deletions")) throw IOException("the disk") }
            assertEquals(DeletionAnswer.Unknown, plain.account.deleteAccount())
            assertEquals(AccountState.SIGNED_OUT, plain.live.events().first { it is MessagesEvent.Account }.let { (it as MessagesEvent.Account).state })
            assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
            plain.account.payOwed()
            plain.account.setActive(true)
            assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
            assertTrue(phone.keysOf(ann).isNotEmpty())
            watchDisk(null)
            plain.account.payOwed()
            assertEquals(emptyList<SecretItem>(), phone.keysOf(ann))
            assertFalse(phone.store.exists())
            assertEquals(1, server.count("/v1/account/delete"))
            assertNull(plain.ended)
        }
    }

    /** Whatever another request of the session hears between any two steps of the deletion, it is no news from elsewhere. */
    @Test fun theOwnDeletionIsNeverNewsFromElsewhere() = test { server ->
        var at = 0
        while (true) {
            var looks = 0
            AccountPhone(phone(), server).use { plain ->
                plain.lives(ann)
                plain.folder.looks = { if (!plain.phone.store.exists() && looks++ == at) { val _ = plain.ask() }; it }
                assertEquals(DeletionAnswer.Deleted, plain.account.deleteAccount())
                plain.folder.looks = { it }
                plain.until(AccountState.SIGNED_OUT)
                assertNull(plain.ended, "look $at")
            }
            if (looks <= at++) break
        }
        assertTrue(at > 2, "$at looks")
    }

    /** The server has deleted it, its answer is lost, the session hears of it, and the disk takes no word of it. */
    @Test fun aDeletionIsNotSaidToBeDoneBeforeTheDiskHasIt() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            val isFirst = AtomicBoolean(true)
            server.instead = { asked ->
                if (asked.path != "/v1/account/delete" || !isFirst.compareAndSet(true, false)) false else {
                    watchDisk { step, file -> if (step == "Write" && file.path.startsWith(phone.owed.path) && file.name.startsWith("deletions")) throw IOException("the disk") }
                    server.end(ann, ""","reason":"account_deleted"""")
                    runBlocking { val _ = plain.ask() }
                    cut()
                    true
                }
            }
            val said = runCatching { plain.account.deleteAccount() }
            assertTrue(said.exceptionOrNull() is IOException || said.getOrNull() == DeletionAnswer.Unknown, "$said")
            watchDisk(null)
            plain.account.payOwed()
            until("it is done") { !phone.store.exists() }
            assertEquals(emptyList<SecretItem>(), phone.keysOf(ann))
        }
    }

    /** The first one was done, and its answer was lost. Whatever keeps the server from answering the second one says nothing of the first. */
    @Test fun aRepeatedDeletionThatIsNotAnsweredIsAskedAgain() = test { server ->
        for (status in listOf(426, 429)) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.custody.storeMade(ann.id, ann.key)
                server.loses = { it.path == "/v1/account/delete" }
                assertEquals(DeletionAnswer.Unknown, plain.account.deleteAccount())
                server.loses = { false }
                server.instead = { it.path != "/v1/account/status" && run { say(status, if (status == 426) """{"error":"upgrade_required","message":"m"}""" else """{"error":"rate_limited","message":"m"}"""); true } }
                plain.account.signOut()
                plain.account.payOwed()
                assertEquals(1, plain.phone.keysOf(ann).count { (it as SecretItem.Account).origin == Origin.Made }, "$status")
                assertTrue(phone.owed.resolve("deletions.json").exists(), "$status: the wish is gone")
            }
            server.instead = { false }
            AccountPhone(phone, server).use { next ->
                next.account.start()
                next.account.payOwed()
                assertEquals(emptyList<SecretItem>(), phone.keysOf(ann), "$status")
            }
        }
    }

    /** Asked for the first time it is a no like any other: the server has not done it. */
    @Test fun aFirstDeletionThatTheServerPutsOffIsRefused() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.instead = { it.path == "/v1/account/delete" && run { say(429, """{"error":"rate_limited","message":"m"}"""); true } }
            assertEquals(DeletionAnswer.Refused, plain.account.deleteAccount())
            assertTrue(plain.phone.owed.resolve("deletions.json").run { !exists() })
        }
    }

    // What was begun and is over

    /** The person said no while the yes waited for its turn. */
    @Test fun aNoThatComesBeforeTheSwitchIsCarriedOutCounts() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            val isHeld = CompletableDeferred<Unit>()
            val mayGo = CompletableDeferred<Unit>()
            val holder = async { plain.live.change { val _ = isHeld.complete(Unit); mayGo.await() } }
            isHeld.await()
            val yes = async { runCatching { plain.account.confirm(switch) } }
            repeat(20) { yield(); val _ = plain.live.isAtRest() }
            plain.account.cancel(switch)
            val _ = mayGo.complete(Unit)
            holder.await()
            assertTrue(yes.await().exceptionOrNull() is PlanIsOld)
            assertEquals(ann.id, (plain.life.who() as Who.Here).account)
            until("Ben's session is over") { server.live(ben) == 0 }
        }
    }

    @Test fun aSignInThatBeganBeforeADeletionIsNotAdoptedAfterIt() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val begun = plain.account.beginSignIn()
            assertEquals(DeletionAnswer.Deleted, plain.account.deleteAccount())
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ben.signedIn, server.open(ben)))
            assertEquals(Who.Nobody, plain.life.who())
            until("Ben's session is over") { server.live(ben) == 0 }
        }
    }

    /** The Keystore takes no new secret, so what a voided sign-in left cannot be written down as owed. The person leaves all the same, and the server is told from memory. */
    @Test fun aQuestionWhoseTokenCannotBeOwedHoldsNobodyBack() = test { server ->
        for (isDeletion in listOf(false, true)) AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val _ = plain.signIn(ben) as SignInResult.AsksToSwitch
            val bens = server.sessions.entries.single { it.value.account == ben.id && !it.value.isOver }.key
            val id = ResetProofs.tokenID(Base64URL.decode(bens)!!)!!
            watchDisk { step, file -> if (step == "Write" && id.hex in file.name) throw IOException("the disk") }
            val done = runCatching { if (isDeletion) plain.account.deleteAccount() else plain.account.signOut() }
            assertEquals(if (isDeletion) DeletionAnswer.Deleted else Unit, done.getOrElse { it })
            assertEquals(Who.Nobody, plain.life.who())
            until("Ben's session is over") { server.live(ben) == 0 }
            watchDisk(null)
        }
    }

    /** Whatever the person has done since: the server has deleted that account, and it is about nobody else. */
    @Test fun aDeletionThatIsConfirmedAfterTheNextPersonIsHereCountsForItsAccount() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            plain.custody.storeMade(ann.id, ann.key)
            server.hold("/v1/account/delete")
            val asks = async { plain.account.deleteAccount() }
            until("the deletion is asked") { "/v1/account/delete" in server.waiting }
            plain.account.confirm((plain.signIn(ben) as SignInResult.AsksToSwitch).switch)
            server.release("/v1/account/delete")
            assertEquals(DeletionAnswer.Deleted, asks.await())
            plain.account.payOwed()
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
            assertEquals(1, server.live(ben))
            assertEquals(emptyList<SecretItem>(), plain.phone.keysOf(ann))
        }
    }

    /** Two deletions are on their way, and neither gets its answer. That one of the accounts is gone is said to another question, and it is no answer about the other account. */
    @Test fun theWordThatOneAccountIsDeletedAnswersForNoOther() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.hold("/v1/account/delete")
            server.instead = { asked -> (asked.path == "/v1/account/delete").also { if (it) cut() } }
            val anns = async { plain.account.deleteAccount() }
            until("the first is asked") { "/v1/account/delete" in server.waiting }
            plain.account.confirm((plain.signIn(ben) as SignInResult.AsksToSwitch).switch)
            plain.custody.storeMade(ben.id, ben.key)
            val asked = server.waiting.size
            val bens = async { plain.account.deleteAccount() }
            until("the second is asked") { server.waiting.size > asked }
            server.end(ben, ""","reason":"account_deleted"""")
            assertTrue(plain.ask().isFailure)
            server.release("/v1/account/delete")
            assertEquals(DeletionAnswer.Unknown to DeletionAnswer.Deleted, anns.await() to bens.await())
            assertEquals(Who.Nobody to emptyList<SecretItem>(), plain.life.who() to plain.phone.keysOf(ben))
            assertEquals(AccountState.SIGNED_OUT to null, plain.state to plain.ended)
        }
    }

    // Leaving

    private suspend fun waits(process: LifeProcess, isTrue: suspend () -> Unit) {
        val list = process.phone.owed.resolve("signouts.json")
        val was = if (list.exists()) list.readText() else null.also { process.phone.owed.mkdirs(); list.writeText("""{"owed":[]}""") }
        assertTrue(list.setReadable(false))
        process.life.signOut()
        assertEquals(Who.Leaving, process.life.who())
        isTrue()
        assertTrue(list.setReadable(true))
        if (was == null) assertTrue(list.delete())
    }

    /** The wish of the person before could not be taken off the disk. The next one's is another. */
    @Test fun theLeftoverOfAnEarlierSignOutTakesNoWishAway() = runBlocking {
        val process = joined()
        waits(process) {}
        watchDisk { step, file -> if (step == "Delete" && file.name == "leaving.json") throw IOException("the disk") }
        process.life.finishSignOut()
        assertEquals(Who.Nobody, process.life.who())
        process.signIn(ben)!!
        watchDisk(null)
        waits(process) {
            process.life.start()
            assertEquals(Who.Leaving, process.life.who())
            assertEquals(Who.Leaving, LifeProcess(process.phone, stage).life.who())
        }
        process.life.finishSignOut()
        assertEquals(Who.Nobody, process.life.who())
    }

    /** Sign Out was decided, the process died before anything went, and the token of the session cannot be read now. Nobody is shown. */
    @Test fun aDecidedSignOutIsDecidedThoughTheTokenCannotBeRead() = runBlocking {
        val process = joined()
        val token = process.session()
        var died: LifePhone? = null
        watchDisk { step, file -> if (died == null && step == "Move" && file.name == "signouts.json") died = process.phone.copy(temporary.resolve("died-${count++}")) }
        val before = stage.copy()
        process.life.signOut()
        watchDisk(null)
        val phone = died!!
        assertTrue(phone.messages.resolve(StoreFolder.SESSION).exists())
        val item = phone.root.resolve("Keys").resolve(SecretItem.Session.name)
        assertTrue(item.setReadable(false))
        val next = LifeProcess(phone, before)
        assertTrue(next.life.who() !is Who.Here, "${next.life.who()}")
        next.life.start()
        assertTrue(item.exists().not() || item.setReadable(true))
        next.life.start()
        assertEquals(Who.Nobody, next.life.who())
        assertFalse(phone.store.exists())
        assertTrue(before.known(token).isOver)
    }

    /** Whoever asked is gone, and the person has left all the same. */
    @Test fun aSignOutGoesOnWithoutWhoeverAskedForIt() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val _ = plain.signIn(ben) as SignInResult.AsksToSwitch
            val isHeld = CompletableDeferred<Unit>()
            val mayGo = CompletableDeferred<Unit>()
            val leaves = async { plain.account.signOut() }
            plain.folder.looks = { val _ = isHeld.complete(Unit); mayGo.await(); it }
            isHeld.await()
            leaves.cancel()
            val _ = mayGo.complete(Unit)
            leaves.join()
            plain.folder.looks = { it }
            assertTrue(plain.life.who() == Who.Nobody || server.live(ben) == 1, "the question is gone, and she is here")
        }
    }
}

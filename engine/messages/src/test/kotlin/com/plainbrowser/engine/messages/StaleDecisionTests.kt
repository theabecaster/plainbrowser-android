package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** What was decided, or asked of the server, for one session comes to its end after another one began, or none is left. */
@ExtendWith(NoFolderFlush::class)
class StaleDecisionTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)
    private val gone = ID16.random()
    private val kept = ann.record()

    @AfterEach fun allIsReadable() { watchDisk(null); temporary.walk().forEach { val _ = it.setReadable(true) } }

    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)
    private fun test(work: suspend CoroutineScope.(AccountTestServer) -> Unit) = AccountTestServer().use { server ->
        runBlocking { work(server) }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }

    /** Nobody could tell who was here when Ben's sign-in began. Ann has signed in since, and the question was about her session of before. */
    @Test fun aSwitchIsConfirmedOnlyForTheSessionItWasAskedOf() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            plain.folder.looks = { FolderFacts(FolderFacts.Session.NotNow, it.isEraseOwed, it.hasOthers) }
            val begun = plain.account.beginSignIn()
            plain.folder.looks = { it }
            val switch = (plain.account.signIn(begun, ben.signedIn, server.open(ben)) as SignInResult.AsksToSwitch).switch
            assertEquals(SignInResult.Done, plain.signIn(ann))
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is PlanIsOld)
            assertEquals(ann.id, (plain.life.who() as Who.Here).account)
            until("Ben's session is over") { server.live(ben) == 0 }
            assertEquals(ann.texts.toSet(), plain.folder.shown().toSet())
        }
    }

    /** She has tapped Sign Out, and it waits for what still runs. A sign-in that begins meanwhile is of before it all the same. */
    @Test fun aSignInThatBeganDuringASignOutDoesNotUndoIt() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            val _ = plain.signIn(ben) as SignInResult.AsksToSwitch
            val isHeld = CompletableDeferred<Unit>()
            val mayGo = CompletableDeferred<Unit>()
            val holder = async { plain.live.change { val _ = isHeld.complete(Unit); mayGo.await() } }
            isHeld.await()
            val leaves = async { plain.account.signOut() }
            until("the sign-out has begun") { server.live(ben) == 0 }
            val begun = plain.account.beginSignIn()
            val _ = mayGo.complete(Unit)
            holder.await()
            leaves.await()
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ann.signedIn, server.open(ann)))
            assertEquals(Who.Nobody, plain.life.who())
            until("its session is over") { server.live(ann) == 0 }
        }
    }

    /** Her token is owed, so she has left, and one read after that is refused. [isDamaged]: her session cannot be read, and she leaves all the same. */
    @Test fun aSignInOfBeforeIsOverAsSoonAsTheTokenIsOwed() = listOf(false, true).forEach { isDamaged -> test { server ->
        var at = 0
        while (true) {
            val phone = phone()
            var reads = 0
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann, gone, kept)
                if (isDamaged) phone.messages.resolve(StoreFolder.SESSION).writeText("{")
                val token = plain.custody.token(SecretItem.Session)!!.use { it.id }
                val begun = plain.life.begins()
                // Tapped before that.
                val tapped = Standing(begun.epoch)
                phone.keys.before = { if (phone.root.resolve("Keys").list().orEmpty().any { SecretItem.named(it) == SecretItem.SignOutToken(token) } && reads++ >= at) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
                val left = runCatching { plain.live.change { plain.life.signOut(tapped) } }
                phone.keys.before = {}
                assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ann.signedIn, server.open(ann)), "read $at, $left")
                plain.account.payOwed()
                if (!isDamaged) assertEquals(Who.Nobody, plain.life.who(), "read $at")
                until("both sessions are over") { isDamaged || server.live(ann) == 0 }
            }
            if (reads <= at++) break
        }
        assertTrue(at > 1)
    } }

    /** The same when her token is on the disk and that takes nothing after it, and when she has to wait because something of hers cannot be read. */
    @Test fun aSignInOfBeforeIsOverWhenTheSignOutHasToWait() = listOf(true, false).forEach { isWritten -> test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            val token = plain.custody.token(SecretItem.Session)!!.use { it.id }
            val begun = plain.life.begins()
            val tapped = Standing(begun.epoch)
            val list = phone.owed.resolve("signouts.json")
            var isRefused = false
            if (isWritten) watchDisk { step, _ -> if (step == "Write" && phone.owes(token)) { isRefused = true; throw IOException("the disk") } }
            else { phone.owed.mkdirs(); list.writeText("[]"); assertTrue(list.setReadable(false)) }
            val left = runCatching { plain.live.change { plain.life.signOut(tapped) } }
            watchDisk(null)
            assertEquals(isWritten, isRefused)
            assertEquals(if (isWritten) Who.Nobody else Who.Leaving, plain.life.who())
            assertNull(left.exceptionOrNull())
            assertEquals(SignInResult.TooLate, runCatching { plain.account.signIn(begun, ann.signedIn, server.open(ann)) }.getOrNull())
            if (!isWritten) { assertTrue(list.setReadable(true)); assertTrue(list.delete()) }
        }
    } }

    private fun LifeProcess.owes(token: ID16) = phone.owes(token)
    private fun LifePhone.owes(token: ID16) = root.resolve("Keys").list().orEmpty().any { SecretItem.named(it) == SecretItem.SignOutToken(token) }

    /** The same when only the session's file names her token: it is owed right before the erase, and then nothing can be read, or the disk takes nothing more. */
    @Test fun aSignInOfBeforeIsOverWhenOnlyTheFileNamesTheToken() = listOf(true, false).forEach { isRefused -> runBlocking {
        val process = lives()
        val token = process.custody.token(SecretItem.Session)!!.use { held -> held.store { process.custody.writeOwed(SecretItem.ResetProof(isProof = false, ann.id, 1uL, held.id), it) }; held.id }
        process.phone.keys.isDown = true
        process.life.signOut()
        process.phone.keys.isDown = false
        assertEquals(Who.Leaving, process.life.who())
        process.custody.delete(SecretItem.Session)
        val begun = process.life.begins()
        watchDisk { step, file ->
            if (step == "Write" && SecretItem.named(file.name.removeSuffix(".new")) == SecretItem.Session || isRefused && step == "Write" && process.owes(token)) throw IOException("the disk")
        }
        process.phone.keys.before = { if (!isRefused && process.owes(token)) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
        process.life.finishSignOut()
        process.phone.keys.before = {}
        watchDisk(null)
        assertTrue(process.owes(token))
        assertEquals(Who.Nobody, process.life.who())
        server.open(ann).use { assertTrue(runCatching { process.life.signIn(begun, ann.signedIn, it) }.exceptionOrNull() is PlanIsOld) }
    } }

    /** She has left with the write of her token, and what comes after it is refused. A sign-in that begins from then on is after her, and stands. */
    @Test fun aSignInThatBeginsAfterTheDepartureStands() = runBlocking {
        val process = lives()
        val token = process.custody.token(SecretItem.Session)!!.use { it.id }
        var later: Deferred<Standing>? = null
        process.phone.keys.before = {
            if (later?.isCompleted != true && process.owes(token)) {
                if (later == null) later = async(start = CoroutineStart.UNDISPATCHED) { process.life.begins() }
                throw KeyRefusal(KeyRefusal.Reason.NotNow)
            }
        }
        process.life.signOut()
        process.phone.keys.before = {}
        assertEquals(Who.Nobody, process.life.who())
        val begun = later!!.await()
        server.open(ann).use { key -> assertTrue(runCatching { process.life.signIn(begun, ann.signedIn, key) }.getOrNull() is Taken.In) }
    }

    /** She leaves a session that is over already, and one file does not go. She has left all the same, and the rest is owed. */
    @Test fun aSignOutIsDoneThoughAFileStays() = runBlocking {
        val process = lives()
        process.life.ended(process.custody.token(SecretItem.Session)!!.use { it.id }, ProofWord.No, EndReason.Removed)
        assertTrue((process.life.who() as Who.Here).isOver)
        val stays = process.phone.messages.resolve("stays").also { it.mkdirs() }
        stays.resolve("file").writeText("x")
        assertTrue(stays.setWritable(false))
        val left = runCatching { process.life.signOut() }
        assertTrue(stays.resolve("file").exists())
        assertTrue(stays.setWritable(true))
        assertNull(left.exceptionOrNull())
        assertEquals(Who.Nobody, process.life.who())
    }

    /** Whoever heard of an end is told that the disk did not take it, and says it again. */
    @Test fun anEndThatTheDiskRefusesIsNoneYet() = runBlocking {
        val process = lives()
        val token = process.custody.token(SecretItem.Session)!!.use { it.id }
        watchDisk { step, file -> if (step == "Write" && file.path.startsWith(process.phone.messages.path)) throw IOException("the disk") }
        assertTrue(runCatching { process.life.ended(token, ProofWord.No, EndReason.Removed) }.exceptionOrNull() is IOException)
        watchDisk(null)
        assertFalse((process.life.who() as Who.Here).isOver)
        process.life.ended(token, ProofWord.No, EndReason.Removed)
        assertTrue((process.life.who() as Who.Here).isOver)
    }

    /** The disk takes no word of the end. It is said again before anything else changes who is here, and until then the session does not begin. */
    @Test fun anEndThatTheDiskRefusesIsWrittenLater() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            watchDisk { step, file -> if (step == "Write" && file.path.startsWith(phone.messages.path)) throw IOException("the disk") }
            server.end(ann, ""","reason":"device_removed"""")
            assertTrue(plain.ask().isFailure)
            plain.live.refresh()
            assertEquals(false to AccountState.SIGN_IN_AGAIN, (plain.life.who() as Who.Here).isOver to plain.state)
            watchDisk(null)
            assertTrue(plain.live.change { (plain.life.who() as Who.Here).isOver })
        }
    }

    /** An end is written, and before what follows from it another sign-in has its turn. Nothing of the end is about that one. */
    @Test fun anEndTakesNothingOfASignInThatComesBetweenItsTwoHalves() = runBlocking {
        val process = lives()
        val token = process.custody.token(SecretItem.Session)!!.use { it.id }
        val adopts = process.adopts(ann, server.open(ann))
        val isLooking = CompletableDeferred<Unit>()
        val mayGo = CompletableDeferred<Unit>()
        process.real.looks = { val _ = isLooking.complete(Unit); mayGo.await(); it }
        val ends = async { runCatching { process.life.ended(token, ProofWord.No, EndReason.Removed, ann.id) } }
        isLooking.await()
        val signsIn = async { adopts() }
        rests()
        val _ = mayGo.complete(Unit)
        val lease = signsIn.await()
        val _ = ends.await()
        assertFalse((process.life.who() as Who.Here).isOver)
        lease!!.check()
        assertFalse(SecretItem.EndedSession in process.custody.items())
    }

    /** Its first request is still on its way when a payment comes to the same wish. Only one of them asks, so no answer of an older one takes the wish from a younger one. */
    @Test fun aDeletionIsAskedForOnceAtATime() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.custody.storeMade(ann.id, ann.key)
            val asked = AtomicInteger()
            val mayAnswer = CountDownLatch(1)
            server.instead = { it.path == "/v1/account/delete" && asked.incrementAndGet() == 1 && run { val _ = mayAnswer.await(20, TimeUnit.SECONDS); say(429, """{"error":"rate_limited","message":"m"}"""); true } }
            server.loses = { it.path == "/v1/account/delete" }
            val first = async { plain.account.deleteAccount() }
            until("it is asked") { asked.get() == 1 }
            plain.account.payOwed()
            assertEquals(1, asked.get())
            mayAnswer.countDown()
            assertEquals(DeletionAnswer.Refused, first.await())
            server.loses = { false }
            plain.account.payOwed()
            assertEquals(ann.id in server.deleted, phone.root.resolve("Keys").list().orEmpty().none { SecretItem.named(it) is SecretItem.Account })
        }
    }

    /** Whoever pays is gone while the server is asked, and somebody else has the gate then. What it had taken is free again, and nothing secret stays open. */
    @Test fun aPaymentThatIsCancelledGivesBackWhatItHadTaken() = runBlocking {
        val process = lives()
        process.life.signOut()
        val isAsked = CompletableDeferred<Unit>()
        server.before = { if (it == "sign out") { val _ = isAsked.complete(Unit); awaitCancellation() } }
        val pays = launch { process.life.payOwed() }
        isAsked.await()
        val isLooking = CompletableDeferred<Unit>()
        val mayGo = CompletableDeferred<Unit>()
        process.real.looks = { val _ = isLooking.complete(Unit); mayGo.await(); it }
        val looks = async { process.life.who() }
        isLooking.await()
        pays.cancel()
        rests()
        val _ = mayGo.complete(Unit)
        val _ = looks.await()
        pays.join()
        server.before = {}
        process.life.payOwed()
        assertEquals(0, server.live(ann))
        assertTrue(process.phone.keys.opened.all { secret -> secret.all { it == 0.toByte() } })
    }

    /** Something else has the gate when she taps, and whoever asked for it is gone before it is free. */
    @Test fun aSignOutThatWasTappedIsDoneThoughItsAskerIsGone() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            val isHeld = CompletableDeferred<Unit>()
            val mayGo = CompletableDeferred<Unit>()
            plain.folder.looks = { facts -> val _ = isHeld.complete(Unit); mayGo.await(); facts }
            val looks = async { plain.life.who() }
            isHeld.await()
            val leaves = async(start = CoroutineStart.UNDISPATCHED) { plain.account.signOut() }
            leaves.cancel()
            val _ = mayGo.complete(Unit)
            val _ = looks.await()
            leaves.join()
            assertEquals(Who.Nobody, plain.life.who())
        }
    }

    /** Ann has tapped it in one session, and another one is here by the time it is done. */
    @Test fun aSignOutTakesOnlyTheSessionInWhichItWasTapped() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val tapped = plain.life.leaves()
            assertEquals(SignInResult.Done, plain.signIn(ann))
            assertTrue(runCatching { plain.life.signOut(tapped) }.exceptionOrNull() is PlanIsOld)
            assertEquals(ann.id, (plain.life.who() as Who.Here).account)
        }
    }

    @Test fun oneBeginningBringsOneSession() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            val begun = plain.account.beginSignIn()
            assertEquals(SignInResult.Done, plain.account.signIn(begun, ann.signedIn, server.open(ann)))
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ann.signedIn, server.open(ann)))
            until("the second one is over") { server.live(ann) == 1 }
        }
    }

    /** The second one owes the server nothing: its session is the one that is here. */
    @Test fun theSameAnswerTwiceLeavesTheSessionItBrought() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            val begun = plain.account.beginSignIn()
            val token = server.open(ann)
            val again = token.read(Secret::copyOf)
            assertEquals(SignInResult.Done, plain.account.signIn(begun, ann.signedIn, token))
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ann.signedIn, again))
            plain.account.payOwed()
            assertEquals(1, server.live(ann))
        }
    }

    /** What the server says of the session of before holds for the account, and the one that is open ends at once, with its reason. */
    @Test fun aDeletionThatTheSessionBeforeHearsOfEndsTheOneThatIsOpen() = test { server ->
        val behind = Behind()
        AccountPhone(phone(), server, behind).use { plain ->
            plain.lives(ann)
            val old = SessionToken.of(server.sessions.keys.single())!!
            val hear = plain.live.hears(ann.id, old)
            assertEquals(SignInResult.Done, plain.signIn(ann))
            behind.isHeld = true
            hear(ServerError.Refused(401, ServerError.SESSION_INVALID, null, SessionEnd.DELETED, "{}".toByteArray()))
            until("it is over") { plain.state == AccountState.SIGNED_OUT }
            behind.isHeld = false
            until("it says why") { plain.ended == SessionEnd.DELETED }
        }
    }

    /** The second one owes the server nothing: its session is the one that the person is asked about. */
    @Test fun theSameAnswerTwiceLeavesTheQuestionItsSession() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val begun = plain.account.beginSignIn()
            val token = server.open(ben)
            val again = token.read(Secret::copyOf)
            val asks = plain.account.signIn(begun, ben.signedIn, token) as SignInResult.AsksToSwitch
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ben.signedIn, again))
            assertNull(runCatching { plain.account.confirm(asks.switch) }.exceptionOrNull())
            plain.account.payOwed()
            assertEquals(ben.id to 1, (plain.life.who() as? Who.Here)?.account to server.live(ben))
        }
    }

    /** [isOver]: the server has ended the session, so it has no token that would be owed. */
    @Test fun aSignInThatBeganBeforeARememberedSignOutWasDoneDoesNotUndoIt() = listOf(false, true).forEach { isOver -> test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            if (isOver) {
                server.end(ann, ""","reason":"device_removed"""")
                assertTrue(plain.ask().isFailure)
                plain.until(AccountState.SIGN_IN_AGAIN)
            }
        }
        phone.owed.mkdirs()
        val list = phone.owed.resolve("signouts.json").apply { writeText("[]"); assertTrue(setReadable(false)) }
        AccountPhone(phone, server).use { plain ->
            plain.account.start()
            plain.account.signOut()
            assertEquals(Who.Leaving, plain.life.who())
            val begun = plain.account.beginSignIn()
            assertTrue(list.setReadable(true)); assertTrue(list.delete())
            plain.account.follow(flowOf(false, true))
            plain.until(AccountState.SIGNED_OUT)
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ann.signedIn, server.open(ann)))
            assertEquals(Who.Nobody, plain.life.who())
            until("both sessions are over") { server.live(ann) == 0 }
        }
    } }

    // Without HTTP

    private val server = LifeServer()
    private fun LifePhone.start() = LifeProcess(this, server)
    private fun LifePhone.notes() = owed.list().orEmpty().filter { it.endsWith(".note") } + root.resolve("Keys").list().orEmpty().filter { SecretItem.named(it) is SecretItem.NoteKey }

    private suspend fun lives(phone: LifePhone = phone()): LifeProcess = phone.start().also { process ->
        process.scan(ann, process.signIn(ann)!!)
        process.folder.store("record", kept, ann.text("record"))
        process.folder.store("forget", gone, ann.text("deleted message"))
    }

    private suspend fun rests() = repeat(200) { yield() }

    /** The server has deleted the account. A sign-in of the same account comes to its end between that word and what it does here. [isFirst]: before anything of the deletion waits. */
    @Test fun aDeletionTakesEverySessionOfTheAccount() = listOf(true, false).forEach { isFirst ->
        runBlocking {
            val process = lives()
            process.life.wantDeletion()
            val isAsked = CompletableDeferred<Unit>()
            val mayAnswer = CompletableDeferred<Unit>()
            server.before = { if (it == "delete") { val _ = isAsked.complete(Unit); mayAnswer.await() } }
            val deletion = async { process.sendDeletion() }
            isAsked.await()
            // Somebody looks, and all others wait until they have.
            val isLooking = CompletableDeferred<Unit>()
            val hasLooked = CompletableDeferred<Unit>()
            val token = server.open(ann)
            val adopts = process.adopts(ann, token)
            process.real.looks = { if (!hasLooked.isCompleted) { val _ = isLooking.complete(Unit); hasLooked.await() }; it }
            val looks = async { process.life.who() }
            isLooking.await()
            val into = if (isFirst) async { runCatching { adopts() } } else null
            rests()
            val _ = mayAnswer.complete(Unit)
            rests()
            val late = into ?: async { runCatching { adopts() } }
            rests()
            val _ = hasLooked.complete(Unit)
            val _ = looks.await()
            assertEquals(DeletionAnswer.Deleted, deletion.await())
            val _ = late.await()
            token.close()
            server.before = {}
            assertEquals(Who.Nobody, process.life.who(), "first $isFirst")
            assertFalse(process.phone.store.exists() || process.phone.messages.resolve(StoreFolder.SESSION).exists(), "first $isFirst")
            assertTrue(process.phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).none { it is SecretItem.Account }, "first $isFirst")
            process.life.payOwed()
            assertTrue(process.notes.deletions().run { debts.isEmpty() && wishes.isEmpty() }, "first $isFirst")
        }
    }

    /** What an old session had not sent is on its way when the account goes. */
    @Test fun aLateAnswerBringsNothingOfADeletedAccountBack() {
        val answers = mapOf<String, (OwedNote) -> NoteAnswer>(
            "sent" to { NoteAnswer.Sent }, "waits" to { NoteAnswer.Waits(it) }, "refused" to { NoteAnswer.Refused(it) }, "banned" to { NoteAnswer.Banned(it) }, "deleted" to { NoteAnswer.Deleted },
        )
        for ((name, answer) in answers) runBlocking {
            val process = lives()
            server.isSilent = true
            process.life.signOut()
            server.isSilent = false
            assertEquals(2, process.phone.notes().size)
            val isSent = CompletableDeferred<Unit>()
            val mayAnswer = CompletableDeferred<Unit>()
            server.before = { if (it == "send") { val _ = isSent.complete(Unit); mayAnswer.await() } }
            server.toNote = answer
            val pays = async { process.life.payOwed() }
            isSent.await()
            process.signIn(ann)!!
            process.life.wantDeletion()
            assertEquals(DeletionAnswer.Deleted, process.sendDeletion())
            assertEquals(emptyList<String>(), process.phone.notes(), name)
            val _ = mayAnswer.complete(Unit)
            pays.await()
            server.before = {}
            server.toNote = null
            assertEquals(emptyList<String>(), process.phone.notes(), "$name, after the answer")
        }
    }

    /** The same for what waits for the next session of the account, sent with that one. */
    @Test fun aLateAnswerForTheNextSessionBringsNothingBack() = runBlocking {
        val process = lives()
        server.toNote = { NoteAnswer.Refused(it) }
        process.life.signOut()
        process.life.payOwed()
        assertEquals(2, process.phone.notes().size)
        process.signIn(ann)!!
        val isSent = CompletableDeferred<Unit>()
        val mayAnswer = CompletableDeferred<Unit>()
        server.before = { if (it == "send") { val _ = isSent.complete(Unit); mayAnswer.await() } }
        val pays = async { process.life.payOwed() }
        isSent.await()
        process.life.wantDeletion()
        assertEquals(DeletionAnswer.Deleted, process.sendDeletion())
        val _ = mayAnswer.complete(Unit)
        pays.await()
        assertEquals(emptyList<String>(), process.phone.notes())
    }

    /** A sign-out that waited is carried out, and one look at the folder after another fails meanwhile. Once she is gone, what was begun before that is over. */
    @Test fun aSignOutThatIsDecidedEndsWhatWasBegunThoughTheEraseFails() = runBlocking {
        var outcomes = emptySet<Who>()
        var at = 0
        while (true) {
            val process = lives()
            process.phone.keys.isDown = true
            process.life.signOut()
            process.phone.keys.isDown = false
            assertEquals(Who.Leaving, process.life.who())
            val begun = process.life.begins()
            val looks = process.real.missesLook(at)
            process.life.finishSignOut()
            val isMissed = looks() > at
            process.real.looks = { it }
            val who = process.life.who()
            outcomes = outcomes + who
            if (who == Who.Nobody) server.open(ann).use { token -> assertTrue(runCatching { process.life.signIn(begun, ann.signedIn, token) }.exceptionOrNull() is PlanIsOld, "look $at") }
            if (!isMissed) break
            at += 1
        }
        assertEquals(setOf(Who.Leaving, Who.Nobody), outcomes)
    }

    /** One Sign Out for each person's tap: the second finds nobody, and that is no fault. */
    @Test fun aSignOutThatWasTappedTwiceIsDoneOnce() = runBlocking {
        val process = lives()
        val taps = List(2) { async { runCatching { process.life.signOut() } } }
        for (tap in taps) assertNull(tap.await().exceptionOrNull())
        assertEquals(Who.Nobody, process.life.who())
    }
}

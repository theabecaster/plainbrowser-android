package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/**
 * More of the iPhone's `AccountLifecycleTests`, under their names: a phone with everything of its account against a server that answers over HTTP.
 */
@ExtendWith(NoFolderFlush::class)
class AccountLifecycleTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)
    private val gone = ID16.random()
    private val kept = ann.record()
    private val bare = """{"error":"session_invalid","message":"m"}"""

    @AfterEach fun nobodyWatches() {
        watchDisk(null)
        temporary.walk().onEnter { val _ = it.setReadable(true) && it.setWritable(true) && it.setExecutable(true); true }.forEach { val _ = it.setReadable(true) }
    }

    private fun test(work: suspend CoroutineScope.(AccountTestServer) -> Unit) = AccountTestServer().use { server ->
        runBlocking { work(server) }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }

    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)
    private suspend fun AccountPhone.token() = custody.token(SecretItem.Session)?.use { it.id }
    private suspend fun AccountPhone.stored() = folder.folder.run { stored(signedIn()!!) }
    private fun reason(word: String) = ""","reason":"$word""""

    /** Only the stream, the queue or another request is refused, and without a reason. The status has one. */
    private fun AccountTestServer.refusesBare(vararg paths: String) { instead = { if (it.path in paths && sessions[it.token]?.isOver == true) { say(401, bare); true } else false } }

    // The first 401 comes at the stream's connect, and the status says why

    private fun connectEnds(word: String, end: SessionEnd, state: AccountState, vararg paths: String = arrayOf("/v1/events", "/v1/queue")) = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.end(ann, reason(word))
            server.refusesBare(*paths)
            plain.account.setActive(true)
            until({ "$word: ${plain.states} ${plain.ended}" }) { plain.state == state && plain.ended == end }
            until("the key of the scan goes") { plain.joined() == 0 }
            if (end == SessionEnd.DELETED) until("all of it goes") { !phone.store.exists() } else assertTrue(phone.store.exists())
            assertEquals(1, server.count("/v1/account/status"))
        }
    }

    @Test fun streamConnectBare401AfterStartFreshCleansUpAndSetsReplacedNotice() = connectEnds("device_replaced", SessionEnd.REPLACED, AccountState.SIGN_IN_AGAIN)
    @Test fun streamConnectBare401AfterDeviceRemovalCleansUpAndSetsRemovedNotice() = connectEnds("device_removed", SessionEnd.REMOVED, AccountState.SIGN_IN_AGAIN)
    @Test fun streamConnectBare401AfterAccountDeletionRunsDeleteLifecycle() = connectEnds("account_deleted", SessionEnd.DELETED, AccountState.SIGNED_OUT)

    @Test fun drainQueueBare401AfterDeviceRemovalCleansUpAndSetsRemovedNotice() = connectEnds("device_removed", SessionEnd.REMOVED, AccountState.SIGN_IN_AGAIN, "/v1/queue")

    /** Whoever asked has gone when the status answers. It is taken all the same. */
    @Test fun aCancelAfterTheStatusAnswerReportsWhatItLearned() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.end(ann, reason("device_removed"))
            server.refusesBare("/v1/unread", "/v1/events", "/v1/queue")
            server.hold("/v1/account/status")
            plain.account.setActive(true)
            val asking = launch { val _ = plain.ask() }
            until("the status is asked") { "/v1/account/status" in server.waiting }
            asking.cancel()
            server.release("/v1/account/status")
            until("it says why") { plain.state == AccountState.SIGN_IN_AGAIN && plain.ended == SessionEnd.REMOVED }
        }
    }

    // A ban

    @Test fun aBanStatusAnsweredAfterSignOutChangesNothing() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.banned += ann.id
            server.instead = { asked -> if (asked.path == "/v1/unread") { say(403, """{"error":"account_banned","message":"m"}"""); true } else false }
            server.hold("/v1/account/status")
            assertTrue(plain.ask().isFailure)
            plain.account.setActive(true)
            until("the rule is asked for") { "/v1/account/status" in server.waiting }
            plain.account.signOut()
            plain.until(AccountState.SIGNED_OUT)
            server.release("/v1/account/status")
            until("the server knows it") { server.live(ann) == 0 }
            assertEquals(SignInResult.Done, plain.signIn(ben))
            plain.until(if (plain.stored().isEnrolled) AccountState.READY else plain.state)
            assertEquals(false to null, plain.stored().run { isBanned to bannedRule })
        }
    }

    // While a Sign Out waits

    /** Whoever begins to listen hears nothing of an account. */
    @Test fun initialSubscriberSuspendedDuringSignOutNeverReceivesAccountMetadata() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.until(AccountState.READY)
            phone.keys.isDown = true
            plain.account.signOut()
            plain.until(AccountState.LOADING)
            assertEquals(MessagesEvent.Account(AccountState.LOADING), plain.account.events().first())
            assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
            phone.keys.isDown = false
            plain.account.setActive(true)
            plain.until(AccountState.SIGNED_OUT)
        }
    }

    @Test fun streamConnectBare401SameAccountSignInDuringStatusLeavesNewSessionConnected() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.end(ann, reason("device_removed"))
            server.refusesBare("/v1/events", "/v1/queue")
            server.hold("/v1/account/status")
            plain.account.setActive(true)
            until("the status is asked") { "/v1/account/status" in server.waiting }
            assertEquals(SignInResult.Done, plain.signIn(ann))
            val _ = plain.folder.open()
            server.release("/v1/account/status")
            plain.live.change { }
            until("connected") { plain.connection == ConnectionState.CONNECTED && plain.state == AccountState.READY }
            assertEquals(null, plain.ended)
        }
    }

    /** A request that names the reason ends it, while the status has no answer. */
    @Test fun streamConnectBare401AlreadyRemovedWhenStatusUnreachableEndsOnQueue401() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.end(ann, reason("device_removed"))
            server.instead = { when (it.path) { "/v1/events", "/v1/queue" -> { say(401, bare); true }; "/v1/account/status" -> { cut(); true }; else -> false } }
            plain.account.setActive(true)
            until("the status is asked") { server.count("/v1/account/status") > 0 }
            until("the key of the scan has gone all the same") { plain.joined() == 0 }
            assertEquals(AccountState.READY, plain.state)
            assertTrue(plain.ask("/v1/other").isFailure)
            until("it says why") { plain.state == AccountState.SIGN_IN_AGAIN && plain.ended == SessionEnd.REMOVED }
        }
    }

    // The key of a scan

    /** The queue, its acknowledgement, the stream, any other request: one refusal is enough, with a reason or without one. */
    @Test fun aJoinedPhoneReceivingDeviceRemovedOnQueueAckRevokesItsKey() = test { server ->
        for (more in listOf("", reason("device_removed"), reason("something new"))) for (path in listOf("/v1/queue", "/v1/queue/ack", "/v1/events")) AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.instead = { asked -> if (asked.path == path) { say(401, """{"error":"session_invalid","message":"m"$more}"""); true } else if (asked.path == "/v1/account/status") { cut(); true } else false }
            if (path == "/v1/queue/ack") assertTrue(plain.ask(path).isFailure) else plain.account.setActive(true)
            until("$path $more: the key has gone") { plain.joined() == 0 }
            assertEquals(null to ann.key.publicKey.hex, plain.stored().run { joinCheckpoint to joinRevoked }, "$path $more")
            server.instead = { false }
            server.end(ann)
        }
    }

    @Test fun aJoinedPhoneSignedInAgainWhileItsRemovalIsAskedNeverUsesTheJoinedKey() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            server.end(ann, reason("device_removed"))
            server.refusesBare("/v1/unread", "/v1/events", "/v1/queue")
            server.hold("/v1/account/status")
            val asking = async { plain.ask() }
            plain.account.setActive(true)
            until("the status is asked") { "/v1/account/status" in server.waiting }
            assertEquals(SignInResult.Done, plain.signIn(ann))
            server.release("/v1/account/status")
            assertTrue(asking.await().isFailure)
            assertEquals(0 to null, plain.joined() to plain.stored().servingJoinedKey)
            // No key here fits the record.
            assertEquals(emptyList<ID16>(), plain.folder.take()!!.records.map { it.id })
        }
    }

    @Test fun aJoinedPhoneRestartedWhileItsRemovalIsAskedNeverUsesTheJoinedKey() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.end(ann, reason("device_removed"))
            server.refusesBare("/v1/unread", "/v1/events", "/v1/queue")
            server.hold("/v1/account/status")
            plain.account.setActive(true)
            val asking = async { plain.ask() }
            until("the status is asked") { "/v1/account/status" in server.waiting }
            AccountPhone(phone.copy(temporary.resolve("died-${count++}")), server).use { next ->
                assertEquals(0 to ann.key.publicKey.hex, next.joined() to next.stored().joinRevoked)
                assertEquals(emptyList<ID16>(), next.folder.take()!!.records.map { it.id })
            }
            server.release("/v1/account/status")
            assertTrue(asking.await().isFailure)
        }
    }

    @Test fun aJoinedPhoneRemovedWhileOfflineForgetsItsKeyWhenTheCheckLaterAnswers() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { it.lives(ann) }
        server.end(ann, reason("device_removed"))
        server.instead = { cut(); true }
        AccountPhone(phone, server).use { plain ->
            plain.account.start()
            plain.account.setActive(true)
            plain.until(AccountState.READY)
            assertTrue(plain.ask().isFailure)
            assertEquals(1, plain.joined())
            server.instead = { false }
            plain.account.setActive(false)
            plain.account.setActive(true)
            until("it says why") { plain.state == AccountState.SIGN_IN_AGAIN && plain.ended == SessionEnd.REMOVED }
            until("the key goes") { plain.joined() == 0 }
        }
    }

    /** The stream is revoked, and the status says that the account is well: the session goes on, without the key. */
    @Test fun aRevokedStreamStopsTheKeyAndNotTheSession() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val isRevoked = AtomicBoolean()
            server.instead = { asked -> if (asked.path == "/v1/events" && isRevoked.compareAndSet(false, true)) { begin(); piece("event: revoked\ndata: {}\n\n"); true } else false }
            server.hold("/v1/account/status")
            plain.account.setActive(true)
            until("the status is asked") { "/v1/account/status" in server.waiting }
            until("connected") { plain.connection == ConnectionState.CONNECTED }
            assertEquals(0, plain.joined())
            server.release("/v1/account/status")
            until("the stream has ended") { plain.connection == ConnectionState.OFFLINE }
            assertEquals(AccountState.READY to null, plain.state to plain.ended)
            assertEquals(0 to 1, plain.joined() to server.live(ann))
        }
    }

    /** Plain goes behind when the stream has just been refused, and before the disk was asked. The next front finds the account well. */
    @Test fun aHeldStream401ReleasedAfterBackgroundCancellationStillRevokesJoinedKey() = test { server ->
        for (path in listOf("/v1/queue", "/v1/events")) {
            val phone = phone()
            AccountPhone(phone, server).use { it.lives(ann) }
            // A payment would write the stop down too. In this process nobody signs in and nothing pays.
            AccountPhone(phone, server).use { plain ->
                plain.live.start()
                val isStopped = CompletableDeferred<Unit>()
                plain.folder.hearsStop = { val _ = isStopped.complete(Unit) }
                val isLooking = CompletableDeferred<Unit>()
                val hasLooked = CompletableDeferred<Unit>()
                plain.folder.looks = { val _ = isLooking.complete(Unit); hasLooked.await(); it }
                val looks = async { plain.life.who() }
                isLooking.await()
                server.instead = { if (it.path == path) { say(401, bare); true } else false }
                plain.live.setActive(true)
                isStopped.await()
                server.instead = { false }
                plain.live.setActive(false)
                hasLooked.complete(Unit)
                val _ = looks.await()
                plain.folder.looks = { it }
                until("the key goes ($path)") { plain.joined() == 0 }
                assertEquals(ann.key.publicKey.hex, plain.stored().joinRevoked)
                server.end(ann)
            }
        }
    }

    // Deleting

    /** This phone says "sign in again", and only the check credential can learn that the account is gone. */
    @Test fun deletionReachesAPhoneThatShowsSignInAgain() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.end(ann)
            plain.account.setActive(true)
            plain.until(AccountState.SIGN_IN_AGAIN)
            until("written") { runBlocking { (plain.life.who() as? Who.Here)?.isOver == true && plain.token() == null } }
            assertTrue(phone.store.exists())
        }
        server.sessions.values.forEach { it.says = reason("account_deleted") }
        AccountPhone(phone, server).use { next ->
            next.account.start()
            next.until(AccountState.SIGNED_OUT)
            assertFalse(phone.store.exists())
            assertEquals(Who.Nobody, next.life.who())
        }
    }

    @Test fun signingInAgainDropsTheCheckCredential() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            server.end(ann, reason("device_removed"))
            assertTrue(plain.ask().isFailure)
            until("written") { runBlocking { plain.custody.items().any { it == SecretItem.EndedSession } } }
            assertEquals(SignInResult.Done, plain.signIn(ann))
            until("dropped") { runBlocking { plain.custody.items().none { it == SecretItem.EndedSession } } }
            assertEquals(1, server.live(ann))
        }
    }

    @Test fun aDeleteAccountAnswerAfterAnotherSignInLeavesTheNewAccountIntact() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.hold("/v1/account/delete")
            val deleting = async { plain.account.deleteAccount() }
            until("asked") { "/v1/account/delete" in server.waiting }
            // Its token goes on until the deletion has its answer.
            plain.account.confirm((plain.signIn(ben) as SignInResult.AsksToSwitch).switch)
            plain.folder.store("chat", null, ben.text("message"))
            server.release("/v1/account/delete")
            assertEquals(DeletionAnswer.Deleted, deleting.await())
            assertEquals(ben.id to setOf(ann.id), (plain.life.who() as Who.Here).account to server.deleted.toSet())
            assertEquals(ben.texts.toSet(), plain.folder.shown().toSet())
            assertEquals(1 to null, server.live(ben) to plain.ended)
        }
    }

    /**
     * The same person signs in again while the deletion is on its way. A yes is about the account, whose number is never given twice: the new session is over on the server too, and all of it goes
     * from here at once.
     */
    @Test fun aDeletionThatIsAnsweredAfterANewSignInTakesTheAccountAlone() = test { server ->
        for (isYes in listOf(true, false)) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann, gone, kept)
                server.instead = { asked -> if (!isYes && asked.path == "/v1/account/delete") { say(403, """{"error":"forbidden","message":"m"}"""); true } else false }
                server.hold("/v1/account/delete")
                val deleting = async { plain.account.deleteAccount() }
                until("asked") { "/v1/account/delete" in server.waiting }
                assertEquals(SignInResult.Done, plain.signIn(ann))
                val token = plain.token()
                val shown = plain.folder.shown().toSet()
                server.release("/v1/account/delete")
                val said = deleting.await()
                if (isYes) {
                    assertEquals(DeletionAnswer.Deleted, said)
                    assertEquals(0, server.live(ann))
                    plain.until(AccountState.SIGNED_OUT)
                    assertFalse(phone.store.exists())
                } else {
                    assertTrue(said != DeletionAnswer.Deleted)
                    assertEquals(ann.id to token, (plain.life.who() as Who.Here).account to plain.token())
                    assertEquals(shown, plain.folder.shown().toSet())
                }
                server.waiting.clear()
            }
            server.instead = { false }
            server.end(ann)
        }
    }

    /** The store's file stays when the account goes. Nobody signs in over it, and the next start finishes. */
    @Test fun aDeletedAccountWhoseFilesCouldNotBeRemovedFinishesLater() = test { server ->
        for (isLate in listOf(false, true)) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann, gone, kept)
                server.hold("/v1/account/delete")
                val deleting = if (isLate) async { runCatching { plain.account.deleteAccount() } } else null
                if (isLate) until("asked") { "/v1/account/delete" in server.waiting }
                assertTrue(phone.messages.setWritable(false))
                server.end(ann, reason("account_deleted"))
                assertTrue(plain.ask().isFailure)
                until("nobody is shown") { plain.state != AccountState.READY }
                server.release("/v1/account/delete")
                val _ = deleting?.await()
                assertTrue(phone.store.exists())
                assertTrue(plain.state != AccountState.SIGN_IN_AGAIN, "${plain.states}")
                assertTrue(runCatching { plain.signIn(ben) }.isFailure, "late $isLate: over the store of the one before")
            }
            assertTrue(phone.messages.setWritable(true))
            AccountPhone(phone, server).use { next ->
                next.account.start()
                next.until(AccountState.SIGNED_OUT)
                assertFalse(phone.store.exists())
                assertEquals(SignInResult.Done, next.signIn(ben))
                assertEquals(emptyList<String>(), next.folder.shown())
            }
        }
    }

    /** The disk refuses the check credential: the token of the session stays until the next start has made it, and then the server can still say that the account is gone. */
    @Test fun aCheckThatCannotBeKeptKeepsTheSessionToken() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            val token = plain.token()
            watchDisk { step, file -> if (step == "Write" && SecretItem.named(file.name.removeSuffix(".new")) == SecretItem.EndedSession) throw IOException("the disk") }
            server.end(ann, reason("device_removed"))
            assertTrue(plain.ask().isFailure)
            plain.until(AccountState.SIGN_IN_AGAIN)
            until("tried") { runBlocking { (plain.life.who() as? Who.Here)?.isOver == true } }
            watchDisk(null)
            assertEquals(token, plain.token())
        }
        server.sessions.values.forEach { it.says = reason("account_deleted") }
        AccountPhone(phone, server).use { next ->
            next.account.start()
            next.until(AccountState.SIGNED_OUT)
            assertFalse(phone.store.exists())
            assertEquals(emptyList<SecretItem>(), next.custody.items().filter { it == SecretItem.EndedSession || it == SecretItem.Session })
        }
    }

    /** The answer is here, and waits for its turn while the person signs out. */
    @Test fun aSignInThatWaitsForItsTurnIsNotTakenAfterASignOut() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val (working, gate) = List(2) { CompletableDeferred<Unit>() }
            // Nothing reports that something waits for its turn.
            suspend fun waits() = delay(200)
            val busy = async { plain.live.change { working.complete(Unit); gate.await() } }
            working.await()
            val signingIn = async(start = CoroutineStart.UNDISPATCHED) { plain.signIn(ann) }
            waits()
            val out = async(start = CoroutineStart.UNDISPATCHED) { runCatching { plain.account.signOut() } }
            waits()
            gate.complete(Unit)
            busy.await()
            assertEquals(null, out.await().exceptionOrNull())
            assertEquals(SignInResult.TooLate, signingIn.await())
            assertEquals(Who.Nobody, plain.life.who())
            until("the server ends both") { server.live(ann) == 0 }
        }
    }

    /** What the server said of a session before is nothing about the one that is here. */
    @Test fun aBanOfASessionBeforeIsNotWritten() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val vault = LifeVault(plain.life, plain.folder.folder, plain.custody)
            val before = (vault.load() as Loaded.Here).session
            assertEquals(SignInResult.Done, plain.signIn(ann))
            vault.banned(before, isBanned = true, rule = 3)
            assertEquals(false to null, plain.stored().run { isBanned to bannedRule })
            vault.banned((vault.load() as Loaded.Here).session, isBanned = true, rule = 3)
            assertEquals(true to 3uL, plain.stored().run { isBanned to bannedRule })
        }
    }

    // Switching

    @Test fun aSwitchConfirmationWaitingForTheGateNeverErasesAnInterveningAccount() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            // Ann signs in anew: the person who said yes had seen another session.
            assertEquals(SignInResult.Done, plain.signIn(ann))
            val here = plain.token()
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is PlanIsOld)
            assertEquals(ann.id to here, (plain.life.who() as Who.Here).account to plain.token())
            until("Ben's session is over") { server.live(ben) == 0 }
        }
    }

    /** Whoever signs out has answered the question too. */
    @Test fun aSignOutEndsTheQuestionWhetherToSwitch() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            plain.account.signOut()
            until("both sessions are over") { server.live(ann) + server.live(ben) == 0 }
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is PlanIsOld)
            assertEquals(Who.Nobody, plain.life.who())
        }
    }

    @Test fun duplicateSwitchConfirmationsBehindHeldGateAdoptOnceAndKeepB() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            val said = List(4) { async { runCatching { plain.account.confirm(switch) }.exceptionOrNull() } }.map { it.await() }
            assertEquals(1 to 3, said.count { it == null } to said.count { it is PlanIsOld })
            assertEquals(ben.id to 1, (plain.life.who() as Who.Here).account to server.live(ben))
        }
    }

    /** No comes while the yes is carried out, and that fails: nothing is left to ask. */
    @Test fun aFailedSwitchConfirmationAfterRacingCancelDisposesTokenAndDoesNotRestorePendingSwitch() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            var isAsked = false
            var no: Job? = null
            watchDisk { step, file ->
                if (step != "Write" || SecretItem.named(file.name.removeSuffix(".new")) !is SecretItem.SignOutToken || isAsked) return@watchDisk
                isAsked = true
                no = launch(Dispatchers.Default) { plain.account.cancel(switch) }
                throw IOException("the disk")
            }
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is IOException)
            watchDisk(null)
            assertTrue(isAsked)
            no!!.join()
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is PlanIsOld)
            assertEquals(ann.id, (plain.life.who() as Who.Here).account)
            until("its session is over") { server.live(ben) == 0 }
        }
    }

    /** A sign-in that was cut short left somebody else's token in the place of hers. It is never sent as hers. */
    @Test fun aTokenThatTheSessionDoesNotNameIsNotSent() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            plain.custody.write(SecretItem.Session, server.open(ben), (plain.life.who() as Who.Here).lease)
            val before = server.asked.size
            plain.live.change { }
            plain.account.setActive(true)
            plain.until(AccountState.SIGN_IN_AGAIN)
            assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
            assertEquals(before, server.asked.size)
        }
    }

    // What cannot be read now

    /** At a cold start one thing after the other says nothing. All is there when it can be read again, and Plain comes to the front. */
    @Test fun aTransientReadFailureAtColdStartPreservesAccountAndRecovers() = test { server ->
        for ((what, state) in listOf("session" to AccountState.LOADING, "wish" to AccountState.LOADING, "keystore" to null)) {
            val phone = phone()
            AccountPhone(phone, server).use { it.lives(ann, gone, kept) }
            val file = if (what == "session") phone.messages.resolve(StoreFolder.SESSION) else phone.owed.resolve("leaving.json")
            if (what == "wish") { phone.owed.mkdirs(); file.writeText("""{"token":"${ID16.random()}"}""") }
            if (what == "keystore") phone.keys.isDown = true else assertTrue(file.setReadable(false))
            AccountPhone(phone, server).use { plain ->
                plain.account.start()
                until({ "$what: ${plain.states}" }) { if (state != null) plain.states.lastOrNull() == state else plain.states.lastOrNull() in listOf(AccountState.LOADING, AccountState.SETTING_UP) }
                assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken, what)
                if (what == "keystore") phone.keys.isDown = false else assertTrue(file.setReadable(true))
                plain.account.setActive(true)
                plain.until(AccountState.READY)
                until("connected") { plain.connection == ConnectionState.CONNECTED }
                assertEquals(1 to 0, server.live(ann) to server.count("/v1/auth/sign-out"), what)
                assertTrue(ann.texts.takeLast(3).all { it in runBlocking { plain.folder.shown() } }, what)
            }
            server.end(ann)
        }
    }

    /** Somebody signs in while the list of what is owed cannot be read. */
    @Test fun aTransientPendingMarkersReadFailureDuringAdoptBlocksWithoutSkippingSwitch() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            plain.phone.owed.mkdirs()
            val list = plain.phone.owed.resolve("signouts.json").apply { writeText("""{"owed":[]}"""); assertTrue(setReadable(false)) }
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { plain.life.who() }.getOrNull().let { it is Who.Here && it.account == ann.id })
            assertTrue(list.setReadable(true))
            plain.account.confirm(switch)
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
            until("Ann's session is over") { server.live(ann) == 0 }
        }
    }

    // The version

    @Test fun anUpdateRequiredAnswerKeepsThePendingSignOut() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            server.instead = { say(426, """{"error":"upgrade_required","message":"m"}"""); true }
            plain.account.signOut()
            plain.until(AccountState.UPDATE_REQUIRED)
            assertEquals(1, server.count("/v1/auth/sign-out"))
        }
        server.instead = { false }
        AccountPhone(phone, server).use { next ->
            next.account.start()
            assertEquals(0 to AccountState.SIGNED_OUT, server.live(ann) to next.state)
        }
    }
}

package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** Everything of an account on a phone, against a server that answers over HTTP. The cases of the iPhone's `AccountLifecycleTests` have their names here. */
@ExtendWith(NoFolderFlush::class)
class MessagesAccountTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)
    private val gone = ID16.random()
    private val kept = ann.record()

    @AfterEach fun nobodyWatches() {
        watchDisk(null)
        temporary.walk().forEach { val _ = it.setReadable(true) }
    }

    private fun test(work: suspend CoroutineScope.(AccountTestServer) -> Unit) = AccountTestServer().use { server ->
        runBlocking { work(server) }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }

    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)

    // Signing out

    @Test fun signOutConfirmedByServerErasesLocalStateAndDropsPendingToken() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.account.start()
            plain.until(AccountState.SIGNED_OUT)
            plain.lives(ann, gone, kept)
            plain.account.signOut()
            plain.until(AccountState.SIGNED_OUT)
            assertFalse(phone.store.exists())
            until("the server has heard it, and nothing is owed") { server.live(ann) == 0 && phone.owed.list().orEmpty().isEmpty() }
            assertEquals(setOf(gone, kept), plain.sent.toSet())
            assertEquals(1, server.count("/v1/auth/sign-out"))
        }
    }

    /** Nobody waits for the server: it has not answered, and the person is out. */
    @Test fun signOutDoesNotWaitForTheServerAndIsToldAgain() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.hold("/v1/auth/sign-out")
            plain.account.signOut()
            plain.until(AccountState.SIGNED_OUT)
            assertEquals(1, server.live(ann))
            server.instead = { if (it.path == "/v1/auth/sign-out") { cut(); true } else false }
            server.release("/v1/auth/sign-out")
        }
        server.instead = { false }
        AccountPhone(phone, server).use { next ->
            next.account.start()
            assertEquals(0, server.live(ann))
            next.until(AccountState.SIGNED_OUT)
        }
    }

    @Test fun signOutThatCannotBeWrittenLeavesThePersonHereWithTheStream() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            plain.account.setActive(true)
            until("connected") { plain.connection == ConnectionState.CONNECTED }
            watchDisk { step, file -> if (step == "Write" && SecretItem.named(file.name.removeSuffix(".new")) is SecretItem.SignOutToken) throw IOException("the disk") }
            assertTrue(runCatching { plain.account.signOut() }.exceptionOrNull() is IOException)
            watchDisk(null)
            plain.until(AccountState.READY)
            until("connected again") { plain.connection == ConnectionState.CONNECTED }
            assertEquals(1 to 0, server.live(ann) to server.count("/v1/auth/sign-out"))
        }
    }

    /** It is remembered: nothing shows, nothing is sent, and the return to the front ends it. */
    @Test fun aRememberedSignOutGoesOnInFront() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { it.lives(ann, gone, kept) }
        phone.owed.mkdirs()
        phone.owed.resolve("signouts.json").run { writeText("[]"); assertTrue(setReadable(false)) }
        AccountPhone(phone, server).use { plain ->
            plain.account.start()
            server.asked.clear()
            plain.account.signOut()
            plain.until(AccountState.LOADING)
            assertTrue(phone.owed.resolve("leaving.json").exists())
            assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken)
            assertTrue(runCatching { plain.signIn(ann) }.exceptionOrNull() is IOException)
        }
        assertEquals(emptyList<String>(), server.asked.map { it.path }.filter { it != "/v1/auth/sign-out" })
        phone.owed.resolve("signouts.json").run { assertTrue(setReadable(true)); val _ = delete() }
        AccountPhone(phone, server).use { next ->
            next.account.start()
            next.account.payOwed()
            next.until(AccountState.LOADING)
            // Hers, and that of the sign-in that was not taken.
            assertEquals(2, server.live(ann))
            next.account.follow(flowOf(false, true))
            next.until(AccountState.SIGNED_OUT)
            until("the server has heard it") { server.live(ann) == 0 }
            assertEquals(setOf(gone, kept), next.sent.toSet())
        }
    }

    // The end that the server says

    @Test fun aBare401StopsTheJoinedKeyBeforeTheStatusIsAsked() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            assertEquals(1, plain.joined())
            plain.account.setActive(true)
            until("connected") { plain.connection == ConnectionState.CONNECTED }
            server.hold("/v1/account/status")
            server.instead = { if (it.path == "/v1/unread") { say(401, """{"error":"session_invalid","message":"m"}"""); true } else false }
            val asking = async { plain.ask() }
            until("the status is asked") { "/v1/account/status" in server.waiting }
            assertEquals(0, plain.joined())
            assertEquals(ann.key.publicKey.hex, plain.folder.folder.stored(plain.folder.folder.signedIn()!!).joinRevoked)
            // Nobody knows yet what it means, so all else is here.
            assertEquals(AccountState.READY, plain.state)
            server.release("/v1/account/status")
            assertTrue(asking.await().isFailure)
            plain.until(AccountState.SIGN_IN_AGAIN)
            assertTrue(plain.phone.store.exists())
        }
    }

    @Test fun anEndWithAReasonIsSaidAndKeepsTheStore() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.end(ann, ""","reason":"device_removed"""")
            assertTrue(plain.ask().isFailure)
            until("it says why") { plain.state == AccountState.SIGN_IN_AGAIN && plain.ended == SessionEnd.REMOVED }
            until("written") { plain.joined() == 0 }
        }
        AccountPhone(phone, server).use { next ->
            next.account.start()
            until("it says why still") { next.states.lastOrNull() == AccountState.SIGN_IN_AGAIN && next.ended == SessionEnd.REMOVED }
            assertTrue(phone.store.exists())
            assertEquals(SignInResult.Done, next.signIn(ann))
            assertEquals(ann.texts.toSet(), next.folder.shown().toSet())
        }
    }

    @Test fun anAccountThatWasDeletedElsewhereGoesFromHere() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            server.end(ann, ""","reason":"account_deleted"""")
            assertTrue(plain.ask().isFailure)
            until("it says why") { plain.state == AccountState.SIGNED_OUT && plain.ended == SessionEnd.DELETED }
            until("nothing is here") { !phone.store.exists() }
            plain.account.payOwed()
            val later = withTimeoutOrNull(10.seconds) { plain.account.events().first { it is MessagesEvent.Ended } }
            assertEquals(SessionEnd.DELETED, (later as? MessagesEvent.Ended)?.why, "for whoever looks later")
        }
    }

    // Delete Account

    @Test fun deleteAccountErasesHereAndSaysNothingOfElsewhere() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            assertEquals(DeletionAnswer.Deleted, plain.account.deleteAccount())
            plain.until(AccountState.SIGNED_OUT)
            assertEquals(setOf(ann.id) to null, server.deleted.toSet() to plain.ended)
            assertFalse(phone.store.exists())
        }
    }

    @Test fun deleteAccountThatIsRefusedOrUnansweredKeepsEverything() = test { server ->
        for (isRefused in listOf(true, false)) AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            server.instead = { if (it.path == "/v1/account/delete") { if (isRefused) say(403, "{}") else cut(); true } else false }
            assertEquals(if (isRefused) DeletionAnswer.Refused else DeletionAnswer.Unknown, plain.account.deleteAccount())
            assertEquals(AccountState.READY, plain.state)
            assertTrue(plain.phone.store.exists() && server.deleted.isEmpty())
            server.instead = { false }
        }
    }

    /** The session was refused, whatever it had asked for: the key of a scan stops at once, and the status says what it means. */
    @Test fun aDeletionThatMeetsABare401StopsTheJoinedKeyAsEveryRefusalDoes() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            plain.account.setActive(true)
            until("connected") { plain.connection == ConnectionState.CONNECTED }
            server.hold("/v1/account/status")
            server.instead = { if (it.path == "/v1/account/delete") { say(401, """{"error":"session_invalid","message":"m"}"""); true } else false }
            val deletion = async { plain.account.deleteAccount() }
            until("the status is asked") { "/v1/account/status" in server.waiting }
            assertEquals(0, plain.joined())
            server.release("/v1/account/status")
            assertEquals(DeletionAnswer.Refused, deletion.await())
            plain.until(AccountState.SIGN_IN_AGAIN)
            assertTrue(plain.phone.store.exists() && server.deleted.isEmpty())
        }
    }

    @Test fun aDeletionThatABanRefusesShowsTheBan() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            server.banned += ann.id
            server.instead = { if (it.path == "/v1/account/delete") { say(403, """{"error":"account_banned","message":"m"}"""); true } else false }
            assertEquals(DeletionAnswer.Refused, plain.account.deleteAccount())
            plain.until(AccountState.BANNED)
        }
    }

    /** The answer is lost, and the session hears of it another way. */
    @Test fun aDeletionWhoseAnswerIsLostIsDoneWhenTheSessionHearsOfIt() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann, gone, kept)
            val isDone = CompletableDeferred<Unit>()
            server.instead = { asked ->
                if (asked.path != "/v1/account/delete") false else {
                    server.deleted += ann.id
                    server.end(ann, ""","reason":"account_deleted"""")
                    runBlocking { val _ = plain.ask() }
                    val _ = isDone.complete(Unit)
                    cut()
                    true
                }
            }
            assertEquals(DeletionAnswer.Deleted, plain.account.deleteAccount())
            assertTrue(isDone.isCompleted)
            plain.until(AccountState.SIGNED_OUT)
            assertEquals(null, plain.ended)
            assertFalse(phone.store.exists())
        }
    }

    // Signing in

    @Test fun lateSignInAnswerAfterSignOutIsNotAdoptedAndItsTokenIsEnded() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.account.start()
            val begun = plain.account.beginSignIn()
            val token = server.open(ann)
            plain.account.signOut()
            assertEquals(SignInResult.TooLate, plain.account.signIn(begun, ann.signedIn, token))
            until("its session is over") { server.live(ann) == 0 }
            assertEquals(Who.Nobody, plain.life.who())
        }
    }

    @Test fun anotherAccountAsksAndTheAnswerCountsOnce() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            assertEquals(ann.id, (plain.life.who() as Who.Here).account)
            plain.account.confirm(switch)
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is PlanIsOld)
            plain.account.cancel(switch)
            until("Ann's session is over") { server.live(ann) == 0 }
            assertEquals(1, server.live(ben))
            assertEquals(setOf(gone, kept), plain.sent.toSet())
        }
    }

    @Test fun aSwitchThatIsCancelledOrOvertakenEndsItsSession() = test { server ->
        for (how in listOf("cancel", "sign out", "another one")) AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            when (how) {
                "cancel" -> plain.account.cancel(switch)
                "sign out" -> plain.account.signOut()
                else -> assertTrue(plain.signIn(ben) is SignInResult.AsksToSwitch)
            }
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is PlanIsOld, how)
            until("$how: its session is over") { server.live(ben) == if (how == "another one") 1 else 0 }
            assertEquals(how == "sign out", plain.life.who() == Who.Nobody, how)
            server.end(ann); server.end(ben)
        }
    }

    @Test fun aConfirmThatFailsCanBeAnsweredAgain() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann, gone, kept)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            watchDisk { step, file -> if (step == "Write" && SecretItem.named(file.name.removeSuffix(".new")) is SecretItem.SignOutToken) throw IOException("the disk") }
            assertTrue(runCatching { plain.account.confirm(switch) }.exceptionOrNull() is IOException)
            watchDisk(null)
            assertEquals(ann.id, (plain.life.who() as Who.Here).account)
            plain.account.confirm(switch)
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
            assertEquals(1, server.live(ben))
        }
    }

    /** Whatever comes of a sign-in, its token is nowhere in the memory of whoever brought it. */
    @Test fun theTokenOfASignInIsClosedOnEveryWayOut() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            suspend fun leaves(what: String, person: Person, begun: Standing? = null, isIt: (Result<SignInResult>) -> Boolean) {
                val token = server.open(person)
                val result = runCatching { plain.account.signIn(begun ?: plain.account.beginSignIn(), person.signedIn, token) }
                assertTrue(isIt(result), "$what: $result")
                assertTrue(runCatching { token.read { } }.exceptionOrNull() is IllegalStateException, "$what: the token is open")
            }
            leaves("done", ann) { it.getOrNull() == SignInResult.Done }
            leaves("a question", ben) { it.getOrNull() is SignInResult.AsksToSwitch }
            val old = plain.account.beginSignIn()
            val _ = plain.account.beginSignIn()
            leaves("too late", ben, old) { it.getOrNull() == SignInResult.TooLate }
            watchDisk { step, _ -> if (step == "Write") throw IOException("the disk") }
            leaves("a full disk", ann) { it.exceptionOrNull() is IOException }
            watchDisk(null)
            watchDisk { step, file -> if (step == "Write" && file.name.startsWith(StoreFolder.SESSION)) throw AssertionError("nobody has thought of this") }
            leaves("a fault of the program", ann) { it.exceptionOrNull() is AssertionError }
            watchDisk(null)
            plain.account.payOwed()
            // What a payment behind has taken up it ends itself.
            until({ "${server.live(ann)} sessions are on" }) { server.live(ann) == 1 }
        }
    }

    /** What is on the disk shows before the server has said a word. */
    @Test fun aStartShowsWhoIsHereWithoutTheServer() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { it.lives(ann, gone, kept); server.hold("/v1/auth/sign-out"); it.life.disown(server.open(ben)) }
        AccountPhone(phone, server).use { next ->
            val starting = async { next.account.start() }
            next.until(AccountState.READY)
            until("the server is asked") { "/v1/auth/sign-out" in server.waiting }
            assertFalse(starting.isCompleted)
            server.release("/v1/auth/sign-out")
            starting.await()
            assertEquals(0 to 1, server.live(ben) to server.live(ann))
        }
    }
}

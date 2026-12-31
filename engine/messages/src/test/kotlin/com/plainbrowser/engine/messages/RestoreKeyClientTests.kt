package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.LoopbackServer
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.signposts.MainThreadGuard
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** The client of a restore: four routes of docs/plan/05, 4.3, and nothing else. */
class RestoreKeyClientTests {
    private fun bytes(n: Int) = ByteArray(16) { n.toByte() }
    private fun text(n: Int) = Base64URL.encode(bytes(n))
    private val registration = RestoreRegistration("c-1", bytes(1), bytes(2), bytes(3))
    private val assertion = RestoreAssertion("c-2", bytes(1), bytes(2), bytes(3), bytes(4), bytes(5))
    private val signedIn = """{"session_token":"${token(3).text}","session_expires_at":9,"created":false,"account":{"id":"${account(3)}","handle":null,"member_number":1,"created_at":2,"state":"active"}}"""

    private fun <T> asked(vararg answers: Pair<Int, String>, use: suspend RestoreKeyClient.() -> T): Pair<T, List<Asked>> {
        val left = ArrayDeque(answers.toList())
        return Loopback { val (status, body) = left.removeFirst(); say(status, body) }.use { server ->
            restoreKeyClient(server.server, NAME, { }, ThisVersion()).use { client -> runBlocking { client.use() } to server.asked.toList() }
        }
    }

    @Test fun theFourRoutes() {
        val (made, asked) = asked(
            200 to """{"challenge_id":"c-1","challenge":"${text(7)}","rp_id":"plainbrowser.com","user_id":"${text(8)}"}""", 200 to "",
            200 to """{"challenge_id":"c-2","challenge":"${text(9)}","rp_id":"plainbrowser.com"}""", 200 to signedIn,
        ) {
            val first = beginRegister(token(1))
            finishRegister(token(1), registration)
            Triple(first, beginSignIn(), finishSignIn(assertion))
        }
        val (first, second, end) = made
        assertEquals(listOf("c-1", "plainbrowser.com", "c-2", "plainbrowser.com"), listOf(first.id, first.rpID, second.id, second.rpID))
        assertArrayEquals(bytes(7), first.challenge)
        assertArrayEquals(bytes(8), first.user)
        assertArrayEquals(bytes(9), second.challenge)
        assertEquals(null, second.user)
        assertEquals(listOf(token(3), 9uL, account(3), null), listOf(end.token, end.expiresAt, end.account, end.handle))
        assertEquals(listOf("register/begin", "register/finish", "sign-in/begin", "sign-in/finish").map { "POST /v1/auth/restore/$it" }, asked.map { "${it.method} ${it.target}" })
        assertEquals(listOf(token(1).text, token(1).text, null, null), asked.map { it.token })
        assertEquals(
            listOf(
                "{}", """{"attestation_object":"${text(3)}","challenge_id":"c-1","client_data_json":"${text(2)}","credential_id":"${text(1)}"}""", "{}",
                """{"authenticator_data":"${text(3)}","challenge_id":"c-2","client_data_json":"${text(2)}","credential_id":"${text(1)}","signature":"${text(4)}","user_handle":"${text(5)}"}""",
            ),
            asked.map { it.body.decodeToString() },
        )
        assertTrue(asked.all { it.headers["plain-client"] == "android/412/1" && "idempotency-key" !in it.headers })
    }

    @Test fun aHalfAnswerSignsNobodyIn() {
        for (body in listOf("", "{}", signedIn.replace(token(3).text, "x"), signedIn.replace("9,", "\"9\","), signedIn.replace("${account(3)}", "me")))
            assertThrows<ServerError.Unreadable>(body) { asked(200 to body) { finishSignIn(assertion) } }
        assertEquals("expired", assertThrows<ServerError.Refused> { asked(410 to """{"error":"expired","message":"m"}""") { beginSignIn() } }.code)
        assertThrows<ServerError.NoAnswer> { runBlocking { restoreKeyClient(LoopbackServer.of("http://127.0.0.1:1"), NAME, { }, ThisVersion()).use { it.beginSignIn() } } }
    }

    /** Whoever restores may stand on the main thread, and it stays free. */
    @Test fun noCallHoldsTheMainThread() {
        val main = Executors.newSingleThreadExecutor()
        val isMain = main.submit<Thread> { Thread.currentThread() }.get()
        MainThreadGuard.install { Thread.currentThread() === isMain }
        val challenge = """{"challenge_id":"c-1","challenge":"${text(7)}","rp_id":"plainbrowser.com","user_id":"${text(8)}"}"""
        val made = assertDoesNotThrow("a call was refused on the main thread") {
            asked(200 to challenge, 200 to "", 200 to challenge, 200 to signedIn) {
                withContext(main.asCoroutineDispatcher()) { beginRegister(token(1)); finishRegister(token(1), registration); beginSignIn(); finishSignIn(assertion) }
            }
        }
        assertEquals(account(3), made.first.account)
        // The words are made before the sending and read after it, on the thread that sends.
        val sends = CopyOnWriteArrayList<Boolean>()
        val api = object : PlainApi {
            override suspend fun send(call: ApiCall, limit: Int): ApiAnswer {
                sends += Thread.currentThread() === isMain
                return ApiAnswer(AnswerHead(200) { null }, (if (call.path.endsWith("sign-in/finish")) signedIn else challenge).toByteArray())
            }
            override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T = error("no stream")
            override fun close() = Unit
        }
        runBlocking(main.asCoroutineDispatcher()) {
            RestoreKeys(api, { }, ThisVersion()).use { it.beginRegister(token(1)); it.finishRegister(token(1), registration); it.beginSignIn(); it.finishSignIn(assertion) }
        }
        assertEquals(List(4) { false }, sends.toList())
        main.shutdown()
    }

    @Test fun nothingOfItIsPrinted() {
        val log = CopyOnWriteArrayList<String>()
        Loopback { say(200, signedIn) }.use { server -> restoreKeyClient(server.server, NAME, log::add, ThisVersion()).use { client -> runBlocking {
            assertEquals("SignedIn", client.finishSignIn(assertion).toString())
            assertThrows<ServerError.Unreadable> { runBlocking { client.beginSignIn() } }
        } } }
        assertEquals(listOf("RestoreRegistration", "RestoreAssertion"), listOf("$registration", "$assertion"))
        assertEquals(emptyList<String>(), log.toList())
    }

    /**
     * A process of its own, in which the client is made and asks: every class that it loads is written down. The process of a restore has the plain
     * `Application` and no store of ours (docs/plan/01, 2.3), so none of a store or a session may be among them.
     */
    @Test fun itNeedsNoStoreAndNoSession() {
        Loopback { say(200, """{"challenge_id":"c","challenge":"AA","rp_id":"r"}""") }.use { server ->
            val java = "${System.getProperty("java.home")}/bin/java"
            val process = ProcessBuilder(java, "-Xlog:class+load:stdout", "-cp", System.getProperty("java.class.path"), "com.plainbrowser.engine.messages.RestoreProcess", server.address).redirectErrorStream(true).start()
            val lines = process.inputStream.bufferedReader().readLines()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS))
            assertTrue(lines.any { it.endsWith("the challenge is c") }, lines.takeLast(5).joinToString("\n"))
            val ours = lines.mapNotNull { Regex("""(com\.plainbrowser\.[\w.$]+) source:""").find(it)?.groupValues?.get(1) }
            assertTrue(ours.any { it.endsWith("RestoreKeys") })
            val refused = listOf(LiveMessages::class, SavedSession::class, Operations::class, OwedWork::class).map(KClass<*>::qualifiedName)
            assertEquals(emptyList<String>(), ours.filter { it in refused || "sqlite" in it || ".storage." in it || "Owed" in it || "Vault" in it })
        }
    }
}

/** [RestoreKeyClientTests.itNeedsNoStoreAndNoSession]'s process. */
object RestoreProcess {
    @JvmStatic fun main(arguments: Array<String>) = runBlocking {
        restoreKeyClient(LoopbackServer.of(arguments[0]), NAME, { }, ThisVersion()).use { println("the challenge is " + it.beginSignIn().id) }
    }
}

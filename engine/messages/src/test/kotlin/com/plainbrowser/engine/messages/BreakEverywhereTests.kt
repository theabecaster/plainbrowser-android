package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.messagescore.Identifiers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * One session from its beginning to the sign-out, with the connection broken once: before it is there, inside a request, after the server has done
 * what was asked and before it can say so, inside an answer and inside the stream, at every single byte. Whatever broke, the end is the same.
 *
 * A process that dies between the sending and the answer is not in it: the operations are kept in memory here. That is M5.4's.
 */
class BreakEverywhereTests {
    /** The servers of these sessions. */
    private val ports: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    private suspend fun session(fuse: Fuse) = ContractServer(fuse).use { server ->
        ports += server.loopback.address.substringAfterLast(':').toInt()
        val phone = Phone(server.server)
        val rows = phone.rows as Rows
        phone.use {
            val store = OperationsInMemory()
            val operations = Operations(phone.scope, store, phone.messages, { Identifiers.makeClientID(1_800_000_000_000uL) }, { BootTime(Duration.ZERO, 1) }, sleep = {})
            val invite = OperationKind("invite") { answer -> answer.read { it.int("number") } }
            var done = 0uL
            suspend fun wish(name: String) {
                val outcome = operations.run(invite, name) { Draft("POST", "/v1/invites", "{\"wish\":\"$name\"}".toByteArray()) }
                // The server counts what it did, so this is the answer to this wish and to no other.
                assertEquals(++done, (outcome as? Outcome.Done)?.value, "$name: $outcome")
                until("$name is forgotten") { runBlocking { store.find("invite $name") } == null }
            }
            phone.messages.start()
            wish("first")
            phone.messages.setActive(true)
            wish("second")
            // The stream has ended once with `rollover` and stands again, with a row of its own each time.
            until("two streams") { rows.connects.size >= 2 && phone.connection == ConnectionState.CONNECTED && rows.at >= 5uL }
            phone.messages.setActive(false)
            until("no stream behind") { phone.streams.get() == 0 }
            phone.messages.setActive(true)
            wish("third")
            until("the stream is back") { phone.connection == ConnectionState.CONNECTED }
            phone.signOut()
            val ending = AccountServer({ PlainHttp.api(server.loopback.server, NAME) }, { }, phone.version, { _, _ -> {} }) { _, _ -> NoteAnswer.Sent }
            withTimeout(10.seconds) { while (ending.signOut(token(1)) == null) yield() }

            assertEquals(listOf("first", "second", "third").map { "{\"wish\":\"$it\"}" }, server.effects.toList())
            assertEquals((1uL..rows.at).toList(), rows.taken.toList())
            assertEquals(1, phone.mostStreams.get())
            assertEquals(emptySet<String>(), server.tokens)
            assertEquals(null, phone.vault.session)
            until("every client is closed") { phone.clients.get() == 0 && phone.streams.get() == 0 }
            assertEquals(MessagesEvent.Account(AccountState.SIGNED_OUT), phone.messages.events().first())
        }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }

    @Test @Timeout(540) fun aBreakAtEveryByteChangesNothing() {
        // The phones of other tests go without closing their client, and its threads stay for a minute.
        val before = LibraryLeft.threads().keys
        val open = LibraryLeft.connections().keys
        println("${before.size} threads and ${open.size} connections of clients of other tests")
        val whole = Fuse(0)
        runBlocking { session(whole) }
        // A break costs a second connection, so the last bytes of a session lie behind the count of one that went well.
        val places = 1..whole.count + 200
        val next = AtomicInteger()
        val blown = runBlocking(Dispatchers.IO) {
            coroutineScope {
                List(24) { async {
                    var mine = 0
                    while (true) {
                        val place = places.first + next.getAndIncrement()
                        if (place > places.last) break
                        val fuse = Fuse(place)
                        try { session(fuse) } catch (error: Throwable) { throw AssertionError("broken at byte $place of ${whole.count}", error) }
                        if (fuse.isBlown.get()) mine++
                    }
                    mine
                } }.awaitAll().sum()
            }
        }
        println("broken at $blown places of ${whole.count} bytes")
        assertTrue(blown >= whole.count - 200, "$blown of ${whole.count}")
        // A thread ends a moment after its client is closed. That of a client that was left open would stay for a minute, and its connection for five.
        fun left() = LibraryLeft.threads().filterKeys { it !in before }.values + LibraryLeft.connections().filterKeys { it !in open }.values.filter { it in ports }.map { "a connection to its server at $it" }
        runBlocking { until({ "nothing is left, but ${left().joinToString("\n")}" }) { left().isEmpty() } }
    }
}

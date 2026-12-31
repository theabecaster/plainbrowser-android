package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.Secret
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Plain's server as far as sessions, bans and deletions go, on this machine's loopback. A test can hold an answer, lose it, or say another one. */
internal class AccountTestServer : AutoCloseable {
    class Session(val account: ID16) {
        @Volatile var isOver = false

        /** The members beside the code of its 401. */
        @Volatile var says = ""
    }

    val sessions = ConcurrentHashMap<String, Session>()
    val banned: MutableSet<ID16> = ConcurrentHashMap.newKeySet()
    val deleted: MutableSet<ID16> = ConcurrentHashMap.newKeySet()

    /** Instead of doing what was asked. */
    @Volatile var instead: Reply.(Asked) -> Boolean = { false }

    /** It is done, and nobody hears of it. */
    @Volatile var loses: (Asked) -> Boolean = { false }
    private val gates = ConcurrentHashMap<String, CountDownLatch>()
    val waiting = CopyOnWriteArrayList<String>()
    val loopback = Loopback { answer(it) }
    val asked get() = loopback.asked

    fun connect() = PlainHttp.api(loopback.server, NAME)
    fun count(path: String) = asked.count { it.path == path }

    /** Every question to [path] waits for [release]. */
    fun hold(path: String) { gates[path] = CountDownLatch(1) }
    fun release(path: String) = gates.remove(path)!!.countDown()

    /** The server signs [person] in: the token is the caller's. */
    fun open(person: Person): Secret {
        val bytes = Random.nextBytes(32)
        sessions[Base64URL.encode(bytes)] = Session(person.id)
        return Secret.owning(bytes)
    }

    fun live(person: Person) = sessions.values.count { it.account == person.id && !it.isOver }

    /** [says]: beside the code, as `,"reason":"device_removed"`. */
    fun end(person: Person, says: String = "") = sessions.values.filter { it.account == person.id && !it.isOver }.forEach { it.says = says; it.isOver = true }

    private fun Reply.answer(asked: Asked) {
        gates[asked.path]?.let { waiting += asked.path; val _ = it.await(20, TimeUnit.SECONDS) }
        if (instead(asked)) return
        val session = sessions[asked.token]
        val isLost = loses(asked)
        if (session == null || session.isOver) return say(401, """{"error":"session_invalid","message":"m"${session?.says.orEmpty()}}""")
        when (asked.path) {
            "/v1/auth/sign-out" -> { session.isOver = true; if (isLost) cut() else raw("HTTP/1.1 204 S\r\n\r\n") }
            "/v1/account/delete" -> {
                deleted += session.account
                sessions.values.filter { it.account == session.account }.forEach { it.says = ""","reason":"account_deleted""""; it.isOver = true }
                if (isLost) cut() else raw("HTTP/1.1 204 S\r\n\r\n")
            }
            "/v1/account/status" -> say(200, if (session.account in banned) """{"state":"banned","rule":3}""" else """{"state":"active"}""")
            "/v1/queue" -> say(200, """{"rows":[],"head":0,"expired_through":0,"retired_prekeys":[]}""")
            "/v1/events" -> { begin(); piece(": hb\n"); hold() }
            else -> say(200, "{}")
        }
    }

    override fun close() {
        gates.values.forEach(CountDownLatch::countDown)
        loopback.close()
    }
}

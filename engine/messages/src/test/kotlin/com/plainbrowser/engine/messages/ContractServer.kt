package com.plainbrowser.engine.messages

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Plain's server as docs/messages-api.md describes it, as far as M5.1 speaks with it: sessions, operations with a key, a queue and its stream. It
 * counts what took effect, which is the one thing that no answer can tell.
 */
internal class ContractServer(fuse: Fuse? = null, private val sayMore: Reply.(Asked) -> Boolean = { false }) : AutoCloseable {
    private class Kept(val body: String, val answer: String)

    val tokens: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply { add(token(1).text) }
    private val kept = ConcurrentHashMap<String, Kept>()
    /** The body of each thing that was done, in order. */
    val effects = CopyOnWriteArrayList<String>()
    private val streams = AtomicInteger()
    @Volatile var head = 3uL
    val loopback = Loopback(fuse) { if (!sayMore(it)) answer(it) }
    val server get() = loopback.server

    private fun row(q: ULong) = """{"kind":"void","q":$q,"at":5}"""

    private fun Reply.answer(asked: Asked) {
        if (asked.path == "/v1/auth/sign-out") {
            val isKnown = tokens.remove(asked.token)
            return if (isKnown) raw("HTTP/1.1 204 S\r\n\r\n") else say(401, SESSION_OVER)
        }
        if (asked.token !in tokens) return say(401, SESSION_OVER)
        when (asked.path) {
            "/v1/account/status" -> say(200, """{"state":"active"}""")
            "/v1/invites" -> operation(asked)
            "/v1/queue" -> {
                val rows = (checkNotNull(asked.query("after")).toULong() + 1uL..head).toList()
                say(200, """{"rows":[${rows.joinToString(",", transform = ::row)}],"head":$head,"expired_through":0,"retired_prekeys":[]}""")
            }
            "/v1/events" -> events(checkNotNull(asked.query("after")).toULong())
            else -> say(404, """{"error":"not_found","message":"m"}""")
        }
    }

    private fun Reply.operation(asked: Asked) {
        val key = asked.headers["idempotency-key"] ?: return say(400, """{"error":"malformed","message":"m"}""")
        val body = asked.body.decodeToString()
        val answer = synchronized(kept) {
            val before = kept[key]
            if (before != null && before.body != body) return say(409, """{"error":"idempotency_conflict","message":"m"}""")
            before ?: Kept(body, """{"number":${effects.size + 1}}""").also { kept[key] = it; effects += body }
        }
        say(200, answer.answer)
    }

    /** The first ends with `rollover`, the others stay open. Each brings one row that was not there before. */
    private fun Reply.events(after: ULong) {
        begin()
        piece("event: meta\ndata: {\"head\":$head,\"expired_through\":0,\"retired_prekeys\":[],\"generation\":1}\n\n")
        piece(": hb\n")
        val next = synchronized(this@ContractServer) { if (after == head) { head += 1uL; head } else head }
        piece("event: row\nid: $next\ndata: ${row(next)}\n\n")
        if (streams.incrementAndGet() == 1) { piece("event: rollover\ndata: {}\n\n"); end() } else hold()
    }

    override fun close() = loopback.close()

    companion object { const val SESSION_OVER = """{"error":"session_invalid","message":"m"}""" }
}

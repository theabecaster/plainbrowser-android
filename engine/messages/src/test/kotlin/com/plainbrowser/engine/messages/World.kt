package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.owedSendLimit
import com.plainbrowser.core.browsercore.replyReadLimit
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal val ME = OwedAccount("me", 1)
internal const val CHAT = "chat-1"
internal const val REF = "ref-1"
internal const val KEY = "countdown-1"

/** A phone, a server and a row of notifications. What they saw is in files, so it outlives a process that dies. */
internal class World(private val folder: File, val step: (String) -> Unit = {}) : OwedClock {
    val log = folder.resolve("log")
    lateinit var store: TestOwedStore
    lateinit var owed: OwedWork

    var time = BootTime(1.hours, 7)
    var wall = Instant.parse("2026-12-28T10:00:00Z")
    /** What the queue brings when it is read. An exception is a network that breaks. */
    var onRead: suspend World.() -> Boolean = { true }
    var canSend = true
    /** Before the last look at who is signed in. */
    var onSend: suspend (String) -> Unit = {}
    /** The server's answer to a message, behind that look. */
    var answers: suspend (String) -> Sending = { if (canSend) Sending.SENT else Sending.NOT_NOW }
    /** Before each transaction of the rules. An exception is a disk that refuses. */
    var onTransaction: suspend () -> Unit = {}
    var readLimit = FixedChoices.replyReadLimit
    var sendLimit = FixedChoices.owedSendLimit
    /** What is being kept. The commit that keeps it writes it down. */
    var keeping: String? = null
    var canShow = true
    var onShow: () -> Unit = {}

    suspend fun open() = apply {
        store = TestOwedStore.open(folder.resolve("owed.sqlite")) { place ->
            if (place == "after the commit") keeping?.let { note("committed $it"); keeping = null }
            step(place)
        }
        owed = OwedWork(
            object : OwedStore {
                override suspend fun <T> transaction(body: (OwedRows) -> T): T { onTransaction(); return store.transaction(body) }
            },
            reader = { step("before the read"); note("read"); step("in the read"); onRead().also { step("after the read") } },
            sender = { message, mayGo ->
                step("before the send"); onSend(message.id)
                val end = if (mayGo()) answers(message.id) else Sending.UNWANTED
                if (end == Sending.SENT) { note("sent ${message.id} ${words(message)}"); step("after the send") }
                end
            },
            notices = { reply -> step("before the row"); onShow(); if (canShow) { note("row ${reply.id}"); step("after the row") }; canShow },
            clock = this,
            readLimit = readLimit,
            sendLimit = sendLimit,
        )
    }

    private fun words(message: OutboxMessage) = "${message.chat} " + when (val it = message.content) {
        is OutboxMessage.Content.Text -> it.text
        is OutboxMessage.Content.Answer -> "${it.countdown}=${it.answer}"
    }

    override fun sinceBoot() = time
    override fun wall() = wall
    fun wait(duration: Duration) { time = time.copy(elapsed = time.elapsed + duration); wall += duration }
    fun nextDays(count: Int) { wall += count.days }

    fun note(line: String) = log.appendText("$line\n")
    fun seen(kind: String) = if (log.exists()) log.readLines().filter { it.startsWith("$kind") }.map { it.removePrefix(kind).trim() } else emptyList()

    /** What WorkManager does with a network: each work until nothing is left to enqueue, `LATER` once. */
    suspend fun work(first: OwedJob) {
        val jobs = ArrayDeque(listOf(first))
        while (jobs.isNotEmpty()) {
            val end = owed.run(jobs.removeFirst(), isFound = false)
            if (end is OwedEnd.Then) { step("before the enqueue"); jobs += end.job }
        }
    }

    suspend fun start() {
        val jobs = mutableListOf<OwedJob>()
        owed.scan { jobs += it }
        jobs.forEach { work(it) }
        owed.adoptDrafts()
    }
}

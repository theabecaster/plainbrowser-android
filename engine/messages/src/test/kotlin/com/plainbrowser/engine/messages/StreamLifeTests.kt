package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesRequestTimeout
import com.plainbrowser.core.browsercore.messagesStreamMaxAge
import com.plainbrowser.core.browsercore.messagesStreamSilence
import com.plainbrowser.core.browsercore.messagesStreamStableAfter
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `messages/reconnect.json` and `messages/stream-life.json`: how the pinned iPhone holds its stream, against a real connection. */
class StreamLifeTests {
    @Test fun everyWaitIsTheIPhones() {
        val file = Recorded.file("vectors/messages/reconnect.json")
        fun near(seconds: Double, wait: Duration) = assertEquals(seconds, wait.toDouble(DurationUnit.SECONDS), 1e-9)
        for (case in file.rows("waits")) near(case.seconds("seconds"), ReconnectPace.wait(case.number("failures").toInt(), case.seconds("random")))
        for (case in file.rows("outbox")) near(case.seconds("seconds"), ReconnectPace.again(case.number("attempts").toInt()))
        near(file.seconds("stable_after"), FixedChoices.messagesStreamStableAfter)
        near(file.seconds("silence"), FixedChoices.messagesStreamSilence)
        near(file.seconds("max_age"), FixedChoices.messagesStreamMaxAge)
        near(file.seconds("request"), FixedChoices.messagesRequestTimeout)
        for (case in file.rows("server")) FixedChoices.MessagesServer.entries.single { it.key == case.text("name") }.let {
            assertEquals(listOf(case.text("api"), case.text("web_host"), case.text("store")), listOf(it.apiBaseURL, it.webHost, it.storeName))
        }
    }

    /** Where Android's rule adds something to the recorded answer. */
    private val otherwise = mapOf<String, (List<String>) -> List<String>>(
        // A server that names a time is given at least that.
        "a bare 401, and the status says wait" to { asks -> asks.map { if (it == "waits 0.5") "waits 17.0" else it } },
        // Why an account is banned, and whether it still is, stays owed as every other question about it.
        "account_banned, and nobody says why" to { asks -> asks + "asks again in 0.5" },
    )

    @Test fun theStreamLivesAsOnTheIPhone() {
        for (case in Recorded.file("vectors/messages/stream-life.json").rows("cases")) one(case)
    }

    private fun one(case: Recorded): Unit = runBlocking {
        val name = case.text("name")
        val asks = CopyOnWriteArrayList<String>()
        var now = 1.hours
        val stream = ArrayDeque(case.some("stream"))
        val queue = ArrayDeque(case.some("queue"))
        val status = ArrayDeque(case.some("account_status"))
        lateinit var phone: Phone
        fun Reply.scripted(turn: Recorded) = if (turn.number("status") == 0L) cut() else say(turn.number("status").toInt(), turn.text("text"), own)
        Loopback { asked ->
            when (asked.path) {
                "/v1/queue" -> { asks += "queue"; queue.removeFirstOrNull()?.let { scripted(it) } ?: say(200, """{"rows":[],"head":5,"expired_through":0,"retired_prekeys":[]}""", own) }
                "/v1/account/status" -> { asks += "status"; status.removeFirstOrNull()?.let { scripted(it) } ?: say(200, """{"state":"active"}""", own) }
                "/v1/events" -> {
                    asks += "events ${asked.query}, last ${asked.headers["last-event-id"]}, accepts ${asked.headers["accept"]}"
                    val turn = stream.removeFirstOrNull()
                    if (turn != null && turn.number("status") != 200L) scripted(turn) else {
                        if (turn == null) asks += "stays open"
                        begin()
                        piece(": hello\n")
                        if (turn == null) hold() else {
                            runBlocking { until("$name: it is open") { phone.connection == ConnectionState.CONNECTED } }
                            now += turn.number("up_ms").milliseconds
                            if (turn.text("text").isNotEmpty()) piece(turn.text("text"))
                            if (turn.text("end") == "cut") cut() else end()
                        }
                    }
                }
                else -> error(asked.path)
            }
        }.use { server ->
            phone = Phone(server.server, rows = Rows(5uL), clock = { now }, waits = ReconnectWait { time, _ -> asks += "waits ${time.toDouble(DurationUnit.SECONDS)}" },
                // As in the recording, it waits without an end, so that what the stream does is seen alone. It runs beside the stream, so it takes the place that the recording gives it.
                rests = { time -> asks.add(asks.lastIndexOf("status") + 1, "asks again in ${time.toDouble(DurationUnit.SECONDS)}"); awaitCancellation() })
            phone.use {
                fun expected(member: String) = (otherwise[name] ?: { it })(case.texts(member))
                suspend fun check(member: String, state: String) {
                    until({ "$name: ${expected(member)}, but $asks" }) { asks.size >= expected(member).size }
                    until({ "$name: $state, but ${phone.account} ${phone.connection} ${phone.ended} ${phone.streams}" }) { phone.isAs(case.row(state)) }
                    // A question too many would come now, and nothing reports that none does.
                    delay(20)
                    assertEquals(expected(member), asks.toList(), name)
                    assertEquals(emptyList<Throwable>(), server.faults, name)
                }
                phone.messages.setActive(true)
                phone.messages.start()
                check("asks", "then")
                if (case.has("asks_when_back")) {
                    asks.clear()
                    phone.messages.setActive(false)
                    until("$name: behind") { phone.isAs(case.row("in_the_background")) }
                    phone.messages.setActive(true)
                    check("asks_when_back", "then_when_back")
                }
                assertEquals(1, phone.mostStreams.get(), name)
            }
        }
    }

    /** Each question on a connection of its own: a GET whose kept connection turns out dead goes out a second time by itself, and the script counts. */
    private val own = "Connection" to "close"

    private fun Phone.isAs(state: Recorded): Boolean {
        val names = mapOf("ready" to AccountState.READY, "signInAgain" to AccountState.SIGN_IN_AGAIN, "updateRequired" to AccountState.UPDATE_REQUIRED, "banned" to AccountState.BANNED)
        return account == names.getValue(state.text("account")) && connection.name.lowercase() == state.text("connection") &&
            (vault.session != null) == state.on("has_token") && ended?.wireName == state.textOrNull("ended") && (streams.get() == 1) == state.on("runs")
    }
}

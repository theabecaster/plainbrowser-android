package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The limits, with short ones in place of the iPhone's (`theLimitsAreTheIPhones` has those). */
@Tag("timing")
class TimeLimitTests {
    private val events = ApiCall.events(1, "token")
    private val long = Limits(30.seconds, 30.seconds)

    private fun ends(kind: Kind, after: ClosedRange<Duration>, call: suspend () -> Unit) {
        var found: Kind? = null
        val took = measureTime { found = failure(call) }
        assertEquals(kind, found)
        assertTrue(took in after, "it took $took, not $after")
    }

    @Test fun silenceEndsACall() = CountingServer { if (seen.path == "/v1/half") { begin(); piece("x") }; isLeft() }.use { server ->
        for (path in listOf("/v1/x", "/v1/half")) ends(Kind.TIMED_OUT, 380.milliseconds..5.seconds) { server.api(calls = Limits(400.milliseconds, 30.seconds)).send(ApiCall("GET", path)) }
        ends(Kind.TIMED_OUT, 380.milliseconds..5.seconds) { server.api(calls = long).send(ApiCall("GET", "/v1/x", idleLimit = 400.milliseconds)) }
    }

    @Test fun aCallThatNeverStopsEndsToo() = CountingServer { begin(); repeat(400) { piece("x"); pause(25) } }.use { server ->
        ends(Kind.TIMED_OUT, 780.milliseconds..5.seconds) { server.api(calls = Limits(400.milliseconds, 800.milliseconds)).send(ApiCall("GET", "/v1/x")) }
    }

    @Test fun aSilentStreamEnds() = CountingServer { begin(); piece("a\n"); isLeft() }.use { server ->
        ends(Kind.TIMED_OUT, 380.milliseconds..5.seconds) { server.api(calls = long, streams = Limits(400.milliseconds, 30.seconds)).stream(events) { while (true) it.line() ?: break } }
    }

    /** Longer than the silence, longer than a call may take, and open all the same until its own end. */
    @Test fun aBusyStreamStaysOpenUntilItsAge() = CountingServer { begin(); repeat(400) { piece(": hb\n"); pause(25) } }.use { server ->
        var lines = 0
        ends(Kind.TIMED_OUT, 1480.milliseconds..6.seconds) {
            server.api(calls = Limits(300.milliseconds, 300.milliseconds), streams = Limits(500.milliseconds, 1500.milliseconds)).stream(events) { while (it.line() != null) lines++ }
        }
        assertTrue(lines > 20, "$lines")
    }

    /** What the start of the app pays, and what the first call pays later. The numbers go to docs/decisions.md; the limits are far above them. */
    @Test fun aClientCostsNothingUntilItIsUsed() = CountingServer { say() }.use { server ->
        fun measure(count: Int, work: (Int) -> Unit) = List(count) { measureTime { work(it) } }
        val cold = measureTime { PlainServer.of("api.first.test").let { ServerApi(it, NAME) } }
        val made = measure(1000) { ServerApi(PlainServer.of("api$it.example.test"), NAME) }.sorted()
        val api = server.api()
        val first = measureTime { runBlocking { api.send(ApiCall("GET", "/v1/x")) } }
        val next = measure(300) { runBlocking { api.send(ApiCall("GET", "/v1/x")) } }.sorted()
        val fresh = measure(20) { runBlocking { server.api().send(ApiCall("GET", "/v1/x")) } }.sorted()
        val said = "made: the first in this process $cold, median ${made[500]}; its first call $first; a call on a kept connection, median ${next[150]}, 95 % ${next[285]}; " +
            "a new client with its first call, median ${fresh[10]}"
        File("build").apply { mkdirs() }.resolve("http-costs.txt").writeText(said + "\n")
        println(said)
        assertTrue(made[500] < 1.milliseconds, said)
        assertEquals(21, server.connections.get())
    }
}

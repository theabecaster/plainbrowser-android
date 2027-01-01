package com.plainbrowser.testing.support

import java.net.Socket
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/** Every answer of ours against the iPhone's saved one (`contract/test-pages/index.json`). */
@Suppress("UNCHECKED_CAST")
class TestServerTests {
    private val index = SavedPages.index
    private val variants = index["variants"] as Map<String, List<String>>

    private class Got(val status: String, val headers: List<Pair<String, String>>, val body: ByteArray, val took: Duration)

    private fun TestServer.ask(route: String, variant: String = "first"): Got = Socket("127.0.0.1", port).use { socket ->
        val lines = listOf("GET $route HTTP/1.1") + variants.getValue(variant).map { it.replace("{{port}}", "$port") }
        val start = TimeSource.Monotonic.markNow()
        socket.getOutputStream().apply { write(lines.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray()) }.flush()
        val all = socket.getInputStream().readBytes()
        val head = String(all, Charsets.ISO_8859_1).substringBefore("\r\n\r\n")
        val rows = head.split("\r\n")
        Got(rows[0].removePrefix("HTTP/1.1 "), rows.drop(1).map { it.substringBefore(": ") to it.substringAfter(": ") }, all.copyOfRange(head.length + 4, all.size), start.elapsedNow())
    }

    private fun TestServer.hold(got: Got, saved: Map<String, Any?>, what: String) {
        fun String.here() = replace("{{port}}", "$port")
        assertEquals(saved["status"], got.status, what)
        val length = got.headers.single { it.first == "Content-Length" }.second.toInt()
        assertEquals(
            SavedPages.list(saved["headers"]).map { "${it["name"]}: ${(it["value"] as String).here()}" }.toSet(),
            got.headers.filter { it.first != "Content-Length" }.map { "${it.first}: ${it.second}" }.toSet(), what,
        )
        (saved["cut"] as Map<String, Any?>?)?.let {
            assertEquals(SavedPages.number(it["promised"]) to SavedPages.number(it["sent"]), length to got.body.size, what)
            return
        }
        assertEquals(got.body.size, length, what)
        val body = saved["body"] as Map<String, Any?>? ?: return assertEquals(0, got.body.size, what)
        body["count"]?.let { assertEquals(SavedPages.number(it), got.body.size, what) }
        body["byte"]?.let { byte -> assertTrue(got.body.all { it == SavedPages.number(byte).toByte() }, what) }
        body["sha256"]?.let { assertEquals(it, MessageDigest.getInstance("SHA-256").digest(got.body).joinToString("") { b -> "%02x".format(b) }, what) }
        (body["file"] as String?)?.let { name ->
            val file = SavedPages.bytes(name)
            // Only a text can name the port.
            if ("{{port}}" in file.decodeToString()) assertEquals(file.decodeToString().here(), got.body.decodeToString(), what)
            else assertTrue(file.contentEquals(got.body)) { "$what differs from $name: ${got.body.decodeToString().take(600)}" }
        }
    }

    @TestFactory fun everyRouteAnswersAsTheIPhones(): List<DynamicTest> = SavedPages.list(index["routes"]).map { route ->
        val request = route["request"] as String
        DynamicTest.dynamicTest(request) {
            val answers = SavedPages.list(route["answers"]).associateBy { it["when"] as String }
            val first = answers.getValue("first")
            // "second" is the same request once more, to the same server.
            val asFirst = (route["as_first"] as List<String>?).orEmpty()
            val waits = request.startsWith("/held") || request.startsWith("/embed/")
            for (variant in answers.keys + asFirst) TestServer().use { server ->
                // These two take 6 s and 30 s; the parts and the pauses are the same code for each variant.
                if (variant != "first" && (request == "/dl/big.zip" || request == "/dl/slow.zip")) return@use
                // Before, there is no answer to save.
                if (request == "/held-dropped") server.stopDroppingHeld()
                if (waits) server.releaseHeld(after = 100.milliseconds)
                if (variant == "second") {
                    server.ask(request)
                    if (waits) server.releaseHeld(after = 100.milliseconds)
                }
                server.hold(server.ask(request, variant), answers[variant] ?: first, "$request, $variant")
            }
        }
    }

    @TestFactory fun requestsInTurnShareTheCounters(): List<DynamicTest> = SavedPages.list(index["in_turn"]).map { turn ->
        DynamicTest.dynamicTest(turn["name"] as String) {
            TestServer().use { server ->
                for ((at, step) in SavedPages.list(turn["steps"]).withIndex()) {
                    val what = "step ${at + 1}, ${step["request"]}"
                    server.hold(server.ask(step["request"] as String, step["when"] as String), step, what)
                    assertEquals(step["places"], server.places, what)
                }
            }
        }
    }

    /** What the index lists under `by_hand`. */
    @Test fun lateAnswers() = TestServer().use { server ->
        fun took(route: String) = server.ask(route).took
        assertTrue(took("/launch-slow") < 1.seconds)
        assertTrue(took("/launch-slow") in 5.seconds..6.seconds)
        // One counter for every path that asks for it.
        assertTrue(took("/long?reload=slow") < 1.seconds)
        assertTrue(took("/a?reload=slow") in 3.seconds..4.seconds)
        assertTrue(took("/slow?reload=slow") in 3.seconds..4.seconds)
        assertTrue(took("/slow") in 8.seconds..9.seconds)
        assertTrue(took("/dl/page.txt?reload=slow") < 1.seconds)
    }

    /** The head is there long before the body, and the whole is the page. */
    @Test fun aLateBody() = TestServer(lateBodies = mapOf("/paint-target" to 300.milliseconds)).use { server ->
        val start = TimeSource.Monotonic.markNow()
        Socket("127.0.0.1", server.port).use { socket ->
            socket.getOutputStream().apply { write("GET /paint-target?tap=1 HTTP/1.1\r\n\r\n".toByteArray()) }.flush()
            val first = ByteArray(4096).let { String(it, 0, socket.getInputStream().read(it)) }
            assertTrue(start.elapsedNow() < 250.milliseconds && first.endsWith("<body>"), first)
        }
        val got = server.ask("/paint-target?tap=1")
        assertEquals(SavedPages.text("paint-target.html"), got.body.decodeToString())
        assertTrue(got.took in 300.milliseconds..1.seconds)
        assertTrue(server.ask("/paint-start").took < 250.milliseconds)
    }

    @Test fun aHeldAnswerWaitsForItsRelease() = TestServer().use { server ->
        val start = TimeSource.Monotonic.markNow()
        server.releaseHeld() // nothing waits, and nothing is kept for later
        server.releaseHeld(after = 700.milliseconds)
        assertEquals("200 OK", server.ask("/held?a&reload=slow").status)
        assertTrue(start.elapsedNow() in 700.milliseconds..2.seconds)
    }

    @Test fun whichAnswersWait() = TestServer().use { server ->
        fun raw(route: String) = Socket("127.0.0.1", server.port).use { socket ->
            socket.getOutputStream().apply { write("GET $route HTTP/1.1\r\n\r\n".toByteArray()) }.flush()
            socket.getInputStream().readBytes().size
        }
        fun tookWithRelease(route: String): Duration {
            server.releaseHeld(after = 500.milliseconds)
            return server.ask(route).took
        }
        assertEquals(0, raw("/held-dropped"))
        server.stopDroppingHeld()
        for (route in listOf("/held-dropped", "/held-sheet.css", "/embed/instagram/WAIT123", "/embed/tiktok/7000000000000000000")) assertTrue(tookWithRelease(route) >= 400.milliseconds, route)
        for (route in listOf("/held-style", "/held-link", "/embed/instagram/LONG123", "/held-later")) assertTrue(server.ask(route).took < 400.milliseconds, route)
        assertTrue(tookWithRelease("/held-later") >= 400.milliseconds)
    }

    /** Families of addresses of which the iPhone's answers show a few. */
    @Test fun addressesWithANumberOrAName() = TestServer().use { server ->
        fun body(route: String) = server.ask(route).body.decodeToString()
        assertTrue("hsl(${23 * 47 % 360}," in body("/tab23") && "<h1>23</h1><p>Tab 23</p>" in body("/tab23"))
        assertTrue("<h1>Titled 7</h1><p>Field notes 7: " in body("/titled7"))
        assertTrue("<title>swift - How" in body("/longtitle6") && "<h1>Long title 6</h1>" in body("/longtitle6"))
        assertTrue("Post Website XYZ9<" in body("/post/x.com/a/status/XYZ9"))
        assertTrue("<title>Player 77</title>" in body("/embed/tiktok/77"))
        assertTrue("href=\"/post/www.threads.com/p/QQ1/\"" in body("/embed/threads/QQ1") && "MEASURE" in body("/embed/threads/QQ1"))
        assertTrue("href=\"/post/x.com/plain/status/31\"" in body("/embed/x/31") && "420px" in body("/embed/x/31") && "Last line of 31<" in body("/embed/x/31"))
        assertTrue("Heavy 3</h1><h2>Load 1<" in body("/heavy-tab3-50") && "Load 2<" in body("/heavy-tab3-50") && "'Holding 50 MB'" in body("/heavy-tab3-50") && ">= 50 / 10" in body("/heavy-tab3-50"))
        assertTrue("query=a=1&b=%20<" in body("/echo?a=1&b=%20"))
        assertEquals("404 Not Found", server.ask("/somewhere-else").status)
    }

    @Test fun manyAtOnceAndAfterTheEnd() {
        val server = TestServer()
        val all = (1..40).map { n -> java.util.concurrent.CompletableFuture.supplyAsync { server.ask(if (n % 2 == 0) "/count" else "/a").status } }
        assertEquals(setOf("200 OK"), all.map { it.get() }.toSet())
        assertTrue("<h1>Load 21</h1>" in server.ask("/count").body.decodeToString())
        server.close()
        assertTrue(runCatching { Socket("127.0.0.1", server.port).close() }.isFailure)
    }
}

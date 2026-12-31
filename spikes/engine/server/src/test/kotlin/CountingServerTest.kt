package com.plainbrowser.spike.server

import java.io.File
import java.net.Socket
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

private const val PHONE = "Mozilla/5.0 (Linux; Android 10; K) Mobile Safari/537.36"

class CountingServerTest {
    private val own = File(System.getProperty("spike.own"))
    private val whole = CountingServer(Pages(listOf(own)))
    private val server = whole.begin(setOf("/spike/quick", "/spike/late"))

    @AfterEach fun close() = whole.close()

    private class Reply(val head: List<String>, val body: ByteArray) {
        val status get() = head[0].substringAfter(' ')
    }

    /** A connection of its own, read to its end: no HTTP client that asks again, follows or decodes. */
    private fun ask(target: String, vararg headers: String, method: String = "GET", body: ByteArray = ByteArray(0), port: Int = server.port): Reply =
        Socket("localhost", port).use { socket ->
            val lines = listOf("$method $target HTTP/1.1", "Host: localhost", "Content-Length: ${body.size}") + headers
            socket.getOutputStream().write(lines.joinToString("\r\n", postfix = "\r\n\r\n").encodeToByteArray() + body)
            val all = socket.getInputStream().readAllBytes()
            val end = all.toString(Charsets.ISO_8859_1).indexOf("\r\n\r\n")
            Reply(all.toString(Charsets.ISO_8859_1).substring(0, end).split("\r\n"), all.copyOfRange(end + 4, all.size))
        }

    /** The log is complete only once the server's thread has written its last mark. */
    private fun settled(number: Int): Entry {
        val end = System.nanoTime() + 5_000_000_000
        while (server.log.size < number || (!server.log[number - 1].isComplete && System.nanoTime() < end)) Thread.onSpinWait()
        return server.log[number - 1]
    }

    @Test fun `every request is counted, by method and by its whole target`() {
        ask("/spike/file.bin")
        ask("/spike/file.bin")
        ask("/spike/file.bin", method = "POST")
        ask("/spike/file.bin?once")
        settled(4)
        assertEquals(2, server.count("/spike/file.bin"))
        assertEquals(1, server.count("/spike/file.bin", "POST"))
        assertEquals(1, server.count("/spike/file.bin?once"))
        assertEquals(0, server.count("/spike/other"))
    }

    @Test fun `the log says when a request came and when its answer left`() {
        ask("/spike/held")
        ask("/spike/quick")
        settled(2)
        val (held, quick) = server.log
        assertTrue(held.answered - held.arrived in 400.0..600.0, "${held.answered - held.arrived}")
        assertTrue(quick.arrived >= held.answered)
        assertTrue(quick.answered - quick.arrived in 0.0..200.0, "${quick.answered - quick.arrived}")
    }

    @Test fun `a page that is not there is answered with 404 and counted`() {
        assertEquals("404 Not Found", ask("/nowhere").status)
        assertEquals(1, server.count("/nowhere"))
    }

    private fun Reply.header(name: String) = head.first { it.startsWith("$name: ") }.substringAfter(": ")

    @Test fun `a received file is compared with the answer it came from, and no other`() {
        val get = ask("/spike/either")
        val post = ask("/spike/either", method = "POST")
        assertEquals(listOf("1", "2"), listOf(get, post).map { it.header("X-Spike-Request") })
        assertEquals("The answer to a GET.\n", get.body.decodeToString())
        assertEquals("The answer to a form.\n", post.body.decodeToString())
        assertTrue(server.compare(1, get.body).isSame)
        assertTrue(server.compare(2, post.body).isSame)
        assertFalse(server.compare(2, get.body).isSame)
        assertFalse(server.compare(1, get.body.copyOf().also { it[3]++ }).isSame)
        assertFalse(server.compare(1, get.body.copyOf(5)).isSame)
        assertFalse(server.compare(3, ByteArray(0)).isSame)
    }

    @Test fun `an answer without a body is never the same`() {
        ask("/spike/either", method = "HEAD")
        assertFalse(server.compare(1, ByteArray(0)).isSame)
    }

    /** The second GET of `/dl/flaky.zip` is another answer than the first; a POST between them must not count as one. */
    @Test fun `answers in turn are counted for each method alone`() {
        val folder = java.nio.file.Files.createTempDirectory("pages").toFile()
        try {
            folder.resolve("one").writeText("one")
            folder.resolve("two").writeText("two")
            fun answer(time: String, file: String) = """{"when": "$time", "status": "200 OK", "headers": [{"name": "Connection", "value": "close"}], "body": {"file": "$file"}}"""
            folder.resolve("index.json").writeText("""{"routes": [{"request": "/turn", "answers": [${answer("first", "one")}, ${answer("second", "two")}]}]}""")
            CountingServer(Pages(listOf(folder))).use {
                val run = it.begin()
                assertEquals("one", ask("/turn", method = "POST", port = run.port).body.decodeToString())
                assertEquals("one", ask("/turn", port = run.port).body.decodeToString())
                assertEquals("two", ask("/turn", port = run.port).body.decodeToString())
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun `an upload that breaks off is in the log, with what came of it`() {
        Socket("localhost", server.port).use { it.getOutputStream().write("POST /spike/either HTTP/1.1\r\nContent-Length: 100\r\n\r\nabc".encodeToByteArray()) }
        assertTrue(server.finish())
        val entry = server.log.single()
        assertEquals("POST", entry.request.method)
        assertEquals(3, entry.received)
        assertFalse(entry.isReceived)
        assertFalse(entry.isComplete)
    }

    @Test fun `a body in chunks is read to its end`() {
        Socket("localhost", server.port).use {
            it.getOutputStream().write("POST /spike/either HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n2\r\nde\r\n0\r\n\r\n".encodeToByteArray())
            it.getInputStream().readAllBytes()
        }
        assertEquals(5, settled(1).received)
        assertTrue(server.log[0].isReceived)
    }

    @Test fun `a run ends only when its handlers have, and the next one knows nothing of it`() {
        Socket("localhost", server.port).use {
            it.getOutputStream().write("GET /spike/held HTTP/1.1\r\n\r\n".encodeToByteArray())
            val start = System.nanoTime()
            assertTrue(server.finish())
            assertTrue(System.nanoTime() - start > 300_000_000, "it did not wait for the open answer")
        }
        assertTrue(server.log.single().isComplete)
        val next = whole.begin()
        assertTrue(next.port != server.port && next.token != server.token)
        assertEquals(0, next.log.size)
        assertThrows(java.io.IOException::class.java) { ask("/spike/held") }
    }

    @Test fun `a run whose handler does not end says so`() {
        Socket("localhost", server.port).use {
            it.getOutputStream().write("GET /spike/slow HTTP/1.1\r\n\r\n".encodeToByteArray())
            Thread.sleep(300)
            assertFalse(server.finish(limitMillis = 500))
        }
    }

    @Test fun `each answer to a marked page has a mark of its own, and the log knows it`() {
        val pages = List(3) { ask("/spike/quick").body.decodeToString() }
        settled(3)
        val marks = server.log.map { it.mark!! }
        assertEquals(3, marks.toSet().size)
        val colors = mapOf('R' to "#f00", 'G' to "#0f0", 'B' to "#00f", 'C' to "#0ff", 'M' to "#f0f", 'Y' to "#ff0")
        for ((page, mark) in pages.zip(marks)) {
            assertEquals(mark.map { colors[it] }, Regex("height:48px;background:(#...)").findAll(page).map { it.groupValues[1] }.toList())
            assertTrue(page.indexOf("<div") == page.indexOf("<body>") + "<body>".length)
        }
        ask("/spike/slow")
        assertEquals(null, settled(4).mark)
    }

    @Test fun `what a page notes is kept, with its page and its run`() {
        val text = """{"kind":"read","text":"a+b c%","line":-3.5}"""
        val asked = "/place-note?" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        assertEquals("200 OK", ask(asked, "Referer: http://localhost/place/text").status)
        val note = server.told.single()
        assertEquals(text, note.text)
        assertEquals("http://localhost/place/text", note.page)
        assertEquals("404 Not Found", ask("/place-notes").status)
    }

    @Test fun `the driver opens a run and gets its log`() {
        val begun = Json.parseToJsonElement(ask("/begin", method = "POST", body = "/spike/quick\n".encodeToByteArray(), port = whole.port).body.decodeToString()).jsonObject
        val port = begun.getValue("port").jsonPrimitive.int
        assertTrue(begun.getValue("token").jsonPrimitive.content in ask("/spike/keeper", port = port).body.decodeToString())
        ask("/spike/quick", "X-Test: yes", port = port)
        ask("/_spike/compare?1", method = "POST", body = "other".encodeToByteArray(), port = port)
        val log = Json.parseToJsonElement(ask("/end?${begun.getValue("run").jsonPrimitive.content}", port = whole.port).body.decodeToString()).jsonObject
        assertEquals("true", log.getValue("whole").jsonPrimitive.content)
        val entry = log.getValue("requests").jsonArray.last().jsonObject
        assertEquals("/spike/quick", entry.getValue("request").jsonPrimitive.content)
        assertEquals("true", entry.getValue("complete").jsonPrimitive.content)
        assertEquals(4, entry.getValue("mark").jsonPrimitive.content.length)
        assertTrue("X-Test: yes" in entry.getValue("headers").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(2, log.getValue("requests").jsonArray.size)
        assertEquals("false", log.getValue("files").jsonArray.single().jsonObject.getValue("same").jsonPrimitive.content)
    }

    @Test fun `a slow page waits, and one with a head sends that first`() {
        val start = System.nanoTime()
        ask("/spike/slow")
        assertTrue(System.nanoTime() - start > 2_900_000_000)
        Socket("localhost", server.port).use { socket ->
            socket.getOutputStream().write("GET /spike/late HTTP/1.1\r\n\r\n".encodeToByteArray())
            Thread.sleep(500)
            val early = ByteArray(socket.getInputStream().available()).also { socket.getInputStream().read(it) }.decodeToString()
            assertTrue("<title>" in early)
            assertFalse("<body" in early)
        }
    }

    @Test fun `a page in two folders is an error`() {
        assertThrows(IllegalArgumentException::class.java) { Pages(listOf(own, own)) }
    }

    /** Every saved answer of the exported pages, asked for as the index says. Skipped until they are there (contract/test-pages/). */
    @Test fun `the exported pages come as the index has them`() {
        val folder = File(System.getProperty("spike.pages"))
        assumeTrue(folder.resolve("index.json").exists(), "no exported pages in $folder")
        val index = Json.parseToJsonElement(folder.resolve("index.json").readText()).jsonObject
        val wrong = mutableListOf<String>()
        var asked = 0
        for (route in index.getValue("routes").jsonArray.map { it.jsonObject }) {
            val target = route.getValue("request").jsonPrimitive.content
            for (answer in route.getValue("answers").jsonArray.map { it.jsonObject }) {
                val kind = answer["when"]?.jsonPrimitive?.content ?: "first"
                CountingServer(Pages(listOf(folder, own))).use { other ->
                    val fresh = other.begin()
                    val headers = when {
                        kind == "desktop" -> arrayOf("User-Agent: Mozilla/5.0 (Macintosh)")
                        kind == "reload" -> arrayOf("User-Agent: $PHONE", "Cache-Control: no-cache")
                        kind.startsWith("range ") -> arrayOf("User-Agent: $PHONE", "Range: bytes=${kind.removePrefix("range ")}")
                        else -> arrayOf("User-Agent: $PHONE")
                    }
                    if (kind == "second") ask(target, *headers, port = fresh.port)
                    asked++
                    difference(folder, answer, ask(target, *headers, port = fresh.port), fresh.port)?.let { wrong += "$target, $kind: $it" }
                }
            }
        }
        println("exported pages: $asked answers asked for, ${wrong.size} other than in the index")
        assertTrue(asked > 160, "$asked answers")
        assertEquals(emptyList<String>(), wrong)
    }

    private fun difference(folder: File, saved: JsonObject, reply: Reply, port: Int): String? {
        fun filled(text: String) = text.replace("{{port}}", "$port")
        val status = saved.getValue("status").jsonPrimitive.content
        if (status != reply.status) return "${reply.status}, not $status"
        val headers = saved.getValue("headers").jsonArray.map { it.jsonObject }.map { filled("${it.getValue("name").jsonPrimitive.content}: ${it.getValue("value").jsonPrimitive.content}") }
        val got = reply.head.drop(1).filterNot { it.startsWith("Content-Length: ") || it.startsWith("X-Spike-Request: ") }
        if (headers.toSet() != got.toSet()) return "$got, not $headers"
        val body = saved["body"]?.jsonObject
        fun number(name: String) = body!!.getValue(name).jsonPrimitive.int
        return when {
            "cut" in saved -> "cut".takeIf { reply.body.size != saved.getValue("cut").jsonObject.getValue("sent").jsonPrimitive.int }
            body == null -> "a body of ${reply.body.size}".takeIf { reply.body.isNotEmpty() }
            "sha256" in body -> "other bytes".takeIf { reply.body.size != number("count") || reply.body.sha256() != body.getValue("sha256").jsonPrimitive.content }
            "byte" in body -> "other bytes".takeIf { reply.body.size != number("count") || reply.body.any { it.toInt() != number("byte") } }
            else -> {
                val file = folder.resolve(body.getValue("file").jsonPrimitive.content).readBytes()
                val wanted = if ("{{port}}" in file.toString(Charsets.ISO_8859_1)) filled(file.decodeToString()).encodeToByteArray() else file
                "other bytes".takeIf { !wanted.contentEquals(reply.body) }
            }
        }
    }

    @Test fun `the port stands where a page names it`() {
        assertArrayEquals("http://localhost:${server.port}/spike/file.bin".encodeToByteArray(), ask("/spike/hop").head.first { it.startsWith("Location") }.substringAfter(": ").encodeToByteArray())
    }
}

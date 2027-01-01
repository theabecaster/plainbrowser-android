package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.HttpRequest
import java.io.File
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.X509TrustManager
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** The lines that the traffic session reads (plan 01, 2.4): one for each address that a client asks or refuses, and nothing that says what was asked for. */
class NetworkLogTests {
    private val tls = TestTls.shared
    private val home = ClientGroup.Profile("home-secret")
    private val lines = CopyOnWriteArrayList<String>()

    @AfterEach fun shut() = NetworkLog.shut()

    /** Opens the log, and leaves its first line to the test of it. */
    private fun open(part: String) {
        NetworkLog.open(part, "{}") { lines += it }
        lines.clear()
    }

    /** An app that asked nothing and one that recorded nothing must not look the same. */
    @Test fun itSaysThatItBeganAndHowManyLinesThereWere() = CountingServer { say(200, "x") }.use { server ->
        NetworkLog.end()
        NetworkLog.open("start", """{"type":"traffic"}""") { lines += it }
        NetworkLog.end()
        assertEquals(listOf("""part=start begin {"type":"traffic"}""", "part=start end lines=0"), lines)
        gives { FaviconFetches().icon(home, "${server.address}/x", server.address) }
        NetworkLog.end()
        assertEquals("part=start end lines=1", lines.last())
        assertEquals(4, lines.size)
        // Whoever took the log's place has it: then there is no end either.
        NetworkLog.shut()
        NetworkLog.end()
        assertEquals(4, lines.size)
    }

    @Test fun oneLineOfEachKind() = CountingServer { say(200, "x") }.use { open ->
        CountingServer(tls) { say(200, "x") }.use { server ->
            open("api")
            val any = { _: String -> true }
            val file = File.createTempFile("plain", "log")
            val source = WebSource("${open.address}/secret", "Tab/secret") { _, _ -> "secret=1" }
            gives {
                open.api().send(ApiCall("GET", "/v1/conversations/secret?q=secret", "secret-token"))
                TransferFetches(open.server).download("${open.address}/bucket/secret?sig=secret", 10, file)
                LinkPreviewFetches(trust = tls.trust).fetch("${server.address}/secret", any) { }
                EmbedFetches(trust = tls.trust).document(home, "${server.address}/secret", any)
                WebContentFetches().fetch(home, "${open.address}/secret", source, 20.seconds) { }
                FaviconFetches().icon(home, "${open.address}/secret.png", open.address)
                CommentsFetches(open.server, NAME).read(CommentsRoute.REPLIES, "secret".toByteArray())
                SuggestionFetches(tls.trust).load(HttpRequest("${server.address}/x?q=secret", timeout = 5.seconds))
                ReportFetches(open.server, NAME).send("secret".toByteArray())
            }
            file.delete()
            val plain = "127.0.0.1:${open.port}"
            val secure = "localhost:${server.port}"
            assertEquals(
                listOf(
                    "part=api client=api host=$plain route=conversations hop=0 cookie=no authorization=yes plain-client=yes asked",
                    "part=api client=transfer host=$plain route=- hop=0 cookie=no authorization=no plain-client=no asked",
                    "part=api client=linkPreview host=$secure route=- hop=0 cookie=no authorization=no plain-client=no asked",
                    "part=api client=embedCheck host=$secure route=- hop=0 cookie=no authorization=no plain-client=no asked",
                    "part=api client=webContent host=$plain route=- hop=0 cookie=yes authorization=no plain-client=no asked",
                    "part=api client=favicon host=$plain route=- hop=0 cookie=no authorization=no plain-client=no asked",
                    "part=api client=commentsRead host=$plain route=comments hop=0 cookie=no authorization=no plain-client=yes asked",
                    "part=api client=suggestions host=$secure route=- hop=0 cookie=no authorization=no plain-client=no asked",
                    "part=api client=reports host=$plain route=ai-reports hop=0 cookie=no authorization=no plain-client=yes asked",
                ),
                lines,
            )
            for (line in lines) assertFalse("secret" in line, line)
        }
    }

    @Test fun aRefusedAddressIsALineToo() = CountingServer { say(302, "", "Location" to if (seen.path == "/a") "/b" else "http://10.0.0.1/secret") }.use { server ->
        open("favicon")
        val icons = FaviconFetches()
        failure { icons.icon(home, "${server.address}/a", server.address) }
        failure { icons.icon(home, "http://10.0.0.1:81/secret", server.address) }
        failure { icons.icon(home, "secret words", server.address) }
        failure { LinkPreviewFetches().fetch("${server.address}/secret", { true }) { } }
        failure { server.api().send(ApiCall("GET", "/v2/secret", "t")) }
        val own = "127.0.0.1:${server.port}"
        val nothing = "cookie=no authorization=no plain-client=no"
        assertEquals(
            listOf(
                "client=favicon host=$own route=- hop=0 $nothing asked", "client=favicon host=$own route=- hop=1 $nothing asked", "client=favicon host=10.0.0.1 route=- hop=2 $nothing refused",
                "client=favicon host=10.0.0.1:81 route=- hop=0 $nothing refused", "client=favicon host=- route=- hop=0 $nothing refused", "client=linkPreview host=$own route=- hop=0 $nothing refused",
                "client=api host=- route=- hop=0 $nothing refused",
            ).map { "part=favicon $it" },
            lines,
        )
    }

    /** Where a private tab goes is nobody's to read, on a test's emulator either. */
    @Test fun aPrivateTabsLineNamesNoHost() = CountingServer { say(200, "x") }.use { server ->
        open("webContent")
        gives { FaviconFetches().icon(ClientGroup.Private("secret"), "${server.address}/x", server.address) }
        failure { FaviconFetches().icon(ClientGroup.Private("secret"), "http://10.0.0.1/x", server.address) }
        val rest = "route=- hop=0 cookie=no authorization=no plain-client=no"
        assertEquals(listOf("asked", "refused").map { "part=webContent client=favicon host=private $rest $it" }, lines)
    }

    /** The phone's DNS is no client: its line is written by whoever asks it, and counts like the others. */
    @Test fun aNameThatIsLookedUpIsALine() {
        NetworkLog.lookup("nobody.example")
        open("lookup")
        NetworkLog.lookup("heron.example")
        NetworkLog.end()
        assertEquals(
            listOf("part=lookup client=lookup host=heron.example route=- hop=0 cookie=no authorization=no plain-client=no asked", "part=lookup end lines=1"), lines,
        )
    }

    @Test fun nobodyWritesUnlessAsked() = CountingServer { say(200, "x") }.use { server ->
        runBlocking { FaviconFetches().icon(home, "${server.address}/x", server.address) }
        assertEquals(emptyList<String>(), lines)
        for (part in listOf("", "two words", "a=b", "a\nb")) assertThrows(IllegalArgumentException::class.java, { NetworkLog.open(part, "") { } }, part)
    }

    /** Who is gone, or asks a closed client, leaves no line: nothing went out. */
    @Test fun whoIsGoneAsksNothing() = CountingServer { say() }.use { server ->
        open("api")
        val url = "${server.address}/x".toHttpUrl()
        val client = PlainClient(ClientRules.WEB_CONTENT, null, ServerApi.CALLS)
        runBlocking { launch { cancel(); try { client.ask(Outgoing("GET", url, emptyList())) { } } catch (_: CancellationException) { } }.join() }
        assertFalse(client.isMade, "nothing is made for a caller who is gone")
        // Closed while its first call makes the library's client: closing finds no call yet.
        lateinit var closing: PlainClient
        val manager = tls.trust.manager
        val closes = object : X509TrustManager by manager { override fun getAcceptedIssuers(): Array<X509Certificate> { closing.close(); return manager.acceptedIssuers } }
        closing = PlainClient(ClientRules.WEB_CONTENT, null, ServerApi.CALLS, Trust(tls.trust.sockets, closes))
        assertEquals(HttpFailure.Kind.CLOSED, failure { closing.ask(Outgoing("GET", url, emptyList())) { } })
        assertEquals(emptyList<String>(), lines)
        assertEquals(0, server.connections.get())
    }
}

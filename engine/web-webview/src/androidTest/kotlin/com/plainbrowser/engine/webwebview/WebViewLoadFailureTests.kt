package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageSecurity
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the state says of a load that fails (docs/plan/02, WE-021 and WE-023), with a real WebView and servers on this device. The rules: `PageFailuresTests`. */
class WebViewLoadFailureTests {
    private fun answer(status: String, more: String = "", body: String = "") = "HTTP/1.1 $status\r\n${more}Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
    private val file = answer("200 OK", "Content-Type: application/octet-stream\r\nContent-Disposition: attachment\r\n", "file")
    private val html = "Content-Type: text/html\r\n"

    private fun site(pages: (String) -> String? = { null }, answers: (String) -> String? = { null }) =
        TestSite(answer = answers) { path -> pages(path) ?: "<title>${path.drop(1)}</title><meta name=viewport content='width=device-width'><p>Plain." }

    private class Seen(val stage: Stage, val told: Told, val page: WebViewPage) {
        suspend fun comes(address: String, title: String) {
            page.load(address)
            until("$title is there") { told.now.run { this.title == title && !isLoading } }
        }

        /** Sets out, and comes to an end. */
        suspend fun ends(address: String) {
            page.load(address)
            until("$address has an end") { !told.now.isLoading }
        }

        fun failed(what: String, address: String, reason: LoadFailure, isOverPage: Boolean) {
            val now = told.now
            assertEquals(what, PageFailure(address, reason, isOverPage, now.failure?.number ?: 0), now.failure)
            assertEquals("$what: nothing is said but the address", listOf(address, "", PageSecurity.None, null), listOf(now.address, now.title, now.security, now.ground))
        }
    }

    private suspend fun Stage.seen(act: suspend Seen.() -> Unit) {
        val told = Told()
        val page = page(told)
        Seen(this, told, page).act()
        end(page)
    }

    private fun TestSite.at(path: String, host: String = "localhost", scheme: String = "http") = "$scheme://$host:$port/$path"

    @Test fun aBadCertificateNeverPassesInSilence() = site().use { plain ->
        TestSite(isSecure = true, certificate = { "expired" }) { "never" }.use { expired ->
            TestSite(isSecure = true, certificate = { "stranger" }) { "never" }.use { stranger ->
                TestSite(isSecure = true, onward = { if (it == "/onward") 302 to stranger.at("bad", scheme = "https") else null }) { "never" }.use { good ->
                    onStage {
                        for ((asked, failing) in listOf(
                            expired.at("bad", scheme = "https") to null, stranger.at("bad", scheme = "https") to null, good.at("bad", host = "127.0.0.1", scheme = "https") to null,
                            good.at("onward", scheme = "https") to stranger.at("bad", scheme = "https"),
                        )) {
                            seen {
                                comes(plain.at("before"), "before")
                                ends(asked)
                                failed(asked, failing ?: asked, LoadFailure.NotPrivate, isOverPage = true)
                                assertTrue("Back leads to the page under it", told.now.canGoBack)
                                page.goBack()
                                assertEquals(plain.at("before") to "before", told.now.address to told.now.title)
                                assertNull(told.now.failure)
                            }
                            seen {
                                ends(asked)
                                failed("$asked in a new tab", failing ?: asked, LoadFailure.NotPrivate, isOverPage = true)
                                assertTrue("nothing to go back to", !told.now.canGoBack)
                            }
                        }
                        assertEquals("nobody was asked for a page", 0, listOf(expired, stranger, good).sumOf { it.count("/bad") })
                    }
                }
            }
        }
    }

    @Test fun aHandshakeThatFails() = site().use { plain ->
        TestSite(isSecure = true, certificate = { "none" }) { "never" }.use { none ->
            onStage {
                seen {
                    comes(plain.at("before"), "before")
                    page.touch()
                    ends(none.at("bad", scheme = "https"))
                    failed("no handshake", none.at("bad", scheme = "https"), LoadFailure.NotPrivate, isOverPage = false)
                    page.goBack()
                    until("Back") { told.now.run { title == "before" && !isLoading } }
                    assertNull(told.now.failure)
                }
                seen {
                    ends(none.at("bad", scheme = "https"))
                    failed("no handshake in a new tab", none.at("bad", scheme = "https"), LoadFailure.NotPrivate, isOverPage = false)
                    assertTrue("nothing to go back to", !told.now.canGoBack)
                }
            }
        }
    }

    /** A picture of the page before and the page on its way are at one address, and the picture's certificate is bad at that moment. */
    @Test fun anAnswerBesideABadPicture() {
        for ((answer, isFile) in listOf(answer("204 No Content") to false, file to true)) meeting({ answer }, "page") { address ->
            var files = 0
            (page.view as WebView).setDownloadListener { _, _, _, _, _ -> files++ }
            ends(address)
            still()
            assertEquals("before" to null, told.now.title to told.now.failure)
            assertEquals(if (isFile) 1 else 0, files)
        }
    }

    @Test fun thePageAndAPictureFailTogether() {
        meeting({ null }, "stranger") { address ->
            ends(address)
            failed("at one address", address, LoadFailure.NotPrivate, isOverPage = true)
        }
        TestSite(isSecure = true, certificate = { "stranger" }) { "never" }.use { other ->
            meeting({ null }, "stranger") {
                ends(other.at("page", scheme = "https"))
                failed("at two", other.at("page", scheme = "https"), LoadFailure.NotPrivate, isOverPage = true)
            }
        }
    }

    /** Its certificate is on its way as the person stops it. */
    @Test fun aStopIsNoFailure() {
        val goes = Semaphore(0)
        site().use { plain ->
            TestSite(isSecure = true, certificate = { goes.tryAcquire(5, TimeUnit.SECONDS); "stranger" }) { "never" }.use { stranger ->
                onStage {
                    seen {
                        comes(plain.at("before"), "before")
                        page.load(stranger.at("bad", scheme = "https"))
                        still()
                        goes.release()
                        page.stop()
                        still()
                        assertEquals(listOf(plain.at("before"), "before", null, false), told.now.run { listOf(address, title, failure, isLoading) })
                    }
                }
            }
        }
    }

    /** The picture's connection waits with its bad certificate until the page has set out. */
    private fun meeting(answers: (String) -> String?, second: String, act: suspend Seen.(address: String) -> Unit) {
        val goes = Semaphore(0)
        TestSite(isSecure = true, certificate = { n -> if (n > 0) second else "stranger".also { goes.tryAcquire(5, TimeUnit.SECONDS) } }, answer = answers) { "<title>never</title>" }.use { both ->
            site(pages = { "<title>before</title><script>setTimeout(() => new Image().src = '${both.at("same", scheme = "https")}', 0)</script>" }).use { plain ->
                onStage {
                    seen {
                        page.load(plain.at("before"))
                        until("the page before") { told.now.title == "before" }
                        still()
                        whenItSetsOut { goes.release() }
                        act(both.at("same", scheme = "https"))
                    }
                }
            }
        }
    }

    private fun Seen.whenItSetsOut(act: () -> Unit) {
        val before = told.states.size
        stage.launch {
            // One word when it is asked for, and one when the engine begins.
            until("it has set out") { told.states.size >= before + 2 }
            act()
        }
    }

    @Test fun aBadPictureOrFrameOnAGoodPage() = TestSite(isSecure = true, certificate = { "stranger" }) { "never" }.use { stranger ->
        for ((isSecure, verdict) in listOf(false to PageSecurity.NotSecure, true to PageSecurity.Secure)) TestSite(isSecure) { "<title>${it.drop(1)}</title>" + if (it == "/picture") "<img src='${stranger.at("a.svg", scheme = "https")}'>" else "<iframe src='${stranger.at("a", scheme = "https")}'></iframe>" }.use { good ->
            onStage {
                for (what in listOf("picture", "frame")) seen {
                    comes(good.at(what, scheme = if (isSecure) "https" else "http"), what)
                    still()
                    assertEquals("$what, secure $isSecure", null to verdict, told.now.failure to told.now.security)
                }
            }
        }
    }

    /** The verdict of the page under the sentence is its own again after Back, and Stop takes no sentence away. */
    @Test fun aSecurePageUnderABadCertificate() = TestSite(isSecure = true) { "<title>${it.drop(1)}</title>" }.use { good ->
        TestSite(isSecure = true, certificate = { "stranger" }) { "never" }.use { stranger ->
            onStage {
                seen {
                    comes(good.at("before", scheme = "https"), "before")
                    assertEquals(PageSecurity.Secure, told.now.security)
                    ends(stranger.at("bad", scheme = "https"))
                    failed("bad", stranger.at("bad", scheme = "https"), LoadFailure.NotPrivate, isOverPage = true)
                    page.stop()
                    still()
                    failed("after Stop", stranger.at("bad", scheme = "https"), LoadFailure.NotPrivate, isOverPage = true)
                    page.goBack()
                    assertEquals(listOf(good.at("before", scheme = "https"), "before", null, PageSecurity.Secure), told.now.run { listOf(address, title, failure, security) })
                }
            }
        }
    }

    /** The certificate ran out while the person was on the next page, and nothing of the first one was kept. */
    @Test fun backToAPageWhoseCertificateWentBad() {
        var isWell = true
        TestSite(isSecure = true, certificate = { if (isWell) "page" else "expired" }, answer = { answer("200 OK", "${html}Cache-Control: no-store\r\n", "<title>one</title>") }) { null }.use { secure ->
            site().use { plain ->
                onStage {
                    seen {
                        val one = secure.at("one", scheme = "https")
                        comes(one, "one")
                        comes(plain.at("two"), "two")
                        isWell = false
                        page.goBack()
                        until("Back has an end") { told.now.failure != null && !told.now.isLoading }
                        failed("one", one, LoadFailure.NotPrivate, isOverPage = true)
                        page.goBack()
                        assertEquals(listOf(plain.at("two"), "two", null), told.now.run { listOf(address, title, failure) })
                    }
                }
            }
        }
    }

    /** Plain has none to show, and says so to nobody: a site that can do without lets the page come, as on the iPhone. */
    @Test fun aSiteThatAsksForTheCertificateOfThePerson() {
        for (must in listOf(false, true)) TestSite(isSecure = true, asksWhoYouAre = if (must) true else null) { "<title>${it.drop(1)}</title>" }.use { secure ->
            onStage {
                seen {
                    ends(secure.at("page", scheme = "https"))
                    if (must) failed("it must be there", secure.at("page", scheme = "https"), LoadFailure.NotPrivate, isOverPage = false)
                    else assertEquals(listOf("page", null, PageSecurity.Secure), told.now.run { listOf(title, failure, security) })
                }
            }
        }
    }

    @Test fun whyThereIsNoPage() {
        val closed = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val answers = mapOf(
            "/nothing" to "", "/nonsense" to "\u0001\u0002", "/loop" to answer("302 Found", "Location: /loop\r\n"), "/empty404" to answer("404 Not Found", html), "/empty500" to answer("500 Fault"),
            "/gone" to answer("404 Not Found", html, "<title>gone</title>"), "/cut" to "HTTP/1.1 200 OK\r\n${html}Content-Length: 900\r\nConnection: close\r\n\r\n<title>cut</title><p>Half.",
            "/long" to "HTTP/1.1 200 OK\r\n${html}Content-Length: 900000\r\nConnection: close\r\n\r\n<title>long</title>" + "<p>Half of it.".repeat(30_000),
            "/chunks" to "HTTP/1.1 200 OK\r\n${html}Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n1c\r\n<title>chunks</title><p>Half\r\n",
        )
        site(answers = answers::get).use { plain ->
            onStage {
                for ((address, reason) in listOf(
                    "http://localhost:$closed/refused" to LoadFailure.Refused, "http://nowhere.invalid/name" to LoadFailure.NotFound, "http://localhost:1/port" to LoadFailure.BlockedPort,
                    plain.at("nothing") to LoadFailure.NotAnswering, plain.at("nonsense") to LoadFailure.BadResponse, plain.at("loop") to LoadFailure.RedirectLoop,
                    plain.at("empty404") to LoadFailure.BadResponse, plain.at("empty500") to LoadFailure.BadResponse,
                    plain.at("cut") to LoadFailure.BadResponse, plain.at("long") to LoadFailure.BadResponse, plain.at("chunks") to LoadFailure.BadResponse,
                )) seen {
                    ends(address)
                    try { until("it has failed") { told.now.failure != null && !told.now.isLoading } } catch (never: AssertionError) { throw AssertionError("$address: ${never.message}: ${told.states}") }
                    failed(address, address, reason, isOverPage = false)
                }
                // A site's own page for it is there to be read.
                seen {
                    comes(plain.at("gone"), "gone")
                    still()
                    assertNull(told.now.failure)
                }
            }
        }
    }

    /** The same failure again counts as another one, and once the site is well its page comes in the same place. */
    @Test fun triedAgain() {
        var isWell = false
        site(answers = { if (isWell) null else "" }).use { plain ->
            TestSite(isSecure = true, certificate = { if (isWell) "page" else "stranger" }) { "<title>${it.drop(1)}</title>" }.use { secure ->
                onStage {
                    for ((address, isOverPage) in listOf(plain.at("again") to false, secure.at("again", scheme = "https") to true)) seen {
                        isWell = false
                        ends(address)
                        assertEquals(1 to isOverPage, told.now.failure?.run { number to this.isOverPage })
                        page.reload()
                        until("it fails again") { told.now.failure?.number == 2 && !told.now.isLoading }
                        isWell = true
                        page.reload()
                        until("it is there") { told.now.run { title == "again" && !isLoading } }
                        assertEquals(listOf(null, address, 0), listOf(told.now.failure, told.now.address, page.historySteps(forward = false, limit = 9).size))
                    }
                }
            }
        }
    }

    /** The list has the entry of the failure too. Its title is the engine's and is not told. */
    @Test fun aPickOnAnErrorPage() {
        var isWell = true
        site(answers = { if (isWell) null else "" }).use { plain ->
            onStage {
                seen {
                    comes(plain.at("one"), "one")
                    // Nobody touches this page, so that the engine's own step would pass it by.
                    comes(plain.at("two"), "two")
                    isWell = false
                    ends(plain.at("three"))
                    failed("three", plain.at("three"), LoadFailure.NotAnswering, isOverPage = false)
                    val steps = page.historySteps(forward = false, limit = 9)
                    assertEquals(listOf("two" to -1, "one" to -2), steps.map { it.title to it.offset })
                    isWell = true
                    page.go(steps[0])
                    until("the page that was picked") { told.now.run { title == "two" && !isLoading } }
                    assertNull(told.now.failure)
                    assertEquals(listOf(""), page.historySteps(forward = true, limit = 9).map { it.title })
                }
            }
        }
    }
}

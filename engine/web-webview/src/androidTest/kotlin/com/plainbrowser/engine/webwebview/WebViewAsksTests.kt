package com.plainbrowser.engine.webwebview

import com.plainbrowser.engine.web.PageQuestion
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The questions of a page and of a server (docs/plan/02, WE-019, WE-020), from a real WebView and back into it. Who is asked and when: `PageAsksTests`. */
class WebViewAsksTests {
    private suspend fun Stage.there(told: Told, address: String, title: String) = page(told).also {
        it.load(address)
        until("$title is there: ${told.now}") { told.now.run { this.title == title && !isLoading } }
    }

    @Test fun aDialogBringsItsAnswerToThePage() = onStage {
        val ask = "const said = [alert('Hi'), confirm('Sure?'), confirm('Really?'), prompt('Name?', 'x'), prompt('Again?'), prompt('More?')]; document.title = JSON.stringify(said)"
        TestSite { if (it == "/frame") "<title>frame</title><iframe srcdoc=\"<script>alert('In a frame')</script>\"></iframe>" else "<script>$ask</script>" }.use { site ->
            val told = Told()
            told.answer = { question ->
                when (question) {
                    is PageQuestion.Confirms -> question.text == "Sure?"
                    is PageQuestion.WantsText -> if (question.text == "Name?") "Heron" else if (question.text == "Again?") "" else null
                    else -> question.unasked
                }
            }
            val here = "http://localhost:${site.port}"
            val page = there(told, "$here/", """[null,true,false,"Heron","",null]""")
            assertEquals(listOf("$here says Hi", "$here asks Sure?", "$here asks Really?", "$here wants Name?, x", "$here wants Again?, ", "$here wants More?, "), told.asked)
            told.asked.clear()
            page.load("$here/frame")
            until("the frame has spoken") { told.asked.isNotEmpty() }
            assertEquals("a frame without a site has none to name", listOf("null says In a frame"), told.asked)
            end(page)
        }
    }

    @Test fun aPageThatWaitsForItsAnswerCanBeClosed() = onStage {
        TestSite { "<title>${it.drop(1)}</title>" + if (it == "/waits") "<script>alert('Hi')</script>" else "" }.use { site ->
            val told = Told().apply { holds = true }
            val page = page(told)
            page.load("http://localhost:${site.port}/waits")
            until("the page asks") { told.held != null }
            end(page)
            // As the pool does it: the answer comes with the end.
            told.held!!(Unit)
            // The process is shared, and that page stood still in it.
            end(there(Told(), "http://localhost:${site.port}/next", "next"))
        }
    }

    /** As on the iPhone. WebView would ask in its own words. */
    @Test fun aPageThatWantsToBeKeptIsLeft() = onStage {
        TestSite { path ->
            "<title>${path.drop(1)}</title><meta name=viewport content='width=device-width'>" + if (path == "/form") "<body style='height:100vh'><script>onbeforeunload = e => e.preventDefault()</script>" else "<p>A page."
        }.use { site ->
            val told = Told()
            val page = there(told, "http://localhost:${site.port}/first", "first")
            suspend fun leavesTheForm(title: String, act: WebViewPage.() -> Unit) {
                until("the form is there") { told.now.run { this.title == "form" && !isLoading } }
                told.moves.clear()
                page.touch()
                until("it was touched") { "tap" in told.moves }
                page.act()
                until("$title is there") { told.now.run { this.title == title && !isLoading } }
            }
            page.load("http://localhost:${site.port}/form")
            leavesTheForm("next") { load("http://localhost:${site.port}/next") }
            page.goBack()
            leavesTheForm("first") { goBack() }
            assertEquals(emptyList<String>(), told.asked)
            end(page)
        }
    }

    // --- Signing in ---

    private fun wants(what: String = "Basic realm=\"Herons\"") = "HTTP/1.1 401 Who\r\nWWW-Authenticate: $what\r\nContent-Type: text/html\r\nContent-Length: 20\r\nConnection: close\r\n\r\n<title>401</title>.."
    private val right = "Basic " + Base64.getEncoder().encodeToString("me:word".toByteArray())

    @Test fun aServerThatWantsAName() = onStage {
        lateinit var site: TestSite
        site = TestSite(answer = { if (it.startsWith("/in") && site.header(it, "Authorization") != right) wants() else null }) { path ->
            "<title>${path.drop(1)}</title>" + if (path == "/picture") "<img src=/in.svg onerror=\"document.title = 'no picture'\" onload=\"document.title = 'picture'\">" else "<p>In."
        }
        site.use {
            val told = Told()
            val here = "http://localhost:${site.port}"
            val page = there(told, "$here/in", "401")
            assertEquals("a no shows the server's own page", listOf("localhost: who? in clear"), told.asked)
            assertEquals("$here/in", told.now.address)
            page.load("$here/picture")
            until("the picture did not come") { told.now.title == "no picture" }
            assertEquals("a part of a page asks too", 2, told.asked.size)
            told.asked.clear()
            var tries = 0
            told.answer = { PageQuestion.Credentials("me", if (tries++ == 0) "wrong" else "word") }
            page.load("$here/in")
            until("in: ${told.now}") { told.now.run { title == "in" && !isLoading } }
            assertEquals(listOf("localhost: who? in clear", "localhost: who? in clear again"), told.asked)
            page.load("$here/in2")
            until("in again") { told.now.run { title == "in2" && !isLoading } }
            assertEquals("the engine keeps what was right", 2, told.asked.size)
            end(page)
        }
    }

    /** The try over https is over as soon as the server asks: the page may not come in the clear while the person types. */
    @Test fun aSignInOverHttpsHasTime() {
        lateinit var secure: TestSite
        secure = TestSite(isSecure = true, answer = { if (secure.header(it, "Authorization") != right) wants() else null }) { "<title>${it.drop(1)}, secure</title>" }
        TestSite { "<title>${it.drop(1)}, plain</title>" }.use { plain ->
            secure.use {
                onStage(secure = { it.replace("http://localhost:${plain.port}", "https://localhost:${secure.port}") }) {
                    val told = Told().apply { holds = true }
                    val page = page(told)
                    page.load("http://localhost:${plain.port}/mail")
                    until("the server asks") { told.held != null }
                    assertEquals(listOf("localhost: who?"), told.asked)
                    // Longer than the try lasts.
                    repeat(5) { still() }
                    assertTrue("it waits", told.now.isLoading)
                    told.held!!(PageQuestion.Credentials("me", "word"))
                    until("in: ${told.now}") { told.now.run { title == "mail, secure" && !isLoading } }
                    assertEquals(0, plain.count("/mail"))
                    end(page)
                }
            }
        }
    }
}

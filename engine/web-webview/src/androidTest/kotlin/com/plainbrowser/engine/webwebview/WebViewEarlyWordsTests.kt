package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the engine tells of a load before it tells of its start, in a real WebView. It is a race, so each way is gone many times, and the line says how often it was lost. */
class WebViewEarlyWordsTests {
    private companion object { const val TIMES = 20 }

    private enum class By { App, Page }

    private suspend fun WebViewPage.goes(address: String, by: By) {
        if (by == By.App) return load(address)
        val _ = scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, "setTimeout(() => { location.href = '$address' }); 0", 5.seconds)
    }

    private suspend fun Told.isAt(title: String) = until("$title is there: $now") { now.run { this.title == title && !isLoading } }

    private fun judge(what: String, lost: List<String>) {
        InstrumentationRegistry.getInstrumentation().tell("$what: ${lost.size} of ${By.entries.size * TIMES} lost")
        assertEquals("$what: ${lost.take(4)}", 0, lost.size)
    }

    /** The way to the server that asks led through the clear, and meanwhile an older load of the secure page comes to its end. Nobody types a password without being told. */
    @Test fun aSignInBehindAnAddressInTheClearSaysSo() {
        val who = "HTTP/1.1 401 Who\r\nWWW-Authenticate: Basic realm=\"Herons\"\r\nContent-Type: text/html\r\nContent-Length: 18\r\nConnection: close\r\n\r\n<title>401</title>"
        val lost = mutableListOf<String>()
        TestSite(isSecure = true, answer = { if (it == "/private") who else null }) { "<title>${it.drop(1)}</title>" }.use { secure ->
            TestSite(onward = { if (it == "/hop") 302 to "https://localhost:${secure.port}/private" else null }) { "never" }.use { plain ->
                onStage(limit = 200.seconds) {
                    for (by in By.entries) repeat(TIMES) { round ->
                        val told = Told()
                        val page = page(told)
                        page.load("https://localhost:${secure.port}/before")
                        told.isAt("before")
                        val held = secure.held
                        page.goes("https://localhost:${secure.port}/hold", by)
                        until("the older load is on its way") { secure.held == held + 1 }
                        page.goes("http://localhost:${plain.port}/hop", by)
                        until("the server asks: ${told.now}") { told.asked.isNotEmpty() }
                        if (told.asked != listOf("localhost: who? in clear")) lost += "$by $round ${told.asked}"
                        secure.letGo()
                        end(page)
                    }
                }
            }
        }
        judge("sign-in", lost)
    }

    /** A redirect from one secure address to another, whose certificate is wrong. */
    @Test fun aWrongCertificateBehindARedirectIsTold() {
        val lost = mutableListOf<String>()
        TestSite(isSecure = true, certificate = { "stranger" }) { "never" }.use { stranger ->
            val bad = "https://localhost:${stranger.port}/bad"
            TestSite(isSecure = true, onward = { if (it == "/onward") 302 to bad else null }) { "<title>${it.drop(1)}</title>" }.use { good ->
                onStage(limit = 200.seconds) {
                    for (by in By.entries) repeat(TIMES) { round ->
                        val told = Told()
                        val page = page(told)
                        page.load("https://localhost:${good.port}/before")
                        told.isAt("before")
                        val began = told.states.size
                        page.goes("https://localhost:${good.port}/onward", by)
                        until("it has set out") { told.states.drop(began).any { it.isLoading } }
                        until("it has an end") { !told.now.isLoading }
                        // Whatever is told of it is told by now.
                        still()
                        val failure = told.now.failure
                        if (failure?.reason != LoadFailure.NotPrivate || failure.address != bad) lost += "$by $round $failure"
                        end(page)
                    }
                    assertEquals("nobody was asked for a page", 0, stranger.count("/bad"))
                }
            }
        }
        judge("certificate", lost)
    }
}

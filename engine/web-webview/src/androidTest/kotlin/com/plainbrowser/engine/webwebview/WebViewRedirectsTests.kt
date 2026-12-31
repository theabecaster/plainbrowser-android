package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which redirects belong to the link that was tapped (docs/plan/02, WE-041), from a real WebView. What is made of them: `PageExitsTests`. */
class WebViewRedirectsTests {
    private fun site() = TestSite(
        onward = { when (it) { "/one" -> 302 to "/two"; "/two" -> 302 to "/end"; "/send" -> 302 to "/sent"; else -> null } },
        answer = { if (it == "/nothing") "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n" else null },
    ) { path ->
        "<title>${path.drop(1)}</title><meta name=viewport content='width=device-width'><form method=post action=/send></form><a style='position:fixed;inset:0' href='/${if (path == "/empty") "nothing" else if (path == "/slow") "hold" else "one"}'>link</a>"
    }

    private suspend fun WebViewPage.sends() { val _ = scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, "document.forms[0].submit()", 5.seconds) }

    /** @param ends the title of the page at the end of it */
    private fun offered(start: String, ends: String, takes: (String) -> Boolean = { false }, rules: PageRules = PageRules.None, act: suspend Stage.(TestSite, Told, WebViewPage) -> Unit): List<String> {
        val told = Told()
        onStage(rules = rules) {
            site().use { site ->
                val here = "http://localhost:${site.port}"
                told.takes = { takes(it.removePrefix(here)) }
                val page = page(told)
                page.load("$here/$start")
                until("$start is there: ${told.now}") { told.now.run { title == start && !isLoading } }
                act(site, told, page)
                until("$ends is there: ${told.now}, ${told.offered}") { told.now.run { title == ends && !isLoading } }
                told.offered.replaceAll { it.removePrefix(here) }
                InstrumentationRegistry.getInstrumentation().tell("$start: ${told.offered}")
                end(page)
            }
        }
        return told.offered
    }

    private val chain = listOf("/one, a link", "/two, sent on", "/end, sent on")

    @Test fun aTappedLinkLeadsOn() = assertEquals(chain, offered("start", "end") { _, _, page -> page.touch() })

    @Test fun soDoesALoadOfTheApp() = assertEquals(chain.drop(1), offered("start", "end") { site, _, page -> page.load("http://localhost:${site.port}/one") })

    /** The link had an answer without a page, and then the page there sends a form. */
    @Test fun aFormAfterALinkThatBroughtNothingIsAnotherLoad() = assertEquals(listOf("/nothing, a link", "/sent, of another load"), offered("empty", "sent") { site, told, page ->
        page.touch()
        until("the link came to nothing: ${told.now}") { site.count("/nothing") == 1 && !told.now.isLoading }
        still()
        page.sends()
    })

    @Test fun aFormInThePlaceOfALinkIsAnotherLoad() = assertEquals(listOf("/hold, a link", "/sent, of another load"), offered("slow", "sent") { site, _, page ->
        page.touch()
        until("the link is on its way") { site.held == 1 }
        page.sends()
        site.letGo()
    })

    @Test fun whatARuleRefusesIsOver() {
        val rules = object : PageRules {
            override val hasAny = true
            override fun stops(address: String) = address.endsWith("/one")
        }
        assertEquals(listOf("/one, a link", "/sent, of another load"), offered("start", "sent", rules = rules) { site, told, page ->
            page.touch()
            until("the link is refused") { told.refused.size == 1 }
            assertEquals("nobody asks for it", 0, site.count("/one"))
            page.sends()
        })
    }

    /** The page stays, and what it does next has nothing to do with the link. */
    @Test fun whatAnAppHasTakenIsOver() {
        for ((taken, before) in listOf("/one" to chain.take(1), "/two" to chain.take(2))) {
            assertEquals(before + "/sent, of another load", offered("start", "sent", takes = { it == taken }) { site, told, page ->
                page.touch()
                until("$taken is offered: ${told.offered}") { told.offered.size == before.size }
                still()
                assertEquals("nobody asks for it", 0, site.count(taken))
                assertEquals("start", told.now.title)
                page.sends()
            })
        }
    }
}

package com.plainbrowser.engine.webwebview

import android.os.Bundle
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What `FixedChoices.popupsLeadAnywhere` rests on, for each new WebView: a page that comes from an empty one is another site's wish for its server, and the empty one is
 * nowhere to be seen. The rules: `HeldPopupsTests`, from the page to the tab: `PageHeldWindowsTests`.
 */
class WebViewHeldPopupsTests {
    private fun page(title: String, body: String = "<p>A page.") = "<title>$title</title><meta name=viewport content='width=device-width'>$body"
    private fun answer(status: String, vararg heads: String, body: String = "") =
        "HTTP/1.1 $status\r\nContent-Type: text/html\r\n${heads.joinToString("") { "$it\r\n" }}Content-Length: ${body.length}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n$body"

    private fun site() = TestSite(
        onward = { path -> if (path == "/leaves") 302 to "mailto:heron@example.com" else null },
        answer = { path ->
            when (path) {
                "/set" -> answer("200 OK", "Set-Cookie: strict=1; SameSite=Strict", "Set-Cookie: lax=1; SameSite=Lax", "Set-Cookie: none=1; SameSite=None; Secure", body = page("set"))
                "/nothing" -> answer("204 No Content")
                else -> null
            }
        },
    ) { path ->
        val opens = "<script>onload = () => window.open('/wanted?' + document.title)</script>"
        when (path.substringBefore('?')) {
            "/top" -> page("top", "<iframe src='${path.substringAfter('?')}/frame?http://localhost:${path.substringAfterLast(':')}'></iframe>$opens")
            "/frame" -> page("frame", "<iframe src='${path.substringAfter('?')}/inner'></iframe>$opens")
            "/inner" -> page("inner", opens)
            "/child" -> page("child", "<script>document.title = 'child of ' + (opener ? 'somebody' : 'nobody') + ' from [' + document.referrer + ']'</script>")
            else -> page(path.drop(1))
        }
    }

    private val TestSite.near get() = "http://localhost:$port"
    private val TestSite.far get() = "http://127.0.0.1:$port"

    private suspend fun Told.comes(title: String) = try {
        until("") { now.title == title && !now.isLoading }
    } catch (_: AssertionError) {
        throw AssertionError("never '$title': $states")
    }

    /** From the first word on it says where it goes, and nothing else. */
    private fun Told.saysOnly(vararg addresses: String) = assertEquals("$states", addresses.toSet(), states.map { it.address }.toSet())

    @Test fun eachFrameTellsWhatWasRefused() = onStage {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.load("${site.near}/top?${site.far}")
            until("all three are told: ${told.popups}") { told.popups.size == 3 }
            assertEquals(
                listOf("${site.near} true ${site.near}/wanted?top", "${site.far} false ${site.far}/wanted?frame", "${site.near} false ${site.near}/wanted?inner").sorted(),
                told.popups.map { (document, popup) -> "${document.origin} ${document.isMainFrame} ${popup.url}" }.sorted(),
            )
            assertEquals("no window came", emptyList<String>(), told.moves)
            end(page)
        }
    }

    @Test fun fromNobodyItIsAnotherSitesWish() = onStage {
        site().use { site ->
            val keeper = Told()
            val first = page(keeper)
            first.load("${site.far}/set")
            keeper.comes("set")
            for ((way, wish) in listOf("asked" to "GET [strict=1; lax=1; none=1] [] none ?1", "nobody" to "GET [lax=1; none=1] [] cross-site ")) {
                val told = Told()
                val page = page(told)
                val path = "/child?$way"
                if (way == "asked") page.load(site.far + path) else page.loadFromNobody(site.far + path)
                told.comes("child of nobody from []")
                assertEquals(way, wish, "${site.last(path)} ${site.header(path, "Sec-Fetch-Site")} ${site.header(path, "Sec-Fetch-User")}")
                assertEquals(way, "", site.header(path, "Referer"))
                assertEquals(way, 1, site.count(path))
                told.saysOnly(site.far + path)
                assertEquals(way, listOf("${site.far}$path [child of nobody from []]"), told.visits)
                end(page)
            }
            end(first)
        }
    }

    @Test fun backNeverLeadsToTheEmptyPage() = onStage {
        site().use { site ->
            val told = Told()
            val page = page(told)
            val address = "${site.far}/child?back"
            page.loadFromNobody(address)
            told.comes("child of nobody from []")
            assertFalse(told.now.canGoBack)
            assertEquals(0, page.historySteps(forward = false, limit = 9).size)
            page.load("${site.far}/next")
            told.comes("next")
            page.goBack()
            told.comes("child of nobody from []")
            assertFalse(told.now.canGoBack)
            val _ = page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "history.back()", 5.seconds)
            still()
            assertEquals(address, told.now.address)
            assertTrue("${told.states}", told.states.none { it.address == null || it.address == "about:blank" })

            // As after the end of the process, by the list that the engine itself would keep.
            val kept = Bundle()
            assertEquals("the page and the next one", 2, (page.view as WebView).saveState(kept)?.size)
            end(page)
            val again = Told()
            val next = page(again)
            val list = (next.view as WebView).restoreState(kept)!!
            assertEquals(listOf(address, "${site.far}/next"), List(list.size) { list.getItemAtIndex(it).url })
            until("it is there again: ${again.now}") { (next.view as WebView).run { url == address && progress == 100 } }
            assertFalse((next.view as WebView).canGoBack())
            end(next)
        }
    }

    @Test fun overHttpsFirstAndInTheClearIfThatFails() {
        TestSite(isSecure = true) { page("secure") }.use { secure ->
            site().use { site ->
                for ((host, title) in listOf("localhost" to "secure", "127.0.0.1" to "child of nobody from []")) onStage(secure = { if ("/child" in it) "https://$host:${secure.port}/child" else null }) {
                    val told = Told()
                    val page = page(told)
                    val address = "${site.far}/child?$host"
                    page.loadFromNobody(address)
                    told.comes(title)
                    if (title == "secure") {
                        told.saysOnly(address, "https://localhost:${secure.port}/child")
                        assertEquals("cross-site", secure.header("/child", "Sec-Fetch-Site"))
                        assertEquals("nothing went in the clear", 0, site.count("/child?$host"))
                    } else {
                        told.saysOnly(address)
                        assertEquals("cross-site", site.header("/child?$host", "Sec-Fetch-Site"))
                    }
                    assertFalse(told.now.canGoBack)
                    end(page)
                }
            }
        }
    }

    @Test fun whenNothingComesOrThePersonWantsSomethingElse() = onStage {
        site().use { site ->
            for (path in listOf("/nothing", "/leaves")) {
                val told = Told()
                val page = page(told)
                page.loadFromNobody(site.far + path)
                until("$path was asked for") { site.count(path) > 0 }
                until("$path ends: ${told.states}") { told.now.run { address == null && !isLoading } }
                if (path == "/leaves") assertEquals(listOf("mailto:heron@example.com"), told.moves)
                InstrumentationRegistry.getInstrumentation().tell("$path: ${told.states.map { "${it.address}${if (it.isLoading) " loading" else ""}" }}")
                end(page)
            }
            val told = Told()
            val page = page(told)
            page.loadFromNobody("${site.far}/child?left")
            page.load("${site.near}/own")
            told.comes("own")
            still()
            assertEquals("${site.near}/own", told.now.address)
            assertEquals("the person's own", "none", site.header("/own", "Sec-Fetch-Site"))
            assertFalse(told.now.canGoBack)
            end(page)
        }
    }
}

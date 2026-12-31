package com.plainbrowser.engine.webwebview

import android.view.InputDevice
import android.view.KeyEvent
import com.plainbrowser.engine.web.scripts.ScriptWorld
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Links that no page can open (docs/plan/02, WE-016): what a real WebView tells of them, and that its page stays. What becomes of them: `PageExitsTests`. */
class WebViewExitsTests {
    private fun link(address: String) = "<a href=\"$address\" style='position:fixed;inset:0'>Go</a>"

    private fun site() = TestSite(onward = { path -> if (path == "/away") 302 to INTENT else null }) { path ->
        val head = "<title>${path.drop(1)}</title><meta name=viewport content='width=device-width'>"
        when (path) {
            "/mail" -> head + link(MAIL)
            "/intent" -> head + link(INTENT)
            "/redirect" -> head + link("/away")
            "/web" -> head + link("/plain")
            "/script" -> "$head<script>onload = () => { location.href = '$APP' }</script>"
            "/riding" -> head + "<body style='height:100vh' onclick=\"location.href = '$APP'\">"
            "/frame" -> "$head<iframe src=/mail style='position:fixed;inset:0;width:100%;height:100%;border:0'></iframe>"
            "/framescript" -> "$head<iframe src=/script></iframe>"
            else -> "$head<p>A page."
        }
    }

    private suspend fun Stage.at(title: String, site: TestSite, act: suspend (WebViewPage, Told) -> Unit) {
        val told = Told()
        val page = page(told)
        page.load("http://localhost:${site.port}/$title")
        until("$title is there") { told.now.run { this.title == title && !isLoading } }
        act(page, told)
        still()
        assertEquals("the page stays", title, told.now.title)
        assertFalse("nothing loads", told.now.isLoading)
        end(page)
    }

    @Test fun aTapOnALink() = onStage {
        site().use { site ->
            for ((title, address) in listOf("mail" to MAIL, "intent" to INTENT, "redirect" to INTENT, "riding" to APP)) at(title, site) { page, told ->
                page.touch()
                until("$title: the link is told") { told.moves.any { it.startsWith(address.take(6)) } }
                // The engine writes an address its own way, and says no gesture of a hop.
                assertEquals(title, "tap", told.moves.first())
                assertEquals(title, listOf(address), told.moves.filter { it != "tap" && it != "link" }.map { it.removeSuffix(", touched") })
                if (title != "redirect") assertEquals(title, "$address, touched", told.moves.last())
            }
            assertEquals("the hop itself was asked for once", 1, site.count("/away"))
        }
    }

    @Test fun aScriptWithoutATouch() = onStage {
        site().use { site -> at("script", site) { _, told -> until("the link is told") { told.moves == listOf(APP) } } }
    }

    @Test fun aFrame() = onStage {
        site().use { site ->
            at("frame", site) { page, told ->
                page.touch()
                until("the link is told") { told.moves == listOf("tap", "$MAIL, touched, in a frame") }
            }
            at("framescript", site) { _, told -> until("the link is told") { told.moves == listOf("$APP, in a frame") } }
        }
    }

    @Test fun aKeyIsAsGoodAsAFinger() = onStage {
        site().use { site ->
            at("mail", site) { page, told ->
                page.takeKeys()
                until("the page has the keys") { page.holdsKeys }
                page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "document.querySelector('a').focus(); 0", 5.seconds)
                for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) page.view.dispatchKeyEvent(KeyEvent(0, 0, action, KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, 0, InputDevice.SOURCE_KEYBOARD))
                until("the link is told") { told.moves == listOf("tap", "$MAIL, touched") }
            }
        }
    }

    @Test fun aLinkToAnotherPageIsGoingOn() = onStage {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.load("http://localhost:${site.port}/web")
            until("the page is there") { told.now.run { title == "web" && !isLoading } }
            page.touch()
            until("the next page is there") { told.now.run { title == "plain" && !isLoading } }
            assertEquals(listOf("tap", "link"), told.moves)
            end(page)
        }
    }

    /** A new tab that a link opened, and the server sends on to an app: no page comes, and nothing hangs. */
    @Test fun aFirstLoadThatLeadsAway() = onStage {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.load("http://localhost:${site.port}/away")
            until("the link is told") { told.moves == listOf(INTENT) }
            until("nothing loads any more") { !told.now.isLoading }
            assertEquals(null, told.now.address)
            end(page)
        }
    }

    private companion object {
        const val MAIL = "mailto:heron@example.com"
        const val APP = "market://details?id=a.b"
        const val INTENT = "intent://scan/#Intent;scheme=zxing;package=a.b;end"
    }
}

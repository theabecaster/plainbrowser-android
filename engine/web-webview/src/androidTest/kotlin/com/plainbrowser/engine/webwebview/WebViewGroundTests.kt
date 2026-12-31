package com.plainbrowser.engine.webwebview

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colour under the page that a tab tells, with a real WebView: held against what is drawn, so that Chromium says what is right. */
class WebViewGroundTests {
    private val sites = mapOf(
        "nothing" to page(""),
        "body" to page("body { background: #111827 }"),
        "body on root" to page("html { background: #fff } body { background: #0a141e; margin: 0; min-height: 100vh }"),
        "root" to page("html { background: rgb(4 5 6) }"),
        "half clear" to page("body { background: rgb(0 0 0 / 50%) }"),
        "half clear on root" to page("html { background: #203040 } body { background: rgb(255 255 255 / 20%); margin: 0; min-height: 100vh }"),
        "oklch" to page("body { background: oklch(0.21 0.034 264.665) }"),
        "p3" to page("body { background: color(display-p3 0.2 0.4 0.6) }"),
        "dark scheme" to page(":root { color-scheme: dark }"),
        "dark by its head" to page("", "<meta name=color-scheme content=dark>"),
        "light scheme" to page(":root { color-scheme: only light }"),
        "classes" to page("body { background: #fff } html.dark body { background: #000 } body.slow { transition: background-color .6s linear }"),
        "frame" to "<style>body { background: #102030 }</style><iframe src='/body'></iframe>",
    )

    private fun page(style: String, head: String = "") = "<!doctype html>$head<style>$style</style><p>x"

    private class Tab(private val stage: Stage) {
        val told = Told()
        val page = stage.page(told)

        suspend fun load(address: String) {
            page.load(address)
            until("$address tells its ground, and not ${told.now}") { told.now.address == address && !told.now.isOnItsWay && told.now.ground != null }
        }

        suspend fun does(script: String, world: ScriptWorld = ScriptWorld.PAGE): ScriptAnswer {
            until("the page takes scripts") { page.scripts.mainFrame != null }
            return page.scripts.evaluate(page.scripts.mainFrame!!, world, script, 5.seconds)
        }

        suspend fun turns(color: Int) = until("the ground is ${color.hex()}, and not ${told.now.ground?.hex()}") { told.now.ground == color }

        /** What stands on the screen near the lower edge of the page, where no text is. */
        suspend fun drawn(): Int {
            suspendCancellableCoroutine { on -> page.whenDrawn { on.resume(Unit) } }
            val at = IntArray(2).also(page.view::getLocationInWindow)
            val (x, y) = at[0] + page.view.width / 2 to at[1] + page.view.height * 3 / 4
            val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            val result = suspendCancellableCoroutine { on ->
                PixelCopy.request((stage.ground.windowContext as Activity).window, Rect(x, y, x + 1, y + 1), picture, { on.resume(it) }, Handler(Looper.getMainLooper()))
            }
            assertEquals("the screen can be read", PixelCopy.SUCCESS, result)
            return picture.getPixel(0, 0)
        }

        fun end() = stage.end(page)
    }

    private fun with(act: suspend Stage.(TestSite) -> Unit) = TestSite { path -> sites[path.drop(1).replace("%20", " ")] }.use { site -> onStage { act(site) } }
    private fun TestSite.at(name: String) = "http://localhost:$port/${name.replace(" ", "%20")}"

    @Test fun whatIsToldIsWhatIsDrawn() = with { site ->
        val tab = Tab(this)
        for (name in sites.keys - "frame") {
            tab.load(site.at(name))
            // The picture of the page before may stand for a frame more.
            var drawn = 0
            fun isSo() = tab.told.now.ground!!.let { told -> listOf(Color::red, Color::green, Color::blue).all { part -> abs(part(told) - part(drawn)) <= 2 } }
            repeat(20) { if (it == 0 || !isSo()) { if (it > 0) still(); drawn = tab.drawn() } }
            assertTrue("$name: told ${tab.told.now.ground?.hex()}, drawn ${drawn.hex()}", isSo())
        }
        tab.end()
    }

    @Test fun aPageOnItsWayHasNone() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("body"))
        assertEquals(0xFF111827.toInt(), tab.told.now.ground)
        val before = tab.told.states.size
        tab.load(site.at("root"))
        val since = tab.told.states.drop(before)
        assertTrue("the new one was on its way", since.any { it.isOnItsWay })
        assertEquals("on its way", setOf(null), since.filter { it.isOnItsWay }.map { it.ground }.toSet())
        assertEquals("and then only its own", setOf(null, 0xFF040506.toInt()), since.filter { !it.isOnItsWay }.map { it.ground }.toSet() + null)
        tab.end()
    }

    @Test fun itFollowsThePage() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("classes"))
        tab.turns(Color.WHITE)
        tab.does("document.documentElement.className = 'dark'")
        tab.turns(Color.BLACK)
        tab.does("document.documentElement.setAttribute('style', 'color-scheme: light'); document.documentElement.className = ''")
        tab.turns(Color.WHITE)
        // The end of a transition brings no change of the page: without its own look the value stays one on the way.
        tab.does("document.body.className = 'slow'; document.body.offsetTop; document.documentElement.className = 'dark'")
        tab.turns(Color.BLACK)
        tab.does("const next = document.createElement('body'); next.style.background = '#010203'; document.body = next")
        tab.turns(0xFF010203.toInt())
        tab.does("document.body.style.background = '#030201'")
        tab.turns(0xFF030201.toInt())
        tab.does("history.pushState(1, '', '/inside')")
        until("the address follows") { tab.told.now.address == site.at("inside") }
        assertEquals("a step inside the page keeps it", 0xFF030201.toInt(), tab.told.now.ground)
        tab.end()
    }

    @Test fun onePageCannotFloodTheApp() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("classes"))
        val before = tab.told.states.size
        tab.does("""{
            let at = 0;
            const step = () => {
              document.body.style.background = at < 150 ? 'rgb(' + at % 256 + ', 7, 7)' : '#0c0d0e';
              if (at++ < 150) requestAnimationFrame(step); else document.title = 'over';
            };
            globalThis.began = performance.now();
            step();
        }""")
        until("the page is done") { tab.told.now.title == "over" }
        val took = ((tab.does("performance.now() - began") as ScriptAnswer.Value).json.toDouble() / 250).toInt()
        tab.turns(0xFF0C0D0E.toInt())
        val colors = tab.told.states.drop(before).map { it.ground }.zipWithNext().count { (one, next) -> one != next }
        assertTrue("$colors colours in $took quarters of a second", colors in 2..took + 3)
        tab.end()
    }

    @Test fun onlyOurWorldAndOnlyThePageItselfSaySo() = with { site ->
        val tab = Tab(this)
        tab.load(site.at("frame"))
        until("the frame is there") { tab.page.scripts.documents.size == 2 }
        val forged = "globalThis.webkit?.messageHandlers.plainGround.postMessage('#ff0000')"
        tab.does(forged)
        val frame = tab.page.scripts.documents.single { !it.isMainFrame }
        tab.page.scripts.evaluate(frame, ScriptWorld.ENGINE, forged, 5.seconds)
        still()
        assertEquals(0xFF102030.toInt(), tab.told.now.ground)
        tab.does("webkit.messageHandlers.plainGround.postMessage('red')", ScriptWorld.ENGINE)
        until("what is no colour is none") { tab.told.now.ground == null }
        assertNull(tab.told.now.ground)
        tab.end()
    }

    private companion object { fun Int.hex() = "#%08x".format(java.util.Locale.ROOT, this) }
}

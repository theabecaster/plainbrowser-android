package com.plainbrowser.engine.webwebview

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.scripts.ScriptWorld
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What sites take Plain for (docs/plan/02, WE-007), with a real WebView. The text itself: `PageAgentTests`. */
class WebViewAgentTests {
    private val major = Regex("""Chrome/(\d+)""").find(WebSettings.getDefaultUserAgent(InstrumentationRegistry.getInstrumentation().targetContext))!!.groupValues[1]
    private val agent = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"

    private class Tab(private val stage: Stage) {
        val told = Told()
        val page = stage.page(told)

        suspend fun load(address: String) {
            page.load(address)
            until("$address is there, and not ${told.now}") { told.now.run { this.address == address && !isLoading && !isOnItsWay } }
        }

        private var asked = 0

        suspend fun says(script: String): String {
            val mark = "says ${++asked}: "
            until("the page takes scripts") { page.scripts.mainFrame != null }
            page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "Promise.resolve($script).then((said) => { document.title = '$mark' + said; })", 5.seconds)
            until("the page says it, and not ${told.now}") { told.now.title.startsWith(mark) }
            return told.now.title.removePrefix(mark)
        }

        fun end() = stage.end(page)
    }

    private fun TestSite.at(path: String) = "http://localhost:$port/$path"

    @Test fun everyRequestOfAPageAndThePageItselfSayTheSame() = TestSite { path -> if (path == "/a") "<title>a</title><iframe src=/frame></iframe><script src=/some.js></script>" else "<p>$path" }.use { site ->
        onStage {
            val tab = Tab(this)
            tab.load(site.at("a"))
            for (path in listOf("/a", "/frame", "/some.js")) {
                assertEquals("asked once: $path", 1, site.count(path))
                assertEquals(path, agent, site.header(path, "User-Agent"))
                val brands = site.header(path, "Sec-CH-UA")
                assertTrue("$path: $brands", "\"Chromium\";v=\"$major\"" in brands && "WebView" !in brands)
                assertEquals(path, "?1", site.header(path, "Sec-CH-UA-Mobile"))
            }
            assertEquals(agent, tab.says("navigator.userAgent"))
            val all = tab.says("navigator.userAgentData.getHighEntropyValues(['fullVersionList', 'platformVersion', 'model']).then(JSON.stringify)")
            assertTrue(all, "\"brand\":\"Chromium\",\"version\":\"$major." in all)
            assertFalse(all, "WebView" in all)
            tab.end()
        }
    }

    /** Another agent would throw away every page that is kept for Back (docs/decisions.md). */
    @Test fun backStaysInstant() = TestSite { path -> "<title>${path.drop(1)}</title><script>onpageshow = (e) => { window.isKept = e.persisted; }</script>" }.use { site ->
        onStage {
            val tab = Tab(this)
            for (name in listOf("a", "b", "c")) tab.load(site.at(name))
            for (name in listOf("b", "a")) {
                tab.page.goBack()
                until("$name is back, and not ${tab.told.now}") { tab.told.now.run { address == site.at(name) && !isLoading } }
                assertEquals("$name was kept", "true", tab.says("window.isKept"))
                assertEquals(agent, (tab.page.view as WebView).settings.userAgentString)
            }
            tab.end()
        }
    }
}

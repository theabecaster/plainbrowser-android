package com.plainbrowser.engine.webwebview

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.PixelCopy
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageAppearance.Dark
import com.plainbrowser.core.browsercore.PageAppearance.Light
import com.plainbrowser.core.browsercore.PageAppearanceChoices
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Page appearance in a real WebView, on the iPhone's four fixtures: what is judged, what is drawn, and when. The sites have names, and a proxy leads each to the test's own
 * server: an address rule names a host, and no port.
 */
class WebViewShadesTests {
    private val phone get() = InstrumentationRegistry.getInstrumentation()
    private var choices = PageAppearanceChoices()
    private var privately = PageAppearanceChoices()

    private val own = mapOf(
        "live" to """<!doctype html><style>body { background: #fff; height: 5000px } @media (prefers-color-scheme: dark) { body { background: #000 } }</style>
            <input id=field><script>token = Math.random(); first = matchMedia('(prefers-color-scheme: dark)').matches; heard = []; matchMedia('(prefers-color-scheme: dark)').addEventListener('change', (e) => heard.push(e.matches));</script>""",
        "late" to "<!doctype html><style>body { background: #fff }</style><p>words<img src='/late.svg'>",
        "frames" to "<!doctype html><style>body { background: #fff }</style><p>words<iframe src='/article?own'></iframe><iframe src='http://other.example/article?foreign'></iframe>",
        "opens" to "<!doctype html><meta name=viewport content='width=device-width'><body style='height:100vh' onclick=\"heard = []; w = window.open(''); w.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', (e) => heard.push(e.matches))\">",
        "named" to "<!doctype html><style>body { background: #fff }</style><p>words<div id=__plainDarkPages></div>",
        "grey" to "<!doctype html><style>body { background: #444 }</style><p>words",
        "red" to "<!doctype html><style>body { background: #fcc } @media (prefers-color-scheme: dark) { body { background: #400 } }</style><p>words",
        "blue" to "<!doctype html><style>body { background: #ccf } @media (prefers-color-scheme: dark) { body { background: #004 } }</style><p>words",
        "outside" to "<!doctype html><style>body { background: #fff }</style><p>words<iframe src='http://heron.example/article?chosen'></iframe>",
    )

    private fun answer(address: String): String? {
        val name = address.substringAfterLast('/').substringBefore('?')
        return own[name] ?: if (name in FIXTURES) WebViewContractTests.asset("dark-pages/$name.html") else null
    }

    private inner class Tab(private val stage: Stage, private val isNight: Boolean, isPrivate: Boolean = false) {
        val told = Told()
        val page = stage.factory.view(told, stage.factory.testProfile(), isPrivate).also {
            val parent = Window(stage.ground, isNight)
            it.hostIn(parent)
            parent.add(it, 0, below = false)
        }

        suspend fun load(address: String) {
            page.load(address)
            isAt(address)
        }

        suspend fun isAt(address: String) = until("$address is there, and not ${told.now}") { told.now.address == address && !told.now.isLoading && page.scripts.mainFrame != null }
        suspend fun isJudged(state: DarkPagesPage, toward: PageAppearance) =
            until("${told.now.address} is $state toward $toward, and not ${told.now.shade}") { told.now.shade.run { document != null && page == state && (this.toward == toward || state == DarkPagesPage.None) } }

        suspend fun asks(script: String, of: FrameDocument? = page.scripts.mainFrame, world: ScriptWorld = ScriptWorld.PAGE) =
            (page.scripts.evaluate(of!!, world, script, 5.seconds) as? ScriptAnswer.Value)?.json ?: "no answer"

        suspend fun chooses(vararg sites: Pair<String, PageAppearance>): Boolean {
            choices = PageAppearanceChoices(null, mapOf(*sites))
            return suspendCancellableCoroutine { on -> page.appearancesChanged { on.resume(it) } }
        }

        suspend fun whenDrawn() = suspendCancellableCoroutine { on -> page.whenDrawn { on.resume(Unit) } }

        /** What stands on the screen near the lower edge of the page. */
        suspend fun pixel(): Int {
            val at = IntArray(2).also(page.view::getLocationInWindow)
            val (x, y) = at[0] + 3 to at[1] + page.view.height * 3 / 4
            val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            val result = suspendCancellableCoroutine { on ->
                PixelCopy.request((stage.ground.windowContext as Activity).window, Rect(x, y, x + 1, y + 1), picture, { on.resume(it) }, Handler(Looper.getMainLooper()))
            }
            assertEquals("the screen can be read", PixelCopy.SUCCESS, result)
            return picture.getPixel(0, 0)
        }

        suspend fun isDrawn(isDark: Boolean, what: String) {
            var last = 0
            repeat(40) {
                whenDrawn()
                last = pixel()
                if (Color.luminance(last) < 0.2f == isDark) return
                still()
            }
            throw AssertionError("$what: drawn ${last.hex()}, dark $isDark wanted")
        }

        /** Every picture of the screen that can be taken while [act] runs. */
        suspend fun film(act: suspend () -> Unit): List<Int> {
            val seen = mutableListOf<Int>()
            val job = stage.launch { while (true) { seen += pixel(); yield() } }
            act()
            still()
            job.cancel()
            return seen
        }

        /** Small pictures of the page while [act] runs, one after the other. Those that differ are kept as a strip, for a person to see. */
        suspend fun strip(name: String, act: suspend () -> Unit): List<Int> {
            val seen = mutableListOf<Bitmap>()
            val at = IntArray(2).also(page.view::getLocationInWindow)
            val place = Rect(at[0], at[1], at[0] + page.view.width, at[1] + page.view.height)
            val job = stage.launch {
                while (true) {
                    val picture = Bitmap.createBitmap(place.width() / 8, place.height() / 8, Bitmap.Config.ARGB_8888)
                    val result = suspendCancellableCoroutine { on ->
                        PixelCopy.request((stage.ground.windowContext as Activity).window, place, picture, { on.resume(it) }, Handler(Looper.getMainLooper()))
                    }
                    assertEquals("the screen can be read", PixelCopy.SUCCESS, result)
                    seen += picture
                    yield()
                }
            }
            act()
            still()
            job.cancel()
            val others = seen.filterIndexed { i, picture -> i == 0 || !picture.sameAs(seen[i - 1]) }
            val strip = Bitmap.createBitmap(others.sumOf { it.width + 4 }, others[0].height, Bitmap.Config.ARGB_8888)
            others.forEachIndexed { i, picture -> Canvas(strip).drawBitmap(picture, i * (picture.width + 4f), 0f, null) }
            File(phone.targetContext.getExternalFilesDir("film"), "$name.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
            phone.tell("$name: ${seen.size} pictures, ${others.size} that differ")
            return seen.map { it.getPixel(1, it.height * 3 / 4) }
        }

        fun end() = stage.end(page)
    }

    /** One in Plain's colours of the day or of the night. */
    private class Window(ground: PageParent, isNight: Boolean) : PageParent by ground {
        override val windowContext: Context = ContextThemeWrapper(ground.windowContext, android.R.style.Theme_DeviceDefault_DayNight).apply {
            applyOverrideConfiguration(Configuration().apply { uiMode = if (isNight) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO })
        }
    }

    private fun with(act: suspend Stage.(TestSite) -> Unit) = TestSite(answersLate = "http://heron.example/late.svg", lateness = 2500, onward = { if (it == "http://heron.example/on") 302 to "http://other.example/live" else null }, pages = ::answer).use { site ->
        onStage(120.seconds, appearances = { if (it) privately else choices }) {
            val proxy = ProxyController.getInstance()
            suspendCancellableCoroutine { on -> proxy.setProxyOverride(ProxyConfig.Builder().addProxyRule("127.0.0.1:${site.port}").build(), Runnable::run) { on.resume(Unit) } }
            try { act(site) } finally { suspendCancellableCoroutine { on -> proxy.clearProxyOverride(Runnable::run) { on.resume(Unit) } } }
        }
    }

    private fun List<Int>.lightOnes() = filter { Color.luminance(it) > 0.4f }.map { it.hex() }.distinct()

    @Test fun theFixturesAreJudgedAsOnTheIPhone() = with {
        for (isNight in listOf(true, false)) {
            val tab = Tab(this, isNight)
            val toward = if (isNight) Dark else Light
            for (name in FIXTURES) {
                tab.load("http://other.example/$name")
                // What stands at the top of "apple-like" is black by design, and the script offers nothing for what is dark already.
                val couldBe = name == if (isNight) "article" else "dark-only"
                tab.isJudged(if (couldBe) DarkPagesPage.Available else DarkPagesPage.None, toward)
            }
            tab.end()
        }
    }

    @Test fun aPageWithoutAChoiceHasNothingBeforeItsEnd() = with {
        val tab = Tab(this, isNight = true)
        tab.page.load("http://heron.example/late")
        until("the document is there") { tab.told.now.run { address == "http://heron.example/late" && !isOnItsWay } && tab.page.scripts.mainFrame != null }
        assertEquals("\"undefined\"", tab.asks("typeof __plainDarkPages", world = ScriptWorld.ENGINE))
        assertTrue("it loads still", tab.told.now.isLoading)
        tab.isJudged(DarkPagesPage.Available, Dark)
        tab.end()
    }

    @Test fun aChosenSiteIsDrawnInItsColours() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark, "light.example" to Light))
        val day = Tab(this, isNight = false)
        day.load("http://heron.example/article")
        day.isJudged(DarkPagesPage.Converted, Dark)
        day.isDrawn(isDark = true, "a light page toward dark")
        assertTrue("the ground is dark: ${day.told.now.ground?.hex()}", Color.luminance(day.told.now.ground!!) < 0.1f)
        day.load("http://heron.example/apple-like")
        day.isJudged(DarkPagesPage.Converted, Dark)
        assertEquals("its black part stays as it was made", "\"rgb(0, 0, 0)\"", day.asks("getComputedStyle(document.getElementById('hero')).backgroundColor"))
        day.load("http://heron.example/own-dark")
        day.isJudged(DarkPagesPage.None, Dark)
        day.isDrawn(isDark = true, "the site's own dark design")
        assertEquals("\"rgb(27, 20, 48)\"", day.asks("getComputedStyle(document.body).backgroundColor"))
        day.load("http://other.example/article")
        day.isDrawn(isDark = false, "another site")
        day.end()
        val night = Tab(this, isNight = true)
        night.load("http://www.light.example/dark-only")
        night.isJudged(DarkPagesPage.Converted, Light)
        night.isDrawn(isDark = false, "a dark page toward light")
        night.load("http://light.example/own-dark")
        night.isDrawn(isDark = false, "the site's own light design")
        night.end()
    }

    @Test fun noLightPictureOnTheWayToADarkPage() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = true)
        tab.load("http://heron.example/own-dark")
        tab.isDrawn(isDark = true, "the first page")
        tab.page.touch()
        val there = tab.film { tab.load("http://heron.example/article"); tab.isJudged(DarkPagesPage.Converted, Dark) }
        tab.page.touch()
        val back = tab.film { tab.page.goBack(); tab.isAt("http://heron.example/own-dark") }
        val again = tab.film { tab.page.goForward(); tab.isAt("http://heron.example/article") }
        val anew = tab.film { tab.page.reload(); still(); tab.isAt("http://heron.example/article") }
        phone.tell("pictures: there ${there.size}, back ${back.size}, again ${again.size}, anew ${anew.size}")
        assertEquals("light pictures", listOf("there []", "back []", "again []", "anew []"), listOf("there ${there.lightOnes()}", "back ${back.lightOnes()}", "again ${again.lightOnes()}", "anew ${anew.lightOnes()}"))
        assertTrue("enough pictures to say so", listOf(there, back, again, anew).all { it.size >= 20 })
        tab.end()
        // A tab that wakes: a new view, which Plain covers until its page has been drawn.
        val woken = Tab(this, isNight = true)
        woken.page.load("http://heron.example/article")
        until("its document is there") { woken.told.now.run { address != null && !isOnItsWay } && woken.page.scripts.mainFrame != null }
        woken.whenDrawn()
        assertEquals("light pictures of one that wakes", emptyList<String>(), woken.film { woken.isAt("http://heron.example/article") }.lightOnes())
        woken.end()
    }

    /** By day, where the next site is chosen dark and the page before has no choice. */
    @Test fun thePageThatIsLeftKeepsItsColours() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = false)
        tab.load("http://other.example/live")
        tab.asks("location.href = 'http://heron.example/late.svg'; 1")
        until("it is on its way") { tab.told.now.isLoading }
        still()
        assertEquals("nothing has come, and nothing is heard", "[]", tab.asks("heard"))
        tab.page.stop()
        tab.load("http://other.example/grey")
        tab.page.touch()
        val there = tab.strip("there") { tab.load("http://heron.example/own-dark") }
        tab.page.touch()
        val back = tab.strip("back") { tab.page.goBack(); tab.isAt("http://other.example/grey") }
        val again = tab.strip("again") { tab.page.goForward(); tab.isAt("http://heron.example/own-dark") }
        assertEquals("light pictures", listOf("there []", "back []", "again []"), listOf("there ${there.lightOnes()}", "back ${back.lightOnes()}", "again ${again.lightOnes()}"))
        tab.isDrawn(isDark = true, "the site's own dark design")
        // Its own dark design is black, and that of the page before is not.
        val arrives = tab.strip("arrives") { tab.load("http://other.example/live") }
        tab.isDrawn(isDark = false, "the page that comes")
        phone.tell("a page after one that was chosen dark: at its first script ${tab.asks("first")}, heard then ${tab.asks("heard")}")
        assertEquals("in the end", "false", tab.asks("matchMedia('(prefers-color-scheme: dark)').matches"))
        tab.asks("kept = 1")
        tab.load("http://heron.example/own-dark")
        tab.page.touch()
        val returns = tab.strip("returns") { tab.page.goBack(); tab.isAt("http://other.example/live") }
        phone.tell("the same page as it comes back: kept ${tab.asks("typeof kept")}, heard ${tab.asks("heard")}")
        assertEquals("pictures in the colours of the page before", "arrives 0, returns 0", "arrives ${arrives.count { it == Color.BLACK }}, returns ${returns.count { it == Color.BLACK }}")
        tab.end()
    }

    /** To and from a chosen site, by load and by Back and Forward: between the one page's colour and the other's stands no third. */
    @Test fun noPageStandsInTheLookOfTheOneBeforeIt() = with {
        val wrong = mutableListOf<String>()
        var fewest = Int.MAX_VALUE
        for ((isNight, pick) in listOf(false to Dark, true to Light)) {
            choices = PageAppearanceChoices(null, mapOf("heron.example" to pick))
            val (chosen, other) = if (isNight) 0xFFFFCCCC.toInt() to 0xFF000044.toInt() else 0xFF440000.toInt() to 0xFFCCCCFF.toInt()
            val tab = Tab(this, isNight)
            suspend fun goes(way: String, from: Int, to: Int, act: suspend () -> Unit) {
                tab.page.touch()
                val seen = tab.film(act)
                fewest = minOf(fewest, seen.size)
                val third = seen.filter { it != from && it != to }.map { it.hex() }.distinct()
                if (third.isNotEmpty() || seen.last() != to) wrong += "night $isNight, $way: ${third.size} others $third, at last ${seen.last().hex()}"
            }
            tab.load("http://other.example/blue")
            repeat(4) {
                goes("there", other, chosen) { tab.load("http://heron.example/red") }
                goes("away", chosen, other) { tab.load("http://other.example/blue") }
                goes("back to it", other, chosen) { tab.page.goBack(); tab.isAt("http://heron.example/red") }
                goes("back from it", chosen, other) { tab.page.goBack(); tab.isAt("http://other.example/blue") }
                goes("forward to it", other, chosen) { tab.page.goForward(); tab.isAt("http://heron.example/red") }
                goes("forward from it", chosen, other) { tab.page.goForward(); tab.isAt("http://other.example/blue") }
            }
            tab.end()
        }
        phone.tell("48 ways, at least $fewest pictures of each, ${wrong.size} with another colour: $wrong")
        assertEquals(emptyList<String>(), wrong)
    }

    /** Its first load is sent on by a site that is chosen dark. */
    @Test fun aNewTabThatIsSentOnHasTheColoursOfWhereItEnds() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = false)
        tab.page.load("http://heron.example/on")
        tab.isAt("http://other.example/live")
        still()
        assertEquals("at its first script, and heard then", "false []", "${tab.asks("first")} ${tab.asks("heard")}")
        tab.end()
    }

    /** Its window tells the view of each turn and each new size, with the colours of the window. */
    @Test fun anotherShapeOfTheWindowLeavesTheColours() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = false)
        tab.load("http://heron.example/live")
        tab.isDrawn(isDark = true, "the site's own dark design")
        val parent = tab.page.view.parent as ViewGroup
        for (to in listOf(Configuration.ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_PORTRAIT)) {
            parent.dispatchConfigurationChanged(Configuration(parent.resources.configuration).apply {
                orientation = to
                uiMode = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_NO
            })
            still()
        }
        assertEquals("[]", tab.asks("heard"))
        tab.isDrawn(isDark = true, "after a turn")
        tab.end()
    }

    /** An element with the name of the script's own thing is not the script. */
    @Test fun aPageThatUsesTheNameOfTheScriptIsChangedToo() = with {
        val tab = Tab(this, isNight = false)
        tab.load("http://heron.example/named")
        tab.chooses("heron.example" to Dark)
        tab.isJudged(DarkPagesPage.Converted, Dark)
        tab.isDrawn(isDark = true, "chosen")
        tab.end()
    }

    /** The app begins a load in a window that a page opened: its empty page is still that page's to read. */
    @Test fun whoOpenedAWindowHearsNothingOfTheNextSite() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = false)
        var child: Tab? = null
        tab.told.window = { Tab(this, isNight = false).also { child = it }.page }
        tab.load("http://other.example/opens")
        tab.page.touch()
        until("its window opens") { child != null }
        // The stage ends a wait that is too long.
        while (tab.asks("typeof w") != "\"object\"") still()
        child!!.page.load("http://heron.example/late.svg")
        still()
        assertEquals("[]", tab.asks("heard"))
        child!!.page.stop()
        tab.asks("w.location = 'about:blank#more'; 1")
        still()
        child!!.page.load("http://heron.example/late.svg")
        still()
        assertEquals("under a longer name", "[]", tab.asks("heard"))
        assertEquals("false", tab.asks("w.matchMedia('(prefers-color-scheme: dark)').matches"))
        child!!.end()
        tab.end()
    }

    @Test fun aChoiceChangesThePageThatIsThere() = with {
        val tab = Tab(this, isNight = false)
        tab.load("http://heron.example/live")
        tab.asks("document.getElementById('field').value = 'half a form'; scrollTo(0, 1234); 1")
        val token = tab.asks("token")
        tab.isDrawn(isDark = false, "before")
        assertTrue("it says when it is drawn", tab.chooses("heron.example" to Dark))
        tab.isDrawn(isDark = true, "Dark")
        assertEquals("[true]", tab.asks("heard"))
        assertTrue(tab.chooses("heron.example" to Light))
        tab.isDrawn(isDark = false, "Light")
        assertEquals("[true,false]", tab.asks("heard"))
        assertEquals("the same page, as it was", listOf(token, "\"half a form\"", "1234"), listOf("token", "document.getElementById('field').value", "Math.round(scrollY)").map { tab.asks(it) })
        tab.load("http://heron.example/article")
        assertTrue(tab.chooses("heron.example" to Dark))
        tab.isJudged(DarkPagesPage.Converted, Dark)
        tab.isDrawn(isDark = true, "a converted page")
        assertTrue(tab.chooses())
        tab.isDrawn(isDark = false, "as it was made")
        assertTrue("another site's choice waits for nothing", tab.chooses("other.example" to Dark))
        tab.isDrawn(isDark = false, "another site's choice")
        tab.end()
    }

    @Test fun pagesKeptForBackHaveTheNewestChoice() = with {
        val tab = Tab(this, isNight = false)
        tab.load("http://heron.example/article")
        tab.asks("kept = 1")
        tab.page.touch()
        tab.load("http://other.example/article")
        tab.page.touch()
        tab.chooses("heron.example" to Dark)
        tab.page.goBack()
        tab.isAt("http://heron.example/article")
        tab.isJudged(DarkPagesPage.Converted, Dark)
        tab.isDrawn(isDark = true, "chosen while it was kept")
        tab.page.goForward()
        tab.isAt("http://other.example/article")
        tab.page.touch()
        tab.chooses()
        tab.page.goBack()
        tab.isAt("http://heron.example/article")
        tab.isDrawn(isDark = false, "taken back while it was kept")
        tab.end()
    }

    /** To a site without a choice and back, also when the same choice is told again. */
    @Test fun pagesStayKeptForBackWithoutANewChoice() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = false)
        tab.load("http://heron.example/article")
        tab.asks("kept = 1")
        tab.page.touch()
        tab.load("http://other.example/article")
        tab.asks("kept = 1")
        tab.page.touch()
        assertTrue(tab.chooses("heron.example" to Dark))
        for (way in 1..2) {
            tab.page.goBack()
            tab.isAt("http://heron.example/article")
            assertEquals("the chosen one, $way", "\"number\"", tab.asks("typeof kept"))
            tab.isDrawn(isDark = true, "the chosen one, $way")
            tab.page.goForward()
            tab.isAt("http://other.example/article")
            assertEquals("the other one, $way", "\"number\"", tab.asks("typeof kept"))
            tab.isDrawn(isDark = false, "the other one, $way")
        }
        tab.end()
    }

    @Test fun aTabThatNobodySeesIsToldToo() = with {
        val tab = Tab(this, isNight = false)
        tab.load("http://heron.example/live")
        (tab.page.view.parent as ViewGroup).removeView(tab.page.view)
        tab.page.hostIn(null)
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        tab.page.appearancesChanged(null)
        still()
        val parent = Window(ground, isNight = false)
        tab.page.hostIn(parent)
        parent.add(tab.page, 0, below = false)
        tab.isDrawn(isDark = true, "chosen while it was away")
        tab.end()
    }

    @Test fun framesFollowTheirPageAlone() = with {
        choices = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val tab = Tab(this, isNight = false)
        suspend fun frames(name: String, count: Int): Map<String, String> {
            tab.load("http://heron.example/$name".replace("heron.example/outside", "other.example/outside"))
            until("$count frames") { tab.page.scripts.documents.size == count + 1 }
            still()
            return tab.page.scripts.documents.filter { !it.isMainFrame }.associate { tab.asks("location.search", it) to tab.asks("getComputedStyle(document.body).backgroundColor", it) }
        }
        val inside = frames("frames", 2)
        phone.tell("frames $inside")
        assertEquals("a foreign frame stays as it was made", "\"rgb(255, 255, 255)\"", inside["\"?foreign\""])
        assertEquals("one of the page's own follows it", "\"rgb(24, 24, 24)\"", inside["\"?own\""])
        assertEquals("a chosen site in a frame of another", mapOf("\"?chosen\"" to "\"rgb(255, 255, 255)\""), frames("outside", 1))
        choices = PageAppearanceChoices()
        tab.page.appearancesChanged(null)
        assertEquals("nothing is chosen", setOf("\"rgb(255, 255, 255)\""), frames("frames", 2).values.toSet())
        tab.isJudged(DarkPagesPage.None, Light)
        tab.chooses("heron.example" to Dark)
        tab.isJudged(DarkPagesPage.Converted, Dark)
        still()
        val later = tab.page.scripts.documents.filter { !it.isMainFrame }.associate { tab.asks("location.search", it) to tab.asks("getComputedStyle(document.body).backgroundColor", it) }
        assertEquals("chosen with the frames there", mapOf("\"?own\"" to "\"rgb(24, 24, 24)\"", "\"?foreign\"" to "\"rgb(255, 255, 255)\""), later)
        tab.end()
    }

    @Test fun aPrivateChoiceIsNotEverybodys() = with {
        privately = PageAppearanceChoices(null, mapOf("heron.example" to Dark))
        val (regular, private) = Tab(this, isNight = false) to Tab(this, isNight = false, isPrivate = true)
        for (tab in listOf(regular, private)) tab.load("http://heron.example/article")
        private.isJudged(DarkPagesPage.Converted, Dark)
        regular.isJudged(DarkPagesPage.None, Light)
        assertEquals("\"rgb(255, 255, 255)\"", regular.asks("getComputedStyle(document.body).backgroundColor"))
        regular.end()
        assertTrue(factory.hasPrivateChoices)
        private.end()
        assertFalse("the last private page takes the sites with it", factory.hasPrivateChoices)
    }

    @Test fun anotherAddressInThePageIsLookedAtAgain() = with {
        val tab = Tab(this, isNight = true)
        tab.load("http://other.example/article")
        tab.isJudged(DarkPagesPage.Available, Dark)
        tab.asks("document.body.style.background = '#000'; document.body.style.color = '#fff'; history.pushState(0, '', '/article?film'); 1")
        tab.isJudged(DarkPagesPage.None, Dark)
        tab.end()
    }

    private companion object {
        val FIXTURES = listOf("article", "apple-like", "own-dark", "dark-only")
        fun Int.hex() = "#%08x".format(Locale.ROOT, this)
    }
}

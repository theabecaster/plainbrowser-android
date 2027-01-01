package com.plainbrowser.app

import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.engine.web.Tier
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.ProgressBarView
import com.plainbrowser.ui.shell.R as Shell
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A page that Plain's own rules stop: what stands there, the way past it, and the way back in Site Settings. */
@RunWith(AndroidJUnit4::class)
class StoppedPagesOnThePhoneTest : PagesTest(hasFieldSheet = false) {
    private val sentence get() = first.findViewById<TextView>(Shell.id.pageStateMessage)?.text?.toString()
    private fun says(what: String, words: String?) = eventually(what, { "$sentence" }) { true.takeIf { sentence == words } }

    /** Its address is in the list of pages, on every site. */
    private fun stopped() = HapticsOnThePhoneTest.Site(Base64.getDecoder().decode(page("ibis").substringAfter("base64,")).decodeToString(), path = STOPPED)

    /** What the buttons say, the main one first. */
    private val buttons get() = listOf(Shell.id.pageStateButton, Shell.id.pageStateSecond).mapNotNull { id -> first.findViewById<TextView>(id)?.takeIf { it.isShown }?.text?.toString() }
    private val goBack get() = first.getString(Words.string.s_go_back_b8d99df1)
    private val openAnyway get() = first.getString(Words.string.s_open_anyway_69edfe13)

    private fun stops(what: String, id: TabID, site: HapticsOnThePhoneTest.Site, vararg says: String) {
        onMain { tab(id).load("http://127.0.0.1:${site.port}$STOPPED") }
        eventually("$what: the sentence and its buttons", { "$sentence $buttons" }) { true.takeIf { sentence == first.getString(LoadFailure.BlockedByPlain.words) && buttons == says.toList() } }
    }

    private fun press(id: Int) = onMain { assertTrue(first.findViewById<View>(id).performClick()) }
    private fun opens(what: String, id: TabID) {
        eventually("$what: the page speaks") { said(id)?.takeIf { it.name == "ibis" } }
        says("$what: nothing stands over it", null)
    }

    @Test fun aStoppedPageIsLeftOrOpenedAnyway(): Unit = stopped().use { site ->
        val id = first.open("heron")
        first.leaveField()
        try {
            stops("over a page", id, site, goBack, openAnyway)
            press(Shell.id.pageStateButton)
            eventually("the page before", { "$sentence" }) { true.takeIf { sentence == null && said(id)?.name == "heron" } }
            ticks("it goes on", id)
            assertEquals("nothing went out", 0, site.asked.get())

            stops("again", id, site, goBack, openAnyway)
            press(Shell.id.pageStateSecond)
            opens("opened anyway", id)
            val other = first.open("bittern")
            onMain { tab(other).load("http://127.0.0.1:${site.port}$STOPPED") }
            opens("remembered for the site", other)
            onMain { tab(id).goBack() }
            eventually("the page before the stopped one") { said(id)?.takeIf { it.name == "heron" } }
        } finally {
            onMain { services.blocking.openedPages.set("127.0.0.1", isIn = false, isPrivate = false) }
        }
    }

    /** As on the iPhone, whose blue is the same by day and at night, and whose private button is pale. The pictures stay in the app's files. */
    @Test fun itLooksAsOnTheIPhone(): Unit = stopped().use { site ->
        val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
        fun looks(name: String, fill: Int, words: Int) {
            val id = onMain { windows.store.selectedTabID(first.id)!! }
            stops(name, id, site, goBack, openAnyway)
            val since = TimeSource.Monotonic.markNow()
            checkNotNull(waitFor { true.takeIf { since.elapsedNow() > 1.5.seconds } })
            val picture = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
            val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "stopped").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val button = first.findViewById<TextView>(Shell.id.pageStateButton)
            val (x, y) = onMain { IntArray(2).also(button::getLocationOnScreen) }
            val inside = (y until y + button.height).flatMap { down -> (x until x + button.width).map { picture.getPixel(it, down) } }.groupingBy { it }.eachCount()
            assertEquals("$name: the button's fill", fill.toUInt().toString(16), inside.maxBy { it.value }.key.toUInt().toString(16))
            assertTrue("$name: its words", words in inside)
        }
        try {
            for (isNight in listOf(false, true)) {
                modes.setApplicationNightMode(if (isNight) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
                eventually("night $isNight") { true.takeIf { first.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == if (isNight) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO } }
                first.open("heron")
                first.leaveField()
                looks(if (isNight) "night" else "day", 0xFF2973FF.toInt(), Color.WHITE)
            }
            first.goPrivate()
            val id = onMain { windows.store.open(url = page("bittern"), window = first.id, isPrivate = true) }
            eventually("the private page speaks") { said(id)?.takeIf { it.name == "bittern" } }
            first.leaveField()
            looks("private", Palette.accent[Look.Coal], Palette.onAccent[Look.Coal])
        } finally {
            modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
        }
    }

    /** The page before is still the current entry, or the stopped one has an entry of its own. In both the page before comes, and not the one before that. */
    @Test fun goBackBringsThePageBeforeAndNoOther(): Unit = stopped().use { site ->
        val id = first.open("heron")
        first.leaveField()
        fun next(name: String, sound: String) {
            onMain { tab(id).load(page(name, sound)) }
            eventually("$name speaks") { said(id)?.takeIf { it.name == name } }
        }
        fun goesBackTo(name: String) {
            press(Shell.id.pageStateButton)
            eventually("$name is back", { "$sentence, ${windows.store.tabs[id]?.title}" }) { true.takeIf { sentence == null && said(id)?.name == name } }
            ticks("$name goes on", id)
            assertTrue("heron is still behind it", onMain { tab(id).state.value.canGoBack })
        }
        next("egret", FILE)
        stops("before it has an entry", id, site, goBack, openAnyway)
        goesBackTo("egret")

        // WebView asks nobody about a form before it sends it: the answer in its place is a page with an entry.
        val sends = "const played = () => 0; onclick = () => { const f = document.createElement('form'); f.method = 'post'; f.action = 'http://127.0.0.1:${site.port}$STOPPED'; document.body.append(f); f.submit(); };"
        next("ibis", sends)
        first.tapPage()
        eventually("the form is stopped", { "$sentence $buttons" }) { true.takeIf { sentence == first.getString(LoadFailure.BlockedByPlain.words) && buttons == listOf(goBack, openAnyway) } }
        assertFalse("it has an entry", onMain { tab(id).state.value.failure!!.isOverPage })
        goesBackTo("ibis")
        assertEquals("nothing went out", 0, site.asked.get())
    }

    /** What a load did and when, for a red that comes once in many runs: each word of the tab, what the servers heard, and how busy the device is. */
    private inner class Course(private val id: TabID) : AutoCloseable {
        private val from = SystemClock.elapsedRealtime()
        private val words = Collections.synchronizedList(mutableListOf<String>())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        init {
            onMain {
                scope.launch { tab(id).state.collect { says("loading ${it.isLoading}, on its way ${it.isOnItsWay}, ${it.address?.take(60)}, ${it.failure}") } }
                scope.launch { tab(id).progress.collect { says("progress $it") } }
            }
        }

        fun says(word: String) { words += "${SystemClock.elapsedRealtime() - from} ms: $word" }

        /** On the main thread. */
        fun told(): String {
            val view = web(first.screen)
            val engine = "the engine is at ${view?.url?.take(60)}, ${view?.progress} %, selected ${windows.store.selectedTabID(first.id) == id}"
            return (synchronized(words) { words.toList() } + "${SystemClock.elapsedRealtime() - from} ms: $engine, load ${load()}").joinToString(" | ", prefix = " | ")
        }

        /** The answer comes through a pipe, and the app's guards end a process that reads one on the main thread. */
        private fun load(): String {
            var said = ""
            thread { said = runCatching { shell("cat /proc/loadavg").trim() }.getOrElse { "$it" } }.join()
            return said
        }

        override fun close() = scope.cancel()
    }

    private fun web(view: View): WebView? = view as? WebView ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { web(group.getChildAt(it)) } }

    private fun line(view: View): ProgressBarView? = view as? ProgressBarView ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { line(group.getChildAt(it)) } }

    /** The pill has no button over a page that did not come: the page's own ones stand there. Stop would be one. */
    private fun rests(what: String, id: TabID, words: Int = LoadFailure.BlockedByPlain.words, told: () -> String = { "" }) {
        eventually("$what: the sentence", { "$sentence${told()}" }) { true.takeIf { sentence == first.getString(words) } }
        // The line runs to its end and fades. What is meant is that it does not stay, and nothing reports that.
        SystemClock.sleep(1000)
        onMain {
            assertEquals("$what: the sentence stays", first.getString(words), sentence)
            assertFalse("$what: it loads", tab(id).state.value.isLoading)
            assertEquals("$what: the line", 0f, line(first.screen)?.alpha ?: 0f)
            assertFalse("$what: Stop", first.findViewById<View>(Shell.id.browserReload)?.isShown == true)
        }
    }

    @Test fun nothingLoadsOnceAPageIsStopped(): Unit = stopped().use { site ->
        val there = "http://127.0.0.1:${site.port}$STOPPED"
        val id = first.open("heron")
        first.leaveField()
        onMain { tab(id).load(there) }
        eventually("the control: the line is seen") { true.takeIf { (line(first.screen)?.alpha ?: 0f) > 0f } }
        rests("by its address", id)

        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            val led = first.open("egret")
            val course = Course(led)
            thread(isDaemon = true) {
                while (true) runCatching {
                    server.accept().use {
                        course.says("a connection to the server that sends on")
                        val lines = it.getInputStream().bufferedReader()
                        course.says("it heard ${lines.readLine()}")
                        while (!lines.readLine().isNullOrEmpty()) Unit
                        it.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: $there\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                }.getOrElse { break }
            }
            course.use {
                onMain { tab(led).load("http://127.0.0.1:${server.localPort}/") }
                course.says("it was told to load")
                rests("after a redirect", led) { "${course.told()}, the stopped page was asked for ${site.asked.get()} times" }
                note("after a redirect: ${onMain(course::told)}")
            }
        }

        onMain { services.browser().pool.giveBackMemory() }
        eventually("the first tab has no view") { true.takeIf { tab(id).tier.value == Tier.Discarded } }
        onMain { windows.store.select(id) }
        // The page under it is made here and has no address to load again.
        rests("in a tab that comes back", id, Words.string.s_page_expired_0fe8e96d)
        assertEquals("nothing went out", 0, site.asked.get())
    }

    private fun isOn(row: String, window: BrowserActivity = first) = eventually("$row in the menu") { window.menuRow(row) }.let { view -> onMain { view.createAccessibilityNodeInfo().isChecked } }
    private fun openSettings(window: BrowserActivity = first) {
        window.openSheet()
        pressInSheet("menu.siteSettings")
        eventually("the menu") { true.takeIf { window.menuRow("menu.blocking") != null } }
    }
    private fun choose(row: String, window: BrowserActivity = first) = onMain { assertTrue(row, window.menuRow(row)!!.performClick()) }
    private fun forgetAll() = onMain { for (list in services.blocking.run { listOf(blockingOff, openedPages) }) list.set("127.0.0.1", isIn = false, isPrivate = false) }

    /** The empty page of the window is no page before: one press closes it, and the page with the link is there again. */
    @Test fun aWindowOfALinkWhosePageIsStopped(): Unit = stopped().use { site ->
        val link = "const played = () => 0, l = document.createElement('a'); l.href = 'http://127.0.0.1:${site.port}$STOPPED'; l.target = '_blank'; l.style = 'position:fixed;inset:0;z-index:9'; document.body.append(l);"
        val id = first.open("heron", link)
        first.tapPage()
        val child = eventually("the window") { windows.store.selectedTabID(first.id)?.takeIf { it != id } }
        eventually("its page is stopped", { "$sentence $buttons" }) { true.takeIf { sentence == first.getString(LoadFailure.BlockedByPlain.words) && buttons == listOf(goBack, openAnyway) } }
        press(Shell.id.pageStateButton)
        eventually("the page with the link", { "$sentence" }) { true.takeIf { sentence == null && windows.store.selectedTabID(first.id) == id } }
        assertFalse("its window is closed", onMain { child in windows.store.tabs })
        ticks("it goes on", id)
        assertEquals("nothing went out", 0, site.asked.get())
    }

    /** The entry of a form asks for its words again, and a reload of it does nothing. */
    @Test fun siteSettingsLoadAStoppedFormAnew(): Unit = stopped().use { site ->
        val sends = "const played = () => 0; onclick = () => { const f = document.createElement('form'); f.method = 'post'; f.action = 'http://127.0.0.1:${site.port}$STOPPED'; document.body.append(f); f.submit(); };"
        val id = first.open("heron", sends)
        try {
            first.tapPage()
            says("the form is stopped", first.getString(LoadFailure.BlockedByPlain.words))
            openSettings()
            choose("menu.blocking")
            opens("with blocking off", id)
            assertEquals("once, and without the form", 1, site.asked.get())
        } finally {
            forgetAll()
        }
    }

    /** What is chosen in one window is what the other says, also in a menu that is open. Only the page where it was chosen loads again. */
    @Test fun anotherWindowSaysWhatIsChosen(): Unit = HapticsOnThePhoneTest.Site("<title>bittern</title>").use { site ->
        fun BrowserActivity.shows(): TabID {
            val before = site.asked.get()
            val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = this.id) }
            leaveField()
            eventually("the page", { "${windows.store.tabs[id]?.title}" }) { true.takeIf { windows.store.tabs[id]?.title == "bittern" && !tab(id).state.value.isLoading } }
            assertEquals(before + 1, site.asked.get())
            return id
        }
        val _ = first.shows()
        val second = launch(hasFieldSheet = false)
        try {
            val _ = second.shows()
            openSettings(second)
            assertTrue("blocking is on", isOn("menu.blocking", second))
            choose("menu.blocking", second)
            eventually("it loads again", { "${site.asked.get()}" }) { true.takeIf { site.asked.get() == 3 } }
            comeToFront(first)
            openSettings()
            assertFalse("the first window says so too", isOn("menu.blocking"))
            onMain { services.blocking.blockingOff.set("127.0.0.1", isIn = false, isPrivate = false) }
            eventually("and while its menu is open") { true.takeIf { first.menuRow("menu.blocking")?.createAccessibilityNodeInfo()?.isChecked == true } }
            assertEquals("no other page loaded", 3, site.asked.get())
        } finally {
            forgetAll()
            second.end()
        }
    }

    /** Each loads the page again under what holds from then on. */
    @Test fun siteSettingsTakeItBack(): Unit = stopped().use { site ->
        val sites = services.blocking
        val id = first.open("heron")
        first.leaveField()
        try {
            stops("with blocking on", id, site, goBack, openAnyway)
            openSettings()
            assertTrue("blocking is on", isOn("menu.blocking"))
            assertEquals("nothing to take back", null, onMain { first.menuRow("menu.openedPages") })
            choose("menu.blocking")
            opens("with blocking off", id)
            assertTrue(onMain { sites.blockingOff.contains("127.0.0.1", isPrivate = false) })

            openSettings()
            assertFalse("blocking is off", isOn("menu.blocking"))
            choose("menu.blocking")
            eventually("stopped again", { "$sentence" }) { true.takeIf { sentence == first.getString(LoadFailure.BlockedByPlain.words) } }
            press(if (openAnyway == onMain { buttons.first() }) Shell.id.pageStateButton else Shell.id.pageStateSecond)
            opens("opened anyway", id)
            openSettings()
            assertTrue("remembered", isOn("menu.openedPages"))
            choose("menu.openedPages")
            eventually("and forgotten", { "$sentence" }) { true.takeIf { sentence == first.getString(LoadFailure.BlockedByPlain.words) } }
        } finally {
            forgetAll()
        }
    }

    /** The choice is saved at the tap, and its page loads under it once, though Android makes the window anew before the sheet has gone. */
    @Test fun aChoiceReachesThePageThroughANewWindow(): Unit = HapticsOnThePhoneTest.Site("<title>bittern</title>").use { site ->
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = first.id) }
        fun rests() = eventually("the page", { "${site.asked.get()}" }) { true.takeIf { windows.store.tabs[id]?.title == "bittern" && !tab(id).state.value.isLoading } }
        first.leaveField()
        rests()
        assertEquals(1, site.asked.get())
        try {
            openSettings()
            val old = first
            onMain {
                assertTrue(old.menuRow("menu.blocking")!!.performClick())
                old.recreate()
            }
            val next = eventually("the next Activity") { (windows.live(old.id) as BrowserActivity?)?.takeIf { it !== old } }
            eventually("it loads again", { "${site.asked.get()}" }) { true.takeIf { site.asked.get() == 2 } }
            rests()
            val again = next.madeAnew()
            rests()
            openSettings(again)
            assertFalse("blocking is off", isOn("menu.blocking", again))
            assertEquals("once", 2, site.asked.get())
        } finally {
            forgetAll()
        }
    }

    /** There is nothing to go back to. What a private tab opens anyway holds for private tabs alone. */
    @Test fun aStoppedPageInANewPrivateTab(): Unit = stopped().use { site ->
        first.goPrivate()
        val id = onMain { windows.store.open(window = first.id, isPrivate = true) }
        first.leaveField()
        stops("a new tab", id, site, openAnyway)
        press(Shell.id.pageStateButton)
        opens("opened anyway", id)
        onMain {
            assertTrue(services.blocking.openedPages.contains("127.0.0.1", isPrivate = true))
            assertFalse("no other tab has it", services.blocking.openedPages.contains("127.0.0.1", isPrivate = false))
            services.blocking.openedPages.forgetPrivate()
        }
    }

    private companion object {
        const val STOPPED = "/popunder_1"
    }
}

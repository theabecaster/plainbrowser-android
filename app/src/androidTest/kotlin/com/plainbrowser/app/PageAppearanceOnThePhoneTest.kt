package com.plainbrowser.app

import android.app.UiModeManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.core.view.children
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.storedText
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.feature.sheets.HistoryClearRange
import com.plainbrowser.ui.shell.BrowserScreen
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.plainbrowser.ui.shell.R as Shell

/** Page appearance in Plain's own windows: the choices, the fade to the new look read off the window's pixels, and the one suggestion. */
@RunWith(AndroidJUnit4::class)
class PageAppearanceOnThePhoneTest : PagesTest() {
    private val modes get() = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    @Before fun serve() {
        thread(isDaemon = true) {
            while (true) {
                val call = try { server.accept() } catch (_: java.io.IOException) { return@thread }
                thread(isDaemon = true) { call.use(::answer) }
            }
        }
        // Each case begins as if nobody had chosen anything.
        forget()
    }

    @After fun lookAsBefore() {
        server.close()
        modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
        forget()
    }

    private fun forget() {
        onMain { for (site in listOf(HERE, "localhost")) services.siteChoices.pageAppearances.set(site, null) }
        runBlocking { val _ = services.settings.update { it.copy(pageAppearance = null) } }
    }

    private fun answer(call: java.net.Socket) {
        val read = call.getInputStream().bufferedReader()
        while (read.readLine()?.isNotEmpty() == true) Unit
        val words = List(30) { "<p>A heron stands in the shallow water and waits.</p>" }.joinToString("")
        val page = "<!doctype html><meta name=viewport content='width=device-width'><title>white</title><style>body { background: #fff; color: #111 }</style>$words".toByteArray()
        call.getOutputStream().run {
            write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${page.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(page)
            flush()
        }
    }

    private fun look(isNight: Boolean) {
        modes.setApplicationNightMode(if (isNight) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
        eventually("its look") { true.takeIf { first.resources.configuration.isNightModeActive == isNight } }
        first.clearForPage()
    }

    private fun opens(host: String = HERE, isPrivate: Boolean = false): TabID {
        if (isPrivate) first.goPrivate()
        first.clearForPage()
        val id = onMain { windows.store.open(url = "http://$host:${server.localPort}/", window = first.id, isPrivate = isPrivate) }
        eventually("the page is drawn", { "${services.browser().pages.tab(id)?.state?.value}" }) {
            true.takeIf { services.browser().pages.tab(id)?.state?.value?.run { title == "white" && !isLoading && shade.document != null } == true && covers(first) == 0 }
        }
        return id
    }

    /** At the page's left edge, where no word stands, and above its lower end. */
    private fun place(): Rect {
        val at = IntArray(2)
        return onMain { first.area.run { getLocationInWindow(at); Rect(at[0] + 2, at[1] + height / 2, at[0] + 3, at[1] + height / 2 + 1) } }
    }

    private fun pixel(place: Rect): Int {
        val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        PixelCopy.request(first.window, place, picture, { copied.countDown() }, Handler(Looper.getMainLooper()))
        check(copied.await(5, TimeUnit.SECONDS)) { "no picture" }
        return picture.getPixel(0, 0)
    }

    private fun brightness(color: Int) = (Color.luminance(color) * 100).toInt()

    /** The longest time between two pictures of the last [film], in ms: on a slow emulator a whole fade fits in. */
    private var gap = 0L

    /** How bright the page is in each picture of the window, until it stands for a while as [isDark] says. */
    private fun film(isDark: Boolean, act: () -> Unit): List<Int> {
        val place = place()
        val seen = arrayListOf(brightness(pixel(place)))
        onMain(act)
        val end = SystemClock.uptimeMillis() + 10_000
        var at = SystemClock.uptimeMillis()
        var since = at
        gap = 0
        while (at - since < 300 || (seen.last() < 10) != isDark) {
            check(at < end) { "dark $isDark never came: $seen" }
            seen += brightness(pixel(place))
            val now = SystemClock.uptimeMillis()
            if (seen.last() != seen[seen.size - 2]) {
                since = now
                gap = maxOf(gap, now - at)
            }
            at = now
        }
        return seen
    }

    private fun isDrawn(isDark: Boolean) { val _ = film(isDark) { } }
    private val glyph: View? get() = first.findViewById<View>(Shell.id.browserPageAppearance)?.takeIf { it.isShown }

    @Test fun aChoiceFadesIntoThePage() {
        look(isNight = false)
        val id = opens()
        isDrawn(isDark = false)
        val born = onMain { tab(id).state.value.shade.document }
        val seen = film(isDark = true) { first.look!!.choose(PageAppearance.Dark, HERE, isPrivate = false) }
        note("dark: $seen")
        assertTrue("it goes one way, without a flash: $seen", seen.zipWithNext().all { (before, after) -> after <= before + 2 })
        assertTrue("and not at once, pictures $gap ms apart: $seen", seen.any { it in 15..85 } || gap > 80)
        eventually("the pill has its sign") { glyph }
        assertEquals("it did not load again", born, onMain { tab(id).state.value.shade.document })
        val back = film(isDark = false) { first.look!!.choose(PageAppearance.Off, HERE, isPrivate = false) }
        note("as made: $back")
        assertTrue("and back: $back", back.zipWithNext().all { (before, after) -> after >= before - 2 })
        eventually("the sign has gone") { true.takeIf { glyph == null } }
    }

    private fun whole(): Bitmap {
        val at = IntArray(2)
        val place = onMain { first.area.run { getLocationInWindow(at); Rect(at[0], at[1], at[0] + width, at[1] + height) } }
        val picture = Bitmap.createBitmap(place.width(), place.height(), Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        PixelCopy.request(first.window, place, picture, { copied.countDown() }, Handler(Looper.getMainLooper()))
        check(copied.await(5, TimeUnit.SECONDS)) { "no picture" }
        return picture
    }

    private fun below(view: View): Sequence<View> = sequenceOf(view) + ((view as? ViewGroup)?.children?.flatMap(::below) ?: emptySequence())
    private val screen get() = below(first.window.decorView).firstNotNullOf { it as? BrowserScreen }
    private val isMenuSeen get() = below(first.window.decorView).any { it is PlainMenu && it.isShown }

    /** The menu is over the page when it is asked for its picture, and the page goes on to its new look before the menu has gone. */
    @Test fun thePageChangesWhileTheMenuLeaves() {
        look(isNight = false)
        val id = opens()
        // One that waited for the menu would never be before its end; a slow machine may be late now and then.
        val tries = ArrayList<Pair<Long, Long>>()
        while (tries.size < 5 && tries.none { (said, gone) -> said < gone }) tries += turnedOff(id)
        assertTrue("the new look and the menu's end: $tries", tries.any { (said, gone) -> said < gone })
    }

    /** From Dark to Off in the menu. @return when the page has its new look, and when the menu has gone */
    private fun turnedOff(id: TabID): Pair<Long, Long> {
        onMain { first.look!!.choose(PageAppearance.Dark, HERE, isPrivate = false) }
        isDrawn(isDark = true)
        val button = eventually("the pill has its sign") { glyph }
        onMain { button.performClick() }
        eventually("the menu") { true.takeIf { isMenuSeen } }
        SystemClock.sleep(600)
        picture("menu-over-a-page")
        val row = checkNotNull(waitFor {
            automation.clearCache()
            automation.rootInActiveWindow?.let(::nodes)?.firstOrNull { it.viewIdResourceName == "pageAppearance.${PageAppearance.Off.storedText}" }
        }) { "no row" }
        val place = place()
        val before = brightness(pixel(place))
        val began = SystemClock.uptimeMillis()
        assertTrue(row.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        var changed = 0L
        var said = 0L
        var gone = 0L
        while (changed == 0L || gone == 0L || said == 0L) {
            check(SystemClock.uptimeMillis() - began < 10_000) { "changed after $changed, said after $said, the menu gone after $gone" }
            if (said == 0L && onMain { tab(id).state.value.shade.page } != DarkPagesPage.Converted) said = SystemClock.uptimeMillis() - began
            if (changed == 0L && brightness(pixel(place)) > before + 2) changed = SystemClock.uptimeMillis() - began
            if (gone == 0L && !onMain { isMenuSeen }) gone = SystemClock.uptimeMillis() - began
        }
        note("the page has its new look after $said ms, it is seen after $changed ms, the menu has gone after $gone ms")
        isDrawn(isDark = false)
        return said to gone
    }

    /** With the page itself out of sight, its picture stands there, and nothing is seen of it. Another tab's page is in the window too, above it and not seen. */
    @Test fun thePictureOfAPageIsThePage() {
        look(isNight = false)
        val id = opens()
        val _ = first.open("other")
        onMain { windows.store.select(id) }
        eventually("the page is back") { true.takeIf { covers(first) == 0 && pages(first).run { first().isShown && !last().isShown } } }
        isDrawn(isDark = false)
        // Its scroll bar comes and goes by itself.
        onMain { below(first.area).filterIsInstance<WebView>().forEach { it.isVerticalScrollBarEnabled = false } }
        val bare = checkNotNull(waitFor { eventuallyStill().takeIf { it.getPixel(it.width - 4, it.height / 3) == it.getPixel(2, it.height / 3) } }) { "its bar does not go" }
        val costs = ArrayList<Double>()
        val waits = ArrayList<Double>()
        val others = ArrayList<String>()
        repeat(7) {
            val laid = CountDownLatch(1)
            val at = System.nanoTime()
            val pages = onMain { first.area.children.toList() }
            onMain {
                val began = System.nanoTime()
                screen.pageFade.begin(listOf(0)) {
                    waits += (System.nanoTime() - at) / 1e6
                    pages.forEach { page -> page.alpha = 0f }
                    laid.countDown()
                }
                costs += (System.nanoTime() - began) / 1e6
            }
            assertTrue("a picture or its time comes", laid.await(5, TimeUnit.SECONDS))
            SystemClock.sleep(100)
            val now = whole()
            onMain {
                screen.pageFade.drop()
                pages.forEach { page -> page.alpha = 1f }
            }
            differing(bare, now)?.let {
                others += "$it, ${"%.0f".format(java.util.Locale.ROOT, waits.last())} ms"
                if (others.size == 1) { save(bare, "page"); save(now, "picture-of-the-page") }
            }
        }
        fun List<Double>.said() = joinToString { "%.1f".format(java.util.Locale.ROOT, it) }
        note("a picture costs the main thread ${costs.said()} ms and is there after ${waits.said()} ms")
        assertEquals("pictures of ${bare.width} by ${bare.height} that differ", emptyList<String>(), others)
    }

    /** The window as soon as two pictures of it are the same. */
    private fun eventuallyStill(): Bitmap {
        var last = whole()
        return checkNotNull(waitFor { whole().let { now -> now.takeIf { differing(last, it) == null }.also { last = now } } }) { "the page does not come to rest" }
    }

    /** Where two pictures differ, and in how many of the points that are looked at. Null: nowhere. */
    private fun differing(one: Bitmap, other: Bitmap): String? {
        val points = (0 until one.height step 7).flatMap { y -> (0 until one.width step 7).map { x -> x to y } }
        val those = points.filter { (x, y) -> kotlin.math.abs(Color.green(one.getPixel(x, y)) - Color.green(other.getPixel(x, y))) > 8 }
        if (those.isEmpty()) return null
        return "x ${those.minOf { it.first }}..${those.maxOf { it.first }}, y ${those.minOf { it.second }}..${those.maxOf { it.second }}, ${those.size} of ${points.size}"
    }

    private fun save(picture: Bitmap, name: String) =
        instrumentation.targetContext.getExternalFilesDir("looks")!!.resolve("$name.png").outputStream().use { val _ = picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun nodes(of: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = listOf(of) + (0 until of.childCount).mapNotNull(of::getChild).flatMap(::nodes)

    /** From its first picture on, and no other site. */
    @Test fun thePageOfAChosenSiteBeginsInItsLook() {
        look(isNight = true)
        onMain { services.siteChoices.pageAppearances.set(HERE, PageAppearance.Dark) }
        opens()
        isDrawn(isDark = true)
        opens("localhost")
        isDrawn(isDark = false)
    }

    @Test fun whatASiteShowsIsUsedForAllSites() {
        look(isNight = false)
        opens("localhost")
        opens()
        onMain { first.look!!.choose(PageAppearance.Dark, HERE, isPrivate = false) }
        isDrawn(isDark = true)
        onMain { assertEquals(PageAppearance.Dark, first.look!!.useForAllSites(HERE)) }
        eventually("it is kept") { true.takeIf { services.settings.current.value?.settings?.pageAppearance == PageAppearance.Dark && services.siteChoices.pageAppearances[HERE] == null } }
        isDrawn(isDark = true)
        onMain { windows.store.select(windows.store.tabs(first.id, isPrivate = false).first { "localhost" in it.url.orEmpty() }.id) }
        isDrawn(isDark = true)
    }

    @Test fun aPrivateChoiceEndsWithThePrivateSession() {
        look(isNight = false)
        val _ = opens(isPrivate = true)
        onMain { first.look!!.choose(PageAppearance.Dark, HERE, isPrivate = true) }
        isDrawn(isDark = true)
        assertEquals("nothing is kept", null, services.siteChoices.pageAppearances[HERE])
        // The window's first private tab has no page, and is one too.
        onMain { windows.store.tabs(first.id, isPrivate = true).forEach { windows.store.close(it.id) } }
        eventually("it is forgotten") { true.takeIf { services.looks.of(HERE, isPrivate = true).current == PageAppearance.Off } }
    }

    private val card: View? get() = first.findViewById<View>(Shell.id.pageAppearanceSuggestion)?.takeIf { it.isShown }

    /** As on a phone where nobody was asked yet. */
    private fun neverAsked() {
        eventually("what was asked before is known") { true.takeIf { services.looks.areLoaded } }
        onMain { services.looks.record = services.looks.record.copy(state = DarkPagesSuggestion.NeverAsked) }
    }

    private fun picture(name: String) = save(checkNotNull(automation.takeScreenshot()), name)

    @Test fun aLightPageInDarkColoursIsOfferedDark() {
        look(isNight = true)
        neverAsked()
        opens()
        val shown = eventually("the card") { card }
        SystemClock.sleep(600)
        picture("card-over-a-page")
        val seen = film(isDark = true) { shown.findViewById<View>(Shell.id.pageAppearanceTurnOn).performClick() }
        note("taken: $seen")
        eventually("it is the default") { true.takeIf { services.settings.current.value?.settings?.pageAppearance == PageAppearance.Dark } }
        assertEquals(DarkPagesSuggestion.Accepted, onMain { services.looks.record.state })
        eventually("the card has gone") { true.takeIf { card == null } }
    }

    /** Clear in History, with its shortest range. */
    @Test fun aClearedHistoryForgetsTheSiteOfTheSuggestion() {
        eventually("what was asked before is known") { true.takeIf { services.looks.areLoaded } }
        fun site() = (services.looks.record.state as? DarkPagesSuggestion.Ignored)?.site
        onMain { services.looks.record = services.looks.record.copy(state = DarkPagesSuggestion.Ignored(HERE, services.looks.record.session)) }
        assertEquals(HERE, onMain { site() })
        val history = onMain { services.history(windows.store.window(first.id)?.profileID) }
        onMain { history.clear(HistoryClearRange.LastHour) }
        eventually("it is forgotten") { true.takeIf { site() != HERE } }
        onMain { history.close() }
    }

    @Test fun theCardGoesWhenTheWindowIsNotInFront() {
        look(isNight = true)
        neverAsked()
        opens()
        val _ = eventually("the card") { card }
        onMain { first.onWindowFocusChanged(false) }
        eventually("it has gone") { true.takeIf { card == null } }
        assertTrue("it counts as ignored", onMain { services.looks.record.state } is DarkPagesSuggestion.Ignored)
        onMain { first.onWindowFocusChanged(true) }
    }

    /** What is chosen by oneself answers it. */
    @Test fun nobodyIsAskedAfterAChoice() {
        look(isNight = true)
        neverAsked()
        opens()
        onMain { first.look!!.choose(PageAppearance.Light, HERE, isPrivate = false) }
        assertEquals(DarkPagesSuggestion.Accepted, onMain { services.looks.record.state })
        SystemClock.sleep(3_000)
        onMain { assertEquals(null, card) }
    }

    private companion object { const val HERE = "127.0.0.1" }
}

package com.plainbrowser.app

import android.app.UiModeManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.TabID
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What stands in a page's place until its first page is drawn, read off the window's own pixels: paper by day, dark paper by night, black paper in private. The look is this
 * app's own (`setApplicationNightMode`), never the phone's.
 */
@RunWith(AndroidJUnit4::class)
class PageGroundOnThePhoneTest : PagesTest() {
    private val modes get() = instrumentation.targetContext.getSystemService(UiModeManager::class.java)

    @After fun lookAsBefore() = modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)

    private enum class Ground { Day, Night, Private }

    /** What lies in one place in each picture that the window gives, in so many dots, and whether Plain's paper lies there. */
    private class Film(val dots: IntArray, val isCovered: Boolean, val at: Long) {
        val color get() = dots[0]
    }

    private fun film(place: Rect, width: Int = 1, height: Int = 1, until: (List<Film>) -> Boolean): List<Film> {
        val films = ArrayList<Film>()
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val end = SystemClock.uptimeMillis() + 20_000
        var extra = 15
        while (SystemClock.uptimeMillis() < end) {
            val copied = CountDownLatch(1)
            var result = -1
            PixelCopy.request(first.window, place, picture, { result = it; copied.countDown() }, Handler(Looper.getMainLooper()))
            check(copied.await(5, TimeUnit.SECONDS)) { "no picture" }
            if (result == PixelCopy.SUCCESS) films += Film(IntArray(width * height).also { picture.getPixels(it, 0, width, 0, 0, width, height) }, onMain { covers(first) } > 0, SystemClock.uptimeMillis())
            if (until(films) && extra-- == 0) return films
        }
        error("it never ended: ${told(films)}")
    }

    /** The colours one after the other, with how long each stood. */
    private fun told(films: List<Film>): String {
        if (films.isEmpty()) return "nothing"
        val runs = ArrayList<MutableList<Film>>()
        for (film in films) if (runs.lastOrNull()?.last()?.let { it.dots.contentEquals(film.dots) && it.isCovered == film.isCovered } == true) runs.last() += film else runs += mutableListOf(film)
        return runs.joinToString { "#%06x%s from %d ms, %d pictures".format(it[0].color and 0xFFFFFF, if (it[0].isCovered) " covered" else "", it[0].at - films[0].at, it.size) }
    }

    private fun middle(): Rect {
        val at = IntArray(2)
        return onMain { first.area.run { getLocationInWindow(at); Rect(at[0] + width / 2, at[1] + height / 2, at[0] + width / 2 + 1, at[1] + height / 2 + 1) } }
    }

    private fun look(ground: Ground) {
        val isNight = ground == Ground.Night
        modes.setApplicationNightMode(if (isNight) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
        eventually("its look") { true.takeIf { first.resources.configuration.isNightModeActive == isNight } }
        // A window that is made after a private one may begin private.
        val isPrivate = ground == Ground.Private
        if (onMain { first.showsPrivate } != isPrivate) first.goOver(isPrivate)
        first.clearForPage()
    }

    /** @return the films from the load on until the server lets go after [held] ms, and then until the page is drawn. */
    private fun loads(ground: Ground, path: String, site: SlowSite, held: Long): Pair<TabID, List<Film>> {
        look(ground)
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}$path", window = first.id, isPrivate = ground == Ground.Private) }
        val begin = SystemClock.uptimeMillis()
        val films = film(middle()) {
            if (SystemClock.uptimeMillis() - begin < held) return@film false
            site.letGo()
            onMain { services.browser().pages.tab(id)?.state?.value?.run { !isLoading && address != null } == true && covers(first) == 0 }
        }
        note("$ground $path: ${told(films)}")
        return id to films
    }

    private fun isGround(ground: Ground, color: Int): Boolean {
        val (red, green, blue) = listOf(Color.red(color), Color.green(color), Color.blue(color))
        // Neither the white nor the black of an empty view: each ground has its own tone.
        return when (ground) {
            Ground.Day -> red > 200 && red > blue + 8
            Ground.Night -> red < 40 && blue > green && green > red
            Ground.Private -> red in 8..40 && red == green && green == blue
        }
    }

    private fun neverAnythingBetween(ground: Ground, path: String) = SlowSite().use { site ->
        val (_, films) = loads(ground, path, site, held = 3_000)
        assertEquals("the page is there at last: ${told(films)}", PAGE, films.last().color)
        val others = films.filter { it.color != PAGE && !isGround(ground, it.color) }
        assertEquals("$ground $path: nothing but the ground and the page: ${told(films)}", emptyList<Int>(), others.map { it.color }.distinct())
    }

    @Test fun aSlowServerByDay() = neverAnythingBetween(Ground.Day, "/held")
    @Test fun aSlowServerByNight() = neverAnythingBetween(Ground.Night, "/held")
    @Test fun aSlowServerInPrivate() = neverAnythingBetween(Ground.Private, "/held")

    /** The page is there and cannot be drawn before its style is. */
    @Test fun aPageThatWaitsForItsStyleByDay() = neverAnythingBetween(Ground.Day, "/styled")
    @Test fun aPageThatWaitsForItsStyleByNight() = neverAnythingBetween(Ground.Night, "/styled")
    @Test fun aPageThatWaitsForItsStyleInPrivate() = neverAnythingBetween(Ground.Private, "/styled")

    /** A page that is there without its style, and whose own load stays open for good. It can be drawn once [SlowSite.letGo] gives it the style. */
    private fun SlowSite.opensForGood(ground: Ground): TabID {
        look(ground)
        val id = onMain { windows.store.open(url = "http://127.0.0.1:$port/open", window = first.id, isPrivate = ground == Ground.Private) }
        eventually("the page is there, not drawn") { true.takeIf { services.browser().pages.tab(id)?.state?.value?.title == "open" && covers(first) == 1 } }
        return id
    }

    /** Nothing but the ground, and then the page, while it goes on loading. */
    private fun endsWithThePage(what: String, ground: Ground, id: TabID, held: Long = 0, letGo: () -> Unit = {}) {
        val begin = SystemClock.uptimeMillis()
        val films = film(middle()) {
            if (SystemClock.uptimeMillis() - begin < held) return@film false
            letGo()
            onMain { covers(first) } == 0
        }
        note("$ground $what: ${told(films)}")
        assertTrue("it still loads", onMain { tab(id).state.value.isLoading })
        assertEquals("$ground $what: ${told(films)}", PAGE, films.last().color)
        assertEquals("$ground $what: nothing between: ${told(films)}", emptyList<Int>(), films.map { it.color }.filter { it != PAGE && !isGround(ground, it) }.distinct())
    }

    private fun aLoadThatNeverEnds(ground: Ground) = SlowSite().use { site ->
        endsWithThePage("never ends", ground, site.opensForGood(ground), held = 3_000, site::letGo)
    }

    /** So long the page is out of sight without its style. Nothing tells that nothing came. */
    private fun staysWithoutItsStyle() = SystemClock.sleep(1_500)

    /** @param isDrawnBehind the style comes while the other tab is shown, or only after the return */
    private fun aLoadThatNeverEndsBehindAnotherTab(ground: Ground, isDrawnBehind: Boolean) = SlowSite().use { site ->
        val id = site.opensForGood(ground)
        val other = onMain { windows.store.open(url = page("other"), window = first.id, isPrivate = ground == Ground.Private) }
        eventually("the other is drawn") { true.takeIf { said(other)?.name == "other" && covers(first) == 0 } }
        if (isDrawnBehind) {
            site.letGo()
            eventually("the page behind has its style") { true.takeIf { tab(id).state.value.title == "open, styled" } }
        } else staysWithoutItsStyle()
        onMain { windows.store.select(id) }
        endsWithThePage("behind another tab, drawn there: $isDrawnBehind", ground, id, held = if (isDrawnBehind) 0 else 2_500, site::letGo)
    }

    private fun aLoadThatNeverEndsWhilePlainIsAway(ground: Ground, isDrawnAway: Boolean) = SlowSite().use { site ->
        val id = site.opensForGood(ground)
        first.leave()
        // The page's timers rest while Plain is away, so its server tells.
        if (isDrawnAway) { site.letGo(); site.awaitStyleSent() } else staysWithoutItsStyle()
        comeToFront(first)
        endsWithThePage("Plain was away, its style came then: $isDrawnAway", ground, id, held = if (isDrawnAway) 0 else 2_500, site::letGo)
    }

    @Test fun aLoadThatNeverEndsByDay() = aLoadThatNeverEnds(Ground.Day)
    @Test fun aLoadThatNeverEndsInPrivate() = aLoadThatNeverEnds(Ground.Private)
    @Test fun behindAnotherTabByDay() = aLoadThatNeverEndsBehindAnotherTab(Ground.Day, isDrawnBehind = true)
    @Test fun behindAnotherTabInPrivate() = aLoadThatNeverEndsBehindAnotherTab(Ground.Private, isDrawnBehind = true)
    @Test fun backFromAnotherTabBeforeItIsDrawnByDay() = aLoadThatNeverEndsBehindAnotherTab(Ground.Day, isDrawnBehind = false)
    @Test fun backFromAnotherTabBeforeItIsDrawnInPrivate() = aLoadThatNeverEndsBehindAnotherTab(Ground.Private, isDrawnBehind = false)
    @Test fun whilePlainIsAwayByDay() = aLoadThatNeverEndsWhilePlainIsAway(Ground.Day, isDrawnAway = true)
    @Test fun whilePlainIsAwayInPrivate() = aLoadThatNeverEndsWhilePlainIsAway(Ground.Private, isDrawnAway = true)
    @Test fun backInPlainBeforeItIsDrawn() = aLoadThatNeverEndsWhilePlainIsAway(Ground.Day, isDrawnAway = false)

    /**
     * A load fails, and the next one's page waits for its style: the words go, and under them is the ground, never the engine's own error page. Each picture is read
     * all over: what is neither the ground nor the new page stands where Plain's words stood.
     *
     * @param isFirst false: a good page was there before the one that fails
     * @param next called on the main thread
     */
    private fun afterALoadThatFailed(
        ground: Ground, reason: LoadFailure, bad: (SlowSite) -> String, isFirst: Boolean = true, next: (SlowSite) -> String = { "http://127.0.0.1:${it.port}/styled" },
    ) = SlowSite().use { site ->
        look(ground)
        val begun = if (isFirst) bad(site) else "http://127.0.0.1:${site.port}/good"
        val id = onMain { windows.store.open(url = begun, window = first.id, isPrivate = ground == Ground.Private) }
        if (!isFirst) {
            eventually("the good page is drawn") { true.takeIf { services.browser().pages.tab(id)?.state?.value?.title == "good" && covers(first) == 0 } }
            onMain { tab(id).load(bad(site)) }
        }
        eventually("it fails", { "${services.browser().pages.tab(id)?.state?.value}" }) { true.takeIf { services.browser().pages.tab(id)?.state?.value?.run { failure?.reason == reason && !isLoading } == true } }
        val middle = middle()
        val place = onMain { Rect(middle).apply { inset(-first.area.width * 3 / 8, -first.area.height * 3 / 8) } }
        fun wordsOf(film: Film) = BooleanArray(film.dots.size) { !isGround(ground, film.dots[it]) }
        // The failure's page stands: words on the ground, and ten pictures alike.
        val words = film(place, WIDE, HIGH) { films ->
            films.size >= 10 && films.takeLast(10).all { it.dots.contentEquals(films.last().dots) } && wordsOf(films.last()).count { it } in 1..WIDE * HIGH / 2
        }.last()
        val isWord = wordsOf(words)
        assertTrue("$ground after $reason: some words on the ground, ${isWord.count { it }} dots", isWord.count { it } in 1..isWord.size / 2)
        onMain { tab(id).load(next(site)) }
        val begin = SystemClock.uptimeMillis()
        val films = film(place, WIDE, HIGH) {
            if (SystemClock.uptimeMillis() - begin < 2_500) return@film false
            site.letGo()
            onMain { tab(id).state.value.run { !isLoading && failure == null } && covers(first) == 0 }
        }
        val what = "$ground after $reason, first load $isFirst"
        note("$what: ${told(films)}")
        assertEquals("the page is there at last: ${told(films)}", PAGE, films.last().color)
        val others = films.flatMap { film -> film.dots.filterIndexed { at, color -> !isWord[at] && color != PAGE && !isGround(ground, color) } }
        assertEquals("$what: nothing between: ${told(films)}", emptyList<String>(), others.groupingBy { "#%06x".format(it and 0xFFFFFF) }.eachCount().entries.sortedByDescending { it.value }.take(5).map { "${it.key} ${it.value} dots" })
    }

    /** Two guards: here no page has come, so the ground stands by the rule of an empty tab too. The cases of a site that is not found and of Plain's own rules prove the other one. */
    private fun afterABadCertificate(ground: Ground) = FailedLoadsOnThePhoneTest.BadSite().use { afterALoadThatFailed(ground, LoadFailure.NotPrivate, { _ -> it.address }) }
    @Test fun afterABadCertificateByDay() = afterABadCertificate(Ground.Day)
    @Test fun afterABadCertificateInPrivate() = afterABadCertificate(Ground.Private)

    /** As by Open Anyway. */
    private fun afterPlainsOwnRules(ground: Ground) {
        val isPrivate = ground == Ground.Private
        fun address(site: SlowSite) = "http://127.0.0.1:${site.port}$STOPPED"
        try {
            afterALoadThatFailed(ground, LoadFailure.BlockedByPlain, ::address) {
                services.blocking.openedPages.set("127.0.0.1", isIn = true, isPrivate)
                address(it)
            }
        } finally {
            onMain { services.blocking.openedPages.set("127.0.0.1", isIn = false, isPrivate) }
        }
    }
    @Test fun afterPlainsOwnRulesByDay() = afterPlainsOwnRules(Ground.Day)
    @Test fun afterPlainsOwnRulesInPrivate() = afterPlainsOwnRules(Ground.Private)

    /** Here the engine's own error page lies under the words. */
    private fun afterASiteThatIsNotFound(ground: Ground, isFirst: Boolean) = afterALoadThatFailed(ground, LoadFailure.NotFound, { "http://nowhere.invalid/" }, isFirst)
    @Test fun afterASiteThatIsNotFoundByDay() = afterASiteThatIsNotFound(Ground.Day, isFirst = true)
    @Test fun afterASiteThatIsNotFoundInPrivate() = afterASiteThatIsNotFound(Ground.Private, isFirst = true)
    @Test fun afterAGoodPageAndASiteThatIsNotFoundByDay() = afterASiteThatIsNotFound(Ground.Day, isFirst = false)
    @Test fun afterAGoodPageAndASiteThatIsNotFoundInPrivate() = afterASiteThatIsNotFound(Ground.Private, isFirst = false)

    /** A finished page with nothing in it is shown as it is. */
    @Test fun aPageThatDrawsNothing() = SlowSite().use { site ->
        val (_, films) = loads(Ground.Day, "/bare", site, held = 0)
        assertTrue("within two seconds: ${told(films)}", films.first { !it.isCovered }.at - films.first().at < 2_000)
    }

    /** The ground has the look of its screen: at the turn from a regular tab to a private one and back, no picture shows the one's under the other. */
    @Test fun atTheTurnToPrivateAndBackEachGroundIsItsOwn() = SlowSite().use { site ->
        look(Ground.Day)
        fun open(isPrivate: Boolean) = windows.store.open(url = "http://127.0.0.1:${site.port}/styled", window = first.id, isPrivate = isPrivate)
        val regular = onMain { open(isPrivate = false) }
        fun grounds(turn: () -> Unit): List<Ground?> {
            val begin = SystemClock.uptimeMillis()
            var hasTurned = false
            val films = film(middle()) {
                val now = SystemClock.uptimeMillis() - begin
                if (!hasTurned && now > 500) { hasTurned = true; onMain(turn) }
                now > 2_000
            }
            note("the turn: ${told(films)}")
            return films.map { film -> listOf(Ground.Day, Ground.Private).firstOrNull { isGround(it, film.color) } }.fold(emptyList()) { runs, next -> if (runs.isNotEmpty() && runs.last() == next) runs else runs + next }
        }
        eventually("the page is there, not drawn") { true.takeIf { services.browser().pages.tab(regular)?.state?.value?.title?.startsWith("touched") == true } }
        assertEquals(listOf(Ground.Day, Ground.Private), grounds { val _ = open(isPrivate = true) })
        assertEquals(listOf(Ground.Private, Ground.Day), grounds { windows.store.select(regular) })
    }

    /** Nobody sees what is under the ground, so no finger, no key and no TalkBack reaches it. The view itself counts: a page that is not drawn yet hears of no finger anyway. */
    @Test fun nobodyReachesAPageUnderItsGround() = SlowSite().use { site ->
        look(Ground.Day)
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/styled", window = first.id) }
        eventually("the page is there, not drawn") { true.takeIf { services.browser().pages.tab(id)?.state?.value?.title?.startsWith("touched") == true } }
        var fingers = 0
        val view = onMain { (0 until first.area.childCount).map(first.area::getChildAt).single { it is WebView && it.visibility == View.VISIBLE } }
        onMain { view.setOnTouchListener { _, event -> false.also { if (event.actionMasked == MotionEvent.ACTION_DOWN) fingers++ } } }
        // The page counts them: a WebView gives its keys to no listener.
        fun press() {
            onMain { view.requestFocus() }
            checkOursInFront()
            val time = SystemClock.uptimeMillis()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) automation.injectInputEvent(KeyEvent(time, time, action, KeyEvent.KEYCODE_A, 0), true)
        }
        fun isReached() = onMain { view in ArrayList<View>().also(first.area::addChildrenForAccessibility) }
        fun tap() {
            val at = IntArray(2)
            val (x, y) = onMain { first.area.getLocationOnScreen(at); at[0] + first.area.width / 2f to at[1] + first.area.height / 2f }
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
        }
        tap()
        press()
        assertEquals("the ground lies there", 1, onMain { covers(first) })
        assertEquals("fingers and TalkBack under the ground", 0 to false, onMain { fingers } to isReached())
        site.letGo()
        eventually("the page is drawn") { true.takeIf { covers(first) == 0 && !tab(id).state.value.isLoading } }
        assertEquals("neither a finger nor a key", "touched 0", onMain { tab(id).state.value.title })
        tap()
        eventually("the same finger reaches the page that is seen") { true.takeIf { tab(id).state.value.title == "touched 1" } }
        press()
        eventually("and a key") { true.takeIf { tab(id).state.value.title == "touched 1, key 1" } }
        assertEquals("and the view, and TalkBack does", 1 to true, onMain { fingers } to isReached())
    }

    @Test fun behindTheOpenSearchThePageIsHiddenFromTalkBack() {
        first.open("heron")
        first.clearForPage()
        fun isHidden() = onMain { generateSequence<Any>(first.area) { (it as? View)?.parent }.any { (it as? View)?.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS } }
        assertEquals("the page alone", false, isHidden())
        onMain { val _ = first.field }
        assertEquals("under the search", true, isHidden())
        first.leaveField()
        assertEquals("and again", false, isHidden())
    }

    /** Holds the answer, or only the style, until the test lets go. */
    private class SlowSite : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val gate = CountDownLatch(1)
        private val end = CountDownLatch(1)
        private val styleSent = CountDownLatch(1)
        val port = socket.localPort

        fun letGo() = gate.countDown()

        fun awaitStyleSent() = check(styleSent.await(10, TimeUnit.SECONDS)) { "the style never went out" }

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { client.use { socket ->
                        val lines = socket.getInputStream().bufferedReader()
                        val path = lines.readLine()?.split(' ')?.getOrNull(1) ?: return@use
                        while (!lines.readLine().isNullOrEmpty()) Unit
                        val style = "html{background:#335577}"
                        val touches = "<script>let n = 0; document.title = 'touched 0'; addEventListener('pointerdown', () => document.title = 'touched ' + ++n, true); addEventListener('keydown', () => document.title += ', key 1', true)</script>"
                        val (kind, text) = when (path) {
                            "/held" -> "text/html" to "<!doctype html><title>held</title><style>$style</style><p>Heron"
                            "/good" -> "text/html" to "<!doctype html><title>good</title><style>html{background:#775533}</style><p>Heron"
                            "/styled", STOPPED -> "text/html" to "<!doctype html>$touches<link rel=stylesheet href=/style.css><p>Heron"
                            "/open" -> "text/html" to "<!doctype html><title>open</title><link rel=stylesheet href=/style.css onload=\"document.title = 'open, styled'\"><p>Heron"
                            "/bare" -> "text/html" to "<!doctype html><title>bare</title>"
                            "/style.css" -> "text/css" to style
                            else -> "text/plain" to ""
                        }
                        if (path == "/held" || path == "/style.css") gate.await(30, TimeUnit.SECONDS)
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: $kind\r\nContent-Length: ${text.length + if (path == "/open") 1_000 else 0}\r\nConnection: close\r\n\r\n$text".toByteArray())
                        if (path == "/style.css") styleSent.countDown()
                        if (path == "/open") end.await(60, TimeUnit.SECONDS)
                    } } }
                }
            }
        }

        override fun close() {
            gate.countDown()
            end.countDown()
            socket.close()
        }
    }

    private companion object {
        const val PAGE = 0xFF335577.toInt()

        /** The dots of a picture that is read all over. */
        const val WIDE = 48
        const val HIGH = 96

        /** In the list of pages, on every site. */
        const val STOPPED = "/popunder_1"
    }
}

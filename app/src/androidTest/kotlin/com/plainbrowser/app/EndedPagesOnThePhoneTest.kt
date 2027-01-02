package com.plainbrowser.app

import android.app.UiModeManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.crashReloadLimit
import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.shell.R as Shell
import java.io.File
import java.util.Collections
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The process of the pages ends, as a fault in it or Android would end it (docs/plan/02, WE-004). */
@RunWith(AndroidJUnit4::class)
class EndedPagesOnThePhoneTest : PagesTest(hasFieldSheet = false) {
    private val sentence get() = first.findViewById<TextView>(Shell.id.pageStateMessage)?.text?.toString()
    private fun web(view: View): WebView? = view as? WebView ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { web(group.getChildAt(it)) } }
    private fun site(name: String) = HapticsOnThePhoneTest.Site("<!doctype html><title>$name</title><body style='background:#355'>$name")

    /** The one on screen: behind it a page of the same process may lie. */
    private fun ends(what: String) = onMain { endsNow(what) }
    private fun endsNow(what: String) = assertTrue(what, checkNotNull(web(checkNotNull(first.web) { "$what: no page" })).webViewRenderProcess!!.terminate())

    private fun isThere(what: String, id: TabID, site: HapticsOnThePhoneTest.Site, times: Int) {
        eventually(what, { "$sentence, asked ${site.asked.get()} times, ${tab(id).state.value}" }) { true.takeIf { site.asked.get() == times && first.web != null && tab(id).state.value.run { !isLoading && title.isNotEmpty() } } }
        assertNull("$what: nothing stands over it", onMain { sentence })
    }

    private fun opens(site: HapticsOnThePhoneTest.Site): TabID {
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = first.id) }
        isThere("the page", id, site, times = 1)
        return id
    }

    @Test fun aPageOnScreenComesBackTwiceAndThenSaysThatItStopped(): Unit = site("heron").use { heron ->
        site("ibis").use { ibis ->
            val hidden = opens(ibis)
            val id = opens(heron)
            first.leaveField()
            repeat(FixedChoices.crashReloadLimit) {
                ends("end $it")
                isThere("back by itself after end $it", id, heron, times = it + 2)
            }
            ends("the last end")
            val message = first.getString(Words.string.s_this_page_stopped_working_2ffc768d)
            eventually("it says so", { "$sentence" }) { true.takeIf { sentence == message } }
            onMain {
                assertEquals("no page under it", emptyList<WebView>(), pages(first).mapNotNull(::web))
                assertEquals(first.getString(Words.string.s_reload_bdc090ec), first.findViewById<TextView>(Shell.id.pageStateButton).text.toString())
                assertFalse("the pill has no Reload of its own", first.findViewById<View>(Shell.id.browserReload)?.isShown == true)
            }
            isSeen("ended")
            assertEquals("a hidden tab waits until somebody shows it", 1, ibis.asked.get())
            onMain { windows.store.select(hidden) }
            isThere("the other tab", hidden, ibis, times = 2)
            onMain { windows.store.select(id) }
            eventually("it still says so", { "$sentence" }) { true.takeIf { sentence == message } }
            assertEquals(FixedChoices.crashReloadLimit + 1, heron.asked.get())
            onMain { assertTrue(first.findViewById<View>(Shell.id.pageStateButton).performClick()) }
            isThere("after Reload", id, heron, times = FixedChoices.crashReloadLimit + 2)
        }
    }

    /** A light page at night: first the suggestion to darken it is there as it ends, then its new look is fading in. */
    @Test fun nothingOfThePagesLookStandsOverTheMessage() {
        val message = first.getString(Words.string.s_this_page_stopped_working_2ffc768d)
        val words = "<p>A heron stands in the shallow water and waits.</p>".repeat(30)
        val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
        val fades = Collections.synchronizedList(ArrayList<String>())
        val own = Signposter.sink
        fun card() = first.findViewById<View>(Shell.id.pageAppearanceSuggestion)?.takeIf { it.isShown }
        fun forget() {
            onMain { services.siteChoices.pageAppearances.set(HERE, null) }
            runBlocking { val _ = services.settings.update { it.copy(pageAppearance = null) } }
        }
        eventually("what was asked before is known") { true.takeIf { services.looks.areLoaded } }
        forget()
        try {
            modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_YES)
            eventually("night") { true.takeIf { first.resources.configuration.isNightModeActive } }
            HapticsOnThePhoneTest.Site("<!doctype html><meta name=viewport content='width=device-width'><title>white</title><style>body { background: #fff; color: #111 }</style>$words").use { site ->
                val id = opens(site)
                first.clearForPage()
                repeat(FixedChoices.crashReloadLimit) {
                    // The page that comes is offered again, as if nobody had been asked.
                    onMain { services.looks.record = services.looks.record.copy(state = DarkPagesSuggestion.NeverAsked) }
                    ends("end $it")
                    isThere("back after end $it", id, site, times = it + 2)
                }
                eventually("the suggestion") { card() }
                ends("under the suggestion")
                eventually("the message, and no suggestion", { "$sentence, ${card()}" }) { true.takeIf { sentence == message && card() == null } }
                onMain { assertTrue(first.findViewById<View>(Shell.id.pageStateButton).performClick()) }
                isThere("after Reload", id, site, times = FixedChoices.crashReloadLimit + 2)
                Signposter.install(object : SignpostSink by own {
                    override val isRecording get() = true
                    override fun begin(name: String, cookie: Int) { if (name == FADE) fades += "begin"; if (own.isRecording) own.begin(name, cookie) }
                    override fun end(name: String, cookie: Int, detail: String?) { if (name == FADE) fades += "end"; if (own.isRecording) own.end(name, cookie, detail) }
                })
                onMain {
                    first.look!!.choose(PageAppearance.Dark, HERE, isPrivate = false)
                    assertEquals("the new look is on its way", listOf("begin"), fades.toList())
                    endsNow("in the fade")
                }
                val atTheMessage = eventually("the message after the fade", { "$sentence, $fades" }) { fades.toList().takeIf { sentence == message } }
                assertEquals("the fade is over before the message comes", listOf("begin", "end"), atTheMessage)
                onMain { assertEquals(null, card()) }
                isSeen("ended-in-the-fade")
            }
        } finally {
            Signposter.install(own)
            modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
            forget()
        }
    }

    /** Android ends it while nobody looks. */
    @Test fun aPageThatEndedUnseenComesAtTheReturn(): Unit = site("heron").use { site ->
        val id = opens(site)
        first.leaveField()
        val process = onMain { web(first.web!!)!!.webViewRenderProcess!! }
        first.leave()
        onMain { assertTrue(process.terminate()) }
        eventually("its view is gone") { true.takeIf { pages(first).isEmpty() } }
        assertEquals("nobody sees it", 1, site.asked.get())
        comeToFront(first)
        isThere("at the return", id, site, times = 2)
    }

    /** The message is on the glass, and nothing lies over it: its button has its own colour there, beside its words. */
    private fun isSeen(name: String) {
        val began = SystemClock.uptimeMillis()
        val (x, y) = onMain {
            val at = IntArray(2)
            first.findViewById<View>(Shell.id.pageStateButton).run { getLocationOnScreen(at); at[0] + (6 * resources.displayMetrics.density).toInt() to at[1] + height / 2 }
        }
        val blue = onMain { Palette.accent[Look.of(first)] }
        var seen = 0
        val picture = waitFor {
            automation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)?.takeIf { now ->
                seen = now.getPixel(x, y)
                listOf<(Int) -> Int>(Color::red, Color::green, Color::blue).all { abs(it(seen) - it(blue)) < 6 }
            }
        }
        note("$name: on the glass ${SystemClock.uptimeMillis() - began} ms after it was said")
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "stopped").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { (picture?.let { atRest() } ?: automation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$name: its button is ${Integer.toHexString(blue)}, and there is ${Integer.toHexString(seen)}", picture != null)
    }

    /** The clock's colour and the line of the load change a moment later. Null: it does not come to rest. */
    private fun atRest(): Bitmap? {
        var last: Bitmap? = null
        var since = 0L
        return waitFor {
            val now = automation.takeScreenshot()
            if (last?.sameAs(now) != true) since = SystemClock.uptimeMillis()
            last = now
            now.takeIf { SystemClock.uptimeMillis() - since > 500 }
        }
    }

    private companion object {
        const val HERE = "127.0.0.1"
        const val FADE = "page.darkPagesCrossfade"
    }
}

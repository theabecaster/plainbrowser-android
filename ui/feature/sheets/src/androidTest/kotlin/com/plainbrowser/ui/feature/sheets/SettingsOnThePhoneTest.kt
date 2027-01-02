package com.plainbrowser.ui.feature.sheets

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.Bundle
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.core.browsercore.PrivacyReportSummary.Entry
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.WindowMemory
import com.plainbrowser.core.browsercore.WindowValues
import com.plainbrowser.core.storage.StoredSettings
import com.plainbrowser.ui.designsystem.PlainWindow
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsOnThePhoneTest : ScreenOnThePhone("settings", rows = "settings.searchEngine") {
    private class Source : SettingsSource {
        override val current = MutableStateFlow<StoredSettings?>(StoredSettings())
        @Volatile var fails = false
        /** As long as there is nothing, the store is still being read. */
        override suspend fun load() { val _ = current.first { it != null } }
        override suspend fun update(change: (BrowserSettings) -> BrowserSettings) {
            if (fails) throw IOException()
            val next = change(current.value!!.settings)
            current.value = StoredSettings(next, next.searchEngine.takeIf { it.isCustom } ?: current.value!!.customEngine)
        }
    }

    private val source = Source()
    private val offers = MutableStateFlow(true)
    private var clears = 0
    private var left = CompletableDeferred<Boolean>()
    private var clear: ClearModel? = ClearModel(scope, { clears++; left.await() }, { asked += "cleared" })
    private val stopped = MutableStateFlow(0)
    private val report = object : PrivacyReportStore {
        override suspend fun report() = stopped.value.let { if (it == 0) PrivacyReportSummary.empty else PrivacyReportSummary(it, 1, listOf(Entry("ads.example", 1)), listOf(Entry("news.example", it))) }
        override fun changes() = stopped.map { 0 }
    }
    private val about = AboutPlain("Plain", "1.0", "42", "https://source.example/", "https://plain.example/privacy", "https://plain.example/terms", "https://plain.example/support")
    private val does = object : SettingsActions {
        override fun open(url: String) { asked += "open $url" }
        override fun askForBrowserRole() { asked += "browser" }
        override fun done() { asked += "done" }
    }
    private fun inSheet(isDark: Boolean = false, isPrivate: Boolean = false, language: String = "en-US", fontScale: Float = 1f, test: (ComponentActivity) -> Unit) =
        inSheet(isDark, isPrivate, language, fontScale, { place, menu -> settingsSheet(Kept(place, memory), "settings", menu, SettingsModel(source, scope), PrivacyReportModel(report, scope), about, offers, does, clear) }, test)

    /** What a window keeps for its next Activity. */
    private class Kept(place: Context, override val values: WindowValues) : ContextWrapper(place), PlainWindow {
        override val firstFrame = FirstFrame().apply { drawn() }
    }
    private var memory = aWindow()
    private fun aWindow() = WindowMemory().values(UUID.randomUUID(), isPrivate = false)

    private fun pressId(id: String) = check(waitFor(id) { byId(id).firstOrNull() }.presses().performAction(AccessibilityNodeInfo.ACTION_CLICK)) { id }
    /** A sign without an end has no range, only its class. */
    private fun AccessibilityNodeInfo.turns() = all().any { "${it.className}" == "android.widget.ProgressBar" }
    private fun isThere(id: String) = until(id) { byId(id).isNotEmpty() }
    private fun isGone(id: String) = until("$id gone") { byId(id).isEmpty() }
    private fun chosen() = stored().searchEngine
    private fun stored() = source.current.value!!.settings
    /** On a low screen the first and the last rows stand past its edges. */
    private fun rolls(action: Int) { val _ = nodes().firstOrNull { it.isScrollable }?.performAction(action); frames() }
    private fun type(text: String) = check(waitFor("the field") { byId("settings.customEngine").firstOrNull() }.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    ))

    @Test fun aRowSaysWhatItStandsAtAndBackLeadsToIt() = inSheet { _ ->
        assertTrue(byId("settings.searchEngine").single().all().any { "${it.text}" == "Google" })
        pressId("settings.searchEngine")
        isThere("settings.engine.kagi")
        isGone("settings.about")
        pressId("settings.engine.kagi")
        until("chosen") { chosen() == SearchEngine.kagi }
        until("marked, and no other") { SearchEngine.catalog.filter { byId("settings.engine.${it.id}").firstOrNull()?.isChecked == true } == listOf(SearchEngine.kagi) }
        pressId("BackButton")
        until("the new name") { byId("settings.searchEngine").firstOrNull()?.all()?.any { "${it.text}" == "Kagi" } == true }
        isGone("settings.engine.kagi")
        pressId("sheetDone")
        assertEquals(listOf("done"), onMain { asked.toList() })
    }

    @Test fun anAddressIsTakenOrSaysWhatItLacks() = inSheet { activity ->
        pressId("settings.searchEngine")
        isThere("settings.engine.google")
        rolls(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        until("the button waits for an address") { byId("settings.useCustomEngine").firstOrNull()?.isEnabled == false }
        type("wiki.example/find?q=")
        pressId("settings.useCustomEngine")
        has("Add %s where the search words go.")
        frames()
        picture(activity, "problem")
        assertEquals(SearchEngine.google, chosen())
        type("wiki.example/find?q=%s")
        hasNot("Add %s where the search words go.")
        pressId("settings.useCustomEngine")
        until("taken") { chosen().run { isCustom && template == "https://wiki.example/find?q=%s" } }
        isThere("settings.engine.custom")
        frames()
        picture(activity, "own-engine")
        // The screen is made anew, and the field has what was left in it.
        type("heron.example/")
        pressId("BackButton")
        pressId("settings.searchEngine")
        isThere("settings.engine.google")
        rolls(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        until("the words") { "${byId("settings.customEngine").firstOrNull()?.text}" == "heron.example/" }
    }

    /** The sentence that says it stands where the keyboard was. */
    @Test fun doneTakesTheKeyboardAwayFromWhatAnAddressLacks() {
        for (scale in listOf(1f, 2f)) {
            memory = aWindow()
            saysWhatItLacks(scale)
        }
    }

    private fun saysWhatItLacks(scale: Float) = inSheet(fontScale = scale) { activity ->
        fun hasKeyboard() = onMain { activity.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        pressId("settings.searchEngine")
        isThere("settings.engine.google")
        until("the field") { byId("settings.customEngine").isNotEmpty().also { if (!it) rolls(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) } }
        type("wiki.example/find?q=")
        fun field() = byId("settings.customEngine").single()
        Rect().also(field()::getBoundsInScreen).run { tapOn(centerX(), centerY()) }
        until("the keyboard") { hasKeyboard() }
        frames()
        assertTrue(field().performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id))
        until("the keyboard goes") { !hasKeyboard() }
        frames()
        picture(activity, "problem-done-$scale")
        has("Add %s where the search words go.")
        // What the edge cuts ends at the edge.
        val end = onMain { activity.window.decorView.height }
        val said = Rect().also(words("Add %s where the search words go.").single()::getBoundsInScreen)
        assertTrue("text $scale: $said is whole over $end", said.bottom < end)
    }

    /** There is one engine of one's own. It may have a built-in one's name and address, and stays another row. */
    @Test fun onesOwnEngineMayBeLikeABuiltInOne() {
        val own = SearchEngine.custom("Google", SearchEngine.google.template)
        source.current.value = StoredSettings(BrowserSettings(searchEngine = own), own)
        inSheet { _ ->
            fun marked() = (SearchEngine.catalog + own).map { it.id }.filter { byId("settings.engine.$it").firstOrNull()?.isChecked == true }
            pressId("settings.searchEngine")
            until("only one's own is marked") { marked() == listOf("custom") }
            isThere("settings.engine.google")
            rolls(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            type("wiki.example/find?q=%s")
            pressId("settings.useCustomEngine")
            until("the second in place of the first") { byId("settings.engine.custom").singleOrNull()?.all()?.any { "${it.text}" == "wiki.example" } == true }
            rolls(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            pressId("settings.engine.google")
            until("only Google is marked") { marked() == listOf("google") }
            isThere("settings.engine.custom")
        }
    }

    /** Another window goes on stopping trackers while the sheet is open. */
    @Test fun thePrivacyReportSaysHowManyAndLeadsToTheDays() = inSheet { _ ->
        fun says(words: String) = until(words) { byId("settings.privacyReport").firstOrNull()?.all()?.any { "${it.text}" == words } == true }
        says("0 trackers")
        stopped.value = 3
        says("3 trackers")
        pressId("settings.privacyReport")
        has("news.example")
        isGone("settings.about")
        stopped.value = 4
        has("4 trackers")
        pressId("BackButton")
        isThere("settings.about")
        stopped.value = 1
        says("1 tracker")
    }

    @Test fun theAppearanceIsPickedFromAMenu() = inSheet { activity ->
        pressId("settings.appearance")
        has("Dark")
        frames()
        picture(activity, "appearance")
        press("Dark")
        until("chosen") { stored().appearance == Appearance.Dark }
    }

    @Test fun theLookOfPagesIsPickedFromAMenu() = inSheet { activity ->
        assertEquals("nobody chose yet", listOf("Page Appearance", "Original"), words("settings.pageAppearance"))
        pressId("settings.pageAppearance")
        has("Dark")
        frames()
        picture(activity, "page-appearance")
        press("Dark")
        until("chosen") { stored().pageAppearance == PageAppearance.Dark }
        assertEquals("Plain's own stays", Appearance.System, stored().appearance)
    }

    @Test fun aChoiceThatFailsSaysSo() = inSheet { _ ->
        source.fails = true
        pressId("settings.searchEngine")
        pressId("settings.engine.bing")
        has("Plain couldn't save that change. Try again.")
        press("OK")
        hasNot("Plain couldn't save that change. Try again.")
        // Between the two windows there is none to look at.
        isThere("settings.engine.google")
        assertFalse(byId("settings.engine.bing").first().isChecked)
        assertTrue(byId("settings.engine.google").first().isChecked)
    }

    @Test fun theBrowserIsOfferedWhileItCanBeChosen() = inSheet { activity ->
        pressId("settings.defaultBrowser")
        assertEquals(listOf("browser"), onMain { asked.toList() })
        onMain { offers.value = false }
        isGone("settings.defaultBrowser")
        frames()
        picture(activity, "is-browser")
        onMain { offers.value = true }
        isThere("settings.defaultBrowser")
    }

    @Test fun nothingCanBeChosenBeforeTheSettingsAreRead() {
        source.current.value = null
        inSheet { activity ->
            fun words(id: String) = byId(id).single().all().mapNotNull { it.text?.toString() }.toList()
            for ((id, name) in listOf("settings.searchEngine" to "Search Engine", "settings.appearance" to "Appearance")) {
                assertFalse(id, byId(id).single().isEnabled)
                assertEquals("no value that nobody has read", listOf(name), words(id))
            }
            picture(activity, "unread")
            source.current.value = StoredSettings(BrowserSettings(searchEngine = SearchEngine.kagi))
            until("read") { byId("settings.searchEngine").firstOrNull()?.run { isEnabled && all().any { "${it.text}" == "Kagi" } } == true }
            assertTrue(byId("settings.appearance").single().isEnabled)
            assertEquals(listOf("Appearance", "System"), words("settings.appearance"))
        }
    }

    @Test fun aboutSaysTheVersionAndOpensItsPages() = inSheet { activity ->
        pressId("settings.about")
        has("Version 1.0 (42)")
        frames()
        picture(activity, "about")
        for (id in listOf("aboutSource", "aboutPrivacy", "aboutTerms", "aboutSupport")) pressId(id)
        assertEquals(listOf(about.sourceCode, about.privacyPolicy, about.terms, about.support).map { "open $it" }, onMain { asked.toList() })
    }

    // --- Pictures ---

    /** The iPhone's 52, whatever sign stands in the row. */
    @Test fun aRowWithASignIsAsHighAsOneWithout() = inSheet { activity ->
        fun high(id: String) = Rect().also(waitFor(id) { byId(id).firstOrNull() }.presses()::getBoundsInScreen).height() / activity.resources.displayMetrics.density
        assertEquals("before its name", 52f, high("settings.about"), 0.7f)
        pressId("settings.about")
        isThere("aboutSource")
        assertEquals("at its end", 52f, high("aboutPrivacy"), 0.7f)
    }

    @Test fun theClearAsksFirstAndRunsOnce() = inSheet { _ ->
        pressId("settings.clear")
        has("Removes history, the Downloads list, cookies and website data. Files, tabs, favorites and your reading list stay.")
        assertEquals("only asked", 0, onMain { clears })
        pressId("settings.clearNow")
        until("it runs, and the row waits") { onMain { clears } == 1 && byId("settings.clear").firstOrNull()?.isEnabled == false }
        until("the turning sign") { byId("settings.clear").firstOrNull()?.turns() == true }
        assertEquals("not said before it is done", emptyList<String>(), onMain { asked.toList() })
        onMain { val _ = left.complete(true) }
        until("the row is there again") { byId("settings.clear").firstOrNull()?.run { isEnabled && !turns() } == true }
        assertEquals(listOf("cleared"), onMain { asked.toList() })
    }

    @Test fun aTouchBesideTheQuestionClearsNothing() = inSheet { activity ->
        pressId("settings.clear")
        isThere("settings.clearNow")
        frames()
        val window = onMain { activity.window.decorView.run { width to height } }
        // Under the row: the question stands over it.
        tapOn(window.first / 2, window.second * 9 / 10)
        isGone("settings.clearNow")
        frames()
        assertEquals(0, onMain { clears })
        pressId("settings.clear")
        isThere("settings.clearNow")
    }

    @Test fun aClearThatLeavesSomethingSaysSoOnce() = inSheet { activity ->
        val said = "Plain couldn't clear everything. Try again."
        pressId("settings.clear")
        pressId("settings.clearNow")
        until("it runs") { onMain { clears } == 1 }
        onMain { val _ = left.complete(false) }
        has(said)
        frames()
        picture(activity, "clear-failed")
        press("OK")
        hasNot(said)
        assertEquals(emptyList<String>(), onMain { asked.toList() })
        assertTrue(byId("settings.clear").single().isEnabled)
    }

    /** Each [inSheet] is a window of its own, as when Settings is closed, or Android makes its window anew. */
    @Test fun aClearGoesOnWithoutItsSheetAndTheNextOneShowsIt() {
        inSheet { _ ->
            pressId("settings.clear")
            pressId("settings.clearNow")
            until("it runs") { onMain { clears } == 1 }
        }
        inSheet { _ ->
            until("it still runs") { byId("settings.clear").firstOrNull()?.run { !isEnabled && turns() } == true }
            onMain { val _ = left.complete(true) }
            until("the row is there again") { byId("settings.clear").firstOrNull()?.isEnabled == true }
        }
        assertEquals(1, onMain { clears })
        assertEquals(listOf("cleared"), onMain { asked.toList() })
    }

    @Test fun whatFailedWithoutItsSheetIsSaidInTheNextOneAndOnlyThere() {
        val said = "Plain couldn't clear everything. Try again."
        inSheet { _ ->
            pressId("settings.clear")
            pressId("settings.clearNow")
            until("it runs") { onMain { clears } == 1 }
        }
        onMain { val _ = left.complete(false) }
        inSheet { _ ->
            has(said)
            press("OK")
            hasNot(said)
        }
        inSheet { _ ->
            isThere("settings.clear")
            frames()
            assertEquals(0, words(said).size)
        }
    }

    /** The second window lies over the first, whose Settings stays open. */
    @Test fun oneClearForTwoWindowsAndOneOfThemSaysThatItFailed() = inSheet { _ ->
        val said = "Plain couldn't clear everything. Try again."
        pressId("settings.clear")
        pressId("settings.clearNow")
        until("it runs") { onMain { clears } == 1 }
        inSheet { _ ->
            val row = waitFor("it runs here too") { byId("settings.clear").firstOrNull()?.takeIf { row -> row.turns() } }
            assertFalse(row.isEnabled)
            val at = Rect().also(row::getBoundsInScreen)
            tapOn(at.centerX(), at.centerY())
            frames()
            assertEquals("no question for a second one", 0, byId("settings.clearNow").size)
            onMain { val _ = left.complete(false) }
            until("the row is there again") { byId("settings.clear").firstOrNull()?.isEnabled == true }
            frames()
            assertEquals("the other window says it", 0, words(said).size)
            // Nobody has read it there, and a finger asks here.
            pressId("settings.clear")
            has(said)
            assertEquals("no question before it is read", 0, byId("settings.clearNow").size)
            press("OK")
            hasNot(said)
            pressId("settings.clear")
            isThere("settings.clearNow")
        }
        isThere("settings.clear")
        frames()
        assertEquals("read in the other one", 0, words(said).size)
        assertEquals(1, onMain { clears })
    }

    /** Another window has answered the same question. */
    @Test fun aQuestionGoesAsAClearBegins() = inSheet { _ ->
        pressId("settings.clear")
        isThere("settings.clearNow")
        onMain { clear!!.start("another window") }
        isGone("settings.clearNow")
        assertEquals(1, onMain { clears })
        onMain { val _ = left.complete(true) }
        until("the row is there again") { byId("settings.clear").firstOrNull()?.isEnabled == true }
        frames()
        assertEquals("it does not come back", 0, byId("settings.clearNow").size)
    }

    /** It was over before this window drew again, so nothing was ever seen to run. */
    @Test fun aQuestionGoesAlsoWhenTheClearIsOverAtOnce() {
        clear = ClearModel(CoroutineScope(Dispatchers.Unconfined), { clears++; true })
        inSheet { _ ->
            pressId("settings.clear")
            isThere("settings.clearNow")
            onMain { clear!!.start("another window") }
            assertEquals(1, onMain { clears })
            isGone("settings.clearNow")
            pressId("settings.clear")
            isThere("settings.clearNow")
        }
    }

    /** The same window with its next Activity. */
    @Test fun aWindowMadeAnewAsksOnlyWhatIsStillOpen() {
        clear = ClearModel(CoroutineScope(Dispatchers.Unconfined), { clears++; true })
        lateinit var old: ComponentActivity
        inSheet { activity ->
            old = activity
            pressId("settings.clear")
            isThere("settings.clearNow")
        }
        // As when Android makes it anew: the next one comes once this one has ended.
        until("its end") { onMain { old.isDestroyed } }
        // The control: without a clear the question is there again.
        inSheet { activity ->
            old = activity
            isThere("settings.clearNow")
        }
        until("its end") { onMain { old.isDestroyed } }
        onMain { clear!!.start("another window") }
        inSheet { _ ->
            isThere("settings.clear")
            frames()
            assertEquals(0, byId("settings.clearNow").size)
        }
        assertEquals(1, onMain { clears })
    }

    /** As long as something that it has to clear cannot be cleared. */
    @Test fun withoutAClearThereIsNoRow() {
        clear = null
        inSheet { _ ->
            isThere("settings.about")
            assertEquals(0, byId("settings.clear").size)
        }
    }

    @Test fun theClearsQuestion() = clearing(isDark = false, "clear")
    @Test fun theClearsQuestionAtNight() = clearing(isDark = true, "clear-dark")

    private fun clearing(isDark: Boolean, name: String) = inSheet(isDark) { activity ->
        pressId("settings.clear")
        isThere("settings.clearNow")
        frames()
        picture(activity, "$name-question")
        pressId("settings.clearNow")
        until("it runs") { onMain { clears } == 1 }
        frames()
        picture(activity, "$name-runs", turns = true)
    }

    @Test fun day() = inSheet { picture(it, "day") }
    @Test fun night() = inSheet(isDark = true) { picture(it, "night") }
    @Test fun coal() = inSheet(isPrivate = true) { picture(it, "private") }
    @Test fun spanish() = inSheet(language = "es-ES") { picture(it, "spanish") }
    @Test fun largeText() = inSheet(fontScale = 2f) { picture(it, "large-text") }
    @Test fun engines() = inSheet { activity ->
        pressId("settings.searchEngine")
        isThere("settings.engine.google")
        frames()
        picture(activity, "engines")
    }
    @Test fun enginesInLargeText() = inSheet(isDark = true, fontScale = 2f) { activity ->
        pressId("settings.searchEngine")
        isThere("settings.engine.google")
        frames()
        picture(activity, "engines-large")
    }
}

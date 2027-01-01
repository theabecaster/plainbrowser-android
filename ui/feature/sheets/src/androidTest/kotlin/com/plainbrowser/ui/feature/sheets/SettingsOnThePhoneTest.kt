package com.plainbrowser.ui.feature.sheets

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.core.browsercore.PrivacyReportSummary.Entry
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.storage.StoredSettings
import java.io.IOException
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
        inSheet(isDark, isPrivate, language, fontScale, { place, menu -> settingsSheet(place, "settings", menu, SettingsModel(source, scope), PrivacyReportModel(report, scope), about, offers, does) }, test)

    private fun pressId(id: String) = check(waitFor(id) { byId(id).firstOrNull() }.presses().performAction(AccessibilityNodeInfo.ACTION_CLICK)) { id }
    private fun isThere(id: String) = until(id) { byId(id).isNotEmpty() }
    private fun isGone(id: String) = until("$id gone") { byId(id).isEmpty() }
    private fun chosen() = stored().searchEngine
    private fun stored() = source.current.value!!.settings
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
        until("the words") { "${byId("settings.customEngine").firstOrNull()?.text}" == "heron.example/" }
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
            type("wiki.example/find?q=%s")
            pressId("settings.useCustomEngine")
            until("the second in place of the first") { byId("settings.engine.custom").singleOrNull()?.all()?.any { "${it.text}" == "wiki.example" } == true }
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

    @Test fun aChoiceThatFailsSaysSo() = inSheet { _ ->
        source.fails = true
        pressId("settings.searchEngine")
        pressId("settings.engine.bing")
        has("Plain couldn't save that change. Try again.")
        press("OK")
        hasNot("Plain couldn't save that change. Try again.")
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

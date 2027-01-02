package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.SearchEngine.TemplateProblem
import com.plainbrowser.core.browsercore.TabLayout
import com.plainbrowser.core.storage.StoredSettings
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SettingsModelTests.swift, for the settings that this screen has. */
class SettingsModelTests {
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    @After fun end() = scope.cancel()

    /** As the app's store: a choice counts at once, and is written after the one before it. */
    private inner class Source(var kept: StoredSettings = StoredSettings(), private var isRead: Boolean = false) : SettingsSource {
        override val current = MutableStateFlow(kept.takeIf { isRead })
        var fails = false
        var failsOnce = false
        /** The next change ends when this does. */
        var gate: CompletableDeferred<Unit>? = null
        private val turn = Mutex()
        private val onTheirWay = ArrayList<(BrowserSettings) -> BrowserSettings>()
        private fun StoredSettings.with(change: (BrowserSettings) -> BrowserSettings) = change(settings).let { next -> StoredSettings(next, next.searchEngine.takeIf { it.isCustom } ?: customEngine) }
        fun tell() { if (isRead) current.value = onTheirWay.fold(kept) { all, change -> all.with(change) } }
        override suspend fun load() {
            if (fails) return
            isRead = true
            tell()
        }
        override suspend fun update(change: (BrowserSettings) -> BrowserSettings) {
            onTheirWay += change
            tell()
            try {
                turn.withLock {
                    gate?.also { gate = null }?.await()
                    if (fails || failsOnce.also { failsOnce = false }) throw IOException()
                    kept = kept.with(change)
                    val _ = onTheirWay.remove(change)
                }
            } finally {
                val _ = onTheirWay.remove(change)
                tell()
            }
        }
    }

    private var picks = 0
    private var refusals = 0
    private fun loaded(source: Source) = SettingsModel(source, scope, { picks++ }, { refusals++ }).apply { load() }
    private val SettingsModel.now get() = state.value
    private val wiki = SearchEngine.custom("wiki.example", "https://wiki.example/?q=%s")

    @Test fun nothingCanBeChosenBeforeTheyAreRead() {
        val source = Source(StoredSettings(BrowserSettings(searchEngine = SearchEngine.kagi)))
        val model = SettingsModel(source, scope)
        model.choose(SearchEngine.bing)
        model.choose(Appearance.Dark)
        assertNull(model.useTyped("wiki.example/?q=%s"))
        assertEquals(SettingsState(), model.now)
        assertEquals(SearchEngine.kagi, source.kept.settings.searchEngine)
        model.load()
        assertEquals(SearchEngine.kagi to true, model.now.settings.searchEngine to model.now.isLoaded)
    }

    @Test fun aChoiceShowsAtOnceAndIsSavedAlone() {
        val source = Source()
        val model = loaded(source)
        val gate = CompletableDeferred<Unit>().also { source.gate = it }
        model.choose(SearchEngine.bing)
        assertEquals(SearchEngine.bing, model.now.settings.searchEngine)
        assertEquals(1, picks)
        // Another window changes another setting meanwhile.
        source.kept = StoredSettings(BrowserSettings(tabLayout = TabLayout.Right))
        val _ = gate.complete(Unit)
        assertEquals(BrowserSettings(searchEngine = SearchEngine.bing, tabLayout = TabLayout.Right), source.kept.settings)
        assertEquals(source.kept.settings, model.now.settings)
        model.choose(SearchEngine.bing)
        assertEquals("the same one again is none", 1, picks)
        model.choose(Appearance.Dark)
        assertEquals(Appearance.Dark, source.kept.settings.appearance)
    }

    /** Nobody has chosen one until the first pick, and the pick of what shows already is one: it answers the suggestion. */
    @Test fun theLookOfPagesIsAChoiceOnlyOncePicked() {
        val source = Source()
        val model = loaded(source)
        assertEquals(null, model.now.settings.pageAppearance)
        model.choose(PageAppearance.Off)
        assertEquals(PageAppearance.Off, source.kept.settings.pageAppearance)
        model.choose(PageAppearance.Dark)
        assertEquals(BrowserSettings(pageAppearance = PageAppearance.Dark), source.kept.settings)
    }

    @Test fun ofTwoQuickChoicesTheLastOneStays() {
        val source = Source()
        val model = loaded(source)
        val gate = CompletableDeferred<Unit>().also { source.gate = it }
        model.choose(SearchEngine.bing)
        model.choose(SearchEngine.kagi)
        val second = CompletableDeferred<Unit>().also { source.gate = it }
        val _ = gate.complete(Unit)
        assertEquals("the first is saved, and the last one shows", SearchEngine.bing to SearchEngine.kagi, source.kept.settings.searchEngine to model.now.settings.searchEngine)
        val _ = second.complete(Unit)
        assertEquals(SearchEngine.kagi to SearchEngine.kagi, model.now.settings.searchEngine to source.kept.settings.searchEngine)
    }

    @Test fun aChoiceThatCannotBeSavedGoesBack() {
        val source = Source(StoredSettings(BrowserSettings(searchEngine = SearchEngine.kagi)))
        val model = loaded(source)
        source.fails = true
        model.choose(SearchEngine.bing)
        assertEquals(SearchEngine.kagi to SettingsFailure.NotSaved, model.now.settings.searchEngine to model.now.failure)
        model.told()
        assertNull(model.now.failure)
        assertEquals("https://wiki.example/?q=%s", model.useTyped("wiki.example/?q=%s"))
        assertEquals("an engine that was not saved is not on offer", SearchEngine.catalog, model.now.engines)
    }

    @Test fun anEngineOfOnesOwnStaysOnOffer() {
        val source = Source()
        val model = loaded(source)
        assertEquals("https://www.wiki.example/?q=%s", model.useTyped(" www.wiki.example/?q=%s "))
        assertEquals("wiki.example", model.now.settings.searchEngine.name)
        model.choose(SearchEngine.google)
        assertEquals(SearchEngine.catalog.size + 1, model.now.engines.size)
        assertTrue(model.now.engines.last().isCustom)
        assertEquals(wiki, loaded(Source(StoredSettings(customEngine = wiki))).now.engines.last())
    }

    @Test fun anAddressThatIsNoneSaysWhyUntilTheNextLetter() {
        val model = loaded(Source())
        for ((typed, problem) in listOf("" to TemplateProblem.NotAWebURL, "wiki.example/?q=" to TemplateProblem.MissingPlaceholder, "https:///?q=%s" to TemplateProblem.NotAWebURL, "%s.x.example/?q=%s" to TemplateProblem.NotAWebURL)) {
            assertNull(model.useTyped(typed))
            assertEquals(typed, problem, model.now.typedProblem)
            model.typed("$typed ")
            assertNull(model.now.typedProblem)
        }
        assertEquals(4 to 0, refusals to picks)
        assertEquals(SearchEngine.google, model.now.settings.searchEngine)
    }

    @Test fun whatWasTypedWaitsInTheField() {
        val model = loaded(Source(StoredSettings(customEngine = wiki)))
        assertEquals(wiki.template, model.now.address)
        model.typed("heron.example/?q=")
        assertNull(model.useTyped("heron.example/?q="))
        // The field is made anew with the same words.
        model.typed("heron.example/?q=")
        assertEquals("heron.example/?q=" to TemplateProblem.MissingPlaceholder, model.now.address to model.now.typedProblem)
        model.typed("")
        assertEquals("an empty field stays empty", "" to null, model.now.address to model.now.typedProblem)
        assertEquals("https://heron.example/?q=%s", model.useTyped("heron.example/?q=%s"))
        assertEquals("https://heron.example/?q=%s", model.now.address)
    }

    @Test fun aChoiceCountsInEveryWindowAndItsFailureInOne() {
        val source = Source(StoredSettings(BrowserSettings(searchEngine = SearchEngine.kagi)))
        val (mine, other) = loaded(source) to loaded(source)
        val gate = CompletableDeferred<Unit>().also { source.gate = it }
        mine.choose(SearchEngine.bing)
        assertEquals(SearchEngine.bing, other.now.settings.searchEngine)
        other.choose(Appearance.Dark)
        source.failsOnce = true
        val _ = gate.complete(Unit)
        val stored = BrowserSettings(searchEngine = SearchEngine.kagi, appearance = Appearance.Dark)
        assertEquals(listOf(stored, stored, stored), listOf(source.kept.settings, mine.now.settings, other.now.settings))
        assertEquals("who did not choose hears nothing", SettingsFailure.NotSaved to null, mine.now.failure to other.now.failure)
    }

    /** The same one as is stored is a choice all the same while another is on its way. */
    @Test fun anotherWindowMayTakeTheOldOneAgain() {
        val source = Source(StoredSettings(BrowserSettings(searchEngine = SearchEngine.kagi)))
        val (mine, other) = loaded(source) to loaded(source)
        val gate = CompletableDeferred<Unit>().also { source.gate = it }
        mine.choose(SearchEngine.bing)
        other.choose(SearchEngine.kagi)
        assertEquals(SearchEngine.kagi to 2, mine.now.settings.searchEngine to picks)
        val _ = gate.complete(Unit)
        assertEquals(List(3) { SearchEngine.kagi }, listOf(source.kept.settings, mine.now.settings, other.now.settings).map { it.searchEngine })
    }

    @Test fun settingsThatCannotBeReadSaySoAndComeLater() {
        val source = Source(StoredSettings(BrowserSettings(appearance = Appearance.Dark))).apply { fails = true }
        val model = loaded(source)
        assertEquals(SettingsFailure.NotRead to false, model.now.failure to model.now.isLoaded)
        source.fails = false
        runBlocking { source.load() }
        assertTrue(model.now.isLoaded)
        assertEquals(Appearance.Dark, model.now.settings.appearance)
    }

    @Test fun whatAnotherWindowChoosesShowsWhileItIsOpen() {
        val source = Source()
        val model = loaded(source)
        source.current.value = StoredSettings(BrowserSettings(appearance = Appearance.Light))
        assertEquals(Appearance.Light, model.now.settings.appearance)
        model.close()
        source.current.value = StoredSettings()
        assertFalse(model.now.settings.appearance == Appearance.System)
    }
}

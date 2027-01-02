package com.plainbrowser.app

import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.SiteAppearance
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.StoredSettings
import com.plainbrowser.core.storage.SuggestionNotes
import com.plainbrowser.ui.feature.sheets.SettingsSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PageLooksTests {
    @get:Rule val folder = TemporaryFolder()
    private val job = Job()
    private val scope = CoroutineScope(Dispatchers.Unconfined + job)
    private val own = MutableStateFlow(emptyMap<String, PageAppearance>())

    private class Source : SettingsSource {
        override val current = MutableStateFlow<StoredSettings?>(StoredSettings(BrowserSettings()))
        var fails = false
        override suspend fun load() = Unit
        override suspend fun update(change: (BrowserSettings) -> BrowserSettings) {
            val before = current.value!!
            current.value = before.copy(settings = change(before.settings))
            if (fails) {
                current.value = before
                error("no room")
            }
        }
    }

    private val settings = Source()
    /** Its file never opens here: what it remembers waits in memory. */
    private val notes = SuggestionNotes({ CompletableDeferred<AppDatabase>().await() }, scope)
    private var unsaved = 0
    private val looks = PageLooks(own, { site, pick -> own.value = if (pick == null) own.value - site else own.value + (site to pick) }, settings, notes, scope) { unsaved += 1 }
    private val told = ArrayList<(Boolean) -> Unit>()
    private var change: (((Boolean) -> Unit) -> Unit)? = null
    private val later = LookChange { change = it }

    @After fun end() = job.cancel()

    private fun follow() {
        looks.follow { told += it }
        told.clear()
    }

    @Test fun thePagesFollowAChangeThatComesFromElsewhere() {
        follow()
        own.value = mapOf("example.com" to PageAppearance.Dark)
        assertEquals(1, told.size)
        settings.current.value = StoredSettings(BrowserSettings(pageAppearance = PageAppearance.Light))
        assertEquals(2, told.size)
        settings.current.value = StoredSettings(BrowserSettings(pageAppearance = PageAppearance.Light, searchEngine = SearchEngine.bing))
        assertEquals("another setting changes no page", 2, told.size)
    }

    /** The bars show the choice at once, and the page waits for its picture. */
    @Test fun aChoiceWaitsForItsPicture() {
        follow()
        looks.choose(PageAppearance.Dark, "www.example.com", isPrivate = false, later)
        assertEquals(SiteAppearance(PageAppearance.Dark, isOwn = true), looks.of("example.com", isPrivate = false))
        assertEquals("no page has changed yet", 0, told.size)
        var drawn: Boolean? = null
        change!! { drawn = it }
        told.single()(true)
        assertEquals(true, drawn)
        own.value = emptyMap()
        assertEquals("the next one from elsewhere is told again", 2, told.size)
    }

    @Test fun thePagesBeginWithTheNewestChoice() {
        looks.choose(PageAppearance.Dark, "example.com", isPrivate = false, later)
        assertEquals(PageAppearance.Dark, looks.choices(isPrivate = false).appearance("example.com"))
        assertEquals(PageAppearance.Dark, looks.choices(isPrivate = true).appearance("example.com"))
    }

    @Test fun aPrivateChoiceIsNotKept() {
        follow()
        looks.choose(PageAppearance.Dark, "example.com", isPrivate = true) { it {} }
        assertEquals(emptyMap<String, PageAppearance>(), own.value)
        assertEquals(PageAppearance.Off, looks.of("example.com", isPrivate = false).current)
        told.clear()
        looks.forgetPrivate()
        assertEquals(PageAppearance.Off, looks.of("example.com", isPrivate = true).current)
        assertEquals("a private page that is still there hears it", 1, told.size)
    }

    @Test fun whatASiteShowsBecomesTheDefault() {
        follow()
        looks.choose(PageAppearance.Light, "example.com", isPrivate = false) { it {} }
        assertEquals(PageAppearance.Light, looks.useForAllSites("example.com") { it {} })
        assertEquals(PageAppearance.Light, settings.current.value?.settings?.pageAppearance)
        assertEquals("it follows from now on", emptyMap<String, PageAppearance>(), own.value)
        assertEquals(SiteAppearance(PageAppearance.Light, hasDefault = true), looks.of("other.example", isPrivate = false))
        assertNull(looks.useForAllSites(null) { it {} })
    }

    @Test fun aDefaultThatCannotBeSavedIsSaid() {
        settings.fails = true
        looks.makeDefault(PageAppearance.Dark) { it {} }
        assertEquals(1, unsaved)
        assertEquals(PageAppearance.Off, looks.of("example.com", isPrivate = false).current)
    }

    @Test fun whatIsChosenInTheOpenAnswersTheSuggestion() = runBlocking {
        val databases = Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") }
        val notes = SuggestionNotes(databases::main, scope).also { it.load() }
        val looks = PageLooks(own, { _, _ -> }, settings, notes, scope) { }
        assertEquals(true, looks.areLoaded)
        looks.choose(PageAppearance.Dark, "example.com", isPrivate = true) { it {} }
        assertEquals(DarkPagesSuggestion.NeverAsked, looks.record.state)
        looks.choose(PageAppearance.Dark, "example.com", isPrivate = false) { it {} }
        assertEquals(DarkPagesSuggestion.Accepted, looks.record.state)
    }

    @Test fun aLaunchIsASessionAndADefaultFromSettingsAnAnswer() = runBlocking {
        val databases = Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") }
        val notes = SuggestionNotes(databases::main, scope).also { it.load() }
        val looks = PageLooks(own, { _, _ -> }, settings, notes, scope) { }
        val before = looks.record.session
        looks.follow { }
        assertEquals(before + 1, looks.record.session)
        assertEquals(DarkPagesSuggestion.NeverAsked, looks.record.state)
        settings.current.value = StoredSettings(BrowserSettings(pageAppearance = PageAppearance.Light))
        assertEquals(DarkPagesSuggestion.Accepted, looks.record.state)
    }

    @Test fun nothingIsSuggestedBeforeTheNotesAreRead() {
        assertEquals(false, looks.areLoaded)
        assertEquals(DarkPagesSuggestion.NeverAsked, looks.record.state)
    }
}

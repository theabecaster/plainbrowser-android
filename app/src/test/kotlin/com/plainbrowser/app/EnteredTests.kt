package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.SettingsStore
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What is entered before the settings are read and after. Which tab a place leads to: `LaunchTabsTests`. */
class EnteredTests {
    @get:Rule val folder = TemporaryFolder()
    private val store = TabStore()
    private val window = store.windows[0].id
    private var isPrivate = false
    private val settings = CompletableDeferred<SearchEngine>()
    private val went = ArrayList<String>()
    private val frame = CompletableDeferred(Unit)
    private var isFresh = false
    private val flows = TabFlows(store)
    private val forgotten = ArrayList<String?>()

    private fun entered(engine: suspend () -> SearchEngine = settings::await, drawn: suspend () -> Unit = frame::await) = Entered(
        CoroutineScope(Dispatchers.Unconfined), engine, drawn, { EnteredPlace(window, store.selectedTabID(window), isPrivate, isFresh) },
        gone = { tab -> val _ = flows.window(window).first { store.tabs[tab] == null } }, forget = { forgotten += store.tabs.getValue(it).title },
    ) {
        val tab = store.tabForEntered(it.place, isPrivate) { id -> store.tabs[id]?.url == null }
        went += "${it.address} in ${tab?.let { id -> store.tabs.getValue(id).title }} for ${it.typed}"
    }
    private val entered = entered()

    private fun open(name: String, isPrivate: Boolean = false) = store.open("https://$name.example/", title = name, window = window, isPrivate = isPrivate)
    private fun areRead() = settings.complete(SearchEngine.typed("https://chosen.example/?q=%s"))

    @Test fun anAddressGoesAtOnceAndWordsWaitForTheirEngine() {
        val _ = open("heron")
        assertTrue(entered.go("egret.example"))
        assertEquals(listOf("https://egret.example in heron for egret.example"), went)
        assertTrue(entered.go("grey heron"))
        assertEquals("nothing goes to another engine", 1, went.size)
        areRead()
        assertEquals("https://chosen.example/?q=grey%20heron in heron for null", went.last())
        entered.search("ibis")
        assertEquals("once they are read nobody waits", "https://chosen.example/?q=ibis in heron for null", went.last())
        assertFalse(entered.go("  "))
        assertEquals(3, went.size)
    }

    @Test fun wordsGoToTheTabTheyWereEnteredIn() {
        val _ = open("heron")
        entered.search("bittern")
        val _ = open("egret")
        areRead()
        assertEquals(listOf("https://chosen.example/?q=bittern in heron for null"), went)
    }

    @Test fun wordsOfAPrivateTabStayPrivate() {
        val _ = open("heron")
        val secret = open("secret", isPrivate = true)
        isPrivate = true
        entered.search("bittern")
        store.close(secret)
        isPrivate = false
        areRead()
        assertEquals(emptyList<String>(), went)
    }

    /** It has the same name again, and its own page. */
    @Test fun aClosedTabThatIsOpenedAgainKeepsItsPage() {
        val _ = open("egret")
        val closed = open("heron")
        entered.search("bittern")
        store.close(closed)
        val _ = store.reopenLastClosed(window = window)
        assertEquals("heron", store.tabs.getValue(closed).title)
        areRead()
        assertEquals(emptyList<String>(), went)
    }

    @Test fun whatIsEnteredBeforeTheFirstFrameIsReplacedToo() {
        val _ = open("heron")
        areRead()
        val drawn = CompletableDeferred<Unit>()
        val early = entered(drawn = drawn::await)
        early.search("bittern")
        val _ = early.go("egret.example")
        early.pick("https://ibis.example/", learned = "ib")
        assertEquals(emptyList<String>(), went)
        drawn.complete(Unit)
        assertEquals(listOf("https://ibis.example/ in heron for null"), went)
    }

    /** It may still look for the last address, or wait to search for it. A fresh search takes another tab. */
    @Test fun whatWasTypedInTheTabBeforeIsForgottenAtOnce() {
        val _ = open("heron")
        entered.search("bittern")
        assertEquals(listOf<String?>("heron"), forgotten)
        isFresh = true
        entered.search("ibis")
        assertEquals(1, forgotten.size)
    }

    @Test fun theLastOneCounts() {
        val _ = open("heron")
        entered.search("bittern")
        entered.search("ibis")
        areRead()
        assertEquals(listOf("https://chosen.example/?q=ibis in heron for null"), went)
    }

    @Test fun anAddressOrAPickedRowTakesThePlaceOfWaitingWords() {
        val _ = open("heron")
        entered.search("bittern")
        val _ = entered.go("egret.example")
        entered.search("ibis")
        entered.replaced()
        areRead()
        assertEquals(listOf("https://egret.example in heron for egret.example"), went)
    }

    /** What was chosen counts for the next search before it is written, and for what is offered in the place of an error: that asks here too. */
    @Test fun aChoiceOnItsWayToTheStoreIsSearchedWith() = runBlocking {
        val databases = Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") }
        val may = CompletableDeferred<Unit>()
        var isRead = false
        val scope = CoroutineScope(Dispatchers.Default)
        val store = SettingsStore({ if (isRead) may.await(); databases.main() }, scope)
        val chosen = ChosenEngine(SettingsOfApp(store))
        assertEquals(FixedChoices.defaultSearchEngine, chosen.onceRead())
        isRead = true
        val write = scope.async(start = CoroutineStart.UNDISPATCHED) { store.update { it.copy(searchEngine = SearchEngine.kagi) } }
        val _ = open("egret")
        val entered = entered(chosen::onceRead)
        entered.search("heron")
        assertEquals(listOf("https://kagi.com/search?q=heron in egret for null"), went)
        may.complete(Unit)
        write.await()
        entered.search("ibis")
        assertEquals("https://kagi.com/search?q=ibis in egret for null", went.last())
        scope.cancel()
    }

    /** As on the iPhone: what cannot be read stands at its defaults. Each later search has it read again. */
    @Test fun afterAReadThatFailedPlainsOwnEngineIsAsked() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val reads = AtomicInteger()
        val chosen = ChosenEngine(SettingsOfApp(SettingsStore({ reads.incrementAndGet(); throw IOException() }, scope)))
        for (time in 1..2) {
            assertEquals(FixedChoices.defaultSearchEngine, chosen.onceRead())
            assertEquals(time, reads.get())
        }
        scope.cancel()
    }
}

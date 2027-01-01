package com.plainbrowser.engine.web

import android.graphics.Bitmap
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.TabRestorationState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When [EnginePool] has a picture taken, and of what. */
class PoolPicturesTests {
    private val engine = FakeEngine()
    private val time = FakeTime()
    private val camera = FakeCamera()
    private val pool = EnginePool(engine, time, FakeShell(), FakeProfiles().gate, camera = camera).also { it.prepare(); engine.isThere() }
    private val parent = FakeWindow("A", engine.said)
    private val window = pool.window(parent).also { it.isSeen = true }

    @AfterEach fun end() = pool.end()

    private fun tab(name: String, isPrivate: Boolean = false) = pool.makeTab(address = "https://$name.example/", isPrivate = isPrivate)
    private fun shows(tab: EngineTab?) = window.show(listOf(tab))
    /** Shown, with its page there and drawn. */
    private fun opens(tab: EngineTab): FakePage {
        shows(tab)
        val page = engine.pages.last()
        page.comes()
        page.words.toList().also { page.words.clear() }.forEach { it() }
        return page
    }

    /** Taken while the page is still in its place, and nothing has come over it. */
    @Test fun aPageThatLeavesHasItsPictureTaken() {
        val a = tab("a"); val page = opens(a)
        assertEquals(emptyList<String>(), camera.heard())
        shows(tab("b"))
        assertEquals(listOf(page.name), camera.heard())
        shows(null)
        // The second one has no page yet.
        assertEquals(listOf("none"), camera.heard())
    }

    @Test fun oneThatStaysIsTakenWhenAsked() {
        val a = tab("a"); val page = opens(a)
        pool.takePicture(a)
        assertEquals(listOf(page.name), camera.heard())
        shows(null); val _ = camera.heard()
        pool.takePicture(a)
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** For whoever keeps it: of the page on the screen alone, and never of a private one. */
    @Test fun oneForSomebodyElseIsOfWhatIsSeen() = runBlocking {
        val a = tab("a"); val page = opens(a)
        val hidden = tab("b"); val private = tab("c", isPrivate = true)
        assertNull(pool.capture(a, 1080))
        assertEquals(listOf("${page.name}, 1080 wide"), camera.heard())
        assertNull(pool.capture(hidden, 1080))
        val _ = opens(private); val _ = camera.heard()
        assertNull(pool.capture(private, 1080))
        assertNull(pool.capture(a, 1080))
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** The page goes on while the picture comes. Back at the same address it is another document; an address that the page gives itself is none. */
    @Test fun aLateOneIsOfTheDocumentThatWasAsked() {
        // The tests have no Android: a bitmap that nobody looks into.
        val picture = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null).let { it as sun.misc.Unsafe }.allocateInstance(Bitmap::class.java) as Bitmap
        val a = tab("a"); val page = opens(a)
        fun says(address: String, arrival: Long) { page.events.changed(PageState(address, arrival = arrival)); page.isDrawn() }
        fun captured(meanwhile: () -> Unit): Bitmap? {
            says("https://a.example/", 1)
            camera.answer = CompletableDeferred()
            val got = CoroutineScope(Dispatchers.Unconfined).async { pool.capture(a, 1080) }
            meanwhile()
            camera.answer.complete(picture)
            return runBlocking { got.await() }
        }
        assertSame(picture, captured {})
        assertNull(captured { says("https://b.example/", 2) }, "gone on")
        assertNull(captured { says("https://b.example/", 2); says("https://a.example/", 3) }, "there and back")
        assertNull(captured { says("https://a.example/", 2) }, "loaded again")
        assertNull(captured { a.load("https://b.example/") }, "another one is on its way")
        page.comes()
        assertSame(picture, captured { says("https://a.example/?tab=2", 1) }, "the same page under another address")
        assertNull(captured { page.fallsBack() }, "the engine's error page came at the same address")
    }

    @Test fun aPrivateOneIsSaidToBe() {
        val a = tab("a", isPrivate = true); val page = opens(a)
        shows(null)
        assertEquals(listOf("${page.name}, private"), camera.heard())
        pool.close(a); pool.endPrivateSession()
        assertEquals(listOf("closed", "private ends"), camera.heard())
    }

    @Test fun whatIsClosedOnScreenHasNone() {
        val a = tab("a"); val _ = opens(a)
        pool.close(a)
        assertEquals(listOf("closed"), camera.heard())
    }

    /** Its first page is there and lies under the cover until it is drawn. A picture of an earlier start goes too: the card shows the site. */
    @Test fun whatIsNotDrawnYetHasNone() {
        val a = tab("a")
        shows(a)
        engine.pages.last().comes()
        shows(null)
        assertEquals(listOf("none"), camera.heard())
        val page = engine.pages.last()
        shows(a); page.isDrawn(); shows(null)
        assertEquals(listOf(page.name), camera.heard())
    }

    /** The window changes its mode: a new screen, and not another tab in this one. */
    @Test fun whoLeavesWithTheScreenLeavesLikeAnyOther() {
        val a = tab("a"); val page = opens(a)
        window.takePictures(); window.leave()
        assertEquals(listOf(page.name), camera.heard())
        val next = pool.window(parent).also { it.isSeen = true }
        val b = tab("b")
        next.show(listOf(b))
        engine.pages.last().comes()
        next.takePictures(); next.leave()
        assertEquals(listOf("none"), camera.heard(), "its page was never drawn")
    }

    /** An empty tab, and a page that no list shows, have no card. */
    @Test fun whatHasNoCardHasNone() {
        shows(pool.makeTab()); shows(null)
        val _ = opens(pool.makeTab(address = "https://a.example/", isListed = false))
        shows(null)
        assertEquals(emptyList<String>(), camera.heard())
    }

    // --- A picture is of the page that the tab names ---

    private fun FakePage.isDrawn() = words.toList().also { words.clear() }.forEach { it() }

    @Test fun aTabThatGoesOnLosesThePictureOfBefore() {
        val a = tab("a"); val page = opens(a)
        pool.takePicture(a); val _ = camera.heard()
        page.goesTo("https://b.example/")
        assertEquals(listOf("none"), camera.heard())
        page.isDrawn()
        shows(null)
        assertEquals(listOf(page.name), camera.heard())
    }

    /** Behind another tab too, where nobody takes a new one. */
    @Test fun aTabThatGoesOnUnseenLosesItToo() {
        val a = tab("a"); val page = opens(a)
        shows(null); val _ = camera.heard()
        page.goesTo("https://b.example/")
        assertEquals(listOf("none"), camera.heard())
    }

    /** The tab shows the page before until the next one is there, and so does its card. */
    @Test fun aPageOnItsWayLeavesThePictureOfTheOneBefore() {
        val a = tab("a"); val page = opens(a)
        pool.takePicture(a); val _ = camera.heard()
        a.load("https://b.example/")
        shows(null)
        assertEquals(listOf(page.name), camera.heard())
        page.comes()
        assertEquals(listOf("none"), camera.heard())
    }

    /** The document is there, and the screen shows the one before for a moment. */
    @Test fun aPageThatIsNotDrawnYetHasNone() {
        val a = tab("a"); val page = opens(a)
        page.goesTo("https://b.example/"); val _ = camera.heard()
        shows(null)
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** `history.pushState` and `replaceState`: the same document under another address. Back to an entry of its own too. */
    @Test fun aPageThatGivesItselfAnAddressKeepsIt() {
        val a = tab("a"); val page = opens(a)
        pool.takePicture(a); val _ = camera.heard()
        page.rewrites("https://a.example/?tab=2"); page.pushes("https://a.example/photo"); page.pushes("https://a.example/next")
        assertEquals(emptyList<String>(), camera.heard())
        page.isDrawn(); shows(null)
        assertEquals(listOf(page.name), camera.heard())
        page.goesTo("https://a.example/")
        assertEquals(listOf("none"), camera.heard())
    }

    /** The page is drawn, and its cover goes a moment later: until then the window shows that, and nobody has seen the page. */
    @Test fun aPageUnderItsCoverHasNone() {
        val a = tab("a"); shows(a)
        val page = engine.pages.last(); page.comes()
        page.words.removeAt(0)()
        assertEquals(1, parent.covered.size)
        pool.takePicture(a)
        assertEquals(listOf("none"), camera.heard())
        page.isDrawn(); pool.takePicture(a)
        assertEquals(listOf(page.name), camera.heard())
    }

    /** It was drawn before, and its view draws anew in the other window, under a cover. The picture of before stays. */
    @Test fun aPageThatComesToAnotherWindowHasNoneUnderItsCover() {
        val a = tab("a"); val page = opens(a)
        shows(null); val _ = camera.heard()
        val other = FakeWindow("B", engine.said)
        pool.window(other).also { it.isSeen = true }.show(listOf(a))
        assertEquals(1, other.covered.size)
        pool.takePicture(a)
        assertEquals(emptyList<String>(), camera.heard())
        page.isDrawn(); pool.takePicture(a)
        assertEquals(listOf(page.name), camera.heard())
    }

    /** Two documents come one after the other, and the engine's word is of the first. */
    @Test fun theWordOfAnEarlierDocumentSaysNothingOfTheLast() {
        val a = tab("a"); val page = opens(a)
        page.goesTo("https://b.example/"); page.goesTo("https://c.example/"); val _ = camera.heard()
        page.words.removeAt(0)(); pool.takePicture(a)
        assertEquals(emptyList<String>(), camera.heard())
        page.isDrawn(); pool.takePicture(a)
        assertEquals(listOf(page.name), camera.heard())
    }

    /** The engine's list may name the next page a moment before its state does. */
    @Test fun aListThatIsAheadOfThePageHasNone() {
        val a = tab("a"); val page = opens(a)
        page.list += "https://b.example/"; page.at++; page.tellList()
        pool.takePicture(a)
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** In the private window itself. */
    @Test fun aPrivatePageOnTheScreenIsForNobodyElse() = runBlocking {
        val a = tab("a", isPrivate = true)
        pool.window(FakeWindow("private", engine.said)).also { it.isSeen = true }.show(listOf(a))
        val page = engine.pages.last(); page.comes(); page.isDrawn()
        assertNull(pool.capture(a, 1080))
        assertEquals(emptyList<String>(), camera.heard())
        pool.takePicture(a)
        assertEquals(listOf("${page.name}, private"), camera.heard())
    }

    /** What was of the stored page says nothing of a document: only its address counts. */
    @Test fun theFirstPageOfAStoredTabHasItsAddress() {
        val a = tab("a"); shows(a)
        a.load("https://b.example/")
        assertEquals(listOf("none"), camera.heard())
    }

    /** Its file says more than its row did. */
    @Test fun aTabThatComesBackToAnotherPageLosesIt() { for ((address, heard) in listOf("https://a.example/" to emptyList(), "https://b.example/" to listOf("none"))) {
        val a = pool.makeTab(address = "https://a.example/", isAwaited = true)
        val _ = a.comesBack(TabRestorationState(address, "Title", entries = listOf(PageEntry(address, "Title", PageEntry.Kind.Page)), current = 0))
        assertEquals(heard, camera.heard(), address)
    } }

    /** Nothing brings a form's answer back, and its tab stands on it without a page. */
    @Test fun aTabOnAPageThatIsGoneHasNoOlderPicture() {
        val a = tab("a"); val page = opens(a)
        page.goesTo("https://b.example/", isForm = true); page.goesTo("https://c.example/"); page.isDrawn()
        shows(null); pool.giveBackMemory()
        assertEquals(listOf("none", page.name, "gives back"), camera.heard())
        a.goBack()
        assertTrue(a.state.value.isExpired)
        assertEquals(listOf("none"), camera.heard())
    }

    /** After a start its file may hold one, which is of the page that it was left at. */
    @Test fun aStoredTabHasThePictureOfItsPageUntilItGoesOn() {
        val a = tab("a"); val page = opens(a)
        assertEquals(emptyList<String>(), camera.heard())
        page.goesTo("https://b.example/")
        assertEquals(listOf("none"), camera.heard())
        pool.close(a)
        assertEquals(listOf("closed"), camera.heard())
    }

    /** No picture shows a new tab's page yet, so none is taken away. */
    @Test fun aNewTabHasNoneToLose() {
        val a = pool.makeTab(address = "https://a.example/", isNew = true); val page = opens(a)
        page.goesTo("https://b.example/")
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** The first page decides, also beside another and after it has gone. */
    @Test fun aWindowShowsPagesOfOneModeAlone() {
        for (isPrivate in listOf(false, true)) {
            val window = pool.window(FakeWindow("window $isPrivate", engine.said)).also { it.isSeen = true }
            val a = tab("a$isPrivate", isPrivate); val other = tab("o$isPrivate", !isPrivate)
            window.show(listOf(a, other))
            assertEquals(listOf(a, null), window.panes)
            window.show(listOf(other))
            assertEquals(listOf(null), window.panes)
            assertEquals(Tier.Discarded, other.tier.value)
            window.show(listOf(null, a))
            assertEquals(listOf(null, a), window.panes)
        }
    }

    /** The window has to know when a page shows another document, or comes back into sight. */
    @Test fun theWindowIsToldOfNewDocuments() {
        val page = opens(tab("a"))
        engine.heard()
        page.goesTo("https://c.example/")
        assertEquals(emptyList<String>(), engine.heard().filter { "is drawn" in it })
        page.isDrawn()
        assertEquals(listOf("${page.name} is drawn"), engine.heard().filter { "is drawn" in it })
        val _ = opens(tab("b"))
        val c = pool.makeTab(address = "https://d.example/"); val kept = opens(c)
        shows(tab("e")); engine.heard()
        shows(c)
        assertEquals(listOf("${kept.name} is drawn"), engine.heard().filter { "is drawn" in it })
    }

    @Test fun aReloadKeepsThePicture() {
        val a = tab("a"); val page = opens(a)
        a.load("https://a.example/"); page.comes()
        assertEquals(emptyList<String>(), camera.heard())
        // The page of before is on the screen still.
        shows(null)
        assertFalse("none" in camera.heard())
    }

    /** The card names the page before, which lies under the failure. */
    @Test fun aFailureOverThePageLeavesItsPicture() {
        val a = tab("a"); val page = opens(a)
        a.load("https://b.example/"); page.fails("https://b.example/", isOverPage = true)
        shows(null)
        assertEquals(listOf(page.name), camera.heard())
    }

    /** The engine's own error page is the tab's page then, and is in no picture, also once another one is on its way. */
    @Test fun aFailureInThePlaceOfThePageHasNone() {
        val a = tab("a"); val page = opens(a)
        pool.takePicture(a); val _ = camera.heard()
        a.load("https://b.example/"); page.fails("https://b.example/", isOverPage = false)
        assertEquals(listOf("none"), camera.heard())
        page.isDrawn(); pool.takePicture(a)
        assertEquals(emptyList<String>(), camera.heard())
        a.load("https://c.example/"); page.isDrawn(); shows(null)
        assertEquals(listOf("none"), camera.heard())
    }

    /** The page is loaded again and its server is gone: the error page has the very address that the tab shows. */
    @Test fun aFailureAtThePagesOwnAddressHasNone() {
        val a = tab("a"); val page = opens(a)
        a.load("https://a.example/"); page.fails("https://a.example/", isOverPage = false)
        page.isDrawn(); val _ = camera.heard()
        pool.takePicture(a)
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** The engine's error page is in the view while the same address is tried in another way, and no failure is told. */
    @Test fun theErrorPageOfATryIsNotThePage() = runBlocking {
        val a = tab("a"); val page = opens(a)
        a.load("https://a.example/"); page.fallsBack()
        assertNull(pool.capture(a, 1080))
        // The error page is drawn, and no cover hides it any more.
        page.isDrawn()
        assertNull(pool.capture(a, 1080))
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** After a start without a network: its card still shows the page that it was left at. */
    @Test fun aStoredTabWhosePageDoesNotComeKeepsIt() {
        val a = tab("a"); shows(a)
        engine.pages.last().fails("https://a.example/", isOverPage = false)
        shows(null)
        assertEquals(emptyList<String>(), camera.heard())
    }

    /** Android may end Plain unseen. Once is enough until the page may look different. */
    @Test fun aWindowThatIsLeftHasItsPagesTaken() {
        val a = tab("a"); val page = opens(a)
        val last = listOf("${page.name}, the last")
        window.leaves()
        assertEquals(last, camera.heard())
        window.leaves()
        assertEquals(emptyList<String>(), camera.heard(), "nothing says that it has changed")
        val changes = mapOf("a touch" to { window.touched(0) }, "a return" to { window.isSeen = false; window.isSeen = true }, "another address" to { page.rewrites("https://a.example/?tab=2"); page.isDrawn() },
            "the gallery before the touch" to { window.takePictures(); val _ = camera.heard(); window.touched(0) })
        for ((name, change) in changes) {
            change(); window.leaves()
            assertEquals(last, camera.heard(), name)
        }
        window.touched(0); window.takePictures(); val _ = camera.heard(); window.leaves()
        assertEquals(emptyList<String>(), camera.heard(), "the gallery has just taken it")
    }

    /** A split and a dialog of Android's pause a window again and again. */
    @Test fun aWindowThatPausesIsTakenOnceForEachChange() {
        val page = opens(tab("a"))
        val pause = listOf("${page.name}, at a pause")
        window.pauses(); window.pauses(); window.leaves()
        assertEquals(pause, camera.heard(), "the stop has nothing to add")
        window.touched(0); window.pauses(); window.pauses()
        assertEquals(pause, camera.heard(), "a touch")
        window.takePictures(); val _ = camera.heard(); window.pauses()
        assertEquals(emptyList<String>(), camera.heard(), "the gallery has just taken it")
    }

    @Test fun aStopTakesThePageWhosePauseBroughtNoPicture() {
        val page = opens(tab("a"))
        val (pause, last) = "${page.name}, at a pause" to "${page.name}, the last"
        val coming = mutableListOf<(Boolean) -> Unit>()
        camera.takes = { it(false) }
        window.pauses(); window.leaves()
        assertEquals(listOf(pause, last), camera.heard(), "it came to nothing")
        camera.takes = { coming += it }
        window.pauses(); window.pauses(); window.leaves()
        assertEquals(listOf(pause, last), camera.heard(), "it is still on its way")
        // The older one says nothing of the newer.
        coming[0](true); window.leaves()
        assertEquals(listOf(last), camera.heard())
        coming.drop(1).forEach { it(true) }; window.leaves()
        assertEquals(emptyList<String>(), camera.heard())
        window.touched(0); window.pauses(); window.touched(0); coming.last()(true); window.leaves()
        assertEquals(listOf(pause, last), camera.heard(), "a touch before the picture was there")
    }

    /** A page that is not there yet takes no older picture away. */
    @Test fun aWindowThatIsLeftBeforeItsPageLosesNone() {
        shows(tab("a")); window.pauses(); window.leaves()
        engine.pages.last().comes(); window.pauses(); window.leaves()
        assertEquals(emptyList<String>(), camera.heard())
    }

    @Test fun aWindowThatHasShownAPrivatePageIsNotTakenAsItIsLeft() {
        val _ = opens(tab("a"))
        parent.mayHoldPrivate = true
        window.pauses(); window.leaves()
        assertEquals(emptyList<String>(), camera.heard())
    }

    @Test fun shortMemoryGivesPicturesBack() {
        pool.giveBackMemory()
        assertEquals(listOf("gives back"), camera.heard())
    }
}

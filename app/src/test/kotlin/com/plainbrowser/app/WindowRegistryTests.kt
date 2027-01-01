package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.WindowValues
import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What windows get before anything stored is read. With the stored tabs: [StoredWindowsTests]. */
class WindowRegistryTests {
    private val registry = AppProcess().registry
    private fun saved(id: UUID, isPrivate: Boolean = false) = SavedWindow(id, isPrivate, FieldText("heron").takeIf { !isPrivate })

    /** The empty window that a store begins with is nobody's, and does not stay beside it. */
    @Test fun theFirstWindowIsTheOnlyOne() {
        val first = registry.created(Window(1), null)
        assertEquals(first.copy(isPrivate = false, kept = Kept.Nothing), first)
        assertEquals(listOf(first.id), registry.store.windows.map { it.id })
    }

    @Test fun aSavedIdIsTheWindow() {
        val id = UUID.randomUUID()
        assertEquals(ClaimedWindow(id, isPrivate = false, Kept.Own), registry.created(Window(1), saved(id)))
        assertEquals(listOf(id), registry.store.windows.map { it.id })
        assertEquals("heron", registry.memory.values(id, false).address?.text)
    }

    /** Android makes the Activity anew: the old one goes before the new one comes, or after it. */
    @Test fun anActivityMadeAnewIsTheSameWindow() {
        for (isOldGoneFirst in listOf(true, false)) {
            val registry = AppProcess().registry
            val old = Window(1)
            val id = registry.created(old, null).id
            val tab = registry.store.open(window = id)
            fun goes() = registry.destroyed(old, id, isFinishing = false, byApp = false)
            if (isOldGoneFirst) goes()
            val new = Window(1)
            assertEquals(id, registry.created(new, saved(id)).id)
            if (!isOldGoneFirst) goes()
            assertSame(new, registry.live(id))
            assertEquals(tab, registry.store.selectedTabID(id))
        }
    }

    @Test fun twoWindowsAreApart() {
        val (one, two) = listOf(Window(1), Window(2))
        val first = registry.created(one, null).id
        val second = registry.created(two, null, isNewWindow = true).id
        assertNotEquals(first, second)
        registry.destroyed(one, first, isFinishing = true, byApp = true)
        assertNull(registry.live(first))
        assertSame(two, registry.live(second))
    }

    /** One id in two tasks: the second gets a window of its own, and nothing that was typed in the first. */
    @Test fun aWindowHasOneTask() {
        val id = registry.created(Window(1), null).id
        val other = registry.created(Window(2), saved(id, isPrivate = true))
        assertNotEquals(id, other.id)
        assertEquals(other.copy(isPrivate = false, kept = Kept.Anothers), other)
    }

    // Private

    @Test fun aPrivateWindowComesBackPrivateAndEmpty() {
        val id = UUID.randomUUID()
        assertEquals(ClaimedWindow(id, isPrivate = true, Kept.Own), registry.created(Window(1), saved(id, isPrivate = true)))
        for (isPrivate in listOf(true, false)) assertNull(registry.memory.values(id, isPrivate).address)
        // Nothing private is there yet, and it still says no more than the word.
        assertEquals(SavedWindow(id, isPrivate = true), registry.saved(id, isPrivate = true))
    }

    /**
     * After a restart of the phone the launcher's window brings nothing along, so its card in Recents, private until then, opens an ordinary window: in the
     * same task, with a new id, no private tab and no word of one.
     */
    @Test fun aPrivateWindowThatBringsNothingIsAnOrdinaryNewOne() {
        val before = registry.created(Window(7), null).id
        registry.store.open("https://heron.example/", window = before, isPrivate = true)
        registry.memory.values(before, true).address = FieldText("heron")
        val next = AppProcess().registry
        val claimed = next.created(Window(7), null)
        assertNotEquals(before, claimed.id)
        assertEquals(false, claimed.isPrivate)
        assertEquals(emptyList<UUID>(), next.store.window(claimed.id)!!.privateTabIDs)
        assertEquals(SavedWindow(claimed.id, isPrivate = false), next.saved(claimed.id, claimed.isPrivate))
    }

    @Test fun theTabInFrontDecidesTheModeAndWhatIsSaved() {
        val id = registry.created(Window(1), null).id
        registry.memory.values(id, false).address = FieldText("heron")
        registry.store.open(window = id, isPrivate = true)
        // The screen may not have followed yet.
        assertEquals(SavedWindow(id, isPrivate = true), registry.saved(id, isPrivate = false))
        assertEquals(true, registry.created(Window(1), saved(id)).isPrivate)
        registry.store.open(window = id)
        assertEquals("heron", registry.saved(id, isPrivate = true).address?.text)
    }

    @Test fun aScreenStaysAsLongAsItsModeAndItsValues() {
        val id = registry.created(Window(1), null).id
        val ordinary = registry.memory.values(id, false)
        fun next(isPrivate: Boolean, values: WindowValues) = registry.nextScreen(registry.store.window(id), isPrivate, values)
        assertNull("nothing is open", next(false, ordinary))
        registry.store.open(window = id)
        assertNull(next(false, ordinary))
        val private = registry.store.open(window = id, isPrivate = true)
        assertEquals(true, next(false, ordinary))
        val values = registry.memory.values(id, true)
        assertNull(next(true, values))
        registry.store.close(private)
        registry.store.open(window = id)
        assertEquals("an ordinary tab is in front", false, next(true, values))
        assertNull("a window that went keeps its last screen", registry.nextScreen(null, true, values))
    }

    /** No ordinary tab is there to show, and the next private one may open before the screen hears of anything. */
    @Test fun aPrivateScreenGoesWithTheLastPrivateTab() {
        val id = registry.created(Window(1), null).id
        val first = registry.store.open(window = id, isPrivate = true)
        val values = registry.memory.values(id, true)
        registry.store.close(first)
        assertEquals(true, registry.nextScreen(registry.store.window(id), true, values))
        registry.store.open(window = id, isPrivate = true)
        assertEquals(true, registry.nextScreen(registry.store.window(id), true, values))
        assertNull("the new screen stays", registry.nextScreen(registry.store.window(id), true, registry.memory.values(id, true)))
    }

    /** What lies over the window that gets its tab back goes. Nothing comes to the front, and a window without such a tab keeps what it has. */
    @Test fun aWindowThatGetsItsTabBackShowsIt() = runBlocking {
        runProcess({ awaitCancellation() }) {
            val screens = List(3) { Screen(it + 1).apply { layer = Layer(isOpen = true) } }
            val (here, there, aside) = screens.map { registry.created(it, null).id }
            val tab = registry.store.open(url = "https://a.example/", window = there)
            val near = registry.store.open(url = "https://b.example/", window = here)
            val _ = registry.store.open(url = "https://c.example/", window = aside)
            val behind = registry.store.open(url = "https://d.example/", window = aside, inBackground = true)
            registry.store.close(tab)
            val ids = registry.store.reopenLastClosed(window = there) + near + behind
            registry.reopened(ids, here)
            assertEquals(listOf(false, true, false), screens.map { it.layer.isAsked })
            assertEquals(listOf(0, 0, 0), screens.map { it.forward })
        }
    }

    /** Its search or a sheet would hide the tab that was picked. It does not wait for them. */
    @Test fun aWindowThatIsAskedForComesForwardAndIsCleared() = runBlocking {
        runProcess({ awaitCancellation() }) {
            val screen = Screen(1).apply { layer = Layer(isOpen = true) }
            val id = registry.created(screen, null).id
            assertTrue(registry.bringForward(id))
            assertTrue(screen.layer.isAsked)
            assertEquals(1, screen.forward)
            registry.destroyed(screen, id, isFinishing = true, byApp = true)
            assertFalse(registry.bringForward(id))
            assertEquals(1, screen.forward)
        }
    }

    @Test fun aWindowTheStoreDoesNotKnowIsSavedAsPrivate() {
        val id = UUID.randomUUID()
        registry.memory.values(id, false).address = FieldText("heron")
        assertEquals(SavedWindow(id, isPrivate = true), registry.saved(id, isPrivate = false))
    }
}

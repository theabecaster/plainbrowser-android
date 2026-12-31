package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Tabs the user never opened must not pile up in the list (owner, TestFlight, 2026-12-18: "I open
 * the browser and there's a bunch of new tabs all over"), and no tab of the user's is ever lost on
 * the way. Each cause found in lane fix-phantom-new-tabs has a test here.
 */
class PhantomTabTests : TabStoreTesting() {
    // Cause 1: the fallback stayed behind as an empty tab

    /**
     * The empty tab Plain made where the last tab closed (or at launch with none) stayed in the
     * list as an ordinary empty tab once any other tab showed: a link from Messages, an archived
     * tab, a link from another app, a summary's source. Nothing ever closed it (the archive pass
     * skips empty tabs), so one more "New Tab" was written down each time.
     */
    @Test fun aTabOpenedOverTheFallbackTakesItsPlace() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        val b = store.open(url("b"))
        expect(store.windows[0].tabIDs == listOf(b), "the fallback goes, as it does for New Tab and arriving content")
        expect(store.tabs[fallback] == null)
        expect(store.recentlyClosed.isEmpty(), "nothing to reopen: it held nothing")
        expect(persistence.lastSession?.tabs?.map { it.id } == listOf(b))
    }

    @Test fun anArchivedTabRestoredOverTheFallbackTakesItsPlace() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        val archived = TabEntry(url = url("old"), title = "Old", createdAt = clock.now)
        val restored = need(store.restoreArchived(archived))
        expect(store.windows[0].tabIDs == listOf(restored))
        expect(store.tabs[fallback] == null)
        expect(persistence.lastSession?.tabs?.map { it.id } == listOf(restored))
    }

    /** A tab opened behind the fallback leaves it on screen; it goes when the user picks that tab. */
    @Test fun aBackgroundTabLeavesTheFallbackUntilItShows() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        val b = store.open(url("b"), inBackground = true)
        expect(store.windows[0].tabIDs == listOf(fallback, b))
        expect(store.isFallback(fallback))
        store.select(b)
        expect(store.windows[0].tabIDs == listOf(b))
    }

    /** Guard: the user's own empty tab (New Tab) is a tab like any other (principle 7) and stays. */
    @Test fun anEmptyTabTheUserOpenedStays() {
        val store = makeStore()
        val a = store.open(url("a"))
        val empty = store.open()
        val b = store.open(url("b"))
        expect(store.windows[0].tabIDs == listOf(a, empty, b))
    }

    /**
     * Guard: a fallback asked to load something (a restore, the saved cookies) is the user's
     * page on its way: it stays when another tab shows.
     */
    @Test fun aFallbackWithALoadWaitingStays() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        store.isLoadWaiting = { it == fallback }
        val b = store.open(url("b"))
        expect(store.windows[0].tabIDs == listOf(fallback, b))
    }

    /**
     * Guard: a fallback whose engine tab already shows or loads a page (its address reaches the
     * store a turn later) is the user's page: it stays.
     */
    @Test fun aFallbackTheEngineFilledStays() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        store.holdsContent = { it == fallback }
        val b = store.open(url("b"))
        expect(store.windows[0].tabIDs == listOf(fallback, b))
    }

    /** Guard: the other mode's tabs never take the fallback away. */
    @Test fun aPrivateTabLeavesTheRegularFallback() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        val p = store.open(url("p"), isPrivate = true)
        expect(store.windows[0].tabIDs == listOf(fallback))
        expect(store.windows[0].privateTabIDs == listOf(p))
        expect(store.isFallback(fallback))
    }

    // Cause 2: a gone window's empty tabs joined the first window

    /**
     * A window whose scene is gone for good (the Duo's second window after Plain was swiped
     * away, or a scene the system made new) joins the first scene's window at launch. Its empty
     * tab (the fallback of a New Window opened empty) came along and showed up as a New Tab
     * nobody opened in the window that took it.
     */
    @Test fun mergingAWindowLeavesItsEmptyTabsBehind() {
        val store = makeStore()
        val first = store.windows[0].id
        val a = store.open(url("a"), window = first)
        val second = store.addWindow()
        val empty = store.openFallback(window = second, isPrivate = false)
        val b = store.open(url("b"), window = second, inBackground = true)
        store.mergeWindow(second, into = first)
        expect(store.windows.map { it.id } == listOf(first))
        expect(store.windows[0].tabIDs == listOf(a, b), "every page comes along, the empty tab does not")
        expect(store.tabs[empty] == null)
        expect(store.windowID(of = b) == first)
        expect(persistence.lastSession?.tabs?.map { it.id } == listOf(a, b))
    }

    /**
     * Guard: an empty tab the user opened there comes along (an idle one leaves with the
     * archive pass, not here), and so does a pinned one.
     */
    @Test fun mergingAWindowKeepsTheUsersOwnEmptyTabs() {
        val store = makeStore()
        val first = store.windows[0].id
        val a = store.open(url("a"), window = first)
        val second = store.addWindow()
        val empty = store.open(window = second)
        val pinned = store.open(window = second, inBackground = true)
        store.setPinned(true, id = pinned)
        store.mergeWindow(second, into = first)
        expect(setOfAll(store.windows[0].tabIDs) == setOf(a, empty, pinned))
    }

    // Cause 3: empty tabs never left

    /**
     * The archive pass left every empty tab open (archived, it would bring nothing back), so
     * empty tabs from any source stayed forever, while the pages around them went to the
     * archive. An empty tab idle for the archive interval now closes with no trace in that pass.
     */
    @Test fun theArchivePassClosesIdleEmptyTabs() {
        val store = makeStore()
        val window = store.windows[0].id
        val idleEmpty = store.open(inBackground = true)
        val idlePage = store.open(url("idle"), inBackground = true)
        val shownEmpty = store.open()
        clock.advance(ArchiveAfter.OneDay.interval!! + 1.seconds)
        val freshEmpty = store.open(inBackground = true)
        val privateEmpty = store.open(inBackground = true, isPrivate = true)

        expect(store.closeIdleEmptyTabs(after = ArchiveAfter.Never).isEmpty(), "Never archives nothing, and closes nothing")
        val closed = store.closeIdleEmptyTabs(after = ArchiveAfter.OneDay)
        expect(closed == listOf(idleEmpty))
        expect(store.windows[0].tabIDs == listOf(idlePage, shownEmpty, freshEmpty), "pages wait for the archive; it never closes one")
        expect(store.windows[0].privateTabIDs == listOf(privateEmpty))
        expect(store.selectedTabID(window) == shownEmpty, "the empty tab on screen stays")
        expect(store.recentlyClosed.isEmpty())
        expect(persistence.lastSession?.tabs?.any { it.id == idleEmpty } == false)
    }

    /**
     * Guard: a pinned empty tab, one in use, one with a load waiting or with a page its engine
     * tab holds stays, and so does a split's empty half.
     */
    @Test fun theArchivePassKeepsEmptyTabsThatAreHeld() {
        val store = makeStore()
        val window = store.windows[0].id
        val pinned = store.open(inBackground = true)
        store.setPinned(true, id = pinned)
        val waiting = store.open(inBackground = true)
        val busy = store.open(inBackground = true)
        val filled = store.open(inBackground = true)
        val page = store.open(url("page"))
        store.split(window, showing = null)
        val half = need(store.windows[0].panes[1])
        // The split parks: a page shows alone, the split stays a pair off screen.
        store.focusPane(0, window = window)
        store.open(url("shown"))
        expect(store.windows[0].split(of = half) != null)
        expect(!store.visibleTabIDs.contains(half))
        clock.advance(ArchiveAfter.OneDay.interval!! + 1.seconds)
        store.isLoadWaiting = { it == waiting }
        store.isTabInUse = { it == busy }
        store.holdsContent = { it == filled }
        expect(store.closeIdleEmptyTabs(after = ArchiveAfter.OneDay).isEmpty())
        expect(setOfAll(store.windows[0].tabIDs).containsAll(listOf(pinned, waiting, busy, filled, page, half)))
    }
}

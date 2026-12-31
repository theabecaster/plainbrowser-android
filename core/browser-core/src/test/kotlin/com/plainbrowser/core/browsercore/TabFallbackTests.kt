package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * The fallback tab (docs/state-rules.md, principle 1): the empty tab Plain makes where a list's
 * last tab closed, which Reopen and arriving content may fill, until it is the user's.
 */
class TabFallbackTests : TabStoreTesting() {
    @Test fun theLastCloseLeavesAFallbackThatIsShown() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        store.close(a)
        expect(store.selectedTabID(window) == null)
        val fallback = store.openFallback(window = window, isPrivate = false)
        expect(store.selectedTabID(window) == fallback)
        expect(store.isFallback(fallback))
        expect(store.tabs[fallback]?.url == null)
        // It is a tab like any other: written down, a card.
        expect(persistence.lastSession?.windows?.get(0)?.tabIDs == listOf(fallback))
    }

    @Test fun somethingLoadingInItMakesItTheUsers() {
        val store = makeStore()
        val fallback = store.openFallback(window = store.windows[0].id, isPrivate = false)
        store.updatePage(fallback, url = null, title = "New Tab")
        expect(store.isFallback(fallback), "a title alone is not a page")
        store.updatePage(fallback, url = url("a"), title = null)
        expect(!store.isFallback(fallback))
    }

    @Test fun anotherTabOfItsListShownEndsIt() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = false)
        // A private tab is another list: the regular fallback stays one.
        store.open(url("p"), isPrivate = true)
        expect(store.isFallback(fallback))
        store.select(fallback)
        expect(store.isFallback(fallback))
        val b = store.open(url("b"))
        expect(!store.isFallback(fallback), "a regular tab of its list showed")
        expect(store.tabs[fallback] == null, "and took its place: no empty tab nobody opened is left behind")
        expect(store.selectedTabID(window) == b)
    }

    @Test fun aPrivateFallbackIsPrivateAndNeverWritten() {
        val store = makeStore()
        val fallback = store.openFallback(window = store.windows[0].id, isPrivate = true)
        expect(store.tabs[fallback]?.isPrivate == true)
        expect(store.isFallback(fallback))
        expect(persistence.lastSession?.tabs?.any { it.id == fallback } != true)
    }

    @Test fun discardingItForgetsIt() {
        val store = makeStore()
        val fallback = store.openFallback(window = store.windows[0].id, isPrivate = false)
        store.discard(fallback)
        expect(!store.isFallback(fallback))
        expect(store.fallbackTabIDs.isEmpty())
    }

    /**
     * Closing the last private tab leaves the private list with no tabs (owner, 2026-12-07): its
     * fallback is all it holds, so it counts none, while the regular list keeps its own.
     */
    @Test fun theLastPrivateCloseLeavesNoPrivateTabs() {
        val store = makeStore()
        val window = store.windows[0].id
        store.open(url("a"))
        val p = store.open(url("p"), isPrivate = true)
        store.close(p)
        val fallback = store.openFallback(window = window, isPrivate = true)
        expect(store.loneFallback(window = window, isPrivate = true) == fallback)
        expect(store.userTabCount(window = window, isPrivate = true) == 0)
        expect(store.tabs(window = window, isPrivate = true).map { it.id } == listOf(fallback), "the window still shows a tab")
        expect(store.loneFallback(window = window, isPrivate = false) == null)
        expect(store.userTabCount(window = window, isPrivate = false) == 1)
    }

    /** The same for the regular list beside private tabs: closing its last tab leaves no tabs. */
    @Test fun theLastRegularCloseLeavesNoTabsBesidePrivateOnes() {
        val store = makeStore()
        val window = store.windows[0].id
        store.open(url("p"), isPrivate = true)
        val a = store.open(url("a"))
        store.close(a)
        val fallback = store.openFallback(window = window, isPrivate = false)
        expect(store.loneFallback(window = window, isPrivate = false) == fallback)
        expect(store.userTabCount(window = window, isPrivate = false) == 0)
        expect(store.userTabCount(window = window, isPrivate = true) == 1)
    }

    /** A fallback stops standing for "no tabs" once its list has another tab, or once it loads. */
    @Test fun aFallbackWithCompanyOrAPageIsATab() {
        val store = makeStore()
        val window = store.windows[0].id
        val fallback = store.openFallback(window = window, isPrivate = true)
        // Behind it: a tab of its list that shows instead takes its place (PhantomTabTests).
        val other = store.open(null, inBackground = true, isPrivate = true)
        expect(store.loneFallback(window = window, isPrivate = true) == null)
        expect(store.userTabCount(window = window, isPrivate = true) == 2)
        store.discard(other)
        val alone = store.openFallback(window = window, isPrivate = false)
        expect(store.loneFallback(window = window, isPrivate = false) == alone)
        store.updatePage(alone, url = url("a"), title = null)
        expect(store.loneFallback(window = window, isPrivate = false) == null)
        expect(store.userTabCount(window = window, isPrivate = false) == 1)
    }

    @Test fun onlyAnEmptyTabCanBeMarked() {
        val store = makeStore()
        val a = store.open(url("a"))
        store.markFallback(a)
        expect(!store.isFallback(a))
        val empty = store.open()
        store.markFallback(empty)
        expect(store.isFallback(empty))
    }
}

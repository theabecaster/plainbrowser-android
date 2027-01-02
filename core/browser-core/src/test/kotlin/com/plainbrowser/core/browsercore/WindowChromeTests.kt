package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** The state behind the bars, from a real store (BrowserViewController+Rules.swift, `chromeState`; iOS tests it through the whole browser). */
class WindowChromeTests : TabStoreTesting() {
    private fun TabStore.state(isPrivate: Boolean = false, page: PageFacts? = null) = chromeState(windows[0].id, isPrivate, page)

    @Test fun beforeAnyTabItIsTheStartScreen() {
        val store = makeStore()
        expect(store.state() == ChromeState())
        expect(store.state(isPrivate = true) == ChromeState(isPrivate = true))
        expect(ControlRules(store.state()).barBesidePill)
    }

    @Test fun aPageWithNeighbours() {
        val store = makeStore()
        store.open(url("a"))
        val b = store.open(url("b"))
        store.open(url("c"), inBackground = true)
        expect(store.selectedTabID(store.windows[0].id) == b)
        val state = store.state(page = PageFacts(url("b"), canGoForward = true))
        expect(state.hasTab && state.hasPage && !state.isFallback)
        expect(state.hasPrevious && state.hasNext)
        expect(state.listCount == 3 && state.others == 2)
        expect(!state.canGoBack && state.canGoForward)
        expect(state.condition == PageCondition.Loaded)
    }

    @Test fun aTabWhosePageIsNotMadeYetHasItsStoredAddress() {
        val store = makeStore()
        store.open(url("a"))
        expect(store.state().hasPage)
    }

    /** Those that history takes (`LiveAddressBarData.isRecordable`). */
    @Test fun onlyAPageOfTheWebCanBeKept() {
        val store = makeStore()
        store.open(url("a"))
        for ((address, isOne) in listOf("https://a.example/" to true, "HTTP://a.example/" to true, "about:blank" to false, "data:text/html,a" to false)) {
            expect(store.state(page = PageFacts(address)).isRecordable == isOne)
        }
        expect(store.state().isRecordable)
    }

    @Test fun aLoadWithoutAnAddressIsNotNothing() {
        val store = makeStore()
        store.open()
        expect(!store.state(page = PageFacts()).hasPage)
        val loading = store.state(page = PageFacts(isLoading = true))
        expect(loading.hasPage && loading.condition == PageCondition.Loading)
    }

    @Test fun aLoadThatFailedIsAFailedPageUntilItIsTriedAgain() {
        val store = makeStore()
        store.open(url("a"))
        expect(store.state(page = PageFacts(url("a"), isFailed = true)).condition == PageCondition.Failed)
        expect(store.state(page = PageFacts(url("a"), isLoading = true, isFailed = true)).condition == PageCondition.Loading)
    }

    /** iOS asks for it before all others. */
    @Test fun aPageThatStoppedIsCrashedUntilItLoadsAgain() {
        val store = makeStore()
        store.open(url("a"))
        expect(store.state(page = PageFacts(url("a"), isFailed = true, hasStopped = true)).condition == PageCondition.Crashed)
        expect(store.state(page = PageFacts(url("a"), isLoading = true, hasStopped = true)).condition == PageCondition.Loading)
    }

    /** Site Settings is for a site, also when its page failed: what was chosen there may be why. */
    @Test fun aPageOfASiteIsAWebPageAlsoWhenItFailed() {
        val store = makeStore()
        store.open(url("a"))
        expect(store.state().isWebPage, "its stored address")
        expect(store.state(page = PageFacts("HTTP://b.example/", isFailed = true)).isWebPage)
        for (address in listOf("about:blank", "data:text/html,a", "file:///a", "httpx://a")) expect(!store.state(page = PageFacts(address)).isWebPage, address)
        store.open()
        expect(!store.state(page = PageFacts(isLoading = true)).isWebPage)
    }

    /** Another profile's closed tab does not come back in this window. */
    @Test fun aClosedTabIsOneOfTheWindowsProfile() {
        val store = makeStore()
        val work = store.addProfile("Work")!!
        store.close(store.open(url("a"), inBackground = true, profile = work))
        expect(!store.state().hasClosed)
        store.close(store.open(url("b")))
        expect(store.state().hasClosed)
    }

    @Test fun backLeadsToAnOpenerThatIsStillOpen() {
        val store = makeStore()
        val opener = store.open(url("a"))
        val child = store.open(url("b"), opener = opener)
        expect(store.openerOf(store.tabs[child]!!) == opener)
        expect(store.state(page = PageFacts(url("b"))).canGoBack)
        store.close(opener)
        expect(!store.state(page = PageFacts(url("b"))).canGoBack)
    }

    @Test fun privateTabsAreAListOfTheirOwnAndCountAsOthers() {
        val store = makeStore()
        store.open(url("a"))
        store.open(url("p"), isPrivate = true)
        val state = store.state(isPrivate = true, page = PageFacts(url("p")))
        expect(state.isPrivate && state.listCount == 1 && state.others == 1)
        expect(!state.hasPrevious && !state.hasNext)
    }

    @Test fun aFallbackIsNoTabOfThePersons() {
        val store = makeStore()
        val window = store.windows[0].id
        store.openFallback(window, isPrivate = false)
        val alone = store.state(page = PageFacts())
        expect(alone.isFallback && alone.others == 0)
        expect(ControlRules(alone).standsForNoTab)
        store.open(url("p"), isPrivate = true)
        expect(store.state(isPrivate = true, page = PageFacts(url("p"))).others == 0, "the other list holds only its fallback")
    }
}

package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

// docs/state-rules.md of iOS, section 8, row by row: each test builds one state of the matrix and checks every control the row names.

class IntroRulesTests {
    @Test fun unfoldRowOnlyWhereTheWindowCanBeAFoldables() {
        // A regular iPhone, portrait and landscape (a Pro Max is regular width in landscape).
        expect(!IntroRules.showsUnfoldRow(isPhone = true, hasVerticalBarEdge = false, widthRegular = false, heightRegular = true))
        expect(!IntroRules.showsUnfoldRow(isPhone = true, hasVerticalBarEdge = false, widthRegular = true, heightRegular = false))
        expect(!IntroRules.showsUnfoldRow(isPhone = true, hasVerticalBarEdge = false, widthRegular = false, heightRegular = false))
        // The Duo's outer screen (vertical bar) and its inner screen (regular both ways).
        expect(IntroRules.showsUnfoldRow(isPhone = true, hasVerticalBarEdge = true, widthRegular = false, heightRegular = true))
        expect(IntroRules.showsUnfoldRow(isPhone = true, hasVerticalBarEdge = false, widthRegular = true, heightRegular = true))
        // A hinge says it whatever the window's shape (a Duo folded in landscape, say).
        expect(IntroRules.showsUnfoldRow(isPhone = true, hasHinge = true, hasVerticalBarEdge = false, widthRegular = false, heightRegular = false))
        // An iPad never, full screen (regular both ways) or in a window.
        expect(!IntroRules.showsUnfoldRow(isPhone = false, hasVerticalBarEdge = false, widthRegular = true, heightRegular = true))
        expect(!IntroRules.showsUnfoldRow(isPhone = false, hasVerticalBarEdge = false, widthRegular = false, heightRegular = true))
    }

    @Test fun twoColumnsOnlyWhereTwoPhoneColumnsFit() {
        // Phones in either orientation (a Pro Max in landscape is regular width, compact height).
        expect(IntroRules.columns(safe = 0.0..402.0, widthRegular = false, heightRegular = true) == null)
        expect(IntroRules.columns(safe = 62.0..894.0, widthRegular = true, heightRegular = false) == null)
        // Regular both ways but upright: the Duo's inner screen (668) and an iPad mini (744).
        expect(IntroRules.columns(safe = 0.0..668.0, widthRegular = true, heightRegular = true) == null)
        expect(IntroRules.columns(safe = 0.0..744.0, widthRegular = true, heightRegular = true) == null)
        // At the threshold: 749 is one column, 750 two.
        expect(IntroRules.columns(safe = 0.0..749.0, widthRegular = true, heightRegular = true) == null)
        expect(IntroRules.columns(safe = 0.0..750.0, widthRegular = true, heightRegular = true) != null)
        // Wide enough but taller than wide: an upright iPad mini (756) and iPad Pro (1032).
        expect(IntroRules.columns(safe = 0.0..756.0, widthRegular = true, heightRegular = true, safeHeight = 1114.0) == null)
        expect(IntroRules.columns(safe = 0.0..1032.0, widthRegular = true, heightRegular = true, safeHeight = 1352.0) == null)
        expect(IntroRules.columns(safe = 0.0..1133.0, widthRegular = true, heightRegular = true, safeHeight = 700.0) != null)
        // An accessibility text size keeps one column.
        expect(IntroRules.columns(safe = 0.0..1133.0, widthRegular = true, heightRegular = true, accessibilityText = true) == null)
        // An iPad mini in landscape: 1000 pt in the middle, halves with the gutter between.
        val pad = IntroRules.columns(safe = 0.0..1133.0, widthRegular = true, heightRegular = true)
        expect(pad?.words == 66.5..542.5)
        expect(pad?.picture == 590.5..1066.5)
    }

    @Test fun columnsMeetOnTheCrease() {
        // The Duo's inner screen in landscape: the crease at 455.5-495.5, off the safe area's middle.
        val duo = IntroRules.columns(safe = 0.0..951.0, widthRegular = true, heightRegular = true, fold = 455.5..495.5)
        expect(duo?.words == 0.0..443.5)
        expect(duo?.picture == 507.5..951.0)
        // A crease that would leave a column under a phone's width: the middle instead.
        val off = IntroRules.columns(safe = 0.0..951.0, widthRegular = true, heightRegular = true, fold = 300.0..340.0)
        expect(off?.words == 0.0..451.5)
        expect(off?.picture == 499.5..951.0)
        // Folded partway, the crease splits whatever the sides: never a gutter across it.
        val book = IntroRules.columns(safe = 0.0..951.0, widthRegular = true, heightRegular = true, fold = 300.0..340.0, foldActive = true)
        expect(book?.words == 0.0..288.0)
        expect(book?.picture == 352.0..951.0)
    }
}

class ControlRulesTests {
    companion object {
        /** First run: no tab at all. */
        val firstRun = ChromeState()

        /** An empty tab on screen. */
        fun emptyTab(others: Int = 0, isPrivate: Boolean = false) = ChromeState(
            hasTab = true, isPrivate = isPrivate, others = others, listCount = 1 + if (isPrivate) 0 else others,
            hasPrevious = others > 0 && !isPrivate,
        )

        /** A loaded page. */
        fun page(
            others: Int = 0, condition: PageCondition = PageCondition.Loaded, isPrivate: Boolean = false,
            canGoBack: Boolean = false, canGoForward: Boolean = false, hasNext: Boolean = false,
        ) = ChromeState(
            hasTab = true, hasPage = true, condition = condition, isPrivate = isPrivate, canGoBack = canGoBack, canGoForward = canGoForward,
            others = others, listCount = 1 + others, hasPrevious = others > 0 && !hasNext, hasNext = hasNext, isWebPage = true, isRecordable = true,
        )

        fun gallery(count: Int, isPrivate: Boolean = false, selection: Boolean = true) =
            GalleryState(listCount = count, closableCount = count, isPrivateList = isPrivate, selectionInList = selection && count > 0)
    }

    /** The three places the buttons can sit. */
    private class Bars(val phone: ChromeState) {
        val vertical = phone.copy(usesVerticalBar = true)
        val top = phone.copy(usesTopBar = true)
    }

    private fun barsOf(state: ChromeState) = Bars(state)

    // MARK: §8 rows

    @Test fun firstRunShowsMoreWithNewTabAndBumpsEveryGesture() {
        val rules = ControlRules(firstRun)
        expect(rules.back == ControlVisibility.Hidden)
        expect(rules.forward == ControlVisibility.Hidden)
        expect(rules.newTab == ControlVisibility.Hidden && rules.moreNewTab)
        expect(rules.more == ControlVisibility.Shown)
        expect(rules.tabsSlot == TabsSlotFace.Hidden)
        expect(!rules.swipeUpOpensGallery)
        expect(!rules.barSwipeSwitchesTabs)
        expect(!rules.offersNewTabCard)
        expect(!rules.pullToRefresh)
        expect(rules.reload == ReloadItem.Hidden)
    }

    /**
     * With nothing open the Tabs slot hides, and the start screen's shortcuts are the visible way to the closed and archived tabs (the page
     * sheet no longer carries them).
     */
    @Test fun noTabsButClosedOrArchivedOffersThemOnTheStartScreen() {
        val state = firstRun.copy(hasClosed = true, hasArchived = true)
        val rules = ControlRules(state)
        expect(rules.tabsSlot == TabsSlotFace.Hidden)
        expect(rules.moreNewTabOpensPrivate)
        expect(rules.startShortcuts == listOf(StartShortcut.PrivateTab, StartShortcut.ReopenClosedTab, StartShortcut.ArchivedTabs))
        // Without them, only the private tab.
        val bare = ControlRules(firstRun)
        expect(bare.startShortcuts == listOf(StartShortcut.PrivateTab))
    }

    /**
     * Import from Another Browser on the start screen while the profile keeps nothing yet, last of the shortcuts; never on a private start
     * screen.
     */
    @Test fun aNewProfilesStartScreenOffersImport() {
        var state = firstRun.copy(offersImport = true)
        expect(ControlRules(state).startShortcuts == listOf(StartShortcut.PrivateTab, StartShortcut.ImportData))
        state = state.copy(hasArchived = true)
        expect(ControlRules(state).startShortcuts == listOf(StartShortcut.PrivateTab, StartShortcut.ArchivedTabs, StartShortcut.ImportData))
        state = state.copy(isPrivate = true)
        expect(ControlRules(state).startShortcuts == listOf(StartShortcut.RegularTab, StartShortcut.ArchivedTabs))
    }

    /**
     * An empty split pane beside a private page is in the window's private mode: its start screen and More offer Leave Private, as an empty
     * private tab's do.
     */
    @Test fun anEmptyPaneInAPrivateWindowOffersLeavePrivate() {
        val state = firstRun.copy(isPrivate = true)
        val rules = ControlRules(state)
        expect(!rules.moreNewTabOpensPrivate)
        expect(rules.startShortcuts == listOf(StartShortcut.RegularTab))
    }

    /** On a page the tabs items are the tabs menu's (and the switcher's), never the start screen's shortcuts. */
    @Test fun aPageKeepsTheTabItemsInTheTabsMenu() {
        val state = page(others = 3).copy(hasClosed = true)
        val rules = ControlRules(state)
        expect(rules.moreNewTabOpensPrivate)
        expect(rules.menuReopenClosedTab)
        expect(!rules.menuArchivedTabs)
        expect(rules.startShortcuts.isEmpty(), "shortcuts are for the start screen only")
    }

    /**
     * An empty tab is a tab (owner, 2026-11-29): New Tab adds another from it, it closes like any tab, and the card past the last tab is
     * there.
     */
    @Test fun emptyTabWithOthersIsATabLikeAnyOther() {
        val rules = ControlRules(emptyTab(others = 2))
        expect(rules.tabsSlot == TabsSlotFace.Tabs)
        expect(rules.swipeUpOpensGallery)
        expect(rules.menuShowAllTabs)
        expect(rules.back == ControlVisibility.Hidden)
        expect(rules.forward == ControlVisibility.Hidden)
        expect(rules.newTab == ControlVisibility.Hidden && rules.moreNewTab, "the phone bar has no +; the sheet's chip is it, on Start too")
        expect(rules.offersNewTabCard, "New Tab always adds a tab, past an empty one too")
        expect(rules.startShortcuts == listOf(StartShortcut.PrivateTab))
        expect(rules.menuNewTab, "a second empty tab, as many as the user wants")
        expect(rules.menuNewPrivateTab)
        expect(rules.menuCloseTab, "an empty tab closes like any tab")
        expect(rules.menuPreviousTab == ControlVisibility.Shown)
        expect(rules.menuNextTab == ControlVisibility.Dimmed)
    }

    /** One empty tab alone is one tab: the switcher shows its New Tab card, as one page tab's card (owner, 2026-11-27 and 2026-11-29). */
    @Test fun emptyTabAloneHasItsCard() {
        val rules = ControlRules(emptyTab())
        expect(rules.tabsSlot == TabsSlotFace.Tabs)
        expect(rules.galleryHasCards)
        expect(rules.swipeUpOpensGallery, "its one card")
        expect(rules.menuShowAllTabs)
        expect(rules.barSwipeSwitchesTabs)
        expect(rules.offersNewTabCard)
        expect(rules.menuPreviousTab == ControlVisibility.Hidden)
        expect(rules.startShortcuts == listOf(StartShortcut.PrivateTab))
        expect(rules.barBesidePill, "Start keeps its own bar shape")
    }

    @Test fun emptyPrivateTabOffersLeavePrivateAndNewPrivateTab() {
        val rules = ControlRules(emptyTab(isPrivate = true))
        expect(!rules.moreNewTabOpensPrivate, "Leave Private: the way out from its start screen")
        expect(rules.startShortcuts == listOf(StartShortcut.RegularTab))
        expect(rules.menuNewTab)
        expect(rules.menuNewPrivateTab, "another private tab is a new tab like any")
        expect(rules.moreNewTab, "the sheet's New Tab chip opens the kind on screen: private")
    }

    @Test fun onePageNoOthersTapsAndSwipesToTheSwitcher() {
        val rules = ControlRules(page())
        expect(rules.tabsSlot == TabsSlotFace.Tabs, "the tap opens the switcher, as the swipe up does")
        expect(rules.galleryHasCards)
        expect(rules.swipeUpOpensGallery, "its one card")
        expect(rules.menuShowAllTabs, "same predicate as the swipe up")
        expect(rules.back == ControlVisibility.Dimmed)
        expect(rules.forward == ControlVisibility.Hidden)
        expect(rules.newTab == ControlVisibility.Hidden && rules.moreNewTab, "the phone bar has no +; the sheet's chip is it")
        expect(rules.offersNewTabCard)
        expect(rules.pullToRefresh)
        expect(rules.menuPreviousTab == ControlVisibility.Hidden)
        expect(rules.menuNextTab == ControlVisibility.Hidden)
        expect(rules.menuCloseTab)
        expect(rules.menuNewTab && rules.menuNewPrivateTab)
        expect(rules.startShortcuts.isEmpty())
    }

    @Test fun theTabsTapAndTheSwipeUpShareOnePredicate() {
        val states = listOf(firstRun, emptyTab(), emptyTab(others = 2), page(),
            page(isPrivate = true), page(others = 2))
        val opens = listOf(false, true, true, true, true, true)
        for ((state, wanted) in states.zip(opens)) {
            val rules = ControlRules(state)
            expect((rules.tabsSlot == TabsSlotFace.Tabs) == rules.swipeUpOpensGallery)
            expect(rules.swipeUpOpensGallery == wanted, "$state")
        }
    }

    @Test fun backDimsAndForwardHides() {
        expect(ControlRules(page(canGoBack = true)).back == ControlVisibility.Shown)
        expect(ControlRules(page(canGoForward = true)).forward == ControlVisibility.Shown)
        expect(ControlRules(page()).forward == ControlVisibility.Hidden)
    }

    @Test fun theDuoVerticalBarDimsInsteadOfHidingInsideAMode() {
        val state = page().copy(usesVerticalBar = true)
        val rules = ControlRules(state)
        expect(rules.back == ControlVisibility.Dimmed)
        expect(rules.forward == ControlVisibility.Dimmed)
        // Between modes it still changes shape: Start hides them.
        val start = emptyTab().copy(usesVerticalBar = true)
        expect(ControlRules(start).forward == ControlVisibility.Hidden)
        expect(ControlRules(start).back == ControlVisibility.Hidden)
    }

    /**
     * The wide top bar (the Duo's inner screen, iPad): Back and Forward are always in the row, dimmed when they have nothing to do, on the
     * start screen and in the reader too.
     */
    @Test fun theTopBarAlwaysShowsBackAndForward() {
        var state = page().copy(usesTopBar = true)
        expect(ControlRules(state).back == ControlVisibility.Dimmed)
        expect(ControlRules(state).forward == ControlVisibility.Dimmed)
        state = state.copy(canGoBack = true, canGoForward = true)
        expect(ControlRules(state).back == ControlVisibility.Shown)
        expect(ControlRules(state).forward == ControlVisibility.Shown)
        state = state.copy(isReaderOpen = true)
        expect(ControlRules(state).forward == ControlVisibility.Dimmed)
        state = state.copy(canGoForward = false)
        expect(ControlRules(state).forward == ControlVisibility.Dimmed)
        val start = emptyTab().copy(usesTopBar = true)
        expect(ControlRules(start).back == ControlVisibility.Dimmed)
        expect(ControlRules(start).forward == ControlVisibility.Dimmed)
        expect(ControlRules(emptyTab()).back == ControlVisibility.Hidden, "elsewhere Start still hides them")
    }

    @Test fun severalTabs() {
        val middle = ControlRules(page(others = 2, hasNext = true))
        expect(middle.tabsSlot == TabsSlotFace.Tabs)
        expect(middle.swipeUpOpensGallery)
        expect(!middle.offersNewTabCard, "the card shows only past the last tab")
        expect(middle.menuNextTab == ControlVisibility.Shown)
        val last = ControlRules(page(others = 2))
        expect(last.offersNewTabCard)
        expect(last.menuNextTab == ControlVisibility.Dimmed)
        expect(last.menuPreviousTab == ControlVisibility.Shown)
    }

    @Test fun privateOnlyIsLikeOnePage() {
        val rules = ControlRules(page(isPrivate = true))
        expect(rules.tabsSlot == TabsSlotFace.Tabs)
        expect(rules.swipeUpOpensGallery)
        expect(rules.menuShowAllTabs)
        expect(rules.blockingToggle, "kept for the private session only")
        expect(rules.desktopSite)
    }

    @Test fun privatePlusRegularShowsTabs() {
        val state = page(isPrivate = true).copy(others = 1)
        val rules = ControlRules(state)
        expect(rules.tabsSlot == TabsSlotFace.Tabs)
        expect(rules.swipeUpOpensGallery)
        expect(rules.menuPreviousTab == ControlVisibility.Hidden, "this list has one tab")
    }

    @Test fun loadingSwapsReloadForStop() {
        val rules = ControlRules(page(condition = PageCondition.Loading))
        expect(rules.reload == ReloadItem.Stop)
        expect(rules.findOnPage)
        expect(rules.zoom)
        expect(rules.pullToRefresh)
        expect(rules.reader == ReaderItem.Hidden)
        expect(!rules.favorite, "a page that never loaded is not a favorite")
    }

    @Test fun thePillReloadFollowsPullToRefresh() {
        // A loaded page: Reload, and its long press Reload Without Cache; private the same.
        for (isPrivate in listOf(false, true)) {
            val rules = ControlRules(page(isPrivate = isPrivate))
            expect(rules.pillReload == PillReloadFace.Reload)
            expect(rules.reloadFromOrigin)
        }
        // Loading: Stop in the same place, and no hard reload behind it.
        val loading = ControlRules(page(condition = PageCondition.Loading))
        expect(loading.pillReload == PillReloadFace.Stop)
        expect(!loading.reloadFromOrigin)
        // Start, error pages (their own button), the reader, the field: nothing.
        expect(ControlRules(emptyTab()).pillReload == PillReloadFace.Hidden)
        expect(ControlRules(firstRun).pillReload == PillReloadFace.Hidden)
        for (condition in listOf(PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            val rules = ControlRules(page(condition = condition))
            expect(rules.pillReload == PillReloadFace.Hidden, "$condition: its page's button reloads")
            expect(!rules.reloadFromOrigin)
        }
        val reader = page().copy(isReaderOpen = true)
        expect(ControlRules(reader).pillReload == PillReloadFace.Hidden)
        val editing = page().copy(isEditing = true)
        expect(ControlRules(editing).pillReload == PillReloadFace.Hidden)
        val faces = mapOf(
            PageCondition.Loading to PillReloadFace.Stop, PageCondition.Loaded to PillReloadFace.Reload, PageCondition.Failed to PillReloadFace.Hidden,
            PageCondition.Crashed to PillReloadFace.Hidden, PageCondition.AwaitingResubmit to PillReloadFace.Hidden,
        )
        // One predicate with the gesture (principle 3), in every condition.
        for (condition in PageCondition.entries) {
            for (readerOpen in listOf(false, true)) {
                val state = page(condition = condition).copy(isReaderOpen = readerOpen)
                val rules = ControlRules(state)
                expect((rules.pillReload != PillReloadFace.Hidden) == rules.pullToRefresh, "$condition reader $readerOpen")
                expect(rules.pillReload == if (readerOpen) PillReloadFace.Hidden else faces[condition], "$condition reader $readerOpen")
            }
        }
        // The vertical bar and the top bar change nothing: the glyph is in the pill.
        val duo = page().copy(usesVerticalBar = true)
        expect(ControlRules(duo).pillReload == PillReloadFace.Reload)
    }

    @Test fun failedPageKeepsWhatCanBeTheCause() {
        val rules = ControlRules(page(condition = PageCondition.Failed))
        expect(rules.reload == ReloadItem.Reload)
        expect(!rules.findOnPage)
        expect(!rules.zoom)
        expect(rules.reader == ReaderItem.Hidden)
        expect(!rules.favorite)
        expect(rules.shareAndCopy)
        expect(rules.desktopSite)
        expect(rules.blockingToggle)
        expect(!rules.pullToRefresh, "Try Again owns it")
        expect(rules.back == ControlVisibility.Dimmed && rules.moreNewTab)
    }

    @Test fun readLaterFollowsFavoritesAndTheCopyOpensOnlyForNetworkFailures() {
        for (condition in listOf(PageCondition.Loaded, PageCondition.Loading, PageCondition.Failed, PageCondition.Crashed)) {
            val rules = ControlRules(page(condition = condition))
            expect(rules.readLater == rules.favorite, "$condition")
            expect(rules.readLater == (condition == PageCondition.Loaded), "$condition")
        }
        val reader = page(condition = PageCondition.Failed).copy(isReaderOpen = true)
        expect(ControlRules(reader).readLater, "the saved copy over a failed load can be removed")
        // Swift asks with NSURLError's codes, which Android does not have. LoadFailure is what both phones make of an error first.
        for (failure in listOf(LoadFailure.Offline, LoadFailure.TimedOut, LoadFailure.NotFound, LoadFailure.Refused, LoadFailure.NotAnswering)) {
            expect(ControlRules.opensSavedCopy(failure), "$failure")
        }
        expect(!ControlRules.opensSavedCopy(LoadFailure.NotPrivate), "a certificate error: its warning must stay in front")
        expect(!ControlRules.opensSavedCopy(LoadFailure.Other), "a cancelled load, or an error that is not the network's")
    }

    @Test fun pageAppearanceMenuOnEveryWebPage() {
        var state = page()
        expect(ControlRules(state).pageAppearanceMenu, "in any colors of Plain's")
        state = state.copy(isPrivate = true)
        expect(ControlRules(state).pageAppearanceMenu, "private tabs keep it for the session")
        for (condition in listOf(PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(!ControlRules(state).pageAppearanceMenu, "$condition")
        }
        state = state.copy(condition = PageCondition.Loaded, isReaderOpen = true)
        expect(!ControlRules(state).pageAppearanceMenu, "under the reader it acts out of sight")
    }

    @Test fun pageAppearanceIndicatorOnlyWhilePlainChangesThePage() {
        var state = page()
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Hidden, "as the site made it, by default")
        state = state.copy(pageAppearance = PageAppearance.Dark)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Dark)
        state = state.copy(pageAppearance = PageAppearance.Light)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Light, "on any site: a dark-only one is lightened")
        state = state.copy(pageAppearance = PageAppearance.Off)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Hidden)
        state = state.copy(pageAppearanceIsOwn = true)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Off, "the way back stays where it was chosen")
        state = state.copy(isEditing = true)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Hidden, "the field takes the pill")
        state = state.copy(isEditing = false, isReaderOpen = true)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Hidden)
        state = state.copy(isReaderOpen = false, condition = PageCondition.Failed)
        expect(ControlRules(state).pageAppearanceIndicator == PageAppearanceIndicator.Hidden)
    }

    @Test fun crashedAndResendPagesAreReduced() {
        for (condition in listOf(PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            val rules = ControlRules(page(condition = condition))
            expect(rules.reload == ReloadItem.Reload)
            expect(!rules.findOnPage)
            expect(!rules.zoom)
            expect(!rules.desktopSite)
            expect(!rules.blockingToggle)
            expect(!rules.favorite)
            expect(rules.shareAndCopy)
            expect(!rules.pullToRefresh)
        }
    }

    @Test fun readerHidesWhatActsOnTheHiddenPage() {
        val state = page(canGoBack = true, canGoForward = true).copy(isReaderOpen = true)
        val rules = ControlRules(state)
        expect(rules.reload == ReloadItem.Hidden)
        expect(rules.findOnPage)
        expect(rules.reader == ReaderItem.Hide)
        expect(!rules.zoom)
        expect(!rules.desktopSite)
        expect(!rules.blockingToggle)
        expect(rules.favorite)
        expect(!rules.pullToRefresh)
        expect(rules.forward == ControlVisibility.Dimmed)
        expect(!rules.savePDF)
    }

    @Test fun readerAndPDFItemsOnlyWhereTheyApply() {
        var state = page()
        expect(ControlRules(state).reader == ReaderItem.Hidden)
        state = state.copy(isReaderAvailable = true)
        expect(ControlRules(state).reader == ReaderItem.Show)
        state = state.copy(isPDF = true)
        expect(ControlRules(state).savePDF)
        state = state.copy(condition = PageCondition.Loading)
        expect(!ControlRules(state).savePDF)
    }

    @Test fun translateOnlyOnAForeignPageThatShows() {
        var state = page()
        expect(ControlRules(state).translate == TranslateItem.Hidden, "a page in a language the user reads")
        state = state.copy(isForeignLanguage = true)
        expect(ControlRules(state).translate == TranslateItem.Translate)
        state = state.copy(condition = PageCondition.Loading)
        expect(ControlRules(state).translate == TranslateItem.Hidden, "wait for the page before offering")
        state = state.copy(isTranslated = true)
        expect(ControlRules(state).translate == TranslateItem.ShowOriginal, "a translated page loading more keeps the way back")
        state = state.copy(condition = PageCondition.Loaded)
        expect(ControlRules(state).translate == TranslateItem.ShowOriginal)
        for (condition in listOf(PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(ControlRules(state).translate == TranslateItem.Hidden, "$condition")
        }
        state = state.copy(isWebPage = false)
        expect(ControlRules(state).translate == TranslateItem.Hidden)
    }

    @Test fun translateFollowsThePageUnderTheReader() {
        var state = page().copy(isReaderOpen = true)
        expect(ControlRules(state).translate == TranslateItem.Hidden, "an article in a language the user reads")
        state = state.copy(isForeignLanguage = true)
        expect(ControlRules(state).translate == TranslateItem.Translate, "a foreign page, reader open")
        state = state.copy(condition = PageCondition.Loading)
        expect(ControlRules(state).translate == TranslateItem.Translate, "the article has finished; the page's load state does not gate it")
        state = state.copy(condition = PageCondition.Loaded, isTranslated = true)
        expect(ControlRules(state).translate == TranslateItem.ShowOriginal, "translated page, reader open")
        state = state.copy(isForeignLanguage = false)
        expect(ControlRules(state).translate == TranslateItem.ShowOriginal, "the way back stays")
        for (condition in listOf(PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(ControlRules(state).translate == TranslateItem.ShowOriginal, "the reader stays over $condition")
        }
        state = state.copy(condition = PageCondition.Loaded, isWebPage = false)
        expect(ControlRules(state).translate == TranslateItem.Hidden)
    }

    @Test fun printAndPDFOnlyOnWhatFinishedLoading() {
        var state = page()
        expect(ControlRules(state).print)
        expect(ControlRules(state).saveAsPDF)
        for (condition in listOf(PageCondition.Loading, PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(!ControlRules(state).print, "$condition")
            expect(!ControlRules(state).saveAsPDF, "$condition")
        }
        state = state.copy(condition = PageCondition.Loaded, isPDF = true, isWebPage = false)
        expect(ControlRules(state).print, "a PDF prints")
        expect(!ControlRules(state).saveAsPDF, "a PDF is saved with Save PDF to Files")
        state = page(condition = PageCondition.Loading)
        state = state.copy(isReaderOpen = true)
        expect(ControlRules(state).print, "the reader prints its article")
        expect(ControlRules(state).saveAsPDF)
        expect(!ControlRules(emptyTab()).print)
    }

    @Test fun fullPageOnAFinishedWebPageOrTheReader() {
        var state = page().copy(isWebPage = true)
        expect(ControlRules(state).fullPage)
        for (condition in listOf(PageCondition.Loading, PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(!ControlRules(state).fullPage, "$condition")
        }
        state = state.copy(condition = PageCondition.Loaded, isPDF = true)
        expect(!ControlRules(state).fullPage, "an https PDF is already the document")
        state = state.copy(isWebPage = false)
        expect(!ControlRules(state).fullPage, "a PDF is already the document")
        state = page(condition = PageCondition.Loading)
        state = state.copy(isReaderOpen = true)
        expect(ControlRules(state).fullPage, "the reader's article")
        state = page()
        state = state.copy(isWebPage = true, isHidingItems = true)
        expect(!ControlRules(state).fullPage, "not mid-pick")
        expect(!ControlRules(emptyTab()).fullPage)
    }

    @Test fun hideItemsOnALoadedWebPageItself() {
        var state = page().copy(isWebPage = true)
        expect(ControlRules(state).hideItems)
        expect(!ControlRules(state).showHiddenItems, "nothing hidden yet")
        state = state.copy(hiddenItemCount = 2)
        expect(ControlRules(state).showHiddenItems)
        for (condition in listOf(PageCondition.Loading, PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(!ControlRules(state).hideItems, "$condition")
            expect(!ControlRules(state).showHiddenItems, "$condition")
        }
        state = state.copy(condition = PageCondition.Loaded, isReaderOpen = true)
        expect(!ControlRules(state).hideItems, "not under the reader")
        state = state.copy(isReaderOpen = false, isEditing = true)
        expect(!ControlRules(state).hideItems, "not while editing")
        state = state.copy(isEditing = false, isWebPage = false, isPDF = true)
        expect(!ControlRules(state).hideItems, "not on a PDF")
        expect(!ControlRules(emptyTab()).hideItems)
    }

    @Test fun pickingItemsTakesTheBarAsFindDoes() {
        var state = page().copy(isWebPage = true)
        expect(ControlRules(state).barShown)
        state = state.copy(isHidingItems = true)
        expect(!ControlRules(state).barShown)
        expect(!ControlRules(state).acceptsBarGestures)
    }

    @Test fun cookieBannerSwitchOnThePageItself() {
        var state = page()
        expect(ControlRules(state).cookieBanners == CookieBannersItem.TurnOff)
        state = state.copy(isCookieBannersOff = true)
        expect(ControlRules(state).cookieBanners == CookieBannersItem.TurnOn)
        state = state.copy(isPrivate = true)
        expect(ControlRules(state).cookieBanners == CookieBannersItem.TurnOn, "private tabs keep it for the session")
        for (condition in listOf(PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            state = state.copy(condition = condition)
            expect(ControlRules(state).cookieBanners == CookieBannersItem.Hidden, "$condition")
        }
        state = state.copy(condition = PageCondition.Loaded, isReaderOpen = true)
        expect(ControlRules(state).cookieBanners == CookieBannersItem.Hidden)
        expect(ControlRules(emptyTab()).cookieBanners == CookieBannersItem.Hidden)
    }

    @Test fun editingHidesTheBarAndItsGestures() {
        val state = page(others = 2).copy(isEditing = true)
        val rules = ControlRules(state)
        expect(!rules.barShown)
        expect(!rules.acceptsBarGestures)
        expect(ControlRules(firstRun).barShown)
        val finding = page().copy(isFindOpen = true)
        expect(!ControlRules(finding).barShown, "the find bar replaces the page's bar")
    }

    @Test fun theStartBarSitsBesideThePill() {
        expect(ControlRules(firstRun).barBesidePill)
        expect(ControlRules(emptyTab(others = 2)).barBesidePill)
        val editing = emptyTab().copy(isEditing = true)
        expect(!ControlRules(editing).barBesidePill, "the field takes the whole width")
        val duo = emptyTab().copy(usesVerticalBar = true)
        expect(!ControlRules(duo).barBesidePill, "the vertical bar packs its own items")
        expect(!ControlRules(page()).barBesidePill, "a page has the full bar")
    }

    @Test fun theStartScreenRecedesWhileTyping() {
        var state = emptyTab().copy(isEditing = true)
        expect(!ControlRules(state).startScreenRecedes, "an empty field keeps the mark")
        state = state.copy(hasQuery = true)
        expect(ControlRules(state).startScreenRecedes)
        state = state.copy(isEditing = false)
        expect(!ControlRules(state).startScreenRecedes, "the field closed: the mark comes back")
        val page = page().copy(isEditing = true, hasQuery = true)
        expect(!ControlRules(page).startScreenRecedes, "no start screen on a page")
    }

    @Test fun theStartScreenRecedesForTheFieldsOwnRows() {
        var state = emptyTab().copy(isEditing = true, showsFocusRows = true)
        expect(ControlRules(state).startScreenRecedes, "recent pages take the paper the mark kept company")
        state = state.copy(showsFocusRows = false)
        expect(!ControlRules(state).startScreenRecedes, "first run: the mark keeps the empty field company")
    }

    @Test fun downloadsOnlyAfterOneRan() {
        var state = page()
        expect(!ControlRules(state).downloads)
        state = state.copy(hasDownloads = true)
        expect(ControlRules(state).downloads)
    }

    @Test fun findOpenStopsTheBarGestures() {
        var state = page(others = 2)
        expect(ControlRules(state).acceptsBarGestures)
        state = state.copy(isFindOpen = true)
        expect(!ControlRules(state).acceptsBarGestures)
    }

    @Test fun openInOtherPaneNeedsASplit() {
        var state = page()
        expect(!ControlRules(state).openInOtherPane)
        state = state.copy(canSplit = true)
        expect(ControlRules(state).openInOtherPane)
        expect(!ControlRules(state).paneItems)
        state = state.copy(condition = PageCondition.Failed)
        expect(!ControlRules(state).openInOtherPane)
    }

    @Test fun duoSplitActsOnTheFocusedPane() {
        val state = page(others = 1).copy(canSplit = true, isSplit = true)
        val rules = ControlRules(state)
        expect(!rules.openInOtherPane, "the other pane already shows")
        expect(rules.paneItems)
        expect(rules.tabsSlot == TabsSlotFace.Tabs, "the other pane's tab counts")
        val empty = emptyTab(others = 1).copy(canSplit = true, isSplit = true)
        expect(ControlRules(empty).paneItems, "an empty pane can still be swapped or closed")
    }

    @Test fun sidePaneShowsWhereItFitsAndTakesHistoryAndFind() {
        var state = page()
        expect(ControlRules(state).sidePane == SidePaneItem.Hidden, "phones and the outer screen have no side pane")
        expect(!ControlRules(state).historyInSidePane)
        expect(!ControlRules(state).findInSidePane)
        state = state.copy(canShowSidePane = true)
        expect(ControlRules(state).sidePane == SidePaneItem.Show)
        expect(ControlRules(state).historyInSidePane)
        expect(ControlRules(state).findInSidePane)
        state = state.copy(isSidePaneOpen = true)
        expect(ControlRules(state).sidePane == SidePaneItem.Hide)
        state = state.copy(isReaderOpen = true)
        expect(!ControlRules(state).findInSidePane, "the reader on the page keeps the find bar")
        val start = emptyTab().copy(canShowSidePane = true)
        expect(ControlRules(start).sidePane == SidePaneItem.Show, "History is useful on the start screen too")
    }

    @Test fun aSidePaneOverASplitHidesThePaneItems() {
        var state = page(others = 1).copy(canSplit = true, isSplit = true, canShowSidePane = true, isSidePaneOpen = true)
        expect(!ControlRules(state).paneItems, "the side pane has the second pane's place")
        state = state.copy(isSplit = false)
        expect(!ControlRules(state).openInOtherPane, "a split would have nowhere to show")
    }

    @Test fun sideTabsMakeTheSidebarTheSwitcher() {
        var state = page().copy(sideTabs = true)
        val rules = ControlRules(state)
        expect(rules.tabsSlot == TabsSlotFace.Tabs, "the slot shows and hides the sidebar")
        expect(!rules.swipeUpOpensGallery, "the sidebar is the switcher")
        expect(!rules.menuShowAllTabs, "nothing else to show")
        state = state.copy(others = 2)
        expect(ControlRules(state).menuShowAllTabs)
        expect(!ControlRules(state).swipeUpOpensGallery)
    }

    /**
     * The skinny bar (owner, 2026-12-01): beside the sidebar the top bar keeps Back, Forward, the pill and the sidebar's toggle (the tabs
     * slot); New Tab and More move to the sidebar.
     */
    @Test fun theSkinnyBarKeepsNavigationOnly() {
        for (start in listOf(false, true)) {
            var state = (if (start) emptyTab(others = 2) else page(others = 2)).copy(usesTopBar = true)
            expect(!ControlRules(state).usesSkinnyBar, "no sidebar, the full top bar")
            expect(ControlRules(state).more == ControlVisibility.Shown)
            expect(ControlRules(state).newTab == ControlVisibility.Shown)
            state = state.copy(sideTabs = true)
            val rules = ControlRules(state)
            expect(rules.usesSkinnyBar)
            expect(rules.newTab == ControlVisibility.Hidden, "the sidebar's New Tab")
            expect(rules.more == ControlVisibility.Hidden, "the sidebar's More")
            expect(rules.tabsSlot == TabsSlotFace.Tabs, "the sidebar's toggle")
            expect(rules.back.isVisible && rules.forward.isVisible, "Back and Forward stay, dim when inert")
            expect(!rules.moreNewTab, "the sidebar's New Tab, not a chip")
        }
        // The bottom bars never lose them.
        val phone = page(others = 2).copy(sideTabs = true)
        expect(!ControlRules(phone).usesSkinnyBar)
        expect(ControlRules(phone).more == ControlVisibility.Shown)
    }

    @Test fun reopenAndArchiveFollowTheirStores() {
        var state = page(others = 1)
        expect(!ControlRules(state).menuReopenClosedTab)
        expect(!ControlRules(state).menuArchivedTabs)
        state = state.copy(hasClosed = true, hasArchived = true)
        expect(ControlRules(state).menuReopenClosedTab)
        expect(ControlRules(state).menuArchivedTabs)
    }

    /** Tab undo is off in private (docs/state-rules.md, "Closing a tab"): it would leave private to bring back a regular tab. */
    @Test fun tabUndoIsOffInPrivate() {
        var state = page(others = 1).copy(hasClosed = true, isPrivate = true)
        val rules = ControlRules(state)
        expect(!rules.offersTabUndo)
        expect(!rules.menuReopenClosedTab)
        expect(!rules.allows(KeyShortcut.ReopenClosedTab))
        expect(!rules.allows(KeyShortcut.UndoCloseTab))
        expect(!rules.allows(KeyShortcut.RedoTabChange))
        val start = firstRun.copy(hasTab = true, isPrivate = true, hasClosed = true)
        expect(!ControlRules(start).startShortcuts.contains(StartShortcut.ReopenClosedTab))
        state = state.copy(isPrivate = false)
        expect(ControlRules(state).allows(KeyShortcut.UndoCloseTab))
        expect(ControlRules(state).allows(KeyShortcut.RedoTabChange))
        expect(ControlRules(state).allows(KeyShortcut.ReopenClosedTab))
    }

    /** Leave Private is in the page sheet on every private tab, a page too (owner D2 = B). */
    @Test fun leavePrivateOnEveryPrivateTab() {
        var state = page(others = 1).copy(isPrivate = true)
        expect(!ControlRules(state).moreNewTabOpensPrivate)
        state = state.copy(isPrivate = false)
        expect(ControlRules(state).moreNewTabOpensPrivate)
    }

    /** Close All asks with the same words in both modes, everywhere (owner D8 = A). */
    @Test fun closeAllWordsAreTheSameEverywhere() {
        expect(english(CloseAllWording.title(count = 5, isPrivate = false)) == "Close All 5 Tabs")
        expect(english(CloseAllWording.title(count = 3, isPrivate = true)) == "Close All 3 Private Tabs")
        expect(english(CloseAllWording.title(count = 1, isPrivate = false)) == "Close 1 Tab")
        expect(english(CloseAllWording.title(count = 1, isPrivate = true)) == "Close 1 Private Tab")
    }

    /**
     * A lone fallback tab is the start screen with nothing open (principle 1 of the tab model): no Tabs slot, no New Tab card, no Close Tab.
     * New Tab stays (owner, 2026-12-22).
     */
    @Test fun aLoneFallbackStandsForNoTab() {
        val state = firstRun.copy(hasTab = true, isFallback = true, listCount = 1, usesVerticalBar = true)
        val rules = ControlRules(state)
        expect(rules.standsForNoTab)
        expect(rules.tabsSlot == TabsSlotFace.Hidden)
        expect(rules.newTab == ControlVisibility.Shown)
        expect(!rules.offersNewTabCard)
        expect(!rules.menuCloseTab)
    }

    /**
     * With nothing open, regular or private, Tabs keeps its place in the wide top bar and opens the empty switcher; the phone bar and the
     * Duo's outer bar hide it (2026-12-22).
     */
    @Test fun tabsStaysInTheTopBarWithNothingOpen() {
        for (isPrivate in listOf(false, true)) {
            val state = firstRun.copy(hasTab = true, isFallback = true, isPrivate = isPrivate, listCount = 1)
            val bars = barsOf(state)
            expect(ControlRules(bars.top).tabsButton == ControlVisibility.Shown && ControlRules(bars.top).opensGallery)
            expect(ControlRules(bars.vertical).tabsButton == ControlVisibility.Hidden && !ControlRules(bars.vertical).opensGallery)
            expect(ControlRules(bars.phone).tabsSlot == TabsSlotFace.Hidden && !ControlRules(bars.phone).swipeUpOpensGallery)
        }
    }

    /**
     * Closing the last tab of a list leaves that list with no tabs, regular or private, whatever the other list holds (owner, 2026-12-07): the
     * fallback alone in its list still stands for "no tab" (no New Tab card, no Close Tab); only the Tabs slot stays, as the way to the other
     * list's tabs. Until then a tab in the other list made it a tab like any other, so closing the last private tab looked like a New Private
     * Tab.
     */
    @Test fun aFallbackAloneInItsListStandsForNoTabBesideTheOtherList() {
        var state = firstRun.copy(hasTab = true, isFallback = true, isPrivate = true, listCount = 1, others = 3, usesVerticalBar = true)
        val rules = ControlRules(state)
        expect(rules.standsForNoTab)
        expect(rules.newTab == ControlVisibility.Shown)
        expect(!rules.offersNewTabCard)
        expect(!rules.menuCloseTab)
        expect(!rules.menuCloseOtherTabs)
        expect(!rules.barSwipeSwitchesTabs)
        expect(rules.tabsSlot == TabsSlotFace.Tabs, "the other list's tabs are one tap away")
        expect(rules.galleryHasCards)
        // Another tab in its own list: the fallback is a tab like any other.
        state = state.copy(listCount = 2)
        val withTabs = ControlRules(state)
        expect(!withTabs.standsForNoTab)
        expect(withTabs.menuCloseTab)
        expect(withTabs.newTab == ControlVisibility.Shown)
    }

    // MARK: Gallery (§6)
    @Test fun galleryEmptyListHasOneNewTabButton() {
        val rules = GalleryRules(gallery(count = 0))
        expect(!rules.newTabButton)
        expect(!rules.done)
        expect(!rules.more)
        expect(GalleryRules(gallery(count = 1)).newTabButton)
    }

    @Test fun galleryDoneOnlyWithTheScreenTabInTheList() {
        expect(GalleryRules(gallery(count = 2)).done)
        expect(!GalleryRules(gallery(count = 2, selection = false)).done)
    }

    @Test fun galleryMoreHidesWhenItsMenuIsEmpty() {
        var state = gallery(count = 1)
        expect(!GalleryRules(state).more, "one card, nothing closed, empty archive")
        state = state.copy(hasClosed = true)
        expect(GalleryRules(state).more)
        expect(GalleryRules(state).reopenClosedTab)
        state = gallery(count = 2)
        expect(GalleryRules(state).closeAllTabs)
        state = state.copy(closableCount = 1)
        expect(!GalleryRules(state).closeAllTabs, "Close All counts only the tabs it closes")
        state = gallery(count = 1)
        state = state.copy(hasArchived = true)
        expect(GalleryRules(state).archivedTabs)
    }

    /**
     * Search Tabs once there is something to look through: a second card, or an archived tab of the regular list; never where the data source
     * can't search.
     */
    @Test fun gallerySearchTabsNeedsSomethingToFind() {
        var state = gallery(count = 1).copy(canSearch = true)
        expect(!GalleryRules(state).searchTabs, "one card, no archive")
        state = state.copy(hasArchived = true)
        expect(GalleryRules(state).searchTabs)
        expect(GalleryRules(state).more)
        state = gallery(count = 2)
        state = state.copy(canSearch = true)
        expect(GalleryRules(state).searchTabs)
        state = state.copy(canSearch = false)
        expect(!GalleryRules(state).searchTabs, "previews can't search")
        state = gallery(count = 1, isPrivate = true)
        state = state.copy(canSearch = true, hasArchived = true)
        expect(!GalleryRules(state).searchTabs, "private tabs are never archived")
        state = state.copy(listCount = 2)
        expect(GalleryRules(state).searchTabs)
    }

    @Test fun galleryPrivateListOffersNoReopenOrArchive() {
        val state = gallery(count = 3, isPrivate = true).copy(hasClosed = true, hasArchived = true)
        val rules = GalleryRules(state)
        expect(!rules.reopenClosedTab)
        expect(!rules.archivedTabs)
        expect(!rules.reopenToastAfterClose(cardHasPage = true), "private tabs never come back")
        expect(GalleryRules(gallery(count = 3)).reopenToastAfterClose(cardHasPage = true))
        // An empty tab's card has nothing to bring back.
        expect(!GalleryRules(gallery(count = 3)).reopenToastAfterClose(cardHasPage = false))
    }

    /** Close All Private Tabs is where people expect to end private browsing, even with one card; the regular list keeps its two-card rule. */
    @Test fun galleryPrivateListOffersCloseAllWithOneCard() {
        val rules = GalleryRules(gallery(count = 1, isPrivate = true))
        expect(rules.closeAllTabs)
        expect(rules.more)
        expect(!GalleryRules(gallery(count = 1)).closeAllTabs)
        expect(!GalleryRules(gallery(count = 0, isPrivate = true)).closeAllTabs)
    }

    /** The tabs menu ends private browsing in one step once two private pages are open. */
    @Test fun tabsMenuClosesAllPrivateTabsWithTwo() {
        var state = page().copy(isPrivate = true, listCount = 1)
        expect(!ControlRules(state).menuCloseAllPrivateTabs, "Close Tab already ends it")
        state = state.copy(listCount = 2)
        expect(ControlRules(state).menuCloseAllPrivateTabs)
        state = state.copy(isPrivate = false)
        expect(!ControlRules(state).menuCloseAllPrivateTabs)
    }

    @Test fun galleryOpensOnTheListOfTheModeOnScreen() {
        expect(GalleryRules.listToOpen(screenTabIsPrivate = false, regularCount = 2, privateCount = 1) == false)
        expect(GalleryRules.listToOpen(screenTabIsPrivate = true, regularCount = 2, privateCount = 1) == true)
        // Opening the switcher never changes the mode (owner, 2026-11-29): an empty private tab
        // with regular pages open opens the empty private list, and the reverse.
        expect(GalleryRules.listToOpen(screenTabIsPrivate = true, regularCount = 2, privateCount = 0) == true)
        expect(GalleryRules.listToOpen(screenTabIsPrivate = false, regularCount = 0, privateCount = 1) == false)
        // No tab on screen: regular first.
        expect(GalleryRules.listToOpen(screenTabIsPrivate = null, regularCount = 0, privateCount = 2) == true)
        expect(GalleryRules.listToOpen(screenTabIsPrivate = null, regularCount = 1, privateCount = 2) == false)
        // Nothing to switch to: never an empty gallery.
        expect(GalleryRules.listToOpen(screenTabIsPrivate = false, regularCount = 0, privateCount = 0) == null)
    }

    @Test fun galleryLastCardNeverLeavesAnEmptyGallery() {
        expect(GalleryRules.afterLastCard(screenTabStillOpen = true, otherListCount = 0) == GalleryAfterLastCard.OpenScreenTab)
        expect(GalleryRules.afterLastCard(screenTabStillOpen = false, otherListCount = 2) == GalleryAfterLastCard.SwitchList)
        expect(GalleryRules.afterLastCard(screenTabStillOpen = false, otherListCount = 0) == GalleryAfterLastCard.Search)
    }

    // MARK: New Tab: "+" in the Duo's bars, the sheet's chip on a phone (docs/research/new-tab.md,
    // docs/research/phone-bar.md)

    @Test fun thePhoneBarIsTheBarWithoutTheDuosBars() {
        val bars = barsOf(page())
        expect(ControlRules(bars.phone).usesPhoneBar)
        expect(!ControlRules(bars.vertical).usesPhoneBar)
        expect(!ControlRules(bars.top).usesPhoneBar)
    }

    @Test fun newTabButtonShowsInEveryStateInTheDuosBarsOnStartToo() {
        // Every page condition, regular or private, first tab or last, side tabs or not.
        for (condition in PageCondition.entries) {
            for (isPrivate in listOf(false, true)) {
                for (hasNext in listOf(false, true)) {
                    val page = page(others = 1, condition = condition, isPrivate = isPrivate, hasNext = hasNext)
                    val bars = barsOf(page)
                    for (bar in listOf(bars.vertical, bars.top)) {
                        expect(ControlRules(bar).newTab == ControlVisibility.Shown, "$condition, private $isPrivate, next $hasNext")
                        expect(!ControlRules(bar).moreNewTab, "one New Tab on screen (principle 8)")
                        val state = bar.copy(sideTabs = true)
                        // The skinny bar beside the sidebar has no "+": the sidebar's New Tab is it.
                        expect(ControlRules(state).newTab == if (state.usesTopBar) ControlVisibility.Hidden else ControlVisibility.Shown)
                    }
                }
            }
        }
        val reader = page().copy(isReaderOpen = true)
        expect(ControlRules(barsOf(reader).vertical).newTab == ControlVisibility.Shown)
        // Start: New Tab adds a tab there too (owner, 2026-11-29), where it shows on a page: the
        // Duo's bars' "+", the phone's sheet chip. Still one New Tab on screen (principle 8).
        for (start in listOf(emptyTab(), emptyTab(others = 3), emptyTab(isPrivate = true))) {
            val bars = barsOf(start)
            for (state in listOf(bars.vertical, bars.top)) {
                expect(ControlRules(state).newTab == ControlVisibility.Shown)
                expect(!ControlRules(state).moreNewTab)
            }
            expect(ControlRules(bars.phone).newTab == ControlVisibility.Hidden)
            expect(ControlRules(bars.phone).moreNewTab)
        }
        // With no tabs too, in both modes: there is always one to add (owner, 2026-12-22).
        for (isPrivate in listOf(false, true)) {
            val fallback = firstRun.copy(hasTab = true, isFallback = true, listCount = 1, isPrivate = isPrivate)
            for (state in listOf(firstRun, fallback)) {
                val none = barsOf(state)
                expect(ControlRules(none.phone).newTab == ControlVisibility.Hidden && ControlRules(none.phone).moreNewTab)
                for (bar in listOf(none.vertical, none.top)) {
                    expect(ControlRules(bar).newTab == ControlVisibility.Shown && !ControlRules(bar).moreNewTab)
                }
            }
        }
    }

    @Test fun thePhoneBarHasNoPlusAndThePageSheetHasNewTab() {
        for (condition in PageCondition.entries) {
            for (isPrivate in listOf(false, true)) {
                for (hasNext in listOf(false, true)) {
                    val rules = ControlRules(page(others = 1, condition = condition, isPrivate = isPrivate, hasNext = hasNext))
                    expect(rules.newTab == ControlVisibility.Hidden, "$condition, private $isPrivate, next $hasNext")
                    expect(rules.moreNewTab)
                    // The other ways in stay: the tabs menu's items and, on the last tab, the card.
                    expect(rules.menuNewTab && rules.menuNewPrivateTab)
                    expect(rules.offersNewTabCard == !hasNext)
                }
            }
        }
        val reader = page().copy(isReaderOpen = true)
        expect(ControlRules(reader).newTab == ControlVisibility.Hidden && ControlRules(reader).moreNewTab)
        // The phone bar keeps the rest: Back, the tabs slot (as the grabber) and More on every page.
        val rules = ControlRules(page())
        expect(rules.back == ControlVisibility.Dimmed && rules.tabsSlot == TabsSlotFace.Tabs && rules.more == ControlVisibility.Shown)
        expect(rules.tabsSlotIsGrabber && rules.barGrabber == ControlVisibility.Shown && rules.tabsButton == ControlVisibility.Hidden)
    }

    // MARK: The phone bar's grabber (owner, 2026-12-11)

    @Test fun thePhoneBarDrawsTheTabsSlotAsTheGrabberOnEveryPage() {
        for (condition in PageCondition.entries) {
            for (isPrivate in listOf(false, true)) {
                for (others in listOf(0, 3)) {
                    var page = page(others = others, condition = condition, isPrivate = isPrivate)
                    val rules = ControlRules(page)
                    val label = "$condition, private $isPrivate, others $others"
                    expect(rules.tabsSlotIsGrabber, label)
                    expect(rules.tabsButton == ControlVisibility.Hidden, "no Tabs button in the row: $label")
                    expect(rules.barGrabber == ControlVisibility.Shown, label)
                    // The swipe up and the grabber share the slot's predicate (principle 3).
                    expect(rules.swipeUpOpensGallery == (rules.barGrabber == ControlVisibility.Shown), label)
                    page = page.copy(isReaderOpen = true)
                    expect(ControlRules(page).barGrabber == ControlVisibility.Shown, "the reader: $label")
                }
            }
        }
    }

    @Test fun theGrabberStepsAsideWithTheBar() {
        val editing = page(others = 2).copy(isEditing = true)
        expect(ControlRules(editing).barGrabber == ControlVisibility.Hidden)
        val find = page(others = 2).copy(isFindOpen = true)
        expect(ControlRules(find).barGrabber == ControlVisibility.Hidden)
        val picking = page(others = 2).copy(isHidingItems = true)
        expect(ControlRules(picking).barGrabber == ControlVisibility.Hidden)
    }

    @Test fun startOnThePhoneHasTheGrabberWhereItHadTabs() {
        // Start, the phone: the slot's predicate as before (a card to show), drawn as the grabber.
        for (start in listOf(emptyTab(), emptyTab(others = 3), emptyTab(isPrivate = true))) {
            val rules = ControlRules(start)
            expect(rules.usesPhoneBar && rules.barBesidePill)
            expect(rules.tabsSlotIsGrabber && rules.tabsButton == ControlVisibility.Hidden)
            expect(rules.barGrabber == (if (rules.tabsSlot == TabsSlotFace.Tabs) ControlVisibility.Shown else ControlVisibility.Hidden))
            expect(rules.swipeUpOpensGallery == (rules.barGrabber == ControlVisibility.Shown))
        }
    }

    @Test fun theDuosBarsAndTheTopBarKeepTheTabsButton() {
        // The Duo's vertical bar, the top bar and the skinny bar, on a page and on Start.
        for (state in listOf(page(others = 2), emptyTab(others = 2))) {
            val bars = barsOf(state)
            for (bar in listOf(bars.vertical, bars.top)) {
                expect(!ControlRules(bar).tabsSlotIsGrabber && ControlRules(bar).barGrabber == ControlVisibility.Hidden)
                expect(ControlRules(bar).tabsButton == ControlVisibility.Shown)
                val other = bar.copy(sideTabs = true)
                expect(ControlRules(other).barGrabber == ControlVisibility.Hidden)
                expect(ControlRules(other).tabsButton == ControlVisibility.Shown, "the sidebar's toggle")
            }
        }
    }

    @Test fun nothingOpenHasNeitherTheButtonNorTheGrabber() {
        val none = ControlRules(firstRun)
        expect(none.tabsButton == ControlVisibility.Hidden && none.barGrabber == ControlVisibility.Hidden)
        expect(!none.moreShowAllTabs)
    }

    @Test fun thePageSheetShowsAllTabsWhereTheGrabberStandsForTabs() {
        // The phone: on every page and on Start with a card, the swipe up's predicate.
        for (state in listOf(page(), page(others = 3), emptyTab(), emptyTab(others = 2))) {
            val rules = ControlRules(state)
            expect(rules.moreShowAllTabs == rules.swipeUpOpensGallery)
            expect(rules.moreShowAllTabs)
        }
        // The Duo's bars and the top bar keep Tabs in the bar: no sheet item.
        val bars = barsOf(page(others = 2))
        expect(!ControlRules(bars.vertical).moreShowAllTabs && !ControlRules(bars.top).moreShowAllTabs)
    }

    @Test fun newTabButtonAndTheSwipePastTheLastTabAgreeOnPages() {
        // The card is the same action as the button, offered only where the swipe can reach it.
        for (hasNext in listOf(false, true)) {
            val page = page(others = 2, hasNext = hasNext)
            val bars = barsOf(page)
            expect(ControlRules(bars.vertical).newTab == ControlVisibility.Shown && ControlRules(bars.top).newTab == ControlVisibility.Shown)
            expect(ControlRules(bars.phone).moreNewTab)
            for (state in listOf(bars.phone, bars.vertical, bars.top)) {
                expect(ControlRules(state).offersNewTabCard == !hasNext)
            }
        }
        // On an empty tab both add another (owner, 2026-11-29: as many new tabs as wanted).
        val empty = barsOf(emptyTab(others = 2))
        expect(ControlRules(empty.vertical).newTab == ControlVisibility.Shown && ControlRules(empty.phone).moreNewTab)
        expect(ControlRules(empty.phone).offersNewTabCard, "the empty tab is last: the card is past it")
    }

    // MARK: Forward in the phone bar (docs/research/phone-bar.md)

    @Test fun forwardJoinsThePhoneBarOnlyWithSomewhereForward() {
        var state = barsOf(page()).phone
        expect(ControlRules(state).forward == ControlVisibility.Hidden, "it gives its slot to the pill")
        state = state.copy(canGoForward = true)
        expect(ControlRules(state).forward == ControlVisibility.Shown)
        state = state.copy(isReaderOpen = true)
        expect(ControlRules(state).forward == ControlVisibility.Dimmed, "does nothing in the reader, but keeps its place")
        // The wide top bar always has it, dimmed with nowhere forward (owner, 2026-11-29).
        var top = barsOf(page()).top
        expect(ControlRules(top).forward == ControlVisibility.Dimmed)
        top = top.copy(canGoForward = true)
        expect(ControlRules(top).forward == ControlVisibility.Shown)
    }

    @Test fun forwardKeepsItsPlaceWhileAFingerIsOnTheBar() {
        for (rule in ControlVisibility.entries) {
            for (isPlaced in listOf(false, true)) {
                // No finger: the rule, whatever is on screen.
                expect(ControlRules.forwardHeld(rule, isPlaced = isPlaced, fingerOnBar = false) == rule)
                val held = ControlRules.forwardHeld(rule, isPlaced = isPlaced, fingerOnBar = true)
                expect(held.isVisible == isPlaced, "the bar's width never changes under a touch: $rule, placed $isPlaced")
            }
        }
        // Nothing to hold when the place already agrees.
        expect(ControlRules.forwardHeld(ControlVisibility.Shown, isPlaced = true, fingerOnBar = true) == ControlVisibility.Shown)
        expect(ControlRules.forwardHeld(ControlVisibility.Dimmed, isPlaced = true, fingerOnBar = true) == ControlVisibility.Dimmed)
        expect(ControlRules.forwardHeld(ControlVisibility.Hidden, isPlaced = false, fingerOnBar = true) == ControlVisibility.Hidden)
        // A Forward that must leave stays but cannot act; one that would arrive waits.
        expect(ControlRules.forwardHeld(ControlVisibility.Hidden, isPlaced = true, fingerOnBar = true) == ControlVisibility.Dimmed)
        expect(ControlRules.forwardHeld(ControlVisibility.Shown, isPlaced = false, fingerOnBar = true) == ControlVisibility.Hidden)
    }
}

class ChromeMayHideTests {
    private fun page(condition: PageCondition = PageCondition.Loaded) = ChromeState(hasTab = true, hasPage = true, condition = condition)

    @Test fun onlyALoadedPageLetsTheBarHide() {
        expect(ControlRules(page()).chromeMayHide)
        for (condition in listOf(PageCondition.Loading, PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            expect(!ControlRules(page(condition)).chromeMayHide)
        }
        val start = ChromeState(hasTab = true)
        expect(!ControlRules(start).chromeMayHide)
    }

    @Test fun editingFindAndAssistiveTechKeepTheBar() {
        val editing = page().copy(isEditing = true)
        expect(!ControlRules(editing).chromeMayHide)
        val finding = page().copy(isFindOpen = true)
        expect(!ControlRules(finding).chromeMayHide)
        val talkBack = page().copy(usesAssistiveTech = true)
        expect(!ControlRules(talkBack).chromeMayHide)
    }

    @Test fun theReaderAndTheDuoBarCanHideThePill() {
        val reader = page().copy(isReaderOpen = true)
        expect(ControlRules(reader).chromeMayHide)
        val duo = page().copy(usesVerticalBar = true)
        expect(ControlRules(duo).chromeMayHide)
    }

    // MARK: On-device AI (§4 Summarize Page, §6 Browse for Me)

    @Test fun summarizePageNeedsAnArticleAndTheModel() {
        val article = page().copy(isReaderAvailable = true, isAIAvailable = true)
        expect(ControlRules(article).summarizePage)
        val reader = article.copy(isReaderOpen = true, isReaderAvailable = false)
        expect(ControlRules(reader).summarizePage)
        val noModel = article.copy(isAIAvailable = false)
        expect(!ControlRules(noModel).summarizePage)
        val notReadable = article.copy(isReaderAvailable = false)
        expect(!ControlRules(notReadable).summarizePage)
        for (condition in listOf(PageCondition.Loading, PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit)) {
            val other = article.copy(condition = condition)
            expect(!ControlRules(other).summarizePage, "$condition")
        }
        val pdf = article.copy(isPDF = true)
        expect(!ControlRules(pdf).summarizePage)
        val foreign = article.copy(isUnreadLanguage = true)
        expect(!ControlRules(foreign).summarizePage, "a summary would be in a language the user doesn't read")
        val translatable = article.copy(isForeignLanguage = true, isUnreadLanguage = true)
        expect(!ControlRules(translatable).summarizePage, "Translate Page helps there")
        val unsupported = article.copy(isSummaryLanguage = false)
        expect(!ControlRules(unsupported).summarizePage, "the model can't write in the page's language: it could only fail")
        val start = ChromeState(hasTab = true, isAIAvailable = true)
        expect(!ControlRules(start).summarizePage)
    }

    @Test fun browseForMeOnlyForASearchWithTheModel() {
        val editing = ChromeState(isEditing = true, hasQuery = true, queryIsSearch = true, isAIAvailable = true)
        expect(ControlRules(editing).browseForMe)
        val private_ = editing.copy(isPrivate = true)
        expect(ControlRules(private_).browseForMe)
        val address = editing.copy(queryIsSearch = false)
        expect(!ControlRules(address).browseForMe)
        val noModel = editing.copy(isAIAvailable = false)
        expect(!ControlRules(noModel).browseForMe)
        val closed = editing.copy(isEditing = false)
        expect(!ControlRules(closed).browseForMe)
    }
}

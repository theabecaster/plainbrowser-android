package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** Parts of the rules that no iPhone test asks about: found by breaking them one by one (`scripts/control-rules-mutants.py`). */
class ControlRulesGapsTests {
    private val page = ChromeState(hasTab = true, hasPage = true, isWebPage = true, listCount = 1)

    private fun rules(state: ChromeState) = ControlRules(state)

    @Test fun theSidebarIsAlwaysThereToToggle() {
        expect(rules(ChromeState(sideTabs = true)).tabsSlot == TabsSlotFace.Tabs, "with nothing open too")
        val phone = rules(page.copy(sideTabs = true))
        expect(!phone.tabsSlotIsGrabber, "the slot is the sidebar's button")
        expect(phone.barGrabber == ControlVisibility.Hidden)
        expect(phone.tabsButton == ControlVisibility.Shown)
    }

    @Test fun privateTabsHaveTheirOwnCloseAll() {
        expect(!rules(page.copy(isPrivate = true, listCount = 2, closableInList = 2)).menuCloseAllTabs)
    }

    @Test fun noTabMeansNoOtherTabs() {
        expect(!rules(ChromeState(closableOthers = 1)).menuCloseOtherTabs)
        expect(rules(page.copy(listCount = 2, closableOthers = 1)).menuCloseOtherTabs)
    }

    @Test fun theReaderFindsInItsArticleOverAFailedPage() {
        val failed = page.copy(condition = PageCondition.Failed)
        expect(!rules(failed).findOnPage)
        expect(rules(failed.copy(isReaderOpen = true)).findOnPage)
    }

    @Test fun aPDFHasItsOwnItems() {
        val pdf = page.copy(isPDF = true)
        expect(rules(pdf).savePDF)
        expect(!rules(pdf.copy(isReaderOpen = true)).savePDF)
        expect(!rules(pdf).hideItems)
        expect(rules(page).hideItems)
    }

    @Test fun onlyAPageOrAPDFPrints() {
        expect(rules(page.copy(isWebPage = false, isPDF = true)).print)
        expect(!rules(page.copy(isWebPage = false)).print)
    }

    @Test fun anAddressThatHistoryLeavesOutIsNoFavorite() {
        expect(rules(page.copy(isRecordable = true)).favorite)
        expect(!rules(page).favorite)
    }

    @Test fun thePanesItemsNeedTheirPlace() {
        expect(!rules(page.copy(isSplit = true)).paneItems, "the split no longer fits")
        expect(rules(page.copy(isSplit = true, canSplit = true)).paneItems)
        val wide = page.copy(canShowSidePane = true)
        expect(rules(wide).sidePane == SidePaneItem.Show)
        expect(rules(wide.copy(isEditing = true)).sidePane == SidePaneItem.Hidden)
        expect(rules(wide).messagesInSidePane)
        expect(!rules(page).messagesInSidePane)
    }

    @Test fun aPrivatePageIsNeverSentInPlain() {
        expect(rules(page).sendInPlain)
        expect(!rules(page.copy(isPrivate = true)).sendInPlain)
    }

    @Test fun theFieldKeepsTheKeysOfHistory() {
        val state = page.copy(canGoBack = true, canGoForward = true)
        for (key in listOf(KeyShortcut.Back, KeyShortcut.Forward)) {
            expect(rules(state).allows(key), "$key")
            expect(!rules(state.copy(isEditing = true)).allows(key), "$key over the field")
        }
    }

    @Test fun theSwitchersMoreShowsForASearchAlone() {
        expect(GalleryRules(GalleryState(listCount = 2, canSearch = true)).more)
        expect(!GalleryRules(GalleryState(listCount = 2)).more)
    }

    @Test fun noNewProfileOverPrivateTabs() {
        expect(GalleryRules(GalleryState(profileCount = 1)).newProfile)
        expect(!GalleryRules(GalleryState(profileCount = 1, isPrivateList = true)).newProfile)
    }
}

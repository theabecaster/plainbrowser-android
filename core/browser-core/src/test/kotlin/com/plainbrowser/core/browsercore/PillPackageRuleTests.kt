package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** The glyph's predicate (docs/state-rules.md §3, "Package glyph in the pill"). */
class PillPackageRuleTests {
    private val page = ChromeState(hasTab = true, hasPage = true)

    private fun ChromeState.pill(face: PagePackageFace) = ControlRules(this).pillPackage(face)

    @Test fun showsOnALoadedOrLoadingPage() {
        expect(page.pill(PagePackageFace.Unsaved) == PagePackageFace.Unsaved)
        expect(page.pill(PagePackageFace.Saved) == PagePackageFace.Saved)
        expect(page.copy(condition = PageCondition.Loading).pill(PagePackageFace.Unsaved) == PagePackageFace.Unsaved)
        expect(page.pill(PagePackageFace.Hidden) == PagePackageFace.Hidden)
    }

    @Test fun hiddenWhereItCannotHelp() {
        expect(page.copy(isPrivate = true).pill(PagePackageFace.Unsaved) == PagePackageFace.Hidden)
        expect(page.copy(hasPage = false).pill(PagePackageFace.Unsaved) == PagePackageFace.Hidden)
        expect(page.copy(isEditing = true).pill(PagePackageFace.Saved) == PagePackageFace.Hidden)
        expect(page.copy(isHidingItems = true).pill(PagePackageFace.Unsaved) == PagePackageFace.Hidden)
        expect(page.copy(condition = PageCondition.Failed).pill(PagePackageFace.Unsaved) == PagePackageFace.Hidden)
        expect(page.copy(condition = PageCondition.Crashed).pill(PagePackageFace.Unsaved) == PagePackageFace.Hidden)
        val reader = page.copy(condition = PageCondition.Failed, isReaderOpen = true)
        expect(reader.pill(PagePackageFace.Unsaved) == PagePackageFace.Unsaved)
    }
}

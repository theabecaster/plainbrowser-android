package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class SiteCommentsRulesTests {
    // MARK: The page sheet's row (section 8)

    @Test fun theRowShowsOnALoadedPageOrReaderWithAKey() {
        var state = ChromeState(hasPage = true, condition = PageCondition.Loaded)
        expect(ControlRules(state).siteComments(hostKey = "nytimes.com"))
        expect(!ControlRules(state).siteComments(hostKey = null))
        state = state.copy(condition = PageCondition.Loading)
        expect(!ControlRules(state).siteComments(hostKey = "nytimes.com"))
        state = state.copy(isReaderOpen = true)
        expect(ControlRules(state).siteComments(hostKey = "nytimes.com"))
        state = state.copy(isReaderOpen = false, condition = PageCondition.Failed)
        expect(!ControlRules(state).siteComments(hostKey = "nytimes.com"))
        state = state.copy(condition = PageCondition.Loaded, isPrivate = true)
        expect(!ControlRules(state).siteComments(hostKey = "nytimes.com"))
        state = state.copy(isPrivate = false, hasPage = false)
        expect(!ControlRules(state).siteComments(hostKey = "nytimes.com"))
    }

    // MARK: The pill's glyph (owner, 2026-12-07, build 2612070846)

    private fun commentablePage() = ChromeState(hasTab = true, hasPage = true, offersMessages = true, hasCommentThread = true)

    @Test fun thePillShowsSiteCommentsOnEveryPageWithAThread() {
        expect(ControlRules(commentablePage()).pillComments)
        val loading = commentablePage().copy(condition = PageCondition.Loading)
        expect(ControlRules(loading).pillComments, "a navigation keeps it: never gone and back")
        val reader = commentablePage().copy(isReaderOpen = true)
        expect(ControlRules(reader).pillComments, "the article's site has its thread")
        val top = commentablePage().copy(usesTopBar = true)
        expect(ControlRules(top).pillComments)
    }

    @Test fun thePillHasNoSiteCommentsWhereThereIsNoThread() {
        val start = commentablePage().copy(hasPage = false)
        expect(!ControlRules(start).pillComments, "the start screen: no page to comment on")
        val noKey = commentablePage().copy(hasCommentThread = false)
        expect(!ControlRules(noKey).pillComments, "a file, about:, a local host: no thread")
        val priv = commentablePage().copy(isPrivate = true)
        expect(!ControlRules(priv).pillComments, "private tabs have no Site Comments")
        val failed = commentablePage().copy(condition = PageCondition.Failed)
        expect(!ControlRules(failed).pillComments)
        val crashed = commentablePage().copy(condition = PageCondition.Crashed)
        expect(!ControlRules(crashed).pillComments)
        val editing = commentablePage().copy(isEditing = true)
        expect(!ControlRules(editing).pillComments, "the field takes the pill")
        val picking = commentablePage().copy(isHidingItems = true)
        expect(!ControlRules(picking).pillComments, "the bar stands aside for Hide Items")
        val unwired = commentablePage().copy(offersMessages = false)
        expect(!ControlRules(unwired).pillComments, "Site Comments rides on Messages")
    }
}

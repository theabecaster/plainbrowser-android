package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** Where Listen to Page is offered, and where the pill shows its glyph. */
class ListenControlRulesTests {
    private fun article() = ChromeState(hasTab = true, hasPage = true, isWebPage = true, isReaderAvailable = true)

    @Test fun offeredOnTheArticlesReaderCanRead() {
        expect(ControlRules(article()).listenToPage)
        val reader = article().copy(isReaderOpen = true, isReaderAvailable = false)
        expect(ControlRules(reader).listenToPage, "the reader's own article")
        val priv = article().copy(isPrivate = true)
        expect(ControlRules(priv).listenToPage, "private tabs too: nothing leaves the phone")
    }

    @Test fun notOfferedWhereThereIsNoArticleToRead() {
        val start = article().copy(hasPage = false)
        expect(!ControlRules(start).listenToPage)
        val plain = article().copy(isReaderAvailable = false)
        expect(!ControlRules(plain).listenToPage, "a page Reader can't read")
        val loading = article().copy(condition = PageCondition.Loading)
        expect(!ControlRules(loading).listenToPage, "the text is not all there")
        val failed = article().copy(condition = PageCondition.Failed)
        expect(!ControlRules(failed).listenToPage)
        val pdf = article().copy(isPDF = true)
        expect(!ControlRules(pdf).listenToPage)
        val post = article().copy(isPostFrame = true)
        expect(!ControlRules(post).listenToPage)
    }

    @Test fun theGlyphShowsOnEveryPageWhileItReads() {
        val other = article().copy(isReaderAvailable = false, condition = PageCondition.Failed)
        expect(ControlRules(other).pillListen(ListenFace.Playing) == ListenFace.Playing, "any page of the window, an error page too")
        expect(ControlRules(other).pillListen(ListenFace.Paused) == ListenFace.Paused)
        expect(ControlRules(other).pillListen(ListenFace.Off) == ListenFace.Off)
        val start = article().copy(hasPage = false)
        expect(ControlRules(start).pillListen(ListenFace.Playing) == ListenFace.Off, "the start screen's pill is the field's")
        val editing = article().copy(isEditing = true)
        expect(ControlRules(editing).pillListen(ListenFace.Playing) == ListenFace.Off)
        val picking = article().copy(isHidingItems = true)
        expect(ControlRules(picking).pillListen(ListenFace.Playing) == ListenFace.Off)
    }
}

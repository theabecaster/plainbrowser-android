package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class PostFrameTests {
    @Test fun thePagesOwnToolsAreAbsentInTheFrame() {
        val state = ChromeState(hasTab = true, hasPage = true, condition = PageCondition.Loaded, isPostFrame = true)
        val rules = ControlRules(state)
        // What needs a real page is gone until the user goes on to the full site.
        expect(!rules.findOnPage)
        expect(!rules.zoom)
        expect(!rules.hideItems)
        expect(!rules.desktopSite)
        expect(!rules.pageAppearanceMenu)
        expect(rules.translate == TranslateItem.Hidden)
        expect(rules.reader == ReaderItem.Hidden)
        expect(rules.cookieBanners == CookieBannersItem.Hidden)
        // The post's real address shares and copies, and Reload reloads the embed.
        expect(rules.shareAndCopy)
        expect(rules.reload == ReloadItem.Reload)
    }
}

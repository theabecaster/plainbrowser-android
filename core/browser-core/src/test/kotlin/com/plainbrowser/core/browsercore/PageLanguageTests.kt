package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Swift: `PageLanguageTests`. */
class PageLanguageTests {
    @Test fun regionsDontMatter() {
        expect(PageLanguage.isRead("en-GB", listOf("en-US")))
        expect(PageLanguage.isRead("pt", listOf("es-US", "pt-BR")))
        expect(!PageLanguage.isRead("fr", listOf("en-US", "es-MX")))
    }

    @Test fun chineseScriptsAreReadSeparately() {
        expect(PageLanguage.isRead("zh-TW", listOf("zh-Hant-US")))
        expect(PageLanguage.isRead("zh-CN", listOf("zh-Hans")))
        expect(!PageLanguage.isRead("zh-Hant", listOf("zh-Hans-CN")))
        expect(PageLanguage.isRead("zh", listOf("zh-Hans")), "plain zh is Simplified")
    }

    @Test fun declaredLanguageMustBeALanguage() {
        assertEquals("fr", PageLanguage.declared("fr"))
        assertEquals("de-DE", PageLanguage.declared(" de-DE "))
        for (none in listOf("", "und", "x-default", "e", "engl", "12", "\n")) assertNull(PageLanguage.declared(none), none)
    }
}

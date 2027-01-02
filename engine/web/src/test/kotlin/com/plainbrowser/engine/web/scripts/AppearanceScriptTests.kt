package com.plainbrowser.engine.web.scripts

import com.plainbrowser.core.browsercore.PageAppearance.Dark
import com.plainbrowser.core.browsercore.PageAppearance.Light
import com.plainbrowser.core.browsercore.PageAppearance.Off
import com.plainbrowser.core.browsercore.PageAppearanceChoices
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Against the iPhone's own texts in `contract/web-scripts`. */
class AppearanceScriptTests {
    private fun shipped(name: String) = File("../../contract/web-scripts/$name.js").readText()
    private val script = AppearanceScript(shipped("dark-pages"))

    @Test fun theChoicesStandInItAsTheIPhoneWritesThem() {
        assertEquals(shipped("dark-pages-with-choices"), script.Chosen(PageAppearanceChoices(Dark, mapOf("m.example.org" to Off, "example.com" to Light))).source)
        assertEquals(shipped("dark-pages"), script.Chosen(PageAppearanceChoices()).source)
        assertEquals(shipped("dark-pages"), script.Chosen(PageAppearanceChoices(Off)).source)
    }

    @Test fun aDocumentThatIsThereIsClearedOfTheNameFirst() {
        val chosen = script.Chosen(PageAppearanceChoices(Dark))
        assertTrue(chosen.late.endsWith(chosen.source))
        assertTrue(chosen.late.startsWith("if (!Object.hasOwn(globalThis, '__plainDarkPages')) Object.defineProperty("))
    }

    @Test fun anotherScriptIsRefused() { assertThrows(IllegalArgumentException::class.java) { AppearanceScript("const DEFAULT = 'on';") } }

    @Test fun theWordsToAPageAreTheIPhones() {
        assertEquals(shipped("dark-pages-choice"), AppearanceScript.choice(Dark, isOwn = true))
        assertEquals(shipped("dark-pages-choice-off"), AppearanceScript.choice(Off, isOwn = false))
        assertEquals(shipped("dark-pages-tell"), AppearanceScript.quietChoice(Dark, isOwn = true))
        assertEquals(shipped("dark-pages-recheck"), AppearanceScript.RECHECK)
    }

    @Test fun withoutADefaultItBeginsOnlyWithTheChosenSites() {
        assertEquals(emptySet<String>(), script.Chosen(PageAppearanceChoices()).origins)
        val some = script.Chosen(PageAppearanceChoices(null, mapOf("example.com" to Dark, "left.example" to Off)))
        assertEquals(setOf("https://example.com", "http://example.com", "https://www.example.com", "http://www.example.com"), some.origins)
        assertEquals(some.origins, script.Chosen(PageAppearanceChoices(Off, mapOf("example.com" to Dark))).origins)
        assertTrue(some.beginsWith("https://www.example.com"))
        for (other in listOf("https://left.example", "https://m.example.com", "https://example.com:8443", "https://example.org", "null")) assertFalse(some.beginsWith(other), other)
    }

    @Test fun aDefaultThatChangesPagesBeginsWithEach() {
        for (pick in listOf(Dark, Light)) {
            val all = script.Chosen(PageAppearanceChoices(pick, mapOf("left.example" to Off)))
            assertEquals(setOf("*"), all.origins)
            assertTrue(all.beginsWith("https://left.example:8443"))
        }
    }

    /** The engine throws at a rule that it cannot read, and that would end the app. */
    @Test fun aHostThatNoRuleCanNameHasNone() {
        val odd = listOf("[::1]", "a..b", "a.example.", "*.example.com", "").associateWith { Dark }
        assertEquals(emptySet<String>(), script.Chosen(PageAppearanceChoices(null, odd)).origins)
        assertEquals(setOf("https://192.168.1.2", "http://192.168.1.2", "https://www.192.168.1.2", "http://www.192.168.1.2"), script.Chosen(PageAppearanceChoices(null, mapOf("192.168.1.2" to Dark))).origins)
    }
}

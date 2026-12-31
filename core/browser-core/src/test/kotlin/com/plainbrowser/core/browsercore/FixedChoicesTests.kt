package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.FixedChoices.MessagesServer
import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test

/**
 * The computed choices, and single values that iOS holds with a test of their own. Those tests sit in other iOS targets: each
 * names its Swift file. The other values are held by the parity check (`tools/parity/fixed-choices.py`).
 */
class FixedChoicesTests {
    /** BrowserCoreTests/PagePopupsTests: a sign-in or a payment needs one; no allow buys a stream of tabs. */
    @Test fun theCapsStaySmall() {
        assertTrue(FixedChoices.popupsOpenedPerPage in 1..5)
        assertTrue(FixedChoices.popupsNeedATap)
    }

    /** BrowserCoreTests/PostViewerTests. */
    @Test fun nothingLoadsBeforeTheTap() = assertFalse(FixedChoices.postViewerLoadsBeforeTap)

    /** FeatureUITests/PassportNotificationsAskTests: quiet delivery would hide a friend's message, so full alerts only. */
    @Test fun neverProvisional() = assertFalse(FixedChoices.notificationsProvisional)

    /** FeatureUITests/ReactionRowsTests: a message menu's quick reactions are one row, never two, and then the emoji button. */
    @Test fun asManyAsFitInOneRow() {
        fun count(width: Double) = FixedChoices.messagesMenuReactionCount(width)
        assertEquals(5, count(402.0), "a phone: five and the button")
        assertEquals(5, count(1_000.0), "never more than five")
        assertEquals(4, count(250.0), "the Duo's side pane at its narrowest: four and the button")
        assertTrue(count(100.0) >= 1, "always one at least")
        assertEquals(1, count(0.0), "no room at all")
        // Narrower never holds more.
        var last = Int.MAX_VALUE
        for (width in 600 downTo 120 step 2) {
            assertTrue(count(width.toDouble()) <= last)
            last = count(width.toDouble())
        }
    }

    /** FeatureUITests/PassportSafetyTests. */
    @Test fun legalPagesOpenInTheAppsLanguageWhenTranslated() {
        val host = "plainbrowser.com"
        assertEquals("https://plainbrowser.com/privacy?lang=es", FixedChoices.privacyPolicyURL(host, "es"))
        assertEquals("https://plainbrowser.com/terms?lang=es", FixedChoices.termsURL(host, "es-419"))
        assertEquals("https://plainbrowser.com/terms", FixedChoices.termsURL(host, "en"))
        assertEquals("https://plainbrowser.com/privacy", FixedChoices.privacyPolicyURL(host, "fr"))
        assertEquals("https://plainbrowser.com/privacy", FixedChoices.privacyPolicyURL(host, null))
        assertEquals("https://plainbrowser.com/site?lang=es", FixedChoices.sitePageURL("es"))
    }

    /** FeatureUITests/PassportSafetyTests and PassportFlowTests: each server's own pages. */
    @Test fun thePagesOfEachServer() {
        assertEquals("https://dev.plainbrowser.com/terms", FixedChoices.termsURL(MessagesServer.Dev.webHost, "en"))
        assertEquals("https://plainbrowser.com/support", FixedChoices.messagesSupportURL(MessagesServer.Prod.webHost))
        assertEquals("https://dev.plainbrowser.com/support", FixedChoices.messagesSupportURL(MessagesServer.Dev.webHost))
        assertEquals("https://dev.plainbrowser.com/get", FixedChoices.sharePlainURL(MessagesServer.Dev.webHost))
        assertEquals(FixedChoices.messagesDevWebHost, MessagesServer.Dev.webHost)
        assertEquals(FixedChoices.messagesProdWebHost, MessagesServer.Prod.webHost)
    }

    /** FeatureUITests/PassportSafetyTests: with no language named, each page is in the one the app runs in. */
    @Test fun legalPagesTakeTheAppsLanguageByThemselves() {
        for ((tag, query) in listOf("en-US" to "", "es-MX" to "?lang=es")) {
            inLocale(tag) {
                for (server in MessagesServer.entries) {
                    val host = server.webHost
                    assertEquals("https://$host/privacy$query", FixedChoices.privacyPolicyURL(host), tag)
                    assertEquals("https://$host/terms$query", FixedChoices.termsURL(host), tag)
                }
                assertEquals("https://plainbrowser.com/site$query", FixedChoices.sitePageURL(), tag)
            }
        }
    }

    /** Android's own: iOS asks its bundle for the language; here it is the one the phone runs the app in. */
    @Test fun theAppsLanguageIsOneThatPlainHas() {
        for ((tag, language) in listOf("es-MX" to "es", "es" to "es", "en-GB" to "en", "fr-FR" to "en", "est" to "en")) {
            inLocale(tag) { assertEquals(language, FixedChoices.appLanguage, tag) }
        }
    }

    private fun inLocale(tag: String, test: () -> Unit) {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag(tag))
            test()
        } finally {
            Locale.setDefault(before)
        }
    }

    /** MessagesTests/EngineTests, with Android's own ids beside the iPhone's. */
    @Test fun serverByBuild() {
        assertEquals(MessagesServer.Prod, MessagesServer.of("api.plainbrowser.com"))
        assertEquals(MessagesServer.Dev, MessagesServer.of("api.dev.plainbrowser.com"))
        for (name in listOf("", "plainbrowser.com", "https://api.plainbrowser.com", "api.dev.plainbrowser.com.example"))
            assertThrows<IllegalArgumentException>(name) { MessagesServer.of(name) }
        assertNotEquals(MessagesServer.Dev.storeName, MessagesServer.Prod.storeName)
        assertEquals("https://api.plainbrowser.com", MessagesServer.Prod.apiBaseURL)
        assertEquals("https://api.dev.plainbrowser.com", MessagesServer.Dev.apiBaseURL)
    }
}

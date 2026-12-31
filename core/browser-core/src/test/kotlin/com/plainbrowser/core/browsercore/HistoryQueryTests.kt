package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What is typed, as the history's index is asked for it. What the index then finds is tested in :core:storage. */
class HistoryQueryTests {
    @Test fun theLeadIsCutAsOnTheIPhone() {
        val leads = contractFile("storage", "search-normalization.json").list("leads")
        compareContract(leads, "typed_lead") { HistoryQuery.lead(it.getValue("text") as String).text }
        compareContract(leads, "typed_is_whole") { HistoryQuery.lead(it.getValue("text") as String).isWhole }
    }

    @Test fun everyWordIsTheBeginningOfAPhrase() {
        val query = HistoryQuery("  github.com/ap  \"x\" -- Doc ")
        assertEquals("\"github.com/ap\"* \"\"\"x\"\"\"* \"Doc\"*", query.pattern)
        assertEquals(null, query.addressPrefix)
        assertEquals(null, query.leadPattern)
        assertEquals("github.com/ap  \"x\" -- doc", query.inputKey)
    }

    @Test fun oneLetterAsksForAddressesOnly() {
        val query = HistoryQuery("G")
        assertEquals("address : ^ \"G\"*", query.pattern)
        assertEquals("^ \"G\"*", query.leadPattern)
        expect(query.matchesAddressesOnly && !HistoryQuery("gi").matchesAddressesOnly)
    }

    @Test fun theLeadOfALongerAddressIsAWholeWord() {
        assertEquals("^ \"github\"*", HistoryQuery("https://www.github").leadPattern)
        assertEquals("^ \"github\"", HistoryQuery("github.co").leadPattern)
        assertEquals("github.co", HistoryQuery("HTTP://github.co").addressPrefix)
        assertEquals(null, HistoryQuery("/").leadPattern)
    }

    @Test fun textWithNothingToSearchForAsksNothing() {
        for (typed in listOf("", "  ", "\"*:(", "\u0000", "https://", "www.")) assertEquals(null, HistoryQuery(typed).pattern, typed)
    }

    @Test fun controlCharactersAreSpaces() = assertEquals("\"a\"* \"b\"*", HistoryQuery("a\u0000b").pattern)

    @Test fun wildcardsAreText() = assertEquals("50\\%\\_a\\\\%", HistoryQuery("50%_a\\").addressLike)
}

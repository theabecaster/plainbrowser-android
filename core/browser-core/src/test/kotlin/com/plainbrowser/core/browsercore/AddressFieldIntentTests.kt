package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The page's address in the field: replace or edit, decided at the first change (BrowserCoreTests/AddressFieldIntentTests.swift). */
class AddressFieldIntentTests {
    private val page = "https://example.com/news/today"
    private val length = page.length

    private fun AddressFieldIntent.after(from: Int, to: Int, of: Int, result: String) = after(from, to, of, result, page)

    @Test fun typingOverTheSelectionIsANewQuery() =
        assertEquals(AddressFieldIntent.NewQuery, AddressFieldIntent.PageAddress.after(0, length, length, "w"))

    @Test fun pastingOverTheSelectionIsANewQuery() =
        assertEquals(AddressFieldIntent.NewQuery, AddressFieldIntent.PageAddress.after(0, length, length, "https://other.org/"))

    @Test fun clearingIsANewQuery() {
        assertEquals(AddressFieldIntent.NewQuery, AddressFieldIntent.PageAddress.after(0, length, length, ""))
        // Cleared after an edit too: what comes next is new.
        assertEquals(AddressFieldIntent.NewQuery, AddressFieldIntent.EditAddress.after(0, 5, 5, ""))
        // One letter at a time, the last one from behind the caret of an edit.
        assertEquals(AddressFieldIntent.NewQuery, AddressFieldIntent.EditAddress.after(1, 1, 1, ""))
    }

    @Test fun typingAtTheCaretIsAnEdit() {
        assertEquals(AddressFieldIntent.EditAddress, AddressFieldIntent.PageAddress.after(length, length, length, page + "s"))
        assertEquals(AddressFieldIntent.EditAddress, AddressFieldIntent.PageAddress.after(20, 20, length, "https://example.com/xnews/today"))
    }

    @Test fun deletingPartIsAnEdit() =
        assertEquals(AddressFieldIntent.EditAddress, AddressFieldIntent.PageAddress.after(length - 5, length, length, "https://example.com/news/"))

    /** The user selected "news" and typed over it. */
    @Test fun replacingPartOfASelectionIsAnEdit() =
        assertEquals(AddressFieldIntent.EditAddress, AddressFieldIntent.PageAddress.after(20, 24, length, "https://example.com/blog/today"))

    @Test fun theFirstChangeDecidesForTheRest() {
        var intent = AddressFieldIntent.PageAddress.after(0, length, length, "e")
        // Typing on after a replace stays a new query, even at a caret.
        intent = intent.after(1, 1, 1, "ex")
        assertEquals(AddressFieldIntent.NewQuery, intent)
        var edit = AddressFieldIntent.PageAddress.after(length, length, length, "$page/")
        // Typing on at the caret stays an edit.
        edit = edit.after(3, 3, length + 1, "httxps://example.com/news/today/")
        assertEquals(AddressFieldIntent.EditAddress, edit)
        // Selecting everything after an edit and typing over it is clearing it: a new query.
        edit = edit.after(0, length + 2, length + 2, "x")
        assertEquals(AddressFieldIntent.NewQuery, edit)
    }

    @Test fun undoBackToTheAddressIsUntouched() {
        assertEquals(AddressFieldIntent.PageAddress, AddressFieldIntent.NewQuery.after(0, 1, 1, page))
        assertEquals(AddressFieldIntent.PageAddress, AddressFieldIntent.EditAddress.after(length, length + 1, length + 1, page))
    }
}

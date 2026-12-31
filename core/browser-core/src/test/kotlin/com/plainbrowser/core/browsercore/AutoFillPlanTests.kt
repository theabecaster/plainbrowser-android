package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoFillPlanTests {
    private val address = AutoFillAddress(
        givenName = "Ada", familyName = "Lovelace", line1 = "12 St James's Square", line2 = "Flat 3", city = "London",
        state = "CA", postalCode = "94016", country = "US", phone = "+1 415 555 0100", email = "ada@example.com"
    )
    private val card = PaymentCard(number = "4242 4242 4242 4242", expiryMonth = 3, expiryYear = 2029, holderName = "Ada Lovelace")

    private fun fill(source: AutoFillSource, form: AutoFillForm, focused: Int) = AutoFillPlan.instructions(source, form, focused, englishWords)
    private fun fields(filled: List<AutoFillInstruction>) = filled.map { it.field }

    private fun checkout(hiddenCity: Boolean = false) =
        formOf(
            AutoFillField(index = 0, autocomplete = "email"),
            AutoFillField(index = 1, autocomplete = "shipping given-name"),
            AutoFillField(index = 2, autocomplete = "shipping family-name"),
            AutoFillField(index = 3, autocomplete = "shipping address-line1"),
            AutoFillField(index = 4, autocomplete = "shipping address-level2", isVisible = !hiddenCity),
            AutoFillField(index = 5, tag = "select", autocomplete = "shipping address-level1"),
            AutoFillField(index = 6, autocomplete = "shipping postal-code", isEditable = true),
            AutoFillField(index = 7, autocomplete = "billing given-name"),
            AutoFillField(index = 8, autocomplete = "billing postal-code"),
            AutoFillField(index = 9, autocomplete = "cc-number"),
            AutoFillField(index = 10, autocomplete = "cc-exp", placeholder = "MM / YY"),
            AutoFillField(index = 11, autocomplete = "cc-csc"),
            AutoFillField(index = 12, autocomplete = "cc-name"),
        )

    @Test fun oneTapFillsTheFocusedBlockOnly() {
        val plan = fill(AutoFillSource.Address(address), checkout(), focused = 1)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), fields(plan))
        assertEquals(listOf("CA", "California"), plan.firstOrNull { it.field == 5 }?.values)
        // The billing block is its own, and the email (no section) another.
        assertEquals(listOf(7, 8), fields(fill(AutoFillSource.Address(address), checkout(), focused = 8)))
        assertEquals(listOf(0), fields(fill(AutoFillSource.Address(address), checkout(), focused = 0)))
    }

    @Test fun aCardNeverGoesIntoAddressFieldsNorAnAddressIntoCardFields() {
        assertTrue(fill(AutoFillSource.Card(card), checkout(), focused = 1).isEmpty())
        assertTrue(fill(AutoFillSource.Address(address), checkout(), focused = 9).isEmpty())
    }

    @Test fun theSecurityCodeIsNeverFilledAndTheKeyboardGoesThere() {
        val form = checkout()
        val plan = fill(AutoFillSource.Card(card), form, focused = 9)
        assertEquals(listOf(
            AutoFillInstruction(field = 9, values = listOf("4242424242424242")),
            AutoFillInstruction(field = 10, values = listOf("03/29")),
            AutoFillInstruction(field = 12, values = listOf("Ada Lovelace")),
        ), plan)
        assertEquals(11, form.securityCodeField(9))
        // Focusing the code offers nothing.
        assertNull(form.group(11))
        assertTrue(fill(AutoFillSource.Card(card), form, focused = 11).isEmpty())
    }

    @Test fun hiddenFieldsGetNothing() {
        // The hidden-field attack: a visible name and email, the rest out of sight.
        val plan = fill(AutoFillSource.Address(address), checkout(hiddenCity = true), focused = 1)
        assertFalse(fields(plan).contains(4))
        val trap = formOf(
            AutoFillField(index = 0, autocomplete = "name"),
            AutoFillField(index = 1, autocomplete = "email"),
            AutoFillField(index = 2, autocomplete = "street-address", isVisible = false),
            AutoFillField(index = 3, autocomplete = "tel", isVisible = false),
            AutoFillField(index = 4, autocomplete = "cc-number", isVisible = false),
        )
        assertEquals(listOf(0, 1), fields(fill(AutoFillSource.Address(address), trap, focused = 0)))
    }

    @Test fun whatTheUserTypedStays() {
        val form = formOf(
            AutoFillField(index = 0, autocomplete = "given-name", isEmpty = false),
            AutoFillField(index = 1, autocomplete = "family-name", isEmpty = false),
            AutoFillField(index = 2, autocomplete = "email"),
            AutoFillField(index = 3, autocomplete = "tel", isEditable = false),
        )
        // The focused field is replaced; the other typed one and the read-only one are left.
        assertEquals(listOf(0, 2), fields(fill(AutoFillSource.Address(address), form, focused = 0)))
    }

    @Test fun aPhoneTooLongForItsFieldGoesInWithoutTheCountryCode() {
        val form = formOf(AutoFillField(index = 0, autocomplete = "tel", maxLength = 10))
        assertEquals(listOf("4155550100"), fill(AutoFillSource.Address(address), form, focused = 0).firstOrNull()?.values)
        val name = formOf(AutoFillField(index = 0, autocomplete = "given-name", maxLength = 2))
        assertTrue(fill(AutoFillSource.Address(address), name, focused = 0).isEmpty())
    }

    @Test fun aSentFormKeepsTheCardWithoutItsCode() {
        val form = formOf(
            AutoFillField(index = 0, autocomplete = "cc-name", value = "Ada Lovelace"),
            AutoFillField(index = 1, autocomplete = "cc-number", value = "4242 4242 4242 4242"),
            AutoFillField(index = 2, autocomplete = "cc-exp", value = "03 / 29"),
            AutoFillField(index = 3, autocomplete = "cc-csc", value = "123"),
        )
        val kept = form.captures().card()
        assertEquals("4242424242424242", kept.number)
        assertTrue(kept.expiryMonth == 3 && kept.expiryYear == 2029)
        assertEquals("Ada Lovelace", kept.holderName)
        // Nothing of the card as stored carries the code.
        assertEquals(listOf("expiryMonth", "expiryYear", "holderName", "id", "number"), PaymentCard::class.java.declaredFields.filter { !it.isSynthetic && it.name != "Companion" }.map { it.name }.sorted())
    }

    @Test fun aCodeFieldCalledANameFieldIsACodeField() {
        // The token says name, the field's own words say security code: the words win, so the
        // code is neither filled nor kept.
        val form = formOf(
            AutoFillField(index = 0, autocomplete = "cc-given-name", label = "Security code", value = "123"),
            AutoFillField(index = 1, autocomplete = "cc-family-name", value = "Lovelace"),
            AutoFillField(index = 2, autocomplete = "cc-number", value = "4242 4242 4242 4242"),
            AutoFillField(index = 3, autocomplete = "cc-exp", value = "03 / 29"),
            AutoFillField(index = 4, autocomplete = "postal-code", placeholder = "CVC"),
            AutoFillField(index = 5, autocomplete = "postal-code", label = "Security code (not postal code)"),
        )
        assertEquals(AutoFillKind.CardCode, form.matches[0]?.kind)
        assertEquals(AutoFillKind.CardCode, form.matches[4]?.kind)
        assertEquals(AutoFillKind.CardCode, form.matches[5]?.kind)
        assertNull(form.group(0))
        val kept = form.captures().card()
        assertEquals("Lovelace", kept.holderName)
        // And a part of a name that is only digits is dropped even with no such words.
        val bare = formOf(
            AutoFillField(index = 0, autocomplete = "cc-given-name", value = "123"),
            AutoFillField(index = 1, autocomplete = "cc-family-name", value = "Lovelace"),
            AutoFillField(index = 2, autocomplete = "cc-number", value = "4242 4242 4242 4242"),
            AutoFillField(index = 3, autocomplete = "cc-exp", value = "03 / 29"),
        )
        val other = bare.captures().card()
        assertEquals("Lovelace", other.holderName)
    }

    @Test fun aSentFormWithABadNumberKeepsNothing() {
        fun captures(number: String, expiry: String) = formOf(
            AutoFillField(index = 0, autocomplete = "cc-number", value = number), AutoFillField(index = 1, autocomplete = "cc-exp", value = expiry),
        ).captures()
        assertTrue(captures("4242 4242 4242 4241", "03/29").isEmpty())
        assertTrue(captures("4242 4242 4242 4242", "13/29").isEmpty())
        assertTrue(captures("0000 0000 0000 0000", "03/29").isEmpty())
        assertEquals(1, captures("4242 4242 4242 4242", "03/29").size)
    }

    @Test fun aSentAddressNeedsAStreetAndAPlace() {
        fun captures(vararg typed: Pair<String, String>) =
            AutoFillForm(typed.mapIndexed { index, (token, text) -> AutoFillField(index = index, autocomplete = token, value = text) }).captures()
        assertTrue(captures("email" to "ada@example.com").isEmpty())
        assertTrue(captures("name" to "Ada Lovelace", "email" to "ada@example.com", "tel" to "555").isEmpty())
        val kept = captures(
            "name" to "Ada King Lovelace", "address-line1" to "12 St James's Square", "address-level2" to "London",
            "postal-code" to "SW1Y 4JH", "country-name" to "United Kingdom",
        )
        val address = kept.address()
        assertTrue(address.givenName == "Ada King" && address.familyName == "Lovelace")
        assertEquals("GB", address.country)
    }

    // Android's own.

    /** Addresses sync and cards don't, so a card's number is known in whatever digits it stands. */
    @Test fun aCardsNumberNeverStaysInAnAddress() {
        fun captures(line1: String) = formOf(
            AutoFillField(index = 0, autocomplete = "address-line1", value = line1), AutoFillField(index = 1, autocomplete = "address-level2", value = "Boston"),
        ).captures()
        for (number in listOf("4242424242424242", "424242424242424\u00B2", "4242 4242 4242 424\u2461", "\u56DB242424242424242", "42424242424242\u2074\u00B2", "424242424242424\uD848\uDF90")) {
            assertTrue(captures(number).isEmpty(), number)
        }
        assertEquals(1, captures("12 St James's Square").size)
    }
}

package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a field asks for. The numbers of AutoFill that must be the iPhone's are in [ContractAutoFillTests]. */
class AutoFillClassifierTests {
    private fun field(
        index: Int, autocomplete: String = "", name: String = "", label: String = "", placeholder: String = "", type: String = "text",
        tag: String = "input", max: Int? = null, options: List<String> = emptyList(),
    ) = AutoFillField(
        index, tag, type, autocomplete, name, label = label, placeholder = placeholder, maxLength = max, options = options, optionCount = options.size / 2,
    )

    @Test fun theAutocompleteTokenDecides() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, "section-a shipping given-name", name = "q"),
            field(1, "billing cc-number", name = "search"),
            field(2, "home tel"),
            field(3, "CC-EXP"),
            field(4, "address-level1"),
        ))
        assertEquals(AutoFillKind.GivenName, matches[0]?.kind)
        assertEquals("section-a shipping", matches[0]?.section)
        assertEquals(AutoFillKind.CardNumber, matches[1]?.kind)
        assertEquals("billing", matches[1]?.section)
        assertEquals(AutoFillKind.Phone, matches[2]?.kind)
        assertEquals(AutoFillKind.CardExpiry, matches[3]?.kind)
        assertEquals(AutoFillKind.State, matches[4]?.kind)
        assertTrue(matches.values.all { it.isDeclared })
    }

    @Test fun tokensPlainDoesNotFillAreNeverGuessed() {
        // A field the site named a one-time code, a username or a new password is left alone
        // whatever its words say.
        val matches = AutoFillClassifier.classify(listOf(
            field(0, "one-time-code", name = "card_number"),
            field(1, "username", name = "email"),
            field(2, "bday", name = "address"),
            field(3, "cc-number"),
        ))
        assertEquals(listOf(3), matches.keys.sorted())
    }

    @Test fun autocompleteOffIsStillOffered() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, "off", name = "cardnumber"), field(1, "off", name = "exp-date"), field(2, "nope", name = "cvc"),
        ))
        assertEquals(AutoFillKind.CardNumber, matches[0]?.kind)
        assertEquals(AutoFillKind.CardExpiry, matches[1]?.kind)
        assertEquals(AutoFillKind.CardCode, matches[2]?.kind)
    }

    @Test fun wordsAreReadWhateverTheirSpelling() {
        assertEquals(" billing zip code ", AutoFillClassifier.normalized("billingZipCode"))
        assertEquals(" billing zip code ", AutoFillClassifier.normalized("billing[zip]_code"))
        assertEquals(" numero de tarjeta ", AutoFillClassifier.normalized("Número de tarjeta"))
        val matches = AutoFillClassifier.classify(listOf(
            field(0, name = "checkout[shipping_address][first_name]"),
            field(1, name = "checkout[shipping_address][last_name]"),
            field(2, name = "checkout[shipping_address][address1]"),
            field(3, name = "checkout[shipping_address][address2]"),
            field(4, name = "checkout[shipping_address][city]"),
            field(5, name = "checkout[shipping_address][province]", tag = "select"),
            field(6, name = "checkout[shipping_address][zip]"),
            field(7, name = "checkout[shipping_address][country]", tag = "select"),
            field(8, name = "checkout[shipping_address][phone]", type = "tel"),
        ))
        val kinds = (0..8).map { matches[it]?.kind }
        assertEquals(listOf(AutoFillKind.GivenName, AutoFillKind.FamilyName, AutoFillKind.Line1, AutoFillKind.Line2, AutoFillKind.City, AutoFillKind.State, AutoFillKind.PostalCode, AutoFillKind.Country, AutoFillKind.Phone), kinds)
    }

    @Test fun labelsInOtherLanguages() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, label = "Vorname"), field(1, label = "Nachname"), field(2, label = "Straße und Hausnummer"),
            field(3, label = "PLZ"), field(4, label = "Ort"), field(5, label = "Kartennummer"),
            field(6, label = "Gültig bis"), field(7, label = "Prüfziffer"),
            field(8, label = "Código postal"), field(9, label = "Ciudad"), field(10, label = "Nom"),
        ))
        assertEquals(AutoFillKind.GivenName, matches[0]?.kind)
        assertEquals(AutoFillKind.FamilyName, matches[1]?.kind)
        assertEquals(AutoFillKind.Line1, matches[2]?.kind)
        assertEquals(AutoFillKind.PostalCode, matches[3]?.kind)
        assertEquals(AutoFillKind.City, matches[4]?.kind)
        assertEquals(AutoFillKind.CardNumber, matches[5]?.kind)
        assertEquals(AutoFillKind.CardExpiry, matches[6]?.kind)
        assertEquals(AutoFillKind.CardCode, matches[7]?.kind)
        assertEquals(AutoFillKind.PostalCode, matches[8]?.kind)
        assertEquals(AutoFillKind.City, matches[9]?.kind)
    }

    @Test fun aGuessNeedsTheFormBehindIt() {
        // A search box named "name", a comment form, a coupon: nothing to fill.
        assertTrue(AutoFillClassifier.classify(listOf(field(0, name = "name"))).isEmpty())
        assertTrue(AutoFillClassifier.classify(listOf(field(0, name = "name"), field(1, name = "message", tag = "textarea"))).isEmpty())
        assertTrue(AutoFillClassifier.classify(listOf(field(0, name = "city"), field(1, name = "state"))).isEmpty())
        // An expiry with no card number in a big form: a passport's, a coupon's.
        val noCard = AutoFillClassifier.classify(listOf(
            field(0, name = "first"), field(1, name = "last"), field(2, name = "street"), field(3, name = "zip"),
            field(4, name = "expiry_date"), field(5, name = "security_code"),
        ))
        assertNull(noCard[4])
        assertNull(noCard[5])
        assertEquals(AutoFillKind.GivenName, noCard[0]?.kind)
        // An email field stands alone.
        assertEquals(AutoFillKind.Email, AutoFillClassifier.classify(listOf(field(0, name = "newsletter", type = "email")))[0]?.kind)
        // A declared field needs nothing beside it.
        assertEquals(AutoFillKind.PostalCode, AutoFillClassifier.classify(listOf(field(0, "postal-code")))[0]?.kind)
    }

    @Test fun aProviderFrameWithOneCardFieldCounts() {
        // Braintree and Stripe put the expiry or the code alone in a frame.
        assertEquals(AutoFillKind.CardExpiry, AutoFillClassifier.classify(listOf(field(0, name = "expiration", placeholder = "MM / YY")))[0]?.kind)
        assertEquals(AutoFillKind.CardCode, AutoFillClassifier.classify(listOf(field(0, name = "cvv")))[0]?.kind)
    }

    @Test fun wordsThatOnlyLookRight() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, name = "gift_card_number"), field(1, name = "promo_code"), field(2, name = "username"),
            field(3, name = "email_address"), field(4, name = "company_name"), field(5, name = "statement_descriptor"),
            field(6, name = "ip_address"), field(7, name = "first_name"), field(8, name = "last_name"),
            field(9, name = "phone_country_code"), field(10, name = "capacity"),
        ))
        assertNull(matches[0])
        assertNull(matches[1])
        assertNull(matches[2])
        assertEquals(AutoFillKind.Email, matches[3]?.kind)
        assertEquals(AutoFillKind.Organization, matches[4]?.kind)
        assertNull(matches[5])
        assertNull(matches[6])
        assertNull(matches[9])
        assertNull(matches[10])
    }

    @Test fun passwordsAndHiddenInputsAreNeverCandidates() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, "cc-number", type = "hidden"), field(1, name = "card_number", type = "password"),
            field(2, "cc-number", type = "checkbox"), field(3, "cc-number"),
        ))
        assertEquals(listOf(3), matches.keys.sorted())
    }

    @Test fun nameBesideACardNumberIsTheCardsName() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, name = "name"), field(1, name = "cardnumber"), field(2, name = "exp"), field(3, name = "cvc"),
        ))
        assertEquals(AutoFillKind.CardName, matches[0]?.kind)
        // With an address in the form, a name right after the number is still the card's.
        val checkout = AutoFillClassifier.classify(listOf(
            field(0, name = "full_name"), field(1, name = "address"), field(2, name = "city"), field(3, name = "zip"),
            field(4, name = "card_number"), field(5, name = "name"), field(6, name = "expiry"), field(7, name = "cvv"),
        ))
        assertEquals(AutoFillKind.Name, checkout[0]?.kind)
        assertEquals(AutoFillKind.CardName, checkout[5]?.kind)
    }

    @Test fun expiryShapes() {
        fun format(placeholder: String = "", max: Int? = null, type: String = "text") =
            AutoFillClassifier.expiryFormat(field(0, placeholder = placeholder, type = type, max = max))
        assertEquals(CardExpiryFormat.MonthSlashYear2, format("MM/YY"))
        assertEquals(CardExpiryFormat.MonthSlashYear2, format("MM / YY"))
        assertEquals(CardExpiryFormat.MonthSlashYear4, format("MM/YYYY"))
        assertEquals(CardExpiryFormat.MonthSlashYear4, format("MM/AAAA"))
        assertEquals(CardExpiryFormat.MonthYear2, format("MMYY"))
        assertEquals(CardExpiryFormat.MonthYear2, format(max = 4))
        assertEquals(CardExpiryFormat.MonthSlashYear2, format(max = 5))
        assertEquals(CardExpiryFormat.MonthSlashYear4, format(max = 7))
        assertEquals(CardExpiryFormat.MonthSlashYear2, format("MM/YY", max = 7))
        assertEquals(CardExpiryFormat.IsoMonth, format(type = "month"))
        assertEquals(CardExpiryFormat.MonthSlashYear2, format())
    }

    @Test fun monthAndYearLists() {
        val months = (1..12).flatMap { number -> number.toString().padStart(2, '0').let { listOf(it, it) } }
        val years = (2026..2040).flatMap { listOf("$it", "$it") }
        val short = (26..40).flatMap { listOf("$it", "$it") }
        val matches = AutoFillClassifier.classify(listOf(
            field(0, name = "ccnum"),
            field(1, label = "Expiration date", tag = "select", options = months),
            field(2, label = "Expiration date", tag = "select", options = years),
            field(3, name = "exp_year", tag = "select", options = short),
        ))
        assertEquals(AutoFillKind.CardExpiryMonth, matches[1]?.kind)
        assertEquals(AutoFillKind.CardExpiryYear, matches[2]?.kind)
        assertEquals(false, matches[2]?.isTwoDigitYear)
        assertEquals(true, matches[3]?.isTwoDigitYear)
    }

    @Test fun aNumberSplitOverFourFields() {
        val matches = AutoFillClassifier.classify(listOf(
            field(0, name = "cardnumber1", max = 4), field(1, name = "cardnumber2", max = 4),
            field(2, name = "cardnumber3", max = 4), field(3, name = "cardnumber4", max = 4), field(4, name = "exp"),
        ))
        assertEquals(listOf(0, 1, 2, 3), (0..3).map { matches[it]?.numberPart?.index })
        val card = PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 2029)
        assertEquals(List(4) { listOf("4242") }, (0..3).map { card.values(matches.getValue(it), englishWords) })
    }
}

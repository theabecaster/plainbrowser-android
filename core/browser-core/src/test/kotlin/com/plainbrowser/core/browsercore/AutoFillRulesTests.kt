package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoFillRulesTests {
    private val card = PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 2099)
    private val address = AutoFillAddress(givenName = "Ada", line1 = "1 Infinite Loop", city = "Cupertino", postalCode = "95014")

    private fun decide(
        capture: AutoFillCapture, addresses: List<AutoFillAddress> = emptyList(), cards: List<PaymentCardSummary> = emptyList(),
        canKeepCards: Boolean = true, passed: Int = 0, asked: Set<String> = emptySet(),
    ) = AutoFillRules.saveDecision(capture, addresses, cards, canKeepCards, passed, asked, december2026)

    private val no = AutoFillRules.SaveDecision.No
    private val offer = AutoFillRules.SaveDecision.Offer()

    @Test fun aNewCardIsOfferedOnce() {
        assertEquals(offer, decide(AutoFillCapture.Card(card)))
        assertEquals(no, decide(AutoFillCapture.Card(card), asked = setOf(AutoFillRules.key(AutoFillCapture.Card(card)))))
        // Already saved.
        assertEquals(no, decide(AutoFillCapture.Card(card), cards = listOf(card.summary)))
        // No passcode, nowhere to keep it.
        assertEquals(no, decide(AutoFillCapture.Card(card), canKeepCards = false))
    }

    @Test fun aRenewedCardTakesTheOldOnesPlace() {
        val old = PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 2026)
        assertEquals(AutoFillRules.SaveDecision.Offer(old.id), decide(AutoFillCapture.Card(card), cards = listOf(old.summary)))
    }

    @Test fun anExpiredOrBrokenCardIsNeverOffered() {
        assertEquals(no, decide(AutoFillCapture.Card(PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 2020))))
        assertEquals(no, decide(AutoFillCapture.Card(PaymentCard(number = "4242424242424241", expiryMonth = 3, expiryYear = 2099))))
    }

    @Test fun threePassedOffersAreANo() {
        assertEquals(offer, decide(AutoFillCapture.Card(card), passed = FixedChoices.autoFillSaveOffersBeforeQuiet - 1))
        assertEquals(no, decide(AutoFillCapture.Card(card), passed = FixedChoices.autoFillSaveOffersBeforeQuiet))
    }

    @Test fun aSavedAddressIsNotOfferedAgain() {
        assertEquals(offer, decide(AutoFillCapture.Address(address)))
        assertEquals(no, decide(AutoFillCapture.Address(address), addresses = listOf(address)))
        val full = List(FixedChoices.autoFillAddressLimit) { AutoFillAddress(line1 = "Elsewhere") }
        assertEquals(no, decide(AutoFillCapture.Address(address), addresses = full))
    }

    @Test fun whatIsRememberedOfAnOfferHoldsNoCardNumber() {
        val key = AutoFillRules.key(AutoFillCapture.Card(card))
        assertEquals("card/visa/4242/3/2099", key)
        assertFalse(key.contains("42424242"))
    }

    @Test fun wording() {
        val visa = card.summary
        assertEquals("Save Visa •••• 4242?", english(AutoFillRules.saveQuestion(AutoFillCapture.Card(card))))
        assertEquals("Fill Visa •••• 4242", english(AutoFillRules.fillReason(visa)))
        assertEquals("Fill Visa ending in 4 2 4 2, on js.stripe.com", english(AutoFillRules.cardLabel(visa, "js.stripe.com")))
        // The iPhone's is an empty text.
        assertNull(AutoFillRules.settingsValue(addresses = 0, cards = 0))
        assertEquals("2 addresses, 3 cards", english(need(AutoFillRules.settingsValue(addresses = 2, cards = 3))))
        assertEquals("2 addresses", english(need(AutoFillRules.settingsValue(addresses = 2, cards = 0))))
        assertEquals("2 cards", english(need(AutoFillRules.settingsValue(addresses = 0, cards = 2))))
    }

    // Android's own: the words the iPhone's suite leaves to its string catalog, and the ones it does not ask for.

    @Test fun oneIsWrittenAsOne() {
        assertEquals("1 address, 1 card", english(need(AutoFillRules.settingsValue(addresses = 1, cards = 1))))
        assertEquals("1 address", english(need(AutoFillRules.settingsValue(addresses = 1, cards = 0))))
        assertEquals("1 card", english(need(AutoFillRules.settingsValue(addresses = 0, cards = 1))))
    }

    @Test fun oneQuestionForACardAndAnAddress() {
        val both = listOf(AutoFillCapture.Card(card), AutoFillCapture.Address(address))
        assertEquals("Save Visa •••• 4242 and this address?", english(need(AutoFillRules.saveQuestion(both))))
        assertEquals("Save this address?", english(need(AutoFillRules.saveQuestion(both.drop(1)))))
        assertEquals("Save Visa •••• 4242?", english(need(AutoFillRules.saveQuestion(both.take(1)))))
        assertNull(AutoFillRules.saveQuestion(emptyList()))
    }

    @Test fun aCardOfNoKnownBrand() {
        val summary = PaymentCard("7000000000000005", 3, 2099).summary
        assertEquals("Card", english(summary.brand.title))
        assertEquals("Save Card •••• 0005?", english(AutoFillRules.saveQuestion(AutoFillCapture.Card(PaymentCard("7000000000000005", 3, 2099)))))
        assertEquals("Show Card •••• 0005", english(AutoFillRules.showReason(summary)))
        assertEquals("Fill Card ending in 0 0 0 5", english(AutoFillRules.cardLabel(summary, null)))
        assertEquals("Fill Card ending in 0 0 0 5, on a.example", english(AutoFillRules.cardLabel(summary, "a.example")))
        assertEquals("Rellenar tarjeta que termina en 0 0 0 5, en a.example", spanish(AutoFillRules.cardLabel(summary, "a.example")))
        assertEquals("Fill Visa ending in 4 2 4 2", english(AutoFillRules.cardLabel(card.summary, null)))
    }

    @Test fun addressLabels() {
        assertEquals("Fill address, Ada", english(AutoFillRules.addressLabel(address)))
        assertEquals("Fill address, Ada, 1 Infinite Loop", english(AutoFillRules.addressLabel(address, "1 Infinite Loop")))
    }

    @Test fun aFullListOfCardsTakesOnlyARenewedOne() {
        val others = List(FixedChoices.autoFillCardLimit) { PaymentCard("378282246310005", 1, 2030 + it).summary }
        assertEquals(no, decide(AutoFillCapture.Card(card), cards = others))
        assertEquals(offer, decide(AutoFillCapture.Card(card), cards = others.drop(1)))
        val old = PaymentCard("4242424242424242", 1, 2027).summary
        assertEquals(AutoFillRules.SaveDecision.Offer(old.id), decide(AutoFillCapture.Card(card), cards = others.drop(1) + old))
    }

    @Test fun nothingOfAPersonIsWrittenOut() {
        val private = listOf("4242", "Ada", "Infinite", "95014", "2099", "visa")
        val field = AutoFillField(0, name = "cc-number", value = "4242424242424242", label = "Ada")
        val told = listOf(
            card, card.summary, address, field, AutoFillCapture.Card(card), AutoFillCapture.Address(address), AutoFillSource.Card(card), AutoFillSource.Address(address),
            AutoFillInstruction(1, listOf("4242424242424242")), CardScan.Reading("4242424242424242", 3, 2099), AutoFillRules.saveQuestion(AutoFillCapture.Card(card)),
            AutoFillRules.addressLabel(address), AutoFillForm(listOf(field)),
        )
        for (thing in told) for (word in private) assertFalse(word in thing.toString(), "$word in ${thing.javaClass.simpleName}")
    }
}

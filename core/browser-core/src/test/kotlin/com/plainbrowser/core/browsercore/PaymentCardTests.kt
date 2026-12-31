package com.plainbrowser.core.browsercore

import java.time.YearMonth
import java.util.Locale
import kotlin.time.Duration.Companion.minutes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaymentCardTests {
    @Test fun brandsFromTheFirstDigits() {
        assertEquals(CardBrand.Visa, CardBrand.of("4242424242424242"))
        assertEquals(CardBrand.Mastercard, CardBrand.of("5555555555554444"))
        assertEquals(CardBrand.Mastercard, CardBrand.of("2223003122003222"))
        assertEquals(CardBrand.Amex, CardBrand.of("378282246310005"))
        assertEquals(CardBrand.Discover, CardBrand.of("6011111111111117"))
        assertEquals(CardBrand.Diners, CardBrand.of("3056930009020004"))
        assertEquals(CardBrand.Jcb, CardBrand.of("3566002020360505"))
        assertEquals(CardBrand.UnionPay, CardBrand.of("6200000000000005"))
        assertEquals(CardBrand.Unknown, CardBrand.of("9"))
    }

    @Test fun theCheckDigit() {
        for (number in listOf("4242424242424242", "5555555555554444", "378282246310005", "6011111111111117", "3566002020360505")) {
            assertTrue(CardNumber.isValid(number), number)
        }
        assertFalse(CardNumber.isValid("4242424242424243"))
        assertFalse(CardNumber.isValid("424242424242"))
        // A length no Visa has, whatever its check digit.
        assertFalse(CardNumber.isValid("424242424242424"))
        assertFalse(CardNumber.isValid("4242 4242 4242 4242"))
        assertFalse(CardNumber.isValid("37828224631000"))
    }

    @Test fun writtenOut() {
        assertEquals("4242 4242 4242 4242", CardNumber.grouped("4242424242424242"))
        assertEquals("3782 822463 10005", CardNumber.grouped("378282246310005"))
        val card = PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 29)
        assertEquals(2029, card.expiryYear)
        assertEquals("Visa •••• 4242", english(card.summary.title))
        assertEquals("•••• 4242", card.summary.shortTitle)
    }

    @Test fun expiryAsPeopleWriteIt() {
        assertEquals(YearMonth.of(2029, 3), CardNumber.expiry("03/29"))
        assertEquals(YearMonth.of(2029, 3), CardNumber.expiry("3 / 2029"))
        assertEquals(YearMonth.of(2029, 3), CardNumber.expiry("0329"))
        assertEquals(YearMonth.of(2029, 3), CardNumber.expiry("2029-03"))
        assertNull(CardNumber.expiry("13/29"))
        assertNull(CardNumber.expiry("soon"))
    }

    @Test fun aCardIsGoodThroughItsMonth() {
        val march = YearMonth.of(2029, 3)
        val april = YearMonth.of(2029, 4)
        val summary = PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 2029).summary
        assertFalse(summary.isExpired(march))
        assertTrue(summary.isExpired(april))
        assertEquals("Expires 03/29", english(summary.expiryLine(march)))
        assertEquals("Expired 03/29", english(summary.expiryLine(april)))
    }

    @Test fun monthsAndYearsForLists() {
        val card = PaymentCard(number = "4242424242424242", expiryMonth = 3, expiryYear = 2029)
        fun values(match: AutoFillMatch) = card.values(match, englishWords)
        assertEquals(listOf("03", "3", "March", "Mar"), values(AutoFillMatch(AutoFillKind.CardExpiryMonth, isDeclared = true)).take(4))
        val year = AutoFillMatch(AutoFillKind.CardExpiryYear, isDeclared = true)
        assertEquals(listOf("2029", "29"), values(year))
        assertEquals(listOf("29", "2029"), values(year.copy(isTwoDigitYear = true)))
    }

    // Android's own.

    /** Whatever Unicode knows as a whole number counts, as on the iPhone: raised, circled, of another script, of China. */
    @Test fun theCheckDigitReadsTheNumeralsOfEveryScript() {
        for (two in listOf("\u00B2", "\u2082", "\u2461", "\u0662", "\uFF12", "\u2171", "\u4E8C", "\u8CB3", "\uD835\uDFDA", "\uD848\uDF90")) {
            expect(CardNumber.passesLuhn("424242424242424$two"), two)
            expect(CardNumber.isValid("424242424242424$two"), two)
        }
        // A half, a numeral with an accent, and a letter have no whole number.
        for (none in listOf("\u00BD", "2\u0301", "\u00B2\u20DD", "x", " ")) expect(!CardNumber.passesLuhn("424242424242424$none"), none)
        // Twelve counts as twelve: twice that less nine is fifteen.
        expect(CardNumber.passesLuhn("\u216B5"))
        expect(!CardNumber.isValid("\u96F6\uF9B2".repeat(8)), "two spellings of one zero")
    }

    @Test fun theMonthsOfThePhonesLanguageAreOnTheListToo() {
        val spanish = PhoneWords.of(Locale.forLanguageTag("es"))
        val values = PaymentCard("4242424242424242", 1, 2029).values(AutoFillMatch(AutoFillKind.CardExpiryMonth, isDeclared = true), spanish)
        assertEquals(listOf("01", "1", "January", "Jan", "enero", "ene"), values.map { it.removeSuffix(".") })
    }

    @Test fun theDigitsAreTheSameInEveryLanguage() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        try {
            val card = PaymentCard("4242424242424242", 3, 2029)
            assertEquals(listOf("03/29"), card.values(AutoFillMatch(AutoFillKind.CardExpiry, isDeclared = true), englishWords))
            assertEquals("Expires 03/29", english(card.summary.expiryLine(december2026)))
            assertEquals("1:05:00", CountdownWording.clock(65.minutes))
        } finally {
            Locale.setDefault(before)
        }
    }
}

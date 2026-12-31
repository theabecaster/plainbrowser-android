package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CardScanTests {
    private fun read(vararg lines: String): CardScan.Reading? = CardScan.read(lines.toList(), december2026)

    @Test fun aCardsFront() {
        val reading = read("PLAIN BANK", "4242 4242 4242 4242", "VALID THRU 03/29", "ADA LOVELACE", "VISA")
        assertEquals(CardScan.Reading(number = "4242424242424242", expiryMonth = 3, expiryYear = 2029), reading)
    }

    @Test fun theNumberStackedInFourRows() {
        assertEquals("5555555555554444", read("5555", "5555", "5555", "4444", "11/30")?.number)
    }

    @Test fun lettersTheCameraReadsForDigits() {
        // O for 0 and l for 1 inside the number; the check digit must still hold.
        assertEquals("4242424242424242", read("4242 4242 4242 4242".replace("2 4242 4242", "2 4Z42 4242"))?.number)
        assertEquals("6011111111111117", read("6O11 1111 1l11 1117")?.number)
    }

    @Test fun noNumberNoReading() {
        assertNull(read("PLAIN BANK", "4242 4242 4242 4241", "03/29"))
        assertNull(read("Customer service 1 800 555 0100", "ADA LOVELACE"))
        assertNull(read())
    }

    @Test fun theExpiryIsTheLatestDateThatIsNotPast() {
        // "Member since" is in the past; the later date is the expiry.
        assertEquals(2028, read("3782 822463 10005", "MEMBER SINCE 05/19", "VALID THRU 08/2028")?.expiryYear)
        assertNull(read("4242 4242 4242 4242", "01/22")?.expiryMonth)
        assertEquals(12, read("4242 4242 4242 4242", "GOOD THRU 12 / 26")?.expiryMonth)
        assertNull(read("4242 4242 4242 4242", "13/29")?.expiryMonth)
    }

    @Test fun amexAndALongerLine() {
        assertEquals("378282246310005", read("3782 822463 10005")?.number)
        assertEquals("4242424242424242", read("4242 4242 4242 4242 03/29")?.number)
    }

    // Android's own.

    @Test fun aDateFurtherOffThanAnyCardIsNone() {
        assertEquals(2046, read("4242 4242 4242 4242", "12/46")?.expiryYear)
        assertNull(read("4242 4242 4242 4242", "01/47")?.expiryYear)
        assertEquals(12, read("4242 4242 4242 4242", "12/26", "11/26")?.expiryMonth)
    }
}

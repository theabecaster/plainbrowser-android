package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoFillAddressTests {
    @Test fun statesAndCountriesAsListsSpellThem() {
        val address = AutoFillAddress(state = "california", country = "usa")
        assertEquals(listOf("california", "CA", "California"), address.values(AutoFillKind.State, englishWords))
        assertEquals(listOf("United States", "US"), address.values(AutoFillKind.Country, englishWords).take(2))
        assertTrue(AutoFillAddress(country = "Deutschland").values(AutoFillKind.Country, englishWords).contains("DE"))
        assertEquals(listOf("Narnia"), AutoFillAddress(country = "Narnia").values(AutoFillKind.Country, englishWords))
        assertEquals(listOf("Bavaria"), AutoFillAddress(state = "Bavaria").values(AutoFillKind.State, englishWords))
        assertEquals("US", Regions.countryCode("  us  ", englishWords))
        assertEquals("ES", Regions.countryCode("espana", englishWords))
        assertEquals("ES", Regions.countryCode("ESPAÑA", englishWords))
        assertEquals("AT", Regions.countryCode("osterreich", englishWords))
        assertEquals("MX", Regions.countryCode("mexico", englishWords))
        assertEquals("GB", Regions.countryCode("united kingdom", englishWords))
        assertNull(Regions.countryCode("  ", englishWords))
        assertNull(Regions.countryCode("__", englishWords))
    }

    @Test fun theSameAddressSentAgainIsNotNew() {
        val saved = AutoFillAddress(
            givenName = "Ada", familyName = "Lovelace", line1 = "12 St James's Square", city = "London",
            postalCode = "SW1Y 4JH", phone = "+44 20 7946 0000", email = "ada@example.com"
        )
        val sent = AutoFillAddress(givenName = "ada", familyName = "LOVELACE", line1 = "12 St. James's Square", city = "London", postalCode = "sw1y4jh")
        assertTrue(saved.matches(sent))
        assertFalse(saved.matches(sent.copy(line1 = "14 St James's Square")))
    }

    @Test fun titles() {
        val address = AutoFillAddress(givenName = "Ada", familyName = "Lovelace", line1 = "12 St James's Square", city = "London")
        assertEquals("Ada Lovelace", address.title)
        assertEquals("12 St James's Square, London", address.summary)
        assertEquals("ada@example.com", AutoFillAddress(email = "ada@example.com").title)
        assertTrue(AutoFillAddress().isEmpty)
    }
}

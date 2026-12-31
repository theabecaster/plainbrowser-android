package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `ShownNameTests.swift`. Its second test, the same rule as SQL, comes with the store. */
class ShownNameTests {
    @Test fun theNameWinsThenTheBareHandle() {
        assertEquals("Ana", ShownName.of("Ana", "plain.ana"))
        assertEquals("ana", ShownName.of("  ", "plain.ana"))
        assertEquals("ana", ShownName.of("\n", "plain.ana"))
        assertEquals("robin", ShownName.of(null, "plain.robin"))
        assertEquals("Kai", ShownName.of(null, "Plain.Kai"))
        assertEquals("abe", ShownName.of(null, "abe"))
        assertEquals("plain.", ShownName.of(null, "plain."))
        assertEquals("plainly", ShownName.of(null, "plainly"))
        // The cases of the second Swift test.
        assertEquals("ana", ShownName.of("\n\t", "plain.ana"))
        assertEquals("Ana", ShownName.of(" Ana\n", "x"))
    }

    /** No letter of another alphabet passes for the namespace, whatever the phone's language. */
    @Test fun onlyAsciiSpellsTheNamespace() {
        for (handle in listOf("plaın.x", "plaİn.x", "ｐlain.x")) assertEquals(handle, ShownName.bare(handle))
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr"))
            assertEquals("x", ShownName.bare("PLAIN.x"))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }
}

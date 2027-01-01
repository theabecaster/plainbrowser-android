package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadAddressLetters
import com.plainbrowser.core.browsercore.downloadWaysKept
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FileAddressesTests {
    /** [start] and then millions of letters. It counts how often somebody looks at one. */
    private class LongText(private val start: String) : CharSequence {
        var looks = 0
        override val length = 4_000_000
        override fun get(index: Int): Char { looks++; return start.getOrElse(index) { 'a' } }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = String(CharArray(endIndex - startIndex) { get(startIndex + it) })
    }

    private fun looks(start: String): Int {
        val clock = TestTimeSource()
        val (way, requests) = LoadWay<String>(clock) to PageRequests(clock)
        repeat(FixedChoices.downloadWaysKept) {
            way.asked("https://a.com/$it", isApps = true)
            way.requested("https://a.com/$it", isForm = false)
            way.sentOn("https://a.com/to$it")
            requests.requested("https://a.com/$it", null, isMainFrame = true)
        }
        val address = LongText(start)
        assertEquals(null, way.came(address))
        assertEquals(null, requests.came(address))
        return address.looks
    }

    @Test fun aFileInItsAddressIsNotLookedThrough() {
        for (start in listOf("data:,", "DATA:,", "blob:https://a.com/")) assertTrue(looks(start) < 100, start)
    }

    /** Once for its loads and once for its requests, however many there are. */
    @Test fun ofALongAddressOnlyTheBeginningCounts() {
        val looks = looks("https://a.com/")
        assertTrue(looks <= 4 * FixedChoices.downloadAddressLetters + 100, "$looks")
        val long = "https://a.com/" + "a".repeat(FixedChoices.downloadAddressLetters)
        assertEquals(FileAddresses.key(long), FileAddresses.key("$long#there"))
        assertEquals(FixedChoices.downloadAddressLetters, FileAddresses.key(long).length)
        assertEquals("https://a.com/", FileAddresses.key("https://a.com/#x#y"))
    }
}

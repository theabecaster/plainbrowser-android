package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** iOS's `FaviconTests`, and its scenarios of the batch reads. */
class FaviconsTests {
    private fun icon(host: String, vararg bytes: Byte, at: Int = 0) = Favicon(host, bytes, t0 + at.seconds)

    @Test fun saveFetchAndRemove() = inMemory { database ->
        database.saveFavicon(icon("Apple.com", 1, 2))
        assertEquals(listOf<Byte>(1, 2), database.favicon("APPLE.COM")?.data?.toList())
        database.saveFavicon(icon("apple.com", 9, at = 5))
        assertEquals(listOf<Byte>(9), database.favicon("apple.com")?.data?.toList())
        assertEquals(t0 + 5.seconds, database.favicon("apple.com")?.updatedAt)
        database.removeFavicon("Apple.COM")
        assertNull(database.favicon("apple.com"))
    }

    @Test fun manyHostsAreReadAtOnce() = inMemory { database ->
        val hosts = List(FixedChoices.faviconHostQueryChunkSize + 1) { "Site$it.example" }
        val icons = hosts.mapIndexed { at, host -> icon(host, *ByteArray(at % 3 + 1), at = at) }
        assertEquals(hosts.size, database.insertMissingFavicons(icons).size)
        val asked = hosts + "none.example" + hosts.first()
        val names = hosts.map(String::lowercase).toSet()
        assertEquals(names, database.cachedFaviconHosts(asked))
        assertEquals(names, database.favicons(asked).keys)
        assertEquals(icons.associate { it.host to FaviconMetadata(it.updatedAt, it.data.size) }, database.faviconMetadata(asked))
        assertEquals(0, database.favicons(emptyList()).size + database.cachedFaviconHosts(emptyList()).size + database.faviconMetadata(emptyList()).size)
    }

    /** A visit has stored one meanwhile. */
    @Test fun aMissingIconNeverReplacesOneThatIsThere() = inMemory { database ->
        database.saveFavicon(icon("a.example", 1))
        val late = Favicon("B.example", byteArrayOf(2, 3), t0 + 1_600.microseconds)
        val stored = database.insertMissingFavicons(listOf(icon("a.example", 7), late))
        assertEquals(database.faviconMetadata(listOf("b.example")), stored)
        assertEquals(listOf<Byte>(1), database.favicon("a.example")?.data?.toList())
        assertEquals(0, database.insertMissingFavicons(emptyList()).size)
    }
}

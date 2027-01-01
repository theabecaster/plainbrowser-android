package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import java.nio.file.Path
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StoredBrowserAsksTests {
    @TempDir lateinit var folder: Path
    private val file get() = folder.resolve("Launch/reminder").toFile()
    private val stored get() = StoredBrowserAsks(file)
    private fun at(seconds: Long) = Instant.fromEpochSeconds(seconds)

    @Test fun theFirstLoadIsTheDayPlainWasMet() {
        assertNull(stored.read())
        assertEquals(DefaultBrowserAsks(at(100)), stored.load(at(100)))
        assertEquals(DefaultBrowserAsks(at(100)), stored.load(at(900)), "and it stays that day")
    }

    @Test fun whatIsKeptComesBack() {
        for (asks in listOf(DefaultBrowserAsks(at(1), 3, at(2), 2, at(3)), DefaultBrowserAsks(at(1), 1, at(2)), DefaultBrowserAsks(at(1), daysSeen = 1, seenAt = at(4)))) {
            stored.save(asks)
            assertEquals(asks, stored.read())
        }
    }

    /** Nobody knows what the dates were, so the longest wait begins, and only once. */
    @Test fun aDamagedFileBringsNoAskSooner() {
        file.parentFile.mkdirs()
        for (text in listOf("", "{}", "[]", "x", """{"met":"1"}""", """{"met":"x","ended":"0","daysSeen":"0"}""", """{"met":"1","ended":"-1","daysSeen":"0"}""")) {
            file.writeText(text)
            assertNull(stored.read(), text)
        }
        val whole = mapOf("met" to "1000", "ended" to "1", "notBefore" to "99000", "daysSeen" to "1", "seenAt" to "98000")
        fun text(fields: Map<String, String>) = fields.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value}\"" }
        file.writeText(text(whole))
        assertEquals(DefaultBrowserAsks(at(1), 1, at(99), 1, at(98)), stored.read())
        for (name in whole.keys) for (damaged in listOf(whole - name, whole + (name to "x"))) {
            file.writeText(text(damaged))
            assertNull(stored.read(), text(damaged))
        }
        // A wait or a day that no count knows of.
        for (damaged in listOf(whole + ("ended" to "0"), whole + ("daysSeen" to "0"), whole + ("ended" to "0") + ("notBefore" to "x"))) {
            file.writeText(text(damaged))
            assertNull(stored.read(), text(damaged))
        }
        val now = at(1_800_000_000)
        val kept = stored.load(now)
        assertEquals(kept, stored.load(now + 1.days), "it is written anew")
        for (longest in listOf(DefaultBrowserAsks(now - 300.days, 1).end(now), DefaultBrowserAsks(now - 300.days, 7).end(now))) assertTrue((kept.notBefore ?: kept.metAt) >= longest.notBefore!!, "sooner than $longest")
        assertFalse(kept.mayShow(now + 28.days))
        assertTrue(kept.mayShow(now + 31.days))
    }
}

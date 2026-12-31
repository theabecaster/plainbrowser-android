package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LaunchOptionsTests {
    @Test fun argumentsArriveWhole() {
        val hard = listOf(
            "-PlainOpen", "https://a.example/?q=a b,c&d=%20%", "", " ", "\"", "\\", "\\\"", "'", "`$(x)`", "a\nb\tc\u0000", "é ñ 日本 👩‍👩‍👧 \uD83D", ";end", "#", "[]", "null",
        )
        val text = LaunchArguments.write(hard)
        assertEquals(hard, LaunchArguments.read(text))
        assertTrue(text.all { it in '!'..'~' }, text)
        assertEquals(emptyList<String>(), LaunchArguments.read(LaunchArguments.write(emptyList())))
    }

    /** `Uri.encode` and a shell in quotes leave these as they are, so none may be in the text. */
    @Test fun nothingInTheTextMeansSomethingToAShell() {
        val text = LaunchArguments.write(listOf((' '..'~').joinToString("")))
        assertEquals("", text.filter { it in "$!~'()*`;&|<># " })
    }

    @Test fun aTextAsAPersonWritesIt() = assertEquals(
        listOf("-PlainInMemoryStore", "-PlainOpen", "https://example.com"),
        LaunchArguments.read("""["-PlainInMemoryStore", "-PlainOpen", "https://example.com"]"""),
    )

    @Test fun whatIsNoListOfTextsIsRefused() {
        for (text in listOf("", "-PlainInMemoryStore", "[-PlainInMemoryStore]", "[\"a\"", "[\"a\",1]", "[\"a\",null]", "[[\"a\"]]", "{\"a\":\"b\"}", "\"a\"", "[\"a\"] x"))
            assertNull(LaunchArguments.read(text), text)
    }

    @Test fun theTestOnlyArguments() {
        val none = LaunchOptions(emptyList())
        assertFalse(none.seedFavorites || none.seedArchive || none.seedFullArchive || none.seedHistory || none.seedOtherDevices || none.syncTracking)
        assertNull(none.seedSitePermissions)
        assertEquals(Duration.ZERO, none.awayOffset)
        assertTrue(LaunchOptions(listOf("-PlainSeedFavorites")).seedFavorites)
        assertTrue(LaunchOptions(listOf("-PlainSeedArchive")).seedArchive)
        assertTrue(LaunchOptions(listOf("-PlainSeedFullArchive")).seedFullArchive)
        assertTrue(LaunchOptions(listOf("-PlainSeedHistory")).seedHistory)
        assertTrue(LaunchOptions(listOf("-PlainFakeOtherDevices")).seedOtherDevices)
        assertTrue(LaunchOptions(listOf("-PlainSyncTracking")).syncTracking)
        assertEquals(2.hours, LaunchOptions(listOf("-PlainAwayOffset", "7200")).awayOffset)
        for (bad in listOf(listOf("-PlainAwayOffset"), listOf("-PlainAwayOffset", "soon"), listOf("-PlainAwayOffset", "nan")))
            assertEquals(Duration.ZERO, LaunchOptions(bad).awayOffset)
        val site = LaunchOptions(listOf("-PlainSeedSitePermissions", "http://localhost:8080", "camera=true,,location=false,microphone=yes,x,a=b=c")).seedSitePermissions
        assertEquals("http://localhost:8080" to listOf("camera" to true, "location" to false, "microphone" to false), site)
        assertNull(LaunchOptions(listOf("-PlainSeedSitePermissions", "http://localhost:8080")).seedSitePermissions)
    }

    @Test fun aNameAndItsValues() {
        val options = LaunchOptions(listOf("-PlainOpen", "a", "-PlainSidePane"))
        assertTrue(options.has("-PlainOpen"))
        assertEquals("a", options.value("-PlainOpen"))
        assertNull(options.value("-PlainSidePane"))
        assertNull(options.value("-PlainSplash"))
    }

    @Test fun aBuildThatKnowsItsNamesRefusesEveryOther() {
        val known = mapOf("-PlainInMemoryStore" to 0, "-PlainSoundtrack" to 1)
        LaunchOptions(listOf("-PlainSoundtrack", "silent", "-PlainInMemoryStore"), known)
        for (bad in listOf(
            listOf("-PlainInMemoryStor"), listOf("-PlainOpen", "a"), listOf("-PlainInMemoryStore", "YES"), listOf("PlainInMemoryStore"),
            listOf("-PlainSoundtrack"), listOf("-PlainSoundtrack", "-PlainInMemoryStore"), listOf(""),
        )) assertThrows(IllegalStateException::class.java, { LaunchOptions(bad, known) }, "$bad")
    }
}

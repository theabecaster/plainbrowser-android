package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.PageCookies
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SessionCookiesTests {
    private val asked = CopyOnWriteArrayList<String>()
    private val inside = CountDownLatch(1)
    private val goesOn = CountDownLatch(1)
    private val profile = object : PageCookies {
        override fun of(address: String, asker: Asker): String {
            asked += "$address $asker"
            if (address == "slow") { inside.countDown(); assertTrue(goesOn.await(10, TimeUnit.SECONDS)) }
            return "for=$address"
        }
        override fun came(address: String, asker: Asker, lines: List<String>) { asked += "$address sets $lines" }
    }
    private val session = SessionCookies()
    private val cookies = session.of(profile)

    /** The file came while the session ran, and is asked for after its end. */
    @Test fun afterTheEndOnlyWhatWasKeptIsThere() {
        val held = cookies.held(mapOf("a" to Asker.ItsSite, "b" to Asker.AnotherSite))
        assertEquals("for=c", held.of("c", Asker.ItsSite), "as long as it runs each address is asked for anew")
        held.came("c", Asker.ItsSite, listOf("x=1"))
        val end = session.end()
        assertEquals("for=a", held.of("a", Asker.ItsSite))
        assertEquals("for=b", held.of("b", Asker.AnotherSite))
        assertTrue(end.isCompleted)
        val before = asked.toList()
        assertEquals(setOf("a ItsSite", "b AnotherSite", "c ItsSite", "c sets [x=1]"), before.toSet())
        assertNull(held.of("c", Asker.ItsSite), "a later address")
        assertNull(held.of("a", Asker.AnotherSite), "another site led back there")
        held.came("a", Asker.ItsSite, listOf("x=2"))
        assertNull(cookies.of("a", Asker.ItsSite))
        cookies.came("a", Asker.ItsSite, listOf("x=2"))
        assertNull(cookies.held(mapOf("a" to Asker.ItsSite)).of("a", Asker.ItsSite), "a file that came too late")
        assertNull(session.of(profile).of("a", Asker.ItsSite))
        assertEquals(before, asked.toList(), "nobody has asked the profile")
    }

    /** The profile is emptied when nobody is at it any more. */
    @Test fun theEndKnowsWhoIsStillAsking() {
        val answer = CompletableFuture.supplyAsync { cookies.of("slow", Asker.ItsSite) }
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        val end = session.end()
        assertFalse(end.isCompleted)
        goesOn.countDown()
        assertEquals("for=slow", answer.get(10, TimeUnit.SECONDS))
        assertTrue(end.isCompleted)
    }

    @Test fun whatIsReadAheadCountsAsAsking() {
        val held = cookies.held(mapOf("slow" to Asker.ItsSite))
        val end = session.end()
        assertFalse(end.isCompleted)
        goesOn.countDown()
        assertEquals("for=slow", held.of("slow", Asker.ItsSite))
        assertTrue(end.isCompleted)
    }

    @Test fun anAnswerThatFailsLeavesNobodyInside() {
        val broken = session.of { _, _ -> error("no engine") }
        assertTrue(runCatching { broken.of("a", Asker.ItsSite) }.isFailure)
        assertTrue(session.end().isCompleted)
    }
}

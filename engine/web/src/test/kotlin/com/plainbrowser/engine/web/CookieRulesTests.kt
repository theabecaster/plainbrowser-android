package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CookieRulesTests {
    private val strict = listOf("a=1; SameSite=Strict", "b=SameSite=None; path=/; samesite = strict")
    private val lax = listOf("c=1", "d=SameSite=None; Secure", "e=1; SameSite=Lax")
    private val open = listOf("f=1; SameSite=None; Secure", "SameSite=Strict; secure;samesite=none")

    @Test fun whatGoesAlongIsWhatTheEngineSends() {
        val all = strict + lax + open
        assertEquals(all, CookieRules.sent(all, Asker.ItsSite))
        assertEquals(lax + open, CookieRules.sent(all, Asker.AnotherSite))
        assertEquals(open, CookieRules.sent(all, Asker.AnotherSitesFrame))
    }

    /** A page that a link led to sets what it likes. A frame of another site does not. */
    @Test fun whatAnAnswerMaySet() {
        val all = strict + lax + open
        assertEquals(listOf(all, all, open), Asker.entries.map { CookieRules.kept(all, it) })
    }
}

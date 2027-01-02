package com.plainbrowser.core.browsercore

import java.lang.ref.WeakReference
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SitePageAppearancesTests {
    private var stored = emptyMap<String, PageAppearance>()
    private var default: PageAppearance? = null
    private val sites = SitePageAppearances({ stored }, { default }, { site, pick -> stored = if (pick == null) stored - site else stored + (site to pick) }, { default = it })

    private fun shows(host: String?, isPrivate: Boolean = false) = sites.of(host, isPrivate)

    @Test fun aPickIsForItsSiteAlone() {
        sites.choose(PageAppearance.Dark, "www.Example.com", isPrivate = false)
        assertEquals(mapOf("example.com" to PageAppearance.Dark), stored)
        assertEquals(SiteAppearance(PageAppearance.Dark, isOwn = true), shows("example.com"))
        assertEquals(listOf(SiteAppearance(), SiteAppearance()), listOf(shows("example.org"), shows("m.example.com")), "no other, no subdomain")
    }

    @Test fun pickingWhatTheDefaultSaysFollowsIt() {
        default = PageAppearance.Dark
        assertEquals(SiteAppearance(PageAppearance.Dark, hasDefault = true), shows("example.com"))
        sites.choose(PageAppearance.Off, "example.com", isPrivate = false)
        assertEquals(SiteAppearance(PageAppearance.Off, isOwn = true, hasDefault = true), shows("example.com"))
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = false)
        assertTrue(stored.isEmpty())
    }

    @Test fun aPrivatePickIsWrittenNowhereAndGoesWithItsSession() {
        sites.choose(PageAppearance.Light, "other.example", isPrivate = false)
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = true)
        assertEquals(mapOf("other.example" to PageAppearance.Light), stored)
        assertEquals(SiteAppearance(PageAppearance.Dark, isOwn = true), shows("example.com", isPrivate = true))
        assertEquals(SiteAppearance(), shows("example.com"), "not in other tabs")
        assertEquals(PageAppearance.Light, shows("other.example", isPrivate = true).current, "the stored ones hold there too")
        assertSame(sites.choices(isPrivate = true), sites.choices(isPrivate = true), "the many sites are copied once")
        sites.forgetPrivate()
        assertEquals(SiteAppearance(), shows("example.com", isPrivate = true))
    }

    @Test fun nothingHoldsThePrivatePicksAfterTheirSession() {
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = true)
        val copy = WeakReference(sites.choices(isPrivate = true))
        sites.forgetPrivate()
        for (i in 1..50) if (copy.get() != null) System.gc()
        assertNull(copy.get())
    }

    @Test fun aPrivateTabSeesALaterChoiceOfTheOthers() {
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = true)
        sites.choose(PageAppearance.Light, "other.example", isPrivate = false)
        default = PageAppearance.Dark
        assertEquals(SiteAppearance(PageAppearance.Light, isOwn = true, hasDefault = true), shows("other.example", isPrivate = true))
        assertEquals(SiteAppearance(PageAppearance.Dark, hasDefault = true), shows("third.example", isPrivate = true))
    }

    /** As on the iPhone: what shows already is no choice, and what was chosen stays one, also where it is what the default says. */
    @Test fun inAPrivateTabOnlyAChangeIsAChoice() {
        default = PageAppearance.Dark
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = true)
        assertEquals(SiteAppearance(PageAppearance.Dark, hasDefault = true), shows("example.com", isPrivate = true))
        sites.choose(PageAppearance.Light, "example.com", isPrivate = true)
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = true)
        assertEquals(SiteAppearance(PageAppearance.Dark, isOwn = true, hasDefault = true), shows("example.com", isPrivate = true))
        assertTrue(stored.isEmpty())
    }

    @Test fun aPrivatePickGoesOverTheStoredOne() {
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = false)
        sites.choose(PageAppearance.Off, "example.com", isPrivate = true)
        assertEquals(SiteAppearance(PageAppearance.Off, isOwn = true), shows("example.com", isPrivate = true))
        assertEquals(PageAppearance.Dark, shows("example.com").current)
    }

    @Test fun whatASiteShowsBecomesTheDefault() {
        sites.choose(PageAppearance.Light, "other.example", isPrivate = false)
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = false)
        assertEquals(PageAppearance.Dark, sites.useForAllSites("www.example.com"))
        assertEquals(PageAppearance.Dark, default)
        assertEquals(mapOf("other.example" to PageAppearance.Light), stored, "it follows, and the others keep theirs")
        assertEquals(SiteAppearance(PageAppearance.Dark, hasDefault = true), shows("example.com"))
    }

    @Test fun aPageWithoutAHostHasNone() {
        for (isPrivate in listOf(false, true)) sites.choose(PageAppearance.Dark, null, isPrivate)
        assertNull(sites.useForAllSites(null))
        assertNull(default)
        assertTrue(stored.isEmpty() && sites.private.value.isEmpty())
        assertEquals(SiteAppearance(), shows(null))
    }

    @Test fun theChoicesAreMadeOnceForEachChange() {
        sites.choose(PageAppearance.Dark, "example.com", isPrivate = false)
        val first = sites.choices(isPrivate = false)
        assertSame(first, sites.choices(isPrivate = false))
        assertSame(first, sites.choices(isPrivate = true), "a private tab without a pick")
        default = PageAppearance.Light
        assertNotSame(first, sites.choices(isPrivate = false))
    }
}

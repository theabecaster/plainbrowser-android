package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteOverlay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BlockingChoicesTests {
    private val stored = List(3) { mutableSetOf<String>() }
    private val choices = stored.map { sites -> SiteOverlay({ sites }) { site, isIn -> val _ = if (isIn) sites.add(site) else sites.remove(site) } }
        .let { (blocking, cookies, opened) -> BlockingChoices(blocking, cookies, opened) }
    private val page = PageOrigin.of("https://www.shop.example/a")

    @Test fun `each list turns its own switch`() {
        assertEquals(SiteChoices(), choices.on(page, isPrivate = false))
        stored[0] += "shop.example"
        assertEquals(SiteChoices(blocksContent = false), choices.on(page, isPrivate = false))
        stored[1] += "shop.example"
        assertEquals(SiteChoices(blocksContent = false, blocksCookieBanners = false), choices.on(page, isPrivate = false))
        stored[2] += "shop.example"
        assertEquals(SiteChoices(blocksContent = false, blocksCookieBanners = false, opensAnyway = true), choices.on(page, isPrivate = true))
        assertEquals(SiteChoices(), choices.on(PageOrigin.unknown, isPrivate = false))
    }

    @Test fun `a private choice holds in private and ends with the session`() {
        val all = listOf(choices.blockingOff, choices.cookieBannersOff, choices.openedPages)
        all.forEach { it.set(page.host, isIn = true, isPrivate = true) }
        assertEquals(SiteChoices(blocksContent = false, blocksCookieBanners = false, opensAnyway = true), choices.on(page, isPrivate = true))
        assertEquals(SiteChoices(), choices.on(page, isPrivate = false))
        choices.forgetPrivate()
        assertEquals(SiteChoices(), choices.on(page, isPrivate = true))
        assertEquals(List(3) { emptySet<String>() }, stored)
    }

    /** One that is missed here has its site's first loads blocked. */
    @Test fun `a choice of any kind is one`() {
        fun has() = listOf(false, true).map { choices.hasAny(isPrivate = it) }
        assertEquals(listOf(false, false), has())
        for (sites in stored) {
            sites += "shop.example"
            assertEquals(listOf(true, true), has())
            sites.clear()
        }
        for (sites in listOf(choices.blockingOff, choices.cookieBannersOff, choices.openedPages)) {
            sites.set(page.host, isIn = true, isPrivate = true)
            assertEquals(listOf(false, true), has())
            sites.forgetPrivate()
        }
        assertEquals(listOf(false, false), has())
    }
}

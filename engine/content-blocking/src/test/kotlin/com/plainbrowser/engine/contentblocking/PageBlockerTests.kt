package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteOverlay
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Without the library: what is asked of it for a page, a load and a worker, and who waits for the rules. */
class PageBlockerTests {
    private val asked = Collections.synchronizedList(mutableListOf<String>())
    private var answer = BlockDecision.LOAD
    private val calls = object : BlockerCalls {
        override fun load(build: ByteArray, network: ByteBuffer, pages: ByteBuffer, cookies: ByteBuffer) = 0
        override fun build(lists: Array<ByteArray>, cookieBanners: Int) = 0
        override fun unload() = 0
        override fun freeOld() = 0
        override fun widen() = 0
        override fun decide(url: ByteArray, source: ByteArray, kind: Int, switches: Int): Int {
            asked += "${LoadKind.entries[kind]} ${source.decodeToString()} $switches"
            return answer.ordinal
        }
        override fun hideRules(page: ByteArray, switches: Int): ByteArray? {
            asked += "HIDE ${page.decodeToString()} $switches"
            // Of the first switch: more by name, and one selector.
            return "\u0000\u0002.ad\u0000\u0000\u0000\u0000\u0000".encodeToByteArray()
        }
        override fun hideByName(cookieBanners: Boolean, names: ByteArray, exceptions: ByteArray): ByteArray? = null
    }
    private val index = "build\tB\n" + listOf("network", "pages", "cookies").joinToString("") { "$it.engine\tx\t1\n" }
    private val files = RuleFiles { if (it == "index.tsv") index.byteInputStream() else if (it.endsWith(".engine")) "x".byteInputStream() else throw FileNotFoundException(it) }
    private val stored = List(3) { mutableSetOf<String>() }
    private val choices = stored.map { sites -> SiteOverlay({ sites }) { site, isIn -> val _ = if (isIn) sites.add(site) else sites.remove(site) } }
        .let { (blocking, cookies, opened) -> BlockingChoices(blocking, cookies, opened) }
    private var isMain = false
    private fun blocker(files: RuleFiles = this.files) = PageBlocker(Blocker(files, {}, calls), choices, judge = TrackerJudge(files)) { isMain }
    private val page = PageOrigin.of("https://www.shop.example/a")
    private val load = "https://cdn.example/x"

    private fun PageBlocker.ready() = apply { prepare {} }

    @Test fun `a page is asked about with the choices for its own site`() {
        val blocker = blocker().ready()
        answer = BlockDecision.PAGES
        assertEquals(true, blocker.stopsPage("https://www.shop.example/a", isPrivate = false))
        stored[2] += "shop.example"
        answer = BlockDecision.LOAD
        assertEquals(false, blocker.stopsPage("https://www.shop.example/a", isPrivate = false))
        assertEquals(listOf("PAGE  3", "PAGE  7"), asked)
    }

    @Test fun `a load is asked about with those for the page it belongs to`() {
        val blocker = blocker().ready()
        stored[0] += "shop.example"
        choices.cookieBannersOff.set("shop.example", isIn = true, isPrivate = true)
        blocker.decide(load, "GET", mapOf("Accept" to "text/css,*/*;q=0.1"), page, isPrivate = false)
        blocker.decide(load, "POST", emptyMap(), PageOrigin.of("https://other.example/"), isPrivate = false)
        assertEquals(BlockDecision.LOAD, blocker.decide(load, "GET", emptyMap(), page, isPrivate = true))
        assertEquals(listOf("STYLE https://www.shop.example/ 2", "FETCH_OR_PING https://other.example/ 3"), asked, "with both switches off nobody is asked")
    }

    @Test fun `a worker is where its loads say, and nowhere without that`() {
        val blocker = blocker().ready()
        stored[0] += "shop.example"
        answer = BlockDecision.NETWORK
        assertEquals(BlockDecision.NETWORK, blocker.decide(load, "GET", mapOf("Origin" to "https://www.shop.example"), source = null, isPrivate = false))
        assertEquals(BlockDecision.NETWORK, blocker.decide(load, "GET", mapOf("Referer" to "https://other.example/sw.js"), source = null, isPrivate = false))
        assertEquals(BlockDecision.NETWORK, blocker.decide(load, "GET", emptyMap(), source = null, isPrivate = false))
        // A page's load is the page's, whatever its headers say.
        blocker.decide(load, "GET", mapOf("Origin" to "https://www.shop.example"), PageOrigin.unknown, isPrivate = false)
        assertEquals(listOf("SCRIPT_OR_FETCH https://www.shop.example/ 2", "SCRIPT_OR_FETCH https://other.example/ 3", "SCRIPT_OR_FETCH  3", "SCRIPT_OR_FETCH  3"), asked)
    }

    @Test fun `what a frame hides goes by the choices for the page around it`() {
        val blocker = blocker().ready()
        stored[0] += "shop.example"
        assertEquals(listOf(listOf(".ad")), blocker.hides("https://ad.example/frame", page, isPrivate = false).map { it.selectors })
        choices.cookieBannersOff.set("shop.example", isIn = true, isPrivate = true)
        blocker.hides("https://ad.example/frame", page, isPrivate = true)
        blocker.hides("https://www.shop.example/a", PageOrigin.of("https://other.example/"), isPrivate = false)
        assertEquals(listOf("HIDE https://ad.example/frame 2", "HIDE https://ad.example/frame 0", "HIDE https://www.shop.example/a 3"), asked)
        assertEquals(emptyList<HideRules>(), blocker { throw FileNotFoundException(it) }.ready().hides("https://ad.example/", page, isPrivate = false))
    }

    @Test fun `the first page waits for the rules and the choices, and the main thread for nothing`() {
        val blocker = blocker()
        answer = BlockDecision.PAGES
        assertTrue(blocker.hasAny)
        isMain = true
        assertNull(blocker.stopsPage("https://a.example/", isPrivate = false), "nobody can say it yet")
        assertEquals(BlockDecision.LOAD, blocker.decide(load, "GET", emptyMap(), page, isPrivate = false))
        isMain = false
        val said = AtomicReference<Boolean>()
        val first = thread { said.set(blocker.stopsPage("https://a.example/", isPrivate = false)) }
        val other = thread { blocker.decide(load, "GET", emptyMap(), source = null, isPrivate = false) }
        lateinit var late: Thread
        blocker.prepare {
            // The rules are there by now, and the choices are not.
            late = thread { blocker.decide(load, "GET", emptyMap(), source = null, isPrivate = false) }
            // One that did not wait has ended.
            for (one in listOf(first, other, late)) while (one.state != Thread.State.WAITING && one.isAlive) Thread.onSpinWait()
            assertEquals(emptyList<String>(), asked)
            stored[2] += "a.example"
        }
        first.join(5_000)
        other.join(5_000)
        late.join(5_000)
        assertEquals(true, said.get())
        assertEquals(setOf("PAGE  7", "SCRIPT_OR_FETCH  3"), asked.toSet())
    }

    /** Whoever hears that there are none sends its load out unasked. The rules come just behind the first look at them. */
    @Test fun `at no moment there seem to be no rules`() {
        lateinit var blocker: PageBlocker
        var looks = 0
        val now = object : PageBlocker.Now() {
            override fun read() = super.read().also { if (looks++ == 0) blocker.ready() }
        }
        blocker = PageBlocker(Blocker(files, {}, calls), choices, now, TrackerJudge(files)) { false }
        assertTrue(blocker.hasAny)
        assertTrue(looks > 0)
    }

    @Test fun `without rules nothing is asked and nobody waits`() {
        val without = blocker { throw FileNotFoundException(it) }.ready()
        assertFalse(without.hasAny)
        assertEquals(false, without.stopsPage("https://a.example/", isPrivate = false))
        // The rules are there, and only the choices were not read: as for a person who chose nothing.
        val unread = blocker()
        assertThrows(IllegalStateException::class.java) { unread.prepare { error("the store") } }
        assertTrue(unread.hasAny)
        assertEquals(false, unread.stopsPage("https://a.example/", isPrivate = false))
        assertEquals(listOf("PAGE  3"), asked)
    }
}

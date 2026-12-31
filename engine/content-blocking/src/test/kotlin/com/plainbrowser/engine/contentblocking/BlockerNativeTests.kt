package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.PageOrigin
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

/** The library itself with the engines that the app ships, through JNI, on this computer. build.gradle.kts says when these run. */
@EnabledIfSystemProperty(named = "plain.blocker", matches = ".+")
class BlockerNativeTests {
    private val built = File(System.getProperty("plain.blocker") ?: ".")
    private val files = RuleFiles { built.resolve(it).inputStream() }
    private val blocker = Blocker(files) { it.run() }
    private val story = "https://www.example.com/story"
    private val page = PageOrigin.of(story)
    private val ad = "https://securepubads.g.doubleclick.net/tag/js/gpt.js"

    @Test fun `the shipped engines answer`() {
        assertTrue(blocker.prepare())
        fun ask(address: String, kind: LoadKind, choices: SiteChoices = SiteChoices()) = blocker.decide(address, page, kind, choices)
        assertEquals(BlockDecision.NETWORK, ask(ad, LoadKind.SCRIPT))
        assertEquals(BlockDecision.LOAD, ask(ad, LoadKind.SCRIPT, SiteChoices(blocksContent = false)))
        assertEquals(BlockDecision.LOAD, ask("https://cdn.example.net/app.js", LoadKind.SCRIPT))
        assertEquals(BlockDecision.PAGES, ask("https://ad.doubleclick.net/ddm/clk/1", LoadKind.PAGE))
        assertEquals(BlockDecision.LOAD, ask("https://ad.doubleclick.net/ddm/clk/1", LoadKind.PAGE, SiteChoices(opensAnyway = true)))
        assertEquals(BlockDecision.COOKIES, ask("https://cookiehub.net/a.js", LoadKind.SCRIPT, SiteChoices(blocksContent = false)))
        val (ads, cookies) = blocker.hideRules(story, SiteChoices())
        assertEquals(listOf(".con_ads"), blocker.hideByName(ads, listOf("con_ads", "article"), listOf("content")))
        assertEquals(listOf("#app_gdpr"), blocker.hideByName(cookies, listOf("con_ads"), listOf("app_gdpr")))
    }

    @Test fun `bad input is an answer and never the end of the process`() {
        assertTrue(blocker.prepare())
        val long = "https://a.example/" + "x".repeat(2 shl 20)
        for (address in listOf("", "nonsense", "about:blank", "\uD800", "https://a.example/\uDC00", "https://a.example/\u0000", long)) {
            assertEquals(BlockDecision.LOAD, blocker.decide(address, PageOrigin.of(address), LoadKind.IMAGE, SiteChoices()))
            blocker.hideRules(address, SiteChoices())
        }
        assertEquals(20, BlockerNative.decide(byteArrayOf(-1, -2), ByteArray(0), 2, 3) and 0xff, "no UTF-8")
        assertEquals(20, BlockerNative.decide(ad.encodeToByteArray(), ByteArray(0), 99, 3) and 0xff, "no such kind")
        assertEquals(17, BlockerNative.hideByName(false, ByteArray(1 shl 20), ByteArray(0))!!.first().toInt() and 0x7f)
        assertEquals(BlockDecision.NETWORK, blocker.decide(ad, page, LoadKind.SCRIPT, SiteChoices()), "the rules are still there")
    }

    /** The first finding of the review: a page with a long address had no blocking at all. */
    @Test fun `no address of a page or a load frees what is listed`() {
        assertTrue(blocker.prepare())
        val long = "x".repeat(2 shl 20)
        fun ask(address: String, page: String) = blocker.decide(address, PageOrigin.of(page), LoadKind.SCRIPT, SiteChoices())
        for (from in listOf("$story?$long", "$story#$long", "https://$long@www.example.com/", "https://www.example.com/\uD800", "about:blank", "", long)) {
            assertEquals(BlockDecision.NETWORK, ask(ad, from), from.take(40))
        }
        for (end in listOf("?$long", "?\uD800", "?" + "é".repeat(100_000), "?\u0000", "#$long")) assertEquals(BlockDecision.NETWORK, ask(ad + end, story), end.take(9))
        assertEquals(BlockDecision.PAGES, blocker.decide("https://ad.doubleclick.net/ddm/clk/$long", page, LoadKind.PAGE, SiteChoices()))
        assertEquals(blocker.hideRules(story, SiteChoices()).map { it.selectors }, blocker.hideRules("$story?$long", SiteChoices()).map { it.selectors })
        // The library itself, whatever is handed over as the source.
        for (source in listOf(byteArrayOf(-1, -2), long.encodeToByteArray())) assertEquals(1, BlockerNative.decide(ad.encodeToByteArray(), source, 2, 3) and 0xff)
    }

    @Test fun `a cut or foreign engine file changes nothing`() {
        assertTrue(blocker.prepare())
        fun direct(bytes: ByteArray) = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        val whole = built.resolve("network.engine").readBytes()
        val (network, pages, cookies) = Blocker.ENGINES.map { direct(built.resolve(it).readBytes()) }
        val own = built.resolve("index.tsv").readLines().first().split('\t')[1].encodeToByteArray()
        assertEquals(32, BlockerNative.load(own, direct(whole.copyOf(whole.size / 2)), pages, cookies) and 0xff)
        for (at in listOf(0, 1_000, whole.size / 2, whole.size - 1)) {
            val changed = whole.copyOf().also { it[at] = (it[at] + 1).toByte() }
            assertEquals(32, BlockerNative.load(own, direct(changed), pages, cookies) and 0xff, "one byte at $at")
        }
        assertEquals(33, BlockerNative.load(own, network, direct(ByteArray(100_000)), cookies) and 0xff)
        assertEquals(34, BlockerNative.load(own, network, pages, direct(ByteArray(0))) and 0xff)
        assertEquals(35, BlockerNative.load("another build".encodeToByteArray(), network, pages, cookies) and 0xff)
        assertEquals(20, BlockerNative.load(own, ByteBuffer.wrap(whole), pages, cookies) and 0xff, "no direct buffer")
        assertEquals(20, BlockerNative.build(emptyArray(), 0) and 0xff)
        assertEquals(BlockDecision.NETWORK, blocker.decide(ad, page, LoadKind.SCRIPT, SiteChoices()))
    }

    @Test fun `the raw lists make the same engines`() {
        val lists = Blocker({ if (it in Blocker.ENGINES) throw java.io.FileNotFoundException(it) else files.open(it) }, { it.run() })
        assertTrue(lists.prepare())
        assertEquals(BlockDecision.NETWORK, lists.decide(ad, page, LoadKind.SCRIPT, SiteChoices()))
        assertEquals(BlockDecision.PAGES, lists.decide("https://ad.doubleclick.net/ddm/clk/1", page, LoadKind.PAGE, SiteChoices()))
    }

    @Test fun `engines of another build give way to the raw lists`() {
        BlockerNative.unload()
        val index = built.resolve("index.tsv").readText().replaceFirst(Regex("build\t.*"), "build\tanother")
        assertTrue(Blocker({ if (it == "index.tsv") index.byteInputStream() else files.open(it) }, { it.run() }).prepare())
        assertEquals(BlockDecision.NETWORK, blocker.decide(ad, page, LoadKind.SCRIPT, SiteChoices()))
    }

    @Test fun `without rules everything loads`() {
        BlockerNative.unload()
        assertEquals(18, BlockerNative.decide(ad.encodeToByteArray(), ByteArray(0), 2, 3) and 0xff)
        assertEquals(BlockDecision.LOAD, blocker.decide(ad, page, LoadKind.SCRIPT, SiteChoices()))
        assertEquals(emptyList<HideRules>(), blocker.hideRules(story, SiteChoices()))
    }

    @Test fun `eight threads match while the rules are loaded anew`() {
        assertTrue(blocker.prepare())
        val isOver = AtomicBoolean()
        val asked = AtomicInteger()
        val wrong = AtomicInteger()
        val threads = List(8) {
            thread {
                while (!isOver.get()) {
                    if (blocker.decide(ad, page, LoadKind.SCRIPT, SiteChoices()) != BlockDecision.NETWORK) wrong.incrementAndGet()
                    asked.incrementAndGet()
                }
            }
        }
        repeat(20) { assertTrue(blocker.prepare()) }
        isOver.set(true)
        threads.forEach { it.join() }
        assertEquals(0, wrong.get())
        assertTrue(asked.get() > 1_000, "${asked.get()}")
        assertFalse(BlockerNative.freeOld() > 1, "the old sets were freed on the way")
    }
}

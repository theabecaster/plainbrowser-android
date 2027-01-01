package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.JsonText
import com.plainbrowser.core.browsercore.PageOrigin
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The cases of ContentBlockingTests/TrackerIndexTests.swift, and the iPhone's answers over its own index (`blocking-cases.json`). */
class TrackerIndexTests {
    private val small = """
        |# plain-tracker-index 2
        |# blocklist-01 0000
        |ads.example
        |cdn.example${"\t\t"}\/pixel\.gif
        |metrics.example${'\t'}3p
        |script-only.example${'\t'}t=script${'\t'}[/:]
        |tag.example${'\t'}3p;t=image,script${'\t'}\/collect
        |
    """.trimMargin()
    private val index = index("""
        [
          {"filter": "^[^:]+://+([^:/]+\\.)?ads\\.example\\/allowed\\/", "host": "ads.example"},
          {"filter": "^[^:]+://+([^:/]+\\.)?ads\\.example[/:]", "host": "ads.example", "ifDomain": ["*partner.test"]},
          {"filter": ".*", "ifDomain": ["*trusted.test"]},
          {"filter": "\\/broad-exception\\.", "unlessDomain": ["*strict.test"]}
        ]
    """)

    private fun index(exceptions: String, trackers: String = small) = TrackerIndex(trackers.encodeToByteArray(), exceptions)

    private fun TrackerIndex.name(address: String, page: String = "news.test", type: String? = "image", isSecure: Boolean = true) =
        tracker(address, type, page, isSecure)?.tracker

    @Test fun `hosts and their subdomains`() {
        assertEquals("ads.example", index.name("https://ads.example/banner.png"))
        assertEquals("ads.example", index.name("https://x.y.ads.example/a?b=c"))
        assertNull(index.name("https://notads.example/banner.png"))
        assertNull(index.name("https://example/banner.png"))
        assertEquals("ads.example", index.name("https://ads.example/a", page = "ads.example"))
        assertEquals("ads.example", index.name("HTTPS://ADS.example?a"))
        assertEquals("ads.example", index.name("https://ads.example#a"))
    }

    @Test fun `a rule with a path matches its expression`() {
        assertEquals("cdn.example", index.name("https://cdn.example/pixel.gif?id=1"))
        assertEquals("cdn.example", index.name("https://img.cdn.example/PIXEL.GIF"))
        assertNull(index.name("https://cdn.example/photo.jpg"))
        val both = index("[]", "a.example\n" + "cdn.example\t\t\\/one\ncdn.example\t\t\\/two\n")
        for (path in listOf("one", "two")) assertEquals("cdn.example", both.name("https://cdn.example/$path"))
        assertNull(index("[]", "cdn.example\t\t[\n").name("https://cdn.example/[")) // cannot be read
    }

    @Test fun `a rule for other sites counts only where they are certainly others`() {
        assertEquals("metrics.example", index.name("https://metrics.example/m.js"))
        assertNull(index.name("https://metrics.example/m.js", page = "www.metrics.example"))
        assertNull(index.name("https://metrics.example/m.js", page = "metrics.example"))
        assertFalse(TrackerIndex.isCertainlyThirdParty("a.co.uk", "b.co.uk"))
        assertFalse(TrackerIndex.isCertainlyThirdParty("a.b.example.com", "example.com"))
        assertTrue(TrackerIndex.isCertainlyThirdParty("a.example", "b.test"))
        assertTrue(TrackerIndex.isCertainlyThirdParty("10.0.0.1", "10.1.0.1"))
    }

    @Test fun `a rule for types needs one it knows`() {
        assertEquals("script-only.example", index.name("https://script-only.example/s.js", type = "script"))
        assertEquals("script-only.example", index.name("https://script-only.example?s", type = "script"))
        assertNull(index.name("https://script-only.example/s.gif"))
        assertNull(index.name("https://script-only.example/s.js", type = null))
        assertEquals("tag.example", index.name("https://tag.example/collect?v=1"))
        assertNull(index.name("https://tag.example/collect?v=1", type = "style-sheet"))
        assertNull(index.name("https://tag.example/collect?v=1", page = "tag.example"))
    }

    @Test fun `what an exception could let through does not count`() {
        assertNull(index.name("https://ads.example/allowed/x.png"))
        assertNull(index.name("https://x.ads.example/allowed/x.png"))
        assertNull(index.name("https://ads.example/a.png", page = "www.partner.test"))
        assertEquals("ads.example", index.name("https://ads.example/a.png", page = "other.test"))
        assertNull(index.name("https://ads.example/a.png", page = "trusted.test"))
        assertNull(index.name("https://ads.example/a.png", page = "Trusted.Test."))
        assertNull(index.name("https://ads.example/broad-exception.js"))
        assertEquals("ads.example", index.name("https://ads.example/broad-exception.js", page = "strict.test"))
        assertNull(index.name("https://ads.example/broad-exception.js", page = "notstrict.test"))
    }

    @Test fun `for which pages an exception is`() {
        val index = index("""
            [
              {"filter": ".*", "ifDomain": ["exact.test"]},
              {"filter": "\\/special\\.js", "ifDomain": ["*alpha.test", "Beta.Test"], "unlessDomain": ["*blocked.alpha.test"]},
              {"filter": ".*", "ifDomain": []},
              {"filter": "[invalid", "ifDomain": ["*broken-regex.test"]}
            ]
        """)
        val special = "https://ads.example/special.js"
        val other = "https://ads.example/a.png"
        for ((address, page) in listOf(other to "exact.test", special to "www.alpha.test", special to "alpha.test", special to "beta.test", other to "www.broken-regex.test")) {
            assertNull(index.name(address, page), page)
        }
        for ((address, page) in listOf(other to "sub.exact.test", special to "blocked.alpha.test", special to "sub.blocked.alpha.test", special to "sub.beta.test", special to "xalpha.test", other to "other.test")) {
            assertEquals("ads.example", index.name(address, page), page)
        }
    }

    /** A page writes its addresses itself. An engine that goes back needs seconds for this one, and minutes for a longer one. */
    @Test fun `an address made to keep a rule or an exception busy ends soon`() {
        val address = "https://fcmatch.youtube.com/ptracking?html5=1&video_id=".let { it + "&cpn=&ei=&ptk=youtube_".repeat(200) }.take(FixedChoices.blockedLoadAddressLimit)
        val both = index("""[{"filter": "a.*a.*a.*a.*b$", "host": "ads.example"}]""")
        assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            assertEquals("fcmatch.youtube.com", shipped.name(address, page = "news.test")) // by its own rule
            assertNull(index("[]", "youtube.com" + shippedRule("youtube.com", "ptracking")).name(address))
            assertEquals("ads.example", both.name("https://ads.example/".padEnd(FixedChoices.blockedLoadAddressLimit, 'a')))
        }
    }

    private fun shippedRule(host: String, part: String) = folder.resolve(TrackerJudge.TRACKERS).useLines { lines -> lines.first { it.startsWith("$host\t") && part in it }.removePrefix(host) }

    @Test fun `an address it cannot judge`() {
        assertEquals("ads.example", index.name("http://ads.example/a.png", isSecure = false))
        for (address in listOf("http://ads.example/a.png", "https://ads.example:8443/a.png", "https://user@x.ads.example/a.png", "https://ads.example./a.png", "https://[bad.ads.example/a.png", "https://.ads.example/", "https://", "ads.example", "data:image/png;base64,AAAA", "ftp://ads.example/") + "\n\r\u0085\u2028\u2029".map { "https://ads.example/a${it}b" }) {
            assertNull(index.name(address), address)
        }
        assertNull(index("[]", "ads.example.\n").name("https://ads.example./a.png"), "a rule cannot make it one")
    }

    @Test fun `the shortest domain names the tracker`() {
        val index = index("[]", "# plain-tracker-index 2\nexample.net\nsub.example.net")
        assertEquals(BlockedTracker("example.net", "a.sub.example.net"), index.tracker("https://a.sub.example.net/x", null, "p.test", true))
    }

    private val folder = File("../../contract/blocklists")
    private val shipped by lazy { TrackerIndex(folder.resolve(TrackerJudge.TRACKERS).readBytes(), folder.resolve(TrackerJudge.EXCEPTIONS).readText()) }

    @Suppress("UNCHECKED_CAST") private fun Any?.rows() = this as List<Map<String, Any?>>

    @Test fun `the index is of the iPhone's lists`() {
        val lists = (JsonText(folder.resolve("manifest.json").readText()).read() as Map<*, *>)["lists"].rows().filter { it["kind"] == null }
        assertEquals(lists.associate { it["name"] to it["sha256"] }, shipped.sources)
    }

    @Test fun `it names what the iPhone names`() {
        val pages = (JsonText(File("../../contract/vectors/browser/blocking-cases.json").readText()).read() as Map<*, *>)["pages"].rows()
        var count = 0
        for (page in pages) for (load in page["loads"].rows()) {
            val address = load["url"] as String
            val origin = PageOrigin.of(page["page"] as String)
            assertEquals(load["report"], shipped.name(address, origin.host!!, load["kind"] as String, origin.address.startsWith("https:")), "$address on ${origin.address}")
            count++
        }
        assertEquals(194, count)
    }

    private val loads = LoadKind.entries.associateWith { BlockedLoad.of("https://ads.example/a", it, BlockDecision.NETWORK) }
    private val files = RuleFiles { if (it == TrackerJudge.TRACKERS) small.byteInputStream() else "[]".byteInputStream() }

    @Test fun `what the report counts at all`() {
        assertEquals(setOf(LoadKind.SCRIPT, LoadKind.STYLE, LoadKind.IMAGE, LoadKind.MEDIA, LoadKind.UNKNOWN, LoadKind.SCRIPT_OR_FETCH), loads.filterValues { it != null }.keys)
        assertEquals(listOf("script", "style-sheet", "image", "media", null, null), listOf(LoadKind.SCRIPT, LoadKind.STYLE, LoadKind.IMAGE, LoadKind.MEDIA, LoadKind.UNKNOWN, LoadKind.SCRIPT_OR_FETCH).map { loads[it]!!.type })
        for (decision in BlockDecision.entries) {
            assertEquals(decision == BlockDecision.NETWORK, BlockedLoad.of("https://ads.example/a", LoadKind.IMAGE, decision) != null, decision.name)
        }
        val limit = FixedChoices.blockedLoadAddressLimit
        assertNotNull(BlockedLoad.of("https://ads.example/".padEnd(limit, 'a'), LoadKind.IMAGE, BlockDecision.NETWORK))
        assertNull(BlockedLoad.of("https://ads.example/".padEnd(limit + 1, 'a'), LoadKind.IMAGE, BlockDecision.NETWORK))
    }

    @Test fun `the judge reads its files once, for the first load`() {
        val opened = mutableListOf<String>()
        val judge = TrackerJudge { opened += it; files.open(it) }
        val load = listOf(loads[LoadKind.IMAGE]!!, BlockedLoad.of("https://other.example/", LoadKind.IMAGE, BlockDecision.NETWORK)!!)
        assertEquals(listOf(null, null), judge.trackers(load, PageOrigin.unknown))
        assertEquals(emptyList<String>(), opened)
        repeat(2) { assertEquals(listOf(BlockedTracker("ads.example", "ads.example"), null), judge.trackers(load, PageOrigin.of("https://news.test/a"))) }
        assertEquals(listOf(TrackerJudge.TRACKERS, TrackerJudge.EXCEPTIONS), opened)
    }

    @Test fun `the judge knows a secure page, and counts nothing without its files`() {
        val load = listOf(BlockedLoad.of("http://ads.example/a", LoadKind.IMAGE, BlockDecision.NETWORK)!!)
        assertEquals(0, TrackerJudge(files).trackers(load, PageOrigin.of("https://news.test/")).filterNotNull().size)
        assertEquals(0, TrackerJudge(files).trackers(load, PageOrigin.of("HTTPS://news.test/")).filterNotNull().size)
        assertEquals(1, TrackerJudge(files).trackers(load, PageOrigin.of("http://news.test/")).filterNotNull().size)
        assertEquals(0, TrackerJudge { throw FileNotFoundException(it) }.trackers(load, PageOrigin.of("http://news.test/")).filterNotNull().size)
    }
}

package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.PageOrigin
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

/** Without the library: what goes over to it and what is made of its answers. rust/ tests the library, and `parity.rs` the rules. */
class BlockerTests {
    private val said = mutableListOf<String>()
    private val waiting = mutableListOf<Runnable>()
    private val held = mutableMapOf<String, ByteArray>()
    private var loaded = 0
    private var built = 0
    private var decided = 0
    private var whileFreeing: () -> Unit = {}
    private var hidden: ByteArray? = byteArrayOf(0)

    private val calls = object : BlockerCalls {
        override fun load(build: ByteArray, network: ByteBuffer, pages: ByteBuffer, cookies: ByteBuffer): Int {
            val files = listOf(network, pages, cookies).joinToString(" ") { file ->
                assertTrue(file.isDirect)
                ByteArray(file.capacity()).also { file.duplicate().apply { clear() }.get(it) }.decodeToString()
            }
            said += "load ${build.decodeToString()} $files"
            return loaded
        }
        override fun build(lists: Array<ByteArray>, cookieBanners: Int): Int {
            said += "build ${lists.joinToString(" ") { it.decodeToString() }} $cookieBanners"
            return built
        }
        override fun unload() = 0
        override fun freeOld() = 1.also { said += "free"; whileFreeing() }
        override fun widen() = widened.also { said += "widen"; widened = 0 }
        override fun decide(url: ByteArray, source: ByteArray, kind: Int, switches: Int): Int {
            said += "decide ${url.decodeToString()} ${source.decodeToString()} $kind $switches"
            return decided
        }
        override fun hideRules(page: ByteArray, switches: Int) = hidden.also { said += "hide ${page.decodeToString()} $switches" }
        override fun hideByName(cookieBanners: Boolean, names: ByteArray, exceptions: ByteArray): ByteArray? {
            said += "names $cookieBanners ${names.decodeToString().replace("\n", ",").replace("\u0000", "|")} ${exceptions.decodeToString().trim()}"
            return hidden
        }
    }
    private var widened = 0
    private val page = PageOrigin.of("https://b.example/story?q=1")
    private val blocker = blocker()

    /** As at a start: with no rules yet. */
    private fun blocker() = Blocker({ held[it]?.inputStream() ?: throw FileNotFoundException(it) }, Executor { waiting += it }, calls)

    init {
        for ((name, text) in listOf("network.engine" to "N", "pages.engine" to "P", "cookies.engine" to "C", "easylist.txt" to "one", "easyprivacy.txt" to "two", "fanboy-cookiemonster.txt" to "three")) {
            held[name] = text.encodeToByteArray()
        }
        held["index.tsv"] = "build\tB\n".encodeToByteArray() + held.entries.joinToString("\n", postfix = "\n") { (name, bytes) ->
            "$name\t${MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }}\t${bytes.size}"
        }.encodeToByteArray()
    }

    private fun work() { waiting.toList().also { waiting.clear() }.forEach { it.run() } }

    /** It is made on the main thread, and the library comes from the disk. */
    @Test fun `making it reads no library`() {
        // This computer has no such library: to read it here throws.
        val made = assertDoesNotThrow<Blocker> { Blocker({ throw FileNotFoundException(it) }) {} }
        assertFalse(made.hasReadLibrary)
    }

    @Test fun `the engine files go to the library in its order`() {
        assertTrue(blocker.prepare())
        assertEquals(listOf("load B N P C"), said)
    }

    @Test fun `an engine file of another length never reaches the library, and the raw lists stand in`() {
        val good = held.toMap()
        for (bad in listOf("", "Nx")) {
            said.clear()
            held["network.engine"] = bad.encodeToByteArray()
            assertTrue(blocker().prepare())
            assertEquals(listOf("build one two three 4"), said, "\"$bad\"")
        }
        held.putAll(good)
        held.remove("cookies.engine")
        said.clear()
        assertTrue(blocker().prepare())
        assertEquals(listOf("build one two three 4"), said)
    }

    @Test fun `the raw lists stand in for a file that the library refuses`() {
        loaded = 33
        assertTrue(blocker.prepare())
        assertEquals(listOf("load B N P C", "build one two three 4"), said)
    }

    @Test fun `without rules a refused file and refused lists are no rules`() {
        loaded = 35
        built = 20
        repeat(2) { assertFalse(blocker.prepare()) }
        assertEquals(listOf("load B N P C", "build one two three 4", "load B N P C", "build one two three 4"), said)
    }

    @Test fun `rules in use stay when new ones cannot be read`() {
        assertTrue(blocker.prepare())
        said.clear()
        loaded = 33
        assertFalse(blocker.prepare())
        assertEquals(listOf("load B N P C"), said, "the raw lists are for the start alone")
        held.remove("network.engine")
        assertFalse(blocker.prepare())
        assertEquals(1, said.size)
    }

    @Test fun `a file that the app maps is not copied`() {
        val mapped = ByteBuffer.allocateDirect(1).put(0, 'N'.code.toByte())
        val opened = mutableListOf<String>()
        val files = object : RuleFiles {
            override fun open(name: String) = held.getValue(name).inputStream().also { opened += name }
            override fun map(name: String) = mapped.takeIf { name == "network.engine" }
        }
        assertTrue(Blocker(files, { waiting += it }, calls).prepare())
        assertEquals(listOf("load B N P C"), said)
        assertFalse("network.engine" in opened)
        for (other in listOf(ByteBuffer.allocateDirect(2), ByteBuffer.wrap("N".encodeToByteArray()))) {
            said.clear()
            assertTrue(Blocker(object : RuleFiles by files { override fun map(name: String) = other }, { waiting += it }, calls).prepare())
            assertEquals(listOf("build one two three 4"), said, "neither another size nor memory of the JVM")
        }
    }

    @Test fun `without the index, with a broken one or a changed list nothing is loaded`() {
        val good = held.getValue("index.tsv").decodeToString()
        val row = good.lines()[1]
        fun sized(size: String) = good.replace(row, row.substringBeforeLast('\t') + "\t$size")
        val bad = listOf(
            null, "", "network.engine", "network.engine\tab\tmany", good.substringAfter('\n'), good + row, good + "build\tB\n", good.replace("build\tB", "build\t"),
            good.replace(row, row.substringBeforeLast('\t')), sized("-2"), sized("0"), sized("2147483647"), sized("99999999999"), good + "\n".repeat(1 shl 20),
        )
        for (index in bad) {
            if (index == null) held.remove("index.tsv") else held["index.tsv"] = index.encodeToByteArray()
            assertEquals(false, runCatching { blocker.prepare() }.getOrNull(), "it threw, or loaded: ${index?.take(200)}")
        }
        assertEquals(emptyList<Any>(), said)
    }

    @Test fun `a changed raw list is not built from`() {
        held.remove("pages.engine")
        held["easyprivacy.txt"] = "twO".encodeToByteArray()
        assertFalse(blocker.prepare())
        assertEquals(emptyList<Any>(), said)
    }

    @Test fun `a question and its answers`() {
        val answers = mapOf(0 to BlockDecision.LOAD, 1 to BlockDecision.NETWORK, 2 to BlockDecision.PAGES, 3 to BlockDecision.COOKIES, 16 to BlockDecision.LOAD, 17 to BlockDecision.LOAD, 18 to BlockDecision.LOAD, 20 to BlockDecision.LOAD, 21 to BlockDecision.LOAD)
        for ((number, wanted) in answers) {
            decided = number
            assertEquals(wanted, blocker.decide("https://a.example/é", page, LoadKind.SCRIPT, SiteChoices()), "$number")
        }
        assertEquals(setOf("decide https://a.example/é https://b.example/ 2 3"), said.toSet())
        assertEquals(0, waiting.size)
    }

    @Test fun `a page has no say in what is asked of its loads`() {
        val long = "x".repeat(2 shl 20)
        blocker.decide("https://a.example/", PageOrigin.of("https://user:$long@b.example/$long?$long#$long"), LoadKind.IMAGE, SiteChoices())
        assertEquals("decide https://a.example/ https://b.example/ 4 3", said.last())
        blocker.decide("https://a.example/", PageOrigin.unknown, LoadKind.IMAGE, SiteChoices())
        assertEquals("decide https://a.example/  4 3", said.last())
        blocker.decide("https://a.example/", page, LoadKind.PAGE, SiteChoices())
        assertEquals("decide https://a.example/  0 3", said.last(), "a page is judged by its own address")
        blocker.decide("https://a.example/$long", page, LoadKind.IMAGE, SiteChoices())
        assertTrue(said.last().startsWith("decide https://a.example/xxx") && said.last().length < 70_000)
        // A user before the host may be as long as it likes: it goes first, so the host is judged.
        for ((address, asked) in listOf("https://u:$long@a.example/x@y" to "https://a.example/x@y", "https://$long@a.example?z@y" to "https://a.example?z@y", "https://$long@a.example" to "https://a.example")) {
            blocker.decide(address, page, LoadKind.PAGE, SiteChoices())
            assertEquals("decide $asked  0 3", said.last())
        }
        blocker.decide("https://a.example/$long@b.example/", page, LoadKind.PAGE, SiteChoices())
        assertTrue(said.last().startsWith("decide https://a.example/xxx"))
        hidden = byteArrayOf(16)
        blocker.hideRules("https://a.example/$long", SiteChoices())
        assertTrue(said.last().startsWith("hide https://a.example/xxx") && said.last().length < 70_000)
    }

    @Test fun `each choice is its own bit, and with both switches off nobody is asked`() {
        blocker.decide("u", PageOrigin.unknown, LoadKind.PAGE, SiteChoices(blocksCookieBanners = false))
        blocker.decide("u", PageOrigin.unknown, LoadKind.PAGE, SiteChoices(blocksContent = false))
        blocker.decide("u", PageOrigin.unknown, LoadKind.PAGE, SiteChoices(opensAnyway = true))
        assertEquals(listOf("decide u  0 1", "decide u  0 2", "decide u  0 7"), said)
        decided = 1
        assertEquals(BlockDecision.LOAD, blocker.decide("u", PageOrigin.unknown, LoadKind.PAGE, SiteChoices(blocksContent = false, blocksCookieBanners = false, opensAnyway = true)))
        assertEquals(3, said.size)
    }

    @Test fun `an old set is freed by the worker, once, and never by the one who asked`() {
        decided = 1 or 0x100
        repeat(5) { assertEquals(BlockDecision.NETWORK, blocker.decide("u", PageOrigin.unknown, LoadKind.IMAGE, SiteChoices())) }
        assertFalse("free" in said)
        assertEquals(1, waiting.size)
        work()
        assertEquals(1, said.count { it == "free" })
        blocker.decide("u", PageOrigin.unknown, LoadKind.IMAGE, SiteChoices())
        assertEquals(1, waiting.size, "the next one is freed too")
    }

    @Test fun `new rules get their lanes from the worker, after they are in place`() {
        assertTrue(blocker.prepare())
        assertEquals("load B N P C", said.last())
        work()
        assertEquals(listOf("load B N P C", "free", "widen"), said)
        loaded = 33
        assertFalse(blocker.prepare())
        assertEquals(0, waiting.size, "nothing new is there")
    }

    @Test fun `a set that gets old while it is widened is freed too`() {
        widened = 0x100
        assertTrue(blocker.prepare())
        assertTrue(said.none { it == "widen" })
        work()
        assertEquals(listOf("load B N P C", "free", "widen", "free", "widen"), said, "one more round, by the same errand")
        assertEquals(0, waiting.size)
    }

    @Test fun `a set that gets old while another one is freed is freed too`() {
        decided = 1 or 0x100
        fun ask() = blocker.decide("u", PageOrigin.unknown, LoadKind.IMAGE, SiteChoices())
        ask()
        whileFreeing = { whileFreeing = {}; ask() }
        work()
        assertEquals(2, said.count { it == "free" })
        assertEquals(0, waiting.size, "by the same errand")
    }

    @Test fun `an answer of hide rules says it too`() {
        hidden = byteArrayOf(0x80.toByte(), 0, 0, 0, 2, 0, 0)
        assertEquals(1, blocker.hideRules("https://a.example/", SiteChoices()).size)
        work()
        assertEquals(listOf("free", "widen"), said.takeLast(2))
        waiting.clear()
        hidden = byteArrayOf((0x80 or 16).toByte())
        assertEquals(emptyList<Any>(), blocker.hideRules("u", SiteChoices()))
        assertEquals(1, waiting.size)
    }

    @Test fun `a worker that takes nothing more spoils no answer`() {
        decided = 1 or 0x100
        val closed = Blocker({ throw FileNotFoundException(it) }, { throw RejectedExecutionException() }, calls)
        repeat(2) { assertEquals(BlockDecision.NETWORK, closed.decide("u", PageOrigin.unknown, LoadKind.IMAGE, SiteChoices())) }
    }

    @Test fun `after a fault in the library the load goes through and the rules are read again`() {
        decided = 19
        repeat(3) { assertEquals(BlockDecision.LOAD, blocker.decide("u", PageOrigin.unknown, LoadKind.IMAGE, SiteChoices())) }
        assertEquals(1, waiting.size)
        assertFalse("load B N P C" in said)
        loaded = 33
        work()
        assertEquals(listOf("load B N P C", "build one two three 4"), said.takeLast(2), "the ones in use are of no use")
    }

    @Test fun `hide rules of both switches`() {
        hidden = byteArrayOf(0, 2) + "div[a=\"é\"]\n.b, .c\n\u0000#keep\n\u0000".encodeToByteArray() + byteArrayOf(1, 0, 0)
        val (ads, cookies) = blocker.hideRules("https://a.example/", SiteChoices())
        assertEquals(listOf("div[a=\"é\"]", ".b, .c"), ads.selectors)
        assertTrue(ads.asksForNames)
        assertFalse(cookies.asksForNames)
        assertArrayEquals("#keep\n".encodeToByteArray(), ads.exceptions)
        assertEquals(emptyList<Any>(), cookies.selectors)

        hidden = byteArrayOf(0) + ".x\n\u0000".encodeToByteArray()
        assertEquals(listOf(".x"), blocker.hideByName(ads, listOf("x", "a\nb", "é"), listOf("i")))
        assertEquals("names false x,é|i #keep", said.last())
        assertEquals(emptyList<Any>(), blocker.hideByName(cookies, listOf("x"), emptyList()))
        assertEquals(2, said.size, "rules that want no names ask for none")
    }

    /** A page with more names than one question takes: it must not lose its rules by that. */
    @Test fun `any number of names is asked, a part at a time`() {
        hidden = byteArrayOf(0, 2, 0, 0, 0, 0, 0)
        val rules = blocker.hideRules("https://a.example/", SiteChoices()).first()
        said.clear()
        hidden = byteArrayOf(0) + ".x\n\u0000".encodeToByteArray()
        val names = List(100_000) { "name-$it" } + "last"
        val ids = List(8_000) { "id-$it" }
        assertEquals(listOf(".x"), blocker.hideByName(rules, names, ids + "x".repeat(2 shl 20)))
        val asked = said.map { it.removePrefix("names false ").trim().split('|') }
        assertEquals(names, asked.flatMap { it[0].split(',') }.filter { it.isNotEmpty() })
        assertEquals(ids, asked.flatMap { it[1].split(',') }.filter { it.isNotEmpty() })
        assertTrue(said.all { it.length < 70_000 } && said.size < 40, "${said.size}")
        assertEquals(emptyList<Any>(), blocker.hideByName(rules, emptyList(), emptyList()))
    }

    @Test fun `the switch that is off has no rules`() {
        hidden = byteArrayOf(0, 0, 0, 0, 2, 0, 0)
        val found = blocker.hideRules("https://a.example/", SiteChoices(blocksContent = false))
        assertEquals(listOf(true to true), found.map { it.isCookieBanners to it.asksForNames })
        val only = found.first()
        hidden = byteArrayOf(0, 0)
        blocker.hideByName(only, listOf("x"), emptyList())
        assertEquals("names true x|", said.last().trim())
    }

    @Test fun `no answer hides nothing`() {
        for (answer in listOf(byteArrayOf(18, 1, 97, 0, 0, 1, 97, 0, 0), null, byteArrayOf(), byteArrayOf(18), byteArrayOf(16))) {
            hidden = answer
            assertEquals(emptyList<Any>(), blocker.hideRules("u", SiteChoices()))
        }
        assertEquals(0, waiting.size)
        hidden = byteArrayOf(19)
        assertEquals(emptyList<Any>(), blocker.hideRules("u", SiteChoices()))
        assertEquals(1, waiting.size)
    }
}

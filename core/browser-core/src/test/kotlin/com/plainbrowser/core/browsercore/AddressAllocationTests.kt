package com.plainbrowser.core.browsercore

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/**
 * What one key press in the address bar costs: how much garbage it makes, which is the same on every machine and so has a limit here, and how
 * long it takes on this one, which is only printed.
 */
class AddressAllocationTests {
    private val memory = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private var kept = 0

    /**
     * The least of many rounds: until the JVM has compiled the code for good, which a busy machine puts off, it also makes the objects that it
     * later leaves out.
     */
    private fun measure(name: String, most: Long, block: () -> Any?) {
        val calls = 3_000
        var bytes = Long.MAX_VALUE
        var time = Long.MAX_VALUE
        var rounds = 0
        while (rounds < 6 || bytes > most && rounds < 200) {
            val before = memory.currentThreadAllocatedBytes
            val start = System.nanoTime()
            repeat(calls) { if (block() != null) kept++ }
            time = minOf(time, (System.nanoTime() - start) / calls)
            bytes = minOf(bytes, (memory.currentThreadAllocatedBytes - before) / calls)
            rounds++
        }
        println("COST addressRules.$name bytes=$bytes nanos=$time")
        expect(bytes <= most, "$name: $bytes bytes, at most $most")
    }

    private val hosts = listOf("github.com", "www.gitlab.com", "news.example.org", "docs.google.com", "xn--bcher-kva.example", "shop.example.co.uk")
    private val paths = listOf("/", "/apple/swift", "/search?q=a+b", "/a/long/path/to/some/page.html", "/watch?v=1#t")
    /** More than a query of the history gives. */
    private val history = List(30) { page("https://${hosts[it % 6]}${paths[it % 5]}", "Page $it", it.toDouble()) }
    private val searches = listOf("github", "github copilot", "github desktop", "github pages", "github login", "github actions")

    @Test fun aKeyPress() = runBlocking<Unit> {
        val client = suggestionClient(FakeHttp.ok("[\"git\",[${searches.joinToString(",") { "\"$it\"" }}]]"))
        client.suggestions("git", SearchEngine.google)
        val before = need(InlineCompletion.make("git", listOf("https://github.com/")))
        measure("policy.word", most = 0) { SuggestionPolicy.allowsRemote("weather") }
        measure("policy.words", most = 64) { SuggestionPolicy.allowsRemote("weather tomorrow") }
        measure("policy.host", most = 600) { SuggestionPolicy.allowsRemote("github.com/apple") }
        measure("input.address", most = 600) { AddressBarInput.of("github.com/apple") }
        measure("narrowed", most = 280) { before.narrowed("gith") }
        measure("cached", most = 240) { client.cachedSuggestions("gith", SearchEngine.google) }
        measure("merge", most = 18_000) { AddressBarSuggestions.merge("gith", history, emptyList(), emptyList(), searches) }
        measure("press", most = 22_000) {
            val narrowed = before.narrowed("gith")
            val known = client.cachedSuggestions("gith", SearchEngine.google)
            val rows = AddressBarSuggestions.merge("gith", history, emptyList(), emptyList(), known)
            InlineCompletion.make("gith", rows.pageURLs()) ?: narrowed
        }
    }

    @Test fun thePill() {
        measure("suffix", most = 0) { PublicSuffixList.suffixStart("developer.example.co.uk", 23).takeIf { it < 0 } }
        measure("pill.kept", most = 0) { HostDisplay.parts("developer.example.co.uk") }
        measure("pill.split", most = 200) { HostDisplay.split("developer.example.co.uk") }
        measure("tracking.none", most = 1_000) { LinkTracking.cleaned("https://example.com/a?id=7&page=2", LinkTracking.Use.Navigation) }
    }
}

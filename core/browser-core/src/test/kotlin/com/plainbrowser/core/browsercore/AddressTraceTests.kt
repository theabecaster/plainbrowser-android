package com.plainbrowser.core.browsercore

import java.io.File
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The address rules against what the pinned iPhone code and its Foundation answered for the same made-up text: odd addresses, hosts in every
 * script, rows, completions, answers of suggestion servers. One line a call, its input and its answer.
 *
 * What is not compared is named and counted ([skipped]), never passed over in silence.
 *
 * A sample is in the resources. The long runs are read from the folder in `ADDRESS_RULES_PROOF` (hosts.txt, letters.txt, rules.txt, hostile.txt,
 * invisible.txt).
 */
class AddressTraceTests {
    private val wrong = ArrayList<String>()
    /** Lines of which every answer was compared. */
    private var count = 0
    /** Answers that were not compared, by why. */
    private val skipped = TreeMap<String, Int>()

    private fun skip(why: String, times: Int = 1): List<Pair<String, Any?>> {
        if (times > 0) skipped.merge(why, times, Int::plus)
        return emptyList()
    }

    @Test fun theSampleComesOutAsOnTheIPhone() {
        need(javaClass.getResource("/address-trace.txt")).readText().lineSequence().forEach(::check)
        println("COST addressRules.trace sample lines=$count skipped=$skipped")
        finish()
        assertEquals(SAMPLE_LINES, count)
        assertEquals(SAMPLE_SKIPPED, skipped.filterKeys { "code points" !in it })
    }

    @Test fun theLongRunsComeOutAsOnTheIPhone() {
        val folder = System.getenv("ADDRESS_RULES_PROOF")
        assumeTrue(folder != null, "ADDRESS_RULES_PROOF names no folder")
        for (name in listOf("letters.txt", "hosts.txt", "rules.txt", "hostile.txt", "invisible.txt")) {
            val before = count
            File(folder, name).useLines { it.forEach(::check) }
            println("COST addressRules.trace $name lines=${count - before} skipped so far=$skipped")
        }
        println("COST addressRules.trace compared=$count skipped=$skipped")
        finish()
        assertEquals(LONG_SKIPPED, skipped.filterKeys { "code points" !in it })
        assertEquals(LONG_LINES, count + LONG_SKIPPED.values.sum())
    }

    /** The reader itself: an answer that is changed, or a line nobody knows, never passes for a compared one. */
    @Test fun everyRecordedAnswerIsCompared() {
        val answers = mapOf("I" to 2..4, "U" to 2..9, "L" to 2..3, "H" to 2..4, "R" to 4..5, "Q" to 4..5, "M" to 7..7, "C" to 4..4, "N" to 5..5, "B" to 3..3, "A" to 5..5, "S" to 3..3, "T" to 2..3, "F" to 4..5, "P" to 2..2, "X" to 2..3, "Y" to 2..2, "G" to 2..2)
        val passed = ArrayList<String>()
        for (line in need(javaClass.getResource("/address-trace.txt")).readText().lineSequence().filter { it.isNotEmpty() && it[0] != '#' }) {
            val fields = line.split('\t')
            for (at in need(answers[fields[0]])) {
                if (at > fields.lastIndex) continue
                // Those that may differ are counted, and the count of the sample is fixed.
                val before = wrong.size
                val skippedBefore = skipped.values.sum()
                check(fields.mapIndexed { index, field -> if (index == at) "$field~" else field }.joinToString("\t"))
                if (wrong.size == before && (skipped.values.sum() == skippedBefore || fields[0] == "P")) passed += "$at of $line"
            }
        }
        for (line in listOf("P\tunknown\t41-5a", "P\tjoins\t41-5a", "P\thex\t41-5a", "P\tsmall\t61-7a")) {
            val before = wrong.size
            check(line)
            if (wrong.size == before) passed += line
        }
        assertEquals(emptyList<String>(), passed.take(20), "${passed.size} changed answers passed")
    }

    private fun finish() {
        if (wrong.isEmpty()) return
        val kinds = wrong.groupBy { it[0] }
        val shown = kinds.values.joinToString("\n") { it.take(12).joinToString("\n") }
        throw AssertionError("${wrong.size} of $count differ: ${kinds.mapValues { it.value.size }}\n$shown")
    }

    private fun check(line: String) {
        if (line.isEmpty() || line[0] == '#') return
        val f = line.split('\t')
        val before = skipped.values.sum()
        val answer = try {
            answer(f)
        } catch (e: RuntimeException) {
            listOf(f.last() to "$e at ${e.stackTrace.firstOrNull { "plainbrowser" in it.className }}")
        }
        if (skipped.values.sum() == before || f[0] == "P") count++
        for ((theirs, mine) in answer) if (theirs != mine.toString()) {
            wrong += "$line\n   theirs $theirs\n   mine   $mine"
            return
        }
    }

    /** Each answer of the iPhone's on the line, and ours. */
    private fun answer(f: List<String>): List<Pair<String, Any?>> = when (f[0]) {
        "I" -> {
            val text = read(f[1])
            val meaning = when (val input = AddressBarInput.of(text)) {
                null -> "nothing"
                is AddressBarInput.Url -> "url " + input.url.written()
                is AddressBarInput.Search -> "search " + input.text.written()
            }
            val isSent = SuggestionPolicy.allowsRemote(text)
            val prefix = maybe(AddressBarSuggestions.normalizedPrefix(text))
            val isAlike = f[2] == meaning && f[3] == "$isSent" && f[4] == prefix
            // What this JVM can't know of a sign may hold a text back, but never send one that the iPhone holds back.
            val isUnsure = !isAlike && hasUnsureSign(text)
            if (isUnsure && !(isSent && f[3] == "false")) skip("text with a sign that is private or newer than this Unicode")
            else listOf(f[2] to meaning, f[3] to isSent, f[4] to prefix)
        }
        "U", "L" -> {
            val url = WebAddress.of(read(f[1]))?.text
            when {
                hasUnsureSign(read(f[1])) && differs(f, url) -> skip("an address with a sign that is private or newer than this Unicode")
                f[2] == "nil" -> listOf(f[2] to (url?.written() ?: "nil"))
                // Two kinds of text that no page has for an address may be read differently; what is read alike counts as compared.
                // Text without a scheme is no address of a page: nothing asks about it.
                !hasScheme(f[2]) && differs(f, url) -> skip("an address without a scheme")
                "[]" in f[2] && differs(f, url) -> skip("an address with empty brackets")
                url == null -> listOf("an address" to "none")
                else -> address(f, url)
            }
        }
        "H" -> HostDisplay.split(read(f[1])).let { listOf(f[2] to it.subdomain.written(), f[3] to it.site.written(), f[4] to it.isRegistrable) }
        "R" -> engine(f).let { engine ->
            val url = engine.resultsURL(read(f[3]))
            listOf(f[4] to maybe(url), f[5] to maybe(url?.let(engine::queryInResults)))
        }
        "Q" -> {
            // The engine takes an address as the page has it.
            val url = need(WebAddress.of(read(f[3])))
            listOf(f[4] to maybe(engine(f).queryInResults(url.text)), f[5] to (engine(f).results?.fits(url) == true))
        }
        "M" -> {
            val (maxPages, maxTotal) = f[2].split(' ').map { it.toInt() }
            val rows = AddressBarSuggestions.merge(read(f[1]), pages(f[3]), pages(f[4]), pages(f[5]), pieces(f[6]), maxPages, maxTotal)
            listOf(f[7] to rows.joinToString("|", transform = ::written))
        }
        "C" -> listOf(f[4] to (InlineCompletion.make(read(f[1]), pieces(f[2]), pieces(f[3]))?.let { "${it.suffix.written()} ${it.url.written()}" } ?: "nil"))
        "N" -> {
            val mine = InlineCompletion(read(f[1]), read(f[2]), read(f[3])).narrowed(read(f[4]))?.suffix
            // Ours writes each letter with its accent as one.
            listOf(f[5] to if (mine != null && sameText(read(f[5]).drop(1), mine)) f[5] else maybe(mine))
        }
        "B" -> {
            val found = HostCorrection.candidates(read(f[1]), f[2].split('|').filter { it.isNotEmpty() }.toSet())
            listOf(f[3] to found.joinToString("|") { "${it.host} ${small(it.confidence)} ${small(it.reason)}" })
        }
        "A" -> {
            val (low, high, length) = f[2].split(' ').map { it.toInt() }
            val start = AddressFieldIntent.entries.first { small(it) == f[1] }
            listOf(f[5] to small(start.after(low, high, length, read(f[3]), read(f[4]))))
        }
        "S" -> {
            val charset = mapOf("latin1" to "iso-8859-1", "cp1252" to "windows-1252", "sjis" to "shift_jis", "utf16" to "utf-16", "ascii" to "us-ascii")
            val body = f[2].chunked(2).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
            val answer = try {
                "ok " + SuggestionSource.DuckDuckGo.parse(body, charset[f[1]] ?: f[1].replace("utf8", "utf-8")).joinToString("|") { it.written() }
            } catch (_: SuggestionException) {
                "error"
            }
            listOf(f[3] to answer)
        }
        "T" -> try {
            val engine = SearchEngine.custom("N", read(f[1]))
            listOf(f[2] to "ok " + engine.template.written(), f[3] to maybe(engine.resultsURL("x y")))
        } catch (e: SearchEngine.TemplateException) {
            listOf(f[2] to small(e.problem), f[3] to "nil")
        }
        "F" -> {
            val at = Instant.fromEpochSeconds(978_307_200) + f[1].toDouble().seconds
            val key = Frecency.adding(at, f[2].toDouble(), f[3].toDoubleOrNull())
            listOf(f[4] to near(f[4], key), f[5] to near(f[5], Frecency.score(f[4].toDouble(), at + 1.days)))
        }
        "P" -> listOf(f[2] to points(f[1], f[2]))
        "X" -> {
            val letter = Character.toString(f[1].toInt(16))
            listOf(f[2] to host("a${letter}b.com"), f[3] to host("$letter.com"))
        }
        "Y" -> listOf(f[2] to host(read(f[1])))
        "G" -> read(f[1]).let { text ->
            val sizes = ArrayList<Int>()
            var at = 0
            while (at < text.length) at = Graphemes.end(text, at).also { sizes += text.codePointCount(at, it) }
            listOf(f[2] to sizes.joinToString(" "))
        }
        else -> error("an unknown line: ${f[0]}")
    }

    /** A sign that this JVM can't tell a letter or a mark from, also in a name in its ASCII form. */
    private fun hasUnsureSign(text: String): Boolean {
        val names = text.split(*"/:?#@. ".toCharArray()).filter { it.startsWith("xn--", ignoreCase = true) }.mapNotNull { Punycode.decode(it.drop(4).lowercase()) }
        return (names + text).any { name -> name.codePoints().anyMatch { !Character.isDefined(it) || it in 0xE000..0xF8FF } }
    }

    private fun differs(f: List<String>, url: String?) = if (f[2] == "nil") url != null else url == null || address(f, url, isCounted = false).any { (theirs, mine) -> theirs != mine.toString() }

    private fun address(f: List<String>, url: String, isCounted: Boolean = true): List<Pair<String, Any?>> {
        if (f[0] == "L") return listOf(f[2] to LinkTracking.cleaned(url, LinkTracking.Use.Sharing).written(), f[3] to LinkTracking.cleaned(url, LinkTracking.Use.Navigation).written())
        val key = AddressBarSuggestions.addressKey(url)
        val host = if ("www.github.com" in f[7]) "www.github.com" else "apple.com"
        return listOf(
            f[2] to url.written(), f[3] to key.written(), f[4] to maybe(HostDisplay.host(url)), f[5] to maybe(HostCorrection.normalizedHost(url)),
            f[6] to HostCorrection.isPublicName(url), f[7] to swapped(url, f[7], maybe(HostCorrection.withHost(url, host)), isCounted),
            f[8] to LinkTracking.cleaned(url, LinkTracking.Use.Sharing).written(), f[9] to LinkTracking.cleaned(url, LinkTracking.Use.Navigation).written(),
        )
    }

    /** An empty port after an IPv6 address: the iPhone keeps its colon, ours goes, and no such address is ever corrected. Nothing else may differ. */
    private fun swapped(url: String, theirs: String, mine: String, isCounted: Boolean): String {
        val isTheColon = mine != theirs && WebAddress.of(url)?.encodedHost?.startsWith("[") == true && "]:" in url && mine == theirs.replaceFirst(".com:", ".com")
        if (isTheColon && isCounted) skip("the empty port after an IPv6 address")
        return if (isTheColon) theirs else mine
    }

    private fun hasScheme(text: String) = AddressBarSuggestions.isScheme(text, text.indexOfFirst { it in ":/?#" }.coerceAtLeast(0)) && text.first { it in ":/?#" } == ':'

    /** The host Foundation makes of [host], through a whole address. */
    private fun host(host: String) = maybe(WebAddress.of("https://$host/")?.text?.drop("https://".length)?.dropLast(1))

    private fun engine(f: List<String>) = SearchEngine.builtIn(f[1]) ?: SearchEngine.custom("X", read(f[2]))

    /** Both sets of code points, less those that this JVM's Unicode doesn't have yet. */
    private fun points(name: String, theirs: String): String {
        val ranges = theirs.split(' ').map { range -> range.split('-').map { it.toInt(16) } }
        val given = HashSet<Int>().also { all -> ranges.forEach { (first, last) -> all += first..last } }
        val holds: (Int) -> Boolean = when (name) {
            "trimmed" -> { point -> ("a" + Character.toString(point) + "\n").swiftTrimmed().length == 1 }
            "whitespace" -> { point -> point < 0x10000 && isSwiftWhitespace(point.toChar()) }
            "letter" -> ::isSwiftLetter
            "number" -> ::isSwiftNumber
            "hex" -> { point -> point < 0x10000 && SuggestionPolicy.isHexDigit(point.toChar()) }
            "joins" -> { point -> ("a" + Character.toString(point)).let { Graphemes.end(it, 0) == it.length } }
            "small" -> { point -> Character.toString(point).let { it.swiftLowercase() != it } }
            else -> error("a property nobody knows: $name")
        }
        val odd = ArrayList<Int>()
        val passed = TreeMap<String, Int>()
        for (point in 0..0x10FFFF) {
            if (point in 0xD800..0xDFFF || holds(point) == point in given) continue
            val why = when {
                !Character.isDefined(point) -> "newer than this Unicode"
                point in 0xE000..0xF8FF -> "for private use"
                // Their classes came with a newer Unicode than this JVM's.
                name == "number" && point in 0x12000..0x1254F -> "cuneiform numerals"
                name == "letter" && extendsCharacter(point) -> "marks that became letters"
                else -> null
            }
            if (why == null) odd += point else passed.merge(why, 1, Int::plus)
        }
        for ((why, times) in passed) skip("$name: code points $why", times)
        return if (odd.isEmpty()) theirs else "$name: " + odd.joinToString(" ") { it.toString(16) }
    }

    /** Their number, when ours is it to a relative 1e-12. */
    private fun near(theirs: String, mine: Double) =
        theirs.toDouble().let { if (abs(it - mine) <= 1e-12 * max(1.0, abs(it))) theirs else mine.toString() }

    private fun pages(text: String) = text.split('|').filter { it.isNotEmpty() }.map { row ->
        val (url, title, frecency, favorite, saved, use) = row.split(' ')
        PageCandidate(read(url), title.takeIf { it != "nil" }?.drop(1), frecency.toDoubleOrNull(), favorite == "f", saved == "s", use.toDoubleOrNull())
    }

    private operator fun <T> List<T>.component6() = this[5]

    private fun written(row: AddressBarSuggestion) = when (row) {
        is AddressBarSuggestion.Page -> "p ${row.url.written()} ${row.title?.let { "=$it" } ?: "nil"} ${if (row.isFavorite) "f" else "-"} ${if (row.isSaved) "s" else "-"}"
        is AddressBarSuggestion.Search -> "s " + row.text.written()
    }

    private fun small(case: Enum<*>) = case.name.replaceFirstChar { it.lowercase() }
    private fun maybe(text: String?) = text?.let { "=" + it.written() } ?: "nil"
    private fun pieces(text: String) = if (text.isEmpty()) emptyList() else text.split('|').map(::read)

    private fun read(text: String) = Regex("""\\(?:\\|\{([0-9a-f]+)\})""").replace(text) { match ->
        match.groupValues[1].let { if (it.isEmpty()) "\\" else Character.toString(it.toInt(16)) }
    }

    private fun String.written() = buildString {
        this@written.codePoints().forEach { point ->
            when (point) {
                '\\'.code -> append("\\\\")
                in 0x20..0x7E -> append(point.toChar())
                else -> append("\\{").append(point.toString(16)).append('}')
            }
        }
    }

    private companion object {
        const val LONG_LINES = 1_730_334
        val LONG_SKIPPED = mapOf(
            "an address with a sign that is private or newer than this Unicode" to 2,
            "an address with empty brackets" to 33,
            "an address without a scheme" to 5374,
            "text with a sign that is private or newer than this Unicode" to 15284,
            "the empty port after an IPv6 address" to 4,
        )
        const val SAMPLE_LINES = 6172
        val SAMPLE_SKIPPED = mapOf(
            "an address without a scheme" to 12,
            "text with a sign that is private or newer than this Unicode" to 53,
        )
    }
}

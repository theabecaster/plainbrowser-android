package com.plainbrowser.core.browsercore

import java.io.File
import java.time.YearMonth
import java.util.TreeMap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The small rules against what the pinned iPhone code answered for the same made-up text: codes of packages, sentences, titles, icons, forms, cards,
 * camera lines and countries, with odd characters put in. One line a call, its input and its answer.
 *
 * Every answer is compared: [everyRecordedAnswerIsCompared] holds the reader itself to that. One kind differs on purpose, and is named and counted
 * ([known]).
 *
 * A sample is in the resources. The long runs are read from the folder in `SMALL_RULES_PROOF` (rules.txt, spanish.txt, review.txt).
 */
class SmallRulesTraceTests {
    private companion object {
        const val LOCAL_NAME = "an icon of a local name"

        val SAMPLES = listOf("small-rules-trace.txt" to "en", "small-rules-trace-es.txt" to "es", "small-rules-review.txt" to "en")

        /** Where the answers stand on a line of each kind. */
        val ANSWERS = mapOf(
            "P" to 2..5, "p" to 2..3, "G" to 2..2, "S" to 2..2, "s" to 3..3, "T" to 4..5, "t" to 4..4, "H" to 2..2, "I" to 4..8, "R" to 2..2, "F" to 2..6,
            "W" to 2..2, "N" to 2..5, "E" to 2..2, "C" to 2..2, "L" to 2..4, "K" to 2..3, "A" to 2..2, "Q" to 3..3, "D" to 2..2, "V" to 3..3, "J" to 4..4, "Y" to 3..3,
        )
    }

    private val wrong = ArrayList<String>()
    private var count = 0

    /** Lines whose answer differs on purpose (docs/decisions.md), by the reason. */
    private val known = TreeMap<String, Int>()

    @Test fun theSampleComesOutAsOnTheIPhone() {
        for ((name, language) in SAMPLES) sample(name).forEach { check(it, language) }
        println("COST smallRules.trace sample lines=$count known=$known")
        finish()
        assertEquals(SAMPLES.sumOf { (name, _) -> sample(name).size }, count)
        assertEquals(mapOf(LOCAL_NAME to 2), known)
    }

    /** An answer that is changed never passes for a compared one. */
    @Test fun everyRecordedAnswerIsCompared() {
        val passed = ArrayList<String>()
        for ((name, language) in SAMPLES) for (line in sample(name)) {
            val fields = line.split('\t')
            for (at in need(ANSWERS[fields[0]])) {
                val before = wrong.size
                check(fields.mapIndexed { index, field -> if (index == at) "$field~" else field }.joinToString("\t"), language)
                if (wrong.size == before) passed += "$at of $line"
            }
        }
        assertEquals(emptyList<String>(), passed.take(20), "${passed.size} changed answers passed")
    }

    /** All of Unicode: which code points are whole numbers, and which. */
    @Test fun everyWholeNumberIsTheOneOfTheIPhone() {
        val theirs = HashMap<Int, Long>()
        for (line in sample("whole-numbers.txt")) {
            val (start, size, value, step, isNumber) = line.split('\t').drop(1)
            assertEquals("true", isNumber)
            repeat(size.toInt()) { theirs[start.toInt(16) + it] = value.toLong() + it * step.toLong() }
        }
        assertEquals(1898, theirs.size)
        val odd = (0..0x10FFFF).filter { wholeNumber(it) != theirs[it] || it in theirs && !isSwiftNumber(it) }
        assertEquals(emptyList<String>(), odd.take(40).map { "${it.toString(16)} theirs ${theirs[it]} ours ${wholeNumber(it)}" }, "${odd.size} differ")
    }

    private fun sample(name: String) = need(javaClass.getResource("/$name")).readText().lines().filter { it.isNotEmpty() && it[0] != '#' }

    @Test fun theLongRunsComeOutAsOnTheIPhone() {
        val folder = System.getenv("SMALL_RULES_PROOF")
        assumeTrue(folder != null, "SMALL_RULES_PROOF names no folder")
        for ((name, language) in listOf("rules.txt" to "en", "spanish.txt" to "es", "review.txt" to "en")) {
            val before = count
            File(folder, name).useLines { lines -> lines.forEach { check(it, language) } }
            println("COST smallRules.trace $name lines=${count - before} known so far=$known")
        }
        finish()
    }

    private fun finish() {
        if (wrong.isEmpty()) return
        val kinds = wrong.groupBy { it[0] }
        val shown = kinds.values.joinToString("\n") { it.take(8).joinToString("\n") }
        throw AssertionError("${wrong.size} of $count differ: ${kinds.mapValues { it.value.size }}\n$shown")
    }

    private fun check(line: String, language: String) {
        if (line.isEmpty() || line[0] == '#') return
        val f = line.split('\t')
        val answer = try {
            answer(f, language)
        } catch (e: RuntimeException) {
            listOf(f.last() to "$e at ${e.stackTrace.firstOrNull { "plainbrowser" in it.className }}")
        }
        count++
        for ((theirs, mine) in answer) if (theirs != mine.toString()) {
            if (f[0] == "V" && theirs == "true" && mine == false && isHiddenLocalName(f[1])) known.merge(LOCAL_NAME, 1, Int::plus)
            else wrong += "$line\n   theirs $theirs\n   mine   $mine"
            return
        }
    }

    /** An icon of a local name with a letter outside ASCII or an escape in it. */
    private fun isHiddenLocalName(icon: String): Boolean {
        val host = icon.substringAfter("://").substringBefore('/')
        return ("\\{" in host || '%' in host) && listOf(".local", ".lan", ".internal", ".home.arpa").any(host::endsWith)
    }

    /** Each answer of the iPhone's on the line, and ours. */
    private fun answer(f: List<String>, language: String): List<Pair<String, Any?>> = when (f[0]) {
        "P" -> read(f[1]).let { text ->
            listOf(
                f[2] to PackageCodes.mightContain(text), f[3] to PackageCodes.needsAgreement(text),
                f[4] to PackageCodes.recognize(text).joinToString("|", transform = ::written), f[5] to PackageCodes.indexable(text).joinToString("|", transform = ::written),
            )
        }
        "p" -> listOf(f[2] to (PackageCodes.typed(read(f[1]))?.let(::written) ?: "nil"), f[3] to PackageCode.shortened(read(f[1])).written())
        "G" -> listOf(f[2] to (PackagePages.code(read(f[1]))?.let { "${it.key.written()} ${it.carrier.id}" } ?: "nil"))
        "S" -> listOf(f[2] to pieces(ListenScript.sentences(ListenScript.inOneLine(read(f[1])), SentenceBreaks.of(language))))
        "s" -> listOf(f[3] to pieces(ListenScript.split(read(f[2]), f[1].toInt())))
        "T" -> {
            val title = read(f[1])
            val short = TitleShortener.shorten(title, read(f[2]), f[3] == "true")
            listOf(f[4] to written(short), f[5] to pieces(short.candidates(title)))
        }
        "t" -> {
            val (core, site) = cores(f[3])
            listOf(f[4] to maybe(ShortTitleGuard.accept(read(f[1]), read(f[2]), ShortTitle(core, site))))
        }
        "H" -> listOf(f[2] to FaviconRules.isLocal(read(f[1])))
        "I" -> {
            val icon = read(f[1])
            // The one page in Unicode was typed so, and written down in ASCII. The iPhone's address remembers how it was typed.
            val page = read(f[2]).replace("xn--bcher-kva.de", "b\u00FCcher.de")
            // The iPhone percent-encodes a host typed in Unicode here, and here it is ASCII. No page has one: the web engine gives its ASCII form.
            val isTypedInUnicode = "://" in f[1] && "\\{" in f[1].substringAfter("://").substringBefore('/')
            val key = FaviconRules.siteKey(icon)
            if (isTypedInUnicode && key != null) expect(key.all { it < '\u0080' }, f[1])
            listOf(
                f[4] to maybe(if (isTypedInUnicode && key != null) percentEncoded(need(WebAddress.of("https://$key")?.host)) else key), f[5] to FaviconRules.declaredSize(read(f[3])),
                f[6] to maybe(FaviconRules.candidate(icon, isTouchIcon = false, sizes = "", type = "", page = page)?.url),
                // The iPhone has no address to ask about where the text is none.
                f[7] to if (WebAddress.of(icon) == null) "nil" else FaviconRules.allows(icon, page),
                f[8] to maybe(FaviconRules.fallbackUrl(page)),
            )
        }
        "R" -> {
            val candidates = f[1].split('|').filter { it.isNotEmpty() }.map { it.split(' ').let { (url, touch, size) -> FaviconCandidate(url, touch == "true", size.toLong()) } }
            listOf(f[2] to FaviconRules.ranked(candidates, read(f[3])).joinToString("|"))
        }
        "F" -> form(f)
        "W" -> listOf(f[2] to AutoFillClassifier.normalized(read(f[1])).written())
        "N" -> read(f[1]).let { listOf(f[2] to CardBrand.of(it).id, f[3] to CardNumber.passesLuhn(it), f[4] to CardNumber.isValid(it), f[5] to CardNumber.grouped(it).written()) }
        "E" -> listOf(f[2] to (CardNumber.expiry(read(f[1]))?.let { "${it.monthValue} ${it.year}" } ?: "nil"))
        "C" -> {
            val reading = CardScan.read(f[1].split('|').map(::read), YearMonth.of(2026, 12))
            listOf(f[2] to (reading?.let { "${it.number} ${it.expiryMonth ?: "-"} ${it.expiryYear ?: "-"}" } ?: "nil"))
        }
        "L" -> read(f[1]).let {
            listOf(f[2] to pieces(Regions.spellingsOfState(it)), f[3] to maybe(Regions.countryCode(it, englishWords)), f[4] to pieces(Regions.spellingsOfCountry(it, englishWords)))
        }
        "A" -> {
            val typed = listOf("address-line1" to read(f[1]), "address-level2" to "Boston")
            val form = AutoFillForm(typed.mapIndexed { index, (token, text) -> AutoFillField(index = index, autocomplete = token, value = text) })
            listOf(f[2] to AutoFillCapture.captures(form, englishWords).joinToString(" & ", transform = ::written))
        }
        "Q" -> listOf(f[3] to pieces(ListenScript.of(read(f[1]), read(f[2])).sentences.map { it.text }))
        "D" -> listOf(f[2] to SiteName("amazon.com").displayName(read(f[1])).written())
        "V" -> listOf(f[3] to FaviconRules.allows(read(f[1]), read(f[2])))
        "J" -> f.subList(1, 4).map(::share).let { (clear, dark, light) -> listOf(f[4] to small(SiteIconStyle.of(clear, dark, light))) }
        "Y" -> listOf(f[3] to (ShortTitleKey(null, read(f[1])) == ShortTitleKey(null, read(f[2]))))
        "K" -> listOf(f[2] to PageLanguage.key(read(f[1])).written(), f[3] to maybe(PageLanguage.declared(read(f[1]))))
        else -> error("an unknown line: ${f[0]}")
    }

    private val address = AutoFillAddress(
        "Ada", "Lovelace", "Plain", "12 St James's Square", "Flat 3", "London", "ca", "94016", "US", "+1 415 555 0100", "ada@example.com",
    )
    private val card = PaymentCard("4242424242424242", 3, 2029, "Ada King Lovelace")

    private fun form(f: List<String>): List<Pair<String, Any?>> {
        val focused = f[1].toInt()
        val form = AutoFillForm(f.drop(7).mapIndexed(::field))
        val matches = form.matches.toSortedMap().map { (index, match) ->
            val part = match.numberPart?.let { "${it.index}/${it.length}" } ?: "-"
            "$index ${small(match.kind)} ${match.isDeclared} ${match.section.written()} ${match.expiryFormat?.let(::small) ?: "-"} ${match.isTwoDigitYear} $part"
        }
        val source = if (form.group(focused) == AutoFillGroup.Card) AutoFillSource.Card(card) else AutoFillSource.Address(address)
        val plan = AutoFillPlan.instructions(source, form, focused, englishWords)
        return listOf(
            f[2] to matches.joinToString("|"), f[3] to form.block(focused).joinToString(" "), f[4] to (form.securityCodeField(focused) ?: "nil"),
            f[5] to plan.joinToString("|") { filled -> "${filled.field} " + filled.values.joinToString(";") { it.written() } },
            f[6] to AutoFillCapture.captures(form, englishWords).joinToString(" & ", transform = ::written),
        )
    }

    private fun field(index: Int, text: String): AutoFillField {
        val f = text.split('|')
        check(f.size == 12) { "a field has other parts" }
        val options = f[7].split(',').filter { it.isNotEmpty() }
        return AutoFillField(
            index, tag = f[0], type = f[1], autocomplete = read(f[2]), name = read(f[3]), label = read(f[4]), placeholder = read(f[5]), maxLength = f[6].toIntOrNull(),
            options = options, optionCount = options.size, isVisible = f[8] == "true", isEditable = f[9] == "true", isEmpty = f[10] == "true", value = read(f[11]),
        )
    }

    private fun written(capture: AutoFillCapture) = when (capture) {
        is AutoFillCapture.Card -> "card " + with(capture.card) { pieces(listOf(number, "$expiryMonth", "$expiryYear", holderName)) }
        is AutoFillCapture.Address ->
            "address " + with(capture.address) { pieces(listOf(givenName, familyName, organization, line1, line2, city, state, postalCode, country, phone, email)) }
    }

    private fun written(code: PackageCode) = "${code.place.at} ${code.place.length} ${code.key.written()} ${code.carrier.id} ${code.isStrong}"
    private fun written(short: ShortTitle) = "${maybe(short.core)} ${maybe(short.site)}"

    /** The parts of `=core =site` or `=core nil`. A core with " =" in it would be read wrong: no made-up title has one. */
    private fun cores(text: String): Pair<String, String?> = when {
        text.endsWith(" nil") && " =" !in text -> read(text.drop(1).dropLast(4)) to null
        else -> text.lastIndexOf(" =").let { read(text.substring(1, it)) to read(text.substring(it + 2)) }
    }

    private fun share(text: String) = when (text) {
        "nan" -> Double.NaN
        "inf" -> Double.POSITIVE_INFINITY
        "-inf" -> Double.NEGATIVE_INFINITY
        else -> text.toDouble()
    }

    private fun percentEncoded(text: String) = text.encodeToByteArray().joinToString("") { byte ->
        if (byte >= 0) byte.toInt().toChar().toString() else "%" + (byte.toInt() and 0xFF).toString(16)
    }

    private fun small(case: Enum<*>) = case.name.replaceFirstChar { it.lowercase() }
    private fun maybe(text: String?) = text?.let { "=" + it.written() } ?: "nil"
    private fun pieces(texts: List<String>) = texts.joinToString("|") { "=" + it.written() }

    private fun read(text: String) = Regex("""\\(?:\\|\{([0-9a-f]+)\})""").replace(text) { match ->
        match.groupValues[1].let { if (it.isEmpty()) "\\" else Character.toString(it.toInt(16)) }
    }

    private fun String.written() = buildString {
        this@written.codePoints().forEach { point ->
            when (point) {
                '\\'.code -> append("\\\\")
                '|'.code -> append("\\{7c}")
                in 0x20..0x7E -> append(point.toChar())
                else -> append("\\{").append(point.toString(16)).append('}')
            }
        }
    }
}

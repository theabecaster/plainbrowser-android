package com.plainbrowser.core.browsercore

/**
 * Checks a short title that a model wrote before any row shows it. A model is good at cutting a title down and bad at facts, so its answer must only
 * ever be a piece of the title: shorter than the rules' result, one line, and one or two runs of the title's own words in their order, cut cleanly.
 * That turns away an invented word (a brand, "review", a leaked instruction), a reordered phrase ("Fruit fly brain map") and telegraph style that
 * drops the small words ("Ban cars downtown"). Anything else falls back to [TitleShortener].
 */
object ShortTitleGuard {
    private val labels = listOf("Short title:", "Title:", "short title:", "title:")

    /** The answer, cleaned (quotes, a period at the end, a "Title:" label), when it passes every check; null when the rules' result should stand. */
    fun accept(answer: String, original: String, rules: ShortTitle): String? {
        var text = answer.swiftTrimmed()
        if (text.any { it in "\n\u000B\u000C\r\u0085\u2028\u2029" }) return null
        for (label in labels) if (text.beginsWith(label)) text = text.substring(label.length).swiftSpacesTrimmed()
        text = text.trim { it in "\"'“”‘’`*" }
        if (text.endsWith(".") && !original.endsWith(".")) text = text.dropLast(1)
        text = text.swiftSpacesTrimmed()
        val length = text.characterCount()
        // Shorter than what the rules already give, or there is nothing to gain.
        if (length > FixedChoices.shortTitleModelMaximumLength || length >= rules.core.characterCount()) return null

        // The title's own words in order, in at most two runs, with no run broken only by small words and no small word at the end.
        val words = words(text)
        if (words.isEmpty() || words.last() in FixedChoices.shortTitleSmallWords) return null
        val gaps = gaps(words, words(original)) ?: return null
        if (gaps.size >= FixedChoices.shortTitleModelRuns || gaps.any { gap -> gap.all { it in FixedChoices.shortTitleSmallWords } }) return null
        // A number that leads the title is its point ("123 Main St"): the answer keeps it.
        val wanted = words(rules.core)
        wanted.firstOrNull()?.let { if (isSwiftNumber(it.codePointAt(0)) && it !in words) return null }
        // It keeps the title's point: at least one of the rules' longer words.
        val long = wanted.filter { !it.hasFewerCharactersThan(FixedChoices.shortTitleKeyWordLength) }
        if (long.isNotEmpty() && long.none { it in words }) return null
        // The site's name alone says nothing the row's icon doesn't.
        return text.takeUnless { rules.site != null && SiteName.key(it) == SiteName.key(rules.site) }
    }

    /**
     * The fewest runs of [source] that spell [answer] in order, as the words skipped between them (one list for each gap); null when [answer] is not in
     * [source] in order.
     */
    internal fun gaps(answer: List<String>, source: List<String>): List<List<String>>? {
        if (answer.isEmpty()) return null
        // For each word of the source: the gaps of the best way that ends there with the answer's words so far.
        var best = source.map { if (it == answer[0]) emptyList<List<String>>() else null }
        for (word in answer.drop(1)) {
            best = source.indices.map { at ->
                if (source[at] != word) return@map null
                (0 until at).mapNotNull { before ->
                    best[before]?.let { if (before == at - 1) it else it + listOf(source.subList(before + 1, at)) }
                }.minByOrNull { it.size }
            }
        }
        return best.filterNotNull().minByOrNull { it.size }
    }

    private const val BETWEEN_WORDS = "/|–—·•:,;()[]{}\"“”!?"

    /**
     * Words in small letters, without accents and without the punctuation around them; "2nd", "USB-C", "C++" and "C#" stay whole (so "C++" never passes
     * for "C"). A possessive is its word ("Apple's" is "apple").
     */
    internal fun words(text: String): List<String> = text.swiftLowercase().withoutAccents()
        .splitAt { isSwiftWhitespace(it[0]) || it.length == 1 && it[0] in BETWEEN_WORDS }
        .map { it.trim { sign -> sign in ".'’-&*" }.removeSuffix("'s").removeSuffix("’s") }
        .filter { it.isNotEmpty() }
}

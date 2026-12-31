package com.plainbrowser.core.browsercore

/**
 * A page title cut down for a row too narrow for it. The full title stays the truth everywhere else (history, search, share, the screen reader);
 * this is only what a cut row shows.
 *
 * @property core the page's own words, without the site's name: "Swift (programming language)".
 * @property site the site's name as the title spelled it ("Wikipedia", "Amazon"), when the title carried it.
 */
data class ShortTitle(val core: String, val site: String?, val source: Source = Source.Rules) {
    /** Who wrote [core]. */
    enum class Source {
        /** [TitleShortener]'s rules: no model, the same on every phone. */
        Rules,

        /** A model on the phone, checked by [ShortTitleGuard]. */
        Model,
    }

    /** The texts a row tries after the full title, the longest first. Repeats and texts no shorter than [full] are left out. */
    fun candidates(full: String): List<String> {
        val length = full.characterCount()
        val texts = listOfNotNull(site?.takeIf { it.isNotEmpty() }?.let { "$core ${FixedChoices.shortTitleSiteSeparator} $it" }, core)
        return texts.filter { it.characterCount() < length }.distinctBy { it.inOneSpelling() }
    }

    /** It is what a person reads, and the page may be private. */
    override fun toString() = "ShortTitle($source)"
}

/**
 * Shortens page titles by rule, with no model: the site's name and its separators come off the ends, boilerplate goes, and an over-long title keeps
 * its first clause. A model only improves on it where one can run ([ShortTitles]).
 */
object TitleShortener {
    /** What titles put between the page's words and the site's name. */
    private val separators = listOf(" | ", " – ", " — ", " - ", " · ", " • ", " :: ", " : ", " » ", " // ", " / ", " ~ ")

    /** The short title for a page at [url]. */
    fun shorten(title: String, url: String?): ShortTitle {
        val page = url?.let(WebAddress::of)
        val isRoot = page == null || (page.path.isEmpty() || page.path == "/") && page.query.isNullOrEmpty()
        return shorten(title, page?.host, isRoot)
    }

    /**
     * @param isSiteRoot the page is the site's front page, whose title is the site's name and its slogan ("Reddit - Dive into anything"): the name is
     *   the short title.
     */
    fun shorten(title: String, host: String?, isSiteRoot: Boolean = false): ShortTitle {
        val clean = normalized(title)
        val site = SiteName(host)
        val segments = split(clean).toMutableList()
        if (segments.isEmpty()) return ShortTitle(clean, null)
        var siteText: String? = null

        // A label before a colon: the site ("Amazon.com: …"), a person or group on the site ("Tim Cook on X: …", "r/swift on Reddit: …"), or a news
        // label ("Live updates: …").
        val colon = segments[0].indexOf(": ")
        val rest = if (colon < 0) "" else segments[0].substring(colon + 2).swiftSpacesTrimmed()
        if (rest.isNotEmpty()) {
            val head = segments[0].substring(0, colon)
            val who = site.topicBefore(head)
            when {
                site.matches(head) -> {
                    siteText = site.displayName(head)
                    segments[0] = rest
                }
                who != null -> {
                    siteText = site.displayName(head)
                    segments[0] = if (who.beginsWith("r/") || who.beginsWith("u/")) rest else "$who: $rest"
                }
                head.swiftLowercase() in FixedChoices.shortTitleLabels -> segments[0] = rest
            }
        }
        // Site segments at the end, else at the start, as long as page words remain. A title with the site at its end has the page's own words first
        // ("Apple Event - September 9 - Apple Newsroom"), so nothing more comes off its front.
        var isTrailing = false
        while (segments.size > 1 && site.matches(segments.last())) {
            siteText = siteText ?: site.displayName(segments.last())
            segments.removeAt(segments.lastIndex)
            isTrailing = true
        }
        while (!isTrailing && segments.size > 1 && site.matches(segments.first())) {
            siteText = siteText ?: site.displayName(segments.first())
            segments.removeAt(0)
        }
        // Furniture around the page's words, while other words remain.
        for (index in segments.indices.reversed()) if (segments.size > 1 && isFurniture(segments[index], index)) segments.removeAt(index)

        // The page's words: the first piece, with the next when the first is only a name ("Migraine – Symptoms and causes").
        var core = segments[0]
        if (segments.size > 1 && wordCount(core) <= 2 && wordCount(segments[1]) >= 2) core += " ${FixedChoices.shortTitleSiteSeparator} ${segments[1]}"
        site.topicBefore(core)?.let { core = it }
        val dot = core.lastIndexOf(". ")
        if (dot >= 0 && site.matches(core.substring(dot + 2))) core = core.substring(0, dot)
        core = firstClause(withoutFillerParenthesis(core)).trim { it in " :-–—|·•" }.swiftSpacesTrimmed().ifEmpty { clean }
        // A front page, or one titled only "Home": the site's name says it.
        if (siteText != null && (isSiteRoot || isBoilerplate(core))) return ShortTitle(siteText, null)
        // A title that is only the site's name ("YouTube") has no site to add.
        return ShortTitle(core, siteText.takeUnless { site.matches(core) })
    }

    // Steps

    /** One line, single spaces, no marks without a width, no unread count in front ("(3) Inbox"). */
    internal fun normalized(title: String): String {
        val text = title.filterNot { it in "\u200B\u200C\u200D\uFEFF\u200E\u200F" }.splitToWords().joinToString(" ")
        return text.substring(unreadCountEnd(text))
    }

    /** Where the text goes on after "(12) " or "(99+) "; 0 without one. */
    private fun unreadCountEnd(text: String): Int {
        if (!text.startsWith("(")) return 0
        var end = digitsEnd(text, 1)
        if (end == 1) return 0
        if (text.startsWith("+", end)) end++
        return if (text.startsWith(") ", end)) end + 2 else 0
    }

    private fun digitsEnd(text: String, start: Int): Int {
        var at = start
        while (at < text.length && Character.isDigit(text.codePointAt(at))) at += Character.charCount(text.codePointAt(at))
        return at
    }

    /** The title cut at its separators (the separators themselves dropped). */
    private fun split(text: String): List<String> =
        separators.fold(listOf(text)) { parts, separator -> parts.flatMap { it.split(separator) } }.map { it.swiftSpacesTrimmed() }.filter { it.isNotEmpty() }

    /** Words a site puts in its titles that say nothing about the page. */
    private fun isBoilerplate(segment: String): Boolean = segment.swiftLowercase().withoutOuterPunctuation() in FixedChoices.shortTitleBoilerplate

    private fun String.withoutOuterPunctuation(): String {
        var start = 0
        var end = length
        while (start < end && isPunctuation(codePointAt(start))) start += Character.charCount(codePointAt(start))
        while (end > start && isPunctuation(codePointBefore(end))) end -= Character.charCount(codePointBefore(end))
        return substring(start, end)
    }

    private fun isPunctuation(point: Int) = when (Character.getType(point).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION,
        -> true
        else -> false
    }

    /**
     * A piece of a title that is not the page's words: boilerplate, a news label ("Opinion"), a tag in front ("swift - …"; letters only, so "1984 -
     * George Orwell" keeps the book), an author ("by Jane Doe"), an issue or listing number, the name of a repository or a community after the title,
     * a list of keywords, or an address the row already shows.
     */
    private fun isFurniture(segment: String, index: Int): Boolean {
        if (isBoilerplate(segment) || isAddress(segment)) return true
        val lower = segment.swiftLowercase()
        return when {
            lower in FixedChoices.shortTitleLabels || lower.beginsWith("by ") || isIssueNumber(lower) -> true
            index == 0 -> segment.length <= 20 && segment.all { it in 'a'..'z' || it in "-+#." }
            else -> lower.split(' ').any { it == "documentation" || it == "docs" } || isRepositoryOrCommunity(segment) || segment.split(", ").size > 3
        }
    }

    private val issueWords = listOf("issue", "pull request", "discussion", "mls", "item", "no.", "no")

    private fun isIssueNumber(lower: String): Boolean = issueWords.any { word ->
        if (!lower.startsWith(word)) return@any false
        val number = lower.substring(word.length).removePrefix(" ")
        if (!number.startsWith('#')) return@any false
        val start = if (number.startsWith("# ")) 2 else 1
        digitsEnd(number, start) > start
    }

    /** "apple/swift", "r/swift", "r/apple/swift". */
    private fun isRepositoryOrCommunity(segment: String): Boolean {
        val parts = segment.split('/')
        val isNamed = parts.size == 2 || parts.size == 3 && (parts[0] == "r" || parts[0] == "u")
        return isNamed && parts.all { part -> isWord(part) { it == '.'.code || it == '-'.code } }
    }

    /** An email address or a bare host ("abe@gmail.com", "example.com"): the account or site, already shown elsewhere in the row. */
    private fun isAddress(segment: String): Boolean =
        !segment.hasPiece(" ") && !segment.hasPiece("/") && (segment.hasPiece("@") || isBareHost(segment))

    private fun isBareHost(segment: String): Boolean {
        val labels = segment.split('.')
        return labels.size > 1 && isWord(labels[0]) { it == '-'.code } && labels.drop(1).all { label -> label.length >= 2 && label.all { it in 'a'..'z' } }
    }

    /** Letters, marks, digits and "_" (the `\w` of the iPhone's regular expressions), and what [also] takes. Not empty. */
    private inline fun isWord(text: String, also: (Int) -> Boolean): Boolean {
        var at = 0
        while (at < text.length) {
            val point = text.codePointAt(at)
            at += Character.charCount(point)
            val fits = when (Character.getType(point).toByte()) {
                Character.DECIMAL_DIGIT_NUMBER, Character.CONNECTOR_PUNCTUATION, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
                Character.COMBINING_SPACING_MARK,
                -> true
                else -> Character.isAlphabetic(point) || also(point)
            }
            if (!fits) return false
        }
        return text.isNotEmpty()
    }

    /**
     * A parenthesis at the end that only sells ("(Official Music Video)", "(Moist and Delicious!)", "(updated prices 2025)") comes off; one that names
     * the thing ("(programming language)", "(2024)", "(16 GB)") stays.
     */
    private fun withoutFillerParenthesis(text: String): String {
        if (!text.endsWith(")")) return text
        var open = text.lastIndexOf(" (")
        // A bracket with an accent on it is another character.
        while (open >= 0 && !Graphemes.isEnd(text, open + 2)) open = text.lastIndexOf(" (", open - 1)
        if (open < 0) return text
        val inside = text.substring(open + 2, text.length - 1).swiftLowercase()
        val isFiller = inside.hasPiece("!") ||
            inside.splitAt { !isSwiftLetter(it.codePointAt(0)) }.any { it in FixedChoices.shortTitleFillerWords }
        return if (isFiller && open > 0) text.substring(0, open) else text
    }

    private val clauseEnds = listOf(": ", ", ", " with ", " With ", " for ", " For ", "; ")

    /** An over-long title (a store's product line, a headline with a dek) keeps its first clause, when what stays still reads as a name. */
    private fun firstClause(text: String): String {
        if (wordCount(text) <= FixedChoices.shortTitleLongWords) return text
        val best = clauseEnds.mapNotNull { cut ->
            val at = text.indexOf(cut)
            if (at < 0) return@mapNotNull null
            val head = text.substring(0, at)
            // A one-word label before a colon ("Shop: …") is not the name; a repository ("owner/repo: …") is.
            val needed = if (cut != ": ") FixedChoices.shortTitleMinimumWords else if (head.hasPiece("/")) 1 else 2
            at.takeIf { wordCount(head) >= needed }
        }.minOrNull()
        return if (best == null) text else text.substring(0, best).swiftSpacesTrimmed()
    }

    internal fun wordCount(text: String): Int = text.splitToWords().size
}

/** The site's name read from its host, and whether a piece of a title names it. */
internal class SiteName(host: String?) {
    /** "amazon" for www.amazon.com, "bbc" for bbc.co.uk, "nytimes" for nytimes.com. */
    private val name: String?

    /** The registrable domain without dots: "amazoncom". */
    private val domain: String?

    init {
        val labels = host.orEmpty().swiftLowercase().inOneSpelling().split('.').filter { it.isNotEmpty() }.toMutableList()
        if (labels.firstOrNull() in setOf("www", "m", "mobile")) labels.removeAt(0)
        if (labels.size > 1) {
            var tail = labels.removeAt(labels.lastIndex)
            if (labels.size > 1 && labels.last() in secondLevels) tail = labels.removeAt(labels.lastIndex) + tail
            name = labels.last().lettersAndNumbers().ifEmpty { null }
            domain = name?.plus(tail)
        } else {
            name = labels.firstOrNull()
            domain = name
        }
    }

    /**
     * Whether [segment] is the site's name: the name itself ("YouTube", "Amazon.com"), a short phrase that starts or ends with it ("Google Search", "BBC
     * News", "The Verge"), or a name the host abbreviates ("The New York Times" on nytimes.com).
     */
    fun matches(segment: String): Boolean {
        if (name == null) return false
        val key = key(segment)
        if (key.isEmpty()) return false
        if (key == name || key == domain || key == "the$name") return true
        // A one-letter name (x.com) matches only itself.
        val length = name.characterCount()
        if (length <= 1) return false
        val words = segment.splitToWords().map(::key).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > FixedChoices.shortTitleSiteWords) return false
        if (words.first() == name || words.last() == name || words.first() == domain) return true
        if (length >= 4) {
            if (words.size >= 2 && key(words.joinToString("")).beginsWith(name)) return true
            // One word that is the name and then a non-Latin name for it ("Yahoo!天気・災害").
            if (words.size == 1 && key.beginsWith(name)) {
                val next = key.characters().getOrNull(length)
                if (next != null && !(next.length == 1 && (next[0] in 'a'..'z' || next[0] in 'A'..'Z'))) return true
            }
        }
        // An abbreviation: the host's letters run through the words in order, from the first word's first letter (nytimes in "The New York Times", wsj
        // in "The Wall Street Journal").
        val content = if (words.first() == "the") words.drop(1) else words
        if (content.size < 2 || first(content[0]) != first(name)) return false
        // Every word's first letter is in the name in order: an abbreviation uses each word.
        return isInOrder(name, content.joinToString("")) && isInOrder(content.joinToString("", transform = ::first), name)
    }

    /** "Topic on Site" (as Reddit and X write it) or "query at Site" (DuckDuckGo): the topic, or null. */
    fun topicBefore(segment: String): String? {
        for (joiner in joiners) {
            val at = segment.lastIndexOf(joiner)
            if (at < 0 || !matches(segment.substring(at + joiner.length))) continue
            segment.substring(0, at).swiftSpacesTrimmed().ifEmpty { null }?.let { return it }
        }
        return null
    }

    /**
     * The site's name for the row: "Amazon.com" reads "Amazon", "r/swift on Reddit" reads "Reddit", "Wikipedia, la enciclopedia libre" reads
     * "Wikipedia", "Instagram photos and videos" reads "Instagram".
     */
    fun displayName(segment: String): String {
        var text = segment
        for (joiner in joiners) {
            val at = text.lastIndexOf(joiner)
            if (at >= 0 && matches(text.substring(at + joiner.length))) text = text.substring(at + joiner.length)
        }
        text = text.substringBefore(", ")
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.size > 3 && key(words[0]) == name) text = words[0]
        val dot = (maxOf(0, text.length - LONGEST_ENDING) until text.length).firstOrNull { text[it] == '.' && isDomainEnding(text.substring(it + 1)) } ?: return text
        return if (text.substring(0, dot).characterCount() > 3) text.substring(0, dot) else text
    }

    /** "com", "info", "co.uk". */
    private fun isDomainEnding(text: String): Boolean {
        val labels = text.split('.')
        val fits = labels.size == 1 || labels.size == 2 && labels[1].length == 2
        // The iPhone's regular expression takes the long s and the sign for kelvin for letters of the alphabet.
        return fits && labels[0].length in 2..4 && labels.all { label -> label.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\u017F' || it == '\u212A' } }
    }

    companion object {
        private val secondLevels = setOf("co", "com", "org", "net", "ac", "gov", "edu")
        private val joiners = listOf(" on ", " at ")

        /** ".info.uk" */
        private const val LONGEST_ENDING = 8

        fun key(text: String): String = text.swiftLowercase().withoutAccents().lettersAndNumbers()

        private fun first(word: String) = word.firstCharacters(1)

        /** Whether the characters of [needle] stand in [text] in their order, with others between them. */
        private fun isInOrder(needle: String, text: String): Boolean {
            val left = text.characters().iterator()
            return needle.characters().all { wanted ->
                while (left.hasNext()) if (left.next() == wanted) return@all true
                false
            }
        }
    }
}

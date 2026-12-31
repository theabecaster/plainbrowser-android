package com.plainbrowser.core.browsercore

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlin.time.Instant

/**
 * Finds open tabs by what the user types, with the same rules the address bar's history rows use, so a tab and a visited page match the same
 * text: the scheme and `www.` are dropped; text shorter than `FixedChoices.minTitleSearchLength` matches only addresses whose first word
 * starts with it; longer text matches when every typed word, as a run of its words with the last one a prefix, is in the title's words or the
 * address's.
 *
 * Words are cut as SQLite's FTS5 `unicode61` tokenizer cuts them (letters and digits, the rest separates) with case and diacritics folded, so
 * "Café" matches "cafe". Pure and in memory: tabs live in `TabStore`, never in the database (private tabs never touch it).
 */
object OpenTabSearch {
    /** One open tab that may be offered. */
    data class Candidate(
        val id: TabID,
        val url: String,
        val title: String?,
        val lastActiveAt: Instant,
        /** The tab is in another window of the app (its row says so, and a pick brings that window forward). */
        val isInOtherWindow: Boolean = false,
    ) {
        override fun toString() = "Candidate"
    }

    /** How a tab matched, best first. */
    enum class Strength {
        /** The typed text is the tab's whole address. */
        Exact,
        /** The tab's address starts with the typed text. */
        AddressPrefix,
        /** Every typed word is in the title or the address. */
        Words,
    }

    data class Match(val candidate: Candidate, val strength: Strength) {
        override fun toString() = "Match"
    }

    /** Typed text, cut the way the history query cuts it. */
    class Query(typed: String) {
        /** Without control characters, the scheme and `www.`; trimmed. */
        val text: String = cleaned(typed)
        /** Each typed word as its folded words (only words with a letter or digit). */
        internal val phrases: List<List<String>>
        /** Too short for titles: only addresses whose first word starts with it. */
        internal val addressesOnly: Boolean = text.hasFewerCharactersThan(FixedChoices.minTitleSearchLength)
        /** The text as the start of an address, in small letters; null with spaces in it. */
        internal val addressPrefix: String?

        init {
            addressPrefix = if (text.isEmpty() || text.any(::isSwiftWhitespace)) null else text.swiftLowercase().inOneSpelling()
            val all = text.splitToWords().filter(::hasLetterOrNumber).map(::comparable).filter { it.isNotEmpty() }
            // One letter matches only the address's first word (`address : ^ "g"*`).
            phrases = if (addressesOnly) all.take(1) else all
        }

        val isEmpty: Boolean get() = phrases.isEmpty()
    }

    /** A tab's words, folded once and kept while its address and title stay the same ([Index]): a keystroke then only compares words. */
    internal class Folded(
        val url: String,
        val title: String?,
        val titleWords: List<String>,
        val addressWords: List<String>,
        /** The address as history keeps it ([searchableAddress]), in small letters. */
        val address: String,
    ) {
        fun isCurrent(tab: Candidate) = url == tab.url && title == tab.title
    }

    /**
     * The folded words of the tabs seen so far, by tab. Reading it is all a keystroke costs; a tab is folded again only when its address or
     * title changed. Lives on the caller's thread for one search session.
     */
    class Index {
        private val folded = HashMap<TabID, Folded>()

        /** How many times a tab's words were folded: the tests count it. */
        internal var folds = 0
            private set

        /**
         * The tabs in [candidates] that match [query], best first: exact address, then addresses starting with the text, then words; each
         * group by most recently active. At most [limit].
         *
         * [foldsMissing] false (the shell's keystrokes): nothing is folded here. A tab whose title or address changed since it was folded
         * matches by its words as they were, and a tab never folded is left out; the caller folds [stale] off its thread and asks again
         * ([warmed], [adopt]), so a keystroke only ever compares words.
         */
        fun matches(query: Query, candidates: List<Candidate>, limit: Int, foldsMissing: Boolean = true): List<Match> {
            if (query.isEmpty || limit <= 0) return emptyList()
            val found = ArrayList<Match>()
            val seen = HashSet<TabID>(candidates.size * 2)
            for (candidate in candidates) {
                if (!seen.add(candidate.id)) continue
                val tab = (if (foldsMissing) fold(candidate) else folded[candidate.id]) ?: continue
                found += Match(candidate, strength(tab, query) ?: continue)
            }
            // Drop the words of tabs no longer listed, so the index never grows past the tabs.
            if (folded.size > seen.size * 2 + 16) folded.keys.retainAll(seen)
            found.sortWith(bestFirst)
            return if (found.size > limit) ArrayList(found.subList(0, limit)) else found
        }

        /**
         * Takes from [other] (a warm-up) the folded tabs that are current for [current] (the tabs as the store has them now) where this index
         * has none current: whichever of the two folded a tab's present title and address wins.
         */
        fun adopt(other: Index, current: List<Candidate>) {
            for (tab in current) {
                if (folded[tab.id]?.isCurrent(tab) == true) continue
                val theirs = other.folded[tab.id] ?: continue
                if (theirs.isCurrent(tab)) folded[tab.id] = theirs
            }
        }

        /**
         * The tabs in [candidates] whose words are missing or out of date (a new tab, a title that arrived or changed, a new address): what a
         * warm-up folds.
         */
        fun stale(candidates: List<Candidate>): List<Candidate> = candidates.filter { folded[it.id]?.isCurrent(it) != true }

        private fun fold(candidate: Candidate): Folded {
            folded[candidate.id]?.let { if (it.isCurrent(candidate)) return it }
            folds++
            val address = searchableAddress(candidate.url)
            val tab = Folded(candidate.url, candidate.title, comparable(candidate.title.orEmpty()), comparable(address),
                address.swiftLowercase().inOneSpelling())
            folded[candidate.id] = tab
            return tab
        }

        companion object {
            /**
             * An index with [candidates] folded, to be made off the caller's thread ahead of the first keystroke (the field taking focus), so
             * that keystroke only compares words. It touches nothing but what it returns.
             */
            fun warmed(candidates: List<Candidate>): Index = Index().apply { candidates.forEach(::fold) }

            private val bestFirst = Comparator<Match> { a, b ->
                val strength = a.strength.compareTo(b.strength)
                if (strength != 0) return@Comparator strength
                val recency = b.candidate.lastActiveAt.compareTo(a.candidate.lastActiveAt)
                if (recency != 0) recency else byIDText.compare(a.candidate.id, b.candidate.id)
            }
        }
    }

    /** One search, no index kept (tests, the Search Tabs sheet's few keystrokes). */
    fun matches(text: String, candidates: List<Candidate>, limit: Int): List<Match> = Index().matches(Query(text), candidates, limit)

    internal fun strength(tab: Folded, query: Query): Strength? {
        if (query.addressesOnly) {
            // `address : ^ "g"*`: the address's first word starts with it.
            val first = query.phrases.firstOrNull()?.firstOrNull() ?: return null
            if (tab.addressWords.firstOrNull()?.startsWith(first) != true) return null
            return if (query.addressPrefix != null && tab.address.startsWith(query.addressPrefix)) Strength.AddressPrefix else Strength.Words
        }
        for (phrase in query.phrases) {
            if (!contains(phrase, tab.titleWords) && !contains(phrase, tab.addressWords)) return null
        }
        val prefix = query.addressPrefix ?: return Strength.Words
        val typed = prefix.trimEnd('/')
        return when {
            typed.isNotEmpty() && tab.address == typed -> Strength.Exact
            tab.address.startsWith(prefix) -> Strength.AddressPrefix
            else -> Strength.Words
        }
    }

    /** [phrase]'s words in a row in [words], the last one a prefix (an FTS5 prefix phrase). */
    internal fun contains(phrase: List<String>, words: List<String>): Boolean {
        val last = phrase.size - 1
        if (last < 0) return false
        for (start in 0..words.size - phrase.size) {
            var at = 0
            while (at < last && words[start + at] == phrase[at]) at++
            if (at == last && words[start + last].startsWith(phrase[last])) return true
        }
        return false
    }

    /** The words of [text] in one spelling: Swift compares two spellings of a letter as one, Kotlin does not. */
    private fun comparable(text: String): List<String> = words(text).map { it.inOneSpelling() }

    /**
     * Words as FTS5's `unicode61` tokenizer with `remove_diacritics 2` makes them: runs of letters, digits (and private-use characters),
     * case-folded, diacritics removed only from Latin letters ("Café" is "cafe", "Αθήνα" stays "αθήνα", "й" stays "й"), as SQLite does.
     */
    internal fun words(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val words = ArrayList<String>()
        val word = StringBuilder(32)
        // Letters as written, as SQLite reads them: a precomposed Latin letter loses its accent, a separate combining mark is dropped, a
        // precomposed non-Latin letter stays itself.
        var at = 0
        while (at < text.length) {
            val point = text.codePointAt(at)
            at += Character.charCount(point)
            if (point < 0x80) {
                when (val c = point.toChar()) {
                    in 'a'..'z', in '0'..'9' -> word.append(c)
                    in 'A'..'Z' -> word.append(c + 0x20)
                    else -> word.moveTo(words)
                }
                continue
            }
            when (Character.getType(point).toByte()) {
                Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER,
                Character.OTHER_LETTER, Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
                Character.PRIVATE_USE -> {
                    val lower = Character.toString(point).swiftLowercase()
                    word.append(if (isLatin(point)) lower.withoutMarks() else lower)
                }
                // FTS5 drops a combining mark inside a word.
                Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> Unit
                else -> word.moveTo(words)
            }
        }
        word.moveTo(words)
        return words
    }

    private fun StringBuilder.moveTo(words: MutableList<String>) {
        if (isEmpty()) return
        words += toString()
        setLength(0)
    }

    /** Latin letters, whose diacritics `unicode61` removes (Basic Latin through Latin Extended-B, and Latin Extended Additional). */
    private fun isLatin(point: Int) = point < 0x250 || point in 0x1E00..0x1EFF

    internal fun hasLetterOrNumber(text: String) = text.codePoints().anyMatch {
        Character.isAlphabetic(it) || when (Character.getType(it).toByte()) {
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> false
        }
    }

    internal fun cleaned(typed: String): String {
        // Control characters become spaces (as the history query does it); format characters count as control characters on iOS.
        val spaced = buildString(typed.length) {
            typed.codePoints().forEach {
                val type = Character.getType(it).toByte()
                if (type == Character.CONTROL || type == Character.FORMAT) append(' ') else appendCodePoint(it)
            }
        }
        var text = spaced.trim(::isSwiftWhitespace)
        text = if (text.beginsWith("https://")) text.substring(8) else if (text.beginsWith("http://")) text.substring(7) else text
        return if (text.beginsWith("www.")) text.substring(4) else text
    }

    /** Whatever its capitals. An accent on the last character makes it another one. */
    private fun String.beginsWith(prefix: String) = startsWith(prefix, ignoreCase = true) &&
        (length == prefix.length || !extendsCharacter(codePointAt(prefix.length)))

    /** The address as history indexes it: no scheme, no `www.`, no fragment, no trailing slash, percent escapes decoded. */
    fun searchableAddress(url: String): String {
        val slashes = url.indexOf("://")
        var start = if (slashes > 0 && AddressBarSuggestions.isScheme(url, slashes)) slashes + 3 else 0
        if (url.startsWith("www.", start, ignoreCase = true)) start += 4
        var end = url.indexOf('#', start).let { if (it < 0) url.length else it }
        while (end > start && url[end - 1] == '/') end--
        val text = url.substring(start, end)
        return withoutPercentEscapes(text) ?: text
    }

    /** Null when an escape is broken or the bytes are not UTF-8: the text then stays as it is. */
    private fun withoutPercentEscapes(text: String): String? {
        if ('%' !in text) return text
        val bytes = java.io.ByteArrayOutputStream(text.length)
        var at = 0
        while (at < text.length) {
            if (text[at] != '%') {
                val next = text.indexOf('%', at).let { if (it < 0) text.length else it }
                bytes.writeBytes(text.substring(at, next).toByteArray())
                at = next
                continue
            }
            if (at + 2 >= text.length) return null
            val high = hexValue(text[at + 1])
            val low = hexValue(text[at + 2])
            if (high < 0 || low < 0) return null
            bytes.write(high * 16 + low)
            at += 3
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}

/**
 * The address bar's rows with open tabs among them (docs/state-rules.md, "Search field"): the tabs first, nearest the field, then the page
 * rows left after any with a tab's address, then the searches. Tabs take page rows' places, so pages and tabs together stay within
 * `FixedChoices.maxPageSuggestions` and the whole list within `maxAddressBarSuggestions`.
 */
object OpenTabSuggestions {
    data class Merged(val tabs: List<OpenTabSearch.Match>, val rest: List<AddressBarSuggestion>)

    fun merge(
        tabs: List<OpenTabSearch.Match>, suggestions: List<AddressBarSuggestion>, maxPages: Int = FixedChoices.maxPageSuggestions,
        maxTotal: Int = FixedChoices.maxAddressBarSuggestions,
    ): Merged {
        val shownTabs = tabs.take(minOf(maxPages, maxTotal))
        if (shownTabs.isEmpty()) return Merged(emptyList(), suggestions)
        val taken = shownTabs.mapTo(HashSet()) { AddressBarSuggestions.addressKey(it.candidate.url) }
        var pagesLeft = maxPages - shownTabs.size
        val rest = ArrayList<AddressBarSuggestion>()
        for (suggestion in suggestions) {
            if (shownTabs.size + rest.size >= maxTotal) break
            if (suggestion is AddressBarSuggestion.Page) {
                if (pagesLeft <= 0 || AddressBarSuggestions.addressKey(suggestion.url) in taken) continue
                pagesLeft--
            }
            rest += suggestion
        }
        return Merged(shownTabs, rest)
    }
}

package com.plainbrowser.core.messagescore

import java.text.Normalizer

/** One person named in a text: whom, and where the words are, in UTF-16 units, which are Kotlin's own. */
data class MentionRange(val account: ID16, val start: Int, val length: Int) {
    val end: Int get() = start + length
    override fun toString() = "MentionRange"
}

/** The member `mention_ranges` (MS-607). It never makes a body malformed: a range that does not hold is left out, and its words are plain text. */
class MessageMentions(private val characters: GraphemeSegmenter) {
    /** The ranges of a body that hold in its own text. */
    fun ranges(json: JSONValue): List<MentionRange> {
        val items = (json.member(MEMBER) as? JSONValue.Array)?.items ?: return emptyList()
        val text = (json.member("text") as? JSONValue.Text)?.text ?: return emptyList()
        // Of too many none counts, and none in a text that the reader sees changed: the numbers would point at other words.
        if (items.size > MAX_RANGES || MessageText.sanitized(text) != text) return emptyList()
        return valid(items.mapNotNull(::range), text)
    }

    private fun range(item: JSONValue): MentionRange? {
        val account = (item.member("a") as? JSONValue.Text)?.let { ID16.parse(it.text) } ?: return null
        val start = (item.member("s") as? JSONValue.Whole)?.number ?: return null
        val length = (item.member("l") as? JSONValue.Whole)?.number ?: return null
        return if (start <= Int.MAX_VALUE.toULong() && length <= MAX_LENGTH.toULong()) MentionRange(account, start.toInt(), length.toInt()) else null
    }

    /**
     * The ranges that hold in [text]. Each alone: inside of it, 1 to 256 units, whole characters, something to see, no line break and no part of
     * an address with its scheme. Then in their order (start, length, place in the list), without those that overlap one before.
     */
    fun valid(ranges: List<MentionRange>, text: String): List<MentionRange> {
        if (ranges.isEmpty()) return ranges
        val ends = characterEnds(text)
        val links = WebAddresses.explicit(text)
        var link = 0
        val kept = ArrayList<MentionRange>()
        for (r in ranges.sortedWith(compareBy({ it.start }, { it.length }))) {
            // Written so that no sum overflows.
            val holds = r.length in 1..MAX_LENGTH && r.start in 0..text.length - r.length && ends[r.start] && ends[r.end] &&
                text.substring(r.start, r.end).let { words -> isVisible(words) && words.none { it in LINE_BREAKS } }
            if (!holds || r.start < (kept.lastOrNull()?.end ?: 0)) continue
            while (link < links.size && links[link].last < r.start) link++
            if (link == links.size || links[link].first >= r.end) kept += r
        }
        return java.util.List.copyOf(kept)
    }

    /** Whether a character may end at each place of the text, 0 included. */
    private fun characterEnds(text: String) = BooleanArray(text.length + 1).also { ends ->
        ends[0] = true
        var at = 0
        while (at < text.length) {
            at = characters.end(text, at)
            ends[at] = true
        }
    }

    /**
     * What a reader keeps of a message: [supplied] by its sender, and the `@handle` of everyone in [listed] whom an older sender named without a
     * range. The alert and the bubble both read this, so that a mention that alerts is one that shows.
     */
    fun readerRanges(supplied: List<MentionRange>, text: String, listed: List<ID16>, handle: (ID16) -> String?): List<MentionRange> {
        val typed = handleRanges(text, listed.mapNotNull { account -> handle(account)?.let { account to it } }, supplied)
        return valid(supplied + typed, text)
    }

    /** `@handle` as somebody typed it: one range for each person, the first that holds and overlaps none that is [given]. */
    fun handleRanges(text: String, handles: List<Pair<ID16, String>>, given: List<MentionRange> = emptyList()): List<MentionRange> {
        val found = handles.flatMap { (account, handle) ->
            MessageText.places(handle, text).map { MentionRange(account, it.first, it.last + 1 - it.first) }
        }
        val taken = ArrayList<MentionRange>()
        for (r in found.sortedBy { it.start }) {
            if (r.start >= (taken.lastOrNull()?.end ?: 0) && given.none { it.start < r.end && r.start < it.end }) taken += r
        }
        return valid(taken, text).distinctBy { it.account }
    }

    /** Whether one of [ranges], which hold in [text], names the reader in words that are theirs. */
    fun namesReader(ranges: List<MentionRange>, text: String, reader: OwnIdentity): Boolean =
        ranges.any { it.account == reader.account && wordsName(text.substring(it.start, it.end), reader.name, reader.handle) }

    companion object {
        const val MEMBER = "mention_ranges"
        const val MAX_RANGES = MessagesRules.maxGroupMembers
        const val MAX_LENGTH = 256
        private const val LINE_BREAKS = "\n\r\u2028\u2029"

        /** Those of people who were members when the message was sent, and never of its sender. */
        fun ofMembers(ranges: List<MentionRange>, members: Set<ID16>, sender: ID16): List<MentionRange> =
            ranges.filter { it.account != sender && it.account in members }

        /** Whether [words] are the name that a person shows, or `@` and their handle. Nobody is alerted by words that they do not see as theirs. */
        fun wordsName(words: String, name: String?, handle: String?): Boolean {
            val asShown = shownName(name, handle)?.let { sameWords(words, it) } ?: false
            if (asShown) return true
            return !handle.isNullOrEmpty() && (sameWords(words, "@$handle") || sameWords(words, "@${ShownName.bare(handle)}"))
        }

        /** What a mention of a person says: their name, else their handle without the namespace. Null when there is nothing to see. */
        fun shownName(name: String?, handle: String?): String? = oneLine(name) ?: oneLine(handle?.let(ShownName::bare))

        private fun oneLine(name: String?): String? {
            val clean = MessageText.sanitized(name ?: return null)
            return clean.map { if (it in LINE_BREAKS) ' ' else it }.joinToString("").trim(MessageText::isBlank).takeIf(::isVisible)
        }

        private fun sameWords(a: String, b: String): Boolean = CaseFolding.same(nfc(a), nfc(b))
        private fun nfc(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)

        /** Whether anything of it can be seen, not only spaces and marks without a shape. */
        internal fun isVisible(text: String): Boolean = text.codePoints().anyMatch { !isIgnorable(it) && (it > 0xFFFF || !MessageText.isWhiteSpace(it.toChar())) }

        /** Unicode's Default_Ignorable_Code_Point, written out: with its places that are kept free it is the same in all versions here. */
        private fun isIgnorable(s: Int): Boolean = when (s) {
            0x00AD, 0x034F, 0x061C, 0x115F, 0x1160, 0x17B4, 0x17B5, in 0x180B..0x180F, in 0x200B..0x200F, in 0x202A..0x202E, in 0x2060..0x206F, 0x3164,
            in 0xFE00..0xFE0F, 0xFEFF, 0xFFA0, in 0xFFF0..0xFFF8, in 0x1BCA0..0x1BCA3, in 0x1D173..0x1D17A, in 0xE0000..0xE0FFF -> true
            else -> false
        }
    }
}

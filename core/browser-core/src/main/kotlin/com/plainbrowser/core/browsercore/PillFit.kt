package com.plainbrowser.core.browsercore

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

// What the resting address pill shows, and who gives way when the room is short (the fitting half of ShellUI/AddressPill.swift). Nothing here draws: a width
// comes from the one who does.

/** The colour of a piece of the pill's text. */
enum class PillInk {
    /** The site: the part that says whose page this is. */
    Site,
    /** A subdomain, or a lead word. */
    Quiet,
    Placeholder,
    /** The private mark and its word. */
    Private,
}

/** One piece of the pill's text: words, or a sign as high as they are. */
sealed interface PillPiece {
    val ink: PillInk

    data class Words(val text: String, override val ink: PillInk, val isStrong: Boolean = false) : PillPiece {
        override fun toString() = "PillPiece.Words"
    }

    /** [Private][PillLead.Private] is the private mark; the others are the signs of their menu items. */
    data class Sign(val of: PillLead, override val ink: PillInk) : PillPiece
}

data class PillText(val pieces: List<PillPiece>) {
    constructor(text: String, ink: PillInk) : this(listOf(PillPiece.Words(text, ink)))

    /** The words alone; a sign is one [SIGN]. */
    val string: String by lazy(LazyThreadSafetyMode.NONE) { pieces.joinToString("") { if (it is PillPiece.Words) it.text else SIGN } }

    operator fun plus(other: PillText) = PillText(pieces + other.pieces)

    /** The text from [start] on, with "…" before it. The first [keep] characters stay ahead of the cut. */
    internal fun cutAtHead(start: Int, keep: Int): PillText {
        val rest = from(start)
        val ink = rest.pieces.firstOrNull()?.ink ?: PillInk.Site
        return PillText(upTo(keep).pieces + PillPiece.Words("…", ink) + rest.pieces)
    }

    private fun from(start: Int) = slice { at, end -> maxOf(start - at, 0) to end - at }
    internal fun upTo(end: Int) = slice { at, pieceEnd -> 0 to minOf(end, pieceEnd) - at }

    private fun slice(part: (at: Int, end: Int) -> Pair<Int, Int>): PillText {
        var at = 0
        val left = pieces.mapNotNull { piece ->
            val length = if (piece is PillPiece.Words) piece.text.length else 1
            val (from, to) = part(at, at + length)
            at += length
            when {
                from >= to -> null
                piece is PillPiece.Words -> piece.copy(text = piece.text.substring(from, to))
                else -> piece
            }
        }
        return PillText(left)
    }

    companion object {
        /** Stands for a sign in [string]. */
        const val SIGN = "\uFFFC"
    }
}

/** The pill's words in the person's language. */
data class PillWords(
    val placeholder: String,
    val private: String,
    /** "Reader — ", with the lead's word in it. */
    val lead: (PillLead) -> String,
)

/** What the pill is about. A new one is an empty tab. */
data class PillPage(
    /** The page's address; null without a page. */
    val address: String? = null,
    /** What was searched for, on the search engine's page of results. */
    val query: String? = null,
    val isPrivate: Boolean = false,
    val isReader: Boolean = false,
    val isTranslated: Boolean = false,
    val isPostView: Boolean = false,
    val notSecure: Boolean = false,
) {
    /** Never [PillLead.Private]: the private mark and its word stand before the lead. */
    val lead: PillLead? get() = PillLead.resolve(isPrivate = false, isReader, isTranslated, notSecure, isPostView)

    override fun toString() = "PillPage"

    companion object {
        /** On the page of results of [engine], the one that the person searches with, the pill has the words; everywhere else the host. */
        fun of(address: String?, engine: SearchEngine, notSecure: Boolean = false) = PillPage(address, address?.let(engine::queryInResults), notSecure = notSecure)
    }
}

/** The glyphs at the pill's leading end that the page wants, in their order from there. */
data class PillGlyphs(
    val listen: Boolean = false, val comments: Boolean = false, val packages: Boolean = false, val appearance: Boolean = false,
) {
    val count: Int get() = (if (listen) 1 else 0) + (if (comments) 1 else 0) + (if (packages) 1 else 0) + (if (appearance) 1 else 0)
}

/** What gives when the text is too long for its room. */
enum class PillCut {
    /** The host is drawn smaller and then fades at its head: never an ellipsis. */
    HostFades,
    Start,
    Middle,
    /** The placeholder reads from its start. */
    End,
}

/** The resting pill as it is drawn. Lengths in dp from the pill's leading end. */
data class PillFace(
    val text: PillText,
    val glyphs: PillGlyphs,
    /** Reload or Stop has its place. */
    val showsReload: Boolean,
    /** Where the text may stand: between the glyphs and Reload. */
    val roomStart: Double,
    val room: Double,
    /** Where the text starts and how wide it is drawn. It is in the pill's middle, unless a glyph is in the way. */
    val textStart: Double,
    val textWidth: Double,
    val scale: Double,
    /** Its head fades: the text ends where its room does, and what does not fit is out of sight. */
    val fades: Boolean,
    /** How wide what stands before the host is drawn: the private mark, a lead's sign. It stays whole at the room's start, and the host fades behind it. */
    val leadWidth: Double,
    val cut: PillCut,
)

/**
 * Fits the page into a pill (AddressPill.swift: `updateReloadYield`, `leadingYields`, `appearanceShouldYield`, `chooseHostForm`, `fitHostText`, `HostLabel`).
 *
 * The order of who gives way: Reload, the package, Site Comments, Page Appearance; the lead's word for its sign; the subdomain; the word Private; then the site is
 * drawn smaller, and last it fades at its head. A site's name is never cut while anything else can give way, and nothing in a subdomain can make the pill read as
 * another site.
 *
 * @param width of a text at full size, in dp
 */
class PillFit(private val words: PillWords, private val width: (PillText) -> Double) {
    /** Every text that the fit chooses from, for one form of the host. */
    private inner class Texts(page: PillPage, siteAlone: Boolean) {
        val resting: PillText = resting(page, page.lead, siteAlone).let { if (page.isPrivate) marked(it, page.address != null) else it }
        private val short: PillText? = short(page, siteAlone)
        val compact: PillText? = short?.let { if (page.isPrivate) marked(it, onPage = true) else it }

        // A private page's texts without the mark and the word.
        val unmarked: PillText? = if (page.isPrivate && page.address != null) resting(page, page.lead, siteAlone) else null
        val shortUnmarked: PillText? = if (unmarked != null) short else null
        val hostOnly: PillText? = if (unmarked != null && page.lead == PillLead.NotSecure) resting(page, null, siteAlone) else null

        /** While this fits, the host needs no shorter form. */
        val mustFit: PillText = compact ?: resting

        /** The least the pill may say of this form: what the glyphs measure their room against. */
        fun shortest(isCut: Boolean): PillText {
            fun cut(text: PillText, keep: Int = 0) = if (isCut) headCut(text, keep) else text
            return when {
                shortUnmarked != null -> marked(cut(shortUnmarked, SIGN_LENGTH), onPage = false)
                compact != null -> cut(compact, SIGN_LENGTH)
                unmarked != null -> marked(cut(unmarked), onPage = false)
                else -> cut(resting)
            }
        }
    }

    /**
     * @param pillWidth the resting pill's
     * @param reload what the rules want at the trailing end
     * @param isNarrowRow the phone's bar: Page Appearance gives way too, and private pages fit as here
     */
    fun face(page: PillPage, pillWidth: Double, glyphs: PillGlyphs, reload: PillReloadFace, isNarrowRow: Boolean = true): PillFace {
        val parts = hostParts(page)
        val whole = Texts(page, siteAlone = false)
        val alone = if (parts == null || parts.subdomain.isEmpty()) null else Texts(page, siteAlone = true)
        val shortest = alone ?: whole
        val wholeName = lengthOf(shortest.shortest(isCut = false))
        // A glyph gives way before a site's name is cut.
        val keptName = if (parts?.isRegistrable == true) wholeName else lengthOf(shortest.shortest(isCut = true))

        // Counts what the page wants, shown or not: so the answer cannot turn back and forth.
        val showsReload = reload != PillReloadFace.Hidden && wholeName <= pillWidth - leadingRoom(glyphs.count) - RELOAD_ROOM
        val trailing = if (showsReload) RELOAD_ROOM else END
        val shown = yielding(glyphs, isNarrowRow) { count -> keptName <= pillWidth - (GLYPH_INSET + count * GLYPH) - trailing }

        val start = leadingRoom(shown.count)
        val room = pillWidth - start - trailing
        val texts = if (alone != null && lengthOf(whole.mustFit) > room) alone else whole
        val text = fitted(page, parts, texts, room, isNarrowRow)
        // How much of the text's end is the host (AddressPill.swift: `updateHostFade`); null where the whole text cuts itself.
        val hostLength = when {
            parts != null -> if (texts === alone) parts.site.length else parts.subdomain.length + parts.site.length
            page.lead == null -> texts.unmarked?.string?.length
            else -> null
        }
        return line(text, pillWidth, shown, showsReload, start, room, hostLength, page)
    }

    // --- The glyphs ---

    private fun yielding(wanted: PillGlyphs, isNarrowRow: Boolean, fits: (count: Int) -> Boolean): PillGlyphs {
        var left = wanted
        // Page Appearance counts for the others only where it never gives way itself.
        val counted = { if (isNarrowRow) left.copy(appearance = false).count else left.count }
        // Listen never gives way: it is the one way to the voice while it reads.
        if (left.packages && !fits(counted())) left = left.copy(packages = false)
        if (left.comments && !fits(counted())) left = left.copy(comments = false)
        if (isNarrowRow && left.appearance && !fits(left.count)) left = left.copy(appearance = false)
        return left
    }

    private fun leadingRoom(glyphs: Int): Double = if (glyphs == 0) END else GLYPH_INSET + glyphs * GLYPH

    // --- The text ---

    private fun fitted(page: PillPage, parts: HostParts?, texts: Texts, room: Double, isNarrowRow: Boolean): PillText {
        val unmarked = texts.unmarked
        if (unmarked != null && (isNarrowRow || parts?.isRegistrable == true)) return privateText(texts, unmarked, parts, room)
        val compact = texts.compact ?: return texts.resting
        // Where not even the sign and the whole host fit, the sign stays and the host is drawn smaller.
        return if (page.lead == null || lengthOf(texts.resting) <= room) texts.resting else compact
    }

    /** A fit of a private page's text: what is shown, and how much of the host a cut would leave. */
    private class Kept(val text: PillText, val characters: Int, val fits: Boolean)

    private fun privateText(texts: Texts, unmarked: PillText, parts: HostParts?, room: Double): PillText {
        val short = texts.shortUnmarked
        // "Not Secure — " in words only while all of it fits beside the word Private.
        if (short != null) marked(unmarked, onPage = true).let { if (lengthOf(it) <= room) return it }
        val plain = short ?: unmarked
        val keep = if (short != null) SIGN_LENGTH else 0
        val characters = characters(plain.string, keep)
        val least = minOf(FixedChoices.privatePillKeepsHostCharacters, characters)
        // A site's own name is never cut for the word.
        val enough = if (parts?.isRegistrable == true) characters else least
        var kept = kept(plain, keep, withWord = true, room)
        if (!kept.fits || kept.characters < enough) kept = kept(plain, keep, withWord = false, room)
        // So narrow that the host would be cut below ten characters: the sign gives its room to the host, which says where the person is. The page sheet
        // still says Not Secure. A pill that is not private never drops it.
        if (kept.characters < least && keep > 0 && texts.hostOnly != null) {
            val bare = kept(texts.hostOnly, 0, withWord = false, room)
            if (bare.characters > kept.characters) kept = bare
        }
        return kept.text
    }

    private fun kept(plain: PillText, keep: Int, withWord: Boolean, room: Double): Kept {
        val string = plain.string
        val whole = marked(plain, withWord)
        if (lengthOf(whole) <= room) return Kept(whole, characters(string, keep), true)
        val hostLength = string.length - keep
        fun fits(end: Int) = lengthOf(marked(if (end > keep) plain.cutAtHead(end, keep) else plain, withWord)) <= room
        var low = 0
        var high = maxOf(0, hostLength - LEAST_CUT)
        if (high == 0) return Kept(whole, characters(string, keep), false)
        // The smallest cut that fits, by halving: a long search is a few measurements, not one for each character.
        while (low < high) {
            val middle = (low + high) / 2
            if (fits(cutEnd(string, keep, middle))) high = middle else low = middle + 1
        }
        val end = cutEnd(string, keep, low)
        // The text stays whole: its head fades. The cut only decides what gives way.
        return Kept(whole, characters(string, end), fits(end))
    }

    /** Where what is left starts after a cut of [cut]: whole characters only, and the last one stays. */
    private fun cutEnd(string: String, keep: Int, cut: Int): Int {
        if (cut <= 0) return keep
        var start = keep
        while (start < string.length) {
            val end = Graphemes.end(string, start)
            if (end >= keep + cut) return if (end < string.length) end else start
            start = end
        }
        return keep
    }

    private fun characters(string: String, from: Int): Int {
        var at = from
        var count = 0
        while (at < string.length) {
            at = Graphemes.end(string, at)
            count += 1
        }
        return count
    }

    /** [text] cut to its last ten characters behind "…"; whole when that is no shorter. The first [keep] stay ahead of the cut. */
    private fun headCut(text: PillText, keep: Int): PillText {
        val string = text.string
        val starts = ArrayList<Int>()
        var at = keep
        while (at < string.length) {
            starts += at
            at = Graphemes.end(string, at)
        }
        if (starts.size <= FixedChoices.privatePillKeepsHostCharacters) return text
        val start = starts[starts.size - FixedChoices.privatePillKeepsHostCharacters]
        return if (start > keep + 1) text.cutAtHead(start, keep) else text
    }

    /** Behind the private mark, and on a page behind the word too. An empty private tab's screen says Private already. */
    private fun marked(text: PillText, onPage: Boolean): PillText {
        val mark = listOf(PillPiece.Sign(PillLead.Private, PillInk.Private), PillPiece.Words(" ", PillInk.Private))
        val word = if (!onPage) emptyList() else listOf(PillPiece.Words(words.private, PillInk.Private, isStrong = true), PillPiece.Words("  ", PillInk.Private))
        return PillText(mark + word + text.pieces)
    }

    private fun resting(page: PillPage, lead: PillLead?, siteAlone: Boolean): PillText {
        val address = page.address ?: return PillText(words.placeholder, PillInk.Placeholder)
        if (page.query != null && lead == null) return PillText(oneLine(page.query), PillInk.Site)
        val host = HostDisplay.host(address) ?: return PillText(address, PillInk.Site)
        val name = name(HostDisplay.parts(host), siteAlone)
        return if (lead == null) name else PillText(words.lead(lead), PillInk.Quiet) + name
    }

    /** The lead's sign, then the host. */
    private fun short(page: PillPage, siteAlone: Boolean): PillText? {
        val lead = page.lead ?: return null
        val host = page.address?.let(HostDisplay::host) ?: return null
        return PillText(listOf(PillPiece.Sign(lead, PillInk.Quiet), PillPiece.Words(" ", PillInk.Quiet))) + name(HostDisplay.parts(host), siteAlone)
    }

    /** "apple.com.evil.example" reads evil.example: the site is what stands out. */
    private fun name(parts: HostParts, siteAlone: Boolean): PillText {
        val site = PillText(parts.site, PillInk.Site)
        return if (siteAlone || parts.subdomain.isEmpty()) site else PillText(parts.subdomain, PillInk.Quiet) + site
    }

    private fun hostParts(page: PillPage): HostParts? =
        if (page.query != null && page.lead == null) null else page.address?.let(HostDisplay::host)?.let(HostDisplay::parts)

    // --- The line ---

    private fun line(
        text: PillText, pillWidth: Double, glyphs: PillGlyphs, showsReload: Boolean, start: Double, room: Double, hostLength: Int?, page: PillPage,
    ): PillFace {
        val hostFades = hostLength != null
        val natural = width(text)
        var scale = 1.0
        if (hostFades && room > 0 && ceil(natural) > ceil(room) + HALF) {
            // The largest hundredth that fits.
            scale = maxOf(FixedChoices.pillHostMinimumScale, floor(room / natural * 100) / 100)
            while (ceil(natural * scale) > ceil(room) + HALF && scale > FixedChoices.pillHostMinimumScale) {
                scale = maxOf(FixedChoices.pillHostMinimumScale, round((scale - 0.01) * 100) / 100)
            }
        }
        val drawn = ceil(natural * scale)
        val fades = hostFades && drawn > ceil(room) + HALF
        val seen = minOf(drawn, room)
        val middle = (pillWidth - seen) / 2
        val cut = when {
            hostFades -> PillCut.HostFades
            page.address == null -> PillCut.End
            page.isPrivate -> PillCut.Middle
            else -> PillCut.Start
        }
        val at = if (fades) start + room - natural * scale else swiftMax(start, swiftMin(middle, start + room - seen))
        val lead = if (fades && hostLength != null) ceil(width(text.upTo(text.string.length - hostLength)) * scale) else 0.0
        return PillFace(text, glyphs, showsReload, start, room, at, natural * scale, scale, fades, lead, cut)
    }

    private fun lengthOf(text: PillText) = ceil(width(text))

    companion object {
        /** From the pill's end to the text. */
        const val END = 16.0
        /** From the pill's end to a glyph's square, and that square. */
        const val GLYPH_INSET = 2.0
        const val GLYPH = 44.0
        /** Reload's square, its inset and 4 dp before it. */
        const val RELOAD_ROOM = GLYPH + GLYPH_INSET + 4.0
        /** A sign and the space after it. */
        private const val SIGN_LENGTH = 2
        /** A host of so few characters is not cut. */
        private const val LEAST_CUT = 4
        private const val HALF = 0.5

        /** A link can search for words with a line break in them. */
        fun oneLine(query: String): String = query.split(BREAKS).filter { it.isNotEmpty() }.joinToString(" ")
        private val BREAKS = Regex("[\\n\\r\\u000B\\u000C\\u0085\\u2028\\u2029]+")
    }
}

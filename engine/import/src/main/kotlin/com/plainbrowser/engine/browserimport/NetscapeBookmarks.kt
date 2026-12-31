package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ImportRules
import com.plainbrowser.core.browsercore.characters
import com.plainbrowser.core.browsercore.isSwiftSpace
import kotlin.time.Instant

/**
 * The bookmark file that every browser exports (Safari, Chrome, Edge, Firefox): `<DL>` lists in each other with `<DT><H3>` folders and `<DT><A HREF>`
 * links (iOS: BrowserImport/NetscapeBookmarks.swift, answer for answer). A tolerant scanner and no HTML parser: the format is loose, with `<DT>` and
 * `<p>` that never close, and only folders, links and their attributes matter.
 *
 * It reads a made file in one pass, however its tags are broken, and takes no text into memory that is far too long to be a
 * title or an address.
 */
internal class NetscapeBookmarks(private val bytes: Bytes, private val now: Instant, private val kept: Kept, private val limit: Int = FixedChoices.importMaxRecords) {
    data class Link(
        val url: String,
        val title: String?,
        val added: Instant?,
        /** Inside the toolbar's folder: Chrome's Bookmarks Bar, Safari's Favorites, Firefox's Bookmarks Toolbar. */
        val inToolbar: Boolean,
        /** Inside Safari's Reading List. */
        val inReadingList: Boolean,
    )

    private class Folder(val toolbar: Boolean, val readingList: Boolean)

    private enum class Tag { Link, LinkEnd, Title, TitleEnd, List, ListEnd, Item, Other }

    /** Remembers the next place of a sign, so that asking again from any place before it costs nothing. */
    private inner class Next(private val sign: Char) {
        /** From the one place to the other there is none. */
        private var asked = 0
        private var found = 0

        /** The size of the file without one. */
        private fun place(from: Int, to: Int) = bytes.find(sign.code, from, to).let { if (it < 0) to else it }

        fun from(at: Int): Int {
            if (at > found || found < bytes.size && bytes[found] != sign.code) {
                found = place(at, bytes.size)
                asked = at
            } else if (at < asked) {
                // Not again through what was passed before.
                val earlier = place(at, asked)
                if (earlier < asked) found = earlier
                asked = at
            }
            return if (found < bytes.size) found else -1
        }
    }

    private val nextOpen = Next('<')
    private val nextClose = Next('>')

    /** For the ">" behind a quoted one, so that [nextClose] stays at the tag's first. */
    private val nextBehind = Next('>')

    fun links(): List<Link> {
        val links = ArrayList<Link>()
        val folders = ArrayList<Folder>()
        // The folder whose title was read and whose list has not begun.
        var pending: Folder? = null
        var at = 0
        while (links.size < limit) {
            val open = nextOpen.from(at)
            val close = if (open < 0) -1 else tagEnd(open + 1)
            if (close < 0) break
            at = close + 1
            when (tag(open + 1, close)) {
                Tag.Title -> {
                    pending = folder(open + 1, close)
                    at = textEnd(Tag.TitleEnd, at).second
                }
                Tag.List -> {
                    // A made file may open a million of them.
                    kept.add()
                    val parent = folders.lastOrNull() ?: top
                    val own = pending ?: top
                    folders += if (own === top) parent else Folder(parent.toolbar || own.toolbar, parent.readingList || own.readingList)
                    pending = null
                }
                Tag.ListEnd -> if (folders.isNotEmpty()) {
                    folders.removeAt(folders.lastIndex)
                    kept.forget()
                }
                Tag.Link -> {
                    val (textEnd, next) = textEnd(Tag.LinkEnd, at)
                    link(open + 1, close, at, textEnd, folders.lastOrNull() ?: top)?.let {
                        kept.add(it.url, it.title)
                        links += it
                    }
                    at = next
                }
                Tag.LinkEnd, Tag.TitleEnd, Tag.Item, Tag.Other -> {}
            }
        }
        // The lists that never closed.
        repeat(folders.size) { kept.forget() }
        return links
    }

    private fun folder(start: Int, end: Int): Folder {
        var toolbar = false
        // By the attribute's name: the last value of one counts.
        val readingList = HashSet<String>()
        val before = kept.now()
        eachAttribute(start, end) { name, value ->
            if (name.isName("personal_toolbar_folder")) toolbar = value.decoded(8 * 6)?.lowercase() == "true"
            val names = value.decoded(READING_LIST.length * 12) == READING_LIST
            if (!names) readingList -= name.lowercase() else name.lowercase().let { if (readingList.add(it)) kept.add(it) }
        }
        kept.back(before)
        return Folder(toolbar, readingList.isNotEmpty())
    }

    private fun link(start: Int, end: Int, textStart: Int, textEnd: Int, folder: Folder): Link? {
        var address: Piece? = null
        var date: Piece? = null
        eachAttribute(start, end) { name, value ->
            if (name.isName("href")) address = value else if (name.isName("add_date")) date = value
        }
        val url = address?.decoded(LONGEST_ADDRESS)?.let(ImportRules::page) ?: return null
        val added = date?.decoded(LONGEST_NUMBER)?.let(::swiftDouble)?.let { ImportRules.seconds(it, now) }
        val title = title(textStart, textEnd)
        return Link(url, title, added, folder.toolbar, folder.readingList)
    }

    private fun title(start: Int, end: Int): String? {
        if (end - start <= Title.LONGEST) return ImportRules.title(bytes.text(start, end))
        val title = Title(hasTags = true)
        bytes.eachPiece(start, end) { title.add(it) }
        return title.text()
    }

    // Scanning

    private fun isSpace(byte: Int) = byte == 0x20 || byte in 0x09..0x0D

    /**
     * The ">" of the tag that begins at [start], behind its "<". One in a quoted value (`TITLE="a > b"`) is passed over; a quote opens a value only
     * behind a "=". A value whose quote does not close before the next "<" falls back to the first ">", so that a broken tag never takes the next
     * bookmark with it. -1 without one.
     */
    private fun tagEnd(start: Int): Int {
        val first = nextClose.from(start)
        if (first < 0) return -1
        var at = start
        var close = first
        // A made file can have tags that each reach through all the others and end nowhere.
        var values = 0
        while (close >= 0 && values <= MOST_VALUES) {
            val equals = bytes.find('='.code, at, close)
            if (equals < 0) return close
            var value = equals + 1
            while (value < bytes.size && isSpace(bytes[value])) value++
            if (value >= bytes.size) return first
            val quote = bytes[value]
            if (quote == '"'.code || quote == '\''.code) {
                val next = nextOpen.from(value + 1)
                val closing = bytes.find(quote, value + 1, if (next < 0) bytes.size else next)
                if (closing < 0) return first
                at = closing + 1
                values++
            } else {
                at = value
            }
            if (close < at) close = nextBehind.from(at)
        }
        return first
    }

    private fun tag(start: Int, end: Int): Tag {
        var stop = start
        while (stop < end && stop - start < 4 && !bytes[stop].let { it == 0x20 || it == 0x09 || it == 0x0A || it == 0x0D }) stop++
        return when (String(CharArray(stop - start) { bytes[start + it].toChar() }).lowercase()) {
            "a" -> Tag.Link
            "/a" -> Tag.LinkEnd
            "h3" -> Tag.Title
            "/h3" -> Tag.TitleEnd
            "dl" -> Tag.List
            "/dl" -> Tag.ListEnd
            "dt" -> Tag.Item
            else -> Tag.Other
        }
    }

    /** Where the text ends that begins at [start], at [closing] or at a tag that ends it too, and where to go on. */
    private fun textEnd(closing: Tag, start: Int): Pair<Int, Int> {
        var at = start
        while (true) {
            val open = nextOpen.from(at)
            val close = if (open < 0) -1 else tagEnd(open + 1)
            if (close < 0) return bytes.size to bytes.size
            val found = tag(open + 1, close)
            if (found == closing) return open to close + 1
            if (found == Tag.Item || found == Tag.List || found == Tag.ListEnd) return open to open
            at = close + 1
        }
    }

    // Attributes

    /** A name or value: a place in the file, or text where the tag had to be read as text. */
    private inner class Piece(private val start: Int, private val end: Int, private val text: String? = null) {
        fun isName(name: String): Boolean = if (text != null) text.lowercase() == name else end - start == name.length && lowercase() == name

        fun lowercase(): String = (text ?: bytes.text(start, minOf(end, start + LONGEST_NAME))).lowercase()

        /** Null for one of more than [longest] bytes. */
        fun decoded(longest: Int): String? = when {
            text != null -> if (text.length <= longest) ImportRules.decodeEntities(text) else null
            end - start <= longest -> ImportRules.decodeEntities(bytes.text(start, end))
            else -> null
        }
    }

    /**
     * The attributes of the tag, as places in the file, so that a picture of many kilobytes in one is passed over unread. From the first letter outside a
     * value that is no ASCII, the rest of the tag is read as text, where white space of every kind counts.
     */
    private fun eachAttribute(start: Int, end: Int, use: (Piece, Piece) -> Unit) {
        var at = start
        while (at < end && !isSpace(bytes[at])) {
            if (bytes[at] >= 0x80) return eachAttributeOfText(start, end, skipsName = true, use)
            at++
        }
        while (at < end) {
            val from = at
            /** Goes on while [goes]. False: a letter that is no ASCII came first. */
            fun pass(goes: (Int) -> Boolean): Boolean {
                while (at < end) {
                    val byte = bytes[at]
                    if (byte >= 0x80) return false
                    if (!goes(byte)) break
                    at++
                }
                return true
            }
            fun rest() = eachAttributeOfText(from, end, skipsName = false, use)

            if (!pass(::isSpace)) return rest()
            if (at >= end) return
            val name = at
            if (!pass { !isSpace(it) && it != '='.code && it != '>'.code && it != '/'.code }) return rest()
            val nameEnd = at
            if (nameEnd == name) {
                at++
                continue
            }
            if (!pass(::isSpace)) return rest()
            var value = at
            var valueEnd = at
            if (at < end && bytes[at] == '='.code) {
                at++
                if (!pass(::isSpace)) return rest()
                val quote = if (at < end) bytes[at] else -1
                if (quote == '"'.code || quote == '\''.code) {
                    value = at + 1
                    valueEnd = bytes.find(quote, value, end).let { if (it < 0) end else it }
                    at = minOf(end, valueEnd + 1)
                } else {
                    value = at
                    if (!pass { !isSpace(it) }) return rest()
                    valueEnd = at
                }
            }
            use(Piece(name, nameEnd), Piece(value, valueEnd))
        }
    }

    private fun eachAttributeOfText(start: Int, end: Int, skipsName: Boolean, use: (Piece, Piece) -> Unit) {
        val text = bytes.text(start, minOf(end, start + LONGEST_TAG))
        val signs = text.characters()
        fun isSpace(sign: String) = sign.isSwiftSpace()
        var at = if (skipsName) signs.indexOfFirst(::isSpace).let { if (it < 0) return else it } else 0
        fun take(goes: (String) -> Boolean): String {
            val from = at
            while (at < signs.size && goes(signs[at])) at++
            return signs.subList(from, at).joinToString("")
        }
        while (true) {
            val _ = take(::isSpace)
            if (at >= signs.size) return
            val name = take { !isSpace(it) && it != "=" && it != ">" && it != "/" }
            if (name.isEmpty()) {
                at++
                continue
            }
            val _ = take(::isSpace)
            var value = ""
            if (at < signs.size && signs[at] == "=") {
                at++
                val _ = take(::isSpace)
                val quote = signs.getOrNull(at)
                if (quote == "\"" || quote == "'") {
                    at++
                    value = take { it != quote }
                    if (at < signs.size) at++
                } else {
                    value = take { !isSpace(it) }
                }
            }
            use(Piece(0, 0, name), Piece(0, 0, value))
        }
    }

    companion object {
        private val top = Folder(toolbar = false, readingList = false)
        private const val READING_LIST = "com.apple.ReadingList"

        // Bytes of the file. Far above what can still give an address of `importMaxURLLength`, every sign written as an entity.
        private const val LONGEST_ADDRESS = 128 * 1024
        private const val LONGEST_TAG = 256 * 1024
        private const val LONGEST_NUMBER = 512
        private const val LONGEST_NAME = 512

        /** Quoted values in one tag. Browsers write fewer than ten. */
        private const val MOST_VALUES = 100

        /** Whether it looks like a bookmark file: by its first line, or by a list with links in the first 4 KB. */
        fun matches(bytes: Bytes): Boolean {
            val head = bytes.text(0, minOf(bytes.size, 4096)).lowercase()
            return "netscape-bookmark-file" in head || ("<dl" in head && "<a " in head)
        }

        /** Swift's `Double(text)`: no space around it, no sign for the kind behind it. Infinity and what is no number are null, for no date is one. */
        fun swiftDouble(text: String): Double? = when {
            decimal.matches(text) -> text.toDouble()
            hexadecimal.matches(text) -> (if (text.contains('p', ignoreCase = true)) text else "${text}p0").toDouble()
            else -> null
        }

        private val decimal = Regex("""[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")
        private val hexadecimal = Regex("""[+-]?0x([0-9a-fA-F]+\.?[0-9a-fA-F]*|\.[0-9a-fA-F]+)([pP][+-]?\d+)?""")
    }
}

package com.plainbrowser.engine.web

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.text.BreakIterator

/** The name under which a file is saved. What a server or a page calls it is hostile until it went through [safe]. */
object DownloadNames {
    /**
     * @param disposition the header `Content-Disposition`
     * @param wanted the page's own word, of a link's `download`
     * @param extension that of a type, without its dot
     */
    fun of(disposition: String?, wanted: String?, address: String, type: String?, extension: (String) -> String?): String {
        val name = safe(named(disposition) ?: wanted ?: last(address))
        if (endingOf(name).isNotEmpty()) return name
        val kind = type?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it != "application/octet-stream" }?.let(extension) ?: return name
        return cut(name, ".$kind") + ".$kind"
    }

    fun isAttachment(disposition: String?) = disposition?.trim()?.let { it.equals(ATTACHMENT, ignoreCase = true) || it.startsWith("$ATTACHMENT;", ignoreCase = true) || it.startsWith("$ATTACHMENT ", ignoreCase = true) } == true

    /** ".pdf" of "a.pdf". Empty for what only looks like one: "Mr. Smith", "Report 2026.12". */
    private fun endingOf(name: String): String =
        name.substring(name.lastIndexOf('.').coerceAtLeast(0)).takeIf { it.length in 2..LONGEST_EXTENSION + 1 && it[0] == '.' && it.none(Char::isWhitespace) && it.any(Char::isLetter) }.orEmpty()

    /** One name without a folder, with no control characters, no dots or spaces around it, and at most 200 bytes, cut between letters. Its ending stays. */
    fun safe(name: String): String {
        val cleaned = buildString {
            shortened(name).codePoints().forEach {
                if (it == '/'.code || it == '\\'.code || it == ':'.code || Character.getType(it) in HIDDEN) append('_') else appendCodePoint(it)
            }
        }.trim(::isEdge)
        if (cleaned.isEmpty()) return "download"
        if (cleaned.toByteArray().size <= LONGEST) return cleaned
        return endingOf(cleaned).let { cut(cleaned, it) + it }
    }

    /** The front of [name] that has room before [ending]. */
    private fun cut(name: String, ending: String): String {
        val room = LONGEST - ending.toByteArray().size
        if (name.toByteArray().size <= room) return name
        val letters = BreakIterator.getCharacterInstance().apply { setText(name) }
        var end = 0
        while (true) {
            val next = letters.next()
            if (next == BreakIterator.DONE || name.substring(0, next).toByteArray().size > room) break
            end = next
        }
        return name.substring(0, end).trimEnd(::isEdge).ifEmpty { "download" }
    }

    private fun isEdge(char: Char) = char == '.' || char.isWhitespace() || char == '\u00A0'

    /** The page chooses how long a name is, and this runs on the main thread. */
    private fun shortened(name: String) = if (name.length <= LONGEST_HEADER) name else name.take(LONGEST_HEADER / 2) + name.takeLast(LONGEST_HEADER / 2)

    /** RFC 6266: `filename*` is the better one of the two. */
    fun named(disposition: String?): String? {
        val values = HashMap<String, String>()
        for (part in PART.findAll(disposition?.take(LONGEST_HEADER)?.substringAfter(';', "") ?: return null)) {
            val (key, quoted, plain) = part.destructured
            val value = if (part.groups[2] != null) quoted.replace(ESCAPED, "$1") else plain.trim()
            val _ = values.putIfAbsent(key.lowercase(), value)
        }
        val extended = values["filename*"]?.split('\'', limit = 3)?.takeIf { it.size == 3 }?.let { (charset, _, text) ->
            when (charset.lowercase()) {
                "utf-8" -> unescaped(text, strictly = true)
                "iso-8859-1" -> bytes(text)?.toString(Charsets.ISO_8859_1)
                else -> null
            }
        }
        // Many servers write the plain one with percents too.
        return extended?.takeIf { it.isNotBlank() } ?: values["filename"]?.let { unescaped(it) }?.takeIf { it.isNotBlank() }
    }

    /** Nothing of the address is copied before its last part is cut to a length. */
    private fun last(address: String): String {
        if (!address.startsWith("http", ignoreCase = true)) return ""
        var end = address.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) address.length else it }
        val path = address.indexOf('/', address.indexOf("://") + 3)
        while (end > 0 && address[end - 1] == '/') end--
        if (path !in 0..<end) return ""
        val start = address.lastIndexOf('/', end - 1) + 1
        val half = LONGEST_HEADER / 2
        return unescaped(if (end - start <= LONGEST_HEADER) address.substring(start, end) else address.substring(start, start + half) + address.substring(end - half, end)).orEmpty()
    }

    /** @return the text itself when its percents are no UTF-8; null if [strictly] */
    private fun unescaped(text: String, strictly: Boolean = false): String? = try {
        bytes(text)?.let { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(it)).toString() } ?: text.takeUnless { strictly }
    } catch (_: CharacterCodingException) { text.takeUnless { strictly } }

    /** Null when a percent stands there without its two digits. */
    private fun bytes(text: String): ByteArray? {
        val out = ByteArrayOutputStream()
        var at = 0
        while (at < text.length) {
            if (text[at] == '%') {
                if (at + 2 >= text.length) return null
                val high = Character.digit(text[at + 1], 16)
                val low = Character.digit(text[at + 2], 16)
                if (high < 0 || low < 0) return null
                out.write(high * 16 + low)
                at += 3
            } else {
                val end = text.indexOf('%', at).let { if (it < 0) text.length else it }
                out.writeBytes(text.substring(at, end).toByteArray())
                at = end
            }
        }
        return out.toByteArray()
    }

    private const val ATTACHMENT = "attachment"
    private const val LONGEST = 200
    private const val LONGEST_HEADER = 4096
    private const val LONGEST_EXTENSION = 10
    /** Controls, and marks that are not seen and may turn the rest of a name around: "gpj.exe" read as "exe.jpg". */
    private val HIDDEN = setOf(Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(), Character.SURROGATE.toInt())
    private val PART = Regex("""([^\s;=]+)\s*=\s*(?:"((?:[^"\\]++|\\.)*+)"|([^;]*))""")
    private val ESCAPED = Regex("""\\(.)""")
}

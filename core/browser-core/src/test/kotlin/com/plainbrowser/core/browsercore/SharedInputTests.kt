package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SharedInputTests {
    private val a = "https://example.com/a"
    private val b = "https://example.org/"

    private fun said(input: SharedInput): String = when (input) {
        SharedInput.Nothing -> "nothing"
        is SharedInput.Link -> "link ${input.url}" + input.title?.let { ", $it" }.orEmpty()
        is SharedInput.Links -> "links ${input.urls.joinToString(" ")}"
        is SharedInput.Text -> "text ${input.text}"
    }

    private fun read(text: String?, title: String? = null) = said(SharedInput.of(title, text))

    /** The iPhone's own answers, for each of its cases that an Intent can bring: one title and one text. An address there is a text here. */
    @Test fun whatTheIPhoneMakesOfIt() {
        var compared = 0
        for (case in contractFile("messages", "share-input.json").list("cases")) {
            val item = case.list("items").singleOrNull() ?: continue
            val part = item.list("parts").singleOrNull() ?: continue
            val url = part["url"] as String?
            // A link that is none of the web's comes to Android as a text.
            if (url != null && !url.startsWith("http")) continue
            // The iPhone takes an item's title for a link that came as a link only.
            val title = if (url != null) (item["title"] ?: item["text"]) as String? else null
            val answer = fields(case.getValue("is"))
            val theirs = when {
                answer["url"] != null -> "link ${answer["url"]}" + answer["title"]?.let { ", $it" }.orEmpty()
                answer.on("empty") -> "nothing"
                else -> "text ${answer["text"]}"
            }
            val ours = read(url ?: part["text"] as String, title)
            // The one difference: words with one address are that link here.
            if (case["name"] == "a text with a link in it") assertEquals("text see https://example.com/a?b=c" to "link https://example.com/a?b=c", theirs to ours) else assertEquals(theirs, ours, "${case["name"]}")
            compared++
        }
        assertEquals(23, compared)
    }

    @Test fun nothing() {
        assertEquals("nothing", read(null, "A title alone"))
        assertEquals("nothing", read("", "A title alone"))
    }

    @Test fun oneAddress() {
        assertEquals("link $a, The page", read("$a\n", "The page"))
        // As Firefox shares one bookmark.
        assertEquals("link $a", read("1. $a"))
        assertEquals("link $a", read("1. $a\n2. place:sort=8\n3. javascript:alert(1)\n"))
        assertEquals("link $a", read("$a\n$a"), "one address twice is one")
        assertEquals("link https://b%C3%BCcher.example/%20", read("https://b%C3%BCcher.example/%20"), "kept letter for letter")
    }

    @Test fun oneAddressAmongWordsIsTheLink() {
        for (text in listOf("Look: $a", "The page\n$a", "$a\nThe page", "1.$a", "Nr 1. $a", "See $a.", "($a)", "\u201C$a\u201D!", "<$a>", "$a or $a, the same", "http is no address, $a is", "https:///x $a")) {
            assertEquals("link $a", read(text), text)
        }
        assertEquals("link $a, The page", read("Look at $a", "The page"))
        assertEquals("link https://example.com/a_(b)", read("(see https://example.com/a_(b))"), "a bracket of its own")
        assertEquals("link https://example.com/?u=https://example.org/", read("see https://example.com/?u=https://example.org/"), "an address in an address")
    }

    @Test fun otherWordsAreAText() {
        for (text in listOf("$a and $b", "example.com", "HTTPS://EXAMPLE.COM/ in capitals", "http https:// https:///a", "ftp://example.com/ and mailto:a@b.c")) assertEquals("text $text", read(text))
        assertEquals("text See $b\n$a", read("See $b\n$a"), "two, and one of them among words")
        assertEquals("text . $a\n$b", read(". $a\n$b"), "a point without a number begins no entry of a list")
    }

    @Test fun aList() {
        assertEquals("links $a $b", read("1. $a\n2. $b"))
        assertEquals("links $b $a", read("$b\r\n\r\n   $a  \r\n"), "in its own order")
        assertEquals("links $a $b", read("My pages\n$a\n$b\n$a\nftp://example.com/\nhttps:///nowhere"))
        assertEquals("links https://example.com $b", read("https://example.com\nhttps://example.com/\n$b"), "an empty path is /")
        val many = List(500) { "https://example.com/$it" }
        assertEquals(many, (SharedInput.of(null, many.withIndex().joinToString("\n") { "${it.index + 1}. ${it.value}" }) as SharedInput.Links).urls)
    }

    /** An entry beyond the import's own limit is no entry. */
    @Test fun anEntryThatIsTooLong() {
        val long = "https://example.com/" + "a".repeat(FixedChoices.importMaxURLLength)
        assertEquals("links $a $b", read("$a\n$long\n$b"))
    }

    @Test fun signsThatNobodySees() {
        assertEquals("link $a", read("\u200B$a\u200B"))
        // Within an address they are written out, so that none is hidden.
        assertEquals("link https://example.com/%E2%80%AEa", read("https://example.com/\u202Ea"))
        // A host with such a sign is none.
        assertEquals("text https://exa\u202Emple.com/", read("https://exa\u202Emple.com/"))
    }

    @Test fun whatTheCardSaysOfALink() {
        fun shown(url: String) = (SharedInput.of(null, url) as SharedInput.Link).let { it.host to it.path }
        assertEquals("example.com" to "/a", shown("https://www.example.com/a?b#c"))
        assertEquals("example.com" to null, shown("https://user:secret@example.com/"))
        assertEquals("xn--bcher-kva.example" to "/%E2%80%AEa", shown("https://b\u00FCcher.example/\u202Ea"))
        assertEquals("https:///a" to "/a", shown("https:///a"))
    }

    /** As much as Android hands over at once, and more, takes one pass. */
    @Test fun aVeryLongText() {
        assertEquals(3000, (SharedInput.of(null, "a".repeat(4_000_000)) as SharedInput.Text).text.length)
        val smile = "\uD83D\uDE00"
        assertEquals(smile.repeat(3000), (SharedInput.of(null, smile.repeat(4000)) as SharedInput.Text).text, "no sign is cut in two")
        assertEquals(3000, (SharedInput.of(null, "9".repeat(4_000_000)) as SharedInput.Text).text.length)
        assertEquals(3000, (SharedInput.of(null, "1. \n".repeat(1_000_000)) as SharedInput.Text).text.length)
        assertEquals(3000, (SharedInput.of(null, "http ".repeat(1_000_000)) as SharedInput.Text).text.length)
        for (word in listOf("http://", "https://a", ")", "https://a.b/)")) assertTrue(SharedInput.of(null, "x " + word.repeat(500_000)) !is SharedInput.Nothing, word)
        assertEquals(300, (SharedInput.of(null, a + "b".repeat(1_000_000)) as SharedInput.Link).path?.length)
        assertEquals(a, (SharedInput.of(null, "word ".repeat(1_000_000) + a) as SharedInput.Link).url)
        assertEquals(300, (SharedInput.of("a".repeat(4_000_000), a) as SharedInput.Link).title!!.length)
    }
}

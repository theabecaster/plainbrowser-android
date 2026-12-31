package com.plainbrowser.core.shared

import java.io.File
import java.time.Duration
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTimeout
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Links as another app may send them. No iPhone twin: there the system's `URL` is between the link and Plain. */
class HostileLinkTests {
    private val links = plainLink()
    private val chat = "00000000-0000-4000-8000-000000000113"
    private val message = "00000000-0000-4000-8000-000000009005"

    private fun assertRefused(vararg given: String) {
        for (link in given) assertNull(links.command(link)?.inFull(), link)
    }

    private fun assertOpens(page: String, link: String) = assertEquals("open <$page> System", links.command(link).inFull(), link)

    private fun assertWebPage(page: String, link: String) = assertEquals("open <$page> OtherApp", links.command(link).inFull(), link)

    /**
     * `plain-link-answers.json`: what the pinned `PlainLink` answered on a Mac for links made of good and damaged pieces. With LINK_PROOF set to a
     * folder every `answers*.json` in it is compared as well.
     */
    @Test fun everyRecordedLinkIsReadAsOnTheIPhone() {
        val texts = listOf(checkNotNull(javaClass.getResource("/plain-link-answers.json")).readText()) +
            System.getenv("LINK_PROOF")?.let { folder -> File(folder).listFiles { file -> file.name.startsWith("answers") }!!.map { it.readText() } }.orEmpty()
        var count = 0
        for (text in texts) {
            val file = StrictJson(text).read() as Map<*, *>
            assertEquals(setOf("_note", "hosts", "read", "written"), file.keys)
            val hosts = file["hosts"] as Map<*, *>
            val links = plainLink(hostNames = HostNames { host -> check(host in hosts) { "no answer for the host $host" }; hosts[host] as String? })
            val wrong = ArrayList<String>()
            for (case in file["read"] as List<*>) {
                val (link, answer) = case as List<*>
                val mine = links.command(link as String)
                if (mine != command(answer)) wrong += "$link\n  iPhone ${command(answer).inFull()}\n  here   ${mine.inFull()}"
                count++
            }
            for (case in file["written"] as List<*>) {
                val (words, link) = case as List<*>
                val mine = links.link(PlainCommand.Search(words as String))
                if (mine != link) wrong += "$words\n  iPhone $link\n  here   $mine"
                count++
            }
            assertEquals("", wrong.take(20).joinToString("\n"), "${wrong.size} differ")
        }
        assertTrue(count > 1500, "$count")
        println("COST links.recorded files=${texts.size} cases=$count")
    }

    private fun command(answer: Any?): PlainCommand? {
        val parts = (answer ?: return null) as List<*>
        fun text(at: Int) = parts[at] as String
        return when (text(0)) {
            "focusSearch" -> PlainCommand.FocusSearch
            "search" -> PlainCommand.Search(text(1))
            "open" -> PlainCommand.Open(text(1), if (text(2) == "otherApp") LinkOrigin.OtherApp else LinkOrigin.System.also { check(text(2) == "system") })
            "newTab" -> PlainCommand.NewTab
            "newPrivateTab" -> PlainCommand.NewPrivateTab
            "showTabs" -> PlainCommand.ShowTabs
            "openChat" -> PlainCommand.OpenChat(text(1), parts[2] as String?, parts[3] as String?)
            "openMessages" -> PlainCommand.OpenMessages
            else -> error("an unknown command: ${text(0)}")
        }
    }

    @Test fun theSchemeIsTheBuilds() {
        assertEquals("plainbrowser", plainLink(null).scheme)
        assertEquals("plainbrowser.dev", plainLink("plainbrowser.dev").scheme)
        assertEquals("plainbrowser.dev", plainLink("PlainBrowser.Dev").scheme)
        for (other in listOf("", "https", "plain-row", "xplainbrowser")) assertEquals("plainbrowser", plainLink(other).scheme)
        val dev = plainLink("plainbrowser.dev")
        assertEquals("plainbrowser.dev://tabs", dev.link(PlainCommand.ShowTabs))
        assertEquals(PlainCommand.ShowTabs, dev.command("plainbrowser.dev://tabs"))
        assertNull(dev.command("plainbrowser://tabs"))
        assertRefused("plainbrowser.dev://tabs")
    }

    /** Only a debug build lets a test say that another app asked. */
    @Test fun theMarkOfTheTestsCountsInADebugBuildOnly() {
        val link = "plainbrowser://open?url=https://example.com&from=app"
        assertOpens("https://example.com", link)
        assertEquals("open <https://example.com> OtherApp", plainLink(isDebugBuild = true).command(link).inFull())
        assertEquals("open <https://example.com> System", plainLink(isDebugBuild = true).command(link + "s").inFull())
    }

    /** The link that Plain's server writes on a comment's page, and the same with a `#` that ends the address. */
    @Test fun aCommentsLinkKeepsItsFragmentOnlyWhenEncoded() {
        val comment = "0b8f6a52-3c1e-4d7a-9a55-1f2e3d4c5b6a"
        assertOpens("https://plainbrowser.com/c#example.com/$comment", "plainbrowser://open?url=https%3A%2F%2Fplainbrowser.com%2Fc%23example.com%2F$comment")
        assertOpens("https://plainbrowser.com/c", "plainbrowser://open?url=https://plainbrowser.com/c#example.com/$comment")
    }

    @Test fun onlyAWholeWebAddressOpens() {
        assertRefused(
            "", " ", ":", "://", "https", "https:", "https:/", "https://", "https:///x", "https:example.com", "https:/example.com", "//example.com", "example.com", " https://example.com", "ht tp://example.com",
            "1https://example.com", "https://?q", "https://#f", "https://@/", "https://user@", "https://:80", "https://[]/", "https://[::1", "https://::1/", "https://[::1]x/", "https://a:b:80/", "https://a:80x/", "https://a:+80/",
            "https://a b/", "https://a\\b/", "https://a%/", "https://a%zz/", "https://%FF/", "https://a\u0000b/", "https://a<b/", "https://a.example/\uD83D", "https://a.example/\uDE00",
            "file:///etc/hosts", "content://com.example/1", "intent://example.com#Intent;scheme=https;end", "data:text/html,x", "about:blank", "blob:https://example.com/1", "view-source:https://example.com",
            "plainbrowser://open?url=intent%3A%2F%2Fexample.com%23Intent%3Bend", "plainbrowser://open?url=plainbrowser%3A%2F%2Ftabs", "plainbrowser://open?url=%20https%3A%2F%2Fexample.com", "plainbrowser://open?url=example.com",
            "plainbrowser://open?url=", "plainbrowser://open?url", "plainbrowser://open?url=%FF", "plainbrowser://open?url=content%3A%2F%2Fx%2F1", "plainbrowser://open?URL=https://example.com",
        )
        assertWebPage("https://example.com", "https://example.com")
        assertWebPage("HttpS://[::1]:8080/", "HttpS://[::1]:8080/")
        assertWebPage("https://example.com:/", "https://example.com:/")
    }

    /** A tag that is there and cannot be read is no missing one: the chat is not opened (docs/decisions.md). */
    @Test fun aTagThatCannotBeReadOpensTheList() {
        for (tag in listOf("%FF", "%C3", "ab%FF", "%ED%A0%80", "%FF&a=ab")) {
            assertEquals(PlainCommand.OpenMessages, links.command("plainbrowser://chat?c=$chat&a=$tag"), tag)
            assertEquals(PlainCommand.OpenMessages, links.command("plainbrowser://chat?c=$chat&m=$message&%61=$tag"), tag)
        }
        // The first one counts, and one without a value is none.
        assertEquals(PlainCommand.OpenChat(chat, null, "ab"), links.command("plainbrowser://chat?c=$chat&a=ab&a=%FF"))
        assertEquals(PlainCommand.OpenChat(chat), links.command("plainbrowser://chat?c=$chat&a&a=%FF"))
    }

    /** An engine ends the host at a backslash. What leaves here has none, so the engine and this module see the same host. */
    @Test fun aBackslashCannotChangeTheHost() {
        val page = "https://bank.example%5C@evil.example/"
        assertWebPage(page, "https://bank.example\\@evil.example/")
        assertOpens(page, "plainbrowser://open?url=https%3A%2F%2Fbank.example%5C%40evil.example%2F")
        assertEquals("evil.example", LinkText.parse(page) { error(it) }?.host)
        assertEquals("evil.example", java.net.URI(page).host)
        assertWebPage("https://bank.example/%5C@evil.example/", "https://bank.example/\\@evil.example/")
        assertRefused("https://bank.example\\evil.example/", "https://bank.example\\", "https:\\\\bank.example/", "https:/\\bank.example/", "https://user@bank.example\\.evil.example/")
    }

    /** Nobody is asked about the host of what is no address. */
    @Test fun aHostUnderADamagedSchemeIsNotLookedUp() {
        val asked = ArrayList<String>()
        val links = plainLink(hostNames = HostNames { host -> asked += host; null })
        for (scheme in listOf("1https", "ht tp", "", "\u00E9", "a_b", "-a", "+")) assertNull(links.command("$scheme://b\u00FCcher.example/"), scheme)
        assertEquals(listOf<String>(), asked)
        assertNull(links.command("https://b\u00FCcher.example/"))
        assertEquals(listOf("b\u00FCcher.example"), asked)
    }

    /** What an address may not have is encoded; the part it is in is then encoded as a whole. */
    @Test fun aPageIsWrittenAsTheIPhoneWritesIt() {
        assertWebPage("https://example.com/a%20b?c%7Cd#e%22f", "https://example.com/a b?c|d#e\"f")
        assertWebPage("https://example.com/caf%C3%A9/%F0%9F%98%80", "https://example.com/caf\u00E9/\uD83D\uDE00")
        assertWebPage("https://example.com/%2541%20?%41", "https://example.com/%41 ?%41")
        assertWebPage("https://example.com/%25zz", "https://example.com/%zz")
        assertWebPage("https://example.com/#a%23b", "https://example.com/#a#b")
        assertWebPage("https://a%20b:c%3Ad@example.com/", "https://a b:c:d@example.com/")
        assertWebPage("https://a%40b@example.com/", "https://a@b@example.com/")
        assertWebPage("https://[fe80::1%25en0]/", "https://[fe80::1%en0]/")
        assertWebPage("https://example.com:080/", "https://example.com:080/")
        assertWebPage("https://example.com:80/%20", "https://example.com:080/ ")
        assertWebPage("https://example.com/%20", "https://example.com:/ ")
        assertOpens("https://example.com/?a=1", "plainbrowser://open?url=https%3A%2F%2Fexample.com%2F%3Fa%3D1&url=https%3A%2F%2Fother.example%2F")
    }

    @Test fun aHostInOtherLettersIsMappedOrRefused() {
        val asked = ArrayList<String>()
        val links = plainLink(hostNames = HostNames { host ->
            asked += host
            when (host) { "b\u00FCcher.example" -> "xn--bcher-kva.example"; "a\uFF0Fb.example" -> "a/b.example"; else -> null }
        })
        assertEquals("open <https://u@xn--bcher-kva.example:80/%C3%BC> OtherApp", links.command("https://u@b\u00FCcher.example:80/\u00FC").inFull())
        assertEquals("open <https://xn--bcher-kva.example/> System", links.command("plainbrowser://open?url=https://b%C3%BCcher.example/").inFull())
        assertNull(links.command("https://\u202Emoc.example/"))
        // A mapping that answers what no host can have does not get past the rules.
        assertNull(links.command("https://a\uFF0Fb.example/"))
        assertEquals(listOf("b\u00FCcher.example", "b\u00FCcher.example", "\u202Emoc.example", "a\uFF0Fb.example"), asked)
    }

    @Test fun aChatLinkIsCheckedInTheIPhonesOrder() {
        val link = "plainbrowser://chat?c=$chat"
        val open = PlainCommand.OpenChat(chat)
        // `a` without a value is no tag; `a=` is a damaged one. A damaged tag counts before a damaged message.
        assertEquals(open, links.command("$link&a"))
        for (tag in listOf("a=", "a=a.b", "a=a%20b", "a=%00", "a=" + "a".repeat(65), "a=../x", "a=a%2Fb", "a=-%CC%81")) {
            assertEquals(PlainCommand.OpenMessages, links.command("$link&$tag"), tag)
            assertEquals(PlainCommand.OpenMessages, links.command("$link&m=x&$tag"), tag)
            assertRefused("plainbrowser://chat?c=x&$tag", "plainbrowser://chat?$tag")
        }
        for (tag in listOf("Ab_-9", "a".repeat(64), "\u00E9", "\u0663")) assertEquals(PlainCommand.OpenChat(chat, null, tag), links.command("$link&a=$tag"), tag)
        assertRefused("$link&m", "$link&m=", "$link&m=x", "$link&m=$message%20", "$link&m=%FF", "$link&m=x&m=$message")
        // A part given twice: the first counts.
        assertEquals(PlainCommand.OpenChat(chat, message, "one"), links.command("$link&c=x&m=$message&m=x&a=one&a=.."))
        assertRefused("plainbrowser://chat?c=x&c=$chat", "plainbrowser://chat?c&c=$chat", "plainbrowser://chat?C=$chat")
        for (id in listOf(chat.replace("-", ""), "{$chat}", "0-0-0-0-0", chat.dropLast(1), chat + "0", chat.replace('0', '\u0660'))) assertRefused("plainbrowser://chat?c=$id")
        assertEquals(PlainCommand.OpenChat("ABCDEFAB-cdef-4000-8000-000000000113"), links.command("plainbrowser://chat?c=ABCDEFAB-cdef-4000-8000-000000000113"))
    }

    /** A zero byte does not end an id: that link is damaged (docs/decisions.md). */
    @Test fun aZeroByteAfterAnIDIsRefused() =
        assertRefused("plainbrowser://chat?c=$chat%00", "plainbrowser://chat?c=$chat%00x", "plainbrowser://chat?c=$chat&m=$message%00", "plainbrowser://chat?c=$chat\u0000")

    @Test fun theWordsOfASearchAreTrimmedAndKept() {
        fun words(link: String) = (links.command(link) as PlainCommand.Search).text
        assertEquals("a+b", words("plainbrowser://search?q=%20%09a+b%0D%0A%C2%A0%E2%80%8B%C2%85"))
        assertEquals("a", words("plainbrowser://search?q=%EF%BB%BFa"))
        assertEquals("a b", words("plainbrowser://search?q=a b"))
        assertEquals("a=b", words("plainbrowser://search?q=a=b"))
        assertEquals("one", words("plainbrowser://search?q=one&q=two"))
        for (link in listOf("search?q=%FF", "search?Q=a", "search?q", "search#q=a", "search/a", "se%61rch?")) assertEquals(PlainCommand.FocusSearch, links.command("plainbrowser://$link"), link)
        assertEquals("plainbrowser://search?q=%3D%26%3F".replace("%3F", "?") + "%25%F0%9F%98%80", links.link(PlainCommand.Search("=&?%\uD83D\uDE00")))
    }

    @Test fun onlyTheHostsOfPlainAreCommands() {
        assertRefused(
            "plainbrowser:", "plainbrowser://", "plainbrowser:tabs", "plainbrowser:/tabs", "plainbrowser:///tabs", "plainbrowser://tabs.", "plainbrowser://tabs@", "plainbrowser://tabs@x", "plainbrowser://x/tabs", "plainbrowser://%20tabs",
            "plainbrowser://[tabs]", "plainbrowser://[private-tab]", "plainbrowser://[search]?q=a", "plainbrowser://tabs%00", "plainbrowser://private-tab\\",
            "plainbrowser://settings", "plainbrowser://add/ada#k=x", "plainbrowser://join#7KQ2M9XB4T01", "plainbrowser://request", "plainbrowser://notices", "plainbrowser://site", "plainbrowser://thread", "plainbrowser://newtab",
            "plainbrowserx://tabs", "xplainbrowser://tabs", "plainbrowser+://tabs", "plain-row://tabs", "javascript:alert(1)//plainbrowser://tabs",
        )
    }

    /** Good pieces and bad ones in any order: an answer or none, never an exception. */
    @Test fun noLinkThrows() {
        val pieces = listOf(
            "https", "http", "plainbrowser", "plain-row", ":", "/", "//", "?", "#", "&", "=", "@", "[", "]", "::1", "example.com", "search", "open", "chat", "tabs", "new-tab", "private-tab", "messages", "q=", "url=", "c=", "m=", "a=", chat, message,
            "%", "%2", "%zz", "%00", "%FF", "%25", "\u0000", "\uD83D", "\uDE00", "\uD83D\uDE00", "\u00E9", "\u0301", "\u202E", "\uFEFF", " ", "\n", "\\", "99999999999999999999",
        )
        val random = Random(7)
        val links = plainLink(isDebugBuild = true, hostNames = HostNames { host -> if (random.nextBoolean()) host else null })
        val kinds = HashSet<String>()
        repeat(200_000) {
            val link = listOf("", "plainbrowser://", "plainbrowser://chat?c=$chat", "plainbrowser://open?url=https://", "plainbrowser://search?", "https://").random(random) +
                buildString { repeat(random.nextInt(8)) { append(pieces.random(random)) } }
            val command = links.command(link)
            kinds += command?.signpostName ?: "none"
            // Only the parsed form leaves: nothing in it that an engine would read in another way, and parsed again it is the same.
            if (command is PlainCommand.Open) {
                assertTrue(command.url.all { it in '!'..'~' && it !in "\\\"<>^`{|}" }, link)
                assertEquals(command.url, LinkText.parse(command.url) { null }?.text, link)
            }
            PlainRow.parse(link)
        }
        assertEquals(setOf("none", "focusSearch", "search", "open", "newTab", "newPrivateTab", "showTabs", "openChat", "openMessages"), kinds)
    }

    /** An intent can carry a megabyte. Reading it takes time in step with its length: with the square of it, one of these takes minutes. */
    @Tag("timing")
    @Test fun aHugeLinkIsReadInTime() {
        val size = 1_000_000
        // Behind a row's address, so that its last field is read.
        val end = mapOf("plain-row://a/1/open/site/" to "/")
        for (piece in listOf("a", "%", "%41", "&", "=", "&q=", "[", "]", "@", ":", "/", "?", "#", " ", "\u00E9", "\u0301", ".", "\u0000")) {
            val long = piece.repeat(size / piece.length)
            val links = plainLink(hostNames = HostNames { null })
            for (start in listOf("", "https://", "https://a/", "https://a/?", "https://[", "https://[::1%", "plainbrowser://", "plainbrowser://search?q=", "plainbrowser://search?", "plainbrowser://open?url=https://a/", "plainbrowser://chat?c=$chat&a=", "plain-row://", "plain-row://a/1/open/site/")) {
                assertTimeout(Duration.ofSeconds(5), {
                    val address = start + long + end[start].orEmpty()
                    links.command(address)
                    PlainRow.parse(address)
                }, "$start and much $piece")
            }
        }
    }
}

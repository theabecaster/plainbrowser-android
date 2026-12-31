package com.plainbrowser.core.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The table of docs/plan/01, 2.3 ("What a `plain-row:` address says"), line by line, and what is wrong with a damaged one. No iPhone twin. */
class PlainRowTests {
    private val chat = "00000000-0000-4000-8000-000000000113"
    private val message = "00000000-0000-4000-8000-000000009005"
    private val ref = "AbCdEfGhIjKlMnOpQr-_01"
    private val key = "zyxwvutsrqponmlkjihg-A"
    private val tag = "tAg_-890123456789012ab"
    private val start = "plain-row://$tag/7/open"

    private fun assertList(vararg addresses: String) {
        for (address in addresses) assertEquals(PlainCommand.OpenMessages, PlainRow.parse(address), address)
    }

    @Test fun chatOpensTheChatAtTheMessage() {
        assertEquals(PlainCommand.OpenChat(chat, message, tag, null), PlainRow.parse("$start/chat/$chat/$message"))
        assertEquals(PlainCommand.OpenChat(chat, null, tag, null), PlainRow.parse("$start/chat/$chat/"))
        assertEquals(PlainCommand.OpenChatByRef(ref, message, null, tag), PlainRow.parse("$start/chat/$ref/$message"))
        assertEquals(PlainCommand.OpenChatByRef(ref, null, null, tag), PlainRow.parse("$start/chat/$ref/"))
        assertList("$start/chat//", "$start/chat//$message", "$start/chat/x/", "$start/chat/$chat/x", "$start/chat/$chat/$key", "$start/chat/${ref}0/", "$start/chat/${ref.drop(1)}/", "$start/chat/${ref.drop(1)}./")
    }

    @Test fun countdownOpensTheChatAtTheCountdown() {
        assertEquals(PlainCommand.OpenChat(chat, null, tag, key), PlainRow.parse("$start/countdown/$chat/$key"))
        assertEquals(PlainCommand.OpenChatByRef(ref, null, key, tag), PlainRow.parse("$start/countdown/$ref/$key"))
        assertList("$start/countdown/$chat/", "$start/countdown/$ref/", "$start/countdown//$key", "$start/countdown/$chat/$message", "$start/countdown/$chat/${key}0", "$start/countdown/x/$key")
    }

    @Test fun requestOpensAddFriends() {
        assertEquals(PlainCommand.OpenRequests(ref, tag), PlainRow.parse("$start/request/$ref/"))
        assertList("$start/request//", "$start/request/$chat/", "$start/request/$ref/$message", "$start/request/$chat/$message")
    }

    @Test fun noticesOpensThePassport() {
        assertEquals(PlainCommand.OpenNotices(tag), PlainRow.parse("$start/notices//"))
        assertList("$start/notices/$ref/", "$start/notices//$ref")
    }

    @Test fun siteOpensItsComments() {
        assertEquals(PlainCommand.OpenSite("example.com", tag), PlainRow.parse("$start/site/example.com/"))
        assertEquals(PlainCommand.OpenSite("xn--bcher-kva.example-1.com", tag), PlainRow.parse("$start/site/xn--bcher-kva.example-1.com/"))
        val label = "a".repeat(63)
        val longest = "$label.$label.$label.${"a".repeat(61)}"
        assertEquals(253, longest.length)
        assertEquals(PlainCommand.OpenSite(longest, tag), PlainRow.parse("$start/site/$longest/"))
        assertList(
            "$start/site//", "$start/site/example.com/x", "$start/site/localhost/", "$start/site/Example.com/", "$start/site/example..com/", "$start/site/.example.com/",
            "$start/site/example.com./", "$start/site/-a.com/", "$start/site/a-.com/", "$start/site/a_b.com/", "$start/site/a.com:80/", "$start/site/a@b.com/",
            "$start/site/b%C3%BCcher.com/", "$start/site/a%2Fb.com/", "$start/site/${label}a.com/", "$start/site/${longest}a/",
        )
    }

    @Test fun threadOpensTheCommentsThread() {
        assertEquals(PlainCommand.OpenCommentThread(chat, message, tag), PlainRow.parse("$start/thread/$chat/$message"))
        assertList("$start/thread/$chat/", "$start/thread//$message", "$start/thread/$ref/$message", "$start/thread/$chat/$key")
    }

    @Test fun shortcutOpensTheChat() {
        assertEquals(PlainCommand.OpenChat(chat, null, tag, null), PlainRow.parse("$start/shortcut/$chat/"))
        assertList("$start/shortcut//", "$start/shortcut/$ref/", "$start/shortcut/$chat/$message")
    }

    /** `chat` is the example; the form is read before the kind. */
    @Test fun aDamagedAddressOpensTheList() {
        val good = "chat/$chat/$message"
        assertList(
            // Parts missing, and one too many.
            "plain-row:", "plain-row:/", "plain-row://", "plain-row://$tag", "plain-row://$tag/7", "plain-row://$tag/7/open", "$start/chat", "$start/chat/$chat",
            "$start/$good/", "$start/$good/x", "$start//$good", "plain-row:///$tag/7/open/$good", "plain-row:/$tag/7/open/$good", "plain-row:$tag/7/open/$good",
            // Something behind the path.
            "$start/$good?", "$start/$good?a=b", "$start/$good#", "$start/$good#x", "$start/chat/$chat/?m=$message",
            // The tag.
            "plain-row:///7/open/$good", "plain-row://a.b/7/open/$good", "plain-row://a%41/7/open/$good", "plain-row://\u00E9/7/open/$good", "plain-row://$tag@x/7/open/$good",
            "plain-row://$tag:1/7/open/$good", "plain-row://${"a".repeat(65)}/7/open/$good",
            // The generation.
            "plain-row://$tag//open/$good", "plain-row://$tag/-1/open/$good", "plain-row://$tag/+1/open/$good", "plain-row://$tag/07/open/$good", "plain-row://$tag/x/open/$good",
            "plain-row://$tag/1.0/open/$good", "plain-row://$tag/\u0667/open/$good", "plain-row://$tag/18446744073709551616/open/$good",
            // The operation: a reply and an answer belong to the receiver.
            "plain-row://$tag/7//$good", "plain-row://$tag/7/reply/$good", "plain-row://$tag/7/answer/$good", "plain-row://$tag/7/OPEN/$good",
            // The kind.
            "$start//$chat/$message", "$start/Chat/$chat/$message", "$start/other/$chat/$message",
            // Escapes that are broken, or hide what no field has.
            "$start/chat/$chat/%", "$start/chat/$chat/%3", "$start/chat/$chat/%zz", "$start/chat/$chat/%\u0663\u0660", "$start/chat/$chat/${message.drop(1)}%00", "$start/chat/$chat%2F$message/", "$start/chat/$chat/%20",
            "$start/chat/$chat/ ", "$start/chat/$chat/$message\n",
        )
    }

    @Test fun whatIsAtTheEdgeIsTaken() {
        val command = PlainCommand.OpenChat(chat, null, tag, null)
        assertEquals(command, PlainRow.parse("plain-row://$tag/0/open/chat/$chat/"))
        assertEquals(command, PlainRow.parse("plain-row://$tag/18446744073709551615/open/chat/$chat/"))
        assertEquals(command, PlainRow.parse("PLAIN-ROW://$tag/7/open/chat/$chat/"))
        // Each part may be percent-encoded, whatever is in it.
        assertEquals(command, PlainRow.parse("plain-row://$tag/%37/%6f%70en/ch%61t/${chat.replace("-", "%2D")}/"))
        val longest = "a".repeat(64)
        assertEquals(PlainCommand.OpenChat(chat, null, longest, null), PlainRow.parse("plain-row://$longest/7/open/chat/$chat/"))
    }

    @Test fun whatIsNoRowIsNoCommand() {
        for (address in listOf("", ":", "plain-row", "plain-rows://$tag/7/open/notices//", " plain-row://$tag/7/open/notices//", "https://example.com", "plainbrowser://messages")) {
            assertNull(PlainRow.parse(address), address)
        }
    }

    @Test fun plainLinkNeitherReadsNorWritesARow() {
        for (kind in listOf("chat/$chat/$message", "countdown/$chat/$key", "request/$ref/", "notices//", "site/example.com/", "thread/$chat/$message", "shortcut/$chat/")) {
            for (address in listOf("$start/$kind", "PLAIN-ROW" + "$start/$kind".drop(9))) {
                assertNull(plainLink().command(address), address)
                assertNull(plainLink("plain-row").command(address), address)
                assertNull(plainLink().command("plainbrowser://open?url=$address"), address)
            }
        }
        for (command in listOf(
            PlainCommand.OpenChat(chat, null, tag, key), PlainCommand.OpenChatByRef(ref, null, null, tag), PlainCommand.OpenRequests(ref, tag),
            PlainCommand.OpenNotices(tag), PlainCommand.OpenSite("example.com", tag), PlainCommand.OpenCommentThread(chat, message, tag),
        )) assertNull(plainLink().link(command), command.signpostName)
    }

    /** Cuts, doubles and swaps every character of true addresses: never an exception, and never nothing. */
    @Test fun noDamageThrowsOrIsSilent() {
        for (kind in listOf("chat/$chat/$message", "countdown/$ref/$key", "site/example.com/", "notices//")) {
            val address = "$start/$kind"
            for (at in "plain-row:".length..address.length) {
                assertEquals(true, PlainRow.parse(address.take(at)) != null)
                for (piece in listOf("", "%", "%2", "/", "\u0000", "\uD800", "\u00E9", "?", "#", "%FF")) {
                    assertEquals(true, PlainRow.parse(address.take(at) + piece + address.drop(at + 1)) != null)
                }
            }
        }
    }
}

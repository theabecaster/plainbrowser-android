package com.plainbrowser.core.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The iPhone's `PlainLinkTests` (`PlainSharedTests.swift`), test by test. Where a Swift test asks the code for its own link, the link stands here as text. */
class PlainLinkTests {
    private val links = plainLink()
    private val chat = "00000000-0000-4000-8000-000000000113"
    private val message = "00000000-0000-4000-8000-000000009005"

    @Test fun everyCommandRoundTrips() {
        for ((command, link) in listOf(
            PlainCommand.FocusSearch to "plainbrowser://search",
            PlainCommand.Search("swift & co = 1+1 #tag") to "plainbrowser://search?q=swift%20%26%20co%20%3D%201+1%20%23tag",
            PlainCommand.Open("https://example.com/a?b=c#d") to "plainbrowser://open?url=https://example.com/a?b%3Dc%23d",
            PlainCommand.NewTab to "plainbrowser://new-tab",
            PlainCommand.NewPrivateTab to "plainbrowser://private-tab",
            PlainCommand.ShowTabs to "plainbrowser://tabs",
            PlainCommand.OpenChat(chat, message) to "plainbrowser://chat?c=$chat&m=$message",
            PlainCommand.OpenChat(chat) to "plainbrowser://chat?c=$chat",
            PlainCommand.OpenChat(chat, message, "AbC-12_x") to "plainbrowser://chat?c=$chat&m=$message&a=AbC-12_x",
            PlainCommand.OpenMessages to "plainbrowser://messages",
        )) {
            assertEquals(link, links.link(command))
            assertEquals(command, links.command(link), link)
        }
    }

    /** A countdown card's tap names its account; a tag of any other shape opens the list, never the chat unchecked. */
    @Test fun aCardsTapCarriesItsAccount() {
        assertEquals("plainbrowser://chat?c=$chat&a=tag_1", links.link(PlainCommand.OpenChat(chat, accountTag = "tag_1")))
        assertEquals(PlainCommand.OpenChat(chat, null, "tag_1"), links.command("plainbrowser://chat?c=$chat&a=tag_1"))
        assertEquals(PlainCommand.OpenMessages, links.command("plainbrowser://chat?c=$chat&a=../x"))
        assertEquals(PlainCommand.OpenMessages, links.command("plainbrowser://chat?c=$chat&a="))
    }

    @Test fun webLinksOpen() {
        val page = "https://example.com"
        // A web link is another app's: it may go to the app that claims it. A Plain link's page is the person's ask for Plain.
        assertEquals(PlainCommand.Open(page, LinkOrigin.OtherApp), links.command(page))
        assertEquals("plainbrowser://open?url=https://example.com", links.link(PlainCommand.Open(page, LinkOrigin.OtherApp)))
        assertEquals(PlainCommand.Open(page, LinkOrigin.System), links.command("plainbrowser://open?url=https://example.com"))
        assertNotNull(links.command("HTTP://example.com"))
    }

    @Test fun anEmptySearchFocusesTheField() {
        assertEquals(PlainCommand.FocusSearch, links.command("plainbrowser://search?q=%20%20"))
        assertEquals(PlainCommand.FocusSearch, links.command("plainbrowser://search"))
    }

    @Test fun onlyWebPagesOpen() {
        for (link in listOf(
            "plainbrowser://open?url=javascript:alert(1)",
            "plainbrowser://open?url=file:///etc/hosts",
            "plainbrowser://open",
            // An https link with no host skipped the intro for a dead tab.
            "plainbrowser://open?url=https:///x",
            "plainbrowser://open?url=http:",
            "https:///x",
            "plainbrowser://elsewhere",
            "mailto:a@b.c",
        )) assertNull(links.command(link), link)
    }

    @Test fun chatLinksRequireValidUUIDs() {
        // Swift takes the written links apart; here they are compared whole.
        assertEquals("plainbrowser://chat?c=$chat&m=$message", links.link(PlainCommand.OpenChat(chat, message)))
        assertEquals("plainbrowser://chat?c=$chat", links.link(PlainCommand.OpenChat(chat)))
        assertEquals("plainbrowser://messages", links.link(PlainCommand.OpenMessages))
        assertEquals(PlainCommand.OpenMessages, links.command("PLAINBROWSER://MESSAGES"))
        assertEquals(PlainCommand.OpenChat(chat, message), links.command("PLAINBROWSER://CHAT?c=$chat&m=$message"))

        // Missing or non-UUID ids and foreign schemes are ignored.
        for (link in listOf(
            "plainbrowser://chat", "plainbrowser://chat?c=", "plainbrowser://chat?c=not-a-uuid", "plainbrowser://chat?m=$message", "plainbrowser://chat?c=$chat&m=",
            "plainbrowser://chat?c=$chat&m", "plainbrowser://chat?c=$chat&m=not-a-uuid", "otherapp://chat?c=$chat&m=$message", "otherapp://messages",
        )) assertNull(links.command(link), link)
    }
}

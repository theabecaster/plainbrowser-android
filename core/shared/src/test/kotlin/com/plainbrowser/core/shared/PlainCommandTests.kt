package com.plainbrowser.core.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** `messagesCommandsHaveSignpostNames` of the iPhone's `MessagesLinkOpenTests.swift`, then Android's own. */
class PlainCommandTests {
    private val secret = "secret"

    /** Every command with its name on the iPhone (`BrowserViewController+System.swift`); the last five are Android's. */
    private val names = listOf(
        PlainCommand.FocusSearch to "focusSearch",
        PlainCommand.Search(secret) to "search",
        PlainCommand.Open(secret, LinkOrigin.OtherApp) to "open",
        PlainCommand.NewTab to "newTab",
        PlainCommand.NewPrivateTab to "newPrivateTab",
        PlainCommand.ShowTabs to "showTabs",
        PlainCommand.OpenChat(secret, secret, secret, secret) to "openChat",
        PlainCommand.OpenMessages to "openMessages",
        PlainCommand.OpenChatByRef(secret, secret, secret, secret) to "openChatByRef",
        PlainCommand.OpenRequests(secret, secret) to "openRequests",
        PlainCommand.OpenNotices(secret) to "openNotices",
        PlainCommand.OpenSite(secret, secret) to "openSite",
        PlainCommand.OpenCommentThread(secret, secret, secret) to "openCommentThread",
    )

    @Test fun messagesCommandsHaveSignpostNames() {
        assertEquals("openChat", PlainCommand.OpenChat("00000000-0000-4000-8000-000000000113").signpostName)
        assertEquals("openMessages", PlainCommand.OpenMessages.signpostName)
    }

    @Test fun everyCommandHasItsName() {
        for ((command, name) in names) assertEquals(name, command.signpostName)
    }

    @Test fun aCommandInALogSaysNothingOfWhatItIsAbout() {
        for ((command, name) in names) assertEquals(name, "$command")
        assertFalse(secret in "${InstallReferrer.Read(secret, 7)}")
    }
}

package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.ChatLinkRules.Answer
import com.plainbrowser.core.browsercore.ChatLinkRules.Chat
import com.plainbrowser.core.browsercore.ChatLinkRules.Opens
import com.plainbrowser.core.browsercore.ChatLinkRules.Place
import com.plainbrowser.core.browsercore.ChatLinkRules.Tapped
import org.junit.jupiter.api.Test

/** What a tap in a chat opens (docs/plan/03, 2.9.21): every row from every place, with and without an app that claims the address. */
class ChatLinkRulesTests {
    private class Row(val tapped: Tapped, val place: Place, val free: Answer, val claimed: Answer = free)

    private val app = Answer(Opens.App, Chat.Stays, null)

    private val rows = listOf(
        Row(Tapped.Mention, Place.Window, Answer(Opens.KeptPageAtComment, Chat.StepsAside, PageAsk.Outside)),
        Row(Tapped.Mention, Place.SidePane, Answer(Opens.KeptPageAtComment, Chat.Stays, PageAsk.Outside)),
        Row(Tapped.SiteComment, Place.Window, Answer(Opens.SiteAtComment, Chat.StepsAside, PageAsk.Outside)),
        Row(Tapped.SiteComment, Place.SidePane, Answer(Opens.SiteAtComment, Chat.Stays, PageAsk.Outside)),
        Row(Tapped.Link, Place.Window, Answer(Opens.NewTab, Chat.StepsAside, PageAsk.Chat), app),
        Row(Tapped.Link, Place.SidePane, Answer(Opens.NewTab, Chat.Stays, PageAsk.Chat), app),
        Row(Tapped.Post, Place.Window, Answer(Opens.PostViewer, Chat.Stays, null), app),
        Row(Tapped.Post, Place.SidePane, Answer(Opens.PostViewer, Chat.Stays, PageAsk.Post), app),
        Row(Tapped.PostWithoutViewer, Place.Window, Answer(Opens.TabFromCard, Chat.StepsAside, null)),
        Row(Tapped.PostWithoutViewer, Place.SidePane, Answer(Opens.TabBesidePane, Chat.Stays, PageAsk.Chat))
    )

    @Test fun everyRowFromTheWindowAndFromTheSidePane() {
        expect(rows.size == Tapped.entries.size * 2)
        for (row in rows) {
            expect(ChatLinkRules.answer(row.tapped, row.place, appClaims = false) == row.free, "${row.tapped} ${row.place}")
            expect(ChatLinkRules.answer(row.tapped, row.place, appClaims = true) == row.claimed, "${row.tapped} ${row.place}, claimed")
        }
    }

    /** Held open out of a sticker, a chat closes first, and a card is only its address: no viewer, no zoom, no kept page. */
    @Test fun aHeldChatClosesAndOpensTheAddress() {
        for (tapped in Tapped.entries) {
            val isComment = tapped == Tapped.SiteComment
            val free = if (isComment) Answer(Opens.SiteAtComment, Chat.Closes, PageAsk.Outside) else Answer(Opens.NewTab, Chat.Closes, PageAsk.Chat)
            expect(ChatLinkRules.answer(tapped, Place.Held, appClaims = false) == free, "$tapped")
            val claimed = if (isComment) free else Answer(Opens.App, Chat.Closes, null)
            expect(ChatLinkRules.answer(tapped, Place.Held, appClaims = true) == claimed, "$tapped, claimed")
        }
    }

    /** An app is asked only where its answer counts. */
    @Test fun whoseAddressAnAppMayTake() {
        for (place in listOf(Place.Window, Place.SidePane)) {
            expect(Tapped.entries.filter { ChatLinkRules.mayOpenApp(it, place) } == listOf(Tapped.Link, Tapped.Post), "$place")
        }
        val held = Tapped.entries.filter { ChatLinkRules.mayOpenApp(it, Place.Held) }
        expect(held == listOf(Tapped.Mention, Tapped.Link, Tapped.Post, Tapped.PostWithoutViewer))
    }
}

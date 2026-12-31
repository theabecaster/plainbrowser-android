package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.InAppNoticeRules.App
import com.plainbrowser.core.browsercore.InAppNoticeRules.Chat
import com.plainbrowser.core.browsercore.InAppNoticeRules.Form
import com.plainbrowser.core.browsercore.InAppNoticeRules.Screen
import com.plainbrowser.core.browsercore.InAppNoticeRules.Standing
import com.plainbrowser.core.browsercore.InAppPush.Kind
import kotlin.time.Instant
import org.junit.jupiter.api.Test

/**
 * What a message that arrives while Plain is in front shows in the app's card (iPhone: docs/research/in-app-notices.md): never more than its
 * notification would have.
 */
class InAppNoticeRulesTests {
    private val chat = "00000000-0000-7000-8000-000000000021"
    private val itsID = "00000000-0000-7000-8000-0000000000a1"
    private val otherID = "00000000-0000-7000-8000-0000000000a2"
    private val openHiding = NoticeHiding(media = false, marks = emptySet())

    private fun said(text: String) = NoticeWords.Said(text)

    private fun push(
        id: String = "a", kind: Kind = Kind.Message, title: String = "Ana", body: NoticeWords? = said("See you at 7"), conversation: String? = null,
        account: String? = null, seq: Long? = null, delivered: Long = 100
    ) = InAppPush(
        identifier = id, kind = kind, title = title, body = body, sounds = true, conversation = conversation, originAccount = account, thread = "ref",
        seq = seq, deliveredAt = Instant.fromEpochSeconds(delivered)
    )

    private fun known(
        muted: Boolean = false, group: Boolean = false, unread: Int = 1, title: String = "Ana", blocked: Boolean = false,
        hiding: NoticeHiding = openHiding
    ) = Chat(title = title, isGroup = group, isMuted = muted, unread = unread, hiding = hiding, isBlocked = blocked)

    private fun app(chat: Chat? = known(), account: String? = "me") = App(account = account, conversation = this.chat, chat = chat)

    @Test fun aMessageShowsWithThePushsOwnWords() {
        val notice = need(InAppNoticeRules.notice(push(conversation = chat), app()))
        expect(notice.title == "Ana")
        expect(notice.body == said("See you at 7"))
    }

    @Test fun nothingShowsForWhatIsAlreadySaid() {
        val mine = push(conversation = chat, account = "me")
        expect(InAppNoticeRules.notice(mine, app()) != null)
        expect(InAppNoticeRules.notice(mine, app(account = "ME")) != null, "the letters' case says nothing")
        expect(InAppNoticeRules.notice(mine, app().copy(isOnScreen = true)) == null)
        expect(InAppNoticeRules.notice(mine, app(known(muted = true))) == null)
        expect(InAppNoticeRules.notice(mine, app(account = "other")) == null)
        expect(InAppNoticeRules.notice(mine, app(account = null)) == null)
        expect(InAppNoticeRules.notice(mine, app().copy(alertsOff = true)) == null)
        // Delivered before this return to Plain.
        expect(InAppNoticeRules.notice(mine, app().copy(activeSince = Instant.fromEpochSeconds(101))) == null)
        expect(InAppNoticeRules.notice(mine, app().copy(activeSince = Instant.fromEpochSeconds(100))) != null)
    }

    @Test fun theSystemKeepsItsOwn() {
        val app = App(account = "me")
        for (kind in listOf(Kind.Reminder, Kind.AccountUpdate, Kind.Empty)) {
            expect(InAppNoticeRules.notice(push(kind = kind, conversation = chat), app) == null, "$kind")
        }
        expect(InAppNoticeRules.notice(push(body = null), app) == null)
        expect(InAppNoticeRules.notice(push(body = said("")), app) == null)
    }

    /**
     * Titled "Plain" on the lock screen; the card leaves the app's name out, and keeps the site for its tap. Over a private page it says
     * nothing: it names a site.
     */
    @Test fun aSiteClaimSaysItsWordsWithoutTheAppsName() {
        val claim = push(kind = Kind.Other, title = "Plain", body = said("nytimes.com is yours to manage.")).copy(thread = "", site = "nytimes.com")
        val notice = need(InAppNoticeRules.notice(claim, App(account = "me")))
        expect(notice.title.isEmpty() && notice.body == claim.body)
        expect(notice.push.site == "nytimes.com" && notice.key == "nytimes.com")
        expect(InAppNoticeRules.form(notice, on = Screen(isPrivate = true)) == Form.Nothing)
    }

    // MARK: A push that could not be opened

    private fun unopened(message: PushedMessage, known: Chat?, title: String = ""): InAppNotice? {
        val push = push(body = NoticeWords.NewMessage, seq = 7, title = title)
        expect(push.isUnopened)
        return InAppNoticeRules.notice(push, app(known).copy(message = message))
    }

    /**
     * Its own message's words. Not there yet, or not one with words: the chat's name and "New message", whatever else is unread in the chat.
     */
    @Test fun anUnopenedPushShowsItsOwnMessageOrTheChatsName() {
        val its = need(unopened(PushedMessage.Found(itsID, line = "Its line", carriesMedia = false), known(unread = 3)))
        expect(its.title == "Ana" && its.body == said("Its line") && !its.awaitsWords)
        for (unread in listOf(0, 3)) {
            for (message in listOf(PushedMessage.Missing, PushedMessage.Unnamed)) {
                val notice = need(unopened(message, known(unread = unread)))
                expect(notice.title == "Ana" && notice.body == NoticeWords.NewMessage && notice.awaitsWords)
            }
        }
        for (line in listOf(null, "")) {
            expect(unopened(PushedMessage.Found(itsID, line = line, carriesMedia = false), known())?.body == NoticeWords.NewMessage)
        }
    }

    @Test fun anUnopenedPushShowsNothingForWhatIsReadOrBlockedOrUnknown() {
        expect(unopened(PushedMessage.Over, known()) == null)
        expect(unopened(PushedMessage.Missing, known(blocked = true)) == null)
        expect(unopened(PushedMessage.Missing, null) == null)
        // It names no message: only while something is unread.
        val unnamed = push(body = NoticeWords.NewMessage)
        expect(InAppNoticeRules.notice(unnamed, app(known(unread = 0))) == null)
        expect(InAppNoticeRules.notice(unnamed, app())?.body == NoticeWords.NewMessage)
    }

    /** A hidden message or Hide Media holds back only the message it is about, and never lets go of that one. */
    @Test fun aHideHoldsBackOnlyItsOwnMessage() {
        val text = PushedMessage.Found(itsID, line = "Its line", carriesMedia = false)
        val photo = PushedMessage.Found(itsID, line = "Photo", carriesMedia = true)
        val media = NoticeHiding(media = true, marks = emptySet())
        val other = NoticeHiding(media = false, marks = setOf(otherID))
        expect(unopened(text, known(hiding = media))?.body == said("Its line"))
        expect(unopened(text, known(hiding = other))?.body == said("Its line"))
        expect(unopened(text, known(hiding = NoticeHiding(media = false, marks = setOf(itsID))))?.body == NoticeWords.NewMessage)
        expect(unopened(photo, known(hiding = media))?.body == NoticeWords.NewMessage)
        expect(unopened(photo, known(hiding = other))?.body == said("Photo"))
        // An opened push that does not say which message it is: any hide at all holds it back.
        expect(InAppNoticeRules.notice(push(conversation = chat), app(known(hiding = other)))?.body == NoticeWords.NewMessage)
    }

    /** A chat with no name here keeps the push's own title. */
    @Test fun aChatWithoutANameTakesThePushsTitle() {
        expect(unopened(PushedMessage.Missing, known(title = ""), title = "Ana")?.title == "Ana")
        expect(InAppNoticeRules.notice(push(conversation = chat), app(known(title = "")))?.title == "Ana")
    }

    /**
     * Words that come late take their own notice's place, shown or waiting, and never bring back one that left or push aside a newer one.
     */
    @Test fun lateWordsOnlyTakeTheirOwnPlace() {
        fun notice(id: String, chat: String, late: Boolean = false): InAppNotice = need(InAppNoticeRules.notice(
            push(id = id, body = said(if (late) "Its line" else "New message"), conversation = chat), App(account = "me", conversation = chat)
        )).copy(isLate = late)
        val queue = InAppNoticeQueue(limit = 2)
        expect(queue.add(notice("a", "one", late = true)) == InAppNoticeQueue.Change.TooLate)
        expect(queue.shown == null)
        queue.add(notice("a", "one"))
        queue.add(notice("b", "two"))
        expect(queue.add(notice("b", "two", late = true)) == InAppNoticeQueue.Change.Wait)
        expect(queue.waiting.map { it.body } == listOf(said("Its line")))
        expect(queue.add(notice("a", "one", late = true)) == InAppNoticeQueue.Change.Update)
        expect(queue.shown?.body == said("Its line"))
        queue.add(notice("c", "one"))
        expect(queue.add(notice("a", "one", late = true)) == InAppNoticeQueue.Change.TooLate)
        expect(queue.shown?.push?.identifier == "c")
    }

    @Test fun theScreenDecidesTheForm() {
        val notice = need(InAppNoticeRules.notice(push(conversation = chat), app()))
        expect(InAppNoticeRules.form(notice, on = Screen()) == Form.Full)
        expect(InAppNoticeRules.form(notice, on = Screen(mustWait = true)) == Form.Wait)
        expect(InAppNoticeRules.form(notice, on = Screen(isPrivate = true)) == Form.Neutral)
        expect(InAppNoticeRules.form(notice, on = Screen(isCaptured = true)) == Form.Neutral)
        for (screen in listOf(
            Screen(isCovered = true), Screen(isFullScreen = true), Screen(showsChat = true), Screen(showsList = true), Screen(isFront = false)
        )) expect(InAppNoticeRules.form(notice, on = screen) == Form.Nothing, "$screen")
        expect(InAppNoticeRules.form(notice.copy(alwaysNeutral = true), on = Screen()) == Form.Neutral)
    }

    @Test fun oneCardAChatAndTheRestFollow() {
        fun notice(n: Int, body: String): InAppNotice = need(InAppNoticeRules.notice(
            push(body = said(body), conversation = "chat-$n"), App(account = "me", conversation = "chat-$n", chat = known())
        ))
        val queue = InAppNoticeQueue(limit = 2)
        expect(queue.add(notice(1, "one")) == InAppNoticeQueue.Change.Show)
        expect(queue.add(notice(1, "two")) == InAppNoticeQueue.Change.Update)
        expect(queue.shown?.body == said("two"))
        for (n in 2..4) expect(queue.add(notice(n, "x")) == InAppNoticeQueue.Change.Wait)
        expect(queue.waiting.map { it.key } == listOf("chat-3", "chat-4"))
        expect(queue.next()?.key == "chat-3")
        expect(queue.next()?.key == "chat-4")
        expect(queue.next() == null)
        expect(queue.shown == null)
    }

    /**
     * A card that waits or shows is asked again: another account or a hide takes its words away, a muted group's mention stays.
     */
    @Test fun aNoticeKeepsItsStandingOnlyWhileItsWordsMayShow() {
        fun standing(of: InAppNotice, account: String?, chat: Chat?) = InAppNoticeRules.standing(of, account = account, chat = chat)
        val notice = need(InAppNoticeRules.notice(push(conversation = chat), app()))
        expect(standing(notice, "me", known()) == Standing.Unread)
        expect(standing(notice, null, known()) == Standing.Gone)
        expect(standing(notice, "other", known()) == Standing.Gone)
        expect(standing(notice, "me", known(unread = 0)) == Standing.Read)
        expect(standing(notice, "me", null) == Standing.Read)
        expect(standing(notice, "me", known(muted = true)) == Standing.Over)
        val mention = notice.copy(push = notice.push.copy(kind = Kind.Mention))
        expect(standing(mention, "me", known(muted = true, group = true)) == Standing.Unread)
        // Hidden since: its own message's hide takes it away, another's does not.
        val photo = need(unopened(PushedMessage.Found(itsID, line = "Photo", carriesMedia = true), known()))
        expect(standing(photo, "me", known(hiding = NoticeHiding(media = true, marks = emptySet()))) == Standing.Gone)
        expect(standing(photo, "me", known(hiding = NoticeHiding(media = false, marks = setOf(itsID)))) == Standing.Gone)
        expect(standing(photo, "me", known(hiding = NoticeHiding(media = false, marks = setOf(otherID)))) == Standing.Unread)
    }

    /** The iPhone's literal keys: a request's is its category "req", and its thread is another. */
    @Test fun aRequestsKeyIsItsCategory() {
        fun keyed(kind: Kind, thread: String, site: String? = null) =
            need(InAppNoticeRules.notice(push(id = thread, kind = kind).copy(thread = thread, site = site), App(account = "me")))
        val request = keyed(Kind.Request, thread = "requests")
        expect(request.key == "req")
        expect(keyed(Kind.Other, thread = "ref").key == "ref" && keyed(Kind.Other, thread = "ref", site = "site.example").key == "site.example")
        expect(need(InAppNoticeRules.notice(push(conversation = chat.uppercase()), app(chat = null).copy(conversation = null))).key == chat)
        for (thread in listOf("request", "requests")) {
            val queue = InAppNoticeQueue()
            queue.add(request)
            expect(queue.add(keyed(Kind.Other, thread)) == InAppNoticeQueue.Change.Wait, thread)
            expect(queue.shown == request && queue.waiting.size == 1)
        }
    }
}

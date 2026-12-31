package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.InAppNoticeRules.Form
import com.plainbrowser.core.browsercore.InAppNoticeRules.Screen
import com.plainbrowser.core.browsercore.InAppNoticeRules.Standing
import com.plainbrowser.core.browsercore.InAppNoticeStand.Leaving
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Test

/**
 * The sticker's life in a window (docs/plan/03, 2.9.9; iOS: `tickInAppNotice` and its neighbours, which its tests reach only through the
 * interface).
 */
class InAppNoticeStandTests {
    /** A window that notes what it is told to draw. */
    private class Window : InAppNoticeStand.Host {
        val log = mutableListOf<String>()
        var standing = Standing.Unread
        var form = Form.Full
        val forms = mutableMapOf<String, Form>()
        val standings = mutableMapOf<String, Standing>()
        var movement = Duration.ZERO
        var reads = 4.seconds
        var card = 0

        override fun standing(notice: InAppNotice) = standings[notice.key] ?: standing
        override fun form(notice: InAppNotice) = forms[notice.key] ?: form
        override fun readingTime(notice: InAppNotice) = reads
        override fun present(card: Int, notice: InAppNotice, form: Form) {
            this.card = card
            log += "present ${notice.key} $form"
        }

        override fun change(notice: InAppNotice, form: Form) {
            log += "change ${notice.key} ${(notice.body as NoticeWords.Said).text} $form"
        }

        override fun leave(how: Leaving): Duration {
            log += "leave $how"
            return movement
        }

        override fun dropLeaving() {
            log += "drop"
        }
    }

    private val window = Window()
    private val stand = InAppNoticeStand(window)
    private var now = 100.seconds

    private fun notice(chat: String, text: String = "x", id: String = chat, isLate: Boolean = false) = InAppNotice(
        InAppPush(
            identifier = id, kind = InAppPush.Kind.Message, title = chat, body = NoticeWords.Said(text), sounds = true, conversation = chat,
            originAccount = null, thread = "", deliveredAt = Instant.fromEpochSeconds(1)
        ),
        account = "me", conversation = chat, title = chat, body = NoticeWords.Said(text), neutralBody = NoticeWords.NewMessage, isLate = isLate
    )

    private fun come(notice: InAppNotice) {
        stand.add(notice, stand.prepare(notice) ?: return, now)
    }

    /** A notice comes and its card is seen. */
    private fun show(chat: String) {
        come(notice(chat))
        expect(stand.arrived(window.card, now))
    }

    /** Looks every 0.25 s, as the shell does. */
    private fun pass(time: Duration, isRead: Boolean = false) {
        val end = now + time
        while (now < end) {
            now += 250.milliseconds
            stand.tick(now, isRead)
        }
    }

    private fun logged(): List<String> = window.log.toList().also { window.log.clear() }

    @Test fun aCardStaysForItsReadingTime() {
        show("a")
        expect(logged() == listOf("present a Full"))
        pass(3750.milliseconds)
        expect(stand.isActive && logged().isEmpty())
        pass(250.milliseconds)
        expect(logged() == listOf("leave Time") && !stand.isActive && stand.form == null)
    }

    /** The time it takes to draw the card is not its reader's. */
    @Test fun itsTimeStartsAsItIsSeen() {
        come(notice("a"))
        pass(5.seconds)
        expect(stand.arrived(window.card, now))
        pass(3750.milliseconds)
        expect(logged() == listOf("present a Full"))
    }

    @Test fun aWaitingNoticeCutsItToTwoAndAHalfSeconds() {
        show("a")
        come(notice("b"))
        pass(2250.milliseconds)
        expect(logged() == listOf("present a Full"))
        pass(250.milliseconds)
        expect(logged() == listOf("leave Time", "present b Full"))
    }

    @Test fun readingTimeGrowsWithTheWordsAndForAScreenReader() {
        fun time(count: Int, assistive: Boolean = false) = InAppNoticeRules.readingTime(NoticeWords.Said("a".repeat(count)), assistive)
        expect(time(40) == 4.seconds && time(41) == 6.seconds && time(1, assistive = true) == 12.seconds)
        val families = NoticeWords.Said("👩‍👩‍👧".repeat(40))
        expect(InAppNoticeRules.readingTime(families, usesAssistiveTech = false) == 4.seconds, "what is read counts, not its bytes")
        for (words in listOf(NoticeWords.NewMessage, NoticeWords.NewRequest)) expect(InAppNoticeRules.readingTime(words, false) == 4.seconds)
    }

    // MARK: How the next one comes

    /** Only a card whose time is over holds the page, for its own movement and 0.7 s at most. */
    @Test fun theNextWaitsForAMovementThatEndsByTime() {
        for ((movement, held) in listOf(200 to 200, 2000 to 700, 0 to 0)) {
            val window = Window().apply { this.movement = movement.milliseconds }
            val stand = InAppNoticeStand(window)
            for (chat in listOf("a", "b")) stand.add(notice(chat), need(stand.prepare(notice(chat))), 10.seconds)
            stand.arrived(window.card, 10.seconds)
            stand.tick(13.seconds)
            val end = 13.seconds + held.milliseconds
            if (held > 0) {
                stand.tick(end - 1.milliseconds)
                expect(window.log == listOf("present a Full", "leave Time"), "$movement: ${window.log}")
            }
            stand.tick(end)
            expect(window.log == listOf("present a Full", "leave Time", "present b Full"), "$movement: ${window.log}")
        }
    }

    @Test fun oneThatIsThrownOrHurriedHoldsNothing() {
        window.movement = 2.seconds
        show("a")
        come(notice("b"))
        stand.throwAway(now)
        expect(logged() == listOf("present a Full", "leave Thrown", "present b Full"))
        stand.arrived(window.card, now)
        come(notice("c"))
        window.standings["b"] = Standing.Over
        pass(250.milliseconds)
        expect(logged() == listOf("leave Hurried", "present c Full"))
        window.standings["c"] = Standing.Gone
        come(notice("d"))
        pass(250.milliseconds)
        expect(logged() == listOf("leave AtOnce", "present d Full"))
    }

    /** With A on screen and B and C waiting, a new B goes to the end; past two the oldest is dropped, after that step. */
    @Test fun aWaitingChatsNewMessageGoesToTheEnd() {
        for (chat in listOf("a", "b", "c")) come(notice(chat))
        come(notice("b", "newer"))
        expect(stand.queue.waiting.map { it.key } == listOf("c", "b") && stand.queue.waiting.last().body == NoticeWords.Said("newer"))
        come(notice("d"))
        expect(stand.queue.waiting.map { it.key } == listOf("b", "d"))
    }

    @Test fun allRequestsShareACard() {
        fun request(who: String) = notice(who).let { it.copy(push = it.push.copy(kind = InAppPush.Kind.Request)) }
        val queue = InAppNoticeQueue()
        queue.add(request("ana"))
        expect(queue.add(request("ben")) == InAppNoticeQueue.Change.Update)
        expect(queue.add(notice("ana")) == InAppNoticeQueue.Change.Wait, "a message of hers is another card")
    }

    // MARK: Changes in place

    @Test fun aNewerMessageTakesTheCardOverAndItsTimeStartsAgain() {
        show("a")
        pass(3.seconds)
        come(notice("a", "newer", id = "2"))
        expect(logged() == listOf("present a Full", "change a newer Full"))
        pass(3750.milliseconds)
        expect(logged().isEmpty())
        pass(250.milliseconds)
        expect(logged() == listOf("leave Time"))
    }

    @Test fun lateWordsChangeTheirOwnCardOnly() {
        show("a")
        come(notice("b"))
        come(notice("a", "words", isLate = true))
        come(notice("b", "words", isLate = true))
        come(notice("c", "words", isLate = true))
        expect(logged() == listOf("present a Full", "change a words Full"))
        expect(stand.queue.waiting.map { it.body } == listOf(NoticeWords.Said("words")))
    }

    // MARK: Asked again

    /** Between "asked" and "ready", and between "ready" and "shown". */
    @Test fun theRulesAreAskedAtEveryStep() {
        fun atReady(change: () -> Unit): List<String> {
            window.standing = Standing.Unread
            window.form = Form.Full
            val visit = need(stand.prepare(notice("a")))
            change()
            stand.add(notice("a"), visit, now)
            return logged().also { stand.windowLeft(now) }.also { logged() }
        }
        expect(atReady {} == listOf("present a Full"))
        expect(atReady { window.standing = Standing.Gone }.isEmpty())
        expect(atReady { window.form = Form.Nothing }.isEmpty())
        expect(atReady { window.form = Form.Neutral } == listOf("present a Neutral"))
        expect(atReady { stand.windowLeft(now); logged() }.isEmpty(), "the window left: another visit")
        window.form = Form.Nothing
        expect(stand.prepare(notice("a")) == null)
        fun atShown(change: () -> Unit): List<String> {
            window.standing = Standing.Unread
            window.form = Form.Full
            come(notice("a"))
            logged()
            change()
            val shows = stand.arrived(window.card, now)
            return (logged() + "$shows").also { stand.windowLeft(now) }.also { logged() }
        }
        expect(atShown {} == listOf("true"))
        expect(atShown { window.standing = Standing.Gone } == listOf("leave AtOnce", "false"))
        expect(atShown { window.standing = Standing.Over } == listOf("leave Hurried", "false"))
        expect(atShown { window.standing = Standing.Read } == listOf("leave Hurried", "false"), "read since")
        expect(atShown { window.form = Form.Nothing } == listOf("leave Hurried", "false"))
        expect(atShown { window.form = Form.Neutral } == listOf("leave AtOnce", "false"), "recorded since")
    }

    /** The app may not have the message yet: read before it was unread says nothing. */
    @Test fun onlyAMessageThatWasUnreadCanBeRead() {
        window.standing = Standing.Read
        show("a")
        pass(1.seconds)
        expect(logged() == listOf("present a Full"))
        window.standing = Standing.Unread
        pass(250.milliseconds)
        window.standing = Standing.Read
        pass(250.milliseconds)
        expect(logged() == listOf("leave Hurried"))
    }

    /** The first card went while its picture was drawn, and its answer comes for the next one's. */
    @Test fun aLateDrawingIsNotTheNextCards() {
        come(notice("a"))
        val first = window.card
        come(notice("b"))
        stand.throwAway(now)
        expect(!stand.arrived(first, now) && stand.arrived(window.card, now))
    }

    @Test fun itWaitsForWhatIsTypedTwentySecondsAtMost() {
        window.form = Form.Wait
        come(notice("a"))
        pass(19750.milliseconds)
        expect(logged().isEmpty() && stand.isActive)
        window.form = Form.Full
        pass(250.milliseconds)
        expect(logged() == listOf("present a Full"))
        window.form = Form.Wait
        pass(250.milliseconds)
        expect(logged() == listOf("leave Hurried"), "the caret came to the card")
        come(notice("b"))
        pass(20.seconds)
        expect(logged().isEmpty() && !stand.isActive)
    }

    @Test fun aFingerOrAScreenReaderStopsItsTime() {
        show("a")
        pass(3.seconds)
        stand.touch(true)
        pass(20.seconds)
        stand.touch(false)
        pass(2250.milliseconds)
        expect(logged() == listOf("present a Full"), "let go it is there 2.5 s more")
        pass(20.seconds, isRead = true)
        expect(logged().isEmpty())
        pass(250.milliseconds)
        expect(logged() == listOf("leave Time"))
    }

    @Test fun aLongerTimeIsNotCutByATouch() {
        show("a")
        stand.touch(true)
        stand.touch(false)
        pass(3750.milliseconds)
        expect(logged() == listOf("present a Full"))
    }

    // MARK: The screen

    /** Recording starts, or private shows, while someone's words are there: they are gone in the same turn, also those of a card on its way out. */
    @Test fun wordsLeaveTheScreenAtOnce() {
        show("a")
        come(notice("b"))
        logged()
        window.form = Form.Neutral
        stand.screenChanged(hidesWords = true, now)
        expect(logged() == listOf("drop", "leave AtOnce", "present b Neutral"))
        stand.arrived(window.card, now)
        stand.screenChanged(hidesWords = true, now)
        expect(logged() == listOf("drop"), "a neutral card stays")
        window.form = Form.Full
        stand.screenChanged(hidesWords = false, now)
        expect(logged().isEmpty())
        pass(250.milliseconds)
        expect(logged() == listOf("change b x Full"), "and says its words once it may")
    }

    @Test fun nothingWaitsForTheWindowsReturn() {
        for (chat in listOf("a", "b", "c")) come(notice(chat))
        logged()
        stand.windowLeft(now)
        expect(logged() == listOf("drop", "leave AtOnce") && !stand.isActive && stand.queue.waiting.isEmpty())
    }

    @Test fun aTapTakesEveryCardAway() {
        show("a")
        come(notice("b"))
        logged()
        expect(stand.open(now)?.key == "a" && logged() == listOf("leave Opened") && !stand.isActive)
        expect(stand.open(now) == null)
        stand.holdsChat = true
        expect(stand.prepare(notice("c")) == null, "a held chat has the screen")
        stand.holdsChat = false
        expect(stand.prepare(notice("c")) != null)
    }

    /** Every fact of the window alone, and each kind over the list of chats. */
    @Test fun overTheListOnlyWhatIsNoMessagesShows() {
        for (kind in InAppPush.Kind.entries) {
            val notice = notice("a").let { it.copy(push = it.push.copy(kind = kind)) }
            val expected = if (kind == InAppPush.Kind.Other) Form.Full else Form.Nothing
            expect(InAppNoticeRules.form(notice, on = Screen(showsList = true)) == expected, "$kind")
        }
        val wordless = notice("a").copy(neutralBody = null)
        for (screen in listOf(Screen(isPrivate = true), Screen(isCaptured = true))) {
            expect(InAppNoticeRules.form(wordless, on = screen) == Form.Nothing, "$screen")
            expect(InAppNoticeRules.form(wordless, on = screen.copy(mustWait = true)) == Form.Nothing, "$screen")
        }
        expect(InAppNoticeRules.form(wordless, on = Screen()) == Form.Full)
    }

    /** A muted group lets a mention through, as it comes and as it stands. */
    @Test fun aMutedGroupsMentionShows() {
        val hiding = NoticeHiding(media = false, marks = emptySet())
        for (isGroup in listOf(false, true)) for (kind in listOf(InAppPush.Kind.Message, InAppPush.Kind.Mention)) {
            val chat = InAppNoticeRules.Chat("a", isGroup, isMuted = true, unread = 1, hiding = hiding)
            val coming = notice("a").push.copy(kind = kind)
            val shows = isGroup && kind == InAppPush.Kind.Mention
            val app = InAppNoticeRules.App(account = "me", conversation = "a", chat = chat)
            expect((InAppNoticeRules.notice(coming, app) != null) == shows, "$isGroup $kind")
            val standing = InAppNoticeRules.standing(notice("a").copy(push = coming), account = "me", chat = chat)
            expect(standing == if (shows) Standing.Unread else Standing.Over, "$isGroup $kind")
        }
    }

    @Test fun theCaretKeepsEightClear() {
        val card = LayoutRect(100.0, 50.0, 300.0, 60.0)
        fun waits(x: Double, y: Double) = InAppNoticeRules.mustWait(isEditingAddress = false, caret = LayoutRect(x, y, 0.0, 20.0), card = card)
        expect(waits(200.0, 60.0) && waits(200.0, 117.0) && waits(200.0, 23.0))
        expect(!waits(200.0, 118.0) && !waits(200.0, 22.0) && !waits(99.0, 60.0) && !waits(400.0, 60.0))
        expect(InAppNoticeRules.mustWait(isEditingAddress = true, caret = null, card = null))
        expect(!InAppNoticeRules.mustWait(isEditingAddress = false, caret = null, card = card))
    }

    // MARK: What a hide holds back

    @Test fun whatANoticeWasMadeWithDecides() {
        fun reveals(made: NoticeMade?, media: Boolean = false, marks: Set<String> = emptySet(), marked: Boolean = false) =
            NoticeMade.reveals(made, NoticeHiding(media, marks, marked))
        expect(!reveals(null) && reveals(null, media = true) && reveals(null, marked = true) && reveals(null, marks = setOf("m")))
        val photo = NoticeMade(messageID = "m", carriesMedia = true)
        expect(!reveals(photo) && reveals(photo, media = true) && !reveals(photo.copy(hidingMedia = true), media = true))
        expect(!reveals(NoticeMade(messageID = "m"), media = true), "no media in it")
        expect(reveals(NoticeMade(messageID = "m"), marks = setOf("m")) && !reveals(NoticeMade(messageID = "m", hidden = true), marks = setOf("m")))
        expect(!reveals(NoticeMade(messageID = "m"), marks = setOf("n")) && !reveals(NoticeMade(), marks = setOf("n")))
        val rebuilt = NoticeMade(messageID = "m", rebuilt = true)
        expect(!reveals(rebuilt) && reveals(rebuilt, media = true) && reveals(rebuilt, marks = setOf("n")))
    }

    // MARK: Recording

    @Test fun untilTheSystemSaysNoTheWindowIsRecorded() {
        val recording = ScreenRecording()
        expect(recording.isCaptured)
        recording.changed(false)
        expect(recording.isCaptured, "not registered")
        recording.start { false }
        expect(!recording.isCaptured, "the answer of the registration counts at once")
        recording.changed(true)
        expect(recording.isCaptured)
        recording.changed(false)
        recording.stop()
        expect(recording.isCaptured)
        recording.start { true }
        expect(recording.isCaptured)
        recording.start { throw SecurityException("no permission") }
        recording.changed(false)
        expect(recording.isCaptured, "a registration that throws")
    }
}

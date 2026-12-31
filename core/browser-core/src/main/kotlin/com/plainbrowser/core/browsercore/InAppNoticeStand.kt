package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.InAppNoticeRules.Form
import com.plainbrowser.core.browsercore.InAppNoticeRules.Standing
import kotlin.time.Duration

/**
 * The card's life in one window (ShellUI/Messages/BrowserViewController+InAppNotices.swift; docs/plan/03, 2.9.9): when it comes, how long it stays,
 * and what takes it away. The rules are asked again on every look, so a card never stands longer than its words may. The shell calls [tick] every
 * [FixedChoices.inAppNoticeCheck] while [isActive], and draws. A moment is the time since the phone started.
 */
class InAppNoticeStand(private val host: Host) {
    /** The window around it. */
    interface Host {
        fun standing(notice: InAppNotice): Standing

        /** With the card's place taken into account ([InAppNoticeRules.mustWait]). */
        fun form(notice: InAppNotice): Form

        /** [InAppNoticeRules.readingTime], or what the system makes of it for this person, where that is longer. */
        fun readingTime(notice: InAppNotice): Duration

        /** Draw the card, and call [arrived] with [card] when its paper and its picture are ready. */
        fun present(card: Int, notice: InAppNotice, form: Form)

        /** The card's words change where it stands. */
        fun change(notice: InAppNotice, form: Form)

        /** The card goes. Returns how long its movement still holds the page. */
        fun leave(how: Leaving): Duration

        /** Every card on its way out is off the screen in this very frame. */
        fun dropLeaving()
    }

    enum class Leaving {
        /** Its time is over. The only one that holds the page: the next card waits for its movement. */
        Time,

        /** It has nothing left to say, or stands in the way. */
        Hurried,

        /** Its words may not show a moment longer. */
        AtOnce,

        /** The person threw it away. */
        Thrown,

        /** It was tapped, or grew into its chat. */
        Opened,
    }

    val queue = InAppNoticeQueue()

    /** The form of the card on screen; null while none is. */
    var form: Form? = null
        private set

    /** A chat grown out of a card has the screen: what comes in meanwhile is the unread mark's. */
    var holdsChat = false

    private var card = 0
    private var hasArrived = false
    private var isTouched = false
    private var visit = 0

    /** The time left to read it, and how long it has shown: both stand still while a finger or a screen reader is on it. */
    private var left = Duration.ZERO
    private var shownFor = Duration.ZERO

    /** How long it has waited for what is typed. */
    private var waited = Duration.ZERO

    /** The app has had its message as unread: read from then on means read by the person. */
    private var wasUnread = false
    private var lastLook = Duration.ZERO
    private var heldUntil = Duration.ZERO

    /** A notice shows or waits, so the window is looked at. */
    val isActive: Boolean get() = queue.shown != null

    /**
     * A notice comes: its picture is made first. The answer goes back to [add] when that is ready; null: it may not show here.
     */
    fun prepare(notice: InAppNotice): Int? = visit.takeIf { !holdsChat && host.form(notice) != Form.Nothing }

    /** It is ready. The rules are asked again; one from before the window left the screen stays away. */
    fun add(notice: InAppNotice, visit: Int, now: Duration) {
        if (visit != this.visit || prepare(notice) == null || host.standing(notice) == Standing.Gone) return
        when (queue.add(notice)) {
            InAppNoticeQueue.Change.Show -> begin(now)
            InAppNoticeQueue.Change.Update -> update(notice, now)
            InAppNoticeQueue.Change.Wait, InAppNoticeQueue.Change.TooLate -> Unit
        }
    }

    /**
     * The [card] is drawn and about to be seen: the screen, the account and the chat are asked as they are now. True: it shows, and its time starts.
     */
    fun arrived(card: Int, now: Duration): Boolean {
        tick(now)
        val notice = queue.shown
        if (form == null || card != this.card || notice == null) return false
        left = host.readingTime(notice)
        shownFor = Duration.ZERO
        hasArrived = true
        return true
    }

    /** Looks at the window under the card and ends its time. [isRead]: a screen reader is on it. */
    fun tick(now: Duration, isRead: Boolean = false) {
        val step = now - lastLook
        lastLook = now
        val notice = queue.shown ?: return
        look(notice, step, now)
        if (!hasArrived || isTouched || isRead) return
        left -= step
        shownFor += step
        if (isOver) leave(Leaving.Time, now)
    }

    private val isOver: Boolean
        get() = left <= Duration.ZERO || queue.waiting.isNotEmpty() && shownFor >= FixedChoices.inAppNoticeMinimum

    private fun look(notice: InAppNotice, step: Duration, now: Duration) {
        when (host.standing(notice)) {
            Standing.Gone -> return leave(Leaving.AtOnce, now)
            Standing.Over -> return leave(Leaving.Hurried, now)
            Standing.Read -> if (wasUnread) return leave(Leaving.Hurried, now)
            Standing.Unread -> wasUnread = true
        }
        val current = form
        when (val asked = host.form(notice)) {
            Form.Nothing -> leave(Leaving.Hurried, now)
            Form.Wait -> {
                // The caret came to a card: it goes, and nothing covers what is being typed.
                if (current == null) waited += step
                if (current != null || waited >= FixedChoices.inAppNoticeTypingWait) leave(Leaving.Hurried, now)
            }
            Form.Neutral, Form.Full -> when {
                // The one before it still hangs there.
                current == null -> if (now >= heldUntil) present(notice, asked)
                current == asked -> Unit
                current == Form.Full -> leave(Leaving.AtOnce, now)
                else -> {
                    form = asked
                    host.change(notice, asked)
                }
            }
        }
    }

    private fun present(notice: InAppNotice, asked: Form) {
        form = asked
        card += 1
        host.present(card, notice, asked)
    }

    private fun begin(now: Duration) {
        wasUnread = false
        waited = Duration.ZERO
        // Nobody looked while nothing was there: that time is not this one's.
        lastLook = now
        tick(now)
    }

    private fun update(notice: InAppNotice, now: Duration) {
        val current = form ?: return
        wasUnread = false
        // Its words may no longer show here.
        if (host.form(notice) != current) return tick(now)
        host.change(notice, current)
        left = host.readingTime(notice)
    }

    /** A finger came down on the card, or let it go: then it is there a moment longer. */
    fun touch(isTouched: Boolean) {
        this.isTouched = isTouched
        if (!isTouched) left = maxOf(left, FixedChoices.inAppNoticeMinimum)
    }

    fun throwAway(now: Duration) {
        if (form != null) leave(Leaving.Thrown, now)
    }

    /** A tap, or a hold that grows into the chat: every card goes. Returns what to open. */
    fun open(now: Duration): InAppNotice? {
        val notice = queue.shown ?: return null
        queue.removeAll()
        leave(Leaving.Opened, now)
        return notice
    }

    /**
     * The window now shows private tabs, or is recorded ([hidesWords]), or no longer: a card with someone's words is off the screen in the same
     * turn, not at the next look, and without a fade.
     */
    fun screenChanged(hidesWords: Boolean, now: Duration) {
        if (hidesWords) host.dropLeaving()
        val notice = queue.shown ?: return
        if (form == Form.Full && host.form(notice) != Form.Full) leave(Leaving.AtOnce, now)
    }

    /** The window left the screen: nothing waits there for the return. */
    fun windowLeft(now: Duration) {
        visit += 1
        host.dropLeaving()
        queue.removeAll()
        leave(Leaving.AtOnce, now)
    }

    /** The card goes, and the next chat's comes. */
    private fun leave(how: Leaving, now: Duration) {
        if (form != null) {
            val movement = host.leave(how)
            heldUntil = if (how == Leaving.Time) now + minOf(movement, FixedChoices.inAppNoticeNextWait) else now
        }
        form = null
        hasArrived = false
        isTouched = false
        if (queue.next() != null) begin(now)
    }
}

/**
 * Whether the window is recorded, mirrored or shared (`WindowManager.addScreenRecordingCallback`). Until the system has said that it is not, it is:
 * only the neutral words may show.
 */
class ScreenRecording {
    var isCaptured = true
        private set

    private var isRegistered = false

    /** The window comes to the front: [register] returns the present state, or throws. */
    fun start(register: () -> Boolean) {
        val state = runCatching(register)
        isRegistered = state.isSuccess
        isCaptured = state.getOrDefault(true)
    }

    /** The system's callback. */
    fun changed(isRecorded: Boolean) {
        if (isRegistered) isCaptured = isRecorded
    }

    fun stop() {
        isRegistered = false
        isCaptured = true
    }
}

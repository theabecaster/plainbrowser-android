package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ID16
import kotlin.time.Duration

/**
 * What this process knows of the session (docs/plan/05, MS-054, 184 and 185). One thread at a time touches it. It asks nothing and writes nothing:
 * [LiveMessages] does, and comes here for what holds now.
 *
 * [number] rises with all that makes an older word of the server's worthless: a ban, a lift, an opened stream, a new reason to ask, another session, an
 * end. Every question is asked under a number. What the status says changes nothing when the number has risen since. What another request was refused
 * with changes nothing when there was good news since ([isOld]). Two things are final and always count: an end that names its reason, and a version that
 * is too old.
 */
internal class SessionState(private val version: ThisVersion) {
    var number = 0L
        private set
    var saved: SavedSession? = null
        private set
    /** Whether a window of Plain is on the screen. */
    var isInFront = false
        set(value) { field = value; refusedBehind = 0 }
    /** How often the server did not take the token since Plain went behind, and did not say why. */
    private var refusedBehind = 0
    /** The account's status is to be asked, and nobody has answered yet. */
    var isOwed = false
        private set
    /** The number of the last good news: before it, no refusal says how things are. */
    private var goodSince = 0L
    /** The server did not take these and did not say why. If the account is well, such a session is over. That lasts while the session is closed, and is asked when it opens again. */
    private val doubted = HashSet<SessionToken>()

    /** Before these the server wants no question from an account, on the phone's clock. Neither front and back nor another session of it shortens them. */
    class Named {
        var status: Duration? = null
        /** For the stream and for the queue that is read before it. */
        var stream: Duration? = null
    }

    private val named = HashMap<ID16, Named>()

    fun named(account: ID16): Named = named.getOrPut(account, ::Named)

    val isBanned get() = saved?.isBanned == true

    /** The one door of the stream: whether there may be one at this moment. */
    val mayStream get() = isInFront && !version.isTooOld && saved?.let { it.hasHandle && it.isEnrolled && !it.isBanned } == true

    /**
     * Behind, the status is not asked, so nobody learns why the token is refused, and each further try would only keep the phone awake. It ends when Plain
     * comes to the front, or when something is known of the session.
     */
    val isAtRest get() = refusedBehind >= MOST_BEHIND

    fun isOld(number: Long) = number < goodSince

    fun begin(session: SavedSession) = moveOn(session, isOwed = session.isBanned || session.token in doubted)

    /** The person or the next session has ended it. */
    fun end() = moveOn(null, isOwed = false)

    /** The server has taken the token for a stream: nothing is left to ask. */
    fun opened() = goodNews(saved)

    /** [isKnown]: the status itself said so, and there is no more to learn. */
    fun ban(rule: Int?, isKnown: Boolean) {
        saved?.let { doubted -= it.token }
        moveOn(saved?.copy(isBanned = true, rule = rule), isOwed = !isKnown)
    }

    /** There is a reason to ask that a question on its way cannot know of. */
    fun owe() {
        number++
        isOwed = true
    }

    fun doubt(token: SessionToken) {
        doubted += token
        if (saved?.token != token) return
        owe()
        if (!isInFront) refusedBehind++
    }

    enum class Learned { NOTHING, LIFTED, OVER }

    /** The status says that the account is well. */
    fun isWell(): Learned = when {
        saved?.token in doubted -> Learned.OVER
        isBanned -> Learned.LIFTED.also { goodNews(saved?.copy(isBanned = false, rule = null)) }
        else -> Learned.NOTHING.also { isOwed = false }
    }

    private fun goodNews(session: SavedSession?) {
        session?.let { doubted -= it.token }
        moveOn(session, isOwed = false)
        goodSince = number
    }

    private fun moveOn(session: SavedSession?, isOwed: Boolean) {
        number++
        saved = session
        this.isOwed = isOwed
        refusedBehind = 0
    }

    private companion object {
        /** One refusal can be a server that is just being changed. */
        const val MOST_BEHIND = 3
    }
}

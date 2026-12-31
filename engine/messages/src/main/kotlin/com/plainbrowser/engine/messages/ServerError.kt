package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesRetryAfterRange
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONObjectReader
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.StrictJSON
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Why this device's session is over, in the server's word. Without a word nobody knows, and nothing is said. */
enum class SessionEnd(val wireName: String) {
    /** The account's messages began anew on another device. */
    REPLACED("device_replaced"),
    REMOVED("device_removed"),
    DELETED("account_deleted");

    internal val asEndReason get() = EndReason.entries.first { it.wireName == wireName }

    companion object {
        fun named(wireName: String): SessionEnd? = entries.firstOrNull { it.wireName == wireName }
    }
}

/**
 * Why a request to Plain's server brought nothing (`APIError` of the iPhone; docs/plan/05, MS-041). It says a code and a number. What the server wrote
 * beside them, and what was asked, is in no text that this prints.
 */
sealed class ServerError(text: String) : Exception(text) {
    /** No network, a cut, a limit of time. What the request has done at the server is not known. */
    class NoAnswer : ServerError("no answer")

    /** Nobody is signed in here, so nothing was asked. */
    class NoToken : ServerError("no token")

    /** Plain is behind, and the server has refused this session's token again and again. Nothing was asked, and nothing is until Plain is in front ([SessionState.isAtRest]). */
    class AtRest : ServerError("at rest")

    /** The server has said yes, and what it said cannot be read. What it did, it did. */
    class Unreadable : ServerError("unreadable")

    /** The server said no. [wait]: how long it asks for, never longer than a day. */
    class Refused(val status: Int, val code: String, val wait: Duration?, val reason: SessionEnd?, private val body: ByteArray) : ServerError("$status") {
        /** What some refusals carry, for the step that needs it. Null when it is no object. */
        fun details(): JSONObjectReader? = readOrNull { JSONObjectReader(StrictJSON.parseWire(body)) }

        /**
         * What it says of the token that it refused. Without a reason that is [bare]: a request that met the end could not say, and a question about the token itself was answered. What cannot be
         * read, or calls itself a proof and does not say of whom or since when, says nothing.
         */
        internal fun word(bare: ProofWord): ProofWord = readOrNull {
            JSONObjectReader(StrictJSON.parseRefusal(body)).run {
                val reason = optional("reason", nullIsAbsent = true, ::string)
                val account = optional("account", nullIsAbsent = true, ::string)?.let(ID16::parse)
                val endedMs = optional("ended_ms", nullIsAbsent = true, ::int)
                when {
                    optional("proof", nullIsAbsent = true, ::bool) != true -> if (reason == null) bare else ProofWord.No
                    reason == SessionEnd.REPLACED.wireName && account != null && endedMs != null -> ProofWord.Proof(account, endedMs)
                    else -> ProofWord.CannotSay
                }
            }
        } ?: ProofWord.CannotSay

        /** It is about the token, and only then does [reason] say why the session is over. The same word beside another status or code says nothing of it. */
        internal val isOfToken get() = status == 401 && code == SESSION_INVALID
        /** It says nothing of an earlier try of the same request, which may have been done. */
        internal val isPutOff get() = status == 426 || status == 429
        internal val isBare get() = isOfToken && reason == null
    }

    val codeOrNull get() = (this as? Refused)?.code

    /** Whether the server may have done what was asked. Whoever asks again asks for the very same. */
    val isUnknown get() = this is NoAnswer || this is Unreadable || this is Refused && status >= 500

    /** Nothing is said about the thing itself: whoever needs it waits, and asks again. */
    val mustWait get() = isUnknown || this is Refused && (status == 401 || status == 429)

    /** The server's own word that there is no such thing. No other refusal is an answer about what was asked for: a 404 without that word, or a 403, may come from anything on the way. */
    val isNone get() = this is Refused && status == 404 && code == "not_found"

    /** The next question gets no other answer, whatever it is about: nothing answers, or what refuses knows nothing of the thing itself. */
    val isOfAll get() = when (this) {
        is Unreadable -> false
        is Refused -> mustWait || code == "http_$status" || code == "device_required"
        else -> true
    }

    /** What a person is told. */
    val shown: MessagesError
        get() = when (this) {
            is NoAnswer -> MessagesError.Offline
            is NoToken, is AtRest -> MessagesError.NotSignedIn
            is Unreadable -> MessagesError.Server("decode")
            is Refused -> when (code) {
                SESSION_INVALID -> MessagesError.NotSignedIn
                "no_account" -> MessagesError.NoAccount
                "not_found" -> MessagesError.NotFound
                "forbidden", "not_allowed", "not_member" -> MessagesError.NotAllowed
                "rate_limited", "quota" -> MessagesError.RateLimited(wait ?: 60.seconds)
                UPGRADE_REQUIRED -> MessagesError.UpdateRequired
                ACCOUNT_BANNED -> MessagesError.Banned
                "invite_required" -> MessagesError.InviteRequired
                "invite_invalid" -> MessagesError.InviteInvalid
                "reauth_required" -> MessagesError.ReauthRequired
                // Something can be done about these two: another address, or later.
                "email_send_failed", "email_unavailable" -> MessagesError.Server(code)
                else -> if (status >= 500) MessagesError.Offline else MessagesError.Server(code)
            }
        }

    companion object {
        const val SESSION_INVALID = "session_invalid"
        const val ACCOUNT_BANNED = "account_banned"
        const val UPGRADE_REQUIRED = "upgrade_required"
        // What Swift reads as a number of seconds. Kotlin's own reading takes spaces around it, and "5f".
        private val NUMBER = Regex("""[+-]?([0-9]+\.?[0-9]*|\.[0-9]+)([eE][+-]?[0-9]+)?""")
        private val SIXTEENS = Regex("""[+-]?0[xX][0-9a-fA-F]+""")

        /** What a status outside 200 to 299 says. A body that is no refusal of Plain's server leaves the status alone as its code. */
        fun of(answer: ApiAnswer): Refused = of(answer.status, answer.body, answer.head.header("Retry-After"))

        /** What this process says by itself once the server has said it. */
        internal fun tooOld() = Refused(426, UPGRADE_REQUIRED, null, null, ByteArray(0))

        internal fun of(status: Int, body: ByteArray, retryAfter: String?): Refused {
            val json = readOrNull { StrictJSON.parseRefusal(body) }
            val wait = json?.member("retry_after_s")
            // One member of the wrong kind, and the head is none: its code does not count either.
            val code = (json?.member("error") as? JSONValue.Text)?.text?.takeIf { wait == null || wait == JSONValue.Null || number(wait) != null }
            val seconds = (if (code != null) wait?.let(::number) else null) ?: retryAfter?.let(::number)
            val reason = (json?.member("reason") as? JSONValue.Text)?.text?.let(SessionEnd::named)
            return Refused(status, code ?: "http_$status", seconds?.let(::wait), reason, body)
        }

        private fun number(text: String): Double? = if (NUMBER.matches(text)) text.toDouble() else if (SIXTEENS.matches(text)) "${text}p0".toDouble() else null

        private fun number(value: JSONValue): Double? = when (value) {
            is JSONValue.Whole -> value.number.toDouble()
            is JSONValue.OtherNumber -> value.text.toDouble()
            else -> null
        }

        /** Never before now, never after a day; what is no number of seconds is no wait. */
        private fun wait(seconds: Double): Duration? = if (seconds.isFinite()) seconds.seconds.coerceIn(FixedChoices.messagesRetryAfterRange) else null

        private inline fun <T> readOrNull(read: () -> T): T? = try { read() } catch (_: MessagesRefusal) { null }
    }
}

/** What went wrong, for a person (`MessagesError` of the iPhone). The words are the interface's. */
sealed interface MessagesError {
    data object NotSignedIn : MessagesError
    data object Offline : MessagesError
    data object NoAccount : MessagesError
    data object NotFound : MessagesError
    data object NotAllowed : MessagesError
    data class RateLimited(val wait: Duration) : MessagesError
    data object UpdateRequired : MessagesError
    data object Banned : MessagesError
    data object InviteRequired : MessagesError
    data object InviteInvalid : MessagesError
    data object ReauthRequired : MessagesError

    /** A code that has no words of its own. It comes from the server, so it is not printed. */
    data class Server(val code: String) : MessagesError { override fun toString() = "Server" }
}

package com.plainbrowser.core.messagescore

/** An answer to a countdown: a reaction with a fixed emoji (MS-608). */
enum class CountdownAnswer(val wireName: String, val emoji: String) {
    In("in", "\uD83D\uDC4D"), Late("late", "\u23F3"), Out("out", "\uD83D\uDC4E");

    val asksForReminder: Boolean get() = this != Out
}

/**
 * What a body says of a countdown. A member of the wrong shape takes only the countdown away, never the message. All of it is read from a body
 * that [BodyReader] took, so there are no fractions in it.
 */
object CountdownBody {
    const val MIN_SECONDS: ULong = 60u
    const val MAX_SECONDS: ULong = 14_400u
    const val EXTEND_SECONDS: ULong = 300u
    const val MAX_EXTENSIONS = 3
    const val MEMBER = "countdown"
    const val CHANGE = "countdown_change"
    const val ANSWER = "answer"

    /** @property line how many units at the end of the text say the same for older builds */
    data class Countdown(val durationS: ULong, val line: Int?) { override fun toString() = "Countdown" }

    sealed class Change {
        abstract val target: ID16
        final override fun toString(): String = javaClass.simpleName

        data class Extend(override val target: ID16) : Change()
        data class Cancel(override val target: ID16) : Change()
    }

    fun countdown(json: JSONValue): Countdown? {
        // One message never starts a countdown and changes another.
        if ((!isKind(json, BodyKind.Text) && !isKind(json, BodyKind.Card)) || json.member(CHANGE) != null) return null
        val start = json.member(MEMBER) ?: return null
        val duration = (start.member("duration_s") as? JSONValue.Whole)?.number?.takeIf { it in MIN_SECONDS..MAX_SECONDS } ?: return null
        val line = start.member("line") ?: return Countdown(duration, null)
        return (line as? JSONValue.Whole)?.number?.takeIf { it in 2uL..64uL }?.let { Countdown(duration, it.toInt()) }
    }

    /** Whether the message also answers the countdown it names is for the caller, who has the envelope. */
    fun change(json: JSONValue): Change? {
        if (!isKind(json, BodyKind.Text) || listOf("mentions", MessageMentions.MEMBER, MEMBER).any { json.member(it) != null }) return null
        val change = json.member(CHANGE) ?: return null
        val target = (change.member("target") as? JSONValue.Text)?.let { ID16.parse(it.text) } ?: return null
        val add = change.member("add_s")
        val cancel = change.member("cancel")
        return when {
            add == JSONValue.Whole(EXTEND_SECONDS) && cancel == null -> Change.Extend(target)
            cancel == JSONValue.Bool(true) && add == null -> Change.Cancel(target)
            else -> null
        }
    }

    /** Any reaction with an emoji of [CountdownAnswer] answers, from a menu too; one whose member `answer` says something else does not. */
    fun answer(json: JSONValue, emoji: String, remove: Boolean): CountdownAnswer? {
        if (remove || !isKind(json, BodyKind.Reaction)) return null
        val answer = CountdownAnswer.entries.firstOrNull { it.emoji == emoji } ?: return null
        val said = json.member(ANSWER) ?: return answer
        return answer.takeIf { said == JSONValue.Text(it.wireName) }
    }

    /** The text that people see: without the [line] at its end, when that is one. */
    fun display(text: String, line: Int?, characters: GraphemeSegmenter): String {
        if (line == null || line >= text.length || line < LINE_START.length) return text
        val tail = text.substring(text.length - line)
        // The watch has to be a character by itself: with a U+FE0F after it a person typed it.
        val isLine = tail.startsWith(LINE_START) && characters.end(tail, 1) == LINE_START.length
        return if (isLine) text.substring(0, text.length - line) else text
    }

    /** What a sender adds for builds without countdowns. */
    fun line(words: String): String = "$LINE_START $words"

    /** The name of a countdown for its reminder, its card and the server, which learns nothing else from it. */
    fun key(conversation: ID16, sender: ID16, clientID: ID16): String {
        val name = ByteWriter().apply { label("plain.countdown.v1"); id(conversation); id(sender); id(clientID) }.data
        return Base64URL.encode(Crypto.sha256(name).raw.copyOf(16))
    }

    private const val LINE_START = "\n\u23F1"
    private fun isKind(json: JSONValue, kind: BodyKind) = json.member("t") == JSONValue.Text(kind.wireName)
}

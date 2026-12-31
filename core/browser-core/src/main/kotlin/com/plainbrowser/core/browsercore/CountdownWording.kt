package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * An answer to a countdown: a reaction with a fixed emoji.
 *
 * @property id as it is sent.
 * @property emoji what an old build shows as a reaction. The screen reader never says it.
 */
enum class CountdownAnswer(val id: String, val emoji: String) {
    Going("in", "👍"), Late("late", "⏳"), Out("out", "👎")
}

/**
 * The words of countdowns. Time, names and the way a language joins names come from outside; nothing here reads a clock.
 *
 * A text made of several of our words is put together here, so it takes [Localized.read]'s lookup.
 */
object CountdownWording {
    enum class Phase { Running, Ended, Cancelled, Replaced }

    /** Someone's answer, by the name that the chat shows for them. [isMe]: this account's own, which is said apart ([yourAnswer]). */
    data class Answered(val name: String, val answer: CountdownAnswer, val isMe: Boolean = false) {
        override fun toString() = "Answered($answer)"
    }

    /** A preset as the menus say it: "5 min", "1 hour". */
    fun duration(length: Duration): Localized {
        val minutes = length.inWholeMinutes.toInt()
        return when {
            minutes == 60 -> Localized("1 hour")
            minutes > 60 && minutes % 60 == 0 -> Localized("%lld hours", minutes / 60)
            else -> Localized("%lld min", minutes)
        }
    }

    /** What a countdown sent with nothing typed says, on every phone: "On in 20 min". */
    fun emptyText(length: Duration): Localized = Localized("On in %@", duration(length))

    val countdown = Localized("Countdown")
    val now = Localized("Now")
    val addFive = Localized("+5 Min")
    val cancel = Localized("Cancel Countdown")
    val nudge = Localized("Nudge")
    val answers = Localized("Answers")
    val removeCountdown = Localized("Remove Countdown")
    val endedAnnouncement = Localized("Countdown ended")

    /** The words of the messages that change a countdown: what every phone reads, old builds too. */
    val addedFive = Localized("+5 min")
    val cancelled = Localized("Cancelled the countdown")

    /** The word on an answer's button, after its emoji. */
    fun answer(answer: CountdownAnswer): Localized = when (answer) {
        CountdownAnswer.Going -> Localized("I'm in")
        CountdownAnswer.Late -> Localized("Late")
        CountdownAnswer.Out -> Localized("Can't")
    }

    /** Someone else's answer, said after their name: the buttons speak in the person's own voice. */
    private fun answerOfAnother(answer: CountdownAnswer): Localized = when (answer) {
        CountdownAnswer.Going -> Localized("In")
        CountdownAnswer.Late -> Localized("Late")
        CountdownAnswer.Out -> Localized("countdown.answer.theyCant")
    }

    /** "Your answer: I'm in". */
    fun yourAnswer(answer: CountdownAnswer): Localized = Localized("Your answer: %@", answer(answer))

    private fun firstName(name: String) = name.splitAt { it == " " }.firstOrNull().orEmpty()

    /** The one-time line over the first countdown a person can answer: who started it, and that the buttons are theirs to tap. */
    fun intro(sender: String): Localized {
        val first = firstName(sender)
        return if (first.isEmpty()) Localized("A countdown started. Tap one to answer.") else Localized("%@ started a countdown. Tap one to answer.", first)
    }

    /** The screen reader's name for the three buttons together. */
    fun answersGroup(sender: String): Localized {
        val first = firstName(sender)
        return if (first.isEmpty()) Localized("Answer to the countdown") else Localized("Answer to %@'s countdown", first)
    }

    /** Why Countdown is dimmed in the composer: whose countdown runs here and its time left; without a name while it is not known. */
    fun othersRunning(name: String, remaining: Duration): Localized {
        val first = firstName(name)
        return if (first.isEmpty()) Localized("%@ left", clock(remaining)) else Localized("%@ · %@ left", first, clock(remaining))
    }

    /** The time left on the bubble: "18:42", "1:05:00" from an hour on. A second that has begun counts. The digits are 0 to 9 in every language. */
    fun clock(remaining: Duration): String {
        val total = roundedUp(remaining, 1.seconds)
        fun two(number: Long) = number.toString().padStart(2, '0')
        val minutes = total / 60 % 60
        return if (total >= 3600) "${total / 3600}:${two(minutes)}:${two(total % 60)}" else "$minutes:${two(total % 60)}"
    }

    private fun roundedUp(length: Duration, unit: Duration): Long {
        val part = unit.inWholeNanoseconds
        val whole = length.coerceAtLeast(Duration.ZERO).inWholeNanoseconds
        return whole / part + if (whole % part > 0) 1 else 0
    }

    /** What the screen reader says for a countdown: "Countdown, 18 minutes left". */
    fun spoken(phase: Phase, end: Instant, now: Instant): Localized {
        val left = end - now
        return when {
            phase == Phase.Cancelled -> Localized("Countdown cancelled")
            phase == Phase.Replaced -> Localized("Countdown replaced")
            left <= Duration.ZERO && -left < FixedChoices.messagesCountdownSettle -> Localized("Countdown, now")
            left <= Duration.ZERO || phase == Phase.Ended -> Localized("Countdown ended")
            left < 1.minutes -> Localized("Countdown, less than a minute left")
            left == 1.minutes -> Localized("Countdown, 1 minute left")
            else -> Localized("Countdown, %lld minutes left", roundedUp(left, 1.minutes).toInt())
        }
    }

    /**
     * The settled record under the text: "Ended 9:20 PM · Ana, Leo in".
     *
     * @param endedAt the time of its end as the phone writes it, in the zone it shows.
     */
    fun record(phase: Phase, endedAt: String, answers: List<Answered>, read: (Localized) -> String): String = when (phase) {
        Phase.Cancelled -> read(Localized("Cancelled"))
        Phase.Replaced -> read(Localized("Replaced"))
        Phase.Running, Phase.Ended -> {
            val going = answers.filter { it.answer == CountdownAnswer.Going }.joinToString(", ") { it.name }
            val ended = read(Localized("Ended %@", endedAt))
            if (going.isEmpty()) ended else ended + " · " + read(Localized("%@ in", going))
        }
    }

    /** The answers for the screen reader, by name, each once: "Ana Reyes: In, Leo Park: Late". */
    fun answersByName(answers: List<Answered>, read: (Localized) -> String): String =
        answers.filter { !it.isMe }.joinToString(", ") { "${it.name}: ${read(answerOfAnother(it.answer))}" }

    /**
     * The row of answers for the screen reader: "Ana and Leo in, Sam late".
     *
     * @param join a list of names as the person's language writes it.
     */
    fun answersSpoken(answers: List<Answered>, join: (List<String>) -> String, read: (Localized) -> String): String =
        CountdownAnswer.entries.mapNotNull { kind ->
            val names = answers.filter { it.answer == kind && !it.isMe }.map { it.name }.ifEmpty { return@mapNotNull null }.let(join)
            read(
                when (kind) {
                    CountdownAnswer.Going -> Localized("%@ in", names)
                    CountdownAnswer.Late -> Localized("%@ late", names)
                    CountdownAnswer.Out -> Localized("%@ can't", names)
                },
            )
        }.joinToString(", ")
}

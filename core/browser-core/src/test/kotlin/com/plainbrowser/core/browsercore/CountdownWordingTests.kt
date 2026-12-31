package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The words of countdowns: the cases of CountdownViewTests and CountdownSeenFacesTests that are about words. */
class CountdownWordingTests {
    private val now = Instant.fromEpochSeconds(1_790_000_000)
    private val end = now + 18.minutes
    private val ana = CountdownWording.Answered("Ana Reyes", CountdownAnswer.Going)
    private val leo = CountdownWording.Answered("Leo Park", CountdownAnswer.Late)
    private val me = CountdownWording.Answered("Abby", CountdownAnswer.Going, isMe = true)
    private val inEnglish: (Localized) -> String = { need(english(it)) }
    private val inSpanish: (Localized) -> String = { need(spanish(it)) }

    private fun spoken(at: Instant, phase: CountdownWording.Phase = CountdownWording.Phase.Running) = english(CountdownWording.spoken(phase, end, at))

    @Test fun voiceOverLabel() {
        assertEquals("Countdown, 18 minutes left", spoken(now))
        assertEquals("Countdown, 2 minutes left", spoken(now + (1080 - 61).seconds))
        assertEquals("Countdown, less than a minute left", spoken(now + (1080 - 30).seconds))
        assertEquals("Countdown, now", spoken(now + 1081.seconds))
        assertEquals("Countdown ended", spoken(now + 1080.seconds + 16.minutes))
        assertEquals("Countdown cancelled", spoken(now, CountdownWording.Phase.Cancelled))
    }

    @Test fun answersSpoken() {
        assertEquals("Ana Reyes in, Leo Park late", CountdownWording.answersSpoken(listOf(ana, leo), { it.joinToString(" and ") }, inEnglish))
    }

    @Test fun clock() {
        assertEquals("18:42", CountdownWording.clock(1122.seconds))
        assertEquals("1:05:00", CountdownWording.clock(3900.seconds))
        assertEquals("0:01", CountdownWording.clock(200.milliseconds))
        assertEquals("5 min", english(CountdownWording.duration(300.seconds)))
        assertEquals("1 hour", english(CountdownWording.duration(3600.seconds)))
        assertEquals("On in 20 min", english(CountdownWording.emptyText(1200.seconds)))
    }

    /** The time comes written: the zone is the caller's. */
    @Test fun endedTimeFollowsZone() {
        fun record(answers: List<CountdownWording.Answered>, phase: CountdownWording.Phase = CountdownWording.Phase.Ended) =
            CountdownWording.record(phase, "9:20 PM", answers, inEnglish)
        assertEquals("Ended 9:20 PM · Ana Reyes in", record(listOf(ana, leo)))
        assertEquals("Ended 9:20 PM · Ana Reyes, Abby in", record(listOf(ana, me)))
        assertEquals("Ended 9:20 PM", record(listOf(leo)))
        assertEquals("Cancelled", record(listOf(ana), CountdownWording.Phase.Cancelled))
        assertEquals("Replaced", record(listOf(ana), CountdownWording.Phase.Replaced))
    }

    @Test fun buttonsCarryEmojiAndWords() {
        assertEquals(listOf("I'm in", "Late", "Can't"), CountdownAnswer.entries.map { english(CountdownWording.answer(it)) })
        assertEquals(listOf("👍", "⏳", "👎"), CountdownAnswer.entries.map { it.emoji })
        assertEquals(listOf("in", "late", "out"), CountdownAnswer.entries.map { it.id })
    }

    @Test fun introLineOverTheButtons() {
        assertEquals("Answer to Ana's countdown", english(CountdownWording.answersGroup("Ana Reyes")))
        assertEquals("Answer to the countdown", english(CountdownWording.answersGroup("")))
        assertEquals("A countdown started. Tap one to answer.", english(CountdownWording.intro("")))
        assertEquals("Ana started a countdown. Tap one to answer.", english(CountdownWording.intro(" Ana Reyes")))
    }

    @Test fun othersRunningWording() {
        assertEquals("Ana · 18:32 left", english(CountdownWording.othersRunning("Ana Reyes", 18.minutes + 32.seconds)))
        assertEquals("1:05:00 left", english(CountdownWording.othersRunning("", 65.minutes)))
    }

    /** "Ana Reyes: In", never "thumbs up"; the person is never named. */
    @Test fun voiceOverSaysTheAnswers() {
        assertEquals("Ana Reyes: In, Leo Park: Late", CountdownWording.answersByName(listOf(ana, me, leo), inEnglish))
        assertEquals("Your answer: I'm in", english(CountdownWording.yourAnswer(CountdownAnswer.Going)))
    }

    // Android's own: the edges, and Spanish.

    @Test fun theEdgesOfTime() {
        assertEquals("0:00", CountdownWording.clock(Duration.ZERO))
        assertEquals("0:00", CountdownWording.clock((-5).seconds))
        assertEquals("0:01", CountdownWording.clock(1.nanoseconds))
        assertEquals("59:59", CountdownWording.clock(3599.seconds))
        assertEquals("1:00:00", CountdownWording.clock(3599.seconds + 1.nanoseconds))
        assertEquals("25:00:09", CountdownWording.clock(25.hours + 9.seconds))
        assertEquals("Countdown, 1 minute left", spoken(end - 1.minutes))
        assertEquals("Countdown, 2 minutes left", spoken(end - 1.minutes - 1.nanoseconds))
        assertEquals("Countdown, less than a minute left", spoken(end - 1.nanoseconds))
        assertEquals("Countdown, now", spoken(end))
        assertEquals("Countdown, now", spoken(end, CountdownWording.Phase.Ended))
        assertEquals("Countdown ended", spoken(end + FixedChoices.messagesCountdownSettle))
        assertEquals("Countdown ended", spoken(end + FixedChoices.messagesCountdownSettle, CountdownWording.Phase.Ended))
        assertEquals("Countdown replaced", spoken(now, CountdownWording.Phase.Replaced))
        assertEquals("2 hours", english(CountdownWording.duration(2.hours)))
        assertEquals("90 min", english(CountdownWording.duration(90.minutes)))
    }

    @Test fun everyKindOfAnswer() {
        val sam = CountdownWording.Answered("Sam", CountdownAnswer.Out)
        val eva = CountdownWording.Answered("Eva", CountdownAnswer.Going)
        val all = listOf(sam, ana, me, eva, leo)
        val join: (List<String>) -> String = { it.joinToString(" and ") }
        assertEquals("Ana Reyes and Eva in, Leo Park late, Sam can't", CountdownWording.answersSpoken(all, join, inEnglish))
        assertEquals("Sam: Can't, Ana Reyes: In, Eva: In, Leo Park: Late", CountdownWording.answersByName(all, inEnglish))
        assertEquals("", CountdownWording.answersSpoken(listOf(me), join, inEnglish))
        assertEquals("", CountdownWording.answersByName(listOf(me), inEnglish))
    }

    /** The answers of others are not said in the person's own voice. */
    @Test fun inSpanishToo() {
        val sam = CountdownWording.Answered("Sam", CountdownAnswer.Out)
        val own = need(spanish(CountdownWording.answer(CountdownAnswer.Out)))
        val theirs = CountdownWording.answersByName(listOf(sam), inSpanish).removePrefix("Sam: ")
        expect(own != theirs && theirs.isNotEmpty() && "countdown" !in theirs, "$own / $theirs")
        expect("18" in need(spanish(CountdownWording.spoken(CountdownWording.Phase.Running, end, now))))
    }

    @Test fun noNameIsWrittenOut() = assertEquals("Answered(Going)", ana.toString())
}

package com.plainbrowser.ui.designsystem

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Test

/** When a toast is felt and heard (Toast.swift, `speak`): after a message's card, and in place of its own kind. */
class ToastVoiceTests {
    private val stage = TestStage()
    private val later = TestLater(stage)
    private val floor = SpeechFloor(stage::now)
    private val said = mutableListOf<String>()
    private var isRead = false
    private val voice = ToastVoice(floor, later) { isRead }

    private fun say(words: String) = voice.speak(words) { said += words }

    @Test fun itSpeaksAtOnceWhereNobodyDoes() {
        say("Tab closed")
        assertEquals(listOf("Tab closed"), said)
        assertEquals(stage.time + 400.milliseconds.inWholeNanoseconds, floor.until)
    }

    @Test fun itSpeaksAfterAMessagesCard() {
        floor.take(200.milliseconds)
        say("Tab closed")
        assertEquals(emptyList<String>(), said)
        later.pass(199.milliseconds)
        assertEquals(emptyList<String>(), said)
        later.pass(1.milliseconds)
        assertEquals(listOf("Tab closed"), said)
    }

    @Test fun itWaitsForACardThatCameMeanwhile() {
        floor.take(200.milliseconds)
        say("Tab closed")
        later.pass(100.milliseconds)
        floor.take(1.seconds)
        later.pass(900.milliseconds)
        assertEquals(emptyList<String>(), said)
        later.pass(100.milliseconds)
        assertEquals(listOf("Tab closed"), said)
    }

    @Test fun itsOwnKindReplacesWhatItSaid() {
        say("One")
        say("Two")
        assertEquals("the screen shows Two already", listOf("One", "Two"), said)
    }

    @Test fun onlyTheLastOfThoseThatWaitSpeaks() {
        floor.take(200.milliseconds)
        say("One")
        say("Two")
        later.pass(1.seconds)
        assertEquals(listOf("Two"), said)
    }

    /** After it waited, the floor is its own: the next replaces it at once. */
    @Test fun afterItWaitedTheFloorIsItsOwn() {
        floor.take(200.milliseconds)
        say("One")
        later.pass(200.milliseconds)
        say("Two")
        assertEquals(listOf("One", "Two"), said)
    }

    @Test fun readAloudItTakesAsLongAsItsWords() {
        isRead = true
        say("1234567890")
        assertEquals(stage.time + 1700.milliseconds.inWholeNanoseconds, floor.until)
    }
}

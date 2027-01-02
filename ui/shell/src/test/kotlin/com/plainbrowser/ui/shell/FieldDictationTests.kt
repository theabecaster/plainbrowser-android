package com.plainbrowser.ui.shell

import com.plainbrowser.platform.android.OnPhoneSpeech
import com.plainbrowser.platform.android.OnPhoneSpeech.Download
import com.plainbrowser.platform.android.SpeechAnswer
import com.plainbrowser.platform.android.SpeechEnd
import com.plainbrowser.platform.android.SpeechListener
import com.plainbrowser.ui.shell.DictationDoor.Verdict
import com.plainbrowser.ui.shell.DictationNotice.LanguageComes
import com.plainbrowser.ui.shell.DictationNotice.Off
import com.plainbrowser.ui.shell.DictationNotice.Unavailable
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone's FieldDictationTests and the rules of DictationAskAgainTests, with a recogniser and a clock of their own; and what only Android has: a language that is still to come. */
class FieldDictationTests {
    private val time = TestTimeSource()
    private val waits = mutableListOf<Pair<kotlin.time.TimeMark, () -> Unit>>()

    private fun after(wait: Duration, act: () -> Unit): () -> Unit {
        val item = time.markNow() + wait to act
        waits += item
        return { waits -= item }
    }

    /** In steps, so that each wait ends at its own time. */
    private fun pass(whole: Duration) {
        repeat((whole / STEP).toInt()) {
            time += STEP
            waits.filter { it.first.hasPassedNow() }.forEach { if (waits.remove(it)) it.second() }
        }
    }

    private inner class Phone : OnPhoneSpeech {
        var languages: SpeechAnswer? = SpeechAnswer.Languages(listOf("en-US", "es-ES"), emptyList(), emptyList())
        var asked = 0
        var answer: ((SpeechAnswer) -> Unit)? = null
        val downloads = mutableListOf<Pair<String, (Download) -> Unit>>()
        val listened = mutableListOf<String>()
        lateinit var to: SpeechListener
        var goesOn = 0
        var ends = 0
        val dropped = mutableListOf<String>()

        override fun ask(answer: (SpeechAnswer) -> Unit): () -> Unit {
            asked++
            this.answer = answer
            languages?.let(answer)
            return { dropped += "ask" }
        }

        override fun download(language: String, answer: (Download) -> Unit): () -> Unit {
            downloads += language to answer
            return { dropped += "download" }
        }

        override fun listen(language: String, to: SpeechListener): OnPhoneSpeech.Listening {
            listened += language
            this.to = to
            return object : OnPhoneSpeech.Listening {
                override fun goOn() { goesOn++ }
                override fun end() { ends++ }
            }
        }
    }

    private val phone = Phone()
    private val events = mutableListOf<Any>()
    private var changes = 0
    private var verdict: Verdict? = Verdict.Allowed
    private var asksFirst = false
    private lateinit var answerDoor: (Verdict) -> Unit
    private lateinit var question: DictationDoor.Question
    private var isStopSeen = true

    private val window = object : DictationWindow {
        override fun changed() { changes++ }
        override val showsStop get() = isStopSeen
        override fun heard(text: String) { events += text }
        override fun tell(notice: DictationNotice) { events += notice }
        override fun nudge() { events += "nudge" }
        override fun endedByItself() { events += "ended" }
        override fun allowed() { events += "allowed" }
    }
    private var language = Locale.US
    private val dictation = FieldDictation(phone, { question, answer ->
        this.question = question
        if (asksFirst) assertTrue(question.mayCome())
        answerDoor = {
            question.isOver()
            answer(it)
        }
        verdict?.let(answerDoor)
    }, window, { language }, time, ::after).also { it.inUse(true) }

    private fun missing() = SpeechAnswer.Languages(emptyList(), emptyList(), listOf("en-US"))
    private fun coming() = SpeechAnswer.Languages(emptyList(), listOf("en-US"), emptyList())

    private fun listens(): FieldDictation {
        dictation.look()
        dictation.tap()
        assertTrue(dictation.isListening)
        return dictation
    }

    // --- What the phone can do ---

    @Test fun aPhoneWithoutARecogniserHasNoMicrophone() {
        phone.languages = SpeechAnswer.None
        dictation.look()
        assertEquals(Microphone.None, dictation.sign)
    }

    @Test fun aLanguageThatNobodyRecognisesHasNone() {
        language = Locale.forLanguageTag("qu-PE")
        dictation.look()
        assertEquals(Microphone.None, dictation.sign)
    }

    @Test fun aNoIsAskedAgainAndAYesNeverIs() {
        phone.languages = SpeechAnswer.None
        dictation.look()
        phone.languages = coming()
        dictation.look()
        assertEquals(Microphone.Resting, dictation.sign)
        assertEquals(2, phone.asked)
        phone.languages = SpeechAnswer.Languages(listOf("en-US"), emptyList(), emptyList())
        dictation.look()
        dictation.look()
        assertEquals("once more for the download, and no more", 3, phone.asked)
        assertFalse(dictation.isLanguageComing)
    }

    @Test fun aPhoneThatDoesNotAnswerShowsTheMicrophoneAndTheTapFindsOut() {
        phone.languages = null
        dictation.look()
        assertEquals(Microphone.None, dictation.sign)
        pass(2.seconds)
        assertEquals(Microphone.Resting, dictation.sign)
        dictation.tap()
        assertEquals("in the person's own language", listOf("en-US"), phone.listened)
    }

    @Test fun anAnswerThatCameLateStillCountsAndOneOfBeforeDoesNot() {
        phone.languages = null
        dictation.look()
        val first = phone.answer!!
        pass(2.seconds)
        first(missing())
        dictation.look()
        val second = phone.answer!!
        second(coming())
        assertTrue(dictation.isLanguageComing)
        first(SpeechAnswer.None)
        assertEquals(Microphone.Resting, dictation.sign)
    }

    @Test fun theNearestLanguageListens() {
        language = Locale.forLanguageTag("es-MX")
        listens()
        assertEquals(listOf("es-ES"), phone.listened)
    }

    // --- A language that is still to come ---

    @Test fun theFirstTapBringsTheLanguageAndAsksForNoMicrophone() {
        phone.languages = missing()
        verdict = null
        dictation.look()
        dictation.tap()
        assertEquals(listOf<Any>(LanguageComes), events)
        assertEquals("en-US", phone.downloads.single().first)
        assertFalse(dictation.isListening)
        assertTrue(dictation.isLanguageComing)
        assertFalse("the door was not asked", ::answerDoor.isInitialized)
        phone.languages = coming()
        dictation.tap()
        assertEquals("said at each tap, and brought once", listOf<Any>(LanguageComes, LanguageComes), events)
        assertEquals(1, phone.downloads.size)
        phone.downloads.single().second(Download.Done)
        assertFalse(dictation.isLanguageComing)
        assertEquals("nothing is said of it", 2, events.size)
        verdict = Verdict.Allowed
        dictation.tap()
        assertTrue(dictation.isListening)
    }

    @Test fun aDownloadThatFailsIsSaidAndTriedAgainAtTheNextTap() {
        phone.languages = missing()
        dictation.look()
        dictation.tap()
        phone.downloads.single().second(Download.Failed)
        assertEquals(listOf<Any>(LanguageComes, Unavailable), events)
        assertFalse(dictation.isLanguageComing)
        dictation.tap()
        assertEquals(2, phone.downloads.size)
    }

    @Test fun aDownloadThatFailsAfterTheFieldWasUsedOtherwiseSaysNothing() {
        phone.languages = missing()
        dictation.look()
        dictation.tap()
        dictation.stop()
        phone.downloads.single().second(Download.Failed)
        assertEquals(listOf<Any>(LanguageComes), events)
        assertFalse(dictation.isLanguageComing)
    }

    @Test fun aDownloadThatDiesUnheardIsNotUnderWayForEver() {
        phone.languages = missing()
        dictation.look()
        dictation.tap()
        dictation.look()
        assertFalse(dictation.isLanguageComing)
        assertEquals(Microphone.Resting, dictation.sign)
        phone.languages = coming()
        dictation.look()
        phone.languages = null
        dictation.look()
        pass(2.seconds)
        assertFalse("nor where the service says nothing any more", dictation.isLanguageComing)
    }

    @Test fun aDownloadOfWhichNothingIsHeardIsLookedAtAgain() {
        phone.languages = missing()
        dictation.look()
        dictation.tap()
        val asked = phone.asked
        phone.downloads.single().second(Download.Unheard)
        assertEquals(asked + 1, phone.asked)
        assertFalse(dictation.isLanguageComing)
        assertEquals(listOf<Any>(LanguageComes), events)
    }

    @Test fun aTapThatWaitsForTheAnswerIsDroppedByWhatThePersonDoesNext() {
        phone.languages = missing()
        dictation.look()
        phone.languages = null
        dictation.tap()
        dictation.stop()
        phone.answer!!(SpeechAnswer.Languages(listOf("en-US"), emptyList(), emptyList()))
        assertFalse(dictation.isListening)
        assertTrue(events.isEmpty())
    }

    /** The language is there before the phone has answered the second tap, and the third one listens: that answer begins nothing more. */
    @Test fun aTapThatWaitedIsUsedUpByTheNextOne() {
        phone.languages = missing()
        dictation.look()
        dictation.tap()
        phone.languages = null
        dictation.tap()
        phone.downloads.single().second(Download.Done)
        dictation.tap()
        assertEquals(1, phone.listened.size)
        phone.answer!!(SpeechAnswer.Languages(listOf("en-US"), emptyList(), emptyList()))
        assertEquals(1, phone.listened.size)
        assertTrue(dictation.isListening)
    }

    @Test fun anotherLookDoesNotLoseTheTap() {
        phone.languages = missing()
        dictation.look()
        phone.languages = null
        dictation.tap()
        val asked = phone.asked
        dictation.look()
        assertEquals("one question at a time", asked, phone.asked)
        phone.answer!!(SpeechAnswer.Languages(listOf("en-US"), emptyList(), emptyList()))
        assertTrue(dictation.isListening)
    }

    @Test fun aLanguageThatIsGoneIsBroughtByTheTap() {
        listens()
        phone.to.ended(SpeechEnd.LanguageMissing)
        assertFalse(dictation.isListening)
        assertEquals(listOf<Any>(LanguageComes), events)
        assertEquals(1, phone.downloads.size)
    }

    // --- May it listen ---

    @Test fun aSwitchThatIsOffIsSaidAtEveryTap() {
        verdict = Verdict.Off
        dictation.look()
        dictation.tap()
        dictation.tap()
        assertEquals(listOf<Any>(Off, Off), events)
        verdict = Verdict.Restricted
        dictation.tap()
        assertEquals(DictationNotice.Restricted, events.last())
        assertTrue(phone.listened.isEmpty())
    }

    @Test fun aNoJustGivenSaysNothingMore() {
        asksFirst = true
        verdict = Verdict.Refused
        dictation.look()
        dictation.tap()
        assertFalse(dictation.isListening)
        assertTrue(events.isEmpty())
    }

    @Test fun theFirstAllowListensThoughTheFieldClosedUnderTheQuestion() {
        asksFirst = true
        verdict = null
        dictation.look()
        dictation.tap()
        dictation.closes()
        answerDoor(Verdict.Allowed)
        assertEquals(listOf<Any>("allowed"), events)
        assertEquals(1, phone.listened.size)
        dictation.closes()
        assertFalse("the question is over", dictation.isListening)
    }

    @Test fun whoLeavesDuringTheQuestionIsNotListenedToLater() {
        asksFirst = true
        verdict = null
        dictation.look()
        dictation.tap()
        dictation.stop()
        answerDoor(Verdict.Allowed)
        assertFalse(dictation.isListening)
        assertTrue(phone.listened.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun aPermissionTakenAwayWhileItListensIsSaid() {
        listens()
        phone.to.ended(SpeechEnd.NoPermission)
        assertEquals(listOf<Any>(Off), events)
        assertEquals("no other recogniser is tried", 0, phone.goesOn)
        assertEquals(1, phone.ends)
    }

    @Test fun afterWordsItOnlyEnds() {
        listens()
        phone.to.heard("best ramen", false)
        phone.to.ended(SpeechEnd.NoPermission)
        assertEquals(listOf<Any>("best ramen", "ended"), events)
    }

    /** The phone's answer may take long: by then the field has closed, or the person types. */
    @Test fun aTapThatIsOverAsksForNothing() {
        verdict = null
        dictation.look()
        dictation.tap()
        val first = question
        dictation.stop()
        assertFalse("after a stop", first.mayCome())
        dictation.tap()
        assertFalse("nor for the next tap", first.mayCome())
        assertTrue(question.mayCome())
        first.isOver()
        dictation.closes()
        assertTrue("the question of before says nothing of this one", dictation.isListening)
    }

    /** Android's answer is written down before the microphone opens, and the person goes on meanwhile. */
    @Test fun whatIsTypedAfterTheAllowStays() {
        asksFirst = true
        verdict = null
        dictation.look()
        dictation.tap()
        dictation.inUse(false)
        question.isOver()
        dictation.closes()
        assertTrue("the field may still close on the way back", dictation.isListening)
        dictation.inUse(true)
        dictation.stop()
        answerDoor(Verdict.Allowed)
        assertFalse(dictation.isListening)
        assertTrue(phone.listened.isEmpty() && events.isEmpty())
    }

    /**
     * Every order of up to six steps of two taps with a question each, and of what the person and Android do meanwhile. Written from what the person may expect: only the last
     * tap counts, until something else is done. What closes the field or takes the window counts too, but not while Android's question is up, nor until the window is back from it.
     */
    @Test fun onlyTheLastTapListensInWhateverOrderItsQuestionGoes() {
        val steps = listOf("tap", "other act", "closes", "away", "back", "first", "second")
        fun walk(before: List<String>) {
            for (next in steps) (before + next).let {
                check(it)
                if (it.size < 6) walk(it)
            }
        }
        walk(emptyList())
    }

    private inner class Door(val question: DictationDoor.Question, val answer: (Verdict) -> Unit) {
        var steps = 0
        var isAsking = false
        var mayListen = false
    }

    private fun check(order: List<String>) {
        phone.listened.clear()
        phone.ends = 0
        events.clear()
        val doors = mutableListOf<Door>()
        val dictation = FieldDictation(phone, { question, answer -> doors += Door(question, answer) }, window, { language }, time, ::after)
        dictation.inUse(true)
        dictation.look()
        var isInUse = true
        var last: Door? = null
        var listened = 0
        fun over() { last = null }
        fun closes() { if (last?.isAsking != true) over() }
        for (step in order) {
            when (step) {
                "tap" -> {
                    val isNew = last == null
                    dictation.tap()
                    if (isNew) last = if (isInUse) doors.last() else null else over()
                }
                "other act" -> { dictation.stop(); over() }
                "closes" -> { dictation.closes(); closes() }
                "away" -> { if (isInUse) { dictation.inUse(false); closes() }; isInUse = false }
                "back" -> {
                    dictation.inUse(true)
                    isInUse = true
                    last?.let { if (it.steps >= 2) it.isAsking = false }
                }
                else -> {
                    val door = doors.getOrNull(if (step == "first") 0 else 1) ?: continue
                    when (door.steps++) {
                        0 -> {
                            val comes = door.question.mayCome()
                            assertEquals("$order: the question comes", door === last, comes)
                            if (comes) door.isAsking = true else door.steps = 3
                        }
                        1 -> { door.question.isOver(); if (isInUse) door.isAsking = false }
                        2 -> { door.answer(Verdict.Allowed); door.mayListen = true }
                    }
                }
            }
            val opens = last?.mayListen == true && isInUse
            if (opens) { last?.mayListen = false; listened++ }
            assertEquals("$order: $step: the sign", last != null, dictation.isListening)
            assertEquals("$order: $step: opened", listened, phone.listened.size)
            assertEquals("$order: $step: the field that was empty", listened, events.count { it == "allowed" })
            if (last == null) assertEquals("$order: $step: closed", phone.listened.size, phone.ends)
        }
        dictation.close()
        waits.clear()
    }

    // --- Never unseen ---

    @Test fun nothingListensWithoutAStopButtonInSight() {
        isStopSeen = false
        dictation.look()
        dictation.tap()
        assertFalse(dictation.isListening)
        assertTrue(phone.listened.isEmpty())
        assertFalse("nobody is asked", ::question.isInitialized)
        isStopSeen = true
        verdict = null
        dictation.tap()
        isStopSeen = false
        dictation.lookAtStop()
        assertFalse("covered before the question", question.mayCome())
        assertFalse(dictation.isListening)
        isStopSeen = true
        dictation.tap()
        assertTrue(question.mayCome())
        isStopSeen = false
        answerDoor(Verdict.Allowed)
        assertFalse("nor after an Allow", dictation.isListening)
        assertTrue(phone.listened.isEmpty())
    }

    @Test fun whatCoversTheStopButtonEndsIt() {
        listens()
        dictation.lookAtStop()
        assertTrue(dictation.isListening)
        isStopSeen = false
        dictation.lookAtStop()
        assertFalse(dictation.isListening)
        assertEquals(1, phone.ends)
        // Android's question lies over it too, and nothing listens yet.
        isStopSeen = true
        asksFirst = true
        verdict = null
        dictation.tap()
        isStopSeen = false
        dictation.lookAtStop()
        assertTrue(dictation.isListening)
    }

    @Test fun whatThePhoneSaysMeanwhileCountsAfterTheEnd() {
        phone.languages = null
        dictation.look()
        pass(2.seconds)
        dictation.tap()
        for (late in listOf(SpeechAnswer.None, coming(), SpeechAnswer.None)) {
            phone.answer!!(late)
            assertEquals("$late", Microphone.Listening, dictation.sign)
            assertFalse("$late", dictation.isLanguageComing)
        }
        dictation.tap()
        assertEquals(Microphone.None, dictation.sign)
    }

    @Test fun anotherWindowInUseEndsIt() {
        listens()
        dictation.inUse(false)
        assertFalse(dictation.isListening)
        assertEquals(1, phone.ends)
        assertTrue("it is no end by itself", events.isEmpty())
        dictation.tap()
        assertFalse("nor does it begin there", dictation.isListening)
        dictation.inUse(true)
        assertFalse("nor as the person comes back", dictation.isListening)
        assertEquals(1, phone.listened.size)
    }

    /** Android's question takes the keys, and its answer comes before they are back. */
    @Test fun anAllowListensOnceTheWindowIsBack() {
        asksFirst = true
        verdict = null
        dictation.look()
        dictation.tap()
        dictation.inUse(false)
        assertTrue(dictation.isListening)
        question.isOver()
        dictation.closes()
        assertTrue("the field may close under it", phone.listened.isEmpty() && events.isEmpty() && dictation.isListening)
        answerDoor(Verdict.Allowed)
        assertTrue(phone.listened.isEmpty())
        dictation.inUse(true)
        assertEquals(listOf<Any>("allowed"), events)
        assertEquals(1, phone.listened.size)
        pass(3.seconds)
        assertTrue("nothing waits for the window any more", dictation.isListening)
        dictation.inUse(false)
        assertFalse("the question is over", dictation.isListening)
    }

    @Test fun anAllowIsOverWhereTheWindowDoesNotComeBack() {
        asksFirst = true
        verdict = null
        dictation.look()
        for (ends in listOf({ pass(2.seconds) }, { dictation.stop() })) {
            dictation.tap()
            dictation.inUse(false)
            answerDoor(Verdict.Allowed)
            ends()
            assertFalse(dictation.isListening)
            assertTrue("no wait is left", waits.isEmpty())
            dictation.inUse(true)
            assertTrue(phone.listened.isEmpty() && events.isEmpty())
        }
    }

    @Test fun aWindowThatHasGoneLetsGoOfAll() {
        phone.languages = missing()
        dictation.look()
        dictation.tap()
        phone.dropped.clear()
        dictation.close()
        assertEquals(listOf("ask", "download"), phone.dropped)
        assertTrue("no wait is left", waits.isEmpty())
        phone.answer!!(SpeechAnswer.None)
        assertEquals(Microphone.Resting, dictation.sign)
    }

    // --- The clock ---

    @Test fun silenceIsNudgedOnceAndThenEndsInSight() {
        listens()
        pass(7900.milliseconds)
        assertTrue(events.isEmpty())
        pass(100.milliseconds)
        assertEquals(listOf<Any>("nudge"), events)
        pass(21900.milliseconds)
        assertTrue(dictation.isListening)
        pass(100.milliseconds)
        assertEquals(listOf<Any>("nudge", "ended"), events)
        assertEquals(1, phone.ends)
    }

    @Test fun aPauseAfterWordsIsNotNudgedAndOnlyANewWordGoesOn() {
        listens()
        phone.to.heard("trail shoes", false)
        pass(20.seconds)
        phone.to.heard("Trail shoes.", false)
        pass(9900.milliseconds)
        assertTrue(dictation.isListening)
        pass(100.milliseconds)
        assertEquals(listOf<Any>("trail shoes", "Trail shoes.", "ended"), events)
    }

    @Test fun aNewWordBeginsTheWaitAnew() {
        listens()
        phone.to.heard("trail", false)
        pass(29.seconds)
        phone.to.heard("trail shoes", false)
        pass(29.seconds)
        assertTrue(dictation.isListening)
    }

    @Test fun wordsBeforeAPauseSurviveTheRecogniserEnding() {
        listens()
        phone.to.heard("best ramen", false)
        pass(2.seconds)
        phone.to.ended(SpeechEnd.Over)
        phone.to.heard("near the station", false)
        pass(2.seconds)
        phone.to.ended(SpeechEnd.Failed)
        phone.to.heard("open late", false)
        assertEquals(listOf<Any>("best ramen", "best ramen near the station", "best ramen near the station open late"), events)
        assertEquals(2, phone.goesOn)
        assertEquals("one microphone", 1, phone.listened.size)
    }

    @Test fun aResultAfterAPauseCanBeginAnew() {
        listens()
        phone.to.heard("weather", false)
        pass(1.seconds)
        phone.to.heard("in New York", false)
        assertEquals("weather in New York", events.last())
    }

    @Test fun anUtteranceThatIsOverStays() {
        listens()
        phone.to.heard("best ramen", true)
        phone.to.heard("near me", false)
        assertEquals("best ramen near me", events.last())
    }

    @Test fun aRecogniserThatKeepsEndingStops() {
        listens()
        phone.to.ended(SpeechEnd.Over)
        assertTrue(dictation.isListening)
        phone.to.ended(SpeechEnd.Over)
        assertEquals(listOf<Any>("ended"), events)
    }

    @Test fun shortOnesCountOnlyInARow() {
        listens()
        phone.to.ended(SpeechEnd.Over)
        pass(1.seconds)
        phone.to.ended(SpeechEnd.Over)
        phone.to.ended(SpeechEnd.Over)
        assertTrue(dictation.isListening)
        phone.to.heard("ramen", false)
        phone.to.ended(SpeechEnd.Over)
        assertTrue("a word says that it can run", dictation.isListening)
    }

    @Test fun aRecogniserThatCannotStartSaysSo() {
        listens()
        phone.to.ended(SpeechEnd.Failed)
        assertTrue(events.isEmpty())
        phone.to.ended(SpeechEnd.Failed)
        assertEquals(listOf<Any>(Unavailable), events)
    }

    @Test fun aLanguageItDoesNotKnowTakesTheMicrophoneAway() {
        listens()
        phone.to.ended(SpeechEnd.LanguageUnknown)
        assertEquals(listOf<Any>(Unavailable), events)
        assertEquals(Microphone.None, dictation.sign)
    }

    @Test fun theWordsStayWhenTheMicrophoneGoes() {
        listens()
        phone.to.heard("best ramen", false)
        phone.to.lost()
        assertEquals(listOf<Any>("best ramen", "ended"), events)
    }

    @Test fun aStopByHandIsNotAnEndByItselfAndNothingIsHeardAfterIt() {
        listens()
        val before = phone.to
        dictation.tap()
        assertFalse(dictation.isListening)
        assertEquals(1, phone.ends)
        before.heard("late", false)
        before.ended(SpeechEnd.Failed)
        before.lost()
        pass(40.seconds)
        assertTrue(events.isEmpty())
        dictation.tap()
        before.heard("late", false)
        assertTrue("nor in the next run", events.isEmpty())
    }

    private companion object {
        val STEP = 100.milliseconds
    }
}

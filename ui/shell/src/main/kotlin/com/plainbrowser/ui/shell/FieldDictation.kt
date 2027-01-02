package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.DictationTranscript
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.dictationAnswerWait
import com.plainbrowser.platform.android.OnPhoneSpeech
import com.plainbrowser.platform.android.SpeechAnswer
import com.plainbrowser.platform.android.SpeechEnd
import com.plainbrowser.platform.android.SpeechLanguage
import com.plainbrowser.platform.android.SpeechListener
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Why a tap on the microphone brings no listening. */
enum class DictationNotice { Off, Restricted, Unavailable, LanguageComes }

/** Whether Plain may use the microphone. Android's own question comes where it has to. */
fun interface DictationDoor {
    fun mayListen(question: Question, answer: (Verdict) -> Unit)

    /** Android's question, for the one tap that needs it. */
    interface Question {
        /** Right before it comes up. False: that tap is over, and it does not come. */
        fun mayCome(): Boolean
        /** It is answered. The verdict may take a while longer. */
        fun isOver()
    }

    enum class Verdict {
        Allowed,
        /** Just now, in Android's question: nothing more is said. */
        Refused,
        Off, Restricted,
        /** Nobody could ask. */
        Unavailable,
    }
}

/** What the window does for its dictation. */
interface DictationWindow {
    /** [FieldDictation.sign] is another than before, or the language comes or came. */
    fun changed()
    /** The person sees how to end it. */
    val showsStop: Boolean
    /** All that was heard, in place of what was heard before. */
    fun heard(text: String)
    fun tell(notice: DictationNotice)
    /** Nothing was heard for a while: it still listens. */
    fun nudge()
    /** It ended, and no tap of the person's ended it. */
    fun endedByItself()
    /** The person has just allowed it in Android's question, which may have closed the field. It was empty. */
    fun allowed()
}

/**
 * Dictation into the search field (`FieldDictation.swift`). Speech is recognised on the phone only; a phone that cannot do so has no microphone in the field. A tap that cannot
 * listen says why, except right after a no in Android's own question. Main thread.
 *
 * A recogniser that ends by itself, as after a pause, goes on with the words kept. Plain's own clock ends it. The microphone never opens without a stop button in sight, nor in
 * a window that the person does not use ([inUse]).
 *
 * @param after runs something later; what it returns takes it back
 */
class FieldDictation(
    private val speech: OnPhoneSpeech, private val door: DictationDoor, private val window: DictationWindow, private val language: () -> Locale,
    private val clock: TimeSource = TimeSource.Monotonic, private val after: (Duration, () -> Unit) -> () -> Unit,
) {
    private enum class Support { None, Unsaid, Ready, Missing, Comes }

    private var support = Support.None
        set(value) {
            if (field == value) return
            field = value
            window.changed()
        }

    /** The recogniser's own name for the language. */
    private var tag = ""

    val isLanguageComing get() = support == Support.Comes && !isListening
    var isListening = false
        private set

    /** The one place that says what the field shows. Whatever the phone says of its languages meanwhile, one that listens has its stop button. */
    internal val sign get() = if (isListening) Microphone.Listening else if (support == Support.None) Microphone.None else Microphone.Resting

    // --- What the phone can do ---

    private var question = 0
    private var endWait: (() -> Unit)? = null
    private var endAsk: (() -> Unit)? = null

    /** As the field opens and closes and as Plain comes back to the front, until the answer is a yes, and one question at a time: a language may have come, and a download may have died unheard. */
    fun look() { if (support != Support.Ready && !isListening && endWait == null) ask() }

    private fun ask() {
        val mine = ++question
        fun answered(answer: SpeechAnswer) {
            if (mine != question) return
            take(answer)
            endWait?.invoke()
            endWait = null
            if (isTapWaiting) act()
        }
        endWait?.invoke()
        endWait = after(FixedChoices.dictationAnswerWait) { answered(SpeechAnswer.Unsaid) }
        endAsk?.invoke()
        endAsk = speech.ask(::answered)
    }

    private fun take(answer: SpeechAnswer) {
        val wanted = language()
        tag = wanted.toLanguageTag()
        support = when (answer) {
            SpeechAnswer.None -> Support.None
            SpeechAnswer.Unsaid -> Support.Unsaid
            is SpeechAnswer.Languages -> listOf(answer.installed to Support.Ready, answer.pending to Support.Comes, answer.supported to Support.Missing).firstNotNullOfOrNull { (there, means) ->
                SpeechLanguage.of(wanted, there)?.let { found ->
                    tag = found
                    means
                }
            } ?: Support.None
        }
    }

    private var endDownload: (() -> Unit)? = null

    private fun download() {
        support = Support.Comes
        window.tell(DictationNotice.LanguageComes)
        endDownload?.invoke()
        endDownload = speech.download(tag) { end ->
            if (support != Support.Comes) return@download
            when (end) {
                OnPhoneSpeech.Download.Done -> support = Support.Ready
                OnPhoneSpeech.Download.Unheard -> look()
                OnPhoneSpeech.Download.Failed -> {
                    support = Support.Missing
                    if (isTapOpen) window.tell(DictationNotice.Unavailable)
                }
            }
        }
    }

    // --- One run ---

    /** What the last tap asked for still holds: nothing else was done in the field. */
    private var isTapOpen = false
    /** It waits for what the phone can do. */
    private var isTapWaiting = false
    private var run = 0
    private enum class Asking { No, Up, Returning }

    /** Android's question is up, or the window is on its way back from it: a field that closes under it ends nothing. Once the window is back, the person's next act ends the tap. */
    private var asking = Asking.No
    private var isInUse = false
    /** What an Allow began waits for the window: Android gives the answer before the window is back. */
    private var whenInUse: (() -> Unit)? = null
    private var endReturn: (() -> Unit)? = null
    private var listening: OnPhoneSpeech.Listening? = null
    private var transcript = DictationTranscript()
    private var hasHeard = false
    private var isNudged = false
    private var lastNews: TimeMark = clock.markNow()
    private var partBegan: TimeMark = clock.markNow()
    /** So many recognisers in a row lasted no time. */
    private var shortParts = 0
    private var endQuiet: (() -> Unit)? = null

    fun tap() {
        if (isListening) return stop()
        isTapOpen = true
        if (support == Support.Ready || support == Support.Unsaid) return begin()
        isTapWaiting = true
        ask()
    }

    private fun act() {
        isTapWaiting = false
        when (support) {
            Support.Ready, Support.Unsaid -> begin()
            Support.Missing -> download()
            Support.Comes -> window.tell(DictationNotice.LanguageComes)
            Support.None -> window.tell(DictationNotice.Unavailable)
        }
    }

    private fun begin() {
        val mine = ++run
        isTapWaiting = false
        isListening = true
        transcript = DictationTranscript()
        hasHeard = false
        isNudged = false
        shortParts = 0
        window.changed()
        if (!canBeStopped) return finish()
        val question = object : DictationDoor.Question {
            var hasCome = false
            override fun mayCome(): Boolean {
                if (mine != run || !isListening) return false
                // Something came over it while the phone said what it allows.
                if (!canBeStopped) {
                    finish()
                    return false
                }
                hasCome = true
                asking = Asking.Up
                return true
            }
            override fun isOver() { if (mine == run && asking == Asking.Up) asking = if (isInUse) Asking.No else Asking.Returning }
        }
        door.mayListen(question) { verdict ->
            if (mine != run || !isListening) return@mayListen
            when (verdict) {
                DictationDoor.Verdict.Allowed -> if (question.hasCome) allowed(mine) else listen(mine)
                DictationDoor.Verdict.Refused -> finish()
                DictationDoor.Verdict.Off -> fail(DictationNotice.Off)
                DictationDoor.Verdict.Restricted -> fail(DictationNotice.Restricted)
                DictationDoor.Verdict.Unavailable -> fail(DictationNotice.Unavailable)
            }
        }
    }

    private fun allowed(mine: Int) {
        fun goesOn() {
            whenInUse = null
            endReturn?.invoke()
            endReturn = null
            window.allowed()
            // The field may not have come back.
            if (mine == run && isListening) listen(mine)
        }
        if (isInUse) return goesOn()
        whenInUse = ::goesOn
        endReturn = after(FixedChoices.dictationAnswerWait) { stop() }
    }

    /** The window is the one that the person uses. While another one is, nothing listens, though this one may still be seen. What lies over it for a moment, as the shade, ends nothing. */
    fun inUse(isInUse: Boolean) {
        if (isInUse == this.isInUse) return
        this.isInUse = isInUse
        if (!isInUse) return closes()
        if (asking == Asking.Returning) asking = Asking.No
        whenInUse?.invoke()
    }

    private val canBeStopped get() = isInUse && window.showsStop

    /** Something may lie over the stop button now. Before the microphone is open, [listen] looks. */
    fun lookAtStop() { if (listening != null && !window.showsStop) stop() }

    private fun listen(mine: Int) {
        if (!canBeStopped) return finish()
        lastNews = clock.markNow()
        partBegan = clock.markNow()
        waitForWords()
        val opened = speech.listen(tag, object : SpeechListener {
            private val isOurs get() = mine == run && isListening
            override fun heard(text: String, endsUtterance: Boolean) { if (isOurs) hear(text, endsUtterance) }
            override fun ended(why: SpeechEnd) { if (isOurs) partEnded(why) }
            override fun lost() { if (isOurs) finish(byItself = true) }
        })
        // It may have ended before it was there.
        if (mine == run && isListening) listening = opened else opened.end()
    }

    private fun hear(text: String, endsUtterance: Boolean) {
        val before = transcript.text
        val words = transcript.words
        transcript.hear(text, endsUtterance, afterPause = lastNews.elapsedNow() >= FixedChoices.dictationPause)
        if (transcript.text != before) window.heard(transcript.text)
        // Empty, repeated or with only a comma more: the clock runs on.
        if (!isListening || transcript.words == words) return
        hasHeard = true
        lastNews = clock.markNow()
        shortParts = 0
        waitForWords()
    }

    private fun partEnded(why: SpeechEnd) {
        transcript.settle()
        shortParts = if (partBegan.elapsedNow() < FixedChoices.dictationShortRun) shortParts + 1 else 0
        val goesOn = (why == SpeechEnd.Over || why == SpeechEnd.Failed) && shortParts < 2
        if (goesOn) {
            partBegan = clock.markNow()
            listening?.goOn()
            return
        }
        if (hasHeard) return finish(byItself = true)
        when (why) {
            SpeechEnd.Over -> finish(byItself = true)
            SpeechEnd.Failed -> fail(DictationNotice.Unavailable)
            SpeechEnd.NoPermission -> fail(DictationNotice.Off)
            SpeechEnd.LanguageUnknown -> {
                finish()
                support = Support.None
                window.tell(DictationNotice.Unavailable)
            }
            SpeechEnd.LanguageMissing -> {
                finish()
                download()
            }
        }
    }

    /** Ends it after [FixedChoices.dictationQuietEnd] without a new word. With none at all, one nudge on the way. */
    private fun waitForWords() {
        endQuiet?.invoke()
        endQuiet = if (hasHeard || isNudged) after(FixedChoices.dictationQuietEnd) { finish(byItself = true) } else after(FixedChoices.dictationNudge) {
            isNudged = true
            endQuiet = after(FixedChoices.dictationQuietEnd - FixedChoices.dictationNudge) { finish(byItself = true) }
            window.nudge()
        }
    }

    /** The field closes, or another window is in use. Android's question may bring both about, and ends nothing by it. */
    fun closes() { if (asking == Asking.No) stop() }

    /** Whatever the person does instead, also in the moment before Android's question is there; and Plain is not seen any more. What was heard stays in the field. */
    fun stop() {
        isTapOpen = false
        isTapWaiting = false
        finish()
    }

    /** The window has gone: whoever still owes an answer holds nothing of it. */
    fun close() {
        stop()
        question++
        for (end in listOf(endWait, endAsk, endDownload)) end?.invoke()
    }

    private fun fail(notice: DictationNotice) {
        finish()
        window.tell(notice)
    }

    private fun finish(byItself: Boolean = false) {
        if (!isListening) return
        run++
        asking = Asking.No
        whenInUse = null
        endReturn?.invoke()
        endReturn = null
        endQuiet?.invoke()
        endQuiet = null
        isListening = false
        listening?.end()
        listening = null
        window.changed()
        if (byItself) window.endedByItself()
    }
}

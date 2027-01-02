package com.plainbrowser.ui.shell

import com.plainbrowser.platform.android.OnPhoneSpeech
import com.plainbrowser.platform.android.SpeechAnswer
import com.plainbrowser.platform.android.SpeechListener
import java.util.Locale

/** A recogniser that hears what the test says. */
internal class Ear : OnPhoneSpeech {
    /** Null: nothing listens. */
    var to: SpeechListener? = null
        private set
    var answers: ((SpeechAnswer) -> Unit) -> Unit = { it(SpeechAnswer.Languages(listOf("en-US"), emptyList(), emptyList())) }

    override fun ask(answer: (SpeechAnswer) -> Unit): () -> Unit {
        answers(answer)
        return {}
    }
    override fun download(language: String, answer: (OnPhoneSpeech.Download) -> Unit): () -> Unit = {}
    override fun listen(language: String, to: SpeechListener): OnPhoneSpeech.Listening {
        this.to = to
        return object : OnPhoneSpeech.Listening {
            override fun goOn() = Unit
            override fun end() { this@Ear.to = null }
        }
    }
}

/** The screen's field has a microphone that [ear] listens for, and the person has allowed it. */
internal fun BrowserScreen.hears(ear: Ear, door: DictationDoor = DictationDoor { _, answer -> answer(DictationDoor.Verdict.Allowed) }, tells: (DictationNotice) -> Unit = {}) {
    dictation = FieldDictation(ear, door, dictationWindow(tells), { Locale.US }) { wait, act ->
        val item = Runnable(act)
        postDelayed(item, wait.inWholeMilliseconds);
        { removeCallbacks(item) }
    }.also { it.inUse(true) }
}

package com.plainbrowser.app

import android.os.Handler
import android.os.Looper
import com.plainbrowser.platform.android.OnPhoneSpeech
import com.plainbrowser.platform.android.SpeechAnswer
import com.plainbrowser.platform.android.SpeechListener
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/**
 * `-PlainTestDictation`: no microphone and no recogniser; it "hears" a fixed phrase and listens on. With `-PlainTestDictationSilent` it hears nothing, and with
 * `-PlainTestDictationLanguage missing` the language is still to be downloaded, which never ends.
 */
internal fun speechOfBuild(real: () -> OnPhoneSpeech): OnPhoneSpeech = if (TestLaunch.options.has("-PlainTestDictation")) ScriptedSpeech else real()

private object ScriptedSpeech : OnPhoneSpeech {
    private val main = Handler(Looper.getMainLooper())
    private val isSilent get() = TestLaunch.options.has("-PlainTestDictationSilent")
    private var isComing = false

    override fun ask(answer: (SpeechAnswer) -> Unit): () -> Unit {
        val own = listOf(Locale.getDefault().toLanguageTag())
        val isMissing = TestLaunch.options.value("-PlainTestDictationLanguage") == "missing"
        answer(SpeechAnswer.Languages(own.filter { !isMissing }, own.filter { isMissing && isComing }, own.filter { isMissing }))
        return {}
    }

    override fun download(language: String, answer: (OnPhoneSpeech.Download) -> Unit): () -> Unit {
        isComing = true
        return {}
    }

    override fun listen(language: String, to: SpeechListener): OnPhoneSpeech.Listening {
        val hears = Runnable { to.heard("plain browser", endsUtterance = false) }
        if (!isSilent) main.postDelayed(hears, WAIT.inWholeMilliseconds)
        return object : OnPhoneSpeech.Listening {
            override fun goOn() = Unit
            override fun end() = main.removeCallbacks(hears)
        }
    }

    private val WAIT = 400.milliseconds
}

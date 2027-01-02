package com.plainbrowser.platform.android

import android.content.Context
import android.media.AudioManager
import android.speech.SpeechRecognizer
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.dictationAnswerWait
import com.plainbrowser.core.browsercore.dictationDownloadWait
import com.plainbrowser.platform.android.OnPhoneSpeech.Download
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Android's recogniser (docs/decisions.md, "Dictation"). One for all windows. @param main the main thread */
class AndroidSpeech internal constructor(private val phone: SpeechPhone, private val main: CoroutineScope, background: CoroutineDispatcher) : OnPhoneSpeech {
    constructor(context: Context, main: CoroutineScope) : this(AndroidSpeechPhone(context), main, Dispatchers.IO)

    /** One at a time, so that what a run took is given back after it was taken. */
    private val turn = background.limitedParallelism(1)

    /** Who waits for an answer. Android may hold its listener for ever, so that holds this, and a window that has gone is let go. */
    private class Told<A>(private var to: ((A) -> Unit)?) {
        fun tell(answer: A) { to?.also { to = null }?.invoke(answer) }
        fun drop() { to = null }
    }

    override fun ask(answer: (SpeechAnswer) -> Unit): () -> Unit {
        val told = Told(answer)
        main.launch { told.tell(languages()) }
        return told::drop
    }

    private suspend fun languages(): SpeechAnswer {
        val recogniser = (if (withContext(turn) { phone.hasRecogniser() }) phone.recogniser() else null) ?: return SpeechAnswer.None
        return try {
            // It may never answer, and it stays bound to us until it is given back.
            withTimeoutOrNull(FixedChoices.dictationAnswerWait * 5) {
                suspendCancellableCoroutine<SpeechAnswer> { wait ->
                    try { recogniser.languages { if (wait.isActive) wait.resume(it) } } catch (_: RuntimeException) { if (wait.isActive) wait.resume(SpeechAnswer.Unsaid) }
                }
            } ?: SpeechAnswer.Unsaid
        } finally { recogniser.letGo() }
    }

    /** A service that is broken stands in the way of nothing that has to be given back after it. */
    private fun SpeechPhone.Recogniser.letGo() { try { destroy() } catch (_: RuntimeException) { } }

    // --- Downloads ---

    private val downloads = HashMap<String, Bringing>()

    override fun download(language: String, answer: (Download) -> Unit): () -> Unit {
        val told = Told(answer)
        val running = downloads[language]
        if (running != null) running.joins(told) else Bringing(language).also { downloads[language] = it }.begin(told)
        return told::drop
    }

    /** One download of a language, whoever asks for it. */
    private inner class Bringing(private val language: String) {
        private val waiting = mutableListOf<Told<Download>>()
        private var recogniser: SpeechPhone.Recogniser? = null
        private var silence: Job? = null
        private var isOver = false

        fun joins(told: Told<Download>) { waiting += told }

        fun begin(first: Told<Download>) {
            waiting += first
            isAlive()
            recogniser = phone.recogniser() ?: return over(Download.Failed)
            try { recogniser?.bring(language, ::isAlive, ::over) } catch (_: RuntimeException) { over(Download.Failed) }
        }

        private fun isAlive() {
            if (isOver) return
            silence?.cancel()
            silence = main.launch {
                delay(FixedChoices.dictationDownloadWait)
                over(Download.Unheard)
            }
        }

        private fun over(end: Download) {
            if (isOver) return
            isOver = true
            silence?.cancel()
            downloads -= language
            recogniser?.letGo()
            recogniser = null
            for (one in waiting) one.tell(end)
        }
    }

    // --- Listening ---

    private var now: Run? = null

    override fun listen(language: String, to: SpeechListener): OnPhoneSpeech.Listening {
        now?.taken()
        return Run(language, to).also {
            now = it
            it.begin()
        }
    }

    private inner class Run(private val language: String, private var to: SpeechListener?) : OnPhoneSpeech.Listening {
        private val sound = phone.sound(::taken)
        /** Belongs to [turn]. */
        private var hasSound = false
        private var part: Part? = null
        private val isOver get() = to == null

        fun begin() {
            main.launch { listen() }
        }

        /**
         * Other sound goes low only for a run that can listen. The second look is for a call that came in between: only a change after [SpeechPhone.Sound.take] is told.
         *
         * @return false: a call has the microphone, and Android would give silence without a word
         */
        private fun takesSound(): Boolean {
            if (sound.isCall()) return false
            if (!hasSound) {
                hasSound = true
                sound.take()
            }
            return !sound.isCall()
        }

        /** Once the recogniser is through with its last result. */
        override fun goOn() = phone.later { main.launch { listen() } }

        private suspend fun listen() {
            if (isOver) return
            val isFree = withContext(turn) { takesSound() }
            if (isOver || part?.isOpen == true) return
            part?.close()
            // It may end, and all with it, before it has begun.
            part = Part()
            part?.start(isFree)
        }

        fun taken() {
            val to = to ?: return
            end()
            to.lost()
        }

        override fun end() {
            if (isOver) return
            to = null
            if (now === this) now = null
            part?.close()
            part = null
            main.launch(turn) { if (hasSound) sound.giveBack() }
        }

        /**
         * One start of a recogniser, and a recogniser of its own: Android gives a late call of the session before to whatever listener the recogniser has by then. After its
         * end nothing of it is heard.
         */
        private inner class Part : SpeechPhone.Hears {
            private var recogniser: SpeechPhone.Recogniser? = null
            var isOpen = true
                private set

            fun start(isFree: Boolean) {
                recogniser = if (isFree) phone.recogniser() else null
                try { recogniser?.start(language, this) ?: ended(SpeechEnd.Failed) } catch (_: RuntimeException) { ended(SpeechEnd.Failed) }
            }

            override fun heard(words: String, endsUtterance: Boolean) { if (isOpen) to?.heard(words, endsUtterance) }

            override fun ended(why: SpeechEnd) {
                if (!isOpen) return
                isOpen = false
                to?.ended(why)
            }

            fun close() {
                isOpen = false
                recogniser?.letGo()
                recogniser = null
            }
        }
    }

    internal companion object {
        /** Also one that an app screens, or that goes on over another device. */
        fun isCall(mode: Int) = mode in CALLS
        private val CALLS = setOf(
            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_CALL_SCREENING,
            AudioManager.MODE_CALL_REDIRECT, AudioManager.MODE_COMMUNICATION_REDIRECT,
        )

        /** Silence is no failure. */
        fun end(error: Int) = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechEnd.Over
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechEnd.NoPermission
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> SpeechEnd.LanguageMissing
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> SpeechEnd.LanguageUnknown
            else -> SpeechEnd.Failed
        }
    }
}

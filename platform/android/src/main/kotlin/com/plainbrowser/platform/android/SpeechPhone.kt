package com.plainbrowser.platform.android

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.platform.android.OnPhoneSpeech.Download

/** What [AndroidSpeech] uses of Android, without a rule of its own: a test has its own in its place. Main thread, but for what says otherwise. */
internal interface SpeechPhone {
    /** Asks another process. */
    fun hasRecogniser(): Boolean
    /** Null: the phone has none. */
    fun recogniser(): Recogniser?
    /** @param called a call has the microphone */
    fun sound(called: () -> Unit): Sound
    /** After all that Android does now. */
    fun later(act: () -> Unit)

    /** Any of these may throw a RuntimeException, and may never answer. */
    interface Recogniser {
        fun languages(answer: (SpeechAnswer) -> Unit)
        fun bring(language: String, goesOn: () -> Unit, over: (Download) -> Unit)
        fun start(language: String, to: Hears)
        fun destroy()
    }

    interface Hears {
        fun heard(words: String, endsUtterance: Boolean)
        fun ended(why: SpeechEnd)
    }

    /** Not on the main thread. */
    interface Sound {
        fun isCall(): Boolean
        fun take()
        fun giveBack()
    }
}

internal class AndroidSpeechPhone(private val context: Context) : SpeechPhone {
    private val audio = context.getSystemService(AudioManager::class.java)

    @Suppress("DEPRECATION")
    override fun hasRecogniser() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /**
     * Only the one that the phone names as its own on-device one. Never the other creator, whose offline hint is only a wish: speech could leave the phone. So it stays this
     * one, deprecated for a later Android and right at target 37.
     */
    @Suppress("DEPRECATION")
    override fun recogniser(): SpeechPhone.Recogniser? = try { Its(SpeechRecognizer.createOnDeviceSpeechRecognizer(context)) } catch (_: UnsupportedOperationException) { null }

    override fun later(act: () -> Unit) = context.mainExecutor.execute(act)

    private fun wish(language: String?) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        if (language != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
    }

    private inner class Its(private val recogniser: SpeechRecognizer) : SpeechPhone.Recogniser {
        override fun languages(answer: (SpeechAnswer) -> Unit) = recogniser.checkRecognitionSupport(wish(null), context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) =
                answer(SpeechAnswer.Languages(support.installedOnDeviceLanguages, support.pendingOnDeviceLanguages, support.supportedOnDeviceLanguages))
            override fun onError(error: Int) = answer(SpeechAnswer.Unsaid)
        })

        override fun bring(language: String, goesOn: () -> Unit, over: (Download) -> Unit) = recogniser.triggerModelDownload(wish(language), context.mainExecutor, object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) = goesOn()
            override fun onSuccess() = over(Download.Done)
            // It does it later, and says no more of it.
            override fun onScheduled() = goesOn()
            override fun onError(error: Int) = over(Download.Failed)
        })

        override fun start(language: String, to: SpeechPhone.Hears) {
            recogniser.setRecognitionListener(Calls(to))
            recogniser.startListening(wish(language).apply {
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                // The person's own words, as they said them.
                putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
                // One session over the pauses, where the service can: Plain's own clock ends it.
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, FixedChoices.dictationQuietEnd.inWholeMilliseconds.toInt())
            })
        }

        override fun destroy() {
            try { recogniser.cancel() } finally { recogniser.destroy() }
        }
    }

    internal class Calls(private val to: SpeechPhone.Hears) : RecognitionListener {
        private fun heard(results: Bundle?, endsUtterance: Boolean) {
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { to.heard(it, endsUtterance) }
        }

        override fun onPartialResults(partialResults: Bundle?) = heard(partialResults, endsUtterance = false)
        override fun onSegmentResults(segmentResults: Bundle) = heard(segmentResults, endsUtterance = true)
        override fun onEndOfSegmentedSession() = to.ended(SpeechEnd.Over)
        override fun onResults(results: Bundle?) {
            heard(results, endsUtterance = true)
            to.ended(SpeechEnd.Over)
        }

        override fun onError(error: Int) = to.ended(AndroidSpeech.end(error))
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    override fun sound(called: () -> Unit) = object : SpeechPhone.Sound {
        // Other sound goes low meanwhile. Who takes this from us may be the recogniser itself, so it ends nothing.
        private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
        private val calls = AudioManager.OnModeChangedListener { if (AndroidSpeech.isCall(it)) called() }

        override fun isCall() = AndroidSpeech.isCall(audio.mode)

        override fun take() {
            audio.addOnModeChangedListener(context.mainExecutor, calls)
            val _ = audio.requestAudioFocus(focus)
        }

        override fun giveBack() {
            audio.removeOnModeChangedListener(calls)
            val _ = audio.abandonAudioFocusRequest(focus)
        }
    }
}

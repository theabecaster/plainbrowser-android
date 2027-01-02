package com.plainbrowser.platform.android

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What a phone says of its own recogniser. Nothing is heard here: the microphone stays closed. */
@RunWith(AndroidJUnit4::class)
class AndroidSpeechOnThePhoneTests {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Suppress("DEPRECATION")
    private val hasOne = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private fun ask(): SpeechAnswer? {
        val main = CoroutineScope(Dispatchers.Main)
        val said = LinkedBlockingQueue<SpeechAnswer>()
        try {
            AndroidSpeech(context, main).ask { said += it }
            return said.poll(20, TimeUnit.SECONDS)
        } finally { main.cancel() }
    }

    @Test fun aPhoneWithoutItsOwnRecogniserSaysSo() {
        assumeTrue(!hasOne)
        assertEquals(SpeechAnswer.None, ask())
    }

    /** What Android's listener gives on: only a part that is over ends its utterance. */
    @Test fun eachOfAndroidsCallsSaysWhatItIs() {
        val told = mutableListOf<String>()
        val calls = AndroidSpeechPhone.Calls(object : SpeechPhone.Hears {
            override fun heard(words: String, endsUtterance: Boolean) { told += if (endsUtterance) "$words." else words }
            override fun ended(why: SpeechEnd) { told += "$why" }
        })
        fun words(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text, "another")) }
        calls.onPartialResults(words("grey"))
        calls.onSegmentResults(words("grey heron"))
        calls.onSegmentResults(words("nest"))
        calls.onPartialResults(Bundle())
        calls.onEndOfSegmentedSession()
        calls.onResults(words("kite"))
        calls.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        assertEquals(listOf("grey", "grey heron.", "nest.", "Over", "kite.", "Over", "LanguageMissing"), told)
    }

    /** Fails without the `<queries>` entry of this module's manifest. */
    @Test fun aPhonesOwnRecogniserIsSeenAndAnswers() {
        assumeTrue("the phone has a recogniser of its own", hasOne)
        assertTrue(context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).isNotEmpty())
        val said = ask()
        assertTrue("$said", said is SpeechAnswer.Languages || said == SpeechAnswer.Unsaid)
    }
}

package com.plainbrowser.platform.android

import android.app.Activity
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.storage.CardPrompt.Answer
import javax.crypto.Cipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What Plain makes of Android's answers, with a stand-in for the question itself. It needs no screen lock. */
@RunWith(AndroidJUnit4::class)
class SystemCardPromptTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private lateinit var window: Activity

    @Before fun open() {
        window = instrumentation.startActivitySync(Intent(instrumentation.context, BareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @After fun close() = window.finish()

    private class Asked(val signal: CancellationSignal, val callback: BiometricPrompt.AuthenticationCallback, val isOnMain: Boolean)

    /** Asks off the main thread, as the store does. [act] runs once the question is there. */
    private fun answer(act: (Asked) -> Unit): Pair<Answer, Asked> = runBlocking(Dispatchers.Default) {
        val asked = CompletableDeferred<Asked>()
        val answer = async { SystemCardPrompt(window) { _, signal, callback -> val _ = asked.complete(Asked(signal, callback, Looper.getMainLooper().isCurrentThread)) }.ask(cipher) }
        val question = withTimeout(20_000) { asked.await() }
        instrumentation.runOnMainSync { act(question) }
        withTimeout(20_000) { answer.await() } to question
    }

    @Test fun eachErrorHasItsAnswer() {
        val answers = mapOf(
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT to Answer.NotConfirmed, BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT to Answer.NotConfirmed,
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED to Answer.Cancelled, BiometricPrompt.BIOMETRIC_ERROR_CANCELED to Answer.Cancelled,
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT to Answer.Cancelled, BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL to Answer.NoLock,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE to Answer.Failed, BiometricPrompt.BIOMETRIC_ERROR_UNABLE_TO_PROCESS to Answer.Failed,
            BiometricPrompt.BIOMETRIC_ERROR_NO_SPACE to Answer.Failed, BiometricPrompt.BIOMETRIC_ERROR_VENDOR to Answer.Failed,
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS to Answer.Failed, BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT to Answer.Failed, 9_999 to Answer.Failed,
        )
        for ((code, answer) in answers) {
            val (given, asked) = answer {
                it.callback.onAuthenticationError(code, "")
                // Android says a second thing, and nobody hears it.
                it.callback.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT, "")
            }
            assertEquals("error $code", answer, given)
            assertTrue("error $code: nothing is left on the screen", asked.signal.isCanceled)
            assertTrue("on the main thread", asked.isOnMain)
        }
    }

    @Test fun aYesCountsForItsOwnCipherAlone() {
        assertEquals(Answer.Confirmed, SystemCardPrompt.answer(cipher, cipher))
        for (used in listOf(null, Cipher.getInstance("AES/GCM/NoPadding"))) assertEquals(Answer.Failed, SystemCardPrompt.answer(used, cipher))
    }

    /** One wrong try is no end. */
    @Test fun aTryThatFailsGoesOn() {
        val (given, _) = answer {
            it.callback.onAuthenticationFailed()
            it.callback.onAuthenticationHelp(0, "")
            assertFalse(it.signal.isCanceled)
            it.callback.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, "")
        }
        assertEquals(Answer.Cancelled, given)
    }

    @Test fun aSystemThatCannotAskHasFailed() = runBlocking {
        val prompt = SystemCardPrompt(window) { _, _, _ -> throw IllegalStateException("no service") }
        assertEquals(Answer.Failed, withTimeout(20_000) { prompt.ask(cipher) })
    }

    /** Android said nothing when the window went, and nothing when nobody wanted the card any more. */
    @Test fun itEndsWithItsWindowAndWithItsAsker() = runBlocking {
        val (given, asked) = answer { window.finish() }
        assertEquals(Answer.Cancelled, given)
        assertTrue(asked.signal.isCanceled)
        assertEquals("a window that has gone", Answer.Cancelled, withTimeout(20_000) { SystemCardPrompt(window) { _, _, _ -> throw AssertionError("asked") }.ask(cipher) })

        open()
        val signal = CompletableDeferred<CancellationSignal>()
        val asker = launch(Dispatchers.Default) { val _ = SystemCardPrompt(window) { _, given, _ -> val _ = signal.complete(given) }.ask(cipher) }
        val question = withTimeout(20_000) { signal.await() }
        asker.cancelAndJoin()
        instrumentation.waitForIdleSync()
        assertTrue(question.isCanceled)
    }
}

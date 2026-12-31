package com.plainbrowser.platform.android

import android.Manifest
import android.app.Activity
import android.app.Application
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import androidx.annotation.RequiresPermission
import com.plainbrowser.core.storage.CardPrompt
import com.plainbrowser.core.storage.CardPrompt.Answer
import javax.crypto.Cipher
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/** Android's own question over [window]: a strong biometric or the screen lock. [begin] puts it on the screen, and is called on the main thread. */
class SystemCardPrompt internal constructor(
    private val window: Activity,
    private val begin: (Cipher, CancellationSignal, BiometricPrompt.AuthenticationCallback) -> Unit,
) : CardPrompt {
    /** [title] says what the card is wanted for. */
    @RequiresPermission(Manifest.permission.USE_BIOMETRIC)
    constructor(window: Activity, title: String) : this(window, { cipher, signal, callback ->
        BiometricPrompt.Builder(window).setTitle(title).setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build()
            .authenticate(BiometricPrompt.CryptoObject(cipher), signal, window.mainExecutor, callback)
    })

    override suspend fun ask(cipher: Cipher): Answer =
        suspendCancellableCoroutine { asker -> window.mainExecutor.execute { Question(asker, cipher).ask() } }

    /** All of it is on the main thread, so the first end is the only one. */
    private inner class Question(private val asker: CancellableContinuation<Answer>, private val cipher: Cipher) : BiometricPrompt.AuthenticationCallback() {
        private val signal = CancellationSignal()
        private var isOver = false

        /** The system ends its question too when its window goes, but it does not always say so to a window that is gone. */
        private val watcher = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(activity: Activity) = end(Answer.Cancelled)
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        }

        fun ask() {
            if (!asker.isActive) return
            if (window.isFinishing || window.isDestroyed) return end(Answer.Cancelled)
            window.registerActivityLifecycleCallbacks(watcher)
            asker.invokeOnCancellation { window.mainExecutor.execute { end(Answer.Cancelled) } }
            try {
                begin(cipher, signal, this)
            } catch (_: RuntimeException) {
                end(Answer.Failed)
            }
        }

        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = end(answer(result.cryptoObject?.cipher, cipher))

        override fun onAuthenticationError(code: Int, text: CharSequence) = end(answer(code))

        private fun end(answer: Answer) {
            if (isOver) return
            isOver = true
            window.unregisterActivityLifecycleCallbacks(watcher)
            // Nothing is left of the question on the screen, also when somebody else ended it.
            if (answer != Answer.Confirmed) signal.cancel()
            if (asker.isActive) asker.resume(answer)
        }
    }

    internal companion object {
        /** A yes counts for the card that was asked for, and for no other. */
        fun answer(used: Cipher?, asked: Cipher) = if (used === asked) Answer.Confirmed else Answer.Failed

        /** What an error of Android means. */
        fun answer(code: Int) = when (code) {
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT, BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> Answer.NotConfirmed
            // The person, the system, or time.
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> Answer.Cancelled
            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> Answer.NoLock
            else -> Answer.Failed
        }
    }
}

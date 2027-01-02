package com.plainbrowser.platform.android

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import androidx.annotation.RequiresPermission
import com.plainbrowser.core.browsercore.OwnerCheck.Answer
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/** Android's own question whether the phone's owner is there, over [window]: a face, a finger or the screen lock. It gives no key. [begin] puts it on the screen. Main thread. */
class SystemOwnerCheck internal constructor(private val window: Activity, private val begin: (CancellationSignal, BiometricPrompt.AuthenticationCallback) -> Unit) {
    /** [title] says what it is for. */
    @RequiresPermission(Manifest.permission.USE_BIOMETRIC)
    constructor(window: Activity, title: String) : this(window, { signal, callback ->
        BiometricPrompt.Builder(window).setTitle(title).setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL).build().authenticate(signal, window.mainExecutor, callback)
    })

    suspend fun ask(): Answer = suspendCancellableCoroutine { asker -> Question(asker).ask() }

    private inner class Question(private val asker: CancellableContinuation<Answer>) : BiometricPrompt.AuthenticationCallback() {
        private val signal = CancellationSignal()
        private var isOver = false

        /** The system ends its question with its window, but it does not always say so to a window that is gone. A yes that comes after the window was left is worth nothing. */
        private val watcher = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(activity: Activity) = end(Answer.Cancelled)
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = end(Answer.Cancelled)
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        }

        fun ask() {
            if (window.isFinishing || window.isDestroyed) return end(Answer.Cancelled)
            window.registerActivityLifecycleCallbacks(watcher)
            asker.invokeOnCancellation { window.mainExecutor.execute { end(Answer.Cancelled) } }
            try {
                begin(signal, this)
            } catch (_: RuntimeException) {
                end(Answer.Failed)
            }
        }

        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = end(Answer.Confirmed)
        override fun onAuthenticationError(code: Int, text: CharSequence) = end(answer(code))

        private fun end(answer: Answer) {
            if (isOver) return
            isOver = true
            window.unregisterActivityLifecycleCallbacks(watcher)
            if (answer != Answer.Confirmed) signal.cancel()
            if (asker.isActive) asker.resume(answer)
        }
    }

    companion object {
        /** Android's plain word that a screen lock is set. Nothing else says that there is none. */
        fun canAsk(keyguard: KeyguardManager) = keyguard.isDeviceSecure

        /** No error is a yes. */
        internal fun answer(code: Int) = when (code) {
            // The person, the system, or time.
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> Answer.Cancelled
            else -> Answer.Failed
        }
    }
}

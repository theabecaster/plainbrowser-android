package com.plainbrowser.platform.android

import android.hardware.biometrics.BiometricPrompt
import com.plainbrowser.core.browsercore.OwnerCheck.Answer
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemOwnerCheckTests {
    /** Too many tries, no sensor, no lock, a number nobody knows: nothing that goes wrong opens anything. */
    @Test fun noErrorIsAYes() {
        val ended = setOf(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT)
        for (code in -1..40) assertEquals("error $code", if (code in ended) Answer.Cancelled else Answer.Failed, SystemOwnerCheck.answer(code))
        assertEquals(Answer.Failed, SystemOwnerCheck.answer(BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL))
    }
}

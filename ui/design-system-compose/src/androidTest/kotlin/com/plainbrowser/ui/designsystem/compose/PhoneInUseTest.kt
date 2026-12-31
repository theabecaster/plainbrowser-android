package com.plainbrowser.ui.designsystem.compose

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.phone.PhoneSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Says which contrast this phone goes by, for which there is no command, and changes nothing. `phone_in_use` (scripts/lib/phone-state.zsh) tells the rest. */
@RunWith(AndroidJUnit4::class)
class PhoneInUseTest {
    @Test fun theContrast() {
        val contrast = contrastInUse()
        instrumentation.sendStatus(2, Bundle().apply { putString("plainNote", "in use: contrast $contrast") })
        // A person may have chosen another; the emulators have none.
        if (PhoneSettings.isEmulator) assertEquals(0f, contrast, 0f)
    }
}

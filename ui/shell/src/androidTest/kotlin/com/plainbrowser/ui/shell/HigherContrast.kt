package com.plainbrowser.ui.shell

import android.app.UiAutomation
import android.app.UiModeManager
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell

/** A setting of the whole phone, put back afterwards: for an emulator alone. */
internal fun inHigherContrast(work: () -> Unit) {
    val shell = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    val was = PhoneShell.ask(shell, "settings get secure contrast_level").trim()
    val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
    val before = modes.contrast
    try {
        PhoneSettings.set("secure", "contrast_level", "1.0")
        eventually("higher contrast", 1f) { modes.contrast }
        work()
    } finally {
        PhoneSettings.putBack {
            set("secure", "contrast_level", was)
            eventually("the contrast is as it was", before) { modes.contrast }
        }
    }
}

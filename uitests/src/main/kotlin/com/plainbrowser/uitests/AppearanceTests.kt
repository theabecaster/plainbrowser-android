package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The light or dark that was chosen in Settings, in a process that has just begun. */
@RunWith(AndroidJUnit4::class)
class AppearanceTests {
    /** Android keeps the choice for the app, whatever its store holds. */
    @After fun end() = PhoneSettings.putBack {
        setNight("no")
        val app = launched(TestIsolation.RESET)
        app.choose("System")
        app.terminate()
    }

    private fun launched(vararg arguments: String) = IsolatedApp(*arguments, store = TestIsolation.TEST_STORE).apply {
        launch()
        waitForStoreReady()
    }

    private fun press(what: BySelector) = checkNotNull(device.wait(Until.findObject(what), IsolatedApp.LAUNCH_MS)) { "no $what" }.click()

    private fun IsolatedApp.choose(appearance: String) {
        closeField()
        tap("browserMore")
        press(By.res("menu.settings"))
        press(By.res("settings.appearance"))
        // The row stands at one of the names itself, under the menu.
        checkNotNull(IsolatedApp.waitFor { device.findObjects(By.pkg(ID).text(appearance)).lastOrNull() }) { "no $appearance" }.click()
    }

    /** From its first look on, and no other look after it: nothing flashes while the settings are read. */
    private fun looksOnly(look: String, other: String) {
        val app = launched()
        app.closeField()
        assertEquals("$look and $other", 1 to 0, app.noted(look) to app.noted(other))
        app.terminate()
    }

    @Test fun theChoiceHoldsFromTheFirstFrameWhateverThePhoneIs() {
        PhoneSettings.setNight("no")
        launched(TestIsolation.RESET).run {
            choose("Dark")
            waitForNote(NIGHT)
            terminate()
        }
        looksOnly(NIGHT, DAY)
        PhoneSettings.setNight("yes")
        launched().run {
            choose("Light")
            waitForNote(DAY)
            terminate()
        }
        looksOnly(DAY, NIGHT)
        launched().run {
            choose("System")
            waitForNote(NIGHT)
            terminate()
        }
        looksOnly(NIGHT, DAY)
    }

    private companion object {
        const val NIGHT = "lookNight"
        const val DAY = "lookDay"
    }
}

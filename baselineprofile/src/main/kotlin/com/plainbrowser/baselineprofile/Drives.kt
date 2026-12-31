package com.plainbrowser.baselineprofile

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.plainbrowser.testing.phone.Hands
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.testing.support.TestServer
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the Baseline Profile is recorded from, one test for each line of `drives.tsv`; `scripts/profile.sh` runs them and fetches what Android wrote down. They start
 * Plain as a person does, with its ordinary store, so they run on an emulator alone.
 *
 * Not `BaselineProfileRule`: Macrobenchmark 1.5.0 asks every process with Plain's name to save its profile and gives up when one does not answer, and the
 * renderer of a WebView has nothing to answer with (as in `Journeys`).
 */
@RunWith(AndroidJUnit4::class)
class Drives {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val hands = Hands(APP)

    @Before fun onlyOnAnEmulator() = check(Build.HARDWARE == "ranchu") { "${Build.HARDWARE} is no emulator: its Plain may be somebody's" }

    @Test fun launch() = recorded { start("-a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $APP/com.plainbrowser.app.IconDawn") }

    /** From a dead process, as another app sends it. */
    @Test fun link() = TestServer().use { server ->
        recorded { openLink(server) }
    }

    /** The search opens by a tap, and closes by one and under a finger. */
    @Test fun addressFocus() = onAPage {
        hands.openSearch()
        hands.closeSearch()
        hands.openSearch()
        hands.pullSearchDown()
    }

    /** A page of an address that was typed, one of a link, Back and Reload, and the menus of both. */
    @Test fun bar() = onAPage { server ->
        hands.open(server.address("/a"), title = "Page A")
        hands.follow("Go to B")
        hands.waitForText("Page B")
        hands.tap("browserBack")
        hands.waitForText("Page A")
        hands.tap("browserReload")
        hands.waitForText("Page A")
        for (button in listOf("browserReload", "browserBack")) {
            hands.holdDown(button)
            hands.waitForRest()
            device.pressBack()
            hands.waitForRest()
        }
    }

    /** A field of a page, with the keyboard. */
    @Test fun form() = onAPage { server ->
        hands.open(server.address("/login"), title = "Sign In")
        checkNotNull(device.wait(Until.findObject(By.pkg(APP).clazz("android.widget.EditText")), WAIT_MS)) { "the form has no field" }.click()
        hands.waitForRest()
        device.pressBack()
        hands.waitForRest()
    }

    /** Nobody listens at the address any more. */
    @Test fun failedPage() = onAPage {
        hands.enter(TestServer().use { it.address("/a") })
        hands.tap("pageStateButton")
        hands.waitForRest()
    }

    @Test fun pageSheet() = onAPage {
        hands.tap("browserMore")
        hands.waitForRest()
        device.pressBack()
        hands.waitForRest()
    }

    private fun onAPage(drive: (TestServer) -> Unit) = TestServer().use { server ->
        recorded {
            openLink(server)
            drive(server)
        }
    }

    private fun openLink(server: TestServer) {
        start("-a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d http://${server.address("/place/text")} -p $APP")
        hands.waitForText("Place")
    }

    private fun start(words: String) {
        shell("am start -W $words").let { check("Status: ok" in it) { it } }
        val _ = hands.waitForBar()
    }

    private fun recorded(drive: () -> Unit) {
        shell("am force-stop $APP")
        drive()
        // Android counts the start as over some seconds after the first frame, and what Plain does late comes then too: the engine, the store.
        Thread.sleep(8_000)
        val said = shell("am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE $APP/androidx.profileinstaller.ProfileInstallReceiver")
        check("result=$SAVED" in said) { "Plain did not save its profile: $said" }
        Thread.sleep(1_000)
        shell("am force-stop $APP")
    }

    private fun shell(command: String) = PhoneShell.ask(InstrumentationRegistry.getInstrumentation().uiAutomation, command)

    private companion object {
        const val APP = BuildConfig.TESTED_APP
        const val WAIT_MS = 15_000L
        const val SAVED = 12
    }
}

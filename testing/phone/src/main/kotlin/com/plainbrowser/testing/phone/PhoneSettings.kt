package com.plainbrowser.testing.phone

import android.app.UiAutomation
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/**
 * The one way for a test to change the phone itself: a setting, its look, its lock. Tests also run on a person's phone, and one that ends in the middle puts
 * nothing back. So each change skips the test there and says why, and `sourceRules` finds such a command anywhere else.
 */
object PhoneSettings {
    val isEmulator = isEmulator(Build.HARDWARE)

    internal fun isEmulator(hardware: String?) = hardware == "ranchu" || hardware == "goldfish"

    private fun onlyOnAnEmulator(change: String) = assumeTrue("not on a person's phone: $change", isEmulator)

    private fun run(command: String) {
        onlyOnAnEmulator(command)
        // What a person uses beside the screen, TalkBack among it, goes on meanwhile.
        val automation = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val _ = PhoneShell.ask(automation, command)
    }

    /** For what comes after a test, also after a skipped one: where nothing was changed there is nothing to put back, and a second skip would count as a failure. */
    fun putBack(change: PhoneSettings.() -> Unit) { if (isEmulator) change() }

    /** @param value as `settings get` says it, so "null" takes the row away */
    fun set(table: String, row: String, value: String) = run(if (value == "null") "settings delete $table $row" else "settings put $table $row $value")

    fun setNight(mode: String) = run("cmd uimode night $mode")

    /** The language of one app alone, which the phone keeps. None: the phone's own. */
    fun setLanguage(app: String, language: String?) = run("cmd locale set-app-locales $app --user current" + if (language == null) "" else " --locales $language")

    fun setBatterySaver(on: Boolean) {
        // It cannot be on while the phone charges.
        if (on) run("cmd battery unplug")
        run("cmd power set-mode ${if (on) 1 else 0}")
        if (!on) run("cmd battery reset")
    }

    /**
     * Upright or on its side, whatever the phone's own switch says. Android writes both down as the phone's settings.
     *
     * @param automation the one that the test goes on with: another kind ends it, and the phone turns back with it
     */
    fun setRotation(isTurned: Boolean, automation: UiAutomation = testsOwnAutomation()) {
        onlyOnAnEmulator("a rotation that stays")
        check(automation.setRotation(if (isTurned) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)) { "the screen does not turn" }
    }

    /** The automation that a test has already: another kind would end that one. */
    private fun testsOwnAutomation() = InstrumentationRegistry.getInstrumentation().uiAutomation

    fun setHot(hot: Boolean) = run(if (hot) "cmd thermalservice override-status 3" else "cmd thermalservice reset")

    /** Android's own firewall for one app, as the switches of a phone's settings use it. */
    fun setNetworkClosed(app: String, isClosed: Boolean) {
        run("cmd connectivity set-chain3-enabled $isClosed")
        run("cmd connectivity set-package-networking-enabled ${!isClosed} $app")
    }

    fun setPin(pin: String) = run("locksettings set-pin $pin")
    fun clearPin(pin: String) = run("locksettings clear --old $pin")

    fun screenOff() = run("input keyevent KEYCODE_SLEEP")

    /** From sleep to the field for the PIN. */
    fun screenOn() {
        run("input keyevent KEYCODE_WAKEUP")
        run("wm dismiss-keyguard")
    }

    fun enter(pin: String) {
        run("input text $pin")
        run("input keyevent KEYCODE_ENTER")
    }

    /** Android's switch for developers, "Don't keep activities". It has no command, and only `am instrument --no-hidden-api-checks` may call this. */
    fun keepActivities(keep: Boolean) {
        onlyOnAnEmulator("Don't keep activities")
        val automation = testsOwnAutomation()
        automation.adoptShellPermissionIdentity("android.permission.SET_ALWAYS_FINISH")
        try {
            val service = checkNotNull(Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null))
            Class.forName("android.app.IActivityManager").getMethod("setAlwaysFinish", Boolean::class.java).invoke(service, !keep)
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }
}

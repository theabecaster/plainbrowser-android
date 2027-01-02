package com.plainbrowser.app

import android.app.KeyguardManager
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The lock in Plain's own window with Android's own question and a real PIN. It changes the screen lock: an emulator's, from `scripts/private-lock-emulator.sh` alone. */
@RunWith(AndroidJUnit4::class)
class PrivateLockWithPinTest {
    private lateinit var window: BrowserActivity
    private val keyguard get() = instrumentation.targetContext.getSystemService(KeyguardManager::class.java)
    private val isLocked get() = window.findViewById<PrivateCoverView>(Design.id.privateCover)?.run { isShown && isLocked } == true

    @Before fun begin() {
        assumeTrue("not asked to lock the phone", PhoneSettings.isEmulator && InstrumentationRegistry.getArguments().getString("lockPhone") == "yes")
        PhoneSettings.setPin(PIN)
        eventually("there is a screen lock") { true.takeIf { keyguard.isDeviceSecure } }
        window = launch()
        onMain {
            TestOwner.isReal = true
            TestOwner.asked = 0
            windows.store.open(window = window.id, url = "https://bittern.example/", isPrivate = true)
        }
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        window.clearForPage()
    }

    @After fun end() {
        if (!::window.isInitialized) return
        onMain {
            TestOwner.isReal = false
            windows.store.closeAllTabs(window.id, isPrivate = true)
        }
        window.end()
        if (keyguard.isDeviceSecure) PhoneSettings.clearPin(PIN)
    }

    private fun leaveAndReturn() {
        shell("input keyevent KEYCODE_HOME")
        eventually("it is left") { true.takeIf { !window.isSeen } }
        // Not comeToFront: Android's question takes the keys at once.
        window.getSystemService(android.app.ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == window.taskId }.moveToFront()
    }

    private fun theQuestion(number: Int) {
        eventually("Android asks", { "asked ${TestOwner.asked} times" }) { true.takeIf { TestOwner.asked == number && !window.hasWindowFocus() } }
        // The keys reach the question once it stands still.
        SystemClock.sleep(1_500)
    }

    private fun tapUnlock() {
        eventually("the button is awake") { true.takeIf { window.hasWindowFocus() && window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        onMain { check(window.findViewById<View>(Design.id.privateLockUnlock).performClick()) }
    }

    @Test fun thePinOpensThePage() {
        leaveAndReturn()
        theQuestion(1)
        assertTrue(onMain { isLocked })
        PhoneSettings.enter(PIN)
        eventually("open") { true.takeIf { !isLocked && window.hasWindowFocus() && window.showsPrivate } }
        assertEquals("the question was no leaving", 1, onMain { TestOwner.asked })
    }

    @Test fun backAndHomeAreNoAnswer() {
        leaveAndReturn()
        theQuestion(1)
        shell("input keyevent KEYCODE_BACK")
        // Where the question has the keyboard up, the first one only closes that.
        SystemClock.sleep(1_500)
        if (onMain { !window.hasWindowFocus() }) shell("input keyevent KEYCODE_BACK")
        eventually("its own screen again") { true.takeIf { window.hasWindowFocus() && isLocked } }
        assertEquals("it does not ask again by itself", 1, onMain { TestOwner.asked })
        tapUnlock()
        theQuestion(2)
        leaveAndReturn()
        theQuestion(3)
        assertTrue(onMain { isLocked })
        PhoneSettings.enter(PIN)
        eventually("open") { true.takeIf { !isLocked } }
    }

    /** The phone itself is locked and opened while Plain asks. */
    @Test fun thePhoneIsLockedMeanwhile() {
        leaveAndReturn()
        theQuestion(1)
        PhoneSettings.screenOff()
        eventually("it is left") { true.takeIf { !window.isSeen } }
        PhoneSettings.screenOn()
        // The field for the PIN comes with a motion, and keys before that are lost.
        SystemClock.sleep(1_500)
        PhoneSettings.enter(PIN)
        theQuestion(2)
        assertTrue("the phone's own PIN opened nothing here", onMain { isLocked })
        PhoneSettings.enter(PIN)
        eventually("open") { true.takeIf { !isLocked && window.showsPrivate } }
    }

    /** Taking the lock off needed the PIN. */
    @Test fun aScreenLockThatIsTakenOffLocksNobodyOut() {
        shell("input keyevent KEYCODE_HOME")
        eventually("it is left, and locked") { true.takeIf { !window.isSeen && services().privateLock.isLocked } }
        PhoneSettings.clearPin(PIN)
        eventually("no screen lock") { true.takeIf { !keyguard.isDeviceSecure } }
        comeToFront(window)
        eventually("open") { true.takeIf { !isLocked && window.showsPrivate } }
        assertFalse(onMain { services().privateLock.isLocked })
        assertEquals(0, onMain { TestOwner.asked })
    }

    private fun services() = (window.application as PlainApplication).services

    private companion object { const val PIN = "1111" }
}

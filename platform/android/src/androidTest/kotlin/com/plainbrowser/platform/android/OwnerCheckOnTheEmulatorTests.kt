package com.plainbrowser.platform.android

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.OwnerCheck.Answer
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a window goes through while Android asks for the owner with a real PIN: whether it stops, and if that comes before the answer. The private lock takes a window that
 * stops for one that was left. Only through `scripts/card-key-emulator.sh owner`, which looks afterwards that no lock is left.
 */
@RunWith(AndroidJUnit4::class)
class OwnerCheckOnTheEmulatorTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val keyguard = instrumentation.context.getSystemService(KeyguardManager::class.java)
    private val told = CopyOnWriteArrayList<String>()
    private lateinit var window: Activity
    private var began = false

    private val watcher = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) { told += "start" }
        override fun onActivityResumed(activity: Activity) { told += "resume" }
        override fun onActivityPaused(activity: Activity) { told += "pause" }
        override fun onActivityStopped(activity: Activity) { told += "stop" }
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    @Before fun begin() {
        assumeTrue(PhoneSettings.isEmulator && InstrumentationRegistry.getArguments().getString("lockPhone") == "yes" && !keyguard.isDeviceSecure)
        began = true
        PhoneSettings.setPin(PIN)
        waitFor("a screen lock") { SystemOwnerCheck.canAsk(keyguard) }
        window = instrumentation.startActivitySync(Intent(instrumentation.context, BareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("the window") { window.hasWindowFocus() }
        window.registerActivityLifecycleCallbacks(watcher)
    }

    @After fun end() {
        if (!began) return
        window.finish()
        // After too many wrong tries Android takes no PIN for a while, the right one included.
        waitFor("no screen lock", 90_000) {
            if (keyguard.isDeviceSecure) PhoneSettings.clearPin(PIN)
            !keyguard.isDeviceSecure
        }
    }

    private fun waitFor(what: String, atMost: Long = 20_000, holds: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + atMost
        while (!holds()) {
            check(SystemClock.elapsedRealtime() < end) { "$what: it never happened, $told" }
            SystemClock.sleep(50)
        }
    }

    /** [act] is what the person does once the question is there. */
    private fun answer(name: String, act: () -> Unit): Answer = runBlocking {
        told.clear()
        val answer = async(Dispatchers.Main) { SystemOwnerCheck(window, "Plain test").ask().also { told += "$it" } }
        launchOnceAsked(act)
        withTimeout(40_000) { answer.await() }.also {
            waitFor("its end") { told.size > 0 }
            println("OWNER $name: $told")
        }
    }

    private suspend fun launchOnceAsked(act: () -> Unit) = kotlinx.coroutines.withContext(Dispatchers.Default) {
        waitFor("the question") { !window.hasWindowFocus() }
        // The keys reach the question once it stands still.
        SystemClock.sleep(1_500)
        act()
    }

    private fun shell(command: String) = PhoneShell.ask(instrumentation.uiAutomation, command)
    private fun global(action: Int) { val _ = instrumentation.uiAutomation.performGlobalAction(action) }

    @Test fun aYesWithThePinIsNoLeaving() {
        assertEquals(Answer.Confirmed, answer("yes") { PhoneSettings.enter(PIN) })
        waitFor("the window again") { window.hasWindowFocus() }
        assertFalse("the window stops for the question: $told", "stop" in told)
    }

    @Test fun backIsANo() {
        assertEquals(Answer.Cancelled, answer("back") {
            global(AccessibilityService.GLOBAL_ACTION_BACK)
            // Where the question has the keyboard up, the first one only closes that.
            SystemClock.sleep(1_500)
            if (told.isEmpty()) global(AccessibilityService.GLOBAL_ACTION_BACK)
        })
        assertFalse("$told", "stop" in told)
    }

    /** By the gesture's way and by the key's, and again each time: once in a while Android took the first Home for its own question alone. */
    @Test fun homeEndsTheQuestionAndStopsTheWindow() {
        for (round in 1..8) {
            val began = SystemClock.elapsedRealtime()
            assertEquals(Answer.Cancelled, answer("home $round") { if (round % 2 == 0) shell("input keyevent KEYCODE_HOME") else global(AccessibilityService.GLOBAL_ACTION_HOME) })
            val after = SystemClock.elapsedRealtime() - began
            val end = SystemClock.elapsedRealtime() + 5_000
            while ("stop" !in told && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
            val front = shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }?.trim()
            println("OWNER home $round: $told after $after ms, the window has the keys: ${window.hasWindowFocus()}, in front: $front")
            if ("stop" !in told) {
                global(AccessibilityService.GLOBAL_ACTION_HOME)
                waitFor("its stop") { "stop" in told }
            }
            instrumentation.context.getSystemService(ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == window.taskId }.moveToFront()
            waitFor("the window again") { window.hasWindowFocus() }
        }
    }

    @Test fun aPhoneThatIsLockedMeanwhileEndsTheQuestion() {
        assertEquals(Answer.Cancelled, answer("locked") { PhoneSettings.screenOff() })
        waitFor("its stop") { "stop" in told }
        println("OWNER locked, all: $told")
        PhoneSettings.screenOn()
        // The field for the PIN comes with a motion, and keys before that are lost.
        SystemClock.sleep(1_500)
        PhoneSettings.enter(PIN)
        waitFor("the window again") { window.hasWindowFocus() }
        println("OWNER unlocked, all: $told")
        assertEquals("the next question is a new one", Answer.Confirmed, answer("after") { PhoneSettings.enter(PIN) })
    }

    /** Too many wrong tries are no word that there is no lock. */
    @Test fun wrongPinsNeverOpen() {
        val answer = answer("wrong") {
            repeat(5) {
                PhoneSettings.enter("9999")
                // Nothing tells that a PIN was refused, and the next one is typed only after that.
                SystemClock.sleep(1_000)
                println("OWNER wrong ${it + 1}: $told, the window has the keys: ${window.hasWindowFocus()}")
            }
            SystemClock.sleep(1_000)
            if (told.none { it in Answer.entries.map(Answer::name) }) global(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        assertTrue("$answer", answer != Answer.Confirmed)
        assertTrue("there is still a lock", SystemOwnerCheck.canAsk(keyguard))
    }

    @Test fun onlyASettingTakesTheLockAway() {
        PhoneSettings.clearPin(PIN)
        waitFor("no screen lock") { !SystemOwnerCheck.canAsk(keyguard) }
        val answer = runBlocking(Dispatchers.Main) { withTimeout(20_000) { SystemOwnerCheck(window, "Plain test").ask() } }
        println("OWNER no lock: $answer")
        assertEquals("the question itself opens nothing", Answer.Failed, answer)
    }

    private companion object { const val PIN = "1111" }
}

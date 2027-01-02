package com.plainbrowser.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck.Answer
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import com.plainbrowser.ui.shell.R as Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android's own question in a window of Plain, as a page's file input brings it up for the camera. It needs no page, so it also runs where the WebView is too old to open one. */
@RunWith(AndroidJUnit4::class)
class AndroidsQuestionOnThePhoneTest {
    private val app get() = instrumentation.targetContext

    /** @param button the end of the name that Android's button has */
    private fun press(button: String) {
        val node = checkNotNull(waitFor {
            roots().firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_${button}_button")?.firstOrNull() }
        }) { "Android does not ask" }
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun isGranted(permission: String = Manifest.permission.CAMERA) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun inAWindow(test: (AppServices, EngineTab, BrowserActivity) -> Unit) {
        assertFalse("the camera is given already", isGranted())
        val window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY))
        try {
            val id = onMain { windows.store.open(url = "http://127.0.0.1:9/", window = window.id) }
            val services = (app.applicationContext as PlainApplication).services
            val tab = checkNotNull(waitFor { onMain { services.browser().pages.tab(id) } }) { "no tab" }
            test(services, tab, window)
        } finally {
            onMain {
                for (each in windows.store.windows) {
                    windows.store.closeAllTabs(each.id)
                    (windows.live(each.id) as BrowserActivity?)?.finishAndRemoveTask()
                }
            }
        }
    }

    @Test fun aNoAndThenAYesForTheCamera() = inAWindow { services, tab, _ ->
        for ((button, isAllowed) in listOf("deny" to false, "allow_foreground_only" to true)) runBlocking {
            val may = async(Dispatchers.Main) { services.permissions.mayTakePictures(tab) { true } }
            withContext(Dispatchers.IO) { press(button) }
            assertEquals(button, isAllowed, may.await())
            assertEquals(isAllowed, isGranted())
        }
    }

    /** The recogniser is a scripted one; the question is Android's. A no says nothing more, and a yes listens at once, in a field that has its keys again. */
    @Test fun theFieldsMicrophoneAsksAndListensAtOnce() {
        assertFalse("the microphone is given already", isGranted(Manifest.permission.RECORD_AUDIO))
        val window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY, "-PlainFieldSheet", "-PlainTestDictation"))
        try {
            onMain { val _ = window.field }
            val mic = eventually("the microphone") { window.findViewById<View>(Shell.id.fieldMic)?.takeIf { it.alpha == 1f && it.contentDescription == "Dictate" } }
            onMain { mic.performClick() }
            press("deny")
            eventually("it rests again") { true.takeIf { mic.contentDescription == "Dictate" && window.hasWindowFocus() } }
            assertEquals("", onMain { window.field.text.toString() })
            onMain { mic.performClick() }
            press("allow_foreground_only")
            eventually("it is heard", { window.field.text }) { true.takeIf { window.typed == "plain browser" } }
            eventually("it goes on, with the keys") { true.takeIf { mic.contentDescription == "Stop Dictation" && window.isInField && window.hasKeyboard } }
            onMain { mic.performClick() }
            val clear = eventually("Clear takes its place") { window.findViewById<View>(Shell.id.fieldClear)?.takeIf { it.alpha == 1f } }
            assertEquals("plain browser", onMain { window.typed })
            onMain { clear.performClick() }
            eventually("the microphone again") { true.takeIf { mic.alpha == 1f && mic.contentDescription == "Dictate" } }
            onMain { mic.performClick() }
            eventually("it listens") { true.takeIf { mic.contentDescription == "Stop Dictation" } }
            // The shade lies over Plain for a moment, and the person is still with it.
            val phone = instrumentation.uiAutomation
            assertTrue(phone.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
            try { eventually("the shade has the keys") { true.takeIf { !window.hasWindowFocus() } } } finally { val _ = phone.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            eventually("the keys are back") { true.takeIf { window.hasWindowFocus() } }
            assertEquals("Stop Dictation", onMain { mic.contentDescription })
        } finally { window.end() }
    }

    /** Nothing can listen yet, so Android is not asked for the microphone. */
    @Test fun aLanguageThatIsMissingComesFirst() {
        val window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY, "-PlainFieldSheet", "-PlainTestDictation", "-PlainTestDictationLanguage", "missing"))
        try {
            onMain { val _ = window.field }
            val mic = eventually("the microphone") { window.findViewById<View>(Shell.id.fieldMic)?.takeIf { it.alpha == 1f } }
            assertEquals(null, onMain { mic.stateDescription })
            onMain { mic.performClick() }
            eventually("it says so") { true.takeIf { mic.stateDescription == "Downloading" && mic.contentDescription == "Dictate" } }
            checkNotNull(waitFor { roots().firstNotNullOfOrNull { it.findAccessibilityNodeInfosByText("Dictation works once English has downloaded")?.firstOrNull() } }) { "no words" }
            assertTrue("nobody is asked", onMain { window.hasWindowFocus() })
        } finally { window.end() }
    }

    /** Another language, size of text or mode makes the window's views anew. What the phone can do is known by the time the field opens, and the microphone is in its first frame. */
    @Test fun aWindowMadeAnewKnowsItsMicrophone() {
        val window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY, "-PlainTestDictation"))
        try {
            window.clearForPage()
            onMain {
                val before = window.screen
                window.onConfigurationChanged(Configuration(window.resources.configuration).apply { fontScale += 0.1f })
                assertFalse("the views are others", before === window.screen)
                val _ = window.field
                assertEquals("Dictate 1.0", window.findViewById<View>(Shell.id.fieldMic)?.let { "${it.contentDescription} ${it.alpha}" })
            }
        } finally { window.end() }
    }

    /** The locked screen lies over the stop button. The microphone was allowed by the case before. */
    @Test fun theLockEndsTheListening() {
        val window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY, "-PlainFieldSheet", "-PlainTestDictation"))
        val services = (app.applicationContext as PlainApplication).services
        try {
            onMain {
                TestOwner.hasLock = true
                TestOwner.answer = { Answer.Cancelled }
                val _ = windows.store.open(window = window.id, url = "https://bittern.example/", isPrivate = true)
            }
            eventually("the private screen") { true.takeIf { window.showsPrivate } }
            // An empty one beside it, whose field has a microphone.
            onMain { val _ = windows.store.open(window = window.id, isPrivate = true) }
            onMain { val _ = window.field }
            val mic = eventually("the microphone") { window.findViewById<View>(Shell.id.fieldMic)?.takeIf { it.alpha == 1f && it.contentDescription == "Dictate" } }
            onMain { mic.performClick() }
            eventually("it is heard") { true.takeIf { window.typed == "plain browser" && window.screen.dictation!!.isListening } }
            onMain {
                services.privateLock.appLeft()
                assertTrue("locked", window.findViewById<PrivateCoverView>(Design.id.privateCover).isLocked)
                assertFalse("it still listens", window.screen.dictation!!.isListening)
            }
            eventually("the field has gone") { true.takeIf { !window.isInField && !window.hasKeyboard } }
            eventually("it has asked by itself") { true.takeIf { TestOwner.asked > 0 && !services.privateLock.isUnlocking } }
            onMain {
                TestOwner.answer = { Answer.Confirmed }
                window.findViewById<View>(Design.id.privateLockUnlock).performClick()
            }
            eventually("open") { true.takeIf { !services.privateLock.isLocked } }
            assertFalse("it listens again by itself", onMain { window.screen.dictation!!.isListening })
        } finally {
            onMain {
                windows.store.closeAllTabs(window.id, isPrivate = true)
                TestOwner.hasLock = false
            }
            window.end()
        }
    }

    /** `androids-question-phone.sh` has taken the camera away, as Android's settings do. */
    @Test fun whatTheSettingsTookAwayNeedsTheSettings() = inAWindow { services, _, window ->
        checkNotNull(waitFor { true.takeIf { onMain { window.hasWindowFocus() } } }) { "no focus" }
        runBlocking(Dispatchers.Main) {
            assertEquals(AccessState.NEVER_ASKED, services.access.state(SystemFeature.CAMERA, mayExplain = false))
            val begun = System.nanoTime()
            val how = window.askAndroid(listOf(Manifest.permission.CAMERA))
            val took = (System.nanoTime() - begun) / 1_000_000
            assertEquals("after $took ms", BrowserActivity.Asked.Unseen, how)
        }
    }
}

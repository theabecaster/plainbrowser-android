package com.plainbrowser.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.SystemFeature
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

    private fun isGranted() = app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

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

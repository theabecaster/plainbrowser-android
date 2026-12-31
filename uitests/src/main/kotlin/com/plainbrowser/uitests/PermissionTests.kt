package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.plainbrowser.testing.support.TestAddress
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android's question about a permission, asked by a window of the tests until the browser asks one (docs/plan/02, 7.18). */
@RunWith(AndroidJUnit4::class)
class PermissionTests {
    @After fun end() { shell("am force-stop $ID") }

    private fun asks() = IsolatedApp(entry = TestAddress.PERMISSION).apply {
        // The tools that install the app may grant everything.
        shell("pm revoke $ID android.permission.POST_NOTIFICATIONS")
        shell("pm clear-permission-flags $ID android.permission.POST_NOTIFICATIONS user-set user-fixed")
        launch()
        Deeds.act("ask") { tap("permissionAsk") }
    }

    @Test fun aPermissionRefusedAndGranted() {
        for ((button, answer) in listOf("deny" to "refused", "allow" to "granted")) {
            val _ = asks()
            val choice = checkNotNull(device.wait(Until.findObject(By.res("com.android.permissioncontroller", "permission_${button}_button")), IsolatedApp.waitMs)) { "no $button button" }
            Deeds.act("answer") { choice.click() }
            assertEquals(answer, IsolatedApp.waitForValue("permissionAnswer") { true })
        }
    }

    /** The question stays when the app that asked is ended. The next test must start all the same. */
    @Test fun aQuestionLeftOpenDoesNotStopTheNextLaunch() {
        val _ = asks()
        val question = By.res("com.android.permissioncontroller", "permission_deny_button")
        assertTrue(device.wait(Until.hasObject(question), IsolatedApp.waitMs))
        IsolatedApp().run { launch(); waitForStoreReady() }
        assertTrue(device.wait(Until.gone(question), IsolatedApp.waitMs))
    }
}

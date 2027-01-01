package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import com.plainbrowser.testing.support.TestServer
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.MARKER
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android's question about a permission, which a page brings up once the person has allowed its site. */
@OpensPages
@RunWith(AndroidJUnit4::class)
class PermissionTests {
    @After fun end() { shell("am force-stop $ID") }

    @Test fun aPermissionRefusedAndGranted() = TestServer().use { server ->
        LocationQuestion.ask(server)
        val no = LocationQuestion.find(LocationQuestion.deny)
        Deeds.act("answer") { no.click() }
        assertTrue(device.wait(Until.hasObject(By.pkg(ID).textStartsWith("Location denied")), IsolatedApp.waitMs))
        assertFalse(LocationQuestion.isGranted)
        LocationQuestion.ask(server)
        LocationQuestion.allow()
    }

    /** The question stays when the app that asked is ended. The next test must start all the same. */
    @Test fun aQuestionLeftOpenDoesNotStopTheNextLaunch() = TestServer().use { server ->
        LocationQuestion.ask(server)
        val _ = LocationQuestion.find(LocationQuestion.deny)
        IsolatedApp().run { launch(); waitForStoreReady() }
        assertTrue(device.wait(Until.gone(LocationQuestion.deny), IsolatedApp.waitMs))
    }

    /**
     * Android does not report the window that a dialog lies over, so only the provider can say what a log in it says. The second page comes while the question of the
     * first stands there.
     */
    @Test fun aLogChangesUnderADialog() = TestServer().use { server ->
        val app = IsolatedApp()
        app.launch()
        app.waitForStoreReady()
        for (before in 0..1) {
            server.open("/location")
            app.waitForNote("command open", after = before)
            val _ = LocationQuestion.find(By.pkg(ID).res("android:id/button1"))
        }
        assertEquals("${IsolatedApp.providedValue(MARKER)}", 2, app.providedNote("command open"))
    }
}

/** A page of [TestServer] asks for the location, the person allows the site, and Android has its question. */
internal object LocationQuestion {
    private const val ANDROID = "com.android.permissioncontroller"
    private val PERMISSIONS = listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION")
    val deny: BySelector = By.res(ANDROID, "permission_deny_button")
    val allow: BySelector = By.res(ANDROID, "permission_allow_foreground_only_button")
    val isGranted get() = "${PERMISSIONS[0]}: granted=true" in shell("dumpsys package $ID")

    fun ask(server: TestServer) {
        // The tools that install the app may grant everything.
        for (permission in PERMISSIONS) {
            shell("pm revoke $ID $permission")
            shell("pm clear-permission-flags $ID $permission user-set user-fixed")
        }
        IsolatedApp().run { launch(); waitForStoreReady() }
        server.open("/location")
        Deeds.act("ask") { find(By.pkg(ID).res("android:id/button1")).click() }
    }

    fun find(what: BySelector) = checkNotNull(device.wait(Until.findObject(what), IsolatedApp.waitMs)) { "no $what, but ${device.findObjects(By.pkg(ID)).mapNotNull { it.text ?: it.contentDescription }} and ${IsolatedApp.providedValue(MARKER)}" }

    fun allow() {
        val choice = find(allow)
        Deeds.act("answer") { choice.click() }
        checkNotNull(IsolatedApp.waitFor { true.takeIf { isGranted } }) { "Plain got nothing" }
    }
}

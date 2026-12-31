package com.plainbrowser.uitests

import android.content.ComponentName
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A share from another app: this test is one (docs/plan/03, 2.8 item 11). What the card saves is `ShareOnThePhoneTest` in `:app`. */
@RunWith(AndroidJUnit4::class)
class ShareTests {
    private val sender = "com.plainbrowser.uitests"
    private val send get() = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://heron.example/a").putExtra(Intent.EXTRA_SUBJECT, "The heron")
    private fun inFront() = shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()
    private fun isInFront(what: String) = IsolatedApp.waitFor { true.takeIf { " $what" in inFront() } } != null
    /** Other apps' lines are dropped here: this may be somebody's phone. */
    private fun inRecents() = shell("dumpsys activity recents").substringAfter("Visible recent tasks", "").lines().filter { "$ID/" in it }

    @After fun end() { shell("am force-stop $ID") }

    /** The card comes over the app that shares, no window of Plain's comes with it, nothing of it is in Recents, and that app is there again behind it. */
    @Test fun theCardComesAndGoesOverTheOtherApp() {
        val app = IsolatedApp(store = TestIsolation.IN_MEMORY)
        app.launch()
        app.waitForStoreReady()
        val packages = InstrumentationRegistry.getInstrumentation().context.packageManager
        assertEquals("one entry in the share sheet", listOf("com.plainbrowser.app.ShareActivity"), packages.queryIntentActivities(send.setPackage(ID), 0).map { it.activityInfo.name })
        IsolatedApp.startAsAnotherApp(Intent().setComponent(ComponentName(sender, "android.app.Activity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        assertTrue("the app that shares: ${inFront()}", isInFront("$sender/"))
        for (way in listOf("Cancel", "Back")) {
            IsolatedApp.startAsAnotherApp(send.setPackage(ID).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("the card", device.wait(Until.hasObject(By.text("Read Later")), IsolatedApp.waitMs))
            assertTrue(inFront(), "ShareActivity" in inFront())
            assertEquals("the window that was there", 1, shell("dumpsys activity activities").lines().count { "* Hist" in it && " $ID/" in it && "ShareActivity" !in it })
            IsolatedApp.checkOursInFront()
            if (way == "Back") device.pressBack() else device.findObject(By.text("Cancel")).click()
            assertTrue("$way leads to ${inFront()}", isInFront("$sender/"))
            // Android lists even an excluded task as long as it is the one in front.
            assertEquals("nothing of it in Recents", emptyList<String>(), inRecents().filter { "ShareActivity" in it })
        }
    }
}

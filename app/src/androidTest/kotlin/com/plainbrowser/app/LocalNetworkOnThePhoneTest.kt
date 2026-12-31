package com.plainbrowser.app

import android.Manifest
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.platform.android.mayUseLocalNetwork
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.shell.R as Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A page of the local network, from the line in its place over Android's own question to the page (docs/plan/02, 2.11). On an emulator: its neighbour is the computer. */
@RunWith(AndroidJUnit4::class)
class LocalNetworkOnThePhoneTest : PagesTest() {
    private val sentence get() = first.findViewById<TextView>(Shell.id.pageStateMessage)?.text?.toString()
    private val button get() = first.findViewById<TextView>(Shell.id.pageStateButton)

    /** One test, since the permission can be given once in a process: to take it back ends the process. */
    @Test fun allowedOnceItComesByItself() {
        assertFalse("a fresh app may not", mayUseLocalNetwork(first))
        val here = first.open("heron")
        // Nobody listens at that port: refused at once is an answer of the neighbour's, and only comes from one that is reached.
        val address = "http://10.0.2.2:61999/"
        onMain { tab(here).load(address) }
        eventually("the line in the page's place", { "$sentence" }) { true.takeIf { sentence == first.getString(LoadFailure.LocalNetwork.words) } }
        assertEquals(first.getString(Words.string.s_allow_e213c161), onMain { button.text.toString() })
        onMain { tab(here).goBack() }
        eventually("the page before was still there", { "$sentence" }) { true.takeIf { sentence == null && said(here)?.name == "heron" } }
        onMain { tab(here).load(address) }
        eventually("the line again", { "$sentence" }) { true.takeIf { sentence == first.getString(LoadFailure.LocalNetwork.words) } }
        onMain { assertTrue((button as View).performClick()) }
        val yes = checkNotNull(waitFor { automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_allow_button")?.firstOrNull() }) { "Android asks nothing" }
        assertTrue(yes.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("Plain may") { true.takeIf { first.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == 0 } }
        eventually("the neighbour has answered", { "$sentence ${tab(here).state.value.failure}" }) { true.takeIf { tab(here).state.value.failure?.reason?.let { it != LoadFailure.LocalNetwork } == true } }
    }
}

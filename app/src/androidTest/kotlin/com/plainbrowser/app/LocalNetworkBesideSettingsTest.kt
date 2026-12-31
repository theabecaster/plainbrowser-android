package com.plainbrowser.app

import android.Manifest
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.platform.android.mayUseLocalNetwork
import com.plainbrowser.ui.shell.R as Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The settings stand beside Plain on a wide screen, so that its window never stops (docs/plan/02, 2.11). In a process of its own: see [LocalNetworkOnThePhoneTest]. */
@RunWith(AndroidJUnit4::class)
class LocalNetworkBesideSettingsTest : PagesTest() {
    @Test fun thePageComesWhenTheWindowIsUsedAgain() {
        assertFalse("not allowed yet", mayUseLocalNetwork(first))
        val sentence = { first.findViewById<TextView>(Shell.id.pageStateMessage)?.text?.toString() }
        val here = first.open("heron")
        onMain { tab(here).load("http://10.0.2.2:61999/") }
        eventually("the line in the page's place", { "${sentence()}" }) { true.takeIf { sentence() == first.getString(LoadFailure.LocalNetwork.words) } }
        val failed = onMain { tab(here).state.value.failure!!.number }
        fun comesBack() = onMain {
            first.onTopResumedActivityChanged(false)
            first.onTopResumedActivityChanged(true)
        }
        comesBack()
        // No event tells of nothing: long enough for a load or a question to show.
        Thread.sleep(1000)
        assertEquals("nothing was allowed, and nothing loads", failed, onMain { tab(here).state.value.failure?.number })
        // Android names no window for a moment while one comes or goes.
        assertEquals(first.packageName, waitFor { automation.rootInActiveWindow?.packageName?.toString() })
        automation.grantRuntimePermission(first.packageName, Manifest.permission.ACCESS_LOCAL_NETWORK)
        comesBack()
        eventually("the neighbour has answered", { "${sentence()} ${tab(here).state.value.failure}" }) { true.takeIf { tab(here).state.value.failure?.reason?.let { it != LoadFailure.LocalNetwork } == true } }
        assertEquals("one load", failed + 1, onMain { tab(here).state.value.failure!!.number })
    }
}

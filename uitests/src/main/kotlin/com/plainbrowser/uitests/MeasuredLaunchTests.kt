package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.support.TestAddress
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.MARKER
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The same door in the build that is measured. */
@Measured
@RunWith(AndroidJUnit4::class)
class MeasuredLaunchTests {
    @After fun end() { IsolatedApp.shell("am force-stop $ID") }

    @Test fun aMeasuredLaunchIsIsolatedAndCountsNoMoments() {
        val app = IsolatedApp("-PlainResetStore", "-PlainIntroSeen", "YES", "-PlainHardwareProbe", store = TestIsolation.TEST_STORE)
        app.launch()
        app.waitForStoreReady()
        // Plain asks the motor what it can do soon after the start, so its engine may count already.
        assertNotNull(IsolatedApp.waitFor { IsolatedApp.nodeValue("hardwareProbe")?.takeIf { it.startsWith("motion=0 hapticFires=0 ") } })
        // Return on an empty field is felt: there is nothing to go to.
        app.pressReturn()
        assertNotNull(IsolatedApp.waitForValue("hardwareProbe") { it.startsWith("motion=0 hapticFires=1 ") })
        IsolatedApp.nodeSays(MARKER, "testStore store:ready")
        assertNull(IsolatedApp.value("plainArguments"))
    }

    @Test fun anUnknownNameEndsTheApp() {
        for (arguments in listOf(listOf("-PlainOpen", "https://example.com"), listOf("-PlainIntroSen", "YES"), listOf("-PlainTestServer", "x"))) {
            IsolatedApp.startThatEnds(TestAddress.of(ID, listOf(TestIsolation.IN_MEMORY) + arguments), "does not know the launch argument \"${arguments[0]}\"")
        }
    }
}

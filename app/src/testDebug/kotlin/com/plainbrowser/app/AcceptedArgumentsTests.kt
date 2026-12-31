package com.plainbrowser.app

import com.plainbrowser.core.browsercore.LaunchOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AcceptedArgumentsTests {
    /** The binding list of docs/plan/01, 2.11. A name more or less is a decision, not an edit. */
    @Test fun aMeasuredBuildTakesTheseAndNoOther() = assertEquals(
        "-PlainAlternateIcons -PlainFieldSheet -PlainHardwareProbe -PlainInMemoryStore -PlainIntroHaptics -PlainIntroSeen -PlainMessagesDesign -PlainMessagesOpen " +
            "-PlainPerfLeanField -PlainPerfReference -PlainPerfReferenceUnfocused -PlainResetStore -PlainShowIntro -PlainSoundtrack -PlainSplash -PlainTestStore",
        measuredArguments.keys.sorted().joinToString(" "),
    )

    /** What the iPhone's `PerfTests` pass to a Release build. */
    @Test fun theMeasuredLaunchesAreTaken() {
        val quiet = listOf("-PlainInMemoryStore", "-PlainIntroSeen", "YES")
        LaunchOptions(quiet + listOf("-PlainMessagesDesign", "scrollDeep", "-PlainMessagesOpen", "chat"), measuredArguments)
        LaunchOptions(listOf("-PlainTestStore", "-PlainResetStore", "-PlainSoundtrack", "silent", "-PlainIntroHaptics", "fake"), measuredArguments)
        assertThrows(IllegalStateException::class.java) { LaunchOptions(quiet + listOf("-PlainOpen", "https://example.com"), measuredArguments) }
    }

    /** Neither build takes what only a debug build may do, whatever step brings it. */
    @Test fun theTrafficBuildTakesFiveMore() {
        assertEquals("-PlainNetLog -PlainTestCast -PlainTestServer -PlainTestSites -PlainTestSummaries", (trafficArguments.keys - measuredArguments.keys).sorted().joinToString(" "))
        for (name in listOf("-PlainDemoProxy", "-PlainSyntheticPresses", "-PlainSystemAccess", "-PlainSystemAccessOnReturn", "-PlainNetworkPath", "-PlainAutoFillTrustsLoopback")) {
            assertThrows(name, IllegalStateException::class.java) { LaunchOptions(listOf(name), measuredArguments) }
            assertThrows(name, IllegalStateException::class.java) { LaunchOptions(listOf(name), trafficArguments) }
        }
    }

    @Test fun debugTakesEveryName() = assertNull(acceptedArguments)
}

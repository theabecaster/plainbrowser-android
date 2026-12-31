package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Each test of what Android does to the app fails when that was not done ([Deeds]). */
@RunWith(AndroidJUnit4::class)
class LifecycleNoOpTests {
    private val lifecycle = LifecycleTests()
    private val killed = KilledProcessTests()
    private val permission = PermissionTests()
    private val android = Api35Tests()

    @Test fun recreate() = Deeds.failsWithout("recreate", end = lifecycle::end) { lifecycle.recreateInPlace() }
    @Test fun killedInTheBackground() = Deeds.failsWithout("home", "kill", "back", end = lifecycle::end) { lifecycle.processDeathKeepsTabs() }
    @Test fun dropped() = Deeds.failsWithout("drop", "home", "back", end = lifecycle::end) { lifecycle.recreateKeepsAWindow() }

    @Test fun receiver() = Deeds.failsWithout("send", end = killed::end) {
        killed.begin()
        killed.aReceiverInAKilledProcess()
    }

    @Test fun forcedWork() = Deeds.failsWithout("force", end = killed::end) {
        killed.begin()
        killed.aWorkerInAKilledProcess()
    }

    @Test fun permission() = Deeds.failsWithout("ask", "answer", end = permission::end) { permission.aPermissionRefusedAndGranted() }
    @Test fun backGesture() = Deeds.failsWithout("give up", "go back", end = android::end) { android.predictiveBack() }
}

/** The same for the tests that open a page. */
@OpensPages
@RunWith(AndroidJUnit4::class)
class PageNoOpTests {
    private val pages = PageLifecycleTests()

    @Test fun relaunch() = Deeds.failsWithout("relaunch", end = pages::end) { pages.aPageFromTheServerAndARelaunch() }
    @Test fun scroll() = Deeds.failsWithout("fling", end = pages::end) { pages.oneLongScroll() }
}

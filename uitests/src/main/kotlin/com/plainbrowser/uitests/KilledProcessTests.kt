package com.plainbrowser.uitests

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.DONT_KILL_APP
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android starts Plain with no window, for a broadcast and for a work, after it has ended the process. The way through the app is the real one; the messages, their
 * store and whoever sends them are a test's until 05's M7.2 (app/src/fullDebug, OwedWorkHook.kt), told by a file what to do. All that can go wrong on the way is
 * `scripts/app-services-phone.sh`'s.
 *
 * Android starts these processes itself, without a test's arguments, so they are ordinary ones with the store of a person: on an emulator alone.
 */
@RunWith(AndroidJUnit4::class)
class KilledProcessTests {
    @Before fun begin() {
        check(Build.HARDWARE == "ranchu") { "this test uses Plain Dev's ordinary store, and this is no emulator" }
        // Android holds back the works of an app that nobody opens.
        val _ = shell("am set-standby-bucket $ID active")
    }

    @After fun end() {
        shell("am force-stop $ID")
        shell("run-as $ID rm -rf files/owed-test")
        switchReceiverBack()
        shell("run-as $ID rm -f no_backup/androidx.work.workdb no_backup/androidx.work.workdb-shm no_backup/androidx.work.workdb-wal")
    }

    /**
     * A work that was not done leaves its receiver switched on. Android would send that a BOOT_COMPLETED at the next test's start, before the window, and with the ordinary store.
     * `pm default-state` is refused: the shell may not switch a part of an app that is not marked for tests alone.
     */
    private fun switchReceiverBack() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val packages = InstrumentationRegistry.getInstrumentation().context.packageManager
        val receiver = ComponentName(ID, "androidx.work.impl.background.systemalarm.RescheduleReceiver")
        automation.adoptShellPermissionIdentity(Manifest.permission.CHANGE_COMPONENT_ENABLED_STATE)
        try {
            packages.setComponentEnabledSetting(receiver, COMPONENT_ENABLED_STATE_DEFAULT, DONT_KILL_APP)
        } finally { automation.dropShellPermissionIdentity() }
        assertEquals("the receiver of the works", COMPONENT_ENABLED_STATE_DEFAULT, packages.getComponentEnabledSetting(receiver))
    }

    private fun script(vararg lines: String) {
        val _ = shell("run-as $ID mkdir -p files/owed-test")
        val (said, told) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommandRw("run-as $ID dd of=files/owed-test/script")
        ParcelFileDescriptor.AutoCloseOutputStream(told).use { it.write(lines.joinToString("\n", postfix = "\n").toByteArray()) }
        ParcelFileDescriptor.AutoCloseInputStream(said).use { it.readBytes() }
        assertEquals(lines.toList(), shell("run-as $ID cat files/owed-test/script").trim().lines())
    }

    /** There is none until the app has said its first word. */
    private fun log() = PhoneShell.askWhatMayFail(InstrumentationRegistry.getInstrumentation().uiAutomation, "run-as $ID cat files/owed-test/log").lines()

    /** The process in which the app said [what], once it has. */
    private fun processOf(what: String): String = checkNotNull(IsolatedApp.waitFor(workMs) { log().firstOrNull { it.startsWith("$what in ") } }) {
        "\"$what\" was not said: ${log()}\n${IsolatedApp.crashes()}"
    }.substringAfter("$what in ").substringBefore(" at ")

    /** The person has used Plain and left it, and Android has ended it. Gives the process that was. */
    private fun endedProcess(): String {
        IsolatedApp().run { launch(); waitForStoreReady() }
        val pid = shell("pidof $ID").trim()
        IsolatedApp.killInTheBackground()
        return pid
    }

    private fun send(id: String) = Deeds.act("send") { val _ = shell("am broadcast -n $ID/com.plainbrowser.app.OwedTestReceiver --es do reply --es id $id") }

    @Test fun aReceiverInAKilledProcess() {
        val before = endedProcess()
        script("network=yes", "chat=known")
        send("a")
        val sent = processOf("sent a")
        assertNotEquals(before, sent)
        assertEquals("the receiver's process sent it", processOf("received reply"), sent)
        // Without this a receiver that only stores it would pass too: the start of the process finds what is owed, and a work sends that.
        assertEquals("the receiver's own way: ${log()}", 1, log().count { it.startsWith("directly a in $sent ") })
        assertEquals("once", 1, log().count { it.startsWith("sent a ") })
        assertFalse("no window", IsolatedApp.hasWindow)
    }

    /** The process that took the reply ends before it is sent. Nothing but the stored work can send it then: no broadcast follows, and no window. */
    @Test fun aWorkerInAKilledProcess() {
        val _ = endedProcess()
        script("network=yes", "chat=known", "direct=no", "dieAt=before the send")
        send("a")
        val before = processOf("died before the send")
        // As Android runs it when its time has come.
        val sent = checkNotNull(IsolatedApp.waitFor(workMs) {
            Deeds.act("force") { JOB.findAll(shell("dumpsys jobscheduler $ID")).map { it.groupValues[1] }.toSet().forEach { shell("cmd jobscheduler run -f -n androidx.work.systemjobscheduler $ID $it") } }
            log().firstOrNull { it.startsWith("sent a in ") }
        }) { "no work has sent it: ${log()}" }.substringAfter("sent a in ").substringBefore(" at ")
        assertNotEquals(before, sent)
        assertEquals("a work sent it", 1, log().count { it.startsWith("by a work a in $sent ") })
        assertEquals("one broadcast", 1, log().count { it.startsWith("received ") })
        assertFalse("no window", IsolatedApp.hasWindow)
    }

    private companion object {
        /** A work that is asked for begins some seconds later on a slow emulator. */
        val workMs get() = IsolatedApp.waitMs * 9 / 2
        val JOB = Regex("""JOB \S*u\d+a\d+/(\d+)""")
    }
}

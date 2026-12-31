package com.plainbrowser.uitests

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.support.TestAddress
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.MARKER
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The door for launch arguments, seen from outside the app (docs/plan/01, 2.11). */
@RunWith(AndroidJUnit4::class)
class LaunchArgumentsTests {
    private val context = InstrumentationRegistry.getInstrumentation().context

    @After fun end() {
        IsolatedApp.shell("am force-stop $ID")
        IsolatedApp.shell("rm -f $MARK")
    }

    @Test fun theMarkerIsFoundAndItsValueChanges() {
        val app = IsolatedApp()
        app.launch()
        app.waitForStoreReady()
        IsolatedApp.nodeSays(MARKER, "inMemory store:ready ev:")
        openAsALink("https://heron.example/")
        app.waitForNote("command open")
        IsolatedApp.nodeSays(MARKER, "inMemory store:ready ev:command open=1")
    }

    @Test fun aLogChangesUnderASheet() {
        val app = IsolatedApp("-PlainFieldSheet")
        app.launch()
        app.waitForStoreReady()
        app.closeField()
        app.tap("browserMore")
        changesTwice(app, "a sheet", "command open") { openAsALink("https://heron.example/") }
    }

    /** Android does not report the window that a dialog lies over, so only the provider can say it. */
    @Test fun aLogChangesUnderADialog() {
        val app = IsolatedApp(entry = TestAddress.PERMISSION)
        app.launch()
        app.tap("permissionDialog")
        changesTwice(app, "a dialog", "overlay") { app.tap("permissionDialogNote") }
    }

    private fun changesTwice(app: IsolatedApp, under: String, event: String, act: () -> Unit) {
        act()
        app.waitForNote(event)
        act()
        app.waitForNote(event, after = 1)
        IsolatedApp.note("under $under the node says ${IsolatedApp.nodeValue(MARKER)}\n${IsolatedApp.windows(MARKER)}")
        assertTrue("${IsolatedApp.providedValue(MARKER)}", IsolatedApp.providedValue(MARKER)!!.endsWith(" ev:$event=2"))
    }

    @Test fun argumentsArriveWhole() {
        val hard = arrayOf("-PlainOpen", "a b, c", "\"", "%", "%20", "'", "\\", "\$HOME;end#", "", "é日👧\n")
        val app = IsolatedApp(*hard)
        app.launch()
        assertEquals(app.arguments, LaunchArguments.read(IsolatedApp.value("plainArguments")!!))
    }

    /** The app's files that are newer than [MARK]. An opened database is among them: it writes beside itself. */
    private fun written() = IsolatedApp.shell("run-as $ID find . -newer $MARK -type f").trim()

    /** And before it has touched anything: no window stands, no file is written, no database is open. */
    @Test fun aLaunchThatIsWrongEndsTheApp() {
        IsolatedApp.shell("am force-stop $ID")
        IsolatedApp.shell("touch $MARK")
        val entry = "-n $ID/${TestAddress.ENTRY}"
        for ((start, why) in listOf(
            "$entry --esa plain.args -PlainInMemoryStore" to "needs plain.args, one string",
            entry to "needs plain.args, one string",
            TestAddress.of(ID, "-PlainInMemoryStore") to "no JSON list of strings",
            TestAddress.of(ID, emptyList()) to "needs -PlainInMemoryStore or -PlainTestStore",
            TestAddress.of(ID, listOf("-PlainSidePane", "reader")) to "needs -PlainInMemoryStore or -PlainTestStore",
            TestAddress.of(ID, listOf("-PlainInMemoryStore", "-PlainResetStore")) to "empties the store of -PlainTestStore",
        )) {
            IsolatedApp.startThatEnds(start, why)
            assertEquals(start, "", written())
        }
        // A right one is seen by the same looks.
        IsolatedApp().run { launch(); waitForStoreReady() }
        assertTrue(IsolatedApp.hasWindow)
        assertTrue(written(), "plain.sqlite" in written())
    }

    /** This test's own process is another ordinary app: it does not hold DUMP. */
    private fun start(activity: String, vararg arguments: String, flags: Int = 0) = context.startActivity(
        Intent("ordinary").setComponent(ComponentName(ID, "com.plainbrowser.app.$activity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags)
            .putExtra(TestAddress.EXTRA, LaunchArguments.write(arguments.toList())),
    )

    /** The process is a test's, the start is not: neither a new window nor one that is there reads its arguments. Others than the first ones would end the app. */
    @Test fun anotherAppTellsARunningTestNothing() {
        IsolatedApp().run { launch(); waitForStoreReady() }
        val process = IsolatedApp.shell("pidof $ID")
        val told = IsolatedApp.value("plainArguments")
        start(LAUNCHER, TestIsolation.TEST_STORE, flags = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        checkNotNull(IsolatedApp.waitFor { true.takeIf { TestDoor.windows().live.size == 2 } }) { "no second window" }
        start(LAUNCHER, TestIsolation.TEST_STORE)
        IsolatedApp.device.waitForIdle()
        assertEquals("the start came to a window that is there", 2, TestDoor.windows().made)
        assertEquals(process, IsolatedApp.shell("pidof $ID"))
        assertEquals(told, IsolatedApp.value("plainArguments"))
        IsolatedApp.nodeSays(MARKER, "inMemory store:ready ev:")
    }

    @Test fun anotherAppIsRefusedAtEveryDoorOfTheTests() {
        for (closed in listOf("TestEntry", "BrowserActivity", "PerfReferenceActivity", "PermissionActivity")) {
            assertThrows(closed, SecurityException::class.java) { start(closed, TestIsolation.IN_MEMORY) }
        }
        val _ = assertThrows(SecurityException::class.java) { context.contentResolver.query(IsolatedApp.probe(MARKER), null, null, null, null) }
    }

    /** It opens Plain Dev with the store of a person, so on an emulator alone. */
    @Test fun anotherAppStartsAnOrdinaryLaunch() {
        assumeTrue("Plain Dev's own store is touched", Build.HARDWARE == "ranchu")
        IsolatedApp.shell("am force-stop $ID")
        start(LAUNCHER, TestIsolation.IN_MEMORY)
        assertTrue(IsolatedApp.device.wait(Until.hasObject(IsolatedApp.BAR_OR_FIELD), IsolatedApp.LAUNCH_MS))
        assertNull(IsolatedApp.nodeValue(MARKER))
        assertNull(IsolatedApp.providedValue(MARKER))
        assertTrue(IsolatedApp.isRunning)
    }

    private companion object {
        const val MARK = "/data/local/tmp/plain-start"
        /** The way in that every app has. */
        const val LAUNCHER = "IconDawn"
    }
}

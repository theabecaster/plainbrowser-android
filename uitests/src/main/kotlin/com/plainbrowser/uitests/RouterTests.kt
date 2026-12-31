package com.plainbrowser.uitests

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.StrictMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What another app can do to Plain: this test is one, with a user id of its own (docs/plan/01, 2.3, "Two doors, one queue"). */
@RunWith(AndroidJUnit4::class)
class RouterTests {
    private val window = IsolatedApp.BAR_OR_FIELD
    private val field = IsolatedApp.FIELD
    private val router = ComponentName(ID, "com.plainbrowser.app.RouterActivity")
    private fun view(address: String) = Intent(Intent.ACTION_VIEW, Uri.parse(address)).setComponent(router).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    private fun link(name: String) = IsolatedApp.startAsAnotherApp(view("https://$name.example/"))

    /** Plain's windows, as Android counts its tasks. A door has none that stays. */
    private fun tasks() = shell("dumpsys activity activities").lines().filter { "* Hist" in it && " $ID/" in it }

    /** Android's guard against a careless sender of `file:`. A hostile one has none. */
    @Before fun begin() = StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX)

    @After fun end() { shell("am force-stop $ID") }

    private fun launched(vararg arguments: String, store: String = TestIsolation.IN_MEMORY) = IsolatedApp(*arguments, store = store).also {
        it.launch()
        it.waitForStoreReady()
        it.typeAddress("heron")
    }

    @Test fun aLinkComesToTheWindowThatIsThere() {
        val app = launched()
        device.pressHome()
        assertTrue(device.wait(Until.gone(window), IsolatedApp.waitMs))
        link("egret")
        app.waitForNote("command open")
        assertTrue("the window is there", device.wait(Until.hasObject(window), IsolatedApp.waitMs))
        assertTrue("what was typed is thrown away", device.wait(Until.gone(field), IsolatedApp.waitMs))
        for (round in 1..3) {
            repeat(50) { link("egret$round-$it") }
            val _ = IsolatedApp.waitFor { true.takeIf { app.noted("command open") == 1 + 50 * round } }
            IsolatedApp.note("round $round: ${app.noted("command open") - 1} of ${50 * round} links from another app")
        }
        assertEquals(151, app.noted("command open"))
        val wanted = listOf("egret") + (1..3).flatMap { round -> List(50) { "egret$round-$it" } }
        assertEquals("in order", wanted.joinToString(" ") { "https://$it.example/" }, IsolatedApp.value("plainAddresses"))
        assertEquals("${tasks()}", 1, tasks().size)
    }

    private fun inFront() = shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()
    private fun isInFront(what: String) = IsolatedApp.waitFor { true.takeIf { " $what" in inFront() } } != null

    /**
     * Long links open, and none stays in Android's lists of tasks. The bound itself is tried on an emulator alone: a longer address may harm a phone
     * (docs/development.md).
     */
    @Test fun longLinks() {
        val app = launched()
        val open = listOf(8_193, 20_000) + if (isEmulator) listOf(65_536) else emptyList()
        for ((at, length) in open.withIndex()) {
            IsolatedApp.startAsAnotherApp(view("https://heron.example/".padEnd(length, 'a')))
            app.waitForNote("command open", after = at)
        }
        if (isEmulator) IsolatedApp.startAsAnotherApp(view("https://heron.example/".padEnd(65_537, 'a')))
        link("egret")
        app.waitForNote("command open", after = open.size)
        assertEquals("the longest opens nothing", open + "https://egret.example/".length, IsolatedApp.value("plainAddresses")!!.split(' ').map { it.length })
        assertTrue("a door is left: ${tasks()}", IsolatedApp.waitFor { true.takeIf { tasks().size == 1 } } != null)
        assertEquals("an address is left", 0, shell("dumpsys activity activities").lines().count { "aaaaaaaa" in it } + shell("dumpsys activity recents").lines().count { "aaaaaaaa" in it })
    }

    private val isEmulator = android.os.Build.HARDWARE == "ranchu"

    /** What Recents may show, by Android's own list. Other apps' lines are dropped here: this may be somebody's phone. */
    private fun inRecents() = shell("dumpsys activity recents").substringAfter("Visible recent tasks", "").lines().filter { "$ID/" in it }

    /** After one link and after five: Back leads to the app that had it, and Recents has Plain's window and nothing of a door. */
    @Test fun recentsAndBackAfterALink() {
        val app = launched()
        val sender = "com.plainbrowser.uitests"
        var ran = 0
        for (count in listOf(1, 5)) for (look in listOf("Back", "Recents")) {
            // Without a card of its own: Recents would open at that one, in the next test too.
            IsolatedApp.startAsAnotherApp(Intent().setComponent(ComponentName(sender, "android.app.Activity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
            assertTrue("the app with the link: ${inFront()}", isInFront("$sender/"))
            repeat(count) { link("ibis$look$count-$it") }
            ran += count
            assertTrue("the links", IsolatedApp.waitFor { true.takeIf { app.noted("command open") == ran } } != null)
            assertTrue("the window: ${inFront()}", isInFront("$ID/") && "RouterActivity" !in inFront())
            val list = inRecents()
            assertTrue("Android's list names Plain", list.isNotEmpty())
            assertEquals("no door in the list", emptyList<String>(), list.filter { "RouterActivity" in it })
            if (look == "Back") {
                device.pressBack()
                assertTrue("Back leads to ${inFront()}", isInFront("$sender/"))
                IsolatedApp.note("$count links, Back: the app that sent them is in front")
            } else {
                val cards = IsolatedApp.cardsInRecents()
                IsolatedApp.note("$count links, Recents: $cards card of Plain, no door in Android's list")
                assertEquals(1, cards)
                device.pressHome()
            }
            // Back closes a window that did not come from the launcher.
            assertEquals("a door is left", emptyList<String>(), tasks().filter { "RouterActivity" in it })
        }
    }

    /**
     * Nothing a second app sends becomes a command, but what a tap in Plain can do, and what is refused neither brings Plain forward nor leaves a door.
     * The links at the end show that the way is open.
     */
    @Test fun whatAnotherAppCannotDo() {
        val app = launched()
        device.pressHome()
        assertTrue(device.wait(Until.gone(window), IsolatedApp.waitMs))
        for (name in listOf("RowRouterActivity", "BrowserActivity")) try {
            IsolatedApp.startAsAnotherApp(Intent().setComponent(ComponentName(ID, "com.plainbrowser.app.$name")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            fail("$name is open to other apps")
        } catch (_: SecurityException) {}
        for (address in listOf("plain-row://tag/1/open/notices//", "plain-window:${UUID.randomUUID()}", "file:///sdcard/a.html", "content://media/1", "javascript:alert(1)")) {
            IsolatedApp.startAsAnotherApp(view(address))
        }
        // An address in an extra, and no VIEW.
        IsolatedApp.startAsAnotherApp(Intent(Intent.ACTION_SEND).setComponent(router).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Intent.EXTRA_TEXT, "https://ibis.example/"))
        assertTrue("a door is left: ${tasks()}", IsolatedApp.waitFor { true.takeIf { tasks().size == 1 } } != null)
        assertTrue("Plain came forward: ${inFront()}", " $ID/" !in inFront() && !device.hasObject(window))
        // The launcher's entry may be used by anyone, and brings the window forward. A copy of a command, made up in Plain's own words, counts for nothing.
        IsolatedApp.startAsAnotherApp(Intent().setComponent(ComponentName(ID, "com.plainbrowser.app.IconDawn")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("plain.delivery", "${UUID.randomUUID()}").putExtra("plain.address", "https://ibis.example/").putExtra("plain.origin", "OtherApp"))
        assertTrue(device.wait(Until.hasObject(window), IsolatedApp.waitMs))
        assertEquals(0, app.noted("command open"))
        // The links that Plain's help promises to other apps. That they never count as the person's own is `CommandTests.whatTheOpenDoorTakes`.
        val scheme = "plainbrowser" + ID.removePrefix("com.plainbrowser.app")
        IsolatedApp.startAsAnotherApp(view("$scheme://private-tab"))
        app.waitForNote("command newPrivateTab")
        IsolatedApp.startAsAnotherApp(view("$scheme://open?url=https%3A%2F%2Fheron.example%2F"))
        app.waitForNote("command open")
        link("egret")
        app.waitForNote("command open", after = 1)
        assertEquals("only the two links", 2, app.noted("command open"))
        assertEquals("https://heron.example/ https://egret.example/", IsolatedApp.value("plainAddresses"))
        assertEquals("nothing for Messages", 0, app.noted("command openNotices") + app.noted("command openMessages"))
    }

    /** Android ended the process. The window comes back, takes the link once, and never again. */
    @Test fun aLinkAfterTheProcessDied() {
        val app = launched("-PlainResetStore", store = TestIsolation.TEST_STORE)
        val before = shell("pidof $ID")
        IsolatedApp.killInTheBackground()
        link("egret")
        app.waitForNote("command open")
        // The field that is found first may belong to the picture of the window before.
        checkNotNull(IsolatedApp.waitFor(IsolatedApp.LAUNCH_MS) { true.takeIf { device.hasObject(window) && !device.hasObject(field) } }) { "no window, or it still has what was typed" }
        assertNotEquals(before, shell("pidof $ID"))
        // It had them when Plain was left.
        assertTrue("the field has the keys, with the keyboard over the linked page", !device.hasObject(field) && "mInputShown=true" !in shell("dumpsys input_method"))
        assertEquals("${tasks()}", 1, tasks().size)
        app.waitForStoreReady()
        IsolatedApp.killInTheBackground()
        IsolatedApp.openFromRecents()
        app.waitForStoreReady()
        assertEquals("the link of before", 0, app.noted("command open"))
        assertEquals("${tasks()}", 1, tasks().size)
    }
}

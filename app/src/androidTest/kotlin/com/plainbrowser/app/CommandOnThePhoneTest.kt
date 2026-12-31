package com.plainbrowser.app

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.showsPrivate
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.ui.shell.R as Shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A command from outside, with Android's part in it. What another app may do is tested by one: `RouterTests` in `:uitests`. */
@RunWith(AndroidJUnit4::class)
class CommandOnThePhoneTest {
    private val context get() = instrumentation.targetContext
    private val tasks get() = context.getSystemService(ActivityManager::class.java).appTasks
    private val noted = ArrayList<String>()
    private var before: ((String) -> Unit)? = null
    private lateinit var window: BrowserActivity
    /** Links that ran while a window was not drawn yet. */
    private var early = 0

    @Before fun begin() {
        // A window that comes after a private one would be private too while its tabs are there.
        onMain { windows.store.close(windows.store.tabs.keys.toList()) }
        window = launch()
        // The tests share a process, and a store.
        onMain { windows.store.close(windows.store.tabs.keys.toList()) }
        onMain { before = TestIsolation.noted; TestIsolation.noted = {
            noted += it
            if (it == "command open" && windows.store.windows.mapNotNull { one -> windows.live(one.id) as BrowserActivity? }.any { one -> !one.firstFrame.isDrawn }) early += 1
            before?.invoke(it)
        } }
    }

    @After fun end() {
        onMain { TestIsolation.noted = before }
        for (task in tasks) task.finishAndRemoveTask()
    }

    private fun door(address: String, door: Class<out Door> = RouterActivity::class.java) =
        Intent(Intent.ACTION_VIEW, Uri.parse(address), context, door).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun open(vararg names: String) = onMain { for (name in names) context.startActivity(door("https://$name.example/")) }
    private fun addresses(window: BrowserActivity, isPrivate: Boolean = false) =
        windows.store.window(window.id)!!.let { if (isPrivate) it.privateTabIDs else it.tabIDs }.map { windows.store.tabs.getValue(it).url }

    /** The rate of the links is what is tested. */
    private fun rest(milliseconds: Long) { if (milliseconds > 0) Thread.sleep(milliseconds) }

    private fun noWindow() {
        onMain { window.finishAndRemoveTask() }
        eventually("no window") { true.takeIf { windows.live(window.id) == null && tasks.isEmpty() } }
    }

    /** The window that Android made for a command, once it is on the screen. */
    private fun next(act: () -> Unit): BrowserActivity {
        val monitor = instrumentation.addMonitor(BrowserActivity::class.java.name, null, false)
        act()
        val next = checkNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10_000) as BrowserActivity?) { "no window came" }
        eventually("its first frame") { true.takeIf { next.firstFrame.isDrawn } }
        return next
    }

    @Test fun aSheetLeavesBeforeALink() {
        window.openSheet()
        val task = window.taskId
        open("heron", "egret")
        eventually("both links") { true.takeIf { addresses(window).size == 2 } }
        assertEquals(listOf("https://heron.example/", "https://egret.example/"), onMain { addresses(window) })
        assertFalse(onMain { window.sheet()!!.isOpen })
        eventually("the doors have gone") { true.takeIf { tasks.map { it.taskInfo?.taskId } == listOf(task) } }
    }

    /** The menu of a long press lies over the window as a sheet does. */
    @Test fun aMenuLeavesBeforeALink() = HapticsOnThePhoneTest.Site("<!doctype html><title>ibis</title><p>ibis</p>").use { site ->
        // A page that did not load has no Reload.
        assumePagesOpen()
        window.leaveField()
        val id = onMain { windows.store.open("http://127.0.0.1:${site.port}/", window = window.id) }
        val services = (context.applicationContext as PlainApplication).services
        // While the page loads it is Stop, which has no menu.
        val reload = eventually("the reload button", { "${services.browser().pages.tab(id)?.state?.value}" }) { window.findViewById<View>(Shell.id.browserReload)?.takeIf { it.isShown && it.isLongClickable } }
        onMain { assertTrue("its menu", reload.performLongClick()) }
        val menu = eventually("the menu") { window.menu()?.takeIf { it.isOpen } }
        open("heron")
        eventually("the link") { true.takeIf { addresses(window).size == 2 } }
        assertEquals("nothing of it is left", View.GONE, onMain { menu.visibility })
    }

    /** The person was typing. The keyboard must not stand over the page that the link opens. */
    @Test fun aLinkTakesTheKeysFromTheField() {
        onMain {
            window.field.requestFocus()
            window.field.setText("egr")
        }
        assertTrue(onMain { window.isInField })
        eventually("its keyboard") { true.takeIf { window.hasKeyboard } }
        open("heron")
        eventually("the link") { true.takeIf { addresses(window).size == 1 } }
        // Looked at first: to ask for the field opens it.
        eventually("the keyboard goes") { true.takeIf { !window.hasKeyboard } }
        assertNull("the field has gone", onMain { window.typed })
        assertEquals("what was typed is thrown away", "https://heron.example/", onMain { "${window.field.text}" })
    }

    /** As fast as an app can send them, and as fast as a hand cannot: none is lost and none comes before another. */
    @Test fun manyLinksAtEachRate() {
        val lost = StringBuilder()
        for (pause in listOf(0L, 2, 5, 10, 20, 40, 80, 160)) {
            val names = List(if (pause < 80) 50 else 20) { "heron$pause-$it" }
            onMain { windows.store.close(windows.store.tabs.keys.toList()) }
            for (name in names) {
                context.startActivity(door("https://$name.example/"))
                rest(pause)
            }
            val wanted = names.map { "https://$it.example/" }
            val _ = waitFor { onMain { true.takeIf { addresses(window).size >= names.size } } }
            // The last door goes after its link has come.
            val _ = waitFor { true.takeIf { tasks.size == 1 } }
            val came = onMain { addresses(window) }
            val left = tasks.size - 1
            note("$pause ms apart: ${came.toSet().size} of ${names.size}, ${if (came == wanted.filter { it in came }) "in order" else "NOT in order"}, $left doors left")
            if (came != wanted || left != 0) lost.append(" $pause ms: not there ${wanted - came.toSet()}, not asked for ${came - wanted.toSet()}, twice ${came.groupBy { it }.filterValues { it.size > 1 }.keys};")
        }
        assertEquals("", "$lost")
    }

    /** More than a second without a pause: links are there while others still come, and none is lost. */
    @Test fun aFloodWithoutAPause() {
        val names = List(100) { "heron$it" }
        var sent = 0
        var longest = 0L
        val at = LongArray(names.size)
        val began = System.nanoTime()
        fun look() {
            val came = onMain { addresses(window).size }
            for (link in came until sent) longest = maxOf(longest, System.nanoTime() - at[link])
        }
        for (name in names) {
            at[sent] = System.nanoTime()
            context.startActivity(door("https://$name.example/"))
            sent += 1
            look()
            rest(40L * sent - (System.nanoTime() - began) / 1_000_000)
        }
        val whileTheyCame = onMain { addresses(window).size }
        val _ = waitFor { onMain { true.takeIf { addresses(window).size >= names.size } } }
        look()
        note("100 links in ${(at.last() - began) / 1_000_000} ms without a pause: $whileTheyCame were there with the last one, the longest wait was over ${longest / 1_000_000} ms")
        assertEquals(names.map { "https://$it.example/" }, onMain { addresses(window) })
        assertTrue("$whileTheyCame", whileTheyCame > 20)
    }

    /** What a turn of the main thread takes while fifty links open in a window that is there. */
    @Test fun aBurstInTurns() {
        val turns = ArrayList<Long>()
        var began = 0L
        onMain { android.os.Looper.getMainLooper().setMessageLogging { line -> if (line.startsWith(">")) began = System.nanoTime() else turns += System.nanoTime() - began } }
        onMain { windows.commands.add(List(50) { Delivery(PlainCommand.Open("https://heron$it.example/")) }) }
        eventually("all of them") { true.takeIf { addresses(window).size == 50 } }
        onMain { android.os.Looper.getMainLooper().setMessageLogging(null) }
        note("50 links at once: the longest turns of the main thread took ${turns.sortedDescending().take(4).joinToString { "${it / 100_000 / 10.0}" }} ms")
        assertEquals(List(50) { "https://heron$it.example/" }, onMain { addresses(window) })
    }

    /** The size of text changes while the sheet closes for a link: that sheet goes with its screen, and the links come. */
    @Test fun aScreenReplacedWhileItsSheetCloses() {
        window.openSheet()
        onMain {
            windows.commands.add(listOf("heron", "egret").map { Delivery(PlainCommand.Open("https://$it.example/")) })
            assertEquals("the sheet is on its way out", emptyList<String>(), addresses(window))
            val screen = window.screen
            window.onConfigurationChanged(Configuration(window.resources.configuration).apply { fontScale += 0.1f })
            assertTrue("another screen", screen !== window.screen)
        }
        eventually("both links") { true.takeIf { addresses(window).size == 2 } }
    }

    /** Both windows have started, and the first is the one in use again. */
    @Test fun theWindowInUseGetsTheLink() {
        val second = launch()
        comeToFront(window)
        open("heron")
        eventually("the link") { true.takeIf { addresses(window).any { it == "https://heron.example/" } } }
        comeToFront(second)
        open("egret")
        eventually("the other link") { true.takeIf { addresses(second).any { it == "https://egret.example/" } } }
    }

    /** One window for three links, with one task, which the launcher's icon finds again. */
    @Test fun linksWithoutAWindow() {
        noWindow()
        val look = FirstFrameLook()
        val first = look.during { next { open("heron", "egret", "ibis") } }
        assertEquals("the bar, and no field, in the first frame", true to null, look.hadBar to look.typed)
        eventually("all three") { true.takeIf { addresses(first).size == 3 } }
        assertEquals(listOf("https://heron.example/", "https://egret.example/", "https://ibis.example/"), onMain { addresses(first) })
        eventually("one task") { true.takeIf { tasks.size == 1 } }
        assertEquals("none before the first frame", 0, early)
        val again = first.madeAnew()
        assertEquals("the copy in its intent runs no more", 3, onMain { addresses(again) }.size)
        shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${context.packageName}/com.plainbrowser.app.IconDawn")
        assertEquals(1, tasks.size)
        assertSame(again, onMain { windows.live(again.id) })
        assertEquals(3, onMain { addresses(again) }.size)
    }

    @Test fun aLinkInAPrivateWindow() {
        window.goPrivate()
        open("heron")
        eventually("the link's tab") { true.takeIf { addresses(window, isPrivate = true).size == 2 } }
        assertEquals("https://heron.example/", onMain { addresses(window, isPrivate = true) }.last())
        assertEquals(emptyList<String>(), onMain { addresses(window) })
        assertEquals(true, onMain { windows.store.window(window.id)!!.showsPrivate })
        assertNull("nothing of it is in the window's intent", onMain { window.intent.getStringExtra("plain.address") })
        for (task in tasks) assertFalse("heron" in "${task.taskInfo?.baseIntent?.toUri(0)}")
    }

    /** One process gets the intent of a window twice. For a second process: `CopyAfterTheProcessTest`. */
    @Test fun aCopyRunsOnce() {
        noWindow()
        val sent = Delivery(PlainCommand.Open("https://heron.example/"))
        fun start() = next { onMain { context.startActivity(Intent(context, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).also { CommandCopy.write(sent, it) }) } }
        val first = start()
        eventually("its tab") { true.takeIf { addresses(first).size == 1 } }
        assertEquals(sent.id, onMain { windows.store.selectedTabID(first.id) })
        window = first
        noWindow()
        val second = start()
        open("egret")
        eventually("a link behind it") { true.takeIf { addresses(second).lastOrNull() == "https://egret.example/" } }
        assertEquals("the link once, and the one behind it", 2, noted.count { it == "command open" })
    }

    /** The first launch was given up, a second one made, and both Activities come: each of the two links has one tab, in one of the windows. */
    @Test fun aLateActivityFindsNothingLeft() {
        noWindow()
        val sent = Delivery(PlainCommand.Open("https://heron.example/"))
        val late = Intent(context, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        CommandCopy.write(sent, late)
        next {
            onMain {
                windows.commands.add(sent)
                windows.commands.add(Delivery(PlainCommand.Open("https://egret.example/")))
            }
        }
        next { onMain { context.startActivity(late) } }
        eventually("two windows") { true.takeIf { windows.store.windows.count { windows.live(it.id) != null } == 2 } }
        open("ibis")
        eventually("a link behind them") { true.takeIf { windows.store.tabs.values.any { it.url == "https://ibis.example/" } } }
        val tabs = onMain { windows.store.tabs.values.map { it.url } }
        assertEquals("$tabs", listOf("egret", "heron", "ibis").map { "https://$it.example/" }, tabs.sortedBy { it })
    }

    /** As a row of Plain's: the PendingIntent reaches the closed door, whoever sends it. No account is signed in, so the list opens. */
    @Test fun aRowComesThroughItsOwnDoor() {
        val row = PendingIntent.getActivity(context, 0, door("plain-row://tag/1/open/notices//", RowRouterActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        onMain { row.send() }
        eventually("the command") { true.takeIf { "command openMessages" in noted } }
        assertTrue(noted.none { it == "command openNotices" })
    }
}

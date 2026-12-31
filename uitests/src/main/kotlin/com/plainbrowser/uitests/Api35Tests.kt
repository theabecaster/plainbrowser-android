package com.plainbrowser.uitests

import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.os.VibratorManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the oldest Android that Plain runs on does in its own way (`plans/suites.tsv`). */
@RunWith(AndroidJUnit4::class)
class Api35Tests {
    @After fun end() {
        device.setCompressedLayoutHierarchy(false)
        shell("am force-stop $ID")
    }

    /** The sheet goes with a finger that drags from the edge. One that gives up leaves it where it was, and one that counts closes the sheet, not the window. */
    @Test fun predictiveBack() {
        IsolatedApp("-PlainFieldSheet").run {
            launch()
            waitForStoreReady()
            closeField()
            tap("browserMore")
        }
        // The open sheet hides what lies under it from TalkBack. UiAutomator finds that too, unless it is told to look as TalkBack does.
        device.setCompressedLayoutHierarchy(true)
        val more = By.res(ID, "browserMore")
        if (!device.wait(Until.gone(more), IsolatedApp.waitMs)) fail("the sheet is open, but: ${ByteArrayOutputStream().also(device::dumpWindowHierarchy)}")
        device.waitForIdle()
        val edge = Point(0, device.displayHeight / 3)
        val far = Point(device.displayWidth * 3 / 5, device.displayHeight / 3)
        val rest = checkNotNull(sheetTop()) { "no field in the sheet" }
        // The finger rests for a while half way and at the end, so that the sheet can be looked at in each place.
        val half = Point(far.x / 2, far.y)
        val finger = thread {
            Deeds.act("give up") {
                IsolatedApp.checkOursInFront()
                device.swipe(arrayOf(edge) + Array(REST) { half } + Array(REST) { far } + edge, STEPS)
            }
        }
        val places = mutableListOf(rest)
        while (finger.isAlive) sheetTop()?.let { if (it != places.last()) places += it }
        IsolatedApp.note("the sheet under the finger: $places")
        val lowest = places.max()
        assertTrue("it goes down with the finger: $places", lowest > rest && places.any { it in rest + 1..<lowest })
        assertEquals("given up", rest, IsolatedApp.waitFor { sheetTop()?.takeIf { it == rest } })
        assertTrue("given up", !device.wait(Until.hasObject(more), 1_500))
        IsolatedApp.checkOursInFront()
        Deeds.act("go back") { check(device.swipe(arrayOf(edge, far), STEPS)) }
        assertTrue("closed", device.wait(Until.hasObject(more), IsolatedApp.waitMs))
        assertTrue(IsolatedApp.isRunning)
    }

    /** Where the sheet's field stands now, without a wait until the screen is at rest. */
    private fun sheetTop(): Int? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.clearCache()
        fun field(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
            if (node.isEditable) node else (0 until node.childCount).firstNotNullOfOrNull { node.getChild(it)?.let(::field) }
        return automation.rootInActiveWindow?.takeIf { it.packageName == ID }?.let(::field)?.let { Rect().also(it::getBoundsInScreen).top }
    }

    /** The emulator's Android 15 has 124. */
    private val webView: Int by lazy {
        val said = shell("dumpsys webviewupdate").lineSequence().firstOrNull { "Current WebView package" in it }.orEmpty().trim()
        checkNotNull(Regex(", (\\d+)\\.").find(said)) { "the device does not say which WebView it has: '$said'" }.groupValues[1].toInt()
    }

    private fun visit(address: String, vararg arguments: String): AccessibilityNodeInfo {
        // There HapticsOnThePhoneTest shows the motor without a page.
        assumeTrue("Plain opens a page from WebView $WEB_FLOOR on, and this is $webView", webView >= WEB_FLOOR)
        return IsolatedApp(*arguments).run {
            launch()
            waitForStoreReady()
            typeAddress(address)
            pressReturn()
            waitForPage()
        }
    }

    /** With the WebView that this phone has: one that is too old is refused in words, and any other opens a page. */
    @Test fun engineFeatureChecks() = Site().use { site ->
        if (webView >= WEB_FLOOR) return@use visit("http://127.0.0.1:${site.port}/").let {}
        IsolatedApp().run {
            launch()
            waitForStoreReady()
            closeField()
        }
        val words = By.res(ID, "pageStateMessage").text("Plain needs a newer Android System WebView")
        assertTrue("WebView $webView is refused in words", device.wait(Until.hasObject(words), IsolatedApp.LAUNCH_MS))
    }

    /** Reload, and not Stop, which is the same button while the page loads: only Reload offers more than a press. The ids of an app's own resources begin with 7F. */
    private fun waitForPage(): AccessibilityNodeInfo =
        checkNotNull(IsolatedApp.waitFor { bar("browserReload")?.takeIf { node -> node.actionList.any { it.id ushr 24 == 0x7F } } }) { "the page is not there, but: ${ByteArrayOutputStream().also(device::dumpWindowHierarchy)}" }

    /** Reload Without Cache looks like any reload, so it is felt: one tap, which Android has played to its end. */
    @Test fun haptics() = Site().use { site ->
        val reload = visit("http://127.0.0.1:${site.port}/", "-PlainHapticLog")
        fun played() = shell("dumpsys vibrator_manager").lines().map(String::trim).filter { "| $ID (" in it && "usage: TOUCH" in it }.toSet()
        val before = played()
        assertEquals("0", IsolatedApp.value("plainHapticLog")!!.trim())
        val withoutCache = reload.actionList.single { it.id ushr 24 == 0x7F }
        assertTrue("${withoutCache.label}", reload.performAction(withoutCache.id))
        assertEquals("1 tap", IsolatedApp.waitForValue("plainHapticLog") { it.startsWith("1 ") })
        val motor = InstrumentationRegistry.getInstrumentation().context.getSystemService(VibratorManager::class.java).defaultVibrator
        if (!motor.hasVibrator()) return@use
        val felt = checkNotNull(IsolatedApp.waitFor { (played() - before).takeIf { it.isNotEmpty() } }) { "Android knows of no vibration" }
        assertEquals("$felt", 1, felt.size)
    }

    private fun bar(id: String) = InstrumentationRegistry.getInstrumentation().uiAutomation.windows.firstNotNullOfOrNull { it.root?.findAccessibilityNodeInfosByViewId("$ID:id/$id")?.firstOrNull() }

    /** The glass of the bar as the display has it: the iPhone's colour, the same all over, by day and on a phone that has the night on. What lies behind it shows through in FrostedGlassTest; here a page ends above the bar until P3-12. */
    @Test fun frostedGlass() {
        IsolatedApp().run {
            launch()
            waitForStoreReady()
            closeField()
        }
        val resources = InstrumentationRegistry.getInstrumentation().context.resources
        val density = resources.displayMetrics.density
        val isNight = resources.configuration.isNightModeActive
        val wanted = if (isNight) 0x0B2235 else 0xFFF6E6
        val pill = device.findObject(By.res(ID, "browserAddress")).visibleBounds
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val from = pill.left + (16 * density).toInt()
        val inside = (from until from + (16 * density).toInt()).map { picture.getPixel(it, pill.centerY()) }.toSet()
        for (colour in inside) {
            val parts = listOf(Color.red(colour) - Color.red(wanted), Color.green(colour) - Color.green(wanted), Color.blue(colour) - Color.blue(wanted))
            assertTrue("#%08X is not the iPhone's #%06X".format(colour, wanted), parts.all { abs(it) <= 6 })
        }
        assertTrue("one colour: ${inside.map { "#%08X".format(it) }}", inside.size <= 4)
        if (isNight) return // The colours of the edge below are the day's.
        // By day the paper around it has that colour too. Glass has an edge: a line darker than both (#F5F1E7), and light under it (#FFFBF4).
        val reach = (4 * density).toInt()
        val edge = (pill.top - reach..pill.top + reach).map { picture.getPixel(pill.centerX(), it) }
        assertTrue("no line: ${edge.map { "#%08X".format(it) }}", edge.any { Color.red(it) <= 0xFA })
        assertTrue("no light: ${edge.map { "#%08X".format(it) }}", edge.any { Color.red(it) >= 0xFC && Color.blue(it) >= 0xEE })
    }

    /** A page of our own, at an address so short that Reload has room beside it. */
    private class Site : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = socket.localPort

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    // A browser may open a second connection and say nothing on it.
                    thread(isDaemon = true) { runCatching {
                        client.use {
                            val lines = it.getInputStream().bufferedReader()
                            while (!lines.readLine().isNullOrEmpty()) Unit
                            val text = "<!doctype html><title>heron</title>heron".toByteArray()
                            it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray() + text)
                        }
                    } }
                }
            }
        }

        override fun close() = socket.close()
    }

    private companion object {
        /** Moves between two points of a swipe; UiAutomator sends one every 5 ms. */
        const val STEPS = 60
        /** So many points at one place: the finger rests there for almost two seconds. */
        const val REST = 6
        /** `scripts/lib/web_floor.py`. */
        const val WEB_FLOOR = 147
    }
}

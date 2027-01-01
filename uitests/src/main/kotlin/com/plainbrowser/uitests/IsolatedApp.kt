package com.plainbrowser.uitests

import android.Manifest
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.testing.phone.ReturnKey
import com.plainbrowser.testing.support.TestAddress
import java.io.ByteArrayOutputStream
import java.util.regex.Pattern
import org.junit.Assert.fail

/**
 * The iPhone's `IsolatedApplication`: Plain with a store of its own. It refuses to start without an isolation argument, and ends the app
 * when its marker does not come. Every UI test starts Plain through this class (`gradle/isolation.tsv`).
 */
class IsolatedApp(vararg extra: String, store: String = TestIsolation.IN_MEMORY, private val extras: Map<String, String> = emptyMap(), private val entry: String = TestAddress.ENTRY) {
    val arguments = listOf(store) + extra

    /** Ends the app and starts it anew. */
    fun launch() {
        dropActivities
        check(TestIsolation.mode(arguments) != TestIsolation.Mode.Off) { "refusing to launch Plain without an isolation argument: $arguments" }
        terminate()
        val said = start(TestAddress.of(ID, arguments, extras, anew = true, entry))
        if (waitForValue(MARKER, LAUNCH_MS) { true } != null) return
        terminate()
        fail("Plain did not report test isolation; ended it so that it cannot touch a person's data.\n$said\n${crashes()}")
    }

    /** Another window of the same run, in front of the one that is there. */
    fun openBeside() {
        val before = TestDoor.windows().live.size
        start(TestAddress.beside(TestAddress.of(ID, arguments, extras, entry = entry)))
        checkNotNull(waitFor { true.takeIf { TestDoor.windows().live.size == before + 1 } }) { "no window came beside the first" }
    }

    fun terminate() { shell("am force-stop $ID") }

    fun waitForStoreReady(timeout: Long = LAUNCH_MS) = check(waitForValue(MARKER, timeout) { STORE_READY in it } != null) { "the store was not ready: ${value(MARKER)}" }

    /** How often the app noted [event] so far (`TestIsolation.note`, debug builds). */
    fun noted(event: String): Int = count(value(MARKER).orEmpty(), event)

    /** The same, as the provider says it. */
    fun providedNote(event: String): Int = count(providedValue(MARKER).orEmpty(), event)

    /** The node itself says it. Other events may stand beside it: each window notes its look as it starts. */
    fun nodeNotes(event: String, times: Int) = check(waitFor { nodeValue(MARKER)?.takeIf { it.startsWith("inMemory store:ready ev:") && count(it, event) == times } } != null) {
        "the node should note \"$event\" $times times and says \"${nodeValue(MARKER)}\"\n${windows(MARKER)}"
    }

    /** Waits until the app has noted [event] more than [after] times: the moment itself, not a screen that should have changed by now. */
    fun waitForNote(event: String, after: Int = 0, timeout: Long = waitMs) =
        check(waitForValue(MARKER, timeout) { count(it, event) > after } != null) { "\"$event\" was not noted: ${value(MARKER)}" }

    /** Opens the address field with a tap, unless it is open, and writes into it. */
    fun typeAddress(text: String) {
        if (checkNotNull(device.wait(Until.findObject(BAR_OR_FIELD), waitMs)) { "neither the bar nor its field" }.resourceName.endsWith("browserAddress")) tap("browserAddress")
        checkNotNull(device.wait(Until.findObject(FIELD), waitMs)) { "no address field" }.text = text
    }

    /** What was written is opened. */
    fun pressReturn() { checkNotNull(waitFor { true.takeIf { ReturnKey.sendTo("$ID:id/browserField") } }) { "the field took no Return" } }

    /** A new window opens with its field: Back closes it, and the bar is there. Android takes the first Back for a keyboard that stands on the screen. */
    fun closeField() {
        checkNotNull(device.wait(Until.findObject(BAR_OR_FIELD), waitMs)) { "neither the bar nor its field" }
        if (device.hasObject(FIELD)) device.pressBack()
        if (!device.wait(Until.gone(FIELD), 1_500)) device.pressBack()
        check(device.wait(Until.gone(FIELD), waitMs)) { "the field stays" }
        // On its way out it still lies over the bar, and takes a tap that is meant for that.
        checkNotNull(waitFor { true.takeIf { instrumentation.uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } } }) { "the keyboard stays" }
    }

    fun tap(id: String) = checkNotNull(device.wait(Until.findObject(By.res(ID, id)), waitMs)) { "no $id on screen" }.click()

    companion object {
        /** `check.sh --all` runs a plan once more with Android's "Don't keep activities". It lasts until the emulator's clean state comes back. */
        private val dropActivities by lazy { if (InstrumentationRegistry.getArguments().getString("plainDropActivities") == "true") PhoneSettings.keepActivities(false) }

        /** The app under test. */
        val ID: String = BuildConfig.TESTED_APP
        const val MARKER = "plainTestIsolation"

        /** Plain's browser is on the screen: its bar, or the field in the place of it. */
        val BAR_OR_FIELD: BySelector = By.res(Pattern.compile(Pattern.quote(ID) + ":id/(browserAddress|browserField)"))
        val FIELD: BySelector = By.res(ID, "browserField")
        const val STORE_READY = "store:ready"
        const val LAUNCH_MS = 20_000L
        private const val KILL_MS = 10_000L
        /** Shorter only where a test must fail ([Deeds]). */
        var waitMs = 10_000L

        private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
        val device: UiDevice get() = UiDevice.getInstance(instrumentation)

        fun shell(command: String): String = PhoneShell.ask(instrumentation.uiAutomation, command)

        private const val NEVER = "0.0"
        private var started = NEVER

        /** A start by an address, wrong ones too. */
        fun start(address: String): String {
            started = shell("date +%s.%N").trim().dropLast(6) // logcat takes milliseconds
            return shell("am start $address")
        }

        /** Leaves the app and ends its process as Android does when it needs the memory. */
        fun killInTheBackground() {
            Deeds.act("home") { device.pressHome() }
            // Android takes some seconds until it counts an app that was just left as one in the background.
            checkNotNull(waitFor(KILL_MS) {
                Deeds.act("kill") { val _ = shell("am kill $ID") }
                true.takeIf { !isRunning }
            }) { "the app was not ended in the background" }
        }

        /** This test is another app than Plain, and starts [intent] as one: with its own user id, not the shell's. Plain runs isolated already. */
        fun startAsAnotherApp(intent: Intent) {
            check(started != NEVER) { "Plain has not been started in isolation" }
            instrumentation.context.startActivity(intent)
        }

        /** The crash log since the last start. It is never cleared: the test run reads all of it at the end (scripts/lib/run_tests.py). */
        fun crashes(): String = shell("logcat -b crash -d -v raw -T $started")

        /** A start that must end the app and say [why]. The run is told, so that it does not count this crash as a fault. */
        fun startThatEnds(address: String, why: String) {
            shell("am force-stop $ID")
            instrumentation.sendStatus(2, Bundle().apply { putString("plainExpectedCrash", why); putString("plainExpectedProcess", ID) })
            start(address)
            checkNotNull(waitFor { true.takeIf { why in crashes() } }) { "$address: \"$why\" was not said: ${crashes()}" }
            checkNotNull(waitFor { true.takeIf { !hasWindow } }) { "$address: the app has a window" }
            // At a second crash within a minute Android asks the person first, and holds the dead process until that is answered.
            checkNotNull(waitFor {
                try { device.findObject(CLOSE_APP)?.click() } catch (_: StaleObjectException) {}
                true.takeIf { !isRunning }
            }) { "$address: the app still runs\n${ByteArrayOutputStream().also(device::dumpWindowHierarchy)}" }
        }

        val hasWindow get() = shell("dumpsys window windows").lines().any { "Window #" in it && " $ID/" in it }
        val isRunning get() = shell("pidof $ID").isNotBlank()

        /** In Android's dialog about an app that has crashed. */
        private val CLOSE_APP = By.res("android:id/aerr_close")
        private val TIP: Pattern = Pattern.compile(".*launcher.*:id/text")
        private val TIP_ARROW: Pattern = Pattern.compile(".*launcher.*:id/arrow")

        /** Back to the app through its card in Recents. */
        fun openFromRecents() {
            Deeds.act("back") {
                device.pressRecentApps()
                card().click()
            }
        }

        /** How many cards of the app stand in Recents. Afterwards Recents is still open. */
        fun cardsInRecents(): Int {
            device.pressRecentApps()
            val place = card().visibleBounds
            val packages = instrumentation.context.packageManager
            val name = packages.getApplicationLabel(packages.getApplicationInfo(ID, 0)).toString()
            // A card has parts that say the name too.
            return 1 + device.findObjects(By.descContains(name)).count { !Rect.intersects(it.visibleBounds, place) }
        }

        /** The card with the app's name, once it has come to rest. The launcher lays a tip over the cards the first time; a click takes it away. */
        private fun card(): UiObject2 {
            val packages = instrumentation.context.packageManager
            val name = packages.getApplicationLabel(packages.getApplicationInfo(ID, 0)).toString()
            var last: Rect? = null
            return checkNotNull(waitFor {
                val card = device.findObject(By.descContains(name))
                if (card == null && device.hasObject(By.res(TIP_ARROW))) device.findObject(By.res(TIP))?.click()
                val place = try { card?.visibleBounds } catch (_: StaleObjectException) { null }
                card.takeIf { place != null && place == last }.also { last = place }
            }) { "no card of $name rests in Recents\n${ByteArrayOutputStream().also(device::dumpWindowHierarchy)}" }
        }

        /**
         * Directly before a finger or a key, for they would reach any app: the window that has the keys now is Plain's, by the system's own word. The twin of
         * `checkOursInFront` in the tests of `:app`.
         */
        fun checkOursInFront() {
            val focus = shell("dumpsys window displays").lines().map { it.trim() }.filter { it.startsWith("mCurrentFocus=") }
            check(focus.any { "$ID/" in it } && focus.all { "$ID/" in it || it == "mCurrentFocus=null" }) { "another app may be in front: $focus" }
        }

        /** What the app says under an identifier: from its node, or from the provider while Android does not report the node's window. */
        fun value(id: String): String? = nodeValue(id) ?: providedValue(id)

        fun nodeValue(id: String): String? = try { device.findObject(By.res(id))?.text } catch (_: StaleObjectException) { null }

        /** The node itself says [expected]; the provider does not count. */
        fun nodeSays(id: String, expected: String) {
            if (waitFor { nodeValue(id)?.takeIf { it == expected } } == null) fail("the node $id should say \"$expected\" and says \"${nodeValue(id)}\"\n${windows(id)}")
        }

        /** What Android reports of the windows and of the node [id], also when it calls the node invisible and UiAutomator skips it. */
        fun windows(id: String): String = instrumentation.uiAutomation.windows.joinToString("\n") { window ->
            val node = window.root?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
            val seen = node?.let { "\"${it.text}\" at ${Rect().also(it::getBoundsInScreen)}, visible ${it.isVisibleToUser}" } ?: "no node"
            "window \"${window.title}\", type ${window.type}, ${Rect().also(window::getBoundsInScreen)}: $seen"
        }

        /** A line of the run's log, for what is worth knowing and is no fault. */
        fun note(text: String) = instrumentation.sendStatus(2, Bundle().apply { putString("plainNote", text) })

        /** Asking would start an app that has ended, so it is asked only while it runs. */
        fun providedValue(id: String): String? {
            if (!isRunning) return null
            val automation = instrumentation.uiAutomation
            automation.adoptShellPermissionIdentity(Manifest.permission.DUMP)
            try {
                return instrumentation.context.contentResolver.query(probe(id), null, null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            } finally {
                automation.dropShellPermissionIdentity()
            }
        }

        fun probe(id: String): Uri = Uri.parse("content://$ID.probes/$id")

        /** Waits for a value that [fits] and gives it, or null when the time is over. */
        fun waitForValue(id: String, timeout: Long = waitMs, fits: (String) -> Boolean): String? = waitFor(timeout) { value(id)?.takeIf(fits) }

        /** UiAutomator looks again every tenth of a second. */
        fun <T : Any> waitFor(timeout: Long = waitMs, look: () -> T?): T? = device.wait(Condition<UiDevice, T?> { look() }, timeout)

        private fun count(value: String, event: String): Int =
            value.substringAfter(" ev:", "").split(';').firstOrNull { it.substringBefore('=') == event }?.substringAfter('=')?.toInt() ?: 0
    }
}

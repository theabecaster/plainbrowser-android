package com.plainbrowser.testing.phone

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/**
 * What a person does in Plain, from outside its process: the measurements (`:benchmark`) and what the Baseline Profile is recorded from (`:baselineprofile`) use the
 * same hands, so what is measured is also what is compiled ahead.
 *
 * @param app Plain's id. Each touch asks first whether it is in front: the phone may be somebody's, who has just taken it up
 */
open class Hands(private val app: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val barOrField: BySelector = By.res(Pattern.compile(Pattern.quote(app) + ":id/(browserAddress|browserField)"))
    private val field: BySelector = By.res(app, "browserField")

    protected fun checkInFront() = device.currentPackageName.let { check(it == app) { "$it is in front, not Plain" } }

    /** Until nothing on screen has changed for half a second. */
    fun waitForRest() = device.waitForIdle()

    /** The bar's pill, or the field that has its place: a launch to the search has it open already. */
    fun waitForBar() = checkNotNull(device.wait(Until.findObject(barOrField), WAIT_MS)) { "neither the bar nor its field" }

    fun waitForText(text: String) { checkNotNull(device.wait(Until.findObject(By.pkg(app).text(text)), WAIT_MS)) { "no '$text' on screen" } }

    /** Types [words], and their last letter again until the row of the page [row] comes: history is written in batches, and a list that stands does not ask again. */
    fun typeUntilRow(words: String, row: String) {
        type(words)
        val end = SystemClock.uptimeMillis() + WAIT_MS
        // It says its second line too.
        while (device.wait(Until.hasObject(By.pkg(app).textStartsWith(row)), ROW_MS) != true) {
            check(SystemClock.uptimeMillis() < end) { "no row '$row' on screen" }
            checkInFront()
            check(device.pressKeyCode(KeyEvent.KEYCODE_DEL)) { "the window took no key" }
            type(words.takeLast(1))
        }
    }

    /** The keys of [words], one after the other, into whatever has them. */
    fun type(words: String) {
        val keys = checkNotNull(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(words.toCharArray())) { "no keys for '$words'" }
        for (key in keys) {
            if (key.action == KeyEvent.ACTION_DOWN) checkInFront()
            check(instrumentation.uiAutomation.injectInputEvent(KeyEvent.changeTimeRepeat(key, SystemClock.uptimeMillis(), 0), true)) { "the window took no key" }
        }
    }

    fun tap(id: String) {
        val found = find(id)
        checkInFront()
        heard { found.click() }
    }

    fun holdDown(id: String) {
        val found = find(id)
        checkInFront()
        heard { found.longClick() }
    }

    private fun find(id: String) = checkNotNull(device.wait(Until.findObject(By.res(app, id)), WAIT_MS)) { "no $id on screen" }

    /** A tap on a link or a button of the page, or on a row of a menu. */
    fun follow(words: String) {
        val found = checkNotNull(device.wait(Until.findObject(By.pkg(app).text(words)), WAIT_MS)) { "no '$words' on screen" }
        checkInFront()
        found.click()
    }

    /** Until Plain has said something after [act]. Without it [waitForRest] is content with the quiet before a tap, and the motion is not in the trace. */
    private fun heard(act: () -> Unit) {
        instrumentation.uiAutomation.executeAndWaitForEvent(act, { it.packageName == app }, WAIT_MS)
    }

    /** Writes [address] into the field, gives it Return, and waits for the page with this [title] as its heading. */
    fun open(address: String, title: String) {
        enter(address)
        waitForText(title)
        check(device.wait(Until.gone(field), WAIT_MS)) { "the field kept the keys" }
    }

    /** The same up to Return. */
    fun enter(address: String) {
        val first = waitForBar()
        checkInFront()
        if (first.resourceName.endsWith("browserAddress")) first.click()
        val field = checkNotNull(device.wait(Until.findObject(field), WAIT_MS)) { "no field for an address on screen" }
        field.text = address
        checkInFront()
        check(device.wait(Condition<UiDevice, Boolean> { ReturnKey.sendTo("$app:id/browserField") }, WAIT_MS)) { "the field took no Return" }
    }

    /** A new window opens with its field in the place of the bar: Back closes it. Android takes the first Back for a keyboard that stands on the screen. */
    fun closeField() {
        val _ = waitForBar()
        repeat(2) {
            if (!device.hasObject(field)) return@repeat
            checkInFront()
            device.pressBack()
            val _ = device.wait(Until.gone(field), FIELD_MS)
        }
        check(!device.hasObject(field)) { "the field stays" }
    }

    /** A tap on the pill, and until the search and the keyboard rest. Nothing is asked of the screen meanwhile: the app would have to answer. */
    fun openSearch() {
        tap("browserAddress")
        waitForRest()
        checkNotNull(device.findObject(field)) { "the search did not open" }
    }

    /**
     * Until the keyboard has come up for good. [waitForRest] alone can end before that: a busy phone shows nothing new for half a second between the card and the
     * keyboard, and a recording that ends there lacks the end of the keyboard's motion.
     */
    fun waitForKeyboard() {
        val up = Condition<UiDevice, Boolean> { instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
        check(device.wait(up, WAIT_MS)) { "no keyboard" }
        // The window says that the keyboard comes, not that it rests.
        SystemClock.sleep(KEYBOARD_MS)
    }

    /** A tap on the page over the card, which begins 16 dp over the field. */
    fun closeSearch() {
        val row = row()
        checkInFront()
        heard { device.click(row.centerX(), row.top - (OVER_THE_CARD_DP * instrumentation.context.resources.displayMetrics.density).toInt()) }
        waitForRest()
        check(device.findObject(field) == null) { "the search did not close" }
    }

    /** One finger that pulls the open search down by its card, slowly, up again and down for good, until it has closed. */
    fun pullSearchDown() {
        val row = row()
        val from = row.bottom + row.height()
        val way = device.displayHeight / 3
        checkInFront()
        heard { finger(row.centerX(), listOf(0, way, way / 4, way).map { from + it }) }
        waitForRest()
        check(device.findObject(field) == null) { "the search did not close" }
    }

    private fun row() = checkNotNull(device.findObject(By.res(app, "browserFieldRow"))) { "the search is not open" }.visibleBounds

    /** One fast flick upwards in the middle of the screen, and until it rests. */
    fun flick() {
        val (across, high) = device.displayWidth / 2 to device.displayHeight
        checkInFront()
        check(device.swipe(across, high * 7 / 10, across, high * 3 / 10, FLICK_STEPS)) { "the screen took no swipe" }
        waitForRest()
    }

    /** UiAutomator's own finger waits for the app after each step, which gives it two frames for one. This one keeps its pace, as a hand does. */
    private fun finger(x: Int, ways: List<Int>) {
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int, y: Float, waits: Boolean) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x.toFloat(), y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            check(instrumentation.uiAutomation.injectInputEvent(event, waits)) { "the screen took no finger" }
            event.recycle()
        }
        tell(MotionEvent.ACTION_DOWN, ways.first().toFloat(), waits = true)
        try {
            val began = SystemClock.uptimeMillis()
            for (step in 1..(ways.size - 1) * MOVES) {
                SystemClock.sleep(maxOf(0, began + step * MOVE_MS - SystemClock.uptimeMillis()))
                val (from, to) = ways[(step - 1) / MOVES] to ways[(step - 1) / MOVES + 1]
                tell(MotionEvent.ACTION_MOVE, from + (to - from) * ((step - 1) % MOVES + 1f) / MOVES, waits = false)
            }
        } finally {
            tell(MotionEvent.ACTION_UP, ways.last().toFloat(), waits = true)
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val FIELD_MS = 1_500L
        const val ROW_MS = 500L
        /** Android's motion of the keyboard takes 0.2 s. */
        const val KEYBOARD_MS = 1_000L

        /** Of 5 ms each. */
        const val FLICK_STEPS = 20
        const val OVER_THE_CARD_DP = 20
        /** For each of a finger's ways: 0.4 s, at the 240 Hz of a phone's glass. */
        const val MOVES = 100
        const val MOVE_MS = 4L
    }
}

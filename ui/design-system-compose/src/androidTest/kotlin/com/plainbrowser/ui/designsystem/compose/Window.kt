package com.plainbrowser.ui.designsystem.compose

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.app.UiModeManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.PixelCopy
import android.view.View
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.ui.designsystem.MotionPolicy
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.rules.ExternalResource

// What the tests on a phone share.

internal val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()

internal fun <T> onMain(work: () -> T): T {
    var result: Result<T>? = null
    instrumentation.runOnMainSync { result = runCatching(work) }
    return result!!.getOrThrow()
}

/** A window of the app; gone afterwards. */
internal fun inWindow(kind: Class<out ComponentActivity> = ComponentActivity::class.java, test: (ComponentActivity) -> Unit) {
    val activity = instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, kind).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as ComponentActivity
    try { test(activity) } finally { onMain { activity.finish() } }
}

/** Another window of the app over [below], in the same task: Android would answer a second start of a task's first window with the one that is there. */
internal fun inWindowOver(below: Activity, test: (Activity) -> Unit) {
    val starts = instrumentation.addMonitor(ComponentActivity::class.java.name, null, false)
    onMain { below.startActivity(Intent(below, ComponentActivity::class.java)) }
    val activity = instrumentation.waitForMonitorWithTimeout(starts, 10_000)
    instrumentation.removeMonitor(starts)
    checkNotNull(activity) { "no second window" }
    try { test(activity) } finally { onMain { activity.finish() } }
}

/** Waits until [value] is [expected], and looks again after each frame: the phone tells its windows of a change in its own time. */
internal fun <T> eventually(what: String, expected: T, value: () -> T) {
    val end = System.nanoTime() + 10_000_000_000
    var last = onMain(value)
    while (last != expected) {
        if (System.nanoTime() > end) return fail("$what: expected $expected, it is $last")
        frame()
        last = onMain(value)
    }
}

/** Lets this many frames of the display go by. It asks for no drawing: what is drawn meanwhile, something else asked for. */
internal fun frames(count: Int) = repeat(count) { frame() }

private fun frame() {
    val drawn = CountDownLatch(1)
    onMain { Choreographer.getInstance().postFrameCallback { drawn.countDown() } }
    drawn.await(1, TimeUnit.SECONDS)
}

/** What the command says. The services that a person uses beside the screen, TalkBack among them, go on while a test does this. */
internal fun shell(command: String): String =
    PhoneShell.ask(instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES), command).trim()

/** Leaves a line for a person to read after the run, beside the pictures. */
internal fun note(text: String) {
    val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
    File(folder, "notes.txt").appendText(text + "\n")
}

/** What Android goes by, which a row of its settings does not tell: a row can be gone and its last value still hold. */
internal fun contrastInUse() = instrumentation.targetContext.getSystemService(UiModeManager::class.java).contrast

internal fun setNight(mode: String) = PhoneSettings.setNight(mode)

internal fun setContrast(level: String) = PhoneSettings.set("secure", "contrast_level", level)

internal fun setMotion(scale: String) = PhoneSettings.set("global", "animator_duration_scale", scale)

/**
 * Each test begins by day in the usual contrast, and leaves the emulator as it was. A person's phone keeps its settings: there Android shows the tests' own app
 * by day, and only where the phone has a higher contrast the test is skipped.
 */
class PhoneByDay : ExternalResource() {
    private lateinit var night: String
    private lateinit var contrast: String
    private var contrastBefore = 0f
    private var isDark = false
    private var made = emptyList<String>()

    override fun before() {
        contrast = shell("settings get secure contrast_level")
        if (!PhoneSettings.isEmulator) {
            assumeTrue("the phone has a contrast of $contrast", contrast == "null" || contrast.toFloat() == 0f)
            showOurs(UiModeManager.MODE_NIGHT_NO)
            return eventually("our app by day", false) { instrumentation.targetContext.resources.configuration.isNightModeActive }
        }
        contrastBefore = contrastInUse()
        night = shell("cmd uimode night").substringAfter("Night mode: ")
        check(night in setOf("yes", "no", "auto", "custom_schedule", "custom_bedtime") && (contrast == "null" || contrast.toFloatOrNull() != null)) { "the phone's look cannot be read" }
        made = listOf("ui_night_mode", "ui_night_mode_custom_type", "dark_theme_custom_start_time", "dark_theme_custom_end_time")
            .filter { shell("settings get secure $it") == "null" }
        isDark = instrumentation.targetContext.resources.configuration.isNightModeActive
        setNight("no")
        setContrast("0.0")
    }

    /** Of the tests' own app alone, which goes from the phone with it. */
    private fun showOurs(mode: Int) = instrumentation.targetContext.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)

    override fun after() {
        // As the phone has it.
        if (!PhoneSettings.isEmulator) return showOurs(UiModeManager.MODE_NIGHT_AUTO)
        PhoneSettings.putBack {
            setContrast(contrast)
            // On a schedule Android would wait for the next dark screen: first what it showed.
            setNight(if (isDark) "yes" else "no")
            setNight(night)
            // Rows that were not there before the commands.
            made.forEach { set("secure", it, "null") }
            eventually("the contrast is as it was", contrastBefore) { contrastInUse() }
            eventually("the night is as it was", isDark) { instrumentation.targetContext.resources.configuration.isNightModeActive }
        }
    }
}

/** Each test begins with motion on, and leaves the setting as it was. On a person's phone that has it off the test is skipped. */
class PhoneInMotion : ExternalResource() {
    private lateinit var scale: String

    override fun before() {
        if (!PhoneSettings.isEmulator) return assumeTrue("the phone has its animations off", !MotionPolicy.reduces)
        scale = shell("settings get global animator_duration_scale")
        setMotion("1.0")
        eventually("motion is on", false) { MotionPolicy.reduces }
    }

    /** Android keeps the last scale when the row goes, so an emulator without one would stay as still as the test left it: first the usual scale, then the row. */
    override fun after() = PhoneSettings.putBack {
        setMotion("1.0")
        eventually("motion is on again", false) { MotionPolicy.reduces }
        setMotion(scale)
        eventually("and stays on", false) { MotionPolicy.reduces }
    }
}

/** The colour in the middle of a picture of this view, by the averages of a square: a paper ground averages to its flat colour. */
internal fun View.middle(): Triple<Int, Int, Int> {
    val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    draw(Canvas(picture))
    val side = minOf(256, width, height)
    val pixels = IntArray(side * side).also { picture.getPixels(it, 0, side, (width - side) / 2, (height - side) / 2, side, side) }
    return Triple(pixels.map { it shr 16 and 255 }.average(), pixels.map { it shr 8 and 255 }.average(), pixels.map { it and 255 }.average())
        .let { (r, g, b) -> Triple(Math.round(r).toInt(), Math.round(g).toInt(), Math.round(b).toInt()) }
}

/** What the display was given, once what is asked for now is drawn. */
internal fun Activity.onScreen(view: View, x: Int, y: Int): Int {
    repeat(2) {
        val drawn = CountDownLatch(1)
        onMain { view.rootView.viewTreeObserver.registerFrameCommitCallback(drawn::countDown); view.rootView.postInvalidateOnAnimation(0, 0, 1, 1) }
        assertTrue("a frame", drawn.await(5, TimeUnit.SECONDS))
    }
    val place = onMain { IntArray(2).also(view::getLocationInWindow) }
    val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val result = AtomicInteger(-1)
    val copied = CountDownLatch(1)
    val left = place[0] + x
    val top = place[1] + y
    PixelCopy.request(window, Rect(left, top, left + 1, top + 1), picture, { result.set(it); copied.countDown() }, Handler(Looper.getMainLooper()))
    assertTrue(copied.await(5, TimeUnit.SECONDS))
    assertEquals(PixelCopy.SUCCESS, result.get())
    return picture.getPixel(0, 0)
}

/** What the display was given of this window. */
internal fun ComponentActivity.picture(): Bitmap {
    val picture = onMain { Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888) }
    val result = AtomicInteger(-1)
    val copied = CountDownLatch(1)
    PixelCopy.request(window, picture, { result.set(it); copied.countDown() }, Handler(Looper.getMainLooper()))
    assertTrue(copied.await(5, TimeUnit.SECONDS))
    assertEquals(PixelCopy.SUCCESS, result.get())
    return picture
}

/** Its manifest keeps the graphics chip out. */
class SoftwareWindow : ComponentActivity()

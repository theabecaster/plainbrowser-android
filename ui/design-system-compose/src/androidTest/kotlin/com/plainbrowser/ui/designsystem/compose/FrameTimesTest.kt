package com.plainbrowser.ui.designsystem.compose

import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.GlassBackdrop
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetForm
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.ToggleCircleButton
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How long the frames of the chrome's parts take on this phone, written to `files/parts/frames.txt` of this test app for a person to read. It is a debug
 * build, so the numbers are higher than a person's app has; the list alone is there to compare with. Nothing is judged here but that frames came.
 */
@RunWith(AndroidJUnit4::class)
class FrameTimesTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()

    @Before fun glassIsClear() {
        onMain { GlassForTests.set(isOpaque = false) }
    }

    @After fun asItWas() {
        onMain { GlassForTests.set(isOpaque = null) }
    }

    @Test fun framesOfTheParts() = inWindow { activity ->
        val list = onMain {
            ScrollView(activity).apply {
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    for (at in 0 until 400) addView(TextView(activity).apply { text = "Row $at of a list with a few words in it"; textSize = 18f; setPadding(40, 30, 40, 30); if (at % 3 == 0) setBackgroundColor(Color.LTGRAY) })
                })
            }
        }
        val glass = onMain { GlassView(activity) }
        val toast = onMain { PaperToastView(activity) }
        val toggle = onMain { ToggleCircleButton(activity, Glyph.Messages, Glyph.MessagesShown, GlyphSize.Header) }
        val frame = onMain {
            FrameLayout(activity).apply {
                val behind = GlassBackdrop(activity).apply { addView(list) }
                addView(behind)
                addView(glass, FrameLayout.LayoutParams(-1, 200).apply { setMargins(40, 300, 40, 0) })
                addView(toggle, FrameLayout.LayoutParams(-2, -2).apply { setMargins(40, 700, 0, 0) })
                addView(toast)
                activity.setContentView(this)
            }
        }
        eventually("laid out", true) { frame.isShown && frame.height > 0 && frame.windowVisibility == View.VISIBLE }
        val text = StringBuilder("API ${android.os.Build.VERSION.SDK_INT}, ${onMain { activity.display.refreshRate }} Hz at rest; milliseconds\n")
        val everyFrame = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        onMain { list.requestedFrameRate = everyFrame }
        text.append(measure(activity, "the list alone", 240) { list.scrollBy(0, 9) })
        onMain { glass.backdrop = list.parent as GlassBackdrop }
        frames(5)
        text.append(measure(activity, "the list under blurred glass", 240) { list.scrollBy(0, 9) })
        onMain { glass.backdrop = null }
        frames(5)
        text.append(measure(activity, "the list under firm glass", 240) { list.scrollBy(0, 9) })
        onMain { list.requestedFrameRate = Float.NaN; glass.visibility = View.GONE }
        var shown = 0
        text.append(measure(activity, "toasts that come and change", 360) { at ->
            if (at % 60 == 0) toast.show(Toast(if (shown++ % 2 == 0) "Tab closed" else "Couldn't save the page to your reading list", button = Toast.Button("Reopen")))
            if (at % 180 == 150) toast.escape()
        })
        frames(60)
        text.append(measure(activity, "a toggle", 240) { at -> if (at % 40 == 0) toggle.setOn(!toggle.isOn) })
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        File(folder, "frames.txt").writeText(text.toString())
    }

    /** Over a page that shows all around it: it comes, a finger has it below and above its rest, and it goes. */
    @Test fun framesOfASheetFromBelow() = inWindow { activity ->
        val sheet = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val content = ComposeSheetContent(activity, "sheet") { foot ->
                Column(Modifier.padding(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
                    repeat(8) { at -> CardRow(CardPlace.of(at, 8), lineFrom = glyphRowLine(), onClick = {}) { ValueLabel("Search Engine", "Example", glyph = Glyph.Search) } }
                }
            }
            PlainSheet(activity, content, listOf(SheetStop.Fitted), "Sheet", SheetForm.Floating).also {
                activity.setContentView(FrameLayout(activity).apply { setBackgroundColor(Color.WHITE); addView(it) })
            }
        }
        eventually("there", true) { activity.hasWindowFocus() && sheet.rootView.height > 0 }
        // The first one makes its content.
        onMain { sheet.open() }
        frames(60)
        onMain { sheet.close() }
        eventually("gone", View.GONE) { sheet.visibility }
        val text = StringBuilder()
        text.append(measure(activity, "a sheet that comes and goes", 360) { at -> if (at % 60 == 0) { if (sheet.isOpen) sheet.close() else sheet.open() } })
        eventually("gone", View.GONE) { sheet.visibility }
        onMain { sheet.open() }
        frames(60)
        val rest = onMain { sheet.getChildAt(1).translationY }
        val density = activity.resources.displayMetrics.density
        var began = 0L
        text.append(measure(activity, "a sheet under a finger", 241) { at ->
            val now = SystemClock.uptimeMillis()
            if (at == 0) began = now
            val way = 120 * density * kotlin.math.sin(at * Math.PI / 60).toFloat()
            MotionEvent.obtain(began, now, if (at == 0) MotionEvent.ACTION_DOWN else if (at == 240) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE, sheet.width / 4f, rest + 20 * density + way, 0).run {
                source = InputDevice.SOURCE_TOUCHSCREEN
                sheet.dispatchTouchEvent(this)
                recycle()
            }
        })
        File(File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }, "frames-sheet.txt").writeText(text.toString())
    }

    /** Does [step] in each of [count] frames and says how long the window's frames took. */
    private fun measure(activity: ComponentActivity, name: String, count: Int, step: (Int) -> Unit): String {
        val thread = HandlerThread("frames").apply { start() }
        val totals = mutableListOf<Double>()
        val main = mutableListOf<Double>()
        val gpu = mutableListOf<Double>()
        val times = mutableListOf<Long>()
        var late = 0
        val listener = Window.OnFrameMetricsAvailableListener { _, all, _ ->
            fun of(id: Int) = all.getMetric(id) / 1e6
            totals += of(FrameMetrics.TOTAL_DURATION)
            main += listOf(FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION, FrameMetrics.DRAW_DURATION).sumOf(::of)
            gpu += of(FrameMetrics.GPU_DURATION)
            times += all.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
            if (all.getMetric(FrameMetrics.TOTAL_DURATION) > all.getMetric(FrameMetrics.DEADLINE)) late++
        }
        val done = CountDownLatch(1)
        onMain {
            activity.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
            var at = 0
            Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                override fun doFrame(time: Long) {
                    step(at)
                    if (++at < count) Choreographer.getInstance().postFrameCallback(this) else done.countDown()
                }
            })
        }
        assertTrue(name, done.await(30, TimeUnit.SECONDS))
        frames(10)
        onMain { activity.window.removeOnFrameMetricsAvailableListener(listener) }
        thread.quitSafely()
        thread.join()
        assertTrue("$name drew ${totals.size} frames", totals.size > 20)
        fun List<Double>.at(share: Double) = sorted()[((size - 1) * share).toInt()]
        fun line(of: List<Double>) = "p50 %.1f p90 %.1f p99 %.1f most %.1f".format(of.at(0.5), of.at(0.9), of.at(0.99), of.max())
        val between = times.zipWithNext { a, b -> (b - a) / 1e6 }
        return "$name: ${totals.size} frames, %.1f apart at p50, $late past their deadline\n  all  ${line(totals)}\n  main ${line(main)}\n  gpu  ${line(gpu)}\n".format(between.at(0.5))
    }
}

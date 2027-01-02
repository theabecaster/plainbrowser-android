package com.plainbrowser.ui.designsystem

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.testing.phone.PhoneShell
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.milliseconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** The splash over a window with a driver that works, fails, or stands still: the window never waits for it, and the cover always goes. */
@RunWith(AndroidJUnit4::class)
class SplashCoverTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val window = instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, PaperWindow::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as PaperWindow
    private val set: SplashSet
    private val said = CopyOnWriteArrayList<String>()
    private var began = 0L

    init {
        await("a window with a size") { main { window.root.width > 0 } }
        val density = window.resources.displayMetrics.density.toDouble()
        set = splashSet(File(instrumentation.targetContext.cacheDir, "cover-test"), SplashLayout(LayoutSize(window.root.width / density, window.root.height / density), density))
    }

    @After fun close() = main { window.finish() }

    private fun <T> main(body: () -> T): T {
        var answer: Result<T>? = null
        instrumentation.runOnMainSync { answer = runCatching(body) }
        return checkNotNull(answer).getOrThrow()
    }

    private fun await(what: String, body: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (!body()) {
            if (SystemClock.uptimeMillis() > end) fail("no $what: $said")
            SystemClock.sleep(5)
        }
    }

    private fun app() = window.root.getChildAt(0)

    private fun papers() = Thread.getAllStackTraces().keys.count { it.name == "paper" }

    /** @param early its first frame counts as shown so many milliseconds from now: the layer has that time too, and a busy machine is no matter */
    private fun begin(faults: PaperFaults, isStill: Boolean = false, early: Long = 0, set: SplashSet = this.set): SplashCover = main {
        said.clear()
        val cover = SplashCover(window, ::app, { said += "open" }, { how, layer -> said += "$how $layer after ${SystemClock.uptimeMillis() - began}" }, { said += "freed" }, faults)
        window.root.addView(cover, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        assertTrue(cover.decide(set))
        assertEquals("the first frame is drawn without the app under it", 0f, app().transitionAlpha)
        Choreographer.getInstance().postFrameCallback {
            began = SystemClock.uptimeMillis() + early
            cover.play(it + early * 1_000_000, 300.milliseconds, isStill)
            if (app().transitionAlpha != 1f) said += "no app in the second frame"
        }
        cover
    }

    /** How it ended, and that nothing of it is in the window. */
    private fun ended(): Pair<String, Int> {
        await("end") { said.any { " after " in it } }
        await("window without it") { main { window.root.childCount == 1 && app().run { scaleX == 1f && transitionAlpha == 1f } } }
        val (how, after) = said.single { " after " in it }.split(" after ")
        Log.i("SplashCover", "$how after $after ms")
        assertEquals("the app is seen once, before it goes", "open", said.first())
        return how to after.toInt()
    }

    private fun freed() = await("its pictures back") { "freed" in said }

    /** The longest time between two turns of the main thread while [body] runs. */
    private fun longestTurn(body: () -> Unit): Long {
        var longest = 0L
        var last = SystemClock.uptimeMillis()
        var goesOn = true
        val turn = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                longest = maxOf(longest, now - last)
                last = now
                if (goesOn) window.root.postDelayed(this, 1)
            }
        }
        main(turn::run)
        body()
        return main { goesOn = false; longest }
    }

    @Test fun itPlaysAndLeavesNothing() {
        val faults = PaperFaults()
        // A slow emulator may have the layer too late.
        val how = List(2) { begin(faults); ended().first.also { freed() } }
        assertTrue("$how", how.all { it == "metal Plays" || it == "iris Late" })
        begin(faults, early = EARLY)
        assertEquals("metal Plays", ended().first)
        freed()
        await("end of the thread") { papers() == 0 }
        assertEquals(0, faults.open.get())
    }

    @Test fun aDriverThatRefusesLeavesItToTheViews() {
        begin(PaperFaults("shader"), early = EARLY)
        assertEquals("iris Failed", ended().first)
        freed()
    }

    /** It hangs while the layer gets ready: the views play, and nobody waits, neither as they take over nor at the end. */
    @Test fun aDriverThatHangsFromTheStartHoldsNobody() {
        val held = CountDownLatch(1)
        val faults = PaperFaults("program", held)
        try {
            begin(faults)
            assertEquals("iris Late", ended().first)
            assertEquals(1, papers())
            assertTrue("its pictures are still being read", "freed" !in said)
        } finally { held.countDown() }
        freed()
        await("end of the thread") { papers() == 0 }
        assertEquals(0, faults.open.get())
    }

    /** It hangs in the middle: the cover goes half a second after its time, and the next touch is the app's. */
    @Test fun aDriverThatHangsMidwayDoesNotKeepTheCover() {
        val held = CountDownLatch(1)
        val faults = PaperFaults("swap@12", held)
        try {
            begin(faults, early = EARLY)
            val (how, after) = ended()
            assertEquals("metal Plays", how)
            assertTrue("after $after ms", after in 2_600..4_000)
            assertEquals(1, papers())
            assertTrue("freed" !in said)
        } finally { held.countDown() }
        freed()
        await("end of the thread") { papers() == 0 }
        assertEquals(0, faults.open.get())
    }

    /** The views play in both, so what is compared is the wait alone. */
    @Test fun theMainThreadDoesNotWaitForADriverThatHangs() {
        val without = longestTurn { begin(PaperFaults("shader")); ended() }
        val held = CountDownLatch(1)
        val with = try { longestTurn { begin(PaperFaults("program", held)); ended() } } finally { held.countDown() }
        Log.i("SplashCover", "longest turn: $without ms, with a driver that hangs $with ms")
        assertTrue("$with ms beside $without", with < without + 500)
        freed()
    }

    private fun drawn(cover: SplashCover, width: Int = cover.width, height: Int = cover.height) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { main { cover.draw(Canvas(it)) } }

    @Test fun aLargerWindowIsCoveredWhileItGoes() {
        val cover = begin(PaperFaults("shader"), early = EARLY)
        val (width, height) = window.root.width * 5 / 4 to window.root.height * 5 / 4
        main {
            cover.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            cover.layout(0, 0, width, height)
        }
        assertEquals("its far corner", 255, Color.alpha(drawn(cover, width, height).getPixel(width - 1, height - 1)))
        val _ = ended()
        freed()
    }

    /** The views draw nothing while the layer plays, and the screen has its field. */
    @Test fun theLayerIsWhatOneSees() {
        val cover = begin(PaperFaults(), early = EARLY)
        await("a cover with a size") { main { cover.width > 0 } }
        val (x, y) = cover.width / 10 to cover.height * 8 / 10
        assertEquals("the views at rest", 255, Color.alpha(drawn(cover).getPixel(x, y)))
        await("its layer over views that draw nothing") { Color.alpha(drawn(cover).getPixel(x, y)) == 0 }
        val at = IntArray(2).also { main { cover.getLocationOnScreen(it) } }
        // Plain's field is blue and the window under it is grey.
        await("its field on the screen") { instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false).getPixel(at[0] + x, at[1] + y).let { Color.blue(it) - Color.red(it) > 60 } }
        assertEquals("metal Plays", ended().first)
        freed()
    }

    /** As with Battery Saver: no press, and the fold all the same. */
    @Test fun withoutThePressItFolds() {
        val flat = splashSet(File(instrumentation.targetContext.cacheDir, "cover-test"), set.layout, presses = false)
        assertTrue("its pictures", flat.imprint == null && flat.fold != null)
        begin(PaperFaults(), early = EARLY, set = flat)
        assertEquals("metal Plays", ended().first)
        freed()
    }

    @Test fun anotherSizeEndsIt() {
        val cover = begin(PaperFaults())
        await("its layer") { main { cover.childCount == 1 } }
        main { cover.layoutParams = FrameLayout.LayoutParams(window.root.width / 2, window.root.height / 2) }
        assertTrue(ended().first.startsWith("skipped"))
        freed()
    }

    /** The window goes out of sight before its first frame was drawn. */
    @Test fun anEndBeforeTheFirstFrameBringsTheAppBack() {
        val cover = begin(PaperFaults())
        main { cover.leave() }
        val _ = ended()
        freed()
    }

    /** Twenty starts that are left at any time, and in one of them the driver hangs. */
    @Test fun twentyStartsLeaveNothing() {
        fun surfaces() = PhoneShell.ask(instrumentation.uiAutomation, "dumpsys SurfaceFlinger --list").lines().count { "Plain paper" in it }
        val faults = PaperFaults()
        val held = CountDownLatch(1)
        val hung = PaperFaults("program", held)
        for (run in 1..20) {
            val cover = begin(if (run == 7) hung else faults)
            SystemClock.sleep(run * 40L)
            main { if (run % 2 == 0) cover.leave() else { val _ = cover.end() } }
            val _ = ended()
            if (run != 7) freed()
        }
        assertEquals("only the one that hangs", 1, papers())
        held.countDown()
        await("end of the threads") { papers() == 0 }
        assertEquals(0, faults.open.get() + hung.open.get())
        await("surfaces that are let go") { surfaces() == 0 }
    }

    private companion object { const val EARLY = 4_000L }
}

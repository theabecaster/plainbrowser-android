package com.plainbrowser.ui.designsystem

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** A window with one view that counts its touches. */
class PaperWindow : Activity() {
    lateinit var root: FrameLayout
    var touches = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this)
        root.addView(View(this).apply { setOnClickListener { touches++ } })
        setContentView(root)
    }
}

/** The layer in a real window: every step that a driver can refuse, its end midway, and what it leaves behind. */
@RunWith(AndroidJUnit4::class)
class PaperLayerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val window = instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, PaperWindow::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as PaperWindow
    private val set: SplashSet
    private val ends = CopyOnWriteArrayList<Boolean>()

    init {
        await("a window with a size") { main { window.root.width > 0 } }
        val density = window.resources.displayMetrics.density.toDouble()
        set = splashSet(File(instrumentation.targetContext.cacheDir, "paper-test"), SplashLayout(LayoutSize(window.root.width / density, window.root.height / density), density))
    }

    @After fun close() {
        main { window.finish() }
        noThread()
    }

    private fun <T> main(body: () -> T): T {
        var answer: Result<T>? = null
        instrumentation.runOnMainSync { answer = runCatching(body) }
        return checkNotNull(answer).getOrThrow()
    }

    private fun await(what: String, body: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (!body()) {
            if (SystemClock.uptimeMillis() > end) fail("no $what: $ends")
            SystemClock.sleep(5)
        }
    }

    private fun noThread() = await("end of the thread") { Thread.getAllStackTraces().keys.none { it.name == "paper" } }

    private fun layer(fault: String? = null, make: (PaperGl) -> PaperFigure = { PaperSplash(it, set, rises = true, folds = true) }) = main {
        PaperLayer(window, PaperPieces(rises = true, folds = true).length, PaperFaults(fault), onEnd = { ends += it }, make = make).also(window.root::addView)
    }

    /** What it shows comes with a frame of the window. */
    private fun plays(layer: PaperLayer) = main {
        layer.show()
        window.root.invalidate()
        layer.play() == PaperAnswer.Plays
    }

    private fun ready(fault: String? = null) = layer(fault).also { layer -> await("layer that is ready") { main { layer.isReady } } }
    private fun remove(layer: PaperLayer) = main { window.root.removeView(layer) }

    private fun endsOnce(played: Boolean) {
        await("end") { ends.isNotEmpty() }
        noThread()
        main { }
        assertEquals(listOf(played), ends)
        ends.clear()
    }

    @Test fun itPlaysToItsEnd() {
        val layer = ready()
        assertTrue(plays(layer))
        endsOnce(played = true)
        assertEquals(PaperAnswer.Failed, main { layer.play() })
        remove(layer)
        assertEquals(emptyList<Boolean>(), ends)
    }

    /** Without the window's own samples our own buffer has them. */
    @Test fun aWindowWithoutSamplesPlaysToo() {
        var isDirect = true
        val layer = layer("samples") { isDirect = it.isDirect; PaperSplash(it, set, rises = false, folds = false) }
        await("layer that is ready") { main { layer.isReady } }
        assertFalse(isDirect)
        assertTrue(plays(layer))
        endsOnce(played = true)
    }

    @Test fun everyStepThatIsRefusedEndsInOneAnswer() {
        for (step in listOf("place", "display", "context", "surface", "current", "shader", "program", "program@4", "upload", "swap")) {
            val layer = layer(step)
            endsOnce(played = false)
            assertEquals(step, PaperAnswer.Failed, main { layer.play() })
            remove(layer)
        }
        for (step in listOf("config", "memory")) {
            try {
                PaperGl(null, 64, 64, PaperFaults(step)).release()
                fail("$step went well")
            } catch (_: PaperError) {
            }
        }
        assertEquals(emptyList<Boolean>(), ends)
    }

    @Test fun aLossMidwayEndsIt() {
        val layer = ready("swap@8")
        assertTrue(plays(layer))
        endsOnce(played = false)
        remove(layer)
    }

    @Test fun aLateLayerNeverJoins() {
        val layer = layer()
        assertEquals(PaperAnswer.Late, main { layer.play() })
        await("layer that is ready") { main { layer.isReady } }
        assertEquals("it was not told that it is over", emptyList<Boolean>(), ends)
        assertTrue(plays(layer))
        endsOnce(played = true)
    }

    /** At any time: while it gets ready, at rest and midway. */
    @Test fun takenOutItLetsGoAtOnce() {
        for (after in listOf(0L, 10, 30, 60)) {
            val layer = layer()
            SystemClock.sleep(after)
            remove(layer)
            endsOnce(played = false)
        }
        for (after in listOf(0L, 100, 500)) {
            val layer = ready()
            assertTrue(plays(layer))
            SystemClock.sleep(after)
            remove(layer)
            endsOnce(played = false)
        }
    }

    /** Before each of its nine programs and nine textures. */
    @Test fun leftWhileItGetsReadyItAsksBeforeEachStep() {
        assumeFalse("it ends the process of the x86_64 emulator, and every case after it is lost", Build.SUPPORTED_ABIS[0] == "x86_64")
        for (step in 1..19) {
            var asked = 0
            val said = mutableListOf<PaperTurn.Said>()
            lateinit var turn: PaperTurn<PaperGl>
            turn = PaperTurn(1.0, { goOn -> PaperGl(null, 64, 64, PaperFaults()) { if (++asked == step) turn.halt(); goOn() } }, { PaperSplash(it, set, rises = true, folds = true) }) { said += it }
            turn.prepare()
            assertEquals(minOf(step, 18), asked)
            assertEquals(listOf(if (step <= 18) PaperTurn.Said.Lost else PaperTurn.Said.Ready), said)
            turn.stop()
        }
    }

    @Test fun stoppedTwiceItEndsOnce() {
        val layer = ready()
        main { layer.play(); layer.stop(); layer.stop() }
        endsOnce(played = false)
        remove(layer)
    }

    @Test fun aNewSizeEndsIt() {
        val layer = ready()
        main {
            layer.play()
            layer.layoutParams = FrameLayout.LayoutParams(window.root.width / 2, window.root.height / 2)
        }
        endsOnce(played = false)
        remove(layer)
    }

    /** A window that is made anew takes the layer with it. */
    @Test fun aWindowThatGoesTakesItAlong() {
        val layer = ready()
        val next = instrumentation.addMonitor(PaperWindow::class.java.name, null, false)
        main { layer.play(); window.recreate() }
        endsOnce(played = false)
        next.waitForActivityWithTimeout(5_000)?.let { main(it::finish) }
    }

    @Test fun aTouchGoesToTheViewsBelow() {
        val layer = ready()
        assertTrue(plays(layer))
        val place = IntArray(2)
        main { window.root.getLocationOnScreen(place) }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, place[0] + window.root.width / 2f, place[1] + window.root.height / 2f, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        await("click") { main { window.touches == 1 } }
        endsOnce(played = true)
    }

    /** What one leaves behind adds up: the pictures alone are over 10 MB. */
    @Test fun twentyLeaveNothingBehind() {
        fun kB(): Int {
            Runtime.getRuntime().gc()
            val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
            return info.getMemoryStat("summary.native-heap").toInt() + info.getMemoryStat("summary.graphics").toInt()
        }
        var early = 0
        for (run in 1..20) {
            val layer = ready()
            assertTrue(plays(layer))
            SystemClock.sleep(60)
            remove(layer)
            endsOnce(played = false)
            if (run == 5) early = kB()
        }
        val grown = kB() - early
        Log.i("PaperLayer", "fifteen more runs: $grown kB beside $early")
        assertTrue("grown by $grown kB", grown < 2_500)
    }
}

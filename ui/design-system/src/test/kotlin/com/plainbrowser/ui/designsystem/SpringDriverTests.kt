package com.plainbrowser.ui.designsystem

import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SpringDriver] beside the iPhone's, frame by frame (contract/generated/motion.json), and what is Android's own in it. */
class SpringDriverTests {
    private val stage = TestStage()
    private val shown = mutableListOf<Double>()
    private var ended = 0

    private fun SpringDriver.go(to: Double, velocity: Double = Double.NaN, fromFirstFrame: Boolean = false, held: Boolean = false) =
        animate(to, stage, velocity, fromFirstFrame = fromFirstFrame, held = held, completion = { ended++ }) { shown += it }

    // --- The iPhone's curves ---

    @Test fun `springs end when SwiftUI says so`() {
        assertEquals(95, MotionFile.settling.size)
        for ((duration, bounce, target, speed, over) in MotionFile.settling) {
            assertEquals("$duration $bounce to $target at $speed", over, Spring(duration.seconds, bounce).settling(target, speed) / 1e9, 1e-6)
        }
    }

    @Test fun `every frame is the iPhone's, and the last one too`() {
        assertTrue("only ${MotionFile.traces.size} were read", MotionFile.traces.size == 89)
        var worst = 0.0
        for (trace in MotionFile.traces) {
            shown.clear()
            ended = 0
            val stage = TestStage()
            val from = stage.time
            val driver = SpringDriver(trace.spring, restDistance = trace.rest)
            driver.animate(trace.to, stage, trace.speed, fromFirstFrame = trace.whole, completion = { ended++ }) { shown += it }
            val allowed = 1e-6 * maxOf(1.0, abs(trace.to))
            for ((index, at) in trace.at.withIndex()) {
                assertTrue("${trace.name} is over after $index frames, the iPhone's after ${trace.at.size}", driver.isRunning)
                if (trace.turn?.after == index) {
                    assertEquals(trace.name, trace.turn.speedWas, trace.turn.speed ?: driver.velocity, allowed * 10)
                    driver.animate(trace.turn.to, stage, trace.turn.speed ?: Double.NaN, completion = { ended++ }) { shown += it }
                }
                stage.time = from + at
                stage.frameAt(stage.time)
                assertEquals("${trace.name}, frame ${index + 1}", trace.values[index], shown.last(), allowed)
                worst = maxOf(worst, abs(trace.values[index] - shown.last()) / maxOf(1.0, abs(trace.to)))
            }
            assertFalse("${trace.name} runs on", driver.isRunning)
            assertEquals(trace.name, trace.at.size, shown.size)
            assertEquals(trace.name, 1, ended)
        }
        println("largest deviation from the iPhone's springs: $worst of the way")
    }

    @Test fun `no spring without a bounce passes its target, at any rate`() {
        for (spring in listOf(Motion.content, Motion.searchSheet, Motion.toolbarHide, Motion.surfaceArrive)) for (rate in listOf(60, 90, 120)) {
            shown.clear()
            val driver = SpringDriver(spring, restDistance = 0.5)
            driver.go(400.0)
            while (driver.isRunning) stage.frame(hz(rate))
            assertTrue(shown.zipWithNext().all { (a, b) -> b >= a } && shown.max() == 400.0)
        }
    }

    // --- Time ---

    /** The place at a moment does not depend on the frames before it. */
    @Test fun `a rate, a dropped frame or a change of rate moves nothing`() {
        fun at(vararg frames: Int): Double {
            val driver = SpringDriver(Motion.content)
            driver.go(300.0, velocity = 0.0)
            for (frame in frames) stage.frame(hz(120) * frame)
            return driver.value.also { driver.stop() }
        }
        val steady = at(*IntArray(12) { 1 })
        assertEquals(steady, at(*IntArray(6) { 2 }), 1e-9)
        assertEquals(steady, at(1, 1, 7, 1, 2), 1e-9)
        assertTrue(steady > 50 && steady < 250)
    }

    /** Input is handed out in a frame whose time is a little earlier than the call. */
    @Test fun `a finger's release begins with the frame it came in`() {
        val driver = SpringDriver(Motion.cardReturn, value = 100.0)
        driver.go(0.0, velocity = 1000.0)
        stage.frameAt(stage.time - 2_000_000)
        assertEquals("the finger's own frame shows its place", listOf(100.0), shown)
        stage.frameAt(stage.time - 2_000_000 + hz(120))
        val spring = Motion.cardReturn
        assertEquals("then a whole frame has gone by", 100 + spring.value(-100.0, 1000.0, 1 / 120.0), driver.value, 1e-5)
    }

    /** The lift came after its frame's time and no move with it: the frame before showed the place already. */
    @Test fun `a spring that goes on from a finger's last move holds no frame still`() {
        val driver = SpringDriver(Motion.cardReturn, value = 100.0)
        val moved = stage.time - 5_000_000
        driver.animate(0.0, stage, velocity = -1000.0, since = moved) { shown += it }
        stage.frameAt(stage.time - 2_000_000)
        assertEquals(100 + Motion.cardReturn.value(-100.0, -1000.0, 0.003), shown.single(), 1e-9)
    }

    @Test fun `a finger that stood still before it lifted gives no time away`() {
        val driver = SpringDriver(Motion.content)
        driver.animate(100.0, stage, since = stage.time - 50_000_000) { shown += it }
        stage.frame(3_000_000)
        assertEquals(Motion.content.value(100.0, 0.0, 0.003), driver.value, 1e-9)
    }

    @Test fun `a call between two frames begins there`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0)
        stage.frame(3_000_000)
        assertEquals(Motion.content.value(100.0, 0.0, 0.003), driver.value, 1e-9)
    }

    @Test fun `a turn keeps place and speed and costs no time`() {
        val driver = SpringDriver(Motion.zoom)
        driver.go(300.0)
        repeat(8) { stage.frame(hz(120)) }
        val place = driver.value
        val speed = driver.velocity
        assertTrue(speed > 500)
        stage.time += 5_000_000
        driver.go(0.0)
        assertEquals(place, driver.value, 0.0)
        assertEquals(speed, driver.velocity, 1e-9)
        stage.frame(hz(120) - 5_000_000)
        assertEquals(place + Motion.zoom.value(-place, speed, 1 / 120.0), driver.value, 1e-5)
        assertEquals("the first motion never ended", 0, ended)
    }

    @Test fun `a turn after a stall does not leap`() {
        val driver = SpringDriver(Motion.zoom)
        driver.go(300.0)
        repeat(4) { stage.frame(hz(120)) }
        val place = driver.value
        val speed = driver.velocity
        stage.time += 200_000_000
        driver.go(0.0)
        stage.frame(4_000_000)
        assertEquals(place + Motion.zoom.value(-place, speed, 0.004), driver.value, 1e-9)
    }

    @Test fun `a finger takes over where the motion is`() {
        val driver = SpringDriver(Motion.searchSheet, restDistance = 0.001)
        driver.go(1.0)
        repeat(6) { stage.frame(hz(120)) }
        val place = driver.stop()
        assertEquals(shown.last(), place, 0.0)
        assertEquals(listOf(place, place, 0.0), listOf(driver.value, driver.target, driver.velocity))
        assertEquals(0, ended)
        stage.frame(hz(120))
        assertEquals("the frame that was asked for shows nothing", 6, shown.size)
        assertFalse(stage.asksForFrames)
        driver.jump(0.7)
        driver.go(0.0, velocity = -4.0)
        stage.frame(hz(120))
        assertEquals(0.7 + Motion.searchSheet.value(-0.7, -4.0, 1 / 120.0), driver.value, 1e-6)
    }

    /** Shows the whole motion: work in the same turn, or a stall later, takes nothing from it. */
    @Test fun `from its first frame`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0, fromFirstFrame = true)
        stage.frame(90_000_000)
        assertEquals(listOf(0.0), shown)
        stage.frame(hz(60))
        stage.frame(300_000_000)
        assertEquals(Motion.content.value(100.0, 0.0, 1 / 60.0 + 1 / 30.0), driver.value, 1e-5)
    }

    @Test fun `held, and let go later`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0, held = true)
        repeat(3) { stage.frame(hz(120)) }
        assertEquals(listOf(0.0, 0.0, 0.0), shown)
        assertEquals(0.0, driver.velocity, 0.0)
        assertTrue(driver.isHeld)
        driver.release(after = 20_000_000)
        assertFalse(driver.isHeld)
        stage.frame(10_000_000)
        assertEquals(0.0, driver.value, 0.0)
        stage.frame(20_000_000)
        assertEquals(Motion.content.value(100.0, 0.0, 0.01), driver.value, 1e-9)
        driver.release()
        stage.frame(10_000_000)
        assertEquals("one that moves is not let go again", Motion.content.value(100.0, 0.0, 0.02), driver.value, 1e-9)
    }

    @Test fun `shifted with its frame`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0)
        repeat(5) { stage.frame(hz(120)) }
        val place = driver.value
        val speed = driver.velocity
        driver.shift(place + 40)
        assertEquals(listOf(place + 40, 140.0, speed), listOf(driver.value, driver.target, driver.velocity))
        while (driver.isRunning) stage.frame(hz(120))
        assertEquals(140.0, driver.value, 0.0)
        driver.shift(10.0)
        assertEquals(listOf(10.0, 10.0), listOf(driver.value, driver.target))
    }

    // --- The end ---

    @Test fun testCompleteEndsARunningSpringAtItsTarget() {
        val driver = SpringDriver(Spring(0.5.seconds), restDistance = 0.5)
        driver.go(300.0)
        assertTrue(driver.isRunning)
        stage.frame(50_000_000)
        assertTrue(shown.last() > 0 && shown.last() < 300)
        driver.complete()
        assertFalse(driver.isRunning)
        assertEquals(300.0, shown.last(), 0.0)
        assertEquals(1, ended)
        driver.complete()
        assertEquals("nothing more once at rest", 1, ended)
    }

    @Test fun `it asks for frames while it moves and not at rest`() {
        val driver = SpringDriver(Motion.tabSwitch, restDistance = 0.5)
        assertFalse(stage.asksForFrames)
        driver.go(400.0)
        while (driver.isRunning) {
            assertTrue(stage.asksForFrames)
            assertEquals(1, stage.running)
            stage.frame(hz(120))
        }
        assertFalse(stage.asksForFrames)
        assertEquals(0, stage.running)
        assertEquals(listOf(400.0, 0.0), listOf(driver.value, driver.velocity))
    }

    /** AP-033. */
    @Test fun `a stage that goes away ends it on its target`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0)
        repeat(3) { stage.frame(hz(120)) }
        stage.isShown = false
        stage.frame(hz(120))
        assertEquals(listOf(100.0, 100.0), listOf(shown.last(), driver.value))
        assertEquals(1, ended)
        assertEquals(0, stage.running)
        assertFalse(stage.asksForFrames)
        driver.go(0.0)
        assertEquals("and none begins there", listOf(0.0, 0.0), listOf(shown.last(), driver.value))
        assertEquals(2, ended)
        assertFalse(stage.asksForFrames)
    }

    @Test fun `close to its target is not at rest yet`() {
        val flicked = SpringDriver(Motion.content, restDistance = 0.5)
        flicked.go(0.4, velocity = 1500.0)
        stage.frame(1_000)
        assertTrue("a flick, in a frame that is all but none", flicked.isRunning)
        flicked.stop()
        val still = SpringDriver(Motion.content, restDistance = 0.5)
        still.go(0.4)
        stage.frame(0)
        assertEquals("its first moment is seen", 0.0, shown.last(), 0.0)
        assertTrue(still.isRunning)
        stage.frame(hz(120))
        assertEquals(listOf(0.4, false), listOf(still.value, still.isRunning))
    }

    @Test fun `nowhere to go`() {
        val driver = SpringDriver(Motion.content, value = 5.0)
        driver.go(5.0)
        assertEquals(listOf(5.0), shown)
        assertEquals(1, ended)
        assertFalse(driver.isRunning)
    }

    @Test fun `the end may begin the next one`() {
        val driver = SpringDriver(Motion.quick, restDistance = 0.5)
        driver.animate(100.0, stage, completion = { driver.go(0.0) }) { shown += it }
        while (driver.isRunning) stage.frame(hz(120))
        assertEquals(1, ended)
        assertEquals(listOf(0.0, 0), listOf(driver.value, stage.running))
        assertTrue(100.0 in shown)
    }

    @Test fun `on another stage the first is left`() {
        val other = TestStage()
        val driver = SpringDriver(Motion.content)
        driver.go(100.0)
        driver.animate(50.0, other) { }
        assertEquals(listOf(0, 1), listOf(stage.running, other.running))
        assertEquals(listOf(false, true), listOf(stage.asksForFrames, other.asksForFrames))
        other.frame(hz(120))
        assertTrue(driver.value > 0)
    }

    /** The clock of the tests, and `Choreographer`: too late to take back what this frame calls. */
    @Test fun `a frame calls what one of its own callbacks cancels`() {
        var called = 0
        val second = android.view.Choreographer.FrameCallback { called++ }
        stage.request { stage.cancel(second) }
        stage.request(second)
        stage.frame(hz(120))
        assertEquals(1, called)
        assertFalse(stage.asksForFrames)
    }

    /** One driver's frame stops another whose own frame is due in the same breath, and begins it again. */
    @Test fun `a motion begun again in a frame is shown once a frame`() {
        for (held in listOf(false, true)) {
            val stage = TestStage()
            val second = SpringDriver(Motion.toolbarHide)
            var shows = 0
            fun begin() = second.animate(if (second.target == 300.0) 0.0 else 300.0, stage, held = held) { shows++ }
            val first = SpringDriver(Motion.surfaceArrive)
            var frame = 0
            first.animate(300.0, stage) { if (frame in 3..5) { second.stop(); begin() } }
            begin()
            repeat(12) {
                shows = 0
                frame++
                stage.frame(hz(120))
                assertEquals("frame $frame, held $held", 1, shows)
            }
        }
    }

    @Test fun `a motion stopped in a frame shows nothing more`() {
        val second = SpringDriver(Motion.content)
        val first = SpringDriver(Motion.content)
        first.animate(300.0, stage) { second.stop() }
        second.go(300.0)
        repeat(3) { stage.frame(hz(120)) }
        assertEquals(emptyList<Double>(), shown)
        assertEquals(1, stage.running)
    }

    @Test fun `turned while it waits for its release, it begins at once`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0, held = true)
        stage.frame(hz(120))
        driver.release(after = 200_000_000)
        stage.frame(20_000_000)
        driver.go(-100.0)
        stage.frame(10_000_000)
        assertEquals(Motion.content.value(-100.0, 0.0, 0.01), driver.value, 1e-9)
    }

    // --- Numbers that are none ---

    /** A speed over no way at all, a target from a layout that is not there yet. With a limit, for once it never came back. */
    @Test(timeout = 10_000) fun `a number without an end gets into no motion`() {
        for (spring in listOf(Motion.content, Motion.zoom)) for (odd in listOf(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN)) {
            shown.clear()
            ended = 0
            val driver = SpringDriver(spring, value = 5.0)
            driver.go(odd)
            assertEquals("to $odd: it stays", listOf(5.0, 5.0), listOf(driver.value, driver.target))
            if (!odd.isNaN()) {
                driver.go(100.0, velocity = odd)
                assertEquals("at $odd: it is there", listOf(100.0, 100.0), listOf(driver.value, driver.target))
                assertEquals(listOf(5.0, 100.0), shown)
                assertEquals("each was told", 2, ended)
            }
            assertFalse(driver.isRunning)
            driver.jump(odd)
            driver.shift(odd)
            assertTrue("$odd by hand", driver.value.isFinite() && driver.target.isFinite())
            assertEquals("and as its first value", 0.0, SpringDriver(spring, value = odd).value, 0.0)
        }
    }

    @Test(timeout = 10_000) fun `a motion under way stays where it is when its new target is none`() {
        val driver = SpringDriver(Motion.content)
        driver.go(100.0)
        repeat(5) { stage.frame(hz(120)) }
        val place = driver.value
        driver.go(Double.NaN)
        assertEquals(listOf(place, place), listOf(driver.value, driver.target))
        assertEquals(1, ended)
        assertFalse(driver.isRunning)
    }

    /** Numbers so large that the sums overflow. */
    @Test(timeout = 10_000) fun `every motion ends`() {
        for (spring in listOf(Motion.content, Motion.zoom, Spring(0.3.seconds, bounce = -0.3))) {
            assertTrue("$spring", spring.settling(Double.MAX_VALUE, -Double.MAX_VALUE) <= 60_000_000_000)
            shown.clear()
            val driver = SpringDriver(spring)
            driver.go(Double.MAX_VALUE, velocity = -Double.MAX_VALUE)
            repeat(20) { stage.frame(4_000_000_000) }
            assertFalse(driver.isRunning)
            assertTrue(shown.all(Double::isFinite) && driver.value == Double.MAX_VALUE)
        }
    }

    // --- Less movement ---

    @Test fun `a move is at its end at once`() {
        stage.reducesMotion = true
        val driver = SpringDriver(Motion.zoom)
        driver.go(100.0, velocity = 3000.0)
        assertEquals(listOf(100.0), shown)
        assertEquals(1, ended)
        assertEquals(listOf(100.0, 100.0), listOf(driver.value, driver.target))
        assertFalse(driver.isRunning || stage.asksForFrames)
    }

    /** The person changes it with the app open: the next motion goes by it, both ways. */
    @Test fun `it is asked at each start`() {
        val driver = SpringDriver(Motion.zoom)
        driver.go(100.0)
        stage.frame(hz(120))
        stage.reducesMotion = true
        stage.frame(hz(120))
        assertTrue("what runs, runs on, as on the iPhone", driver.isRunning)
        driver.go(0.0)
        assertEquals(0.0, driver.value, 0.0)
        stage.reducesMotion = false
        driver.go(100.0)
        assertTrue(driver.isRunning)
    }

    @Test fun `a fade is a fade all the same`() {
        stage.reducesMotion = true
        val fade = CurveDriver()
        fade.run(0.2.seconds, Curve.Linear, stage, completion = { ended++ }) { shown += it }
        repeat(10) { stage.frame(20_000_000) }
        assertEquals((1..10).map { it / 10.0 }, shown.map { Math.round(it * 1e9) / 1e9 })
        assertEquals(1, ended)
        assertFalse(fade.isRunning || stage.asksForFrames)
        assertEquals(0, stage.running)
    }

    @Test fun `a fade is stopped, ended, begun again and left alone`() {
        val fade = CurveDriver()
        fun run() = fade.run(Motion.crossfade.duration, Motion.crossfade.curve, stage, completion = { ended++ }) { shown += it }
        run()
        stage.frame(50_000_000)
        assertEquals(Curve.EaseInOut.at(0.25), shown.last(), 1e-9)
        run()
        stage.frame(20_000_000)
        assertEquals(Curve.EaseInOut.at(0.1), shown.last(), 1e-9)
        fade.stop()
        assertEquals(listOf(0, 0), listOf(ended, stage.running))
        run()
        fade.complete()
        assertEquals(listOf(1.0, 1.0), listOf(shown.last(), ended.toDouble()))
        fade.complete()
        assertEquals(1, ended)
        run()
        stage.isShown = false
        stage.frame(hz(60))
        assertEquals(listOf(1.0, 2.0), listOf(shown.last(), ended.toDouble()))
        run()
        assertEquals(3, ended)
        assertEquals(0, stage.running)
    }

    // --- The cost ---

    /** The virtual machine's own count of what this thread has made. Read by name: Android's library, which the tests are compiled with, has no such class. */
    private val allocated: () -> Long = run {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val count = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val own = arrayOf<Any>(Thread.currentThread().id)
        fun(): Long = count.invoke(bean, *own) as Long
    }

    @Test fun `a frame makes no object`() {
        var place = 0.0
        val show = OnFrame { place = it }
        val spring = SpringDriver(Motion.zoom)
        val turned = SpringDriver(Motion.zoom)
        val fade = CurveDriver()
        val fadeStage = TestStage()
        val turnedStage = TestStage()
        fun frames(count: Int) {
            spring.animate(300.0, stage, held = true, onFrame = show)
            turned.animate(300.0, turnedStage, onFrame = show)
            fade.run(1000.seconds, Curve.EaseInOut, fadeStage, onFrame = show)
            spring.release()
            repeat(count) {
                // No time goes by for the springs, so they never end.
                stage.frame(if (it < 20) hz(120) else 0)
                turnedStage.frame(if (it < 20) hz(120) else 0)
                fadeStage.frame(hz(120))
            }
            check(spring.isRunning && turned.isRunning && fade.isRunning)
            spring.jump(0.0)
            turned.jump(0.0)
            fade.stop()
        }
        // Classes are loaded, and little more: later the machine sees that an object is not needed and makes none, which a phone may not.
        frames(100)
        fun cost(count: Int): Long {
            val before = allocated()
            frames(count)
            return allocated() - before
        }
        cost(10)
        val few = cost(100)
        val many = cost(2_100)
        assertTrue("2,000 frames made ${many - few} bytes", many - few < 8_000)
        assertTrue(place != 0.0)
    }
}

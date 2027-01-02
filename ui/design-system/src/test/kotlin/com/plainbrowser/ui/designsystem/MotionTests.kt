package com.plainbrowser.ui.designsystem

import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Motion] against the pinned Swift, and the iPhone's `MotionKindsTests`. */
class MotionTests {
    /** The iPhone's names for what stands here under one: a spring for each of its two libraries, and an `Animation` for a duration. */
    private fun short(name: String) = name.replace("SpringFlicked", "Flicked").removeSuffix("Spring").removeSuffix("Animation")

    /** iOS moves these itself, so the iPhone app has no name for them. */
    private val ofTheSystem get() = setOf("sheetSwell", "sheetSwellReturn")

    /** The iPhone app writes these where it uses them. */
    private val withoutAName get() = setOf("pullTurn")

    /** What [Motion] holds, by name. The compiler hangs a hash on the name of a getter that gives a `Duration`. */
    private val ours: Map<String, Any> = Motion::class.java.declaredFields
        .filter { it.name != "INSTANCE" }.associate { field ->
            field.isAccessible = true
            val value = field.get(null)
            field.name to if (value is Long) (value.durationOf()) else value
        } - ofTheSystem - withoutAName - setOf("sidebarStill", "sidebarFlicked", "sidePaneStill", "sidePaneFlicked") + mapOf(
        "sidebarSettle" to Motion.sidebarSettle(flicked = false), "sidebarSettleFlicked" to Motion.sidebarSettle(flicked = true),
        "sidePaneSettle" to Motion.sidePaneSettle(flicked = false), "sidePaneSettleFlicked" to Motion.sidePaneSettle(flicked = true),
    )

    /** A `Duration` in a field is its own number: twice the nanoseconds, for lengths under 146 years. */
    private fun Long.durationOf(): Duration = (this shr 1).nanoseconds

    @Test fun `every name of the iPhone is here with its number`() {
        val theirs = MotionFile.tokens
        assertTrue("only ${theirs.size} were read", theirs.size > 80)
        assertEquals(theirs.keys.map(::short).toSortedSet() - "sidebarTrack", ours.keys.toSortedSet())
        for ((name, token) in theirs) {
            val length = token.numbers["ns"]?.toLong()?.nanoseconds
            when (val own = ours[short(name)]) {
                null -> assertEquals("sidebarTrack", name)
                is Spring -> assertEquals(name, Spring(token.numbers.getValue("spring_ns").toLong().nanoseconds, token.numbers.getValue("bounce")), own)
                is Fade -> assertEquals(name, Fade(length!!, token.curve!!), own)
                is Curve -> assertEquals(name, token.curve, own)
                is Duration -> assertEquals(name, 0.0, (own - length!!).inWholeNanoseconds.toDouble(), if (name == "optionTurnFelt") 2.0 else 0.0)
                else -> assertEquals(name, token.numbers["value"], own)
            }
        }
    }

    /** The iPhone hangs a delay on two of its animations; here the caller waits for it. */
    @Test fun `delays stand under their own names`() {
        val delays = MotionFile.tokens.mapNotNull { (name, token) -> token.numbers["delay_ns"]?.let { short(name) + "Delay" to it.toLong().nanoseconds } }.toMap()
        assertEquals(mapOf("galleryChromeArriveDelay" to Motion.galleryChromeArriveDelay, "galleryBackdropLeaveDelay" to Motion.galleryBackdropLeaveDelay), delays)
    }

    // --- MotionKindsTests ---

    @Test fun testOnlyEarnedMotionBounces() {
        for (spring in listOf(Motion.content, Motion.surfaceArrive, Motion.surfaceLeave)) assertEquals(0.0, spring.bounce, 0.0)
        assertTrue(Motion.celebrate.bounce > 0 && Motion.celebrate.bounce <= 0.2)
    }

    @Test fun testSurfacesLeaveFasterThanTheyArrive() = assertTrue(Motion.surfaceLeave.duration < Motion.surfaceArrive.duration)

    @Test fun testZoomIsTheGalleryZoom() {
        assertEquals(Motion.galleryZoom, Motion.zoom)
        assertEquals(Motion.cardReturn, Motion.zoomReturn)
    }

    @Test fun testReleaseVelocity() {
        val spring = Motion.backToOpener
        assertEquals(2.0, spring.releaseVelocity(speed = 600.0, distance = 300.0), 0.001)
        assertEquals(-2.0, spring.releaseVelocity(speed = -600.0, distance = 300.0), 0.001)
        assertEquals(0.0, spring.releaseVelocity(speed = 600.0, distance = 0.0), 0.0)
        val limit = 2 * Math.PI / 0.3
        assertEquals(limit, spring.releaseVelocity(speed = 9000.0, distance = 20.0), 0.001)
        assertEquals(-limit, spring.releaseVelocity(speed = -9000.0, distance = 20.0), 0.001)
        for (none in listOf(0.0, -20.0, Double.NaN)) assertEquals("over $none", 0.0, spring.releaseVelocity(speed = 9000.0, distance = none), 0.0)
        assertEquals(0.0, spring.releaseVelocity(speed = Double.NaN, distance = 20.0), 0.0)
        assertEquals(limit, spring.releaseVelocity(speed = Double.POSITIVE_INFINITY, distance = 20.0), 0.001)
        assertEquals(0.0, spring.releaseVelocity(speed = Double.POSITIVE_INFINITY, distance = Double.POSITIVE_INFINITY), 0.0)
    }

    @Test fun testDurationsStayInRange() {
        for (spring in listOf(Motion.content, Motion.surfaceArrive, Motion.surfaceLeave, Motion.zoom, Motion.celebrate)) assertTrue(spring.duration in 0.15.seconds..0.5.seconds)
    }

    @Test fun testSelectionWordsWaitForThePill() {
        assertEquals(Motion.content, Motion.selection)
        assertTrue(Motion.selectionLabelInDelay >= Motion.selection.duration / 2)
        assertTrue(Motion.selectionLabelInDelay + Motion.selectionLabelIn <= Motion.selection.duration + 0.001.seconds)
        assertTrue(Motion.selectionLabelOut < Motion.selectionLabelInDelay)
    }

    @Test fun testModeChangeIsOneCrossfade() {
        assertEquals(Fade(Motion.modeChangeDuration, Curve.EaseInOut), Motion.modeChange)
        assertTrue(Motion.modeChangeDuration in Motion.appearanceCrossfadeDuration..Motion.surfaceArrive.duration)
    }

    @Test fun testPressAndPulseAreSmall() {
        assertTrue(Motion.pressScale >= 0.95 && Motion.pressScale < 1)
        assertTrue(Motion.pulseScale in 1.0..1.05)
    }

    @Test fun testCloseScaleDoesNotReadAsAZoom() = assertTrue(Motion.closeScale > 0.85 && Motion.closeScale < 1)

    @Test fun testTypingDotsWaveThenRest() {
        assertTrue(Motion.typingDotStagger * 2 + Motion.typingDotActive < Motion.typingDotPeriod)
        assertTrue(Motion.typingDotPeriod >= 1.seconds)
        assertTrue(Motion.typingDotLift <= 4)
        assertTrue(Motion.typingDotStill >= Motion.typingDotRest && Motion.typingDotStill < 1)
    }

    @Test fun testTheTimeASpringReachesAShare() {
        val spring = Motion.content
        assertEquals(Duration.ZERO, spring.timeToReach(-0.2))
        assertEquals(spring.settling(1.0, 0.0).nanoseconds, spring.timeToReach(1.4))
        var last = Duration.ZERO
        for (share in listOf(0.1, 0.5, 0.9, 0.99)) {
            val time = spring.timeToReach(share)
            assertEquals("at $share", share, spring.value(1.0, 0.0, time.inWholeNanoseconds / 1e9), 0.001)
            assertTrue("at $share", time > last)
            last = time
        }
        assertTrue(spring.timeToReach(0.9) < spring.duration)
    }

    /** Core Animation's curve: ends, a point of its table, symmetry, and no way back. */
    @Test fun `curves ease as Core Animation's do`() {
        for (curve in listOf(Curve.Linear, Curve.EaseIn, Curve.EaseOut, Curve.EaseInOut, Motion.fieldBorderCurve)) {
            assertEquals(listOf(0.0, 0.0, 1.0, 1.0), listOf(-1.0, 0.0, 1.0, 2.0).map(curve::at))
            var last = 0.0
            for (step in 1..100) curve.at(step / 100.0).let { assertTrue("$curve at $step", it >= last); last = it }
        }
        assertEquals(0.3, Curve.Linear.at(0.3), 1e-9)
        assertEquals(0.5, Curve.EaseInOut.at(0.5), 1e-9)
        assertEquals(0.129162, Curve.EaseInOut.at(0.25), 1e-5)
        assertEquals(0.378138, Curve.EaseOut.at(0.25), 1e-5)
        assertEquals(1 - Curve.EaseOut.at(0.75), Curve.EaseIn.at(0.25), 1e-9)
        // All but flat in the middle, where its slope says nothing: 4u^3 past it in time is u past it on the curve.
        assertEquals(0.504386, Curve(1.0, 0.0, 0.0, 1.0).at(0.5000001), 1e-5)
    }
}

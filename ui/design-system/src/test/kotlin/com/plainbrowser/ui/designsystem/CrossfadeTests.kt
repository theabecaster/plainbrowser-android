package com.plainbrowser.ui.designsystem

import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order of a crossfade and its shares, without a view. How it looks is in `MotionOnThePhoneTest`. */
class CrossfadeTests {
    private val stage = TestStage(reducesMotion = true)
    private val afterThisTurn = mutableListOf<() -> Unit>()
    private val moment = MomentHold({ stage.time }) { afterThisTurn += it }
    private val fades = Crossfades(moment) { _, _, _ -> stage }

    /** A host that shows one colour, as a number, and the old looks over it. */
    private inner class Host(var color: Double) {
        val over = mutableListOf<Over>()
        var pictures = 0
        var ended = 0

        inner class Over(val color: Double) : OldLook {
            var share = Double.NaN
            override fun show(share: Double) { this.share = share }
            override fun remove() { over -= this }
        }

        val seen: Double get() = over.fold(color) { below, old -> old.color * old.share + below * (1 - old.share) }

        fun to(new: Double, changes: () -> Unit = {}) = fades.run(this, Motion.crossfadeDuration, stage.clock, {
            pictures++
            Over(seen).takeIf { stage.isShown }?.also { over += it }
        }, { ended++ }) {
            color = new
            changes()
        }
    }

    @Test fun `each look has its share at each time`() {
        val host = Host(0.0)
        host.to(1.0)
        assertEquals("nothing jumps", 0.0, host.seen, 0.0)
        for (quarter in 1..3) {
            stage.frame(50_000_000)
            assertEquals("quarter $quarter", Curve.EaseInOut.at(quarter / 4.0), host.seen, 1e-9)
        }
        assertEquals(0, host.ended)
        stage.frame(50_000_000)
        assertEquals(listOf(1.0, 0.0, 1.0), listOf(host.seen, host.over.size.toDouble(), host.ended.toDouble()))
        assertFalse(stage.asksForFrames)
    }

    @Test fun `one that starts during another goes on from what is seen`() {
        val host = Host(0.0)
        host.to(1.0)
        stage.frame(100_000_000)
        val seen = host.seen
        assertEquals(0.5, seen, 1e-9)
        host.to(3.0)
        assertEquals(seen, host.seen, 1e-9)
        assertEquals("the first is over", listOf(1, 1), listOf(host.ended, host.over.size))
        stage.frame(100_000_000)
        assertEquals((seen + 3) / 2, host.seen, 1e-9)
        stage.frame(100_000_000)
        assertEquals(listOf(3.0, 2.0, 0.0), listOf(host.seen, host.ended.toDouble(), host.over.size.toDouble()))
    }

    @Test fun `what cannot be seen changes at once`() {
        stage.isShown = false
        val host = Host(0.0)
        host.to(1.0)
        assertEquals(listOf(1.0, 1.0, 0.0), listOf(host.seen, host.ended.toDouble(), host.over.size.toDouble()))
        assertFalse(stage.asksForFrames)
    }

    // --- The private shield leaves ---

    private fun turnEnds() { afterThisTurn.toList().also { afterThisTurn.clear() }.forEach { it() } }

    @Test fun `no picture is taken while the shield leaves`() {
        val host = Host(0.0)
        fades.hold(0.5.seconds)
        host.to(1.0)
        assertEquals(listOf(1.0, 1.0), listOf(host.seen, host.ended.toDouble()))
        assertEquals("pictures", 0, host.pictures)
        // Counted from the end of the turn, however long that took.
        stage.time += 3_000_000_000
        host.to(2.0)
        turnEnds()
        stage.time += 499_000_000
        host.to(3.0)
        assertEquals("pictures", 0, host.pictures)
        assertEquals(listOf(3.0, 3.0), listOf(host.seen, host.ended.toDouble()))
        stage.time += 1_000_000
        assertFalse(fades.isHeld)
        host.to(4.0)
        assertEquals("pictures", 1, host.pictures)
        assertEquals(3.0, host.seen, 0.0)
    }

    @Test fun `it ends the fades of every host`() {
        val hosts = listOf(Host(0.0), Host(0.0))
        for (host in hosts) host.to(1.0)
        stage.frame(50_000_000)
        fades.hold(0.5.seconds)
        for (host in hosts) assertEquals(listOf(1.0, 1.0, 0.0), listOf(host.seen, host.ended.toDouble(), host.over.size.toDouble()))
    }

    @Test fun `it begins inside the changes`() {
        val host = Host(0.0)
        host.to(1.0) { fades.hold(0.5.seconds) }
        assertEquals(listOf(1.0, 1.0, 0.0), listOf(host.seen, host.ended.toDouble(), host.over.size.toDouble()))
    }

    @Test fun `a second hold makes it longer and never shorter`() {
        moment.start(0.5.seconds)
        moment.start(0.1.seconds)
        turnEnds()
        stage.time += 400_000_000
        assertTrue(moment.isOn)
        moment.start(0.5.seconds)
        turnEnds()
        stage.time += 400_000_000
        assertTrue(moment.isOn)
        stage.time += 100_000_000
        assertFalse(moment.isOn)
    }

    // --- What the picture is taken of ---

    @Test fun `the nearest opaque one, itself first`() {
        fun ground(opaque: Set<Int>) = nearestGround(3, { (it - 1).takeIf { next -> next > 0 } }) { it in opaque }
        assertEquals(3, ground(setOf(1, 3)))
        assertEquals(2, ground(setOf(1, 2)))
        assertNull(ground(emptySet()))
    }

    @Test fun `towards the end is to the left where one reads from the right`() {
        // A part of 100 in a line of 1000 begins at one edge and goes to the other.
        assertEquals("from the left", 900.0, 0 + towardsEnd(900.0, isFromTheRight = false), 0.0)
        assertEquals("from the right", 0.0, 900 + towardsEnd(900.0, isFromTheRight = true), 0.0)
    }
}

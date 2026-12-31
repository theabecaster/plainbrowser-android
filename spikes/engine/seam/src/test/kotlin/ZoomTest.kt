package com.plainbrowser.spike.engine

import kotlin.math.abs
import kotlin.math.exp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ZoomTest {
    private val pane = PanePlace(0f, 0f, 1000f, 2000f, 0f)
    private val card = PanePlace(40f, 600f, 250f, 350f, 20f)

    @Test fun `at its ends the page has the pane, and the card with its cut and its corners`() {
        assertEquals(Transform(0f, 0f, 1f, 2000f, 0f), pane.toward(card, 0f).of(1000f, 2000f))
        // A quarter of the size: 350 pixels of card are 1400 of the page, and 20 pixels of corner are 80.
        assertEquals(Transform(40f, 600f, 0.25f, 1400f, 80f), pane.toward(card, 1f).of(1000f, 2000f))
    }

    @Test fun `half way it is half way, as seen on the screen`() {
        assertEquals(PanePlace(20f, 300f, 625f, 1175f, 10f), pane.toward(card, 0.5f))
        assertEquals(16f, pane.toward(card, 0.5f).of(1000f, 2000f).radius, 0.001f)
    }

    @Test fun `past the pane it keeps the view's rows and has no corners`() {
        val over = pane.toward(card, -0.01f).of(1000f, 2000f)
        assertEquals(0f, over.radius, 0f)
        assertTrue(over.scale > 1)
        assertTrue(over.height <= 2000f)
    }

    @Test fun `the spring starts at rest, passes its end a little and comes back`() {
        val spring = ZoomSpring(0.3f, 0.1f)
        assertEquals(0f, spring.at(0f), 0f)
        assertTrue(spring.at(0.004f) < 0.01f)
        val all = (0..200).map { spring.at(it / 200f) }
        // Damping 0.9: past the end by exp(-pi * 0.9 / sqrt(1 - 0.81)), 0.15 %.
        assertEquals(1 + exp(-Math.PI.toFloat() * 0.9f / 0.43589f), all.max(), 0.0002f)
        assertEquals(1f, all.last(), 0.0001f)
    }

    @Test fun `without a bounce it never passes its end`() {
        val spring = ZoomSpring(0.3f, 0f)
        assertTrue((0..100).all { spring.at(it / 100f) <= 1f })
        assertEquals(1 - (1 + 2 * Math.PI.toFloat()) * exp(-2 * Math.PI.toFloat()), spring.at(0.3f), 0.0001f)
    }

    @Test fun `it is over only when nothing on its way moves by half a pixel any more`() {
        for (bounce in listOf(0f, 0.1f, 0.4f)) {
            val spring = ZoomSpring(0.3f, bounce)
            val over = (0..2000).first { spring.isOver(it / 1000f, 1344f) }
            assertTrue((over..over + 1000).all { abs(spring.at(it / 1000f) - 1) * 1344 < 0.5f })
            assertFalse(spring.isOver(0.1f, 1344f))
            assertTrue(over in 200..700, "$over")
        }
    }
}

/** What the app hands to a view must be a number in every frame, whatever the sizes are: Android ends the app for one that is none (probe 3, run 1). */
class ZoomSizesTest {
    private fun check(it: Transform) = listOf(it.left, it.top, it.scale, it.height, it.radius).forEach { n -> assertTrue(n.isFinite(), "$it") }

    @Test fun `a view that has no size yet`() {
        val none = PanePlace(0f, 0f, 0f, 0f, 0f)
        val card = PanePlace(36f, 0f, 0f, 0f, 22.5f)
        for ((width, height) in listOf(0f to 0f, 0f to 2042f, 1008f to 0f)) for (part in listOf(0f, 0.3f, 1f)) check(none.toward(card, part).of(width, height))
    }

    @Test fun `a card of no size shows nothing`() {
        val pane = PanePlace(0f, 0f, 1008f, 2042f, 0f)
        for (card in listOf(PanePlace(36f, 700f, 0f, 0f, 22.5f), PanePlace(36f, 700f, 0f, 300f, 0f))) {
            check(pane.toward(card, 1f).of(1008f, 2042f))
            assertEquals(0f, card.of(1008f, 2042f).height, 0f)
        }
    }

    @Test fun `before the layout there is no plan, so nothing is moved`() {
        for ((width, height) in listOf(0 to 0, 0 to 2042, 1008 to 0)) assertEquals(null, MovePlan.of(width, height, 2.25f))
    }

    /** The same calls as the app's, from its first frame to its last, 120 a second. */
    @Test fun `every frame of every way is a place that a view can take, and the way ends at its end`() {
        val plan = MovePlan.of(1008, 2042, 2.25f)!!
        for (kind in listOf("zoom", "move", "corners")) for (isBack in listOf(false, true)) for (seconds in listOf(0.3f, 1.2f)) {
            val frames = generateSequence(0) { it + 1 }.map { plan.at(kind, isBack, it / 120f, seconds) }
            val way = frames.takeWhile { !it.isOver }.toList()
            assertTrue(way.size in 30..300, "$kind: ${way.size} frames")
            val end = frames.first { it.isOver }.shown
            for (shown in way.map { it.shown } + end) {
                val view = plan.of(shown)
                check(view)
                assertTrue(view.scale > 0.3f && view.height > 0 && view.height <= 2042f, "$kind: $view")
            }
            assertEquals(plan.at(kind, !isBack, 0f).shown, end)
            assertEquals(isBack, end == plan.whole)
        }
    }
}

package com.plainbrowser.ui.designsystem

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The popover's paper: 360 wide and 400 high in all, at a density of 1. The corner of the card is 26. */
class PopoverShapeTests {
    private fun bends(tip: Double, isAbove: Boolean = false) = PopoverShape.bends(360.0, 400.0, tip, isAbove, density = 1.0)

    @Test fun itsArrowPointsAtTheButton() {
        val shape = bends(180.0)
        assertEquals("four corners, two shoulders and the tip", 7, shape.size)
        assertEquals(listOf(180.0 to 0.0), shape.filter { it.y == 0.0 }.map { it.x to it.y })
        assertEquals("the arrow's foot", listOf(165.0, 195.0), shape.filter { it.y == 13.0 && it.x in 100.0..300.0 }.map { it.x })
        assertEquals("the card's head and foot", setOf(13.0, 400.0), shape.filter { it.x == 0.0 || it.x == 360.0 }.map { it.y }.toSet())
    }

    @Test fun overItsButtonItIsTheSameUpsideDown() {
        val under = bends(100.0)
        bends(100.0, isAbove = true).zip(under).forEach { (above, below) ->
            assertEquals(below.x, above.x, 1e-9)
            assertEquals(400 - below.y, above.y, 1e-9)
            assertEquals(400 - below.toY, above.toY, 1e-9)
        }
    }

    /** Each bend is as far from its corner on both sides, and at the card's own corners that is the radius. */
    @Test fun itsCornersAreRound() {
        for (bend in bends(180.0)) assertEquals(hypot(bend.fromX - bend.x, bend.fromY - bend.y), hypot(bend.toX - bend.x, bend.toY - bend.y), 1e-9)
        val last = bends(180.0).last()
        assertEquals(26.0, last.fromX - last.x, 1e-9)
        assertEquals(kotlin.math.sqrt(0.5), last.weight, 1e-9)
    }

    /** No bend begins before the one before it has ended: the shape would cross itself. */
    @Test fun nearACornerTheCornerGivesWay() {
        for (tip in listOf(0.0, 10.0, 18.0, 21.0, 24.0, 40.0, 60.0, 320.0, 340.0, 360.0)) {
            val shape = bends(tip)
            assertTrue("$tip: all of it is in its place", shape.all { it.x in 0.0..360.0 && it.y in 0.0..400.0 })
            for (at in shape.indices) {
                val bend = shape[at]
                val next = shape[(at + 1) % shape.size]
                val wayX = next.x - bend.x
                val wayY = next.y - bend.y
                val free = (next.fromX - bend.toX) * wayX + (next.fromY - bend.toY) * wayY
                assertTrue("$tip: bend $at runs into the next one by $free", free >= -1e-6)
            }
        }
    }
}

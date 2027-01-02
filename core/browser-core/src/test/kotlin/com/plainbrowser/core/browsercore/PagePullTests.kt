package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A page pulled past its top, and how far a flick carries. */
class PagePullTests {
    @Test fun itFollowsTheFingerMoreAndMoreSlowly() {
        val pull = PagePull(800.0)
        assertEquals(0.0, pull.way(500.0), "nothing has begun")
        pull.began(100.0)
        assertEquals(0.0, pull.way(100.0))
        assertEquals(0.55, pull.way(101.0), 0.01)
        // The threshold of 80 takes a finger 162 further.
        assertEquals(80.0, pull.way(100 + 161.6), 0.1)
        expect(pull.way(100_000.0) < 800)
    }

    /** Down 100 and up 150: the page is told of 50, once it is back in its place. */
    @Test fun turnedBackItScrollsOnWithoutAJump() {
        val pull = PagePull(800.0)
        pull.began(200.0)
        for (y in listOf(200.0, 300.0, 201.0)) assertEquals(200.0, pull.told(y))
        expect(pull.way(201.0) > 0)
        for (y in listOf(200.0, 199.0, 150.0)) {
            assertEquals(0.0, pull.way(y))
            assertEquals(y, pull.told(y))
        }
        // And down again: it is a pull from the same place on.
        pull.began(150.0)
        assertEquals(0.0, pull.way(200.0))
        expect(pull.way(210.0) > 0)
        pull.ended()
        assertEquals(0.0, pull.way(900.0))
        assertEquals(900.0, pull.told(900.0))
    }

    @Test fun caughtOnItsWayBackItStaysWhereItIs() {
        val pull = PagePull(800.0)
        for (way in listOf(1.0, 80.0, 700.0)) {
            pull.caught(500.0, way)
            assertEquals(way, pull.way(500.0), 1e-6)
            expect(pull.way(510.0) > way && pull.told(500.0) < 500)
        }
        pull.ended()
        for (nowhere in listOf(0.0, -3.0, 800.0, Double.NaN)) pull.caught(500.0, nowhere)
        assertEquals(0.0, pull.way(900.0))
    }

    /** The spline of `OverScroller` at 160 dpi, reckoned apart from this code. */
    @Test fun aFlickCarriesAsFarAsAndroidsOwn() {
        assertEquals(0.0, Coast.of(49.0))
        assertEquals(0.0, Coast.of(Double.NaN))
        for ((speed, way) in listOf(1000.0 to 194.3, 2000.0 to 647.4, 5000.0 to 3177.6)) {
            assertEquals(way, Coast.of(speed), 0.1, "$speed")
            assertEquals(-Coast.of(speed), Coast.of(-speed))
        }
        assertEquals(Coast.of(8000.0), Coast.of(20_000.0))
    }
}

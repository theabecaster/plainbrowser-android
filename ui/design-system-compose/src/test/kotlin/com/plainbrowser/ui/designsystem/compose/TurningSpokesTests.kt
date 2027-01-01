package com.plainbrowser.ui.designsystem.compose

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Test

/** As the iPhone's sign was measured, picture by picture. */
class TurningSpokesTests {
    /** From the spoke that leads, against the clock. */
    private fun trail(step: Int) = List(TurningSpokes.COUNT) { (100 * TurningSpokes.strength(Math.floorMod(step / 2 - it, TurningSpokes.COUNT), step)).roundToInt() }

    /** The strong spoke goes round with the clock, and its trail lies behind it. */
    @Test fun eachSpokeBehindTheStrongOneIsFainterAndFourRest() {
        for (spoke in 0 until TurningSpokes.COUNT) {
            assertEquals(listOf(100, 92, 75, 58, 42, 32, 32, 32), trail(2 * spoke))
            assertEquals(listOf(100, 83, 67, 50, 33, 32, 32, 32), trail(2 * spoke + 1))
        }
    }

    @Test fun aTurnTakesEightTenthsOfASecond() = assertEquals(800L, TurningSpokes.STEPS * TurningSpokes.STEP_MILLIS)
}

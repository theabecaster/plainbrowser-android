package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone's `ColorCycleTests`, and every eighth colour of its tables as its own Swift made them at the pin. */
class ColorCycleTests {
    private fun samples(stops: List<PlainColor>, lightness: ClosedFloatingPointRange<Double> = 0.0..1.0) =
        ColorCycle(stops, Look.Day, lightness).let { cycle -> (0 until 96 step 8).joinToString(" ") { "%06X".format(cycle.color((it + 0.5) / 96) and 0xFFFFFF) } }

    @Test fun `the tables are the iPhone's`() {
        assertEquals("33DBC7 21BCDD 1D9AF0 2973FF 4967FF 5C5AFF 6B4BFF 9967D1 CB719F FF6E5E D99B83 A4BEA5", samples(Palette.pullCycle))
        assertEquals("009B8C 0096B2 008CDF 2973FF 4967FF 5C5AFF 6B4BFF 9967D1 BD6492 DE4F42 B1765E 768E77", samples(Palette.pullCycle, 0.0..0.62))
        assertEquals("33DBC7 24BDDF 53B2FF 7BAAFF 89A6FF 95A2FF 9F9EFF C18EFD E588B7 FF7F6F D99B83 A4BEA5", samples(Palette.pullCycle, 0.74..1.0))
        assertEquals("ECECEC DADADA C8C8C8 B7B7B7 A6A6A6 979797 878787 797979 6A6A6A 898989 A9A9A9 CACACA", samples(Palette.privatePullCycle))
    }

    @Test fun `the colours run faster near the threshold`() {
        fun phase(fraction: Double) = ColorCycle.phase(fraction, turns = 2.0)
        assertTrue(phase(1.0) - phase(0.9) > (phase(0.2) - phase(0.1)) * 5)
        assertEquals(listOf(0.0, 2.0, 2.0, 0.0), listOf(phase(0.0), phase(1.0), phase(3.0), phase(-1.0)))
    }

    @Test fun `whole turns begin again`() {
        val cycle = ColorCycle(listOf(Palette.lagoon, Palette.coral), Look.Day, samples = 10)
        assertEquals(0xFF2973FF.toInt(), cycle.color(0.0))
        assertEquals(cycle.color(0.0), cycle.color(1.0))
        assertEquals(cycle.color(0.55), cycle.color(3.55))
        assertEquals(0xFFFF6E5E.toInt(), cycle.color(0.5))
    }
}

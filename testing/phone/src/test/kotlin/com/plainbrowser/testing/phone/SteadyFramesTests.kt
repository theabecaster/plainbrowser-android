package com.plainbrowser.testing.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyFramesTests {
    /** @return at which frame it was steady, counted from 0, or null */
    private fun steadyAt(waits: List<Long>): Int? {
        val frames = SteadyFrames()
        var time = 0L
        frames.add(time)
        waits.forEachIndexed { at, wait -> time += wait; if (frames.add(time)) return at + 1 }
        return null
    }

    private val at60 = 16_666_667L

    @Test fun aSteadyDisplayIsSteadyAfterTheRun() {
        for (beat in listOf(at60, at60 / 2)) assertEquals(SteadyFrames.RUN, steadyAt(List(200) { beat }))
    }

    @Test fun oneLateFrameBeginsTheRunAnew() = assertEquals(40 + SteadyFrames.RUN, steadyAt(List(200) { if (it == 39) 2 * at60 else at60 }))

    @Test fun aDisplayThatKeepsLosingFramesNeverIs() = assertEquals(null, steadyAt(List(1000) { if (it % 50 == 0) 3 * at60 else at60 }))
}

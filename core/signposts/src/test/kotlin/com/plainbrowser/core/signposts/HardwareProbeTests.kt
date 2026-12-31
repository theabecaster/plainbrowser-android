package com.plainbrowser.core.signposts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HardwareProbeTests {
    /** One test, because the probe is only ever turned on. The line is read by the phone check in the iPhone's form. */
    @Test fun itCountsFromTheMomentItIsOn() {
        fun answer() {
            repeat(4) { HardwareProbe.motionSample() }
            repeat(3) { HardwareProbe.hapticFired() }
            repeat(2) { HardwareProbe.hapticEngineStarted() }
            HardwareProbe.cameraFrame()
        }
        answer()
        assertEquals("motion=0 hapticFires=0 hapticEngine=0 cameraFrames=0", HardwareProbe.line)
        HardwareProbe.turnOn()
        answer()
        assertEquals("motion=4 hapticFires=3 hapticEngine=2 cameraFrames=1", HardwareProbe.line)
    }
}

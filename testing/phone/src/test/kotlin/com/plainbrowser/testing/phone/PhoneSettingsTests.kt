package com.plainbrowser.testing.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.AssumptionViolatedException
import org.junit.Test

/** A JVM is no emulator: here each change does what it does on a person's phone. */
class PhoneSettingsTests {
    @Test fun onlyAnEmulatorIsNobodysPhone() {
        for (hardware in listOf("ranchu", "goldfish")) assertTrue(PhoneSettings.isEmulator(hardware))
        for (hardware in listOf("caiman", "komodo", "qcom", "mt6989", "", "unknown", "ranchu2", null)) assertFalse("$hardware", PhoneSettings.isEmulator(hardware))
    }

    @Test fun eachChangeSkipsTheTestAndSaysWhy() {
        val changes = listOf<PhoneSettings.() -> Unit>(
            { set("global", "a", "1") }, { set("global", "a", "null") }, { setNight("yes") }, { setBatterySaver(true) }, { setBatterySaver(false) }, { setHot(true) }, { setHot(false) }, { setRotation(true) }, { setRotation(false) },
            { setNetworkClosed("a", true) }, { setNetworkClosed("a", false) }, { setPin("1") }, { clearPin("1") }, { screenOff() }, { screenOn() }, { enter("1") }, { keepActivities(false) }, { keepActivities(true) },
        )
        for (change in changes) {
            val skip = assertThrows(AssumptionViolatedException::class.java) { PhoneSettings.change() }
            assertTrue("${skip.message}", "not on a person's phone: " in "${skip.message}")
        }
    }

    /** After a skipped test JUnit still runs what puts things back: a second skip there would count as a failure. */
    @Test fun whatWasNotChangedIsNotPutBack() {
        var isRun = false
        PhoneSettings.putBack { isRun = true }
        assertFalse(isRun)
    }
}

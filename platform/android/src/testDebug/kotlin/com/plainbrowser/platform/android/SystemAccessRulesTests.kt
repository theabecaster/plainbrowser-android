package com.plainbrowser.platform.android

import com.plainbrowser.core.browsercore.Localized
import com.plainbrowser.platform.android.AccessState.*
import com.plainbrowser.platform.android.SystemFeature.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** BrowserCoreTests/SystemAccessTests of the iPhone, with Android's states. */
class SystemAccessRulesTests {
    private fun states(vararg known: Pair<SystemFeature, AccessState>): (SystemFeature) -> AccessState = { known.toMap()[it] ?: ALLOWED }
    private fun notice(vararg known: Pair<SystemFeature, AccessState>, asked: List<SystemFeature> = known.map { it.first }) = SystemAccessRules.notice(asked, states(*known))
    private fun words(vararg known: Pair<SystemFeature, AccessState>, asked: List<SystemFeature> = known.map { it.first }) = notice(*known, asked = asked)?.message?.english

    @Test fun nothingToSayWhileAndroidAllowsOrAsks() {
        for (state in listOf(ALLOWED, NEVER_ASKED, DENIED)) assertNull(state.name, notice(CAMERA to state))
        assertNull(SystemAccessRules.notice(emptyList(), states()))
    }

    @Test fun whatIsOffIsNamedAndSettingsMendIt() {
        assertEquals("Camera is off for Plain", words(CAMERA to DENIED_FOR_GOOD))
        assertEquals("Microphone is off for Plain", words(MICROPHONE to DENIED_FOR_GOOD))
        assertEquals("Location is off for Plain", words(LOCATION to DENIED_FOR_GOOD))
        assertEquals("Camera and mic are off for Plain", words(CAMERA to DENIED_FOR_GOOD, MICROPHONE to DENIED_FOR_GOOD))
        assertEquals("Mic and camera are off for Plain", words(MICROPHONE to DENIED_FOR_GOOD, CAMERA to DENIED_FOR_GOOD))
        assertEquals("only the blocked one", "Microphone is off for Plain", words(CAMERA to DENIED, MICROPHONE to DENIED_FOR_GOOD))
        assertEquals("once", "Camera is off for Plain", words(CAMERA to DENIED_FOR_GOOD, asked = listOf(CAMERA, CAMERA)))
        assertEquals(true, notice(CAMERA to DENIED_FOR_GOOD)?.opensSettings)
    }

    @Test fun whoeverManagesThePhoneWinsAndHasNoButton() {
        assertEquals("Camera is restricted", words(CAMERA to BLOCKED_BY_POLICY))
        assertEquals("Microphone is restricted", words(MICROPHONE to BLOCKED_BY_POLICY))
        assertEquals("Location is restricted", words(LOCATION to BLOCKED_BY_POLICY))
        assertEquals("Camera and mic are restricted", words(CAMERA to BLOCKED_BY_POLICY, MICROPHONE to BLOCKED_BY_POLICY))
        assertEquals("Mic and camera are restricted", words(MICROPHONE to BLOCKED_BY_POLICY, CAMERA to BLOCKED_BY_POLICY))
        val mixed = notice(CAMERA to BLOCKED_BY_POLICY, MICROPHONE to DENIED_FOR_GOOD)
        assertEquals("Camera is restricted", mixed?.message?.english)
        assertEquals(false, mixed?.opensSettings)
    }

    /** Plain's own page in the settings could not mend it, and the person has to read where. */
    @Test fun locationOffForThePhoneIsAnInstructionWithoutAButton() = assertEquals(AccessNotice(Localized("access.locationOff"), opensSettings = false, isInstruction = true), notice(LOCATION to SWITCHED_OFF))

    @Test fun oncePerSiteUntilTheStateChanges() {
        val memory = AccessNoticeMemory()
        fun isNew(site: String, state: AccessState) = memory.isNew(listOf(LOCATION), site, states(LOCATION to state)).also { if (it) memory.told(listOf(LOCATION), site, states(LOCATION to state)) }
        assertTrue(isNew("https://maps.example", DENIED_FOR_GOOD))
        assertFalse("not on the next page", isNew("https://maps.example", DENIED_FOR_GOOD))
        assertTrue(isNew("https://weather.example", DENIED_FOR_GOOD))
        assertTrue("another state", isNew("https://maps.example", SWITCHED_OFF))
        memory.forget(setOf(LOCATION))
        assertTrue(isNew("https://maps.example", DENIED_FOR_GOOD))
    }

    @Test fun aNoticeThatNobodySawDoesNotCount() {
        val memory = AccessNoticeMemory()
        repeat(2) { assertTrue(memory.isNew(listOf(CAMERA), "https://a.example", states(CAMERA to DENIED_FOR_GOOD))) }
    }

    @Test fun onlyWhatIsBlockedCounts() {
        val memory = AccessNoticeMemory()
        val off = states(CAMERA to DENIED_FOR_GOOD, LOCATION to DENIED_FOR_GOOD)
        fun isNew(state: (SystemFeature) -> AccessState, vararg asked: SystemFeature) = memory.isNew(asked.toList(), "https://a.example", state).also { if (it) memory.told(asked.toList(), "https://a.example", state) }
        assertFalse(isNew(states(), CAMERA))
        assertFalse("Android asks again", isNew(states(CAMERA to DENIED), CAMERA))
        assertTrue(isNew(off, CAMERA))
        assertTrue(isNew(off, LOCATION))
        memory.forget(setOf(CAMERA))
        assertTrue(isNew(off, CAMERA))
        assertFalse(isNew(off, LOCATION))
        val both = states(CAMERA to DENIED_FOR_GOOD, MICROPHONE to DENIED_FOR_GOOD)
        assertTrue("the microphone is new", isNew(both, CAMERA, MICROPHONE))
        assertFalse(isNew(both, CAMERA, MICROPHONE))
    }

    @Test fun whatSiteSettingsShow() {
        fun value(remembered: Boolean?, state: AccessState, askedWhileOff: Boolean = false) = SystemAccessRules.siteValue(remembered, askedWhileOff, state)?.label?.english
        assertNull("it never asked", value(null, DENIED_FOR_GOOD))
        for (state in listOf(ALLOWED, NEVER_ASKED, DENIED)) {
            assertEquals("sitePermission.allowed", value(true, state))
            assertEquals("Not Allowed Here", value(false, state))
            assertNull("on again: it asks again", value(null, state, askedWhileOff = true))
        }
        for (remembered in listOf(true, false, null)) {
            assertEquals("Off in Settings", value(remembered, DENIED_FOR_GOOD, askedWhileOff = true))
            assertEquals("sitePermission.locationOff", value(remembered, SWITCHED_OFF, askedWhileOff = true))
            assertEquals("Restricted", value(remembered, BLOCKED_BY_POLICY, askedWhileOff = true))
        }
    }
}

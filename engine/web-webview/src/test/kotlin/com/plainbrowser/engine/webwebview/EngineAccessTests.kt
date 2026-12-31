package com.plainbrowser.engine.webwebview

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EngineAccessTests {
    private fun EngineAccess.fault(what: String) = assertThrows(IllegalStateException::class.java) { reached(what) }.message!!

    @Test fun aCallBeforeThePreparationEndsADebugBuild() {
        val access = EngineAccess(isDebug = true)
        assertTrue("the cookies" in access.fault("the cookies"))
        assertTrue("the cookies" in access.fault("a feature"), "the first one is the one to look for")
        assertEquals("the cookies", access.first)
    }

    @Test fun whileTheEngineStartsItIsStillTooEarly() {
        val access = EngineAccess(isDebug = true)
        access.starts()
        assertTrue("a feature" in access.fault("a feature"))
        assertEquals("startUpWebView", access.first)
    }

    @Test fun afterwardsEverybodyMay() {
        val access = EngineAccess(isDebug = true)
        access.starts()
        access.hasStarted()
        assertDoesNotThrow { access.reached("a feature") }
        assertEquals("startUpWebView", access.first)
    }

    @Test fun aReleaseGoesOnAndKeepsWhoItWas() {
        val access = EngineAccess(isDebug = false)
        assertDoesNotThrow { access.reached("the cookies") }
        access.starts()
        assertEquals("the cookies", access.first)
    }

    @Test fun aPhoneWithoutAWebViewIsToldAndEndsNothing() {
        var failed = 0
        val executor = EngineAccess(isDebug = false).telling({ it.run() }) { failed++ }
        executor.execute {}
        assertEquals(0, failed)
        assertDoesNotThrow { executor.execute { throw IllegalStateException("no WebView installed") } }
        assertDoesNotThrow { executor.execute { throw UnsatisfiedLinkError("libwebviewchromium.so") } }
        assertEquals(2, failed)
    }
}

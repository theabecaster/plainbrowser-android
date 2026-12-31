package com.plainbrowser.engine.web.scripts

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScriptFeaturesTests {
    private val heard = mutableListOf<String>()
    private val page = FrameDocument("https://heron.test", isMainFrame = true, number = 1)

    private inner class Feature(vararg names: String) : ScriptFeature {
        override val handlers = names.toSet()
        override fun received(document: FrameDocument, handler: String, json: String) { heard += "$handlers $handler $json" }
        override fun ended(document: FrameDocument) { heard += "$handlers ended" }
    }

    @Test fun eachFeatureHearsItsOwn() {
        val features = ScriptFeatures(listOf(Feature("a", "b"), Feature("c")), setOf("a", "b", "c"), isDebug = true)
        features.received(page, "b", "1")
        features.received(page, "c", "2")
        assertEquals(listOf("[a, b] b 1", "[c] c 2"), heard)
        features.ended(page)
        assertEquals(listOf("[a, b] ended", "[c] ended"), heard.drop(2))
    }

    @Test fun twoFeaturesNeverShareAHandler() {
        for (isDebug in listOf(true, false)) assertThrows(IllegalArgumentException::class.java) { ScriptFeatures(listOf(Feature("a"), Feature("a")), setOf("a"), isDebug) }
    }

    @Test fun aHandlerThatNobodyTakesIsLoudInADebugBuildAlone() {
        val fault = assertThrows(IllegalStateException::class.java) { ScriptFeatures(listOf(Feature("a")), setOf("a", "lost"), isDebug = true) }
        assertTrue("lost" in fault.message!!)
        val features = assertDoesNotThrow<ScriptFeatures> { ScriptFeatures(listOf(Feature("a")), setOf("a", "lost"), isDebug = false) }
        features.received(page, "lost", "1")
        assertEquals(emptyList<String>(), heard)
    }

    @Test fun whatIsAwaitedIsQuietUntilItsStepTakesIt() {
        val awaited = ScriptFeatures.AWAITED.first()
        assertDoesNotThrow { ScriptFeatures(emptyList(), setOf(awaited), isDebug = true) }
        assertThrows(IllegalStateException::class.java) { ScriptFeatures(listOf(Feature(awaited)), setOf(awaited), isDebug = true) }
    }

    @Test fun aHandlerThatNoScriptCallsIsLoudToo() {
        assertThrows(IllegalStateException::class.java) { ScriptFeatures(listOf(Feature("a", "misspelled")), setOf("a"), isDebug = true) }
    }
}

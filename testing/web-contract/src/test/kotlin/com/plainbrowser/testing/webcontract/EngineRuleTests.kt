package com.plainbrowser.testing.webcontract

import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EngineTrouble
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.scripts.ScriptView
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class EngineRuleTests {
    private class Factory(private val trouble: EngineTrouble? = null) : EngineFactory {
        override fun prepare(done: (EngineTrouble?) -> Unit) = done(trouble)
        override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean) = error("no view is asked for here")
        override fun auxiliary(kind: ScriptView, profile: String, isPrivate: Boolean, died: () -> Unit) = error("nor here")
        override fun pauseTimers(isPaused: Boolean) = Unit
    }

    @Test fun `a second engine in one run is refused, and one after the other is not`() {
        EngineRule(Factory()) { "" }.use { assertThrows(IllegalStateException::class.java) { EngineRule(Factory()) { "" } } }
        EngineRule(Factory()) { "" }.close()
    }

    @Test fun `an engine that cannot be used says why`() = EngineRule(Factory(EngineTrouble.TooOld("a WebView"))) { "" }.use { rule ->
        val thrown = assertThrows(IllegalStateException::class.java) { runBlocking { rule.prepare() } }
        assertTrue("a WebView" in thrown.message.orEmpty())
    }
}

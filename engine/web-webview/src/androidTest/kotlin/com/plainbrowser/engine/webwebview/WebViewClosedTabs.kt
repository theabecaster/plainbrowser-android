package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.testing.webcontract.Closed
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.FramesServer
import com.plainbrowser.testing.webcontract.Heard
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.leaveMarks
import com.plainbrowser.testing.webcontract.tell
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test

/**
 * What is left of a regular and a private tab after they were closed, with something typed: a record. **Its dump is the Java memory of the app's process alone.** It cannot see
 * the renderer's process, where a WebView has its page and fields, nor the native memory of either.
 */
class WebViewClosedTabs {
    private val phone get() = InstrumentationRegistry.getInstrumentation()

    @Test fun whatAClosedTabLeaves() = phone.inWindow { activity ->
        FramesServer { WebViewContractTests.asset("frames/$it") }.use { server ->
            runBlocking { withContext(Dispatchers.Main) { withTimeout(80.seconds) { compare(activity, server) } } }
        }
    }

    private suspend fun compare(activity: ContractActivity, server: FramesServer) {
        val engine = WebViewEngine(WebViewContractTests.scripts, phone::tell)
        engine.prepare(activity)
        // The last one only to have another tab after both.
        val all = listOf(TabScripts.REGULAR, TabScripts.PRIVATE, TabScripts.REGULAR).mapIndexed { at, kind ->
            closed(engine, activity, server, "$kind (page ${at + 1})", kind, at + 1).also { phone.tell("${it.name}, held after 6 s: ${it.waitFor(6.seconds)}") }
        }
        phone.tell(all.last().dump(activity.filesDir))
    }

    private suspend fun closed(engine: WebViewEngine, activity: ContractActivity, server: FramesServer, name: String, kind: TabScripts, number: Int): Closed {
        val tab = engine.open(activity, ScriptView.TAB, kind, Heard())
        if (!tab.leaveMarks(server.origin, number)) phone.tell("$name: the page did not say that it has the whole typed word")
        return Closed(name, tab.parts).also { tab.close() }
    }
}

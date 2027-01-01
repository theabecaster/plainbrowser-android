package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class PromptLineTests {
    private val line = PromptLine()
    private val shown = mutableListOf<String>()
    private val overs = HashMap<String, () -> Unit>()

    /** As a dialog: it is over once it has left the screen, also when it is taken away. */
    private fun ask(name: String, isRefused: Boolean = false) = line.ask { over ->
        overs[name] = {
            shown -= name
            over()
        }
        if (isRefused) over() else shown += name
        overs.getValue(name)
    }

    @Test fun oneAtATimeAndInTurn() {
        for (name in listOf("a", "b", "c")) { val _ = ask(name) }
        assertEquals(listOf("a"), shown)
        overs.getValue("a")()
        assertEquals(listOf("b"), shown)
        overs.getValue("b")()
        assertEquals(listOf("c"), shown)
        overs.getValue("c")()
        assertEquals(emptyList<String>(), shown)
        val _ = ask("d")
        assertEquals(listOf("d"), shown)
    }

    @Test fun oneThatIsTakenAwayLetsTheNextCome() {
        val a = ask("a")
        val b = ask("b")
        val _ = ask("c")
        b()
        assertEquals(listOf("a"), shown)
        a()
        assertEquals(listOf("c"), shown)
        a()
        b()
        assertEquals("to take one away twice does nothing", listOf("c"), shown)
    }

    @Test fun oneThatCannotShowHoldsNobodyUp() {
        val _ = ask("a", isRefused = true)
        val _ = ask("b")
        assertEquals(listOf("b"), shown)
    }
}

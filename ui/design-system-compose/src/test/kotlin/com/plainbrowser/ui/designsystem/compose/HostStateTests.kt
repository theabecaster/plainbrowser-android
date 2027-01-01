package com.plainbrowser.ui.designsystem.compose

import androidx.compose.runtime.saveable.SaveableStateRegistry
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.WindowMemory
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which value the next host of a name begins with: always the newest, in whatever order the Activity and the host go. */
class HostStateTests {
    private val values = WindowMemory().values(UUID.randomUUID(), isPrivate = false)
    private var isEnding = false

    private fun state(of: ProfileID? = null) = HostState(values, "a", of) { isEnding }
    private fun next(key: String = "field") = state().consumeRestored(key)

    /** One value of the content, as `rememberSaveable` has it. */
    private inner class Remembered(state: SaveableStateRegistry, key: String, var value: String) {
        val entry = state.registerProvider(key) { value }
    }

    /** The mode changes, or the sheet goes, while the Activity is stopped: nothing ends. */
    @Test fun aHostThatLeavesAStoppedWindowWritesTheNewest() {
        val state = state()
        val field = Remembered(state, "field", "heron")
        field.value = "egret"
        state.keep()
        field.entry.unregister()
        assertEquals("egret", next())
    }

    /** It never saw the Activity stop. */
    @Test fun aHostThatCameAfterTheStopWritesAsTheActivityEnds() {
        values.keep("a", mapOf("field" to listOf("heron")))
        val state = state()
        assertEquals("heron", state.consumeRestored("field"))
        val field = Remembered(state, "field", "heron")
        field.value = "egret"
        isEnding = true
        field.entry.unregister()
        state.keep()
        assertEquals("egret", next())
    }

    /** The dialog's content goes first. All that is there then is written, and nothing that comes after takes a value out again. */
    @Test fun theFirstToGoWritesAll() {
        val state = state()
        val (host, dialog) = listOf("host", "dialog").map { Remembered(state, it, "heron $it") }
        isEnding = true
        dialog.entry.unregister()
        host.entry.unregister()
        state.keep()
        for (key in listOf("host", "dialog")) assertEquals("heron $key", next(key))
    }

    /** The control: what leaves the content of a window that goes on is no longer wanted. */
    @Test fun whatLeavesTheContentIsForgotten() {
        val state = state()
        val entry = Remembered(state, "field", "heron").entry
        entry.unregister()
        state.keep()
        assertNull(next())
    }

    /** A profile is deleted, and its window goes on with another one, whose rows may have the same numbers. */
    @Test fun whatStoodInAListOfOneProfileIsNotForAnother() {
        val (work, personal) = List(2) { UUID.randomUUID() }
        val state = state(work)
        val _ = Remembered(state, "draft", "heron")
        state.keep()
        for (other in listOf(personal, null)) assertNull(state(other).consumeRestored("draft"))
        assertEquals("heron", state(work).consumeRestored("draft"))
    }

    /** The next host may be made, and even be in its window, before the last one has gone: it writes last. */
    @Test fun ofTwoHostsTheLastToGoWins() {
        val old = state()
        Remembered(old, "field", "heron")
        val new = state()
        Remembered(new, "field", "egret")
        old.keep()
        new.keep()
        assertEquals("egret", next())
    }
}

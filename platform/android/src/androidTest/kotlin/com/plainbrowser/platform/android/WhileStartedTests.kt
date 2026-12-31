package com.plainbrowser.platform.android

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WhileStartedTests {
    private class Owner : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }

    private fun onMain(work: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(work)

    @Test fun aStoppedWindowHearsNothingAndThenTheNewest() {
        val flow = MutableStateFlow(1)
        val heard = mutableListOf<Int>()
        lateinit var owner: Owner
        fun move(to: Lifecycle.State, next: Int? = null) {
            onMain { owner.lifecycle.currentState = to; if (next != null) flow.value = next }
            // What the flow has to say comes in a turn of its own.
            repeat(3) { onMain { } }
        }
        onMain { owner = Owner(); owner.lifecycle.currentState = Lifecycle.State.CREATED; owner.whileStarted(flow) { heard += it } }
        move(Lifecycle.State.CREATED)
        assertEquals(emptyList<Int>(), heard)
        move(Lifecycle.State.STARTED)
        move(Lifecycle.State.STARTED, next = 2)
        assertEquals(listOf(1, 2), heard)
        move(Lifecycle.State.CREATED, next = 3)
        move(Lifecycle.State.CREATED, next = 4)
        assertEquals(listOf(1, 2), heard)
        move(Lifecycle.State.RESUMED)
        assertEquals(listOf(1, 2, 4), heard)
        move(Lifecycle.State.DESTROYED, next = 5)
        assertEquals(listOf(1, 2, 4), heard)
    }
}

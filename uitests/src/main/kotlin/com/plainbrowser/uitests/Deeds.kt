package com.plainbrowser.uitests

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue

/** A test of a deed that passes though the deed was never done proves nothing. So each such deed has a name, and can be left out ([LifecycleNoOpTests], [PageNoOpTests]). */
internal object Deeds {
    private var leftOut: String? = null
    private val reached = mutableSetOf<String>()

    fun act(name: String, deed: () -> Unit) {
        reached += name
        if (name != leftOut) deed()
    }

    /** [test] fails with each of [deeds] left out, and not before it comes to it. [end] is what follows the test. */
    fun failsWithout(vararg deeds: String, end: () -> Unit, test: () -> Unit) {
        val usual = IsolatedApp.waitMs
        try {
            IsolatedApp.waitMs = 5_000
            for (deed in deeds) {
                leftOut = deed
                reached.clear()
                val fault = assertThrows("without \"$deed\"", Throwable::class.java) { test() }
                assertTrue("it failed before \"$deed\": $fault", deed in reached)
                IsolatedApp.note("without \"$deed\": ${fault.message?.lineSequence()?.first()}")
                end()
            }
        } finally {
            leftOut = null
            IsolatedApp.waitMs = usual
            end()
        }
    }
}

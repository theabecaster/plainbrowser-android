package com.plainbrowser.testing.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneShellTests {
    private fun refusal(command: String, said: String = "", errors: String = "") = PhoneShell.refusal(command, said.toByteArray(), errors)

    @Test fun aRefusalIsHeard() {
        // As Android 15 and 17 answer `pm default-state` for an app that is not marked for tests alone.
        val refused = "\nException occurred while executing 'default-state':\njava.lang.SecurityException: Shell cannot change component state for ComponentInfo{a/b} to 0\n\tat c.d(E.java:1)\n"
        assertNotNull(refusal("pm default-state a/b", errors = refused))
        assertNotNull(refusal("pm default-state a/b", said = refused))
        assertNotNull(refusal("am start -n a/b", said = "Starting: Intent { cmp=a/b }\nError: Activity class {a/b} does not exist.\n"))
        assertEquals("rm: files/a: No such file or directory", refusal("run-as a rm files/a", errors = "rm: files/a: No such file or directory\n"))
    }

    @Test fun anAnswerIsNoRefusal() {
        assertNull(refusal("pm default-state a/b", said = "Component {a/b} new state: default\n"))
        assertNull(refusal("am start -n a/b", said = "Starting: Intent { cmp=a/b }\n", errors = "Warning: Activity not started, its current task has been brought to the front\n"))
        assertNull("the words of others", refusal("logcat -b crash -d -v raw", said = "java.lang.IllegalStateException: a\nError: b\n"))
        assertNull(refusal("pidof a"))
    }
}

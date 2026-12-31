package com.plainbrowser.platform.android

import com.plainbrowser.core.browsercore.TestIsolation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** One process has one kind of run, so this class has one case. */
class IsolatedPhoneFolderTests {
    @get:Rule val temporary = TemporaryFolder()

    /** A launch with a link reads the engine's note before any store is opened. */
    @Test fun whoeverAsksFirstFindsItEmpty() {
        val left = temporary.root.resolve("PlainUITestStore/Phone/Engine/engine-profiles")
        check(left.parentFile!!.mkdirs())
        left.writeText("of the run before")
        TestIsolation.start(listOf(TestIsolation.TEST_STORE, TestIsolation.RESET), temporary.root, restored = false)
        assertEquals(left.parentFile!!.parentFile, isolatedPhoneFolder())
        assertFalse(left.exists())
    }
}

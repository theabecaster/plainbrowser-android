package com.plainbrowser.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DrawnAheadNoteTests {
    @get:Rule val folder = TemporaryFolder()
    private val store get() = File(folder.root, "com.android.skia.shaders_cache")
    private fun note(build: String = "one") = DrawnAheadNote("note", { folder.root }, { build })

    @Before fun madeAndKept() {
        store.writeText("programs")
        note().write()
    }

    @Test fun aLaterProcessFindsIt() = assertTrue(note().isThere())

    @Test fun anotherBuildMakesThemAnew() = assertFalse(note("two").isThere())

    /** Android frees space file by file, the oldest first, and the store is mostly the older one. */
    @Test fun withoutTheStoreItSaysNothing() {
        assertTrue(store.delete())
        assertFalse(note().isThere())
    }
}

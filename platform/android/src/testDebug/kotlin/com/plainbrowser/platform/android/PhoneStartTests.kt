package com.plainbrowser.platform.android

import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneStartTests {
    @get:Rule val folder = TemporaryFolder()
    private val id = "0f7c2a0e-5d2b-4f0a-9a43-6a1f0c9f3b11"
    /** It never throws, whatever stands there. */
    private fun line(start: PhoneStart) = runCatching { runBlocking { start.line() } }.getOrElse { throw AssertionError("no line", it) }
    private fun source(text: String): File = folder.newFile().apply { writeText(text) }

    @Test fun twoProcessesOfOneStartSayTheSame() {
        val source = source("$id\n")
        assertEquals(id, line(PhoneStart(source)))
        assertEquals(id, line(PhoneStart(source)))
    }

    /** Never the same as that of another process: a number that was stored beside it must not count. */
    @Test fun withoutTheKernelsTextEachProcessHasItsOwn() {
        for (source in listOf(File(folder.root, "none"), folder.root, source(""), source("unknown\n"), source("a\nb"))) {
            val start = PhoneStart(source)
            val own = line(start)
            assertEquals("a line of its own", own, runCatching { "${UUID.fromString(own)}" }.getOrNull())
            assertEquals(own, line(start))
            assertNotEquals(own, line(PhoneStart(source)))
        }
    }

    /** It could be read only later: what this process has said stays. */
    @Test fun theAnswerNeverChanges() {
        val source = File(folder.root, "late")
        val start = PhoneStart(source)
        val own = line(start)
        source.writeText(id)
        assertEquals(own, line(start))
    }
}

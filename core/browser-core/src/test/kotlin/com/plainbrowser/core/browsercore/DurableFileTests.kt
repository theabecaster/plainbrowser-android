package com.plainbrowser.core.browsercore

import java.io.File
import java.io.IOException
import java.time.Duration
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

/** What the system does not say is an error, where [File] answers "no", 0 and null. */
class DurableFileTests {
    @TempDir lateinit var temporary: File

    @Test fun whatIsThereAndWhatIsNot() {
        val file = temporary.resolve("a").apply { writeText("abc") }
        assertTrue(file.isThere() && temporary.isThere())
        assertEquals(3L, file.facts()!!.size())
        assertNull(temporary.resolve("b").facts())
        assertFalse(temporary.resolve("no/folder").isThere())
        assertEquals(listOf("a"), temporary.names())
        assertEquals(emptyList<String>(), temporary.resolve("b").names())
        val _ = assertThrows<IOException> { file.names() }
    }

    /** The flushes that the JVM itself has counted, with nothing put in their place. */
    @Test fun everyChangeOfAFolderIsFlushedToTheDrive() {
        val file = temporary.resolve("new/deeper/a")
        fun flushes(work: () -> Unit): Int = Recording().use { recording ->
            val _ = recording.enable("jdk.FileForce").withThreshold(Duration.ZERO)
            recording.start()
            work()
            recording.stop()
            val all = temporary.resolve("recording.jfr").toPath()
            recording.dump(all)
            RecordingFile.readAllEvents(all).count { it.eventType.name == "jdk.FileForce" }
        }
        assertEquals(3, flushes { file.replaceText("a") }, "two folders made, and the file in its place")
        assertEquals(1, flushes { file.replaceBytes(ByteArray(3)) }, "the file in its place")
        assertEquals(1, flushes { file.prepareText("b").takesPlaceOf(file) }, "a move")
        assertEquals(1, flushes { file.deleteForGood() }, "a deletion")
        assertEquals(0, flushes { file.deleteForGood() }, "nothing was there")
        assertEquals(1, flushes { file.parentFile.syncNames() }, "the names alone")
    }

    @Test fun aFolderThatDoesNotLetUsLookIsNoAnswer() {
        val folder = temporary.resolve("closed").apply { val _ = mkdirs(); resolve("a").writeText("abc") }
        assertTrue(folder.setExecutable(false) && folder.setReadable(false))
        try {
            assertFalse(folder.resolve("a").exists())
            val _ = assertThrows<IOException> { folder.resolve("a").isThere() }
            val _ = assertThrows<IOException> { folder.names() }
            assertFalse(folder.resolve("a").deleteTree(), "it is not known to be gone")
        } finally {
            assertTrue(folder.setReadable(true) && folder.setExecutable(true))
        }
    }
}

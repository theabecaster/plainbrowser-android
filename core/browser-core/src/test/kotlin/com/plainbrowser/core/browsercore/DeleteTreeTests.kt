package com.plainbrowser.core.browsercore

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DeleteTreeTests {
    @TempDir lateinit var temporary: File

    private fun file(name: String) = temporary.resolve(name).apply {
        parentFile.mkdirs()
        writeText("x")
    }

    @Test fun aLogGoesBeforeItsDatabase() {
        for (name in listOf("a", "z.sqlite", "z.sqlite-wal", "z.sqlite-shm", "deeper/plain.sqlite", "deeper/plain.sqlite-wal")) file("store/$name")
        val order = mutableListOf<String>()
        assertTrue(temporary.resolve("store").deleteTree { order += it.fileName.toString(); Files.delete(it) })
        assertTrue(order.indexOf("z.sqlite-wal") < order.indexOf("z.sqlite"), "$order")
        assertTrue(order.indexOf("plain.sqlite-wal") < order.indexOf("plain.sqlite"), "$order")
        assertEquals("store", order.last())
        assertEquals(8, order.size)
        assertTrue(temporary.resolve("store").deleteTree(), "what is not there is gone")
    }

    /** Or a database would go while its log stays. */
    @Test fun itStopsAtTheFirstThingThatStays() {
        file("store/plain.sqlite")
        file("store/plain.sqlite-wal")
        assertFalse(temporary.resolve("store").deleteTree { if (it.toString().endsWith("-wal")) throw IOException("it stays") else Files.delete(it) })
        assertTrue(temporary.resolve("store/plain.sqlite").exists())
    }

    @Test fun aLinkGoesAndWhatItLeadsToStays() {
        val theirs = file("person/file")
        file("store/own")
        val links = listOf("store/folder" to theirs.parentFile, "store/file" to theirs, "store/nowhere" to File("missing"), "alone" to theirs.parentFile)
        for ((name, to) in links) Files.createSymbolicLink(temporary.resolve(name).toPath(), to.toPath())
        assertTrue(temporary.resolve("store").deleteTree())
        assertTrue(temporary.resolve("alone").deleteTree())
        assertFalse(temporary.resolve("store").exists() || Files.exists(temporary.resolve("alone").toPath(), LinkOption.NOFOLLOW_LINKS))
        assertEquals("x", theirs.readText())
    }
}

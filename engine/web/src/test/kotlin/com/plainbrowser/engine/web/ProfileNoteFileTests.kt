package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.iosText
import java.io.File
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** [ProfileNoteFile] on a disk. "Missing" may be a first start, so nothing else may be called that. */
class ProfileNoteFileTests {
    @TempDir lateinit var disk: File
    private val folder get() = disk.resolve("Plain/Engine")
    private val file get() = folder.resolve("engine-profiles")
    private val notes = ProfileNoteFile { folder }
    private val note = "regular.${Profile.defaultID.iosText}.2".let { ProfileNote(3, mapOf(Profile.defaultID to ProfileNote.Entry(it, it, 2))) }

    @Test fun itIsReadAsItWasWritten() {
        assertEquals(NoteRead.Missing, notes.read())
        notes.write(note)
        assertEquals(NoteRead.Found(note), notes.read())
        val next = note.copy(asked = 4)
        notes.write(next)
        assertEquals(NoteRead.Found(next), ProfileNoteFile { folder }.read())
        assertEquals(listOf("engine-profiles"), folder.list()!!.toList(), "nothing is left of the writing")
    }

    /** As the first testers have it. */
    @Test fun aNoteWithoutTimesIsRead() {
        val id = Profile.defaultID.iosText
        val lines = listOf("1", "3", "$id 2 regular.$id.2 regular-search.3.7", "private-00000000000000aa-1").joinToString("\n")
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(lines.toByteArray()).joinToString("") { "%02x".format(it) }
        check(folder.mkdirs())
        file.writeText("$lines\n$sum")
        val read = ProfileNote(3, mapOf(Profile.defaultID to ProfileNote.Entry("regular.$id.2", "regular-search.3.7", 2)), setOf("private-00000000000000aa-1"))
        assertEquals(NoteRead.Found(read), notes.read())
        notes.write(read)
        assertEquals(NoteRead.Found(read), notes.read(), "nobody knows when it was made, and that stays so")
    }

    @Test fun whatIsOverIsInUseNowhere() {
        val (mark, entry) = note.regular.getValue(Profile.defaultID).run { mark to this }
        val old = "regular.${Profile.defaultID.iosText}.1"
        val whole = note.copy(regular = mapOf(Profile.defaultID to entry.copy(made = 1_790_000_000_000)), over = mapOf(old to "regular-search.1.4"))
        notes.write(whole)
        assertEquals(NoteRead.Found(whole), notes.read())
        for (over in listOf(mapOf(mark to old), mapOf(old to mark), mapOf("private-00000000000000aa-1" to old))) {
            notes.write(whole.copy(over = over))
            assertEquals(NoteRead.Unreadable, notes.read(), "$over")
        }
    }

    @Test fun whatIsThereAndSaysNothingIsNotMissing() {
        notes.write(note)
        val whole = file.readBytes()
        for (bytes in listOf(byteArrayOf(), whole.copyOf(whole.size / 2), whole.copyOf().also { it[whole.size / 2] = -1 })) {
            file.writeBytes(bytes)
            assertEquals(NoteRead.Unreadable, notes.read())
        }
        check(file.delete() && file.mkdir())
        assertEquals(NoteRead.Unreadable, notes.read())
    }

    @Test fun aWriteThatFailsSaysSo() {
        check(disk.resolve("Plain").createNewFile())
        assertThrows(IOException::class.java) { notes.write(note) }
    }
}

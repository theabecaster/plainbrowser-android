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

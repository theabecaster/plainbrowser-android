package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.ui.designsystem.Glyph
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DownloadLookTests {
    private val types = mapOf("pdf" to "application/pdf", "png" to "image/png", "mp4" to "video/mp4", "mp3" to "audio/mpeg", "zip" to "application/zip", "txt" to "text/plain")
    private fun line(name: String, state: DownloadLine.State = DownloadLine.State.Finished, bytes: Long = 0, size: Long? = null) = DownloadLine(UUID(0, 1), name, state, bytes, size, type = types[name.substringAfterLast('.', "").lowercase()])
    private fun glyph(name: String, state: DownloadLine.State = DownloadLine.State.Finished) = DownloadLook.glyph(line(name, state))

    @Test fun aFileShowsItsKind() {
        val files = listOf("a.pdf", "a.PNG", "a.mp4", "a.mp3", "a.ZIP", "a.tar.gz", "a.7z", "a.txt", "a.heron", "a", "zip", ".pdf")
        assertEquals(
            listOf(Glyph.PdfFile, Glyph.Photo, Glyph.FilmFile, Glyph.AudioFile, Glyph.ArchiveFile, Glyph.ArchiveFile, Glyph.ArchiveFile, Glyph.File, Glyph.File, Glyph.File, Glyph.File, Glyph.PdfFile), files.map { glyph(it) },
        )
    }

    /** Before there is a file its name says nothing. */
    @Test fun whatIsNoFileShowsItsState() {
        val states = DownloadLine.State.entries - DownloadLine.State.Finished
        assertEquals(listOf(Glyph.Downloads, Glyph.DidNotCome, Glyph.Cancelled, Glyph.DidNotCome), states.map { glyph("a.pdf", it) })
    }

    /** A server may say a size that is not the file's. */
    @Test fun theBarIsNeverOutsideItsEnds() {
        fun part(bytes: Long, size: Long?) = DownloadLook.part(line("a", DownloadLine.State.Running, bytes, size))
        assertEquals(listOf(0f, 0f, 0f, 0.25f, 1f, 1f, 0f), listOf(part(0, 8), part(5, null), part(5, 0), part(2, 8), part(8, 8), part(9, 8), part(-1, 8)))
        assertEquals(0.5f, part(Long.MAX_VALUE / 2, Long.MAX_VALUE), 0.001f)
    }

    @Test fun nothingOfAFileIsReadableInALog() = assertFalse("heron" in "${line("heron.pdf")}")
}

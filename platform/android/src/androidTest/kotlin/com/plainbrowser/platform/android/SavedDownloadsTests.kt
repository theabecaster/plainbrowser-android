package com.plainbrowser.platform.android

import android.content.ContentUris
import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.storage.DownloadEntry.SystemFile
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Files in the phone's own Downloads. */
@RunWith(AndroidJUnit4::class)
class SavedDownloadsTests {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val downloads = SavedDownloads(context, isolated = { null })
    private val bytes = ByteArray(200_000) { (it * 31).toByte() }
    private val staged = context.cacheDir.resolve("staged").apply { writeBytes(bytes) }
    private val made = mutableListOf<Long>()

    @After fun empty() {
        for (number in made) try { val _ = resolver.delete(downloads.address(number), null, null) } catch (_: SecurityException) { }
        val _ = staged.delete()
    }

    private fun keep(name: String, isWanted: () -> Boolean = { true }) = downloads.keep(staged, name, "text/html", isWanted).also { made += it.number }

    private fun pending(): Int {
        val which = android.os.Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY) }
        return resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID), which, null)!!.use { it.count }
    }

    @Test fun aFileIsWholeAndKeepsItsName() {
        val file = keep("plain test.zip")
        assertEquals(SystemFile(file.number, context.packageName, "plain test.zip", bytes.size.toLong()), file)
        assertEquals(mapOf(file.number to file), downloads.find(listOf(file.number, Long.MAX_VALUE)))
        assertArrayEquals(bytes, resolver.openInputStream(downloads.address(file.number))!!.use { it.readBytes() })
        resolver.query(downloads.address(file.number), arrayOf(MediaStore.Downloads.RELATIVE_PATH, MediaStore.Downloads.IS_PENDING, MediaStore.Downloads.MIME_TYPE), null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals(listOf("Download/Plain/", "0", "application/zip"), List(3, it::getString))
        }
    }

    @Test fun aNameThatIsTakenGetsANumberAndNoEndingIsAdded() {
        val first = keep("plain test.unknownending")
        val second = keep("plain test.unknownending")
        assertEquals("plain test.unknownending", first.name)
        assertTrue(second.name, second.name != first.name && second.name.startsWith("plain test") && second.name.endsWith(".unknownending"))
        assertEquals("plain test", keep("plain test").name)
    }

    @Test fun aFileThatIsDeletedIsGone() {
        val file = keep("plain test.zip")
        assertTrue(downloads.delete(file))
        assertEquals(emptyMap<Long, SystemFile>(), downloads.find(listOf(file.number)))
        assertTrue("already", downloads.delete(file))
    }

    private fun isThere(number: Long) = resolver.query(downloads.address(number), arrayOf(MediaStore.Downloads._ID), null, null, null)!!.use { it.count == 1 }
    private fun changes(number: Long, what: ContentValues.() -> Unit) = assertEquals(1, resolver.update(downloads.address(number), ContentValues().apply(what), null, null))

    /** Under its number there is another file by now, or the same one elsewhere: that is somebody's. */
    @Test fun onlyTheFileThatIsMeantIsDeleted() {
        val file = keep("plain test.zip")
        for (other in listOf(file.copy(name = "another.zip"), file.copy(bytes = file.bytes + 1), file.copy(owner = "somebody"))) {
            assertTrue("it is not there", downloads.delete(other))
            assertTrue("and what is there stays", isThere(file.number))
        }
        changes(file.number) { put(MediaStore.Downloads.DISPLAY_NAME, "plain renamed.zip") }
        assertTrue(downloads.delete(file) && isThere(file.number))
        changes(file.number) { put(MediaStore.Downloads.DISPLAY_NAME, file.name); put(MediaStore.Downloads.RELATIVE_PATH, "Download/Other") }
        assertTrue(downloads.delete(file) && isThere(file.number))
        changes(file.number) { put(MediaStore.Downloads.RELATIVE_PATH, "Download/Plain"); put(MediaStore.Downloads.IS_PENDING, 1) }
        assertEquals("one that is not whole is no file", emptyMap<Long, SystemFile>(), downloads.find(listOf(file.number)))
        assertTrue(downloads.delete(file) && isThere(file.number))
        changes(file.number) { put(MediaStore.Downloads.IS_PENDING, 0) }
        assertTrue(downloads.delete(file))
        assertFalse(isThere(file.number))
    }

    @Test fun anEmptyFileIsDeletedToo() {
        staged.writeBytes(ByteArray(0))
        val file = keep("plain empty.zip")
        assertEquals(0L, file.bytes)
        assertTrue(downloads.delete(file))
        assertFalse(isThere(file.number))
    }

    /** The person has put it elsewhere: it is theirs. */
    @Test fun aFileThatWasMovedIsNotOursAnyMore() {
        val file = keep("plain test.zip")
        assertEquals(1, resolver.update(downloads.address(file.number), ContentValues().apply { put(MediaStore.Downloads.RELATIVE_PATH, "Download/Other") }, null, null))
        assertEquals(emptyMap<Long, SystemFile>(), downloads.find(listOf(file.number)))
    }

    /** Whatever goes wrong in the middle. */
    @Test fun anErrorLeavesNothingEither() {
        val before = pending()
        var asked = 0
        assertThrows(IllegalStateException::class.java) { val _ = keep("plain test.zip") { check(asked++ < 2); true } }
        assertEquals(before, pending())
    }

    @Test fun oneThatNobodyWantsAnyMoreLeavesNothing() {
        val before = pending()
        var asked = 0
        assertThrows(IOException::class.java) { val _ = keep("plain test.zip") { asked++ < 2 } }
        assertEquals(before, pending())
    }

    @Test fun whatTheEndOfTheProcessLeftGoes() {
        val left = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "plain left.zip")
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Plain")
            put(MediaStore.Downloads.IS_PENDING, 1)
        })!!
        made += ContentUris.parseId(left)
        val whole = keep("plain test.zip")
        var asked = 0
        val busy = keep("plain busy.zip") { if (asked++ == 1) downloads.clearLeft(); true }
        assertEquals("one that is being copied stays, and whole ones", setOf(whole.number, busy.number), downloads.find(listOf(whole.number, busy.number)).keys)
        assertEquals(0, resolver.delete(left, null, null))
    }

    @Test fun anIsolatedRunLeavesThePhonesFolderAlone() {
        val folder = context.cacheDir.resolve("isolated-downloads")
        try {
            val place = SavedDownloads(context, isolated = { folder })
            val first = place.keep(staged, "a.zip", null) { true }
            val second = place.keep(staged, "a.zip", null) { true }
            assertEquals(listOf(1L to "a.zip", 2L to "a.zip"), listOf(first, second).map { it.number to it.name })
            assertEquals(mapOf(2L to second), place.find(listOf(2, 3)))
            assertTrue(place.delete(second.copy(name = "b.zip")) && folder.resolve("2").exists())
            assertTrue(place.delete(first))
            assertFalse(folder.resolve("1").exists())
        } finally { val _ = folder.deleteRecursively() }
    }
}

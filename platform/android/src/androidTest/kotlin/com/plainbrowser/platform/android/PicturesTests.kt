package com.plainbrowser.platform.android

import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Pictures of pages in the phone's own, and on their way to the clipboard. */
@RunWith(AndroidJUnit4::class)
class PicturesTests {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val pictures = Pictures(context, isolated = { null })
    private val gif = "GIF89a, as far as anybody looks".toByteArray()

    @After fun empty() { val _ = handedFolder(context).resolve("clip").deleteRecursively() }

    @Test fun aSavedPictureIsWholeAndInPlainsAlbum() {
        val place = pictures.save(gif, "image/gif")
        try {
            assertArrayEquals(gif, resolver.openInputStream(place)!!.use { it.readBytes() })
            resolver.query(place, arrayOf(MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.IS_PENDING, MediaStore.Images.Media.MIME_TYPE), null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals(listOf("Pictures/Plain/", "0", "image/gif"), List(3, it::getString))
            }
        } finally { resolver.delete(place, null, null) }
    }

    @Test fun anIsolatedRunLeavesTheGalleryAlone() {
        val folder = context.cacheDir.resolve("isolated-pictures")
        try {
            val place = Pictures(context, isolated = { folder }).save(gif, "image/gif")
            assertEquals("file" to "image.gif", place.scheme to place.lastPathSegment)
            assertArrayEquals(gif, folder.resolve("image.gif").readBytes())
        } finally { folder.deleteRecursively() }
    }

    @Test fun whatIsNoPictureIsRefused() {
        assertThrows(IOException::class.java) { val _ = pictures.save(gif, "text/plain") }
    }

    /** Two at once, and a clear among them: the last one is whole, and nothing of the others is left. */
    @Test fun copiesTakeTurns() {
        val places = ConcurrentLinkedQueue<android.net.Uri>()
        val others = List(4) { at -> thread { repeat(20) { if (at == 0) pictures.clearPrivate() else places += Pictures(context).toCopy(gif, "image/gif", isPrivate = false) } } }
        others.forEach(Thread::join)
        assertEquals("nobody failed", 60, places.size)
        assertEquals(1, handedFolder(context).resolve("clip").listFiles()!!.size)
    }

    @Test fun aClearTakesTheCopyOfAnyTab() {
        for (isPrivate in listOf(false, true)) {
            val place = pictures.toCopy(gif, "image/gif", isPrivate)
            pictures.clearCopied(null)
            assertThrows(FileNotFoundException::class.java) { val _ = resolver.openInputStream(place) }
            assertFalse(handedFolder(context).resolve("clip-is-private").exists())
        }
        pictures.clearCopied(null)
    }

    /** A clear that is finished at a later start takes only what was there as it began. */
    @Test fun aLaterCopyOutlivesAnEarlierClear() {
        val place = pictures.toCopy(gif, "image/gif", isPrivate = true)
        val copied = Instant.fromEpochMilliseconds(handedFolder(context).resolve("clip").walk().single { it.isFile }.lastModified())
        pictures.clearCopied(copied - 1.seconds)
        assertArrayEquals(gif, resolver.openInputStream(place)!!.use { it.readBytes() })
        assertTrue("it still goes at the next start", handedFolder(context).resolve("clip-is-private").exists())
        pictures.clearCopied(copied)
        assertThrows(FileNotFoundException::class.java) { val _ = resolver.openInputStream(place) }
    }

    /** The older one could not be deleted as the next was copied. */
    @Test fun aLaterCopyHoldsNoOlderOneBack() {
        fun read(place: android.net.Uri) = resolver.openInputStream(place)!!.use { it.readBytes() }
        val older = pictures.toCopy(gif, "image/gif", isPrivate = false)
        val own = handedFolder(context).resolve("clip").listFiles()!!.single()
        val cleared = Instant.fromEpochMilliseconds(own.listFiles()!!.single().lastModified() - 5_000)
        assertTrue(own.listFiles()!!.single().setLastModified((cleared - 5.seconds).toEpochMilliseconds()))
        assertTrue(own.setWritable(false))
        val later = try {
            pictures.toCopy(gif, "image/gif", isPrivate = true).also {
                assertThrows("it is owed on", IOException::class.java) { pictures.clearCopied(cleared) }
                assertArrayEquals(gif, read(older))
                assertArrayEquals(gif, read(it))
            }
        } finally { assertTrue(own.setWritable(true)) }
        pictures.clearCopied(cleared)
        assertThrows(FileNotFoundException::class.java) { val _ = read(older) }
        assertArrayEquals(gif, read(later))
        assertTrue("it still goes at the next start", handedFolder(context).resolve("clip-is-private").exists())
        pictures.clearCopied(null)
    }

    /** A folder that cannot be written keeps its files. */
    @Test fun aCopyThatStaysIsAFailure() {
        val place = pictures.toCopy(gif, "image/gif", isPrivate = false)
        val clip = handedFolder(context).resolve("clip")
        val own = clip.listFiles()!!.single()
        assertTrue(own.setWritable(false))
        try { assertThrows(IOException::class.java) { pictures.clearCopied(null) } } finally { assertTrue(own.setWritable(true)) }
        assertArrayEquals(gif, resolver.openInputStream(place)!!.use { it.readBytes() })
        pictures.clearCopied(null)
        assertFalse(clip.exists())
    }

    @Test fun oneCopyAtATimeAndAPrivateOneGoesAtTheNextStart() {
        fun read(place: android.net.Uri) = resolver.openInputStream(place)!!.use { it.readBytes() }
        val first = pictures.toCopy(gif, "image/gif", isPrivate = false)
        assertEquals("image/gif", resolver.getType(first))
        pictures.clearPrivate()
        assertArrayEquals(gif, read(first))
        val second = pictures.toCopy(gif, "image/gif", isPrivate = true)
        assertThrows(FileNotFoundException::class.java) { val _ = read(first) }
        assertArrayEquals(gif, read(second))
        pictures.clearPrivate()
        assertThrows(FileNotFoundException::class.java) { val _ = read(second) }
    }
}

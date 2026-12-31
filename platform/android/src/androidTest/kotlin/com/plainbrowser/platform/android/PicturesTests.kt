package com.plainbrowser.platform.android

import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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

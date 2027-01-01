package com.plainbrowser.platform.android

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.io.IOException
import kotlin.time.Instant

/** Pictures of pages, on their way to the phone's own or to its clipboard. The bytes go as they are. Not on the main thread. @param isolated in place of the phone's own, in an isolated run */
class Pictures(private val context: Context, private val isolated: () -> File? = { TestIsolation.folder("Pictures") }) {
    private val folder = HandedFolder(context, HandedFiles.CLIP)

    /** Into the phone's pictures, in Plain's album. No permission is needed for what an app adds itself. */
    @Throws(IOException::class)
    fun save(bytes: ByteArray, type: String): Uri {
        MainThreadGuard.check()
        isolated()?.let { place -> return Uri.fromFile(place.apply { mkdirs() }.resolve(name(type)).apply { writeBytes(bytes) }) }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name(type))
            put(MediaStore.Images.Media.MIME_TYPE, type)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Plain")
            // Nobody sees half a picture.
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val place = try { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) } catch (error: IllegalArgumentException) { throw IOException(error) } ?: throw IOException("no place for a picture")
        try {
            (resolver.openOutputStream(place) ?: throw IOException("no place for a picture")).use { it.write(bytes) }
            resolver.update(place, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (error: IOException) {
            resolver.delete(place, null, null)
            throw error
        }
        return place
    }

    /**
     * A file for the clipboard, which carries no picture itself, only an address: it stays until the next copy.
     *
     * @param isPrivate of a private tab: it goes at the next start too ([clearPrivate]). Not with its tab: the person may want to paste it after that, as text
     */
    @Throws(IOException::class)
    fun toCopy(bytes: ByteArray, type: String, isPrivate: Boolean): Uri {
        MainThreadGuard.check()
        return synchronized(turn) {
            folder.clear()
            val file = folder.make(name(type))
            if (isPrivate) mark.writeBytes(ByteArray(0)) else mark.delete()
            file.writeBytes(bytes)
            folder.address(file)
        }
    }

    fun clearPrivate() {
        MainThreadGuard.check()
        synchronized(turn) {
            if (mark.exists()) folder.clear()
            mark.delete()
        }
    }

    /** For Clear History and Data: also one that is not private. With [end], one that was copied later stays. What another app has pasted stays there. */
    @Throws(IOException::class)
    fun clearCopied(end: Instant?) {
        MainThreadGuard.check()
        synchronized(turn) {
            if (!(if (end == null) folder.clear() else folder.clear(until = end))) throw IOException("the copied picture is still there")
            if (folder.isEmpty) mark.delete()
        }
    }

    /** As the iPhone names a picture of the web. */
    private fun name(type: String) = "image" + HandedFiles.TYPES[type]?.let { ".$it" }.orEmpty()

    /** It is there while the copy is a private one. */
    private val mark get() = handedFolder(context).resolve("clip-is-private")

    private companion object {
        /** There is one clipboard, whoever writes to it. */
        val turn = Any()
    }
}

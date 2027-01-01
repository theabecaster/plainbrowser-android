package com.plainbrowser.platform.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.io.FileNotFoundException

/**
 * The pictures and films that the camera takes for a page's file input. They are in no gallery, and end with the page or, where the process ended first, at the next
 * start: [clear]. Not on the main thread.
 */
class CameraFiles(private val context: Context) {
    private val folder = HandedFolder(context, HandedFiles.CAMERA)

    /**
     * An empty file. Its name is what the page sees, and says no more than the iPhone's.
     *
     * @param known gets it before it is there
     */
    fun make(isVideo: Boolean, known: (File) -> Unit = {}): File {
        MainThreadGuard.check()
        return folder.make(if (isVideo) "video.mp4" else "image.jpg", known).also { if (!it.createNewFile()) throw FileNotFoundException("no place for a picture") }
    }

    fun address(file: File): Uri = folder.address(file)

    /** The camera has answered, and may read and write it no more. */
    fun close(address: Uri) = context.revokeUriPermission(address, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    /** Also when the camera never answered: its right ends with the file. */
    fun delete(file: File) {
        MainThreadGuard.check()
        close(address(file))
        folder.delete(file)
    }

    fun clear() {
        MainThreadGuard.check()
        folder.clear()
    }
}

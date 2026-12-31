package com.plainbrowser.platform.android

import android.content.Context
import android.net.Uri
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.io.FileNotFoundException

/**
 * The pictures and films that the camera takes for a page's file input. They are in no gallery, and end with the page or, where the process ended first, at the next
 * start: [clear]. Not on the main thread.
 */
class CameraFiles(context: Context) {
    private val folder = HandedFolder(context, HandedFiles.CAMERA)

    /** An empty file. Its name is what the page sees, and says no more than the iPhone's. */
    fun make(isVideo: Boolean): File {
        MainThreadGuard.check()
        return folder.make(if (isVideo) "video.mp4" else "image.jpg").also { if (!it.createNewFile()) throw FileNotFoundException("no place for a picture") }
    }

    fun address(file: File): Uri = folder.address(file)

    fun delete(file: File) {
        MainThreadGuard.check()
        folder.delete(file)
    }

    fun clear() {
        MainThreadGuard.check()
        folder.clear()
    }
}

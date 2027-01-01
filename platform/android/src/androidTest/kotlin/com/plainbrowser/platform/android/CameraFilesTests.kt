package com.plainbrowser.platform.android

import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import android.os.Process
import android.os.StrictMode
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.io.FileNotFoundException
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The camera's own files, with the provider as Android has it. */
@RunWith(AndroidJUnit4::class)
class CameraFilesTests {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = CameraFiles(context)

    @After fun empty() = files.clear()

    @Test fun theCameraWritesThroughTheAddress() {
        val file = files.make(isVideo = false)
        val address = files.address(file)
        assertEquals("${context.packageName}.files", address.authority)
        assertEquals("image.jpg", address.lastPathSegment)
        context.contentResolver.openOutputStream(address)!!.use { it.write(7) }
        assertEquals(1L, file.length())
        assertTrue(file.startsWith(context.cacheDir))
    }

    @Test fun eachIsAFileOfItsOwnAndGoesAlone() {
        val (one, other) = List(2) { files.make(isVideo = true) }
        assertEquals("video.mp4", other.name)
        assertFalse(one == other)
        files.delete(one)
        assertFalse(one.parentFile!!.exists())
        assertTrue(other.exists())
        files.clear()
        assertFalse(other.exists())
    }

    /** Also where the camera never answered. */
    @Test fun theRightToAFileEndsWithIt() {
        val file = files.make(isVideo = false)
        val address = files.address(file)
        val right = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val other = "com.android.shell"
        fun may() = context.checkUriPermission(address, -1, Process.SHELL_UID, right) == PackageManager.PERMISSION_GRANTED
        context.grantUriPermission(other, address, right)
        assertTrue(may())
        files.delete(file)
        assertFalse(may())
    }

    /** Whatever address somebody writes, and also with a grant for all of the provider. */
    @Test fun nothingElseOpens() {
        val stranger = File(context.cacheDir, "stranger").apply { writeText("x") }
        val base = "content://${context.packageName}.files"
        val id = files.make(isVideo = false).parentFile!!.name
        try {
            for (path in listOf("/stranger", "/camera/../stranger", "/camera/%2e%2e%2fstranger", "/camera/$id/..%2f..%2f..%2fstranger", "/camera/$id/image.jpg/x", "/databases/$id/image.jpg", "/camera/$id", "/camera/$id/video.mp4", "")) {
                assertThrows(path, FileNotFoundException::class.java) { context.contentResolver.openInputStream(Uri.parse(base + path))?.close() }
            }
        } finally { stranger.delete() }
    }

    @Test fun whatIsOnTheClipboardIsReadAlone() {
        val copied = Pictures(context).toCopy(byteArrayOf(7), "image/jpeg", isPrivate = false)
        try {
            for (mode in listOf("w", "rw", "wt")) assertThrows(mode, FileNotFoundException::class.java) { context.contentResolver.openFileDescriptor(copied, mode)?.close() }
            assertArrayEquals(byteArrayOf(7), context.contentResolver.openInputStream(copied)!!.use { it.readBytes() })
        } finally { handedFolder(context).resolve("clip").deleteRecursively() }
    }

    /** As when Plain itself pastes: Android calls the provider on the main thread, where a debug build has its guards on. */
    @Test fun itOpensOnTheMainThreadToo() {
        MainThreadGuard.install { Looper.getMainLooper().isCurrentThread }
        val copied = Pictures(context).toCopy(byteArrayOf(7), "image/jpeg", isPrivate = false)
        val broken = Collections.synchronizedList(mutableListOf<String>())
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val before = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyListener(Runnable::run) { broken += it.stackTraceToString() }.build())
                try {
                    assertEquals("image/jpeg", context.contentResolver.getType(copied))
                    context.contentResolver.query(copied, arrayOf(OpenableColumns.SIZE), null, null, null)!!.use { assertTrue(it.moveToFirst() && it.getLong(0) == 1L) }
                    context.contentResolver.openFileDescriptor(copied, "r")!!.close()
                    assertEquals("a field gets no words, as of any picture", "", ClipData.Item(copied).coerceToText(context).toString())
                } finally { StrictMode.setThreadPolicy(before) }
            }
            assertEquals(emptyList<String>(), broken)
        } finally { handedFolder(context).resolve("clip").deleteRecursively() }
    }

    /** What is not the camera's cannot be deleted through it. */
    @Test fun nothingElseIsDeleted() {
        val stranger = File(context.cacheDir, "stranger").apply { writeText("x") }
        try {
            files.delete(stranger)
            assertTrue(stranger.exists())
        } finally { stranger.delete() }
    }
}

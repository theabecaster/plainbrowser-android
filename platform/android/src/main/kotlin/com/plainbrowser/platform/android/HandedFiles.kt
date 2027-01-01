package com.plainbrowser.platform.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StrictMode
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.time.Instant

/** Files in the cache that another app gets an address of: each in a folder of its own, whose name nobody can guess. */
internal class HandedFolder(private val context: Context, private val name: String) {
    private val folder get() = handedFolder(context).resolve(name)

    fun make(fileName: String, known: (File) -> Unit = {}): File {
        val file = folder.resolve(UUID.randomUUID().toString()).resolve(fileName)
        known(file)
        if (!file.parentFile!!.mkdirs()) throw FileNotFoundException("no place for a file")
        return file
    }

    /** Whoever gets it still needs Android's grant for this one address. */
    fun address(file: File): Uri = Uri.Builder().scheme("content").authority("${context.packageName}${HandedFiles.SUFFIX}").appendPath(name).appendPath(file.parentFile!!.name).appendPath(file.name).build()

    fun delete(file: File) { if (file.parentFile?.parentFile == folder) file.parentFile!!.deleteRecursively() }

    /** False when something is still there. */
    @IgnorableReturnValue
    fun clear(): Boolean = folder.deleteRecursively()

    /** Each file that was written up to [until], by itself: a later one stays. False when one of them is still there. */
    fun clear(until: Instant): Boolean {
        val all = folder.listFiles() ?: return !folder.exists()
        return all.filter { own -> own.walk().none { it.isFile && it.lastModified() > until.toEpochMilliseconds() } }.count { !it.deleteRecursively() } == 0
    }

    val isEmpty get() = folder.list().isNullOrEmpty()
}

/**
 * Opens the files of [CameraFiles] and [Pictures] to the app that was given their address, and nothing else of Plain's. Closed to all others: it is not exported, and
 * Android asks for a grant. The camera may write; what is on the clipboard is read alone.
 *
 * When Plain itself pastes, Android calls this on the thread that pastes, the main one: a field asks for the kind, which needs no disk, and the page's engine opens the
 * picture there. That is its own way with every app's pictures, so the guards of the main thread do not hold here.
 */
class HandedFiles : ContentProvider() {
    override fun onCreate() = true

    private fun isOurs(uri: Uri) = uri.pathSegments.let { it.size == 3 && it[0] in setOf(CAMERA, CLIP) && ID.matches(it[1]) && NAME.matches(it[2]) }

    /** @throws FileNotFoundException for every address that [HandedFolder.address] does not make */
    private fun file(uri: Uri): File = if (isOurs(uri)) uri.pathSegments.fold(handedFolderOnAnyThread(requireContext()), File::resolve) else throw FileNotFoundException()

    private fun <T> onTheReadersThread(act: () -> T): T {
        val guards = StrictMode.allowThreadDiskWrites()
        return try { act() } finally { StrictMode.setThreadPolicy(guards) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = onTheReadersThread {
        val file = file(uri)
        if (mode != "r" && uri.pathSegments[0] != CAMERA) throw FileNotFoundException()
        // Never made here: one that is gone stays gone.
        if (!file.exists()) throw FileNotFoundException()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode) and ParcelFileDescriptor.MODE_CREATE.inv())
    }

    override fun getType(uri: Uri): String? = if (isOurs(uri)) uri.lastPathSegment!!.substringAfterLast('.', "").let { end -> TYPES.entries.firstOrNull { it.value == end }?.key } else null

    override fun query(uri: Uri, columns: Array<String>?, selection: String?, arguments: Array<String>?, order: String?): Cursor? = onTheReadersThread {
        val file = try { file(uri) } catch (_: FileNotFoundException) { return@onTheReadersThread null }
        val asked = (columns ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        MatrixCursor(asked.toTypedArray(), 1).apply { addRow(asked.map { if (it == OpenableColumns.SIZE) file.length() else file.name }) }
    }

    override fun insert(uri: Uri, values: ContentValues?) = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, arguments: Array<String>?) = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, arguments: Array<String>?) = throw UnsupportedOperationException()

    companion object {
        /** Of its authority, after the app's id. */
        const val SUFFIX = ".files"
        internal const val CAMERA = "camera"
        internal const val CLIP = "clip"
        /** The kinds that pages show or a camera makes, and how such a file ends. The phone's own list belongs to its WebView, which no other part of Plain may wake. */
        internal val TYPES = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/avif" to "avif", "image/svg+xml" to "svg", "image/heic" to "heic", "image/bmp" to "bmp",
            "image/x-icon" to "ico", "image/vnd.microsoft.icon" to "ico", "image/tiff" to "tiff", "image/apng" to "apng", "video/mp4" to "mp4",
        )
        private val ID = Regex("[0-9a-f-]{36}")
        private val NAME = Regex("(image|video)(\\.[a-z0-9]{1,8})?")
    }
}

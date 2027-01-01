package com.plainbrowser.platform.android

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.storage.DownloadEntry.SystemFile
import com.plainbrowser.core.storage.DownloadPlace
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Plain's folder in the phone's Downloads. No permission is needed for what an app adds itself. Not on the main thread. @param isolated in place of the phone's own, in an isolated run */
class SavedDownloads(private val context: Context, private val isolated: () -> File? = { TestIsolation.folder("Downloads") }) : DownloadPlace {
    override val owner: String get() = context.packageName
    private val resolver get() = context.contentResolver

    /** What is being copied, so that [clearLeft] leaves it alone. */
    private val open = HashSet<Long>()

    /** Where a file grows until it is whole. In the cache, which no backup holds. */
    fun staging(): File = isolated()?.resolve("staging") ?: context.cacheDir.resolve("downloads")

    /** For the app that shows a file, or gets it. */
    fun address(number: Long): Uri = ContentUris.withAppendedId(FOLDER, number)

    override fun keep(staged: File, name: String, type: String?, isWanted: () -> Boolean): SystemFile {
        MainThreadGuard.check()
        isolated()?.let { return keepIn(it, staged, name) }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, typeFor(name))
            put(MediaStore.Downloads.RELATIVE_PATH, PLACE)
            // Nobody sees half a file.
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        // With the lock, so that the entry is never there without its number in the set.
        val place = synchronized(open) { asked { resolver.insert(FOLDER, values) }?.also { open += ContentUris.parseId(it) } } ?: throw IOException("no place for a file")
        val number = ContentUris.parseId(place)
        try {
            asked { resolver.openOutputStream(place) }?.use { copy(staged, it, isWanted) } ?: throw IOException("no place for a file")
            asked { resolver.update(place, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) }
            // The name may be another one: one that was taken gets a number.
            return find(listOf(number))[number] ?: throw IOException("the file is not there")
        } catch (error: Throwable) {
            val _ = delete(number)
            throw error
        } finally { synchronized(open) { open -= number } }
    }

    /** One that somebody has put elsewhere is theirs, and is not found. */
    override fun find(numbers: Collection<Long>): Map<Long, SystemFile> {
        MainThreadGuard.check()
        isolated()?.let { return numbers.mapNotNull { number -> fileIn(it, number) }.associateBy { it.number } }
        val found = HashMap<Long, SystemFile>()
        for (some in numbers.chunked(MOST)) {
            val rows = asked { resolver.query(FOLDER, COLUMNS, "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads._ID} IN (${some.joinToString(",")})", arrayOf("$PLACE/"), null) } ?: throw IOException("no answer")
            rows.use { while (it.moveToNext()) found[it.getLong(0)] = SystemFile(it.getLong(0), it.getString(1), it.getString(2).orEmpty(), it.getLong(3)) }
        }
        return found
    }

    override fun delete(number: Long): Boolean {
        MainThreadGuard.check()
        isolated()?.let { return it.resolve("$number").deleteRecursively() }
        return try {
            asked { resolver.delete(address(number), null, null) } > 0 || number !in find(listOf(number))
        } catch (_: IOException) { false }
    }

    override fun clearLeft() {
        MainThreadGuard.check()
        if (isolated() != null) return
        try {
            synchronized(open) {
                val which = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Downloads.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?")
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(owner, "$PLACE/"))
                }
                val left = asked { resolver.query(FOLDER, arrayOf(MediaStore.Downloads._ID), which, null) }?.use { rows -> buildList { while (rows.moveToNext()) add(rows.getLong(0)) } }.orEmpty()
                for (number in left) if (number !in open) { val _ = delete(number) }
            }
        } catch (_: IOException) {
            // The system takes them itself after some days.
        }
    }

    /** The system adds an ending where name and type do not agree. The person gets the name that they were shown. */
    private fun typeFor(name: String) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    private fun copy(from: File, into: OutputStream, isWanted: () -> Boolean) = from.inputStream().use { file ->
        val part = ByteArray(PART)
        while (true) {
            if (!isWanted()) throw IOException("nobody wants it")
            val count = file.read(part)
            if (count < 0) break
            into.write(part, 0, count)
        }
    }

    /** The system's own refusals, as a place that fails. */
    private fun <T> asked(what: () -> T): T = try { what() } catch (error: RuntimeException) { throw IOException(error) }

    private fun keepIn(folder: File, staged: File, name: String): SystemFile = synchronized(open) {
        val number = (folder.list().orEmpty().mapNotNull { it.toLongOrNull() }.maxOrNull() ?: 0) + 1
        val _ = staged.copyTo(folder.resolve("$number").resolve(name))
        fileIn(folder, number) ?: throw IOException("the file is not there")
    }

    private fun fileIn(folder: File, number: Long) = folder.resolve("$number").listFiles()?.singleOrNull()?.let { SystemFile(number, owner, it.name, it.length()) }

    private companion object {
        val FOLDER: Uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        const val PLACE = "Download/Plain"
        const val PART = 1 shl 16
        /** In one question: SQLite takes no endless ones. */
        const val MOST = 500
        val COLUMNS = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.OWNER_PACKAGE_NAME, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.SIZE)
    }
}

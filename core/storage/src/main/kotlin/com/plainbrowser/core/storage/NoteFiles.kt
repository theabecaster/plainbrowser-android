package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.replaceBytes
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A folder of small files, each written as a whole or not at all, and gone for good when it is deleted. For notes that outlive what they are about. Every error is an
 * [IOException], and a file that cannot be read is never "none".
 *
 * Before the first unlock the folder looks empty: whoever asks knows that the phone was unlocked.
 */
class NoteFiles(private val folder: () -> File) {
    private suspend fun <T> onDisk(work: (File) -> T): T = withContext(Dispatchers.IO) { work(folder()) }

    /** Null: there is none. */
    suspend fun read(name: String): ByteArray? = onDisk { folder ->
        try { Files.readAllBytes(folder.resolve(name).toPath()) } catch (_: NoSuchFileException) { null }
    }

    suspend fun write(name: String, content: ByteArray) = onDisk { it.resolve(name).replaceBytes(content) }
    suspend fun delete(name: String) = onDisk { it.resolve(name).deleteForGood() }

    /** All but those of a write that was cut short, which go. */
    suspend fun names(): Set<String> = onDisk { folder ->
        if (Files.notExists(folder.toPath())) return@onDisk emptySet()
        val (cut, whole) = (folder.list() ?: throw IOException()).partition { it.endsWith(".new") }
        for (name in cut) folder.resolve(name).deleteForGood()
        whole.toSet()
    }
}

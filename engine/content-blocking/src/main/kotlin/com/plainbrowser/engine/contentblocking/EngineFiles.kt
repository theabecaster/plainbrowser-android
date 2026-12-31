package com.plainbrowser.engine.contentblocking

import android.content.res.AssetManager
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/** The files that the build tool wrote (tools/blocklists), by name. */
fun interface RuleFiles {
    fun open(name: String): InputStream

    /** The file as memory that needs no copy and that nobody writes to while it is used; null when there is none. */
    fun map(name: String): ByteBuffer? = null
}

/** The app's own assets. An app that packs the engine files uncompressed (`noCompress += "engine"`) maps them out of the installed APK. */
class AssetRuleFiles(private val assets: AssetManager) : RuleFiles {
    override fun open(name: String): InputStream = assets.open(name)

    override fun map(name: String): ByteBuffer? = try {
        assets.openFd(name).use { file -> FileInputStream(file.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.length) }
    } catch (_: IOException) {
        null // packed with compression
    }
}

/**
 * The index of those files: a line "build" with what they were built from, then a line for each file with its name, sha256 and size, apart by
 * tabs. An index with anything else in it is none.
 *
 * An engine file is checked by the library: by the checksum over all of it that the crate writes into it, and by the build it belongs to. Its
 * sha256 is for the build (identity.py), which compares it when the app is packed. On a phone it would prove nothing more, since whoever can
 * change the file can change the index beside it. The raw lists have no checksum of their own, so for them it is asked.
 */
internal class RuleIndex private constructor(val build: String, private val lines: Map<String, Pair<String, Int>>) {
    /** An engine file as a direct buffer, or null when it is not there or has another size. */
    fun map(files: RuleFiles, name: String): ByteBuffer? {
        val (_, size) = lines[name] ?: return null
        files.map(name)?.let { mapped -> return mapped.takeIf { it.isDirect && it.capacity() == size } }
        return whole(files, name, size)?.let { ByteBuffer.allocateDirect(size).put(it) }
    }

    /** A raw list, whole and as it was packed, or null. */
    fun read(files: RuleFiles, name: String): ByteArray? {
        val (hash, size) = lines[name] ?: return null
        return whole(files, name, size)?.takeIf { sha256(it) == hash }
    }

    private fun whole(files: RuleFiles, name: String, size: Int): ByteArray? =
        try { files.open(name).use { it.readNBytes(size + 1) } } catch (_: IOException) { null }?.takeIf { it.size == size }

    companion object {
        const val NAME = "index.tsv"
        private const val MOST_INDEX = 16 * 1024
        private const val MOST_FILE = 64 shl 20

        fun of(files: RuleFiles): RuleIndex? {
            val bytes = try { files.open(NAME).use { it.readNBytes(MOST_INDEX + 1) } } catch (_: IOException) { return null }
            if (bytes.size > MOST_INDEX) return null
            val rows = bytes.decodeToString().lines().filter { it.isNotEmpty() }.map { it.split('\t') }
            val first = rows.firstOrNull() ?: return null
            if (first.size != 2 || first[0] != "build" || first[1].isEmpty()) return null
            val lines = HashMap<String, Pair<String, Int>>()
            for (row in rows.drop(1)) {
                val size = row.getOrNull(2)?.toIntOrNull() ?: return null
                if (row.size != 3 || size !in 1..MOST_FILE || lines.put(row[0], row[1] to size) != null) return null
            }
            return RuleIndex(first[1], lines)
        }

        private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    }
}

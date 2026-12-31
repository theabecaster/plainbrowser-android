package com.plainbrowser.spike.engine

import java.io.File
import java.io.IOException

/** What the app's own folder holds, engine's files included. It sees plain and UTF-16 text, not what an engine has compressed. */
class Disk private constructor(val files: Int, val bytes: Long, val found: List<String>, val unread: List<String>) {
    companion object {
        /** [found]: the files, by path from [root], that have [word] in their bytes or in their path. */
        fun search(root: File, word: String): Disk {
            val forms = listOf(Charsets.UTF_8, Charsets.UTF_16LE).map { String(word.toByteArray(it), Charsets.ISO_8859_1) }
            var files = 0
            var bytes = 0L
            val found = mutableListOf<String>()
            val unread = mutableListOf<String>()
            for (file in root.walkTopDown().filter { it.isFile }) {
                val path = file.relativeTo(root).path
                try {
                    val text = String(file.readBytes(), Charsets.ISO_8859_1)
                    files++
                    bytes += text.length
                    if (word in path || forms.any { it in text }) found += path
                } catch (_: IOException) {
                    unread += path          // gone between the walk and the look, or not a file that can be read
                }
            }
            return Disk(files, bytes, found.take(MOST), unread.take(MOST))
        }

        private const val MOST = 20             // a line of the log is short
    }
}

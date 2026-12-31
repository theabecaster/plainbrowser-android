package com.plainbrowser.core.browsercore

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/**
 * Deletes this with everything in it, and says whether all of it is gone. `File.deleteRecursively` goes through a link and deletes what it
 * leads to; here the link goes, and nothing behind it.
 *
 * It stops at the first thing that stays, so that the order holds at every cut: a database's log goes first. A log whose database is gone
 * would look like one that lost its commits, and one without its log still opens. [delete] is for tests.
 */
fun File.deleteTree(delete: (Path) -> Unit = Files::delete): Boolean = try {
    val path = toPath()
    if (isThere()) deleteTree(path, delete)
    true
} catch (_: IOException) {
    false
}

private fun deleteTree(path: Path, delete: (Path) -> Unit) {
    if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
        val inside = Files.newDirectoryStream(path).use { it.toList() }
        for (each in inside.sortedByDescending { it.fileName.toString().endsWith("-wal") }) deleteTree(each, delete)
    }
    delete(path)
}
